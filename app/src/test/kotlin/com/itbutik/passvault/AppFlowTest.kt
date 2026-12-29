package com.itbutik.passvault

import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.itbutik.passvault.core.*
import com.itbutik.passvault.ui.AppScreens
import com.itbutik.passvault.ui.TestTools
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val PW = "mango river 42"
private const val PW2 = "teacup violin 9"
private const val CODE = "k7m2"

/** Drives the real screens and vault rules, with stand-ins only for the phone's hardware. Pictures go to app/build/shots. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w390dp-h800dp-xhdpi", application = android.app.Application::class)
class AppFlowTest {
    @get:Rule val rule = createComposeRule()

    private class Store : VaultStore {
        var h: VaultHeader? = null; var s = VaultState()
        override fun header() = h
        override fun saveHeader(header: VaultHeader) { h = header }
        override fun state() = s
        override fun saveState(state: VaultState) { s = state }
    }
    private class Clock(override var bootCount: Int = 1, override var sinceBootMs: Long = 1000) : DeviceClock
    private class Chip : HardwareKey {
        val key = Key256.random()
        override fun seal(plain: ByteArray, context: String) = Crypto.seal(key, plain, context)
        override fun open(sealed: ByteArray, context: String) = Crypto.open(key, sealed, context)
    }
    private class Finger : FingerprintPort {
        var status = FingerprintStatus.READY; var changed = false; var asked = 0; var autoYes = true
        val chip = Chip()
        override fun status() = status
        override fun turnOn(onReleased: (seal: (ByteArray) -> ByteArray) -> Unit, onFail: (String?) -> Unit) = onReleased { chip.seal(it, "f") }
        override fun unlock(sealed: ByteArray, onReleased: (open: (ByteArray) -> ByteArray) -> Unit, onChanged: () -> Unit, onFail: (String?) -> Unit) {
            asked++
            if (changed) onChanged() else if (autoYes) onReleased { chip.open(it, "f") } else onFail(null)
        }
    }

    private val store = Store(); private val clock = Clock(); private val finger = Finger()
    private val vault = Vault(store, Chip(), clock, KdfParams(64, 1, 1))
    private val locked = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private lateinit var model: AppModel
    private val tools = object : TestTools {
        override var screenshotsAllowed = false
        override fun measureUnlock(done: (Long) -> Unit) = done(850)
        override fun eraseVault() {}
    }

    private fun lock() { vault.lock(); locked.tryEmit(Unit) }
    private fun launch(textScale: Float = 1f) {
        model = AppModel(vault, Dispatchers.Unconfined).apply { fingerprint = finger; start({ vault.onAppStart() }, locked); onResume() }
        rule.setContent {
            val ui by model.ui.collectAsState()
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, textScale)) { AppScreens(ui, model, { model.lockNow(::lock) }, tools) }
        }
    }
    private fun ready() { vault.create(PW.toCharArray(), CODE.toCharArray()); vault.lock() }
    private fun tap(text: String) { rule.onNode(hasClickAction() and (hasText(text) or hasContentDescription(text))).let { n -> runCatching { n.performScrollTo() }; n.performClick() }; rule.waitForIdle() }
    private fun type(label: String, text: String) { rule.onNode(hasSetTextAction() and hasContentDescription(label)).run { performTextClearance(); performTextInput(text) }; rule.waitForIdle() }
    private fun see(text: String) { rule.onAllNodes(hasText(text, substring = true)).onFirst().assertExists("Not on screen: $text") }
    private fun shot(name: String) {
        rule.waitForIdle()
        val b = rule.onRoot().captureToImage().asAndroidBitmap()
        File("build/shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private val screen get() = model.ui.value.screen

    @Test fun setUpFromTheBeginning() {
        launch(); shot("01-welcome")
        tap("Get started")
        type("Master password", "short"); tap("Continue"); see("Too short"); assertEquals(Screen.NEW_MASTER, screen)
        type("Master password", PW); type("Type it again", PW2); tap("Continue"); see("don’t match"); shot("02-master-error")
        type("Type it again", PW); tap("Continue")
        type("Recovery code", "1234"); type("Type the code again", "1234"); tap("Continue"); see("Too easy"); assertFalse(vault.exists)
        shot("03-recovery")
        type("Recovery code", CODE); type("Type the code again", CODE); tap("Continue"); shot("04-fingerprint")
        tap("Turn on fingerprint"); assertEquals(Screen.HOME, screen); assertTrue(vault.fingerprintOn); shot("05-home")
        tap("Lock now"); assertEquals(Screen.UNLOCK, screen); assertFalse(vault.isUnlocked)
        assertEquals("Lock now must not ask for a fingerprint straight away", 0, finger.asked); shot("06-unlock")
        tap("Use fingerprint"); assertTrue(vault.isUnlocked)
    }

    @Test fun wrongPasswordsCountDownThenWait() {
        ready(); launch()
        type("Master password", "nope nope 11"); tap("Unlock"); see("Wrong master password. 4 tries left before a 30-second wait.")
        repeat(3) { tap("Unlock") }; see("1 try left")
        tap("Unlock"); see("Wait 30 seconds"); shot("07-wait")
        rule.onNodeWithText("Unlock").assertIsNotEnabled()
    }

    @Test fun forgottenMasterPassword() {
        ready(); launch(); tap("Forgot it? Use recovery code"); shot("08-recover")
        type("Recovery code", "zz99"); tap("Continue"); see("Wrong recovery code. 4 tries left")
        type("Recovery code", CODE); tap("Continue"); assertFalse(vault.isUnlocked)
        type("New master password", PW2); type("Type it again", PW2); shot("09-new-master"); tap("Continue")
        assertEquals(Screen.HOME, screen); vault.lock()
        assertEquals(Attempt.Success, vault.unlock(PW2.toCharArray()))
    }

    @Test fun recoveryCodeStopsAfterTenTries() {
        ready(); repeat(10) { vault.checkRecoveryCode("zz99".toCharArray()); clock.sinceBootMs += 3_600_000 }
        launch(); tap("Forgot it? Use recovery code"); see("stopped working after 10 wrong tries"); shot("10-recovery-off")
    }

    @Test fun settings() {
        ready(); launch(); type("Master password", PW); tap("Unlock"); tap("Settings"); shot("11-settings")
        tap("Change master password"); type("Current master password", PW); type("New master password", PW2); type("Type it again", PW2); shot("12-change-master"); tap("Change password")
        assertEquals(Screen.SETTINGS, screen)
        tap("Change recovery code"); type("Master password", PW2); type("Recovery code", "p3x8"); type("Type the code again", "p3x8"); tap("Save new code")
        assertEquals(Attempt.Success, vault.checkRecoveryCode("p3x8".toCharArray()))
        tap("Lock automatically"); shot("13-auto-lock"); tap("5 minutes"); assertEquals(300_000L, store.s.autoLockMs)
        tap("Unlock with fingerprint"); type("Master password", PW2); shot("14-fingerprint-sheet"); tap("Continue"); assertTrue(vault.fingerprintOn)
        tap("Unlock with fingerprint"); assertFalse(vault.fingerprintOn)
        repeat(7) { rule.onNode(hasText("Pass Vault ", substring = true) and hasClickAction()).performClick() }; tap("Password check speed"); shot("15-tools")
    }

    @Test fun lockingClosesPrivateScreens() {
        ready(); launch(); type("Master password", PW); tap("Unlock"); tap("Settings"); tap("Change master password")
        type("Current master password", PW); lock(); rule.waitForIdle()
        assertEquals(Screen.UNLOCK, screen)
    }

    @Test fun fingerprintIsOfferedOnReturnButNotAfterARestart() {
        ready(); vault.unlock(PW.toCharArray()); vault.turnOnFingerprint { finger.chip.seal(it, "f") }; vault.lock()
        launch(); assertTrue("opens by itself", vault.isUnlocked); assertEquals(1, finger.asked)
        clock.bootCount++; lock(); rule.waitForIdle()
        assertFalse(vault.isUnlocked); assertEquals(1, finger.asked); see("needed after a restart"); shot("16-after-restart")
    }

    @Test fun addedFingerprintTurnsItOff() {
        ready(); vault.unlock(PW.toCharArray()); vault.turnOnFingerprint { finger.chip.seal(it, "f") }; vault.lock(); finger.changed = true
        launch(); see("Fingerprint was turned off"); shot("17-changed"); assertFalse(vault.fingerprintOn); assertFalse(vault.isUnlocked)
    }

    @Test fun phoneWithoutFingerprint() {
        finger.status = FingerprintStatus.NOT_SET_UP; ready(); launch(); type("Master password", PW); tap("Unlock"); tap("Settings")
        see("No fingerprint is set up"); rule.onNode(isToggleable()).assertIsNotEnabled()
    }

    @Test fun darkMode() {
        RuntimeEnvironment.setQualifiers("+night"); launch(); shot("20-dark-welcome"); tap("Get started"); shot("21-dark-master")
        type("Master password", PW); type("Type it again", PW); tap("Continue"); shot("22-dark-recovery")
        type("Recovery code", CODE); type("Type the code again", CODE); tap("Continue"); tap("Turn on fingerprint"); tap("Settings"); shot("23-dark-settings")
        tap("Lock automatically"); shot("24-dark-sheet")
    }

    @Test fun veryLargeText() {
        RuntimeEnvironment.setQualifiers("+w360dp-h740dp"); launch(2f); shot("30-big-welcome"); tap("Get started"); shot("31-big-master")
        type("Master password", PW); type("Type it again", PW); tap("Continue"); shot("32-big-recovery")
        type("Recovery code", CODE); type("Type the code again", CODE); tap("Continue"); shot("33-big-fingerprint"); tap("Not now"); tap("Settings"); shot("34-big-settings"); tap("Back"); tap("Lock now"); shot("35-big-unlock")
    }
}
