package com.itbutik.passvault

import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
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

    private class Store : VaultStore, ItemStore, TypeStore, BackupStore {
        val ts = LinkedHashMap<String, TypeRecord>()
        override fun types() = ts.values.toList()
        override fun saveType(record: TypeRecord) { ts[record.id] = record }
        override fun deleteType(id: String) { ts.remove(id) }
        override fun replaceAll(header: VaultHeader, state: VaultState, items: List<ItemRecord>, types: List<TypeRecord>) { h = header; s = state; rows.clear(); ts.clear(); items.forEach(::saveItem); types.forEach(::saveType) }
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
    private val types = Types(vault, store)
    private val backups = Backups(vault, items, store, store, store)
    /** Stands in for a file the user picked. */
    private class Disk(var bytes: ByteArray = ByteArray(0), val broken: Boolean = false) : PickedFile {
        var deleted = false
        override fun read() = bytes
        override fun write(bytes: ByteArray) { this.bytes = if (broken) bytes.copyOf(100) else bytes }
        override fun delete() { deleted = true }
    }
    private val picker = object : FilePort {
        var name = ""; var asked = 0
        override fun chooseNew(name: String) { this.name = name; asked++ }
        override fun chooseExisting() { asked++ }
    }
    private val copied = mutableListOf<Pair<String, Boolean>>()
    private val locked = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private lateinit var model: AppModel
    private val tools = object : TestTools {
        override var screenshotsAllowed = false
        override fun measureUnlock(done: (Long) -> Unit) = done(850)
        override fun addItems(done: (Int) -> Unit) = done(1000)
        override fun eraseVault() {}
    }

    private fun lock() { vault.lock(); locked.tryEmit(Unit) }
    private fun launch(textScale: Float = 1f) {
        model = AppModel(vault, items, types, backups, Dispatchers.Unconfined, { t, secret -> copied += t to secret }, { vault.lock(); store.h = null; store.s = VaultState(); store.rows.clear(); store.ts.clear() }).apply { fingerprint = finger; files = picker; start({ vault.onAppStart() }, locked); onResume() }
        rule.setContent {
            val ui by model.ui.collectAsState()
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, textScale)) { AppScreens(ui, model, { model.lockNow(::lock) }, tools) }
        }
    }
    private fun ready() { vault.create(PW.toCharArray(), CODE.toCharArray()); vault.lock() }
    private fun tap(text: String) { rule.onNode(hasClickAction() and (hasText(text) or hasContentDescription(text))).let { n -> runCatching { n.performScrollTo() }; n.performClick() }; rule.waitForIdle() }
    private fun type(label: String, text: String) { rule.onNode(hasSetTextAction() and hasContentDescription(label)).run { performTextClearance(); performTextInput(text) }; rule.waitForIdle() }
    private fun see(text: String) { rule.onAllNodes(hasText(text, substring = true)).onFirst().assertExists("Not on screen: $text") }
    /** U7: every control is at least 48 dp in both directions and says what it is. Runs on every screen that gets a picture. */
    private fun checkControls(name: String) {
        val px = 48 * RuntimeEnvironment.getApplication().resources.displayMetrics.density
        for (n in rule.onAllNodes(hasClickAction() or hasSetTextAction()).fetchSemanticsNodes()) {
            val c = n.config
            val label = (c.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + c.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }).joinToString(" ")
            assertTrue("$name: a control has no label at ${n.boundsInRoot}", label.isNotBlank())
            assertTrue("$name: “$label” is too small: ${n.size}", n.size.width >= px - 1 && n.size.height >= px - 1)
        }
    }
    private fun shot(name: String) {
        rule.waitForIdle(); checkControls(name)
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

    /** Apps with accessibility access must not be able to read what is typed in a password box. */
    @Test fun typedPasswordsAreHiddenFromOtherApps() {
        launch(); tap("Get started"); type("Master password", PW)
        val box = rule.onNodeWithContentDescription("Master password")
        hidden(PW); assertFalse(box.fetchSemanticsNode().config.toString().contains(PW)); box.assert(hasText("•".repeat(PW.length)))
        tap("Show Master password"); box.assert(hasText(PW)); tap("Hide Master password"); hidden(PW)
        type("Type it again", PW); tap("Continue"); assertEquals("masking doesn't change what is typed", Screen.NEW_RECOVERY, screen)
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

    // ---- backup, restore, own types and delete everything ----

    private fun save(d: Disk?) { rule.runOnIdle { model.savePicked(d) }; rule.waitForIdle() }
    private fun pick(d: Disk?) { rule.runOnIdle { model.openPicked(d) }; rule.waitForIdle() }
    private val own = "paper boat 1234"
    private fun backup(d: Disk = Disk()): Disk { type("Backup password", own); type("Type it again", own); tap("Continue"); type("Master password", PW); tap("Choose where to save"); save(d); return d }

    @Test fun makeABackupThenRestoreIt() {
        samples(); openVault(); tap("Settings"); see("Last backup: never"); shot("70a-settings"); tap("Make a backup"); shot("70b-backup")
        type("Backup password", "short"); tap("Continue"); see("Too short"); type("Backup password", own); tap("Continue"); see("don’t match"); assertEquals(0, picker.asked)
        type("Type it again", own); tap("Continue"); see("Approve this backup"); type("Master password", "wrong password"); tap("Choose where to save"); see("4 tries left"); assertEquals(0, picker.asked)
        type("Master password", PW); tap("Choose where to save"); assertTrue(picker.name.matches(Regex("PassVault-\\d{4}-\\d\\d-\\d\\d\\.pvb"))); save(null); see("Backup not saved"); assertEquals(0, store.s.lastBackupAt)
        val bad = Disk(broken = true); backup(bad); see("couldn’t be saved there"); assertTrue(bad.deleted); assertEquals(0, store.s.lastBackupAt)
        val file = backup(); see("6 items saved and checked"); shot("70c-saved"); tap("Done"); assertEquals(Screen.SETTINGS, screen); see("Last backup: today")

        back(); tap("Travel card"); tap("Delete item"); button("Delete item"); assertEquals(5, store.rows.size)
        tap("Settings"); tap("Restore a backup"); shot("71a-restore"); tap("Choose backup file"); pick(null); assertNull(model.ui.value.sheet)
        pick(Disk("a photo".toByteArray())); see("isn’t a Pass Vault backup"); tap("OK"); pick(Disk(file.bytes.copyOf(500))); see("damaged or incomplete"); shot("71b-bad"); tap("OK")
        pick(file); see("Open this backup"); shot("71c-password"); type("Backup password", PW); tap("Open backup"); see("doesn’t open this backup"); type("Backup password", CODE); tap("Open backup"); see("doesn’t open this backup")
        type("Backup password", own); tap("Open backup"); see("Replace your vault?"); see("6 items"); see("5 items, which will be replaced"); shot("71d-replace"); tap("Cancel"); assertEquals(5, store.rows.size)
        pick(file); type("Backup password", own); tap("Open backup"); type("Master password", "wrong password"); tap("Replace my vault"); see("4 tries left"); assertEquals(5, store.rows.size)
        type("Master password", PW); tap("Replace my vault"); see("6 items are back"); shot("71e-restored"); tap("OK"); see("Travel card"); tap("Travel card"); opened("Travel card")
    }

    @Test fun masterPasswordBackupMovesToANewPhone() {
        samples(); openVault(); tap("Settings"); tap("Make a backup"); tap("My master password"); shot("72a-master"); rule.onNodeWithContentDescription("Backup password").assertDoesNotExist()
        tap("Continue"); type("Master password", PW); tap("Choose where to save"); val file = Disk(); save(file); see("6 items saved")
        // A new phone: nothing carried over but the file.
        rule.runOnIdle { store.h = null; vault.lock(); store.rows.clear(); vault.create(PW2.toCharArray(), CODE.toCharArray()); model.go(Screen.RESTORE) }; rule.waitForIdle()
        pick(file); type("Backup password", PW2); tap("Open backup"); see("doesn’t open this backup"); type("Backup password", PW); tap("Open backup"); type("Master password", PW2); tap("Replace my vault"); see("6 items are back"); tap("OK"); tap("Home Wi-Fi"); opened("Home Wi-Fi")
    }

    /** The vault may lock while Android's file picker is open. */
    @Test fun lockingDuringTheFilePickerLosesNothing() {
        samples(); openVault(); tap("Settings"); tap("Make a backup"); type("Backup password", own); type("Type it again", own); tap("Continue"); type("Master password", PW); tap("Choose where to save")
        lock(); rule.waitForIdle(); assertEquals(Screen.UNLOCK, screen); val file = Disk(); save(file); see("6 items saved"); tap("Done"); assertTrue(store.s.lastBackupAt > 0)
        type("Master password", PW); tap("Unlock"); tap("Settings"); tap("Restore a backup"); lock(); rule.waitForIdle(); pick(file); assertEquals(Screen.UNLOCK, screen); assertNull(model.ui.value.sheet)
        type("Master password", PW); tap("Unlock"); assertEquals(Screen.RESTORE, screen); see("Open this backup"); type("Backup password", own); tap("Open backup"); see("Replace your vault?")
        lock(); rule.waitForIdle(); assertEquals(Screen.UNLOCK, screen); type("Master password", PW); tap("Unlock"); assertEquals("not asked again", Screen.HOME, screen); assertEquals(6, store.rows.size)
    }

    @Test fun restoreOffersToTurnFingerprintBackOn() {
        ready(); openVault(); newNote("One", "Fingerprint"); type("Master password", PW); tap("Continue"); tap("Settings"); tap("Make a backup"); val file = backup(); tap("Done"); tap("Restore a backup")
        pick(file); type("Backup password", own); tap("Open backup"); type("Master password", PW); tap("Replace my vault"); see("1 item is back"); shot("73-fingerprint"); tap("Turn on fingerprint now"); type("Master password", PW); tap("Continue")
        assertEquals(listOf("Turn on fingerprint", "Scan again for your items"), finger.titles.takeLast(2)); tap("One"); opened("One"); assertEquals("Open “One”", finger.titles.last())
    }

    @Test fun ownTypes() {
        ready(); openVault(); tap("Add first item"); tap("Make your own type"); shot("74a-new-type"); tap("Save type"); see("Give the type a name"); type("Name", "login"); tap("Save type"); see("already have a type with that name")
        type("Name", "Vehicle"); tap("Icon: Car"); for ((n, k) in listOf("Registration number" to "Text", "Tag PIN" to "Secret (hidden)", "Extra" to "Date")) { tap("Add field"); type("Field name", n); tap(k); button("Add field") }
        tap("Add field"); type("Field name", "EXTRA"); button("Add field"); see("This type already has a field with that name"); tap("Close"); tap("Remove Extra"); shot("74b-type")
        tap("Back"); see("You haven’t saved this type yet"); tap("Save"); see("Type saved"); assertEquals(Screen.TYPES, screen); see("2 fields"); shot("74c-types")
        back(); back(); tap("Add first item"); shot("74d-choose"); tap("Vehicle"); type("Title", "Scooter"); type("Registration number", "XX 01"); type("Tag PIN", "4321"); tap("Save"); see("Scooter"); tap("Vehicle".let { "Scooter" }); see("Registration number"); hidden("4321"); back()
        tap("Settings"); tap("Your own types"); tap("Vehicle"); type("Name", "Bike"); tap("Remove Tag PIN"); tap("Save type"); back(); back(); see("Bike"); tap("Scooter"); see("Tag PIN"); tap("Edit"); rule.onNodeWithContentDescription("Tag PIN").assertExists(); back(); back()
        tap("Settings"); tap("Your own types"); tap("Bike"); tap("Delete this type"); see("keep all their fields"); shot("74e-delete"); tap("Delete type"); see("Type deleted"); see("None yet"); back(); back()
        tap("Scooter"); tap("Edit"); type("Registration number", "XX 02"); tap("Save"); see("XX 02"); see("Tag PIN")
    }

    @Test fun copiedTypeKeepsItsKinds() {
        ready(); openVault(); tap("Settings"); tap("Your own types"); tap("Card"); see("Secret number"); tap("Save type"); see("Card copy"); assertEquals(ItemTypes.find("card")!!.fields, model.ui.value.types.single().fields)
        tap("Card copy"); back(); assertEquals("nothing changed, so no question", Screen.TYPES, screen)
    }

    @Test fun deleteEverything() {
        samples(); openVault(); tap("Settings"); tap("Delete everything"); shot("75-delete-all"); type("Type DELETE to confirm", "delete"); tap("Delete everything"); see("Type your master password.")
        type("Master password", "wrong password"); tap("Delete everything"); see("4 tries left"); assertEquals(6, store.rows.size); type("Type DELETE to confirm", "no"); type("Master password", PW); tap("Delete everything"); see("Type DELETE to confirm."); assertTrue(vault.exists)
        type("Type DELETE to confirm", "DELETE"); tap("Delete everything"); assertEquals(Screen.WELCOME, screen); see("Everything was deleted"); assertFalse(vault.exists); assertFalse(vault.isUnlocked); assertNull(model.ui.value.items); assertTrue(store.rows.isEmpty())
    }

    /** The room left on a phone while its keyboard is open: a swipe must reach the second password box, and it must stay there. */
    @Test fun secondBackupBoxIsReachableAboveTheKeyboard() {
        RuntimeEnvironment.setQualifiers("+w392dp-h540dp"); samples(); openVault(); tap("Settings"); tap("Make a backup"); type("Backup password", own); rule.waitForIdle()
        val box = rule.onNodeWithContentDescription("Type it again")
        rule.onRoot().performTouchInput { swipe(center.copy(y = height * .7f), center.copy(y = height * .3f), 300) }; rule.waitForIdle()
        rule.onRoot().performTouchInput { swipe(center.copy(y = height * .7f), center.copy(y = height * .3f), 300) }; rule.waitForIdle()
        shot("78-keyboard-space"); box.assertIsDisplayed(); val b = box.getBoundsInRoot(); val footer = rule.onNodeWithText("Continue").getBoundsInRoot()
        assertTrue("$b is under the footer $footer", b.bottom <= footer.top)
        rule.mainClock.advanceTimeBy(3000); assertEquals("stays where it was scrolled", b.top, box.getBoundsInRoot().top)
    }

    @Test fun dataScreensInDarkMode() {
        RuntimeEnvironment.setQualifiers("+night"); samples(); openVault(); tap("Settings"); shot("76a-dark-settings"); tap("Make a backup"); shot("76b-dark-backup"); val f = backup(); tap("Done"); tap("Your own types"); shot("76c-dark-types"); tap("New type"); shot("76d-dark-type"); back(); back()
        tap("Restore a backup"); shot("76e-dark-restore"); pick(f); type("Backup password", own); tap("Open backup"); shot("76f-dark-replace"); back(); back(); tap("Delete everything"); shot("76g-dark-delete")
    }

    @Test fun dataScreensWithVeryLargeText() {
        RuntimeEnvironment.setQualifiers("+w360dp-h740dp"); samples(); openVault(2f); tap("Settings"); shot("77a-big-settings"); tap("Make a backup"); shot("77b-big-backup"); val f = backup(); shot("77c-big-saved"); tap("Done"); tap("Your own types"); tap("New type"); shot("77d-big-type"); back(); back()
        tap("Restore a backup"); pick(f); type("Backup password", own); tap("Open backup"); shot("77e-big-replace"); back(); back(); tap("Delete everything"); shot("77f-big-delete")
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
