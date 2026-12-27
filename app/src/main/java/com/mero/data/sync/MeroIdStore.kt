package com.mero.data.sync

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Locks a small secret to this device. */
interface SecretBox {
    fun seal(plain: String): String
    fun open(sealed: String): String
}

/** An AES key in the Android Keystore that never leaves it; survives updates, not reinstalls or backups. */
class KeystoreBox : SecretBox {
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
        }.generateKey()
    }

    override fun seal(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return SyncCrypto.b64url(c.iv + c.doFinal(plain.toByteArray()))
    }

    override fun open(sealed: String): String {
        val b = SyncCrypto.unb64url(sealed)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12)) }
        return String(c.doFinal(b, 12, b.size - 12))
    }

    private companion object {
        const val ALIAS = "mero-id"
    }
}

/** What this device holds of its Mero ID. */
data class Account(val recoveryCode: String, val token: String, val username: String?)

/**
 * This device's Mero ID: its own preferences file, kept out of Mero's backups (the backup carries the
 * recovery code separately, see Backup). The recovery code and session token are sealed with [box].
 */
class MeroIdStore(context: Context, private val box: SecretBox, name: String = "meroid") {
    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)

    enum class State { NEVER, ON, OFF }

    var state: State
        get() = runCatching { State.valueOf(prefs.getString("state", null) ?: "NEVER") }.getOrDefault(State.NEVER)
        set(v) = prefs.edit().putString("state", v.name).apply()

    private val _token by lazy { MutableStateFlow(account()?.token) }

    /** This phone's session token as it changes: another Mero ID, or none. */
    val token: StateFlow<String?> get() = _token

    fun account(): Account? {
        val r = prefs.getString("recovery", null) ?: return null
        val t = prefs.getString("token", null) ?: return null
        return runCatching { Account(box.open(r), box.open(t), prefs.getString("username", null)) }.getOrNull()
    }

    fun save(account: Account) {
        prefs.edit()
            .putString("recovery", box.seal(account.recoveryCode))
            .putString("token", box.seal(account.token))
            .putString("username", account.username)
            .putString("state", State.ON.name)
            .apply()
        _token.value = account.token
    }

    fun setUsername(name: String?) = prefs.edit().putString("username", name).apply()

    fun forget() {
        prefs.edit().remove("recovery").remove("token").remove("username").putLong("since", 0).apply()
        _token.value = null
    }

    val deviceId: String
        get() = prefs.getString("device", null) ?: SyncCrypto.newDeviceId().also { prefs.edit().putString("device", it).apply() }

    var since: Long
        get() = prefs.getLong("since", 0)
        set(v) = prefs.edit().putLong("since", v).apply()

    var lastSynced: Long
        get() = prefs.getLong("synced", 0)
        set(v) = prefs.edit().putLong("synced", v).apply()

    /** Whether the person has seen the one-time "your library now syncs" notice. */
    var noticed: Boolean
        get() = prefs.getBoolean("noticed", false)
        set(v) = prefs.edit().putBoolean("noticed", v).apply()

    /** When the person last said "Not now" to the offer to make a Mero ID; 0 if never asked. */
    var offeredAt: Long
        get() = prefs.getLong("offered", 0)
        set(v) = prefs.edit().putLong("offered", v).apply()

    /** Whether to offer a Mero ID now: none yet, not switched off on purpose, and not turned down within the week. */
    fun offerDue(now: Long): Boolean = state == State.NEVER && (offeredAt == 0L || now - offeredAt > OFFER_EVERY_MS)

    /** Shown in Settings: why the last sync didn't finish, or null. */
    var lastError: String?
        get() = prefs.getString("error", null)
        set(v) = prefs.edit().putString("error", v).apply()

    private companion object {
        const val OFFER_EVERY_MS = 7 * 24 * 60 * 60 * 1000L
    }
}
