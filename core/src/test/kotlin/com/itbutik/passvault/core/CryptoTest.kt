package com.itbutik.passvault.core

import org.junit.Assert.*
import org.junit.Test

class CryptoTest {
    private fun hex(s: String) = s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    /** Official Argon2id test values from RFC 9106, section 5.3. */
    @Test fun argon2idMatchesTheStandard() {
        val key = Crypto.deriveKey(ByteArray(32) { 1 }, ByteArray(16) { 2 }, KdfParams(32, 3, 4), ByteArray(8) { 3 }, ByteArray(12) { 4 })
        assertArrayEquals(hex("0d640df58d78766c08c037a34a8b53c9d01ef0452d75b65eb52520e96b01e659"), key.raw())
    }

    @Test fun defaultSettingsAreTheRequiredOnes() = assertEquals(KdfParams(65536, 3, 4), KdfParams.DEFAULT)

    @Test fun samePasswordTypedDifferentlyGivesTheSameKey() {
        val salt = ByteArray(16); val p = KdfParams(32, 1, 1)
        assertArrayEquals(Crypto.deriveKey("caf\u00e9".toCharArray(), salt, p).raw(), Crypto.deriveKey("cafe\u0301".toCharArray(), salt, p).raw())
    }

    @Test fun sealedDataOpensOnlyWithItsKeyAndPurpose() {
        val k = Key256.random(); val s = Crypto.seal(k, "secret".toByteArray(), "a")
        assertEquals("secret", String(Crypto.open(k, s, "a")))
        assertThrows(WrongKeyException::class.java) { Crypto.open(Key256.random(), s, "a") }
        assertThrows(WrongKeyException::class.java) { Crypto.open(k, s, "b") }
    }

    @Test fun changingAnyByteIsDetected() {
        val k = Key256.random(); val s = Crypto.seal(k, ByteArray(20), "a")
        for (i in s.indices) {
            val bad = s.clone(); bad[i] = (bad[i].toInt() xor 1).toByte()
            assertThrows(WrongKeyException::class.java) { Crypto.open(k, bad, "a") }
        }
        for (n in s.indices) assertThrows(WrongKeyException::class.java) { Crypto.open(k, s.copyOf(n), "a") }
    }

    @Test fun everySealUsesAFreshNonce() {
        val k = Key256.random()
        assertEquals(500, (1..500).map { Crypto.seal(k, ByteArray(1), "a").take(12) }.toSet().size)
    }

    @Test fun wipedKeyIsZeroAndUnusable() {
        val k = Key256.random(); val raw = k.raw(); k.wipe()
        assertTrue(raw.all { it == 0.toByte() })
        assertThrows(IllegalStateException::class.java) { k.raw() }
    }
}
