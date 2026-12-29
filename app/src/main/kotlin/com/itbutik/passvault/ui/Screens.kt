package com.itbutik.passvault.ui

import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.background
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itbutik.passvault.AppModel
import com.itbutik.passvault.BuildConfig
import com.itbutik.passvault.FingerprintStatus
import com.itbutik.passvault.Screen
import com.itbutik.passvault.Sheet
import com.itbutik.passvault.Ui
import com.itbutik.passvault.core.Rules
import com.itbutik.passvault.typed
import kotlinx.coroutines.delay

/** Hidden tools, present in test builds only. */
interface TestTools {
    var screenshotsAllowed: Boolean
    fun measureUnlock(done: (Long) -> Unit)
    /** Adds 1,000 made-up items, to check speed (Q1). */
    fun addItems(done: (Int) -> Unit)
    fun eraseVault()
}

private const val FACE_NOTE = "Your phone checks the finger. If your phone also accepts your face, remove face unlock in the phone’s settings to allow fingerprint only."

@Composable
fun AppScreens(ui: Ui, model: AppModel, lock: () -> Unit, tools: TestTools?) = PrivateKeyboard { Backdrop {
    Box(if (ui.sheet != null) Modifier.clearAndSetSemantics {} else Modifier) {
        key(ui.screen) {
            when (ui.screen) {
                Screen.LOADING -> {}
                Screen.WELCOME -> Welcome(model)
                Screen.NEW_MASTER -> NewMaster(ui, model)
                Screen.NEW_RECOVERY -> NewRecovery(ui, model)
                Screen.SETUP_FINGERPRINT -> SetupFingerprint(ui, model)
                Screen.UNLOCK -> Unlock(ui, model)
                Screen.RECOVER -> Recover(ui, model)
                Screen.RECOVER_MASTER -> RecoverMaster(ui, model)
                Screen.HOME -> ItemList(ui, model, lock)
                Screen.CHOOSE_TYPE -> ChooseType(ui, model)
                Screen.EDIT_ITEM -> ui.draft?.let { ItemForm(it, ui, model) }
                Screen.ITEM -> ui.open?.let { ItemDetails(it, model) }
                Screen.CHANGE_LOCK -> ui.open?.let { ChangeLock(it, ui, model) }
                Screen.SETTINGS -> Settings(ui, model, tools)
                Screen.CHANGE_MASTER -> ChangeMaster(ui, model)
                Screen.CHANGE_RECOVERY -> ChangeRecovery(ui, model)
                Screen.BACKUP -> MakeBackup(ui, model)
                Screen.RESTORE -> Restore(ui, model)
                Screen.TYPES -> OwnTypes(ui, model)
                Screen.EDIT_TYPE -> ui.typeDraft?.let { EditType(it, ui, model) }
                Screen.DELETE_ALL -> DeleteAll(ui, model)
            }
        }
    }
    ui.sheet?.let { Sheets(it, ui, model, tools) }
    Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp, 0.dp, 16.dp, 92.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
        ui.message?.let { Text(it, Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0xFF1B1E26)).padding(16.dp, 14.dp), weight = FontWeight.SemiBold, color = Color.White) }
    }
}
}

/** S19: asks the keyboard not to learn from anything typed in the app. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun PrivateKeyboard(content: @Composable () -> Unit) = InterceptPlatformTextInput({ request, next ->
    next.startInputMethod(object : PlatformTextInputMethodRequest {
        override fun createInputConnection(outAttributes: EditorInfo) = request.createInputConnection(outAttributes).also { outAttributes.imeOptions = outAttributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING }
    })
}, content)

/** A typed secret that is cleared when its screen closes. */
@Composable
internal fun rememberSecret(): TextFieldState {
    val s = remember { TextFieldState() }
    DisposableEffect(s) { onDispose { s.clearText() } }
    return s
}

@Composable
private fun Welcome(m: AppModel) = Page("Pass Vault", footer = { Btn("Get started") { m.go(Screen.NEW_MASTER) } }) {
    Steps(1)
    GlassLock(Modifier.align(Alignment.CenterHorizontally).padding(top = 10.dp))
    Heading("Your passwords, only on this phone", Modifier.fillMaxWidth().padding(vertical = 10.dp), TextAlign.Center, 26.sp)
    Text("One master password opens the app. Give your most private items an extra lock of their own.", Modifier.fillMaxWidth().padding(bottom = 18.dp), color = LocalPalette.current.muted, align = TextAlign.Center)
    Card {
        Line(Glyph.LOCK, "Works fully offline", "Nothing ever leaves your phone by itself."); Divider()
        Line(Glyph.KEY, "Extra locks where you want them", "Fingerprint, master password or a unique key."); Divider()
        Line(Glyph.BACKUP, "You keep the backup", "A lost phone without a backup means lost data.")
    }
}

@Composable
internal fun ColumnScope.NewPassword(label: String, first: TextFieldState, second: TextFieldState, onDone: () -> Unit) {
    val p = LocalPalette.current
    SecretField(label, first, last = false)
    val strength by remember { derivedStateOf { Rules.strength(first.typed) } }
    val words = listOf("At least 12 characters. Four unrelated words work well.", "Too short: use at least 12 characters.", "Fair. Longer is safer.", "Good", "Strong")[strength]
    Row(Modifier.fillMaxWidth().clearAndSetSemantics {}, Arrangement.spacedBy(5.dp)) {
        repeat(4) { Box(Modifier.weight(1f).height(7.dp).clip(RoundedCornerShape(4.dp)).background(if (it < strength) p.accent else p.ink.copy(alpha = .16f))) }
    }
    Hint(words, Modifier.padding(top = 6.dp, bottom = 16.dp).semantics { liveRegion = LiveRegionMode.Polite })
    SecretField("Type it again", second, onDone = onDone)
}

@Composable
private fun NewMaster(ui: Ui, m: AppModel) {
    val a = rememberSecret(); val b = rememberSecret()
    val next = { m.chooseMaster(a.typed, b.typed) }
    Page("Master password", { m.back() }, footer = { Btn("Continue", onClick = next) }) {
        Steps(2)
        Text("This one password opens the app. Choose something long that you can remember.", Modifier.padding(bottom = 14.dp))
        NewPassword("Master password", a, b, next)
        ErrorText(ui.error)
    }
}

@Composable
private fun ColumnScope.NewCode(code: TextFieldState, again: TextFieldState, error: String?, onDone: () -> Unit) {
    SecretField("Recovery code", code, "At least 4 letters or numbers. Longer is safer.", last = false)
    SecretField("Type the code again", again, onDone = onDone)
    ErrorText(error)
    Note("Anyone who has this phone and knows this code can open your vault. Don’t use a birthday or your phone’s PIN.", Glyph.WARN, LocalPalette.current.warn)
    Note("It can’t open a backup file or a Unique key item.")
}

@Composable
private fun NewRecovery(ui: Ui, m: AppModel) {
    val a = rememberSecret(); val b = rememberSecret()
    val next = { m.createVault(a.typed, b.typed) }
    Page("Recovery code", { m.back() }, footer = { Btn(if (ui.busy) "Creating your vault…" else "Continue", enabled = !ui.busy, onClick = next) }) {
        Steps(3)
        Text("If you forget your master password, this short code lets you set a new one on this phone.", Modifier.padding(bottom = 14.dp))
        NewCode(a, b, ui.error, next)
    }
}

@Composable
private fun SetupFingerprint(ui: Ui, m: AppModel) {
    val ready = ui.fingerprint == FingerprintStatus.READY
    Page("Fingerprint", footer = {
        if (ready) Btn("Turn on fingerprint", enabled = !ui.busy) { m.turnOnFingerprint(null) { m.finishSetup() } }
        Btn(if (ready) "Not now" else "Continue", look = if (ready) Look.SECOND else Look.MAIN) { m.finishSetup() }
    }) {
        Steps(4)
        val p = LocalPalette.current
        Box(Modifier.align(Alignment.CenterHorizontally).padding(14.dp).size(104.dp).glass(RoundedCornerShape(52.dp)), Alignment.Center) { Icon(Glyph.FINGER, p.accent, 62.dp, 1.5f) }
        Heading("Open the app with your fingerprint?", Modifier.fillMaxWidth().padding(bottom = 10.dp), TextAlign.Center)
        Text("You’ll still type your master password after a restart, and at least every 7 days, so you don’t forget it.", Modifier.fillMaxWidth().padding(bottom = 18.dp), color = p.muted, align = TextAlign.Center)
        ErrorText(ui.error)
        if (ready) Note(FACE_NOTE) else Note(noFingerprint(ui.fingerprint) + " You can turn this on later in Settings.", Glyph.WARN, p.warn)
    }
}

internal fun noFingerprint(s: FingerprintStatus) =
    if (s == FingerprintStatus.NOT_SET_UP) "No fingerprint is set up on this phone. Add one in the phone’s settings first." else "This phone’s fingerprint check isn’t strong enough, or isn’t available."

/** Counts down after too many wrong tries. Returns the seconds left. */
@Composable
internal fun waitSeconds(m: AppModel, ui: Ui): Int {
    var left by remember { mutableIntStateOf(m.waitSeconds()) }
    LaunchedEffect(ui.finished, ui.ask) { while (true) { left = m.waitSeconds(); if (left == 0) break; delay(500) } }
    return left
}
internal fun waitText(s: Int) = "Too many wrong tries. Wait " + (if (s >= 120) "${(s + 59) / 60} minutes" else if (s == 1) "1 second" else "$s seconds") + ", then try again."

@Composable
private fun Unlock(ui: Ui, m: AppModel) {
    val a = rememberSecret(); val wait = waitSeconds(m, ui)
    val next = { if (wait == 0 && !ui.busy) m.unlock(a.typed) }
    Page("Pass Vault") {
        GlassLock(Modifier.align(Alignment.CenterHorizontally).padding(top = 22.dp))
        Heading("Unlock your vault", Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 18.dp), TextAlign.Center, 26.sp)
        SecretField("Master password", a, onDone = next)
        ErrorText(if (wait > 0) waitText(wait) else ui.error)
        Btn(if (ui.busy) "Checking…" else "Unlock", enabled = !ui.busy && wait == 0, onClick = next)
        if (ui.fingerprintUsable) Btn("Use fingerprint", Modifier.padding(top = 10.dp), Look.SECOND, Glyph.FINGER, !ui.busy) { m.fingerprintUnlock() }
        else if (ui.fingerprintOn && ui.fingerprint == FingerprintStatus.READY) Hint("Your master password is needed after a restart and every 7 days. Then fingerprint works again.", Modifier.padding(top = 12.dp))
        Btn("Forgot it? Use recovery code", Modifier.padding(top = 10.dp), Look.LINK) { m.go(Screen.RECOVER) }
    }
}

@Composable
private fun Recover(ui: Ui, m: AppModel) {
    val a = rememberSecret(); val wait = waitSeconds(m, ui); val off = m.recoveryOff
    val next = { if (wait == 0 && !ui.busy && !off) m.checkCode(a.typed) }
    Page("Use recovery code", { m.back() }, footer = { Btn(if (ui.busy) "Checking…" else "Continue", enabled = !ui.busy && wait == 0 && !off, onClick = next) }) {
        Text("Type the short code you chose. It works only on this phone.", Modifier.padding(bottom = 14.dp))
        if (off) Note("The recovery code has stopped working after 10 wrong tries. It works again once you unlock with your master password.", Glyph.WARN, LocalPalette.current.danger)
        else {
            SecretField("Recovery code", a, "After 10 wrong tries the code stops working until you type your master password.", onDone = next)
            ErrorText(if (wait > 0) waitText(wait) else ui.error)
        }
    }
}

@Composable
private fun RecoverMaster(ui: Ui, m: AppModel) {
    val a = rememberSecret(); val b = rememberSecret()
    val next = { m.recover(a.typed, b.typed) }
    Page("New master password", { m.back() }, footer = { Btn(if (ui.busy) "Saving…" else "Continue", enabled = !ui.busy, onClick = next) }) {
        Text("Your code is correct. Choose a new master password.", Modifier.padding(bottom = 14.dp))
        NewPassword("New master password", a, b, next)
        ErrorText(ui.error)
    }
}

private val AUTO_LOCK = listOf(0L to "Immediately", 60_000L to "1 minute", 300_000L to "5 minutes", 900_000L to "15 minutes")

@Composable
private fun Settings(ui: Ui, m: AppModel, tools: TestTools?) = Page("Settings", { m.back() }) {
    Heading("Unlocking", Modifier.padding(bottom = 10.dp))
    val ready = ui.fingerprint == FingerprintStatus.READY
    Card {
        SwitchLine(Glyph.FINGER, "Unlock with fingerprint", if (ready) "For opening the app." else noFingerprint(ui.fingerprint), ui.fingerprintOn && ready, ready && !ui.busy) { if (it) m.show(Sheet.TURN_ON_FINGERPRINT) else m.turnOffFingerprint() }
        Divider()
        val t = AUTO_LOCK.firstOrNull { it.first == ui.autoLockMs }?.second ?: "1 minute"
        NavLine(Glyph.CLOCK, "Lock automatically", if (ui.autoLockMs == 0L) "Immediately in the background" else "After $t in the background") { m.show(Sheet.AUTO_LOCK) }
        Divider()
        NavLine(Glyph.PASSWORD, "Change master password") { m.go(Screen.CHANGE_MASTER) }
        Divider()
        NavLine(Glyph.KEY, "Change recovery code", "For a forgotten master password") { m.go(Screen.CHANGE_RECOVERY) }
    }
    Heading("Your data", Modifier.padding(bottom = 10.dp))
    Card {
        NavLine(Glyph.BACKUP, "Make a backup", "Last backup: ${dayText(ui.lastBackupAt)}") { m.go(Screen.BACKUP) }
        Divider()
        NavLine(Glyph.DOWN, "Restore a backup", "Replaces everything in the vault") { m.go(Screen.RESTORE) }
        Divider()
        NavLine(Glyph.GRID, "Your own types", if (ui.types.isEmpty()) null else ui.types.joinToString { it.name }) { m.go(Screen.TYPES) }
    }
    Heading("Erase", Modifier.padding(bottom = 10.dp))
    Card { NavLine(Glyph.BIN, "Delete everything", "Erase the vault and start again") { m.go(Screen.DELETE_ALL) } }
    var taps by remember { mutableIntStateOf(0) }
    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).then(if (tools == null) Modifier else Modifier.clickable { if (++taps >= 7) { taps = 0; m.show(Sheet.TEST_TOOLS) } }), Alignment.Center) {
        Hint("Pass Vault ${BuildConfig.VERSION_NAME} · Build ${BuildConfig.VERSION_CODE} · ${BuildConfig.BUILD_DATE}")
    }
}

@Composable
private fun ChangeMaster(ui: Ui, m: AppModel) {
    val o = rememberSecret(); val a = rememberSecret(); val b = rememberSecret(); val wait = waitSeconds(m, ui)
    val next = { if (wait == 0 && !ui.busy) m.changeMaster(o.typed, a.typed, b.typed) }
    Page("Change master password", { m.back() }, footer = { Btn(if (ui.busy) "Saving…" else "Change password", enabled = !ui.busy && wait == 0, onClick = next) }) {
        Text("All your items and their locks stay as they are.", Modifier.padding(bottom = 14.dp))
        SecretField("Current master password", o, last = false)
        NewPassword("New master password", a, b, next)
        ErrorText(if (wait > 0) waitText(wait) else ui.error)
    }
}

@Composable
private fun ChangeRecovery(ui: Ui, m: AppModel) {
    val o = rememberSecret(); val a = rememberSecret(); val b = rememberSecret(); val wait = waitSeconds(m, ui)
    val next = { if (wait == 0 && !ui.busy) m.changeRecovery(o.typed, a.typed, b.typed) }
    Page("Change recovery code", { m.back() }, footer = { Btn(if (ui.busy) "Saving…" else "Save new code", enabled = !ui.busy && wait == 0, onClick = next) }) {
        Text("Your current code stops working as soon as you save the new one.", Modifier.padding(bottom = 14.dp))
        SecretField("Master password", o, last = false)
        NewCode(a, b, if (wait > 0) waitText(wait) else ui.error, next)
    }
}

@Composable
private fun Sheets(sheet: Sheet, ui: Ui, m: AppModel, tools: TestTools?) {
    val close = m::closeSheet
    when (sheet) {
        Sheet.ROOTED -> SheetPanel("This phone is less protected", close) {
            Text("This phone appears to be rooted, so other apps may be able to get around its protections. You can still use Pass Vault, but avoid keeping your most private items here.", Modifier.padding(bottom = 16.dp))
            Btn("I understand", onClick = close)
        }
        Sheet.FINGERPRINT_CHANGED -> SheetPanel("Fingerprint was turned off", close) {
            Text("The fingerprints on this phone changed, so fingerprint unlock was turned off to keep you safe. Unlock with your master password, then turn it on again in Settings.", Modifier.padding(bottom = 16.dp))
            Btn("OK", onClick = close)
        }
        Sheet.TURN_ON_FINGERPRINT -> SheetPanel("Turn on fingerprint", close) {
            val a = rememberSecret(); val wait = waitSeconds(m, ui)
            val next = { if (wait == 0 && !ui.busy) m.turnOnFingerprint(a.typed) { m.say("Fingerprint unlock turned on") } }
            Text(FACE_NOTE, Modifier.padding(bottom = 14.dp))
            SecretField("Master password", a, onDone = next)
            ErrorText(if (wait > 0) waitText(wait) else ui.error)
            Btn(if (ui.busy) "Checking…" else "Continue", enabled = !ui.busy && wait == 0, onClick = next)
        }
        Sheet.AUTO_LOCK -> SheetPanel("Lock automatically", close) {
            Text("When the app is in the background. It always locks when the screen turns off.", Modifier.padding(bottom = 14.dp))
            AUTO_LOCK.forEach { (ms, t) -> Choice(t, ui.autoLockMs == ms) { m.setAutoLock(ms) } }
        }
        Sheet.TEST_TOOLS -> if (tools != null) SheetPanel("Test tools", close) {
            var shots by remember { mutableStateOf(tools.screenshotsAllowed) }
            var speed by remember { mutableStateOf("Tap to measure. The goal is under 2 seconds.") }
            var added by remember { mutableStateOf("To check that a long list stays fast.") }
            Text("Only test builds have these.", Modifier.padding(bottom = 14.dp))
            Card {
                SwitchLine(Glyph.PHONE, "Allow screenshots", "So you can send feedback pictures.", shots) { shots = it; tools.screenshotsAllowed = it }
                Divider()
                NavLine(Glyph.CLOCK, "Password check speed", speed) { speed = "Measuring…"; tools.measureUnlock { speed = "%.2f seconds".format(it / 1000.0) } }
                Divider()
                NavLine(Glyph.NOTE, "Add 1,000 sample items", added) { added = "Adding…"; tools.addItems { added = "$it items added" } }
            }
            Btn("Erase this test vault", look = Look.SECOND, onClick = tools::eraseVault)
        }
        Sheet.UNSAVED, Sheet.ADD_FIELD, Sheet.DELETE_ITEM, Sheet.DAMAGED, Sheet.STRONGER_LOCK, Sheet.FINGERPRINT_BACK, Sheet.ASK, Sheet.NEW_KEY -> ItemSheets(sheet, ui, m)
        Sheet.DELETE_TYPE, Sheet.BACKUP_SAVED, Sheet.BAD_BACKUP, Sheet.REPLACE_VAULT, Sheet.RESTORED -> DataSheets(sheet, ui, m)
    }
}
