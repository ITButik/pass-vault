package com.itbutik.passvault.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itbutik.passvault.AppModel
import com.itbutik.passvault.BackupInfo
import com.itbutik.passvault.FingerprintStatus
import com.itbutik.passvault.Screen
import com.itbutik.passvault.Sheet
import com.itbutik.passvault.TypeDraft
import com.itbutik.passvault.Ui
import com.itbutik.passvault.core.BackupProblem
import com.itbutik.passvault.core.ItemTypes
import com.itbutik.passvault.typed
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal fun dayText(time: Long): String {
    if (time == 0L) return "never"
    val day = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate()
    return if (day == LocalDate.now()) "today" else day.format(DateTimeFormatter.ofPattern("d MMMM yyyy"))
}
private fun count(n: Int) = if (n == 1) "1 item" else "$n items"

// ---- backup and restore ----

@Composable
internal fun MakeBackup(ui: Ui, m: AppModel) {
    val a = rememberSecret(); val b = rememberSecret(); var own by remember { mutableStateOf(true) }
    val next = { if (!ui.busy) m.makeBackup(own, a.typed, b.typed) }
    Page("Make a backup", { m.back() }, footer = {
        if (ui.sheet == null) ui.error?.let { ErrorText(it) }
        Btn(if (ui.busy) "Saving…" else "Continue", enabled = !ui.busy, onClick = next)
    }) {
        Note("Last backup: **${dayText(ui.lastBackupAt)}**. If you lose this phone without a backup, your data is lost.")
        Heading("What should open this backup?", Modifier.padding(bottom = 10.dp))
        Choice("A new backup password", own, "Only this password opens the file. If you forget it, the file is useless.", Glyph.KEY) { own = true }
        Choice("My master password", !own, "Opens with today’s master password, even if you change it later. Your recovery code can’t open it.", Glyph.PASSWORD) { own = false }
        Spacer(Modifier.height(8.dp))
        if (own) NewPassword("Backup password", a, b, next)
    }
}

@Composable
internal fun Restore(ui: Ui, m: AppModel) = Page("Restore a backup", { m.back() }, footer = {
    if (ui.sheet == null) ui.error?.let { ErrorText(it) }
    Btn(if (ui.busy) "Checking…" else "Choose backup file", icon = Glyph.DOWN, enabled = !ui.busy, onClick = m::chooseBackup)
}) {
    Note("Restoring **replaces everything** in this vault. You’ll see what’s in the backup before anything changes.", Glyph.WARN, LocalPalette.current.warn)
    Text("Choose the backup file saved on your phone, SD card or USB drive. Its name ends in .pvb.")
}

@Composable
internal fun DeleteAll(ui: Ui, m: AppModel) {
    val master = rememberSecret(); val word = remember { TextFieldState() }; val wait = waitSeconds(m, ui)
    Page("Delete everything", { m.back() }, footer = {
        Btn(if (ui.busy) "Deleting…" else "Delete everything", look = Look.DANGER, enabled = !ui.busy && wait == 0) { m.deleteEverything(master.typed, word.typed) }
    }) {
        Note("This erases every item, your settings and your recovery code from this phone. **It can’t be undone.** Backup files you saved elsewhere aren’t deleted.", Glyph.WARN, LocalPalette.current.danger)
        SecretField("Master password", master, last = false)
        PlainField("Type DELETE to confirm", word, "DELETE", capitals = KeyboardCapitalization.Characters)
        ErrorText(if (wait > 0) waitText(wait) else ui.error)
    }
}

// ---- the user's own types ----

@Composable
internal fun OwnTypes(ui: Ui, m: AppModel) = Page("Your own types", { m.back() }, footer = { Btn("New type", icon = Glyph.PLUS, onClick = m::newType) }) {
    Heading("Made by you", Modifier.padding(bottom = 10.dp))
    Card {
        if (ui.types.isEmpty()) Hint("None yet.", Modifier.padding(16.dp))
        ui.types.forEachIndexed { i, t -> if (i > 0) Divider(); NavLine(Glyph.ofType(t.icon), t.name, if (t.fields.size == 1) "1 field" else "${t.fields.size} fields") { m.editType(t) } }
    }
    Heading("Start from a built-in type", Modifier.padding(bottom = 10.dp))
    Card { ItemTypes.BUILT_IN.forEachIndexed { i, t -> if (i > 0) Divider(); NavLine(Glyph.ofType(t.icon), t.name, "Make a copy to change") { m.copyType(t) } } }
}

private val ICONS = listOf("id" to "Card with photo", "car" to "Car", "home" to "House", "heart" to "Heart", "key" to "Key", "globe" to "Globe", "mail" to "Envelope", "bank" to "Bank", "card" to "Payment card", "upi" to "Phone", "wifi" to "Wi-Fi", "note" to "Note", "dots" to "Password")

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditType(d: TypeDraft, ui: Ui, m: AppModel) = Page(if (d.id == null) "New type" else "Edit type", { m.back() }, footer = {
    if (ui.sheet == null) ui.error?.let { ErrorText(it) }
    Btn(if (ui.busy) "Saving…" else "Save type", enabled = !ui.busy, onClick = m::saveType)
}) {
    val p = LocalPalette.current
    PlainField("Name", d.name, "Such as Membership", capitals = KeyboardCapitalization.Sentences)
    Text("Icon", Modifier.padding(bottom = 6.dp), 15.sp, FontWeight.SemiBold)
    FlowRow(Modifier.padding(bottom = 18.dp), Arrangement.spacedBy(9.dp), Arrangement.spacedBy(9.dp)) {
        ICONS.forEach { (icon, label) ->
            val on = d.icon == icon
            Box(Modifier.size(56.dp).glass(RoundedCornerShape(16.dp), if (on) p.accent else null, if (on) p.accent else null).selectable(on, role = Role.RadioButton) { d.icon = icon }.semantics { contentDescription = "Icon: $label" }, Alignment.Center) {
                Icon(Glyph.ofType(icon), if (on) p.onAccent else p.ink)
            }
        }
    }
    Heading("Fields", Modifier.padding(bottom = 10.dp))
    Card {
        if (d.fields.isEmpty()) Hint("No fields yet. Every item also has a title and notes.", Modifier.padding(16.dp))
        d.fields.forEachIndexed { i, f ->
            if (i > 0) Divider()
            Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 16.dp, top = 6.dp, end = 4.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(f.name, weight = FontWeight.SemiBold); Hint(kindName(f.kind) + if (f.required) " · Required" else "") }
                FieldButton(Glyph.CLOSE, "Remove ${f.name}") { d.fields.remove(f) }
            }
        }
    }
    Btn("Add field", look = Look.SECOND, icon = Glyph.PLUS) { m.show(Sheet.ADD_FIELD) }
    if (d.id != null) Btn("Delete this type", Modifier.padding(top = 6.dp), Look.LINK, Glyph.BIN) { m.show(Sheet.DELETE_TYPE) }
}

// ---- panels ----

@Composable
private fun Fact(label: String, value: String) = Column(Modifier.padding(16.dp, 10.dp)) { Hint(label); Text(value, weight = FontWeight.SemiBold) }

@Composable
internal fun DataSheets(sheet: Sheet, ui: Ui, m: AppModel) {
    val close = m::closeSheet
    val info = ui.backup ?: BackupInfo(0, 0)
    when (sheet) {
        Sheet.DELETE_TYPE -> SheetPanel("Delete this type?", close) {
            Text("Items you already made keep all their fields and data.", Modifier.padding(bottom = 16.dp))
            ErrorText(ui.error)
            Btn("Delete type", look = Look.DANGER, enabled = !ui.busy, onClick = m::deleteType)
            Btn("Keep it", Modifier.padding(top = 10.dp), Look.SECOND, onClick = close)
        }
        Sheet.BACKUP_SAVED -> SheetPanel("Backup saved", close) {
            Text("${count(info.items)} saved and checked. Copy the file somewhere other than this phone, such as a computer or USB drive.", Modifier.padding(bottom = 16.dp))
            if (info.leftOut > 0) Note("${count(info.leftOut)} couldn’t be included because the saved data is damaged.", Glyph.WARN, LocalPalette.current.warn)
            Btn("Done") { if (ui.screen == Screen.BACKUP) m.go(Screen.SETTINGS) else close() }
        }
        Sheet.BAD_BACKUP -> SheetPanel("This backup can’t be opened", close) {
            Note(when (ui.badBackup) {
                BackupProblem.NOT_A_BACKUP -> "This file isn’t a Pass Vault backup. Your vault hasn’t changed."
                BackupProblem.NEWER_VERSION -> "This backup was made by a newer version of Pass Vault. Update the app, then try again. Your vault hasn’t changed."
                else -> "The file is damaged or incomplete. Your vault hasn’t changed."
            }, Glyph.WARN, LocalPalette.current.danger)
            Btn("OK", onClick = close)
        }
        Sheet.REPLACE_VAULT -> SheetPanel("Replace your vault?", close) {
            val master = rememberSecret(); val wait = waitSeconds(m, ui)
            val next = { if (wait == 0 && !ui.busy) m.restore(master.typed) }
            Card {
                Fact("Backup made", dayText(info.createdAt).replaceFirstChar { it.uppercase() }); Divider()
                Fact("In the backup", count(info.items)); Divider()
                Fact("In your vault now", ui.items.orEmpty().size.let { if (it == 0) "Nothing" else "${count(it)}, which will be replaced" })
            }
            Text("You’ll keep using this phone’s master password and recovery code. Type your master password to confirm.", Modifier.padding(bottom = 14.dp))
            SecretField("Master password", master, onDone = next)
            ErrorText(if (wait > 0) waitText(wait) else ui.error)
            Btn(if (ui.busy) "Replacing…" else "Replace my vault", look = Look.DANGER, enabled = !ui.busy && wait == 0, onClick = next)
            Btn("Cancel", Modifier.padding(top = 10.dp), Look.SECOND, enabled = !ui.busy, onClick = close)
        }
        Sheet.RESTORED -> SheetPanel("Vault restored", close) {
            val offer = m.itemsNeedFingerprint && ui.fingerprint == FingerprintStatus.READY
            Text((if (info.items == 1) "1 item is back." else "${info.items} items are back.") + " Items locked with Fingerprint open with their backup until you turn fingerprint on again.", Modifier.padding(bottom = 16.dp))
            if (offer) Btn("Turn on fingerprint now", icon = Glyph.FINGER) { m.show(Sheet.TURN_ON_FINGERPRINT) }
            Btn(if (offer) "Later" else "OK", if (offer) Modifier.padding(top = 10.dp) else Modifier, if (offer) Look.SECOND else Look.MAIN, onClick = close)
        }
        else -> {}
    }
}
