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

    private class Store : VaultStore, ItemStore {
        val rows = LinkedHashMap<String, ItemRecord>()
        override fun heads() = rows.values.map { ItemHead(it.id, it.lock, it.summary) }
        override fun item(id: String) = rows[id]
        override fun saveItem(record: ItemRecord) { rows[record.id] = record }
        override fun deleteItem(id: String) { rows.remove(id) }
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
    /** The first [ends] scans end that way; every later one succeeds. */
    private class Finger : FingerprintPort {
        var status = FingerprintStatus.READY; val titles = mutableListOf<String>(); val ends = ArrayDeque<ScanEnd>()
        val asked get() = titles.size
        val chips = mutableMapOf<FingerprintUse, Chip>(); val dead = mutableSetOf<FingerprintUse>()
        /** What happens when the owner adds a fingerprint to the phone. */
        fun enroll() { dead += FingerprintUse.entries }
        override fun status() = status
        override fun works(use: FingerprintUse, sealed: ByteArray) = use !in dead
        override fun turnOn(use: FingerprintUse, title: String, onReleased: (seal: (ByteArray) -> ByteArray) -> Unit, onFail: (ScanEnd) -> Unit) {
            titles += title; ends.removeFirstOrNull()?.let { return onFail(it) }
            val chip = Chip(); chips[use] = chip; dead -= use; onReleased { chip.seal(it, "f") }
        }
        override fun unlock(use: FingerprintUse, title: String, other: String, sealed: ByteArray, onReleased: (open: (ByteArray) -> ByteArray) -> Unit, onChanged: () -> Unit, onFail: (ScanEnd) -> Unit) {
            if (use in dead) return onChanged()
            titles += title; ends.removeFirstOrNull()?.let { return onFail(it) }
            onReleased { chips[use]!!.open(it, "f") }
        }
    }

    private val store = Store(); private val clock = Clock(); private val finger = Finger()
    private val vault = Vault(store, Chip(), clock, KdfParams(64, 1, 1))
    private val items = Items(vault, store)
    private val copied = mutableListOf<Pair<String, Boolean>>()
    private val locked = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private lateinit var model: AppModel
    private val tools = object : TestTools {
        override var screenshotsAllowed = false
        override fun measureUnlock(done: (Long) -> Unit) = done(850)
        override fun eraseVault() {}
    }

    private fun lock() { vault.lock(); locked.tryEmit(Unit) }
    private fun launch(textScale: Float = 1f) {
        model = AppModel(vault, items, Dispatchers.Unconfined, { t, secret -> copied += t to secret }).apply { fingerprint = finger; start({ vault.onAppStart() }, locked); onResume() }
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
    private fun hidden(text: String) = rule.onAllNodes(hasText(text, substring = true)).assertCountEquals(0)
    private fun back() { rule.runOnIdle { model.back() }; rule.waitForIdle() }
    private fun idle(seconds: Long) { rule.waitForIdle(); org.robolectric.shadows.ShadowLooper.idleMainLooper(seconds, java.util.concurrent.TimeUnit.SECONDS); rule.waitForIdle() }
    private fun content(title: String, type: String, vararg values: Pair<String, String>) = ItemTypes.find(type)!!.let { t -> ItemContent(title, t.id, t.name, t.icon, values.map { (n, v) -> Field(n, t.fields.first { it.name == n }.kind, v) }) }
    private fun samples() {
        ready(); vault.unlock(PW.toCharArray())
        items.save(null, content("Home Wi-Fi", "wifi", "Network name" to "SampleHome_5G", "Password" to "chai-and-biscuits"))
        items.save(null, content("Personal email", "email", "Email address" to "asha@example.com", "Password" to "Mango-River-42"))
        items.save(null, content("Savings account", "bank", "Bank name" to "Example Bank", "Account number" to "000123456789", "IFSC" to "ABCD0123456", "Login password" to "Teal!Kite-88"))
        items.save(null, content("Travel card", "card", "Card number" to "4111 1111 1111 1111", "Expiry (MM/YY)" to "08/29", "CVV" to "123"))
        items.save(null, content("Electricity bill login", "login", "Username" to "asha.sample", "Password" to "Bright-Fan-309"))
        items.save(null, content("Clinic portal", "note", "Note text" to "Sample hidden note."), hidden = true, nickname = "Blue folder")
        vault.lock()
    }
    private fun openVault(scale: Float = 1f) { launch(scale); type("Master password", PW); tap("Unlock") }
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
        tap("Turn on fingerprint"); assertEquals(Screen.HOME, screen); assertTrue(vault.fingerprintOn); see("Add your first item"); shot("05-home")
        tap("Lock now"); assertEquals(Screen.UNLOCK, screen); assertFalse(vault.isUnlocked)
        assertEquals("Lock now must not ask for a fingerprint straight away", listOf("Turn on fingerprint"), finger.titles); shot("06-unlock")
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
        ready(); vault.unlock(PW.toCharArray()); vault.turnOnFingerprint { finger.chips.getOrPut(FingerprintUse.APP) { Chip() }.seal(it, "f") }; vault.lock()
        launch(); assertTrue("opens by itself", vault.isUnlocked); assertEquals(1, finger.asked)
        clock.bootCount++; lock(); rule.waitForIdle()
        assertFalse(vault.isUnlocked); assertEquals(1, finger.asked); see("needed after a restart"); shot("16-after-restart")
    }

    @Test fun addedFingerprintTurnsItOff() {
        ready(); vault.unlock(PW.toCharArray()); vault.turnOnFingerprint { finger.chips.getOrPut(FingerprintUse.APP) { Chip() }.seal(it, "f") }; vault.lock(); finger.enroll()
        launch(); see("Fingerprint was turned off"); shot("17-changed"); assertFalse(vault.fingerprintOn); assertFalse(vault.isUnlocked)
    }

    @Test fun phoneWithoutFingerprint() {
        finger.status = FingerprintStatus.NOT_SET_UP; ready(); launch(); type("Master password", PW); tap("Unlock"); tap("Settings")
        see("No fingerprint is set up"); rule.onNode(isToggleable()).assertIsNotEnabled()
    }

    @Test fun addACardFromTheEmptyList() {
        ready(); openVault(); tap("Add first item"); shot("40-types"); tap("Card")
        tap("Save"); see("Add a title before saving."); type("Title", "Travel card"); tap("Save"); see("Add “Card number” before saving."); shot("41-form")
        type("Card number", "4111111111111112"); hidden("Add “Card number”"); type("Expiry (MM/YY)", "1329"); type("CVV", "123")
        see("card number doesn’t look right"); see("Banks generally advise"); hidden("Prepaid")
        rule.onNodeWithContentDescription("Name on card").performClick(); see("Check the month and year"); shot("42-warnings")
        type("Expiry (MM/YY)", "0829"); hidden("Check the month and year")
        tap("More fields"); tap("Debit")
        tap("Add another field"); shot("43-add-field"); tap("Add field"); see("Give the field a name"); type("Field name", "cvv"); tap("Add field"); see("already has a field")
        type("Field name", "Limit ** note"); tap("Number"); tap("Add field"); type("Limit ** note", "5000")
        tap("Save"); see("Use a stronger lock?"); shot("43b-stronger"); tap("Choose a lock"); assertEquals(Screen.EDIT_ITEM, screen); shot("43c-locks")
        tap("Save"); tap("Keep Standard"); assertEquals(Screen.HOME, screen); see("Item saved"); see("Travel card")
        tap("Travel card"); assertEquals(Screen.ITEM, screen); see("•••• •••• •••• 1112"); see("Debit"); see("Limit ** note"); hidden("4111111111111112"); see("08/29"); shot("44-details")
        tap("Show CVV"); see("123"); tap("Hide CVV"); hidden("123")
        tap("Copy CVV"); see("CVV copied. Clears in 30 seconds."); tap("Copy Expiry (MM/YY)"); assertEquals(listOf("123" to true, "08/29" to false), copied)
    }

    @Test fun everyTypeCanBeAddedWithAllItsFields() {
        ready(); openVault()
        for (t in ItemTypes.BUILT_IN) {
            tap(if (store.rows.isEmpty()) "Add first item" else "Add"); tap(t.name); type("Title", "My ${t.id}")
            if (t.fields.any { it.more }) tap("More fields")
            t.fields.forEach { f -> if (f.choices.isNotEmpty()) tap(f.choices[0]) else type(f.name, when (f.kind) { FieldKind.EXPIRY -> "0829"; FieldKind.NUMBER, FieldKind.PIN, FieldKind.CARD -> "123456789012"; else -> "x ${f.name}" }) }
            tap("Save"); if (t.fields.any { it.kind == FieldKind.PIN }) tap("Keep Standard"); assertEquals(t.name, Screen.HOME, screen)
            val saved = items.open(items.list().first { it.title == "My ${t.id}" }.id)!!.content
            assertEquals(t.fields.map { it.name }, saved.fields.map { it.name }); assertTrue(saved.fields.all { it.value.isNotBlank() })
        }
    }

    @Test fun searchAndFilter() {
        samples(); openVault(); shot("45-list")
        for (t in listOf("Blue folder", "Electricity bill login", "Home Wi-Fi", "Personal email", "Savings account", "Travel card")) see(t)
        hidden("Clinic")
        type("Search titles", "clinic"); see("No titles match"); shot("46-none"); type("Search titles", "WI-F"); see("Home Wi-Fi"); hidden("Travel card"); tap("Clear search")
        rule.onNode(hasText("Banking") and SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.Role, androidx.compose.ui.semantics.Role.Tab)).performClick(); rule.waitForIdle()
        see("Savings account"); hidden("Home Wi-Fi"); hidden("Blue folder"); tap("All"); see("Blue folder")
        tap("Blue folder"); see("Clinic portal"); hidden("Sample hidden note"); tap("Show Note text"); see("Sample hidden note.")
    }

    @Test fun editDiscardAndDelete() {
        samples(); openVault(); tap("Travel card"); tap("Edit"); back(); assertEquals("nothing changed, so no question", Screen.ITEM, screen)
        tap("Edit"); shot("47-edit"); type("Title", "Holiday card"); tap("Back"); see("Save your changes?"); shot("48-unsaved"); tap("Discard changes"); see("Travel card")
        tap("Edit"); type("Title", "Holiday card"); tap("Hide title"); type("Nickname", "Red box"); back(); tap("Save"); see("Changes saved"); see("Holiday card")
        back(); see("Red box"); hidden("Holiday card"); assertEquals(6, store.rows.size)
        tap("Red box"); tap("Delete item"); shot("49-delete"); tap("Cancel"); assertEquals(6, store.rows.size)
        tap("Delete item"); rule.onAllNodes(hasText("Delete item") and hasClickAction()).onFirst().performClick(); rule.waitForIdle()
        see("Item deleted"); hidden("Red box"); assertEquals(5, store.rows.size)
    }

    // ---- locks ----

    private val key = "quiet lantern 5"
    private fun newNote(title: String, lock: String, backup: String? = null) {
        tap(if (store.rows.isEmpty()) "Add first item" else "Add"); tap("Secure note"); type("Title", title); type("Note text", "row two of $title"); tap(lock); backup?.let(::tap); tap("Save")
    }
    private fun chooseKey(k: String = key) { type("Unique key", k); type("Type the key again", k); tap("I understand"); tap("Save key") }
    private fun opened(title: String) { assertEquals(Screen.ITEM, screen); see(title); assertNotNull(model.ui.value.open) }
    private fun lockOf(title: String) = model.ui.value.items!!.first { it.title == title }.lock
    private fun button(t: String) { rule.onAllNodes(hasText(t) and hasClickAction()).onLast().performClick(); rule.waitForIdle() }

    @Test fun masterPasswordItem() {
        ready(); openVault(); newNote("Bank locker", "Master password"); see("Confirm your master password"); shot("60a-confirm-master")
        type("Master password", "wrong password"); tap("Save item"); see("4 tries left"); assertTrue(store.rows.isEmpty())
        type("Master password", PW); tap("Save item"); see("Item saved"); assertEquals(ItemLock.MASTER, lockOf("Bank locker"))
        tap("Bank locker"); assertEquals(Screen.HOME, screen); see("asks for it every time"); tap("Open item"); see("Type your master password."); type("Master password", PW); tap("Open item"); opened("Bank locker")
        back(); assertNull(model.ui.value.open); tap("Bank locker"); see("Master password needed")
        repeat(5) { type("Master password", "wrong password"); tap("Open item") }; see("Wait 30 seconds"); shot("60b-wait"); assertEquals(0, model.ui.value.items!!.count { it.damaged })
        rule.onNode(hasText("Open item") and hasClickAction()).assertIsNotEnabled()
    }

    @Test fun uniqueKeyItem() {
        ready(); openVault(); newNote("Family locker", "Unique key"); see("The master password and recovery code can’t open it"); shot("61a-new-key")
        type("Unique key", "short"); tap("Save key"); see("at least 8"); type("Unique key", key); type("Type the key again", "$key!"); tap("Save key"); see("don’t match")
        type("Type the key again", key); tap("Save key"); see("Tick the box"); tap("I understand")
        type("Unique key", PW); type("Type the key again", PW); tap("Save key"); see("different from your master password"); assertTrue(store.rows.isEmpty())
        type("Unique key", key); type("Type the key again", key); tap("Save key"); see("Item saved")
        tap("Family locker"); shot("61b-open"); type("Unique key", PW); tap("Open item"); see("Wrong unique key. 4 tries left"); assertEquals(0, store.s.masterAttempts.failures)
        type("Unique key", key); tap("Open item"); opened("Family locker"); shot("61c-item")
        tap("Edit"); type("Note text", "row three"); tap("Save"); see("Changes saved"); assertEquals("editing doesn't ask again", ItemLock.UNIQUE, model.ui.value.open!!.lock)
        tap("Change lock"); shot("61d-change"); tap("Change unique key"); type("Unique key", "wrong key 99"); tap("Continue"); see("Wrong unique key"); type("Unique key", key); tap("Continue"); chooseKey("brave copper 8"); see("Unique key changed")
        back(); tap("Family locker"); repeat(5) { type("Unique key", key); tap("Open item") }; see("Wait 30 seconds"); clock.sinceBootMs += 30_000; tap("Close")
        tap("Family locker"); type("Unique key", "brave copper 8"); tap("Open item"); opened("Family locker"); tap("Show Note text"); see("row three")
    }

    @Test fun forgottenKeyItemCanBeDeleted() {
        ready(); openVault(); newNote("Family locker", "Unique key"); chooseKey(); tap("Family locker"); tap("Forgot the key? Delete this item"); see("will be gone for good"); shot("61e-delete")
        type("Master password", "wrong password"); tap("Delete item"); see("4 tries left"); assertEquals(1, store.rows.size)
        type("Master password", PW); tap("Delete item"); see("Item deleted"); assertTrue(store.rows.isEmpty())
    }

    @Test fun fingerprintItemWithMasterBackup() {
        ready(); openVault(); newNote("Email", "Fingerprint"); see("It’s the backup"); type("Master password", PW); tap("Continue"); see("Item saved"); assertEquals(listOf("Lock with your fingerprint"), finger.titles)
        newNote("Second", "Fingerprint"); see("Item saved"); assertEquals("the second needs only a scan", 2, finger.asked); shot("62a-list")
        tap("Email"); opened("Email"); assertEquals("Open “Email”", finger.titles.last()); see("Backup: master password"); shot("62b-item"); back()
        finger.ends += ScanEnd(null, useOther = false); tap("Email"); assertEquals(Screen.HOME, screen); assertNull("backing out asks nothing", model.ui.value.sheet)
        finger.ends += ScanEnd("Too many fingerprint tries."); tap("Email"); see("Too many fingerprint tries. Open “Email” with its backup."); shot("62c-backup"); type("Master password", PW); tap("Open item"); opened("Email"); assertNull(model.ui.value.sheet); back()
        finger.status = FingerprintStatus.NOT_SET_UP; tap("Email"); see("isn’t available right now"); type("Master password", PW); tap("Open item"); opened("Email")
    }

    @Test fun fingerprintItemWithUniqueKeyBackup() {
        ready(); openVault(); newNote("Email", "Fingerprint", "Unique key as backup"); shot("63a-backup-key"); see("you lose this phone"); chooseKey(); see("Item saved"); assertEquals(ItemLock.FINGERPRINT_UNIQUE, lockOf("Email"))
        tap("Email"); opened("Email"); see("Backup: unique key"); tap("Change lock"); shot("63b-change")
        tap("Change unique key"); see("Create a backup key"); chooseKey("brave copper 8"); see("Unique key changed"); back()
        finger.ends += ScanEnd(null); tap("Email"); see("Unique key needed"); type("Unique key", key); tap("Open item"); see("Wrong unique key"); type("Unique key", "brave copper 8"); tap("Open item"); opened("Email")
    }

    @Test fun cancelledScanSavesNothingAndKeepsTheForm() {
        ready(); openVault(); finger.ends += ScanEnd(null, false); newNote("Email", "Fingerprint", "Unique key as backup"); chooseKey()
        assertEquals(Screen.EDIT_ITEM, screen); assertTrue(store.rows.isEmpty()); assertEquals("Email", model.ui.value.draft!!.title.text.toString())
        finger.ends += ScanEnd("Fingerprint didn’t work."); tap("Save"); chooseKey(); see("Nothing was saved. Try again."); shot("63c-failed")
        tap("Save"); chooseKey(); see("Item saved")
    }

    /** L6. */
    @Test fun newFingerprintOnThePhone() {
        ready(); openVault(); newNote("One", "Fingerprint"); type("Master password", PW); tap("Continue"); newNote("Two", "Fingerprint")
        newNote("Three", "Fingerprint", "Unique key as backup"); chooseKey(); newNote("Four", "Fingerprint", "Unique key as backup"); chooseKey()
        finger.enroll(); tap("One"); see("the fingerprints on this phone changed"); type("Master password", PW); tap("Open item"); see("Turn fingerprint back on?"); shot("64a-back-on"); tap("Turn on fingerprint"); see("Fingerprint turned back on"); opened("One"); back()
        tap("Two"); opened("Two"); back()
        for (t in listOf("Three", "Four")) { tap(t); see("the fingerprints on this phone changed"); type("Unique key", key); tap("Open item"); tap("Turn on fingerprint"); see("turned back on"); back(); tap(t); opened(t); back() }
        tap("One"); opened("One")
    }

    @Test fun settingsTurnsFingerprintBackOnForItemsToo() {
        ready(); vault.unlock(PW.toCharArray()); val k = Chip(); finger.chips[FingerprintUse.APP] = k; vault.turnOnFingerprint { k.seal(it, "f") }; vault.lock()
        finger.ends += ScanEnd(null, false); openVault(); newNote("One", "Fingerprint"); type("Master password", PW); tap("Continue")
        finger.enroll(); rule.runOnIdle { model.lockNow(::lock) }; tap("Use fingerprint"); see("Fingerprint was turned off"); tap("OK"); type("Master password", PW); tap("Unlock")
        tap("Settings"); tap("Unlock with fingerprint"); type("Master password", PW); tap("Continue"); assertEquals(listOf("Turn on fingerprint", "Scan again for your items"), finger.titles.takeLast(2)); assertTrue(vault.fingerprintOn)
        back(); tap("One"); opened("One")
    }

    @Test fun changingLocks() {
        samples(); openVault(); tap("Home Wi-Fi"); tap("Change lock"); tap("Save lock"); assertEquals("same lock, nothing asked", Screen.ITEM, screen)
        tap("Change lock"); button("Master password"); tap("Save lock"); type("Master password", PW); tap("Save item"); see("Lock changed"); opened("Home Wi-Fi"); assertEquals(ItemLock.MASTER, model.ui.value.open!!.lock)
        tap("Delete item"); see("Type your master password to confirm"); tap("Close"); tap("Change lock"); tap("Standard"); tap("Save lock"); back(); tap("Home Wi-Fi"); opened("Home Wi-Fi")
        tap("Edit"); tap("Unique key"); tap("Save"); chooseKey(); see("Changes saved"); back(); tap("Home Wi-Fi"); see("Unique key needed")
    }

    @Test fun lockChoicesWithoutAFingerprint() {
        finger.status = FingerprintStatus.NOT_SET_UP; ready(); openVault(); tap("Add first item"); tap("Wi-Fi"); see("Not available. No fingerprint is set up"); rule.onNode(hasText("Fingerprint") and hasClickAction()).assertIsNotEnabled()
        rule.onNode(hasText("Unique key") and hasClickAction()).performScrollTo(); shot("65-no-finger")
    }

    @Test fun lockedItemsCloseAndClearTheirKeys() {
        ready(); openVault(); newNote("Bank locker", "Master password"); type("Master password", PW); tap("Save item")
        fun open(): OpenItem { tap("Bank locker"); type("Master password", PW); tap("Open item"); return model.ui.value.open!! }
        fun closed(i: OpenItem) = assertThrows(IllegalStateException::class.java) { items.save(i, i.content) }
        open().let { back(); closed(it) }; open().let { idle(61); assertEquals(Screen.HOME, screen); closed(it) }
        open().let { tap("Change lock"); rule.runOnIdle { model.onLeave() }; rule.waitForIdle(); assertEquals(Screen.HOME, screen); closed(it) }
        open().let { i -> tap("Edit"); lock(); rule.waitForIdle(); assertEquals(Screen.UNLOCK, screen); vault.unlock(PW.toCharArray()); closed(i) }
    }

    @Test fun damagedLockedItem() {
        ready(); openVault(); newNote("Bank locker", "Master password"); type("Master password", PW); tap("Save item"); val r = store.rows.values.first(); store.rows[r.id] = r.copy(contents = r.contents.clone().also { it[20] = (it[20] + 1).toByte() })
        tap("Bank locker"); type("Master password", PW); tap("Open item"); see("damaged or was changed"); tap("Delete this item"); type("Master password", PW); tap("Delete item"); assertTrue(store.rows.isEmpty())
    }

    @Test fun lockScreensInDarkMode() {
        RuntimeEnvironment.setQualifiers("+night"); ready(); openVault(); newNote("Email", "Fingerprint", "Unique key as backup"); shot("66a-dark-key"); chooseKey(); tap("Email"); shot("66b-dark-item"); tap("Change lock"); shot("66c-dark-change")
    }

    @Test fun lockScreensWithVeryLargeText() {
        RuntimeEnvironment.setQualifiers("+w360dp-h740dp"); ready(); openVault(2f); newNote("Email", "Fingerprint", "Unique key as backup"); shot("67a-big-key"); chooseKey(); tap("Email"); shot("67b-big-item"); tap("Change lock"); shot("67c-big-change"); back(); back()
        finger.ends += ScanEnd(null); tap("Email"); shot("67d-big-ask")
    }

    @Test fun openItemsCloseByThemselves() {
        samples(); openVault(); tap("Home Wi-Fi"); idle(59); assertEquals(Screen.ITEM, screen)
        rule.runOnIdle { model.touched() }; idle(59); assertEquals("a touch restarts the time", Screen.ITEM, screen); idle(2); assertEquals(Screen.HOME, screen); assertNull(model.ui.value.open)
        tap("Home Wi-Fi"); rule.runOnIdle { model.onLeave() }; rule.waitForIdle(); assertEquals("leaving the app closes it", Screen.HOME, screen)
        tap("Home Wi-Fi"); tap("Edit"); type("Title", "Changed"); rule.runOnIdle { model.onLeave() }; idle(290); assertEquals("a form stays", Screen.EDIT_ITEM, screen)
        idle(11); assertEquals(Screen.HOME, screen); assertNull(model.ui.value.draft); see("Home Wi-Fi")
    }

    @Test fun lockingClearsItemsAndForms() {
        samples(); openVault(); type("Search titles", "home"); tap("Home Wi-Fi"); tap("Edit"); type("Title", "Changed")
        val draft = model.ui.value.draft!!; lock(); rule.waitForIdle()
        assertEquals(Screen.UNLOCK, screen); val ui = model.ui.value
        assertNull(ui.items); assertNull(ui.open); assertNull(ui.draft); assertEquals("", model.search.text.toString()); assertEquals("", draft.title.text.toString())
        type("Master password", PW); tap("Unlock"); see("Home Wi-Fi"); see("Travel card"); hidden("Changed")
    }

    @Test fun damagedItemGivesAClearMessage() {
        samples(); val r = store.rows.values.first(); store.rows[r.id] = r.copy(contents = r.contents.clone().also { it[20] = (it[20] + 1).toByte() })
        openVault(); tap("Home Wi-Fi"); see("damaged or was changed"); assertEquals(Screen.HOME, screen); shot("50-damaged"); tap("Delete this item"); assertEquals(5, store.rows.size); hidden("Home Wi-Fi")
    }

    @Test fun itemsInDarkMode() {
        RuntimeEnvironment.setQualifiers("+night"); samples(); openVault(); shot("51-dark-list"); tap("Travel card"); shot("52-dark-details"); tap("Edit"); shot("53-dark-form"); back(); back(); tap("Add"); shot("54-dark-types")
    }

    @Test fun itemsWithVeryLargeText() {
        RuntimeEnvironment.setQualifiers("+w360dp-h740dp"); samples(); openVault(2f); shot("55-big-list"); tap("Add"); shot("56-big-types"); tap("Banking"); shot("57-big-form"); back(); back()
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Travel card")); tap("Travel card"); shot("58-big-details")
    }

    @Test fun thousandItemsShowAndFilter() {
        ready(); vault.unlock(PW.toCharArray()); repeat(1000) { items.save(null, content("Item %04d".format(it), "login", "Password" to "x")) }; vault.lock()
        openVault(); see("Item 0000"); hidden("Item 0999"); shot("59-long-list")
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Item 0500")); shot("60-scrolled"); rule.onNode(hasScrollToNodeAction()).performScrollToIndex(0)
        type("Search titles", "0999"); see("Item 0999")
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
