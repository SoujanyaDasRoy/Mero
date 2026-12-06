package com.mero.data.sync

import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Everything secret about Mero ID and library sync, in one place. The format is fixed in
 * docs/sync-format.md, because the Windows app (C#) has to produce and read exactly the same bytes; the
 * fixed vectors in SyncCryptoTest are checked by its tests too.
 *
 * The recovery code is the root: every key comes from it. The share site never sees it, a PIN, or anything
 * in the library in readable form.
 */
object SyncCrypto {
    /** The share-code alphabet: no 0/O, 1/l/I, so a code can be read aloud and typed. */
    const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
    const val PIN_ROUNDS = 310_000

    private val random = SecureRandom()
    private val b64 = Base64.getUrlEncoder().withoutPadding()
    private val unb64 = Base64.getUrlDecoder()

    fun b64url(bytes: ByteArray): String = b64.encodeToString(bytes)
    fun unb64url(text: String): ByteArray = unb64.decode(text)

    /** 24 characters, about 140 bits. Unbiased: bytes past the last whole multiple of 57 are drawn again. */
    fun newRecoveryCode(): String = buildString {
        val limit = 256 - 256 % ALPHABET.length
        while (length < 24) {
            val b = random.nextInt(256)
            if (b < limit) append(ALPHABET[b % ALPHABET.length])
        }
    }

    fun newToken(): String = b64url(ByteArray(32).also(random::nextBytes))

    fun tokenHash(token: String): String =
        MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).joinToString("") { "%02x".format(it) }

    /** A short random id for this device, used to name its own play history. */
    fun newDeviceId(): String = b64url(ByteArray(9).also(random::nextBytes))

    fun keys(recoveryCode: String) = Keys(recoveryCode)

    class Keys internal constructor(recoveryCode: String) {
        private val ikm = recoveryCode.toByteArray()
        private val enc = SecretKeySpec(hkdf(ikm, "mero-enc"), "AES")
        private val slotKey = hkdf(ikm, "mero-slot")

        /** Proves this device knows the recovery code; the site keeps only its hash. */
        val proof: String = b64url(hkdf(ikm, "mero-proof"))

        /** The opaque name the site files an item under: the same thing always gets the same slot. */
        fun slot(kind: String, key: String): String = b64url(hmac(slotKey, "$kind\n$key".toByteArray())).take(22)

        fun seal(json: String): String = b64url(gcmSeal(enc, json.toByteArray(), null))

        fun open(blob: String): String = String(gcmOpen(enc, unb64url(blob), null))

        fun openOrNull(blob: String): String? = runCatching { open(blob) }.getOrNull()
    }

    /** The PIN or password, stretched on the device into what the site checks and what locks the recovery code. */
    fun pinKeys(pin: String, username: String): PinKeys {
        val spec = PBEKeySpec(pin.toCharArray(), "mero-id:${username.trim().lowercase()}".toByteArray(), PIN_ROUNDS, 512)
        val d = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return PinKeys(b64url(d.copyOfRange(0, 32)), SecretKeySpec(d.copyOfRange(32, 64), "AES"))
    }

    class PinKeys internal constructor(val auth: String, private val wrapKey: SecretKeySpec) {
        fun wrap(recoveryCode: String): String = b64url(gcmSeal(wrapKey, recoveryCode.toByteArray(), null))
        fun unwrap(wrapped: String): String = String(gcmOpen(wrapKey, unb64url(wrapped), null))
    }

    /** A computer's one-off key pair for "Log in with your phone". */
    class LoginKeys private constructor(private val pair: java.security.KeyPair) {
        val publicKey: String = b64url(encodePoint(pair.public as ECPublicKey))

        fun open(sealed: String): String {
            val bytes = unb64url(sealed)
            val eph = decodePoint(bytes.copyOfRange(0, 65))
            val k = SecretKeySpec(hkdf(agree(pair.private, eph), "mero-login"), "AES")
            return String(gcmOpen(k, bytes.copyOfRange(65, bytes.size), unb64url(publicKey)))
        }

        companion object {
            fun generate() = LoginKeys(newPair())
        }
    }

    /** The recovery code sealed so that only the computer holding [publicKey]'s private half can read it. */
    fun sealTo(publicKey: String, recoveryCode: String): String {
        val pcRaw = unb64url(publicKey)
        val eph = newPair()
        val k = SecretKeySpec(hkdf(agree(eph.private, decodePoint(pcRaw)), "mero-login"), "AES")
        return b64url(encodePoint(eph.public as ECPublicKey) + gcmSeal(k, recoveryCode.toByteArray(), pcRaw))
    }

    /** Four digits both screens show when the code is typed instead of scanned, so a swapped key is noticed. */
    fun check(publicKey: String): String {
        val h = MessageDigest.getInstance("SHA-256").digest(unb64url(publicKey))
        return "%04d".format((((h[0].toInt() and 0xff) shl 8) or (h[1].toInt() and 0xff)) % 10000)
    }

    // --- primitives ---

    private val p256: ECParameterSpec by lazy { (newPair().public as ECPublicKey).params }

    private fun newPair() = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1"), random) }.generateKeyPair()

    private fun agree(private: java.security.PrivateKey, public: ECPublicKey): ByteArray =
        KeyAgreement.getInstance("ECDH").apply { init(private); doPhase(public, true) }.generateSecret()

    private fun encodePoint(key: ECPublicKey): ByteArray {
        fun fixed(n: BigInteger) = n.toByteArray().let { if (it.size > 32) it.copyOfRange(it.size - 32, it.size) else ByteArray(32 - it.size) + it }
        return byteArrayOf(4) + fixed(key.w.affineX) + fixed(key.w.affineY)
    }

    private fun decodePoint(raw: ByteArray): ECPublicKey {
        require(raw.size == 65 && raw[0] == 4.toByte()) { "not an uncompressed P-256 key" }
        val point = ECPoint(BigInteger(1, raw.copyOfRange(1, 33)), BigInteger(1, raw.copyOfRange(33, 65)))
        return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point, p256)) as ECPublicKey
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)

    /** HKDF-SHA256 with an all-zero salt and one 32-byte output block. */
    private fun hkdf(ikm: ByteArray, info: String): ByteArray = hmac(hmac(ByteArray(32), ikm), info.toByteArray() + byteArrayOf(1))

    /** nonce (12 bytes) followed by AES-256-GCM ciphertext and its 16-byte tag. */
    private fun gcmSeal(key: SecretKeySpec, plain: ByteArray, aad: ByteArray?): ByteArray {
        val iv = ByteArray(12).also(random::nextBytes)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv)) }
        if (aad != null) c.updateAAD(aad)
        return iv + c.doFinal(plain)
    }

    private fun gcmOpen(key: SecretKeySpec, sealed: ByteArray, aad: ByteArray?): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed, 0, 12))
        }
        if (aad != null) c.updateAAD(aad)
        return c.doFinal(sealed, 12, sealed.size - 12)
    }
}
