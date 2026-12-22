package com.mero.data.sync

import com.mero.data.db.MeroDao
import kotlinx.coroutines.sync.withLock

/**
 * This device's Mero ID: making it, logging in elsewhere, the PIN, the devices list, approving a PC.
 *
 * A phone makes its Mero ID when the person says yes to the offer ([turnOn]): a recovery code made here, a session
 * made here, nothing typed. A username and PIN are optional and only matter for logging in without a phone at hand.
 */
class MeroId(
    private val api: MeroIdApi,
    private val store: MeroIdStore,
    private val dao: MeroDao,
    private val sync: LibrarySync,
    private val deviceName: () -> String,
) {
    val account: Account? get() = store.account()

    val state: MeroIdStore.State get() = store.state

    /**
     * What every start does: a phone that has a Mero ID syncs. One that has none makes none, because making a Mero
     * ID is the person's call (the offer, then [turnOn]).
     */
    suspend fun resume(): Result<Unit> = ensureLock.withLock {
        // Secrets that can no longer be opened (a restored phone has none of the old Keystore keys): back to no Mero ID.
        if (store.state == MeroIdStore.State.ON && store.account() == null) store.state = MeroIdStore.State.NEVER
        if (store.state == MeroIdStore.State.ON) sync.sync().map { } else Result.success(Unit)
    }

    /**
     * Makes the Mero ID, unless the person turned sync off. Quiet when offline: [turnOn] reports it, and the
     * person can try again.
     */
    suspend fun ensure(): Result<Unit> = ensureLock.withLock {
        // Secrets that can no longer be opened (a restored phone has none of the old Keystore keys): start over.
        // The library on this phone is untouched and is merged into the new Mero ID.
        if (store.state == MeroIdStore.State.ON && store.account() == null) store.state = MeroIdStore.State.NEVER
        if (store.state != MeroIdStore.State.NEVER) return@withLock Result.success(Unit)
        create(SyncCrypto.newRecoveryCode())
    }

    private val ensureLock = kotlinx.coroutines.sync.Mutex()

    private suspend fun create(recoveryCode: String): Result<Unit> {
        val token = SyncCrypto.newToken()
        return api.signUp(SyncCrypto.keys(recoveryCode).proof, SyncCrypto.tokenHash(token), deviceName()).map { username ->
            store.save(Account(recoveryCode, token, username))
        }
    }

    /** Syncs as soon as the account exists, so the first run is one step for the caller. */
    suspend fun ensureAndSync(): Result<Unit> = ensure().mapCatching { sync.sync().getOrThrow() }

    /** Turns sync back on after it was turned off. */
    suspend fun turnOn(): Result<Unit> {
        if (store.state == MeroIdStore.State.OFF) store.state = MeroIdStore.State.NEVER
        return ensureAndSync()
    }

    /** Choose a username and PIN (or password), or change them. Needs only this device's recovery code. */
    suspend fun setCredentials(username: String, pin: String): Result<Unit> {
        val a = account ?: return Result.failure(LoggedOut())
        val name = username.trim().lowercase()
        val keys = SyncCrypto.pinKeys(pin, name)
        return api.setPin(SyncCrypto.keys(a.recoveryCode).proof, name, keys.auth, keys.wrap(a.recoveryCode))
            .map { store.setUsername(name) }
    }

    /** Joins an existing Mero ID with its username and PIN; this device's library is merged into it. */
    suspend fun logIn(username: String, pin: String): Result<Unit> {
        val name = username.trim().lowercase()
        val keys = SyncCrypto.pinKeys(pin, name)
        val token = SyncCrypto.newToken()
        val wrapped = api.login(name, keys.auth, SyncCrypto.tokenHash(token), deviceName()).getOrElse { return Result.failure(it) }
        val recovery = runCatching { keys.unwrap(wrapped) }.getOrElse { return Result.failure(WrongPin(null)) }
        return switchTo(Account(recovery, token, name))
    }

    /** Joins an existing Mero ID with its recovery code (typed, or read from a restored backup). */
    suspend fun logInWithRecoveryCode(code: String): Result<Unit> {
        val recovery = code.trim()
        if (recovery.length != 24 || !recovery.all { it in SyncCrypto.ALPHABET }) return Result.failure(WrongPin(null))
        val token = SyncCrypto.newToken()
        return api.signUp(SyncCrypto.keys(recovery).proof, SyncCrypto.tokenHash(token), deviceName(), existing = true)
            .flatMap { username -> switchTo(Account(recovery, token, username)) }
    }

    /**
     * Moves this device to another Mero ID. What this device has is merged into it, never replaced; the Mero
     * ID this device made by itself is deleted (its library lives on in this device and in the new one).
     */
    private suspend fun switchTo(next: Account): Result<Unit> {
        val old = store.account()
        // Same Mero ID again (a restored backup): the library may differ from what the baseline says, so
        // start from the top and let the merge sort it out. Nothing is deleted.
        val sameId = old != null && old.recoveryCode == next.recoveryCode
        // The old Mero ID is deleted only when this device is the only one in it; if another device shares it,
        // it is left alone (a second ID must not log the PC out and wipe its synced copy).
        val alone = old != null && !sameId && (api.me(old.token).getOrNull()?.sessions?.size ?: 2) <= 1
        store.save(next)
        store.since = 0
        dao.clearSyncState()
        if (alone) api.delete(old!!.token)
        return sync.sync()
    }

    suspend fun me(): Result<Me> = account?.let { api.me(it.token) } ?: Result.failure(LoggedOut())

    suspend fun logOutDevice(sessionId: Long): Result<Unit> = account?.let { api.logOut(it.token, sessionId) } ?: Result.failure(LoggedOut())

    suspend fun logOutOthers(): Result<Unit> = account?.let { api.logOutOthers(it.token) } ?: Result.failure(LoggedOut())

    /** Deletes the synced copy and every session; this phone's library stays as it is. Sync stays off. */
    suspend fun turnOff(): Result<Unit> {
        val a = account ?: return Result.success(Unit)
        return api.delete(a.token).also {
            if (it.isSuccess || it.exceptionOrNull() is LoggedOut) {
                store.forget()
                store.state = MeroIdStore.State.OFF
                dao.clearSyncState()
            }
        }.map { }
    }

    /** What a computer asking to log in looks like, for the approval prompt. */
    suspend fun loginRequest(code: String): Result<Pair<String, String>> =
        account?.let { api.loginRequest(it.token, code.trim()) }
            ?: Result.failure(LoggedOut())

    /** Lets the computer in: its session becomes real and only it can read the recovery code. */
    suspend fun approve(code: String, publicKey: String): Result<Unit> {
        val a = account ?: return Result.failure(LoggedOut())
        return api.approve(a.token, code.trim(), SyncCrypto.sealTo(publicKey, a.recoveryCode))
    }

    /** The recovery code, for showing behind the screen lock and for backups. */
    fun recoveryCode(): String? = account?.recoveryCode

    /** A recovery code found in a restored backup: the phone joins that Mero ID. */
    suspend fun adoptRestored(code: String): Result<Unit> = logInWithRecoveryCode(code)

    private inline fun <T, R> Result<T>.flatMap(block: (T) -> Result<R>): Result<R> =
        fold(onSuccess = block, onFailure = { Result.failure(it) })
}
