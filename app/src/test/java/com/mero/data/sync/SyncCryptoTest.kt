package com.mero.data.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncCryptoTest {

    private val r = "ABCDEFGHJKLMNPQRSTUVWXYZ"

    @Test fun `a recovery code is 24 characters of the share alphabet`() {
        val code = SyncCrypto.newRecoveryCode()
        assertEquals(24, code.length)
        assertTrue(code.all { it in SyncCrypto.ALPHABET })
        assertNotEquals(code, SyncCrypto.newRecoveryCode())
    }

    // Fixed vectors: the Windows app's tests check the same values (docs/sync-format.md).
    @Test fun `keys from a recovery code match the published vectors`() {
        val k = SyncCrypto.keys(r)
        assertEquals("qkrRdOPVXUixDae-7fgNurQSPRTgfmZ2QVhJ2fiE3DY", k.proof)
        assertEquals("tuajHreRB8fWpD-Z71XY4O", k.slot("like", "dQw4w9WgXcQ"))
        assertEquals(22, k.slot("pl.song", "p1\ndQw4w9WgXcQ").length)
        assertNotEquals(k.slot("like", "a"), k.slot("dl", "a"))
    }

    @Test fun `a blob opens with the same code and not with another`() {
        val k = SyncCrypto.keys(r)
        val blob = k.seal("""{"k":"like","key":"x","v":null,"at":1}""")
        assertEquals("""{"k":"like","key":"x","v":null,"at":1}""", k.open(blob))
        assertNotEquals(blob, k.seal("""{"k":"like","key":"x","v":null,"at":1}"""))
        assertNull(SyncCrypto.keys("ZBCDEFGHJKLMNPQRSTUVWXYZ").openOrNull(blob))
        assertTrue(blob.matches(Regex("[A-Za-z0-9_-]+")))
    }

    @Test fun `PIN keys match the published vector and unlock the recovery code`() {
        val pin = SyncCrypto.pinKeys("123456", "Sou.Jan")
        assertEquals("oHlZLOW73pr5wlQwCChtjHV47EZK-kagUuALN07ug2I", pin.auth)
        assertEquals(pin.auth, SyncCrypto.pinKeys("123456", "sou.jan").auth)
        val wrapped = pin.wrap(r)
        assertEquals(r, pin.unwrap(wrapped))
        assertThrows(Exception::class.java) { SyncCrypto.pinKeys("123457", "sou.jan").unwrap(wrapped) }
    }

    @Test fun `a session token and its hash`() {
        val t = SyncCrypto.newToken()
        assertEquals(43, t.length)
        assertEquals("9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08", SyncCrypto.tokenHash("test"))
    }

    @Test fun `a recovery code sealed to a computer's key opens only there`() {
        val pc = SyncCrypto.LoginKeys.generate()
        val sealed = SyncCrypto.sealTo(pc.publicKey, r)
        assertEquals(r, pc.open(sealed))
        assertThrows(Exception::class.java) { SyncCrypto.LoginKeys.generate().open(sealed) }
        assertEquals(87, pc.publicKey.length)
        assertTrue(pc.publicKey.startsWith("B"))
    }

    @Test fun `the 4-digit check is the same on both screens`() {
        val pc = SyncCrypto.LoginKeys.generate()
        val check = SyncCrypto.check(pc.publicKey)
        assertEquals(4, check.length)
        assertEquals(check, SyncCrypto.check(pc.publicKey))
        assertEquals("3023", SyncCrypto.check("B" + "A".repeat(86)))
    }
}
