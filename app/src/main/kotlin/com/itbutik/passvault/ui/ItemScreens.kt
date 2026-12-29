package com.itbutik.passvault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.placeCursorAtEnd
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itbutik.passvault.AppModel
import com.itbutik.passvault.Draft
import com.itbutik.passvault.DraftField
import com.itbutik.passvault.Screen
import com.itbutik.passvault.Sheet
import com.itbutik.passvault.Ui
import com.itbutik.passvault.core.Checks
import com.itbutik.passvault.core.Field
import com.itbutik.passvault.core.FieldKind
import com.itbutik.passvault.core.ItemTypes
import com.itbutik.passvault.core.ListedItem
import com.itbutik.passvault.core.OpenItem
import com.itbutik.passvault.typed

// ---- the list ----

@Composable
internal fun ItemList(ui: Ui, m: AppModel, lock: () -> Unit) {
    val all = ui.items
    val query = m.search.typed.trim()
    val shown = remember(all, ui.filter, query) {
        // Hidden items never match a type, and search sees only what the list shows (F12).
        all.orEmpty().filter { (ui.filter == null || it.typeId == ui.filter) && it.title.contains(query, ignoreCase = true) }
    }
    val types = remember(all) { all.orEmpty().filter { it.typeId.isNotEmpty() }.distinctBy { it.typeId }.sortedBy { t -> ItemTypes.BUILT_IN.indexOfFirst { it.id == t.typeId } } }
    val add = { m.go(Screen.CHOOSE_TYPE) }
    val actions: @Composable RowScope.() -> Unit = {
        IconBtn(Glyph.LOCK, "Lock now", round = true, onClick = lock); IconBtn(Glyph.SETTINGS, "Settings", round = true) { m.go(Screen.SETTINGS) }
    }
    when {
        all == null -> Page("Pass Vault", actions = actions)
        all.isEmpty() -> Page("Pass Vault", actions = actions) {
            GlassLock(Modifier.align(Alignment.CenterHorizontally).padding(top = 22.dp))
            Heading("Add your first item", Modifier.fillMaxWidth().padding(vertical = 10.dp), TextAlign.Center, 26.sp)
            Text("Start with a login you use often, such as your email or a shopping site.", Modifier.fillMaxWidth().padding(bottom = 18.dp), color = LocalPalette.current.muted, align = TextAlign.Center)
            Btn("Add first item", icon = Glyph.PLUS, onClick = add)
        }
        else -> Page("Pass Vault", actions = actions, fab = { Btn("Add", Modifier.width(IntrinsicSize.Max), icon = Glyph.PLUS, onClick = add) }, rows = {
            item(key = "search") { SearchBox(m.search) }
            if (types.isNotEmpty()) item(key = "types") { TypeFilter(types, ui.filter, m::filter) }
            if (shown.isEmpty()) item(key = "none") {
                Text("No titles match. Hidden titles never appear in search.", Modifier.fillMaxWidth().padding(vertical = 30.dp), color = LocalPalette.current.muted, align = TextAlign.Center)
            }
            itemsIndexed(shown, key = { _, it -> it.id }) { i, it -> ItemRow(it, i == 0, i == shown.lastIndex) { m.openItem(it.id) } }
        })
    }
}

@Composable
private fun SearchBox(state: TextFieldState) = PlainField("Search titles", state, "Search titles", bare = true, start = { Box(Modifier.padding(start = 14.dp)) { Icon(Glyph.FIND) } }) {
    if (state.text.isNotEmpty()) FieldButton(Glyph.CLOSE, "Clear search") { state.clearText() }
}

@Composable
private fun TypeFilter(types: List<ListedItem>, on: String?, pick: (String?) -> Unit) = Row(Modifier.padding(bottom = 14.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
    Pill("All", on == null) { pick(null) }
    types.forEach { t -> Pill(t.typeName, on == t.typeId) { pick(t.typeId) } }
}

@Composable
private fun Pill(text: String, on: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(Modifier.heightIn(min = 48.dp).glass(CircleShape, if (on) p.accent else null, if (on) p.accent else null).selectable(on, role = Role.Tab, onClick = onClick).padding(18.dp, 10.dp), Alignment.Center) {
        Text(text, weight = FontWeight.SemiBold, color = if (on) p.onAccent else p.ink)
    }
}

@Composable
private fun ItemRow(item: ListedItem, first: Boolean, last: Boolean, onClick: () -> Unit) {
    val top = if (first) 20.dp else 0.dp; val end = if (last) 20.dp else 0.dp
    Box(Modifier.fillMaxWidth().glass(RoundedCornerShape(top, top, end, end), edge = LocalPalette.current.edge.copy(alpha = 0f)).clickable(role = Role.Button, onClick = onClick)) {
        val icon = when { item.damaged -> Glyph.WARN; item.hidden -> Glyph.HIDE; else -> Glyph.ofType(item.icon) }
        val detail = when { item.damaged -> "Can’t be opened"; item.hidden -> "Hidden title"; else -> item.typeName }
        Line(icon, item.title, detail) { if (!item.damaged) LockBadge() }
        if (!last) Box(Modifier.align(Alignment.BottomCenter)) { Divider() }
    }
}

/** Phase 3 adds the other locks. */
@Composable
private fun LockBadge() = Box(Modifier.size(34.dp).background(LocalPalette.current.tile, CircleShape).semantics { contentDescription = "Lock: Standard" }, Alignment.Center) { Icon(Glyph.OPEN, LocalPalette.current.muted, 20.dp) }

// ---- adding and editing ----

@Composable
internal fun ChooseType(m: AppModel) = Page("What are you adding?", { m.back() }) {
    val columns = if (LocalDensity.current.fontScale > 1.3f) 1 else 2
    ItemTypes.BUILT_IN.chunked(columns).forEach { pair ->
        Row(Modifier.padding(bottom = 11.dp).height(IntrinsicSize.Max), Arrangement.spacedBy(11.dp)) {
            pair.forEach { t ->
                Column(Modifier.weight(1f).fillMaxHeight().heightIn(min = 108.dp).glass(RoundedCornerShape(20.dp)).clickable(role = Role.Button) { m.newItem(t) }.padding(15.dp), Arrangement.spacedBy(11.dp)) {
                    val p = LocalPalette.current
                    Box(Modifier.size(44.dp).background(p.tile, RoundedCornerShape(14.dp)), Alignment.Center) { Icon(Glyph.ofType(t.icon), p.accent) }
                    Text(t.name, weight = FontWeight.SemiBold)
                }
            }
            repeat(columns - pair.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
internal fun ItemForm(d: Draft, ui: Ui, m: AppModel) {
    // Typing counts as a touch, so a long form doesn't close while it is being filled in (L3).
    LaunchedEffect(d) { snapshotFlow { Triple(d.content(), d.hidden, d.nickname.typed) }.collect { m.typing() } }
    Page((if (d.id == null) "New · " else "Edit · ") + d.type.name, { m.back() }, footer = {
        if (ui.sheet == null) ui.error?.let { ErrorText(it) }
        Btn(if (ui.busy) "Saving…" else "Save", enabled = !ui.busy, onClick = m::saveItem)
    }) {
        PlainField("Title", d.title, "Such as ${d.type.example}", capitals = KeyboardCapitalization.Sentences, note = "required")
        d.fields.filter { !it.extra && !it.spec.more }.forEach { FormField(it) }
        val more = d.fields.filter { !it.extra && it.spec.more }
        if (d.more) more.forEach { FormField(it) }
        else if (more.isNotEmpty()) Column(Modifier.padding(bottom = 16.dp).fillMaxWidth().glass(RoundedCornerShape(18.dp)).clickable(role = Role.Button) { d.more = true }.padding(18.dp, 12.dp)) {
            Text("More fields", Modifier.fillMaxWidth(), 17.sp, FontWeight.Bold, align = TextAlign.Center)
            Text(more.joinToString { it.spec.name }, Modifier.fillMaxWidth(), 14.sp, color = LocalPalette.current.muted, align = TextAlign.Center)
        }
        d.fields.filter { it.extra }.forEach { f -> key(f) { FormField(f) { d.fields.remove(f); f.text.clearText() } } }
        Btn("Add another field", Modifier.padding(bottom = 18.dp), Look.SECOND, Glyph.PLUS) { m.show(Sheet.ADD_FIELD) }
        PlainField("Notes", d.notes, capitals = KeyboardCapitalization.Sentences, lines = 3)
        Heading("How should this item open?", Modifier.padding(top = 4.dp, bottom = 10.dp))
        Note("**Standard:** opens with one tap once the app is unlocked. Fingerprint, master password and unique key locks come in a later build.", Glyph.OPEN)
        Card { SwitchLine(Glyph.HIDE, "Hide title", "The list shows “Hidden item” or a nickname.", d.hidden) { d.hidden = it } }
        if (d.hidden) PlainField("Nickname", d.nickname, "Something only you understand", capitals = KeyboardCapitalization.Sentences, note = "optional")
    }
}

@Composable
private fun ColumnScope.FormField(f: DraftField, onRemove: (() -> Unit)? = null) {
    val s = f.spec
    val note = if (s.required) "required" else ""
    val warning = { v: String -> Checks.warning(s.kind, v) }
    val remove: @Composable RowScope.() -> Unit = { onRemove?.let { FieldButton(Glyph.CLOSE, "Remove ${s.name}", it) } }
    when (s.kind) {
        FieldKind.SECRET -> SecretField(s.name, f.text, last = false, note = note, buttons = remove)
        FieldKind.CARD -> SecretField(s.name, f.text, last = false, digits = true, note = note, warning = warning, buttons = remove)
        FieldKind.PIN -> SecretField(s.name, f.text, "Optional. Banks generally advise against saving this.", last = false, digits = true, note = note, buttons = remove)
        FieldKind.CHOICE -> Column(Modifier.padding(bottom = 16.dp)) {
            Text(s.name, Modifier.padding(bottom = 6.dp), 15.sp, FontWeight.SemiBold)
            Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                s.choices.forEach { c -> val on = f.text.typed == c; Pill(c, on) { if (on) f.text.clearText() else f.text.setTextAndPlaceCursorAtEnd(c) } }
            }
        }
        FieldKind.LONG, FieldKind.LONG_SECRET -> PlainField(s.name, f.text, lines = 4, capitals = KeyboardCapitalization.Sentences, note = note, buttons = remove)
        FieldKind.EXPIRY -> PlainField(s.name, f.text, "MM/YY", KeyboardType.Number, input = MONTH_YEAR, note = note, warning = warning, buttons = remove)
        FieldKind.DATE -> PlainField(s.name, f.text, "DD/MM/YYYY", KeyboardType.Number, input = DAY_MONTH_YEAR, note = note, warning = warning, buttons = remove)
        else -> PlainField(
            s.name, f.text, keyboard = when (s.kind) { FieldKind.NUMBER -> KeyboardType.Number; FieldKind.EMAIL -> KeyboardType.Email; else -> KeyboardType.Text },
            capitals = if (s.kind == FieldKind.IFSC) KeyboardCapitalization.Characters else KeyboardCapitalization.None, note = note, warning = warning, buttons = remove,
        )
    }
}

/** Types the slashes for the user, because the number keyboard doesn't have one. */
private class Slashes(vararg val groups: Int) : InputTransformation {
    override fun TextFieldBuffer.transformInput() {
        val digits = asCharSequence().filter { it in '0'..'9' }.take(groups.sum()).toString()
        var at = 0
        val text = groups.map { n -> digits.drop(at).take(n).also { at += n } }.filter { it.isNotEmpty() }.joinToString("/")
        if (text != asCharSequence().toString()) { replace(0, length, text); placeCursorAtEnd() }
    }
}
private val MONTH_YEAR = Slashes(2, 2)
private val DAY_MONTH_YEAR = Slashes(2, 2, 4)

// ---- one item ----

@Composable
internal fun ItemDetails(item: OpenItem, m: AppModel) {
    val c = item.content
    Page(c.title, { m.back() }, actions = { IconBtn(Glyph.EDIT, "Edit", round = true, onClick = m::editItem) }) {
        Card { Line(Glyph.OPEN, "Standard", c.typeName + if (item.hidden) " · Title is hidden in the list" else "") }
        val fields = c.fields.filter { it.value.isNotBlank() } + if (c.notes.isBlank()) emptyList() else listOf(Field("Notes", FieldKind.LONG, c.notes))
        if (fields.isNotEmpty()) Card { fields.forEachIndexed { i, f -> if (i > 0) Divider(); FieldLine(f) { m.copy(f) } } }
        Hint("Closes by itself after 60 seconds without a touch.", Modifier.padding(bottom = 10.dp))
        Btn("Delete item", look = Look.LINK, icon = Glyph.BIN) { m.show(Sheet.DELETE_ITEM) }
    }
}

@Composable
private fun FieldLine(f: Field, copy: () -> Unit) {
    var shown by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 16.dp, top = 8.dp, end = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Hint(f.name)
            val hide = f.kind.secret && !shown
            androidx.compose.foundation.text.BasicText(
                if (hide) masked(f) else f.value, if (hide) Modifier.semantics { contentDescription = if (f.kind == FieldKind.CARD) "Hidden, ends in ${masked(f).takeLast(4)}" else "Hidden" } else Modifier,
                androidx.compose.ui.text.TextStyle(color = LocalPalette.current.ink, fontSize = 17.sp, lineHeight = 23.sp),
            )
        }
        if (f.kind.secret) FieldButton(if (shown) Glyph.HIDE else Glyph.EYE, (if (shown) "Hide " else "Show ") + f.name) { shown = !shown }
        FieldButton(Glyph.COPY, "Copy ${f.name}", copy)
    }
}

/** The dots never give away the length. A card shows its last 4 digits (T1). */
private fun masked(f: Field): String {
    val digits = f.value.filter(Char::isDigit)
    return if (f.kind == FieldKind.CARD && digits.length >= 12) "•••• •••• •••• " + digits.takeLast(4) else "••••••••••"
}

// ---- panels ----

@Composable
internal fun ItemSheets(sheet: Sheet, ui: Ui, m: AppModel) {
    val close = m::closeSheet
    when (sheet) {
        Sheet.UNSAVED -> SheetPanel("Save your changes?", close) {
            Text("You haven’t saved this item yet.", Modifier.padding(bottom = 16.dp))
            Btn("Save", onClick = m::saveItem)
            Btn("Discard changes", Modifier.padding(top = 10.dp), Look.SECOND, onClick = m::leaveForm)
        }
        Sheet.ADD_FIELD -> SheetPanel("Add a field", close) {
            val name = remember { TextFieldState() }
            var kind by remember { mutableStateOf(FieldKind.TEXT) }
            PlainField("Field name", name, "Such as Security answer", capitals = KeyboardCapitalization.Sentences)
            Text("What will it hold?", Modifier.padding(bottom = 6.dp), 15.sp, FontWeight.SemiBold)
            FieldKind.FOR_USER.forEach { k -> Choice(kindName(k), kind == k) { kind = k } }
            ErrorText(ui.error)
            Btn("Add field") { m.addField(name.typed, kind) }
        }
        Sheet.DELETE_ITEM -> SheetPanel("Delete this item?", close) {
            Text("“${ui.open?.content?.title.orEmpty()}” will be removed from this phone. This can’t be undone.", Modifier.padding(bottom = 16.dp))
            ErrorText(ui.error)
            Btn("Delete item", look = Look.DANGER, enabled = !ui.busy, onClick = m::deleteItem)
            Btn("Cancel", Modifier.padding(top = 10.dp), Look.SECOND, onClick = close)
        }
        Sheet.DAMAGED -> SheetPanel("This item can’t be opened", close) {
            Text("Its saved data is damaged or was changed. Your other items aren’t affected.", Modifier.padding(bottom = 16.dp))
            ErrorText(ui.error)
            Btn("OK", onClick = close)
            Btn("Delete this item", Modifier.padding(top = 10.dp), Look.LINK, Glyph.BIN, !ui.busy, m::deleteItem)
        }
        else -> {}
    }
}

private fun kindName(k: FieldKind) = when (k) { FieldKind.SECRET -> "Secret (hidden)"; FieldKind.NUMBER -> "Number"; FieldKind.DATE -> "Date"; FieldKind.LONG -> "Long text"; else -> "Text" }
