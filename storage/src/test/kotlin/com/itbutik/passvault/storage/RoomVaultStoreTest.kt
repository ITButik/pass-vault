package com.itbutik.passvault.storage

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.itbutik.passvault.core.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class RoomVaultStoreTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val clock = object : DeviceClock { override val bootCount = 1; override val sinceBootMs = 5L }
    private val phone = object : HardwareKey {
        val key = Key256.random()
        override fun seal(plain: ByteArray, context: String) = Crypto.seal(key, plain, context)
        override fun open(sealed: ByteArray, context: String) = Crypto.open(key, sealed, context)
    }
    private fun <T> background(f: () -> T): T { var r: Result<T>? = null; Thread { r = runCatching(f) }.apply { start(); join() }; return r!!.getOrThrow() }

    @Test fun vaultSurvivesClosingTheApp() = background {
        fun vault() = RoomVaultStore.open(context).let { it.load(); it to Vault(it, phone, clock, KdfParams(64, 1, 1)) }
        val (store, v) = vault()
        assertFalse(v.exists)
        v.create("mango river 42".toCharArray(), "k7m2".toCharArray())
        v.setAutoLock(0); v.turnOnFingerprint { it.clone() }; v.lock()
        assertTrue(v.unlock("wrong wrong 1".toCharArray()) is Attempt.Wrong)

        val (_, again) = vault()
        assertTrue(again.exists); assertTrue(again.fingerprintOn)
        assertEquals(0L, again.state.autoLockMs); assertEquals(1, again.state.masterAttempts.failures)
        assertEquals(Attempt.Success, again.checkRecoveryCode("k7m2".toCharArray()))
        assertEquals(Attempt.Success, again.unlock("mango river 42".toCharArray()))

        // Nothing typed can be found in the saved files.
        context.getDatabasePath("vault.db").parentFile!!.listFiles()!!.filter { it.isFile }.forEach { f ->
            val text = f.readText(Charsets.ISO_8859_1)
            assertFalse(text.contains("mango river")); assertFalse(text.contains("k7m2"))
        }
        store.eraseAll(); assertFalse(v.exists)
    }
}
