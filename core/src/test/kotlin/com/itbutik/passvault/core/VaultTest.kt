package com.itbutik.passvault.core

import org.junit.Assert.*
import org.junit.Test

private const val MASTER = "mango river 42"
private const val CODE = "k7m2"

class VaultTest {
    private class Store : VaultStore {
        var h: VaultHeader? = null; var s = VaultState()
        override fun header() = h
        override fun saveHeader(header: VaultHeader) { h = header }
        override fun state() = s
        override fun saveState(state: VaultState) { s = state }
    }
    private class Phone : HardwareKey {
        val key = Key256.random()
        override fun seal(plain: ByteArray, context: String) = Crypto.seal(key, plain, context)
        override fun open(sealed: ByteArray, context: String) = Crypto.open(key, sealed, context)
    }
    private class Clock(override var bootCount: Int = 5, override var sinceBootMs: Long = 1000) : DeviceClock

    private val store = Store(); private val phone = Phone(); private val clock = Clock()
    private val fast = KdfParams(64, 1, 1)
    private fun vault(hw: HardwareKey = phone) = Vault(store, hw, clock, fast)
    private fun created() = vault().apply { create(MASTER.toCharArray(), CODE.toCharArray()) }
    private fun Vault.keyNow(): List<Byte> { var k = emptyList<Byte>(); turnOnFingerprint { k = it.toList(); it.clone() }; turnOffFingerprint(); return k }
    private fun Vault.unlock(s: String) = unlock(s.toCharArray())
    private fun Vault.wrongMaster() = unlock("not the password")
    private fun Vault.code(s: String) = checkRecoveryCode(s.toCharArray())

    @Test fun createLockUnlock() {
        val v = created(); val k = v.keyNow()
        v.lock(); assertFalse(v.isUnlocked)
        val again = vault() // as after the app restarts
        assertTrue(again.wrongMaster() is Attempt.Wrong); assertFalse(again.isUnlocked)
        assertEquals(Attempt.Success, again.unlock(MASTER)); assertEquals(k, again.keyNow())
    }

    @Test fun lockClearsTheKeyFromMemory() {
        val v = created(); lateinit var live: ByteArray
        v.turnOnFingerprint { live = it; it.clone() }
        v.lock(); assertTrue(live.all { it == 0.toByte() })
    }

    @Test fun nothingReadableIsStored() {
        val v = created(); val k = v.keyNow().toByteArray(); val h = store.h!!
        for (s in listOf(h.master, h.recovery)) for (b in listOf(s.salt, s.vaultKey, s.masterLockKey)) {
            val t = String(b, Charsets.ISO_8859_1)
            for (secret in listOf(MASTER, CODE, String(k, Charsets.ISO_8859_1))) assertFalse(t.contains(secret))
        }
    }

    @Test fun changeMasterKeepsTheSameVault() {
        val v = created(); val k = v.keyNow()
        assertTrue(v.changeMaster("wrong wrong 1".toCharArray(), "x".toCharArray()) is Attempt.Wrong)
        assertEquals(Attempt.Success, v.changeMaster(MASTER.toCharArray(), "teacup violin 9".toCharArray()))
        v.lock(); assertTrue(v.unlock(MASTER) is Attempt.Wrong)
        assertEquals(Attempt.Success, v.unlock("teacup violin 9")); assertEquals(k, v.keyNow())
        assertEquals(Attempt.Success, v.code(CODE))
    }

    @Test fun recoverySetsANewMasterAndKeepsTheCode() {
        val v = created(); val k = v.keyNow(); v.lock()
        assertEquals(Attempt.Success, v.code(CODE)); assertFalse("checking alone must not unlock", v.isUnlocked)
        assertEquals(Attempt.Success, v.recover(CODE.toCharArray(), "teacup violin 9".toCharArray()))
        assertTrue(v.isUnlocked); assertEquals(k, v.keyNow())
        v.lock(); assertTrue(v.unlock(MASTER) is Attempt.Wrong); assertEquals(Attempt.Success, v.unlock("teacup violin 9"))
        assertEquals(Attempt.Success, v.code(CODE))
    }

    @Test fun changedRecoveryCodeReplacesTheOldOne() {
        val v = created()
        assertEquals(Attempt.Success, v.changeRecoveryCode(MASTER.toCharArray(), "z9q4".toCharArray()))
        assertTrue(v.code(CODE) is Attempt.Wrong); assertEquals(Attempt.Success, v.code("z9q4"))
    }

    @Test fun recoveryCodeIsUselessOnAnotherPhone() {
        created()
        assertTrue(vault(Phone()).code(CODE) is Attempt.Wrong)
    }

    /** The code alone must not be checkable from a copied file: the outer layer needs the hardware key. */
    @Test fun copiedFileCantBeUsedToGuessTheCode() {
        created(); val r = store.h!!.recovery
        val key = Crypto.deriveKey(CODE.toCharArray(), r.salt, r.kdf)
        assertThrows(WrongKeyException::class.java) { Crypto.open(key, r.vaultKey, "passvault/1/recovery/vault-key") }
    }

    @Test fun waitsAfterFiveWrongTriesAndDoublesToOneHour() {
        val v = created(); v.lock()
        for (left in 4 downTo 1) assertEquals(Attempt.Wrong(left, 0), v.wrongMaster())
        var wait = 30_000L
        repeat(9) {
            assertEquals(Attempt.Wrong(0, wait), v.wrongMaster())
            assertEquals("right password must wait too", Attempt.Wait(wait), v.unlock(MASTER))
            clock.sinceBootMs += wait - 1; assertEquals(Attempt.Wait(1), v.unlock(MASTER))
            clock.sinceBootMs += 1; wait = (wait * 2).coerceAtMost(3_600_000)
        }
        assertEquals(Attempt.Success, v.unlock(MASTER)); v.lock()
        assertEquals(Attempt.Wrong(4, 0), v.wrongMaster())
    }

    @Test fun waitSurvivesAppAndPhoneRestart() {
        val v = created(); v.lock(); repeat(5) { v.wrongMaster() }
        clock.sinceBootMs += 10_000
        assertEquals(20_000, vault().masterWaitMs())
        clock.bootCount++; clock.sinceBootMs = 500_000
        val after = vault(); assertEquals(Attempt.Wait(30_000), after.unlock(MASTER))
        after.onAppStart(); clock.sinceBootMs += 30_000
        assertEquals(Attempt.Success, after.unlock(MASTER))
    }

    @Test fun closingTheAppDuringACheckStillCounts() {
        created().lock()
        val crash = Vault(store, phone, clock, KdfParams(-1, 0, 0))
        val h = store.h!!; store.h = null
        assertThrows(IllegalStateException::class.java) { crash.unlock(MASTER) }
        store.h = h; assertEquals(1, store.s.masterAttempts.failures)
    }

    @Test fun recoveryStopsAfterTenWrongCodesUntilMasterIsTyped() {
        val v = created(); v.lock()
        repeat(9) { assertTrue(v.code("zzz9") is Attempt.Wrong); clock.sinceBootMs += 3_600_000 }
        assertEquals(Attempt.RecoveryOff, v.code("zzz9")); clock.sinceBootMs += 3_600_000
        assertEquals(Attempt.RecoveryOff, vault().code(CODE))
        assertEquals(Attempt.RecoveryOff, v.recover(CODE.toCharArray(), "teacup violin 9".toCharArray()))
        assertEquals(Attempt.Success, v.unlock(MASTER)); assertEquals(Attempt.Success, v.code(CODE))
    }

    @Test fun fingerprintUnlockNeedsTheReleasedKey() {
        val hw = Phone(); val v = created(); val k = v.keyNow()
        v.turnOnFingerprint { hw.seal(it, "f") }; v.lock()
        assertThrows(WrongKeyException::class.java) { v.unlockWithFingerprint { Phone().open(it, "f") } }
        assertFalse(v.isUnlocked)
        v.unlockWithFingerprint { hw.open(it, "f") }; assertEquals(k, v.keyNow())
    }

    @Test fun masterIsNeededAfterRestartAndEverySevenDays() {
        val v = created(); v.turnOnFingerprint { it.clone() }; val week = 7L * 24 * 3_600_000
        clock.sinceBootMs += week - 1; assertTrue(v.fingerprintAllowedNow)
        clock.sinceBootMs += 1; assertFalse(v.fingerprintAllowedNow)
        assertThrows(IllegalStateException::class.java) { v.unlockWithFingerprint { it } }
        v.unlock(MASTER); assertTrue(v.fingerprintAllowedNow)
        clock.bootCount++; assertFalse(v.fingerprintAllowedNow)
    }

    @Test fun cantCreateTwice() {
        val v = created()
        assertThrows(IllegalStateException::class.java) { v.create(MASTER.toCharArray(), CODE.toCharArray()) }
    }
}
