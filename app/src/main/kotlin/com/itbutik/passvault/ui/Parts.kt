@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.itbutik.passvault.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun Text(
    text: String, modifier: Modifier = Modifier, size: TextUnit = 16.sp, weight: FontWeight = FontWeight.Normal,
    color: Color = LocalPalette.current.ink, align: TextAlign = TextAlign.Start,
    /** Shows **words** in bold. Only for the app's own text, never for what the user typed. */ rich: Boolean = false,
) = BasicText(if (rich) rich(text) else AnnotatedString(text), modifier, TextStyle(color = color, fontSize = size, lineHeight = size * 1.35f, fontWeight = weight, textAlign = align))

/** Text between ** marks is bold. */
private fun rich(text: String): AnnotatedString = buildAnnotatedString {
    text.split("**").forEachIndexed { i, part -> if (i % 2 == 1) withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(part) } else append(part) }
}

@Composable
fun Hint(text: String, modifier: Modifier = Modifier) = Text(text, modifier, 14.sp, color = LocalPalette.current.muted)

@Composable
fun Heading(text: String, modifier: Modifier = Modifier, align: TextAlign = TextAlign.Start, size: TextUnit = 18.sp) =
    Text(text, modifier.semantics { heading() }, size, FontWeight.Bold, align = align)

enum class Look { MAIN, SECOND, LINK, DANGER }

@Composable
fun Btn(text: String, modifier: Modifier = Modifier, look: Look = Look.MAIN, icon: Glyph? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(18.dp)
    val ink = when (look) { Look.MAIN -> p.onAccent; Look.DANGER -> Color.White; Look.SECOND -> p.ink; Look.LINK -> p.link }
    Row(
        modifier.fillMaxWidth().heightIn(min = if (look == Look.LINK) 48.dp else 56.dp)
            .then(when (look) { Look.DANGER -> Modifier.clip(shape).background(Color(0xFFB3261E)); Look.MAIN -> Modifier.clip(shape).background(if (enabled) p.accent else p.accent.copy(alpha = .45f)); Look.SECOND -> Modifier.glass(shape); Look.LINK -> Modifier.clip(shape) })
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 18.dp, vertical = 10.dp),
        Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
    ) {
        icon?.let { Icon(it, ink) }
        Text(text, size = 17.sp, weight = FontWeight.Bold, color = ink, align = TextAlign.Center)
    }
}

@Composable
fun IconBtn(glyph: Glyph, label: String, round: Boolean = false, onClick: () -> Unit) = Box(
    Modifier.size(48.dp).then(if (round) Modifier.glass(CircleShape) else Modifier.clip(RoundedCornerShape(15.dp)).background(LocalPalette.current.tile))
        .clickable(role = Role.Button, onClickLabel = label, onClick = onClick).semantics { contentDescription = label },
    Alignment.Center,
) { Icon(glyph) }

/** The page title, centred between real round buttons. At very large text it moves beside them, so nothing overlaps. */
@Composable
private fun TitleBar(title: String, onBack: (() -> Unit)?, actions: @Composable RowScope.() -> Unit) {
    val scale = LocalDensity.current.fontScale
    // Already large, so it grows less than the other text: a long title would otherwise fill the page.
    val size = (minOf(20f * scale, 28f) / scale).sp
    Layout({
        Row { onBack?.let { IconBtn(Glyph.BACK, "Back", round = true, onClick = it) } }
        Heading(title, align = if (scale > 1.3f) TextAlign.Start else TextAlign.Center, size = size)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), content = actions)
    }, Modifier.pointerInput(Unit) {}.statusBarsPadding().padding(12.dp, 10.dp, 12.dp, 8.dp).fillMaxWidth().heightIn(min = 48.dp)) { parts, area ->
        val free = area.copy(minWidth = 0, minHeight = 0); val gap = 8.dp.roundToPx()
        val left = parts[0].measure(free); val right = parts[2].measure(free)
        val l = if (left.width > 0) left.width + gap else 0; val r = if (right.width > 0) right.width + gap else 0
        val centred = scale <= 1.3f
        val side = maxOf(l, r)
        val text = parts[1].measure(free.copy(maxWidth = (area.maxWidth - if (centred) 2 * side else l + r).coerceAtLeast(0)))
        val h = maxOf(area.minHeight, left.height, right.height, text.height)
        layout(area.maxWidth, h) {
            left.place(0, (h - left.height) / 2); right.place(area.maxWidth - right.width, (h - right.height) / 2)
            text.place(if (centred) (area.maxWidth - text.width) / 2 else if (l > 0) l else 4.dp.roundToPx(), (h - text.height) / 2)
        }
    }
}

/**
 * A page: title on top, buttons at the bottom, and content that scrolls and fades out under the title.
 * Long lists use [rows] instead of [content], so only the visible rows are drawn (Q1).
 */
@Composable
fun Page(
    title: String, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}, footer: (@Composable ColumnScope.() -> Unit)? = null,
    fab: (@Composable () -> Unit)? = null, rows: (LazyListScope.() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit = {},
) {
    val scroll = rememberScrollState(); val lazy = rememberLazyListState()
    SubcomposeLayout(Modifier.fillMaxSize().imePadding()) { area ->
        val loose = area.copy(minWidth = 0, minHeight = 0)
        val top = subcompose("top") { TitleBar(title, onBack, actions) }.map { it.measure(loose) }
        val bottom = footer?.let {
            subcompose("bottom") {
                Column(
                    Modifier.fillMaxWidth().glass(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)).padding(16.dp, 12.dp, 16.dp, 14.dp).navigationBarsPadding(),
                    Arrangement.spacedBy(10.dp), content = it,
                )
            }.map { m -> m.measure(loose) }
        }.orEmpty()
        val add = fab?.let { subcompose("fab") { Box(Modifier.navigationBarsPadding().padding(18.dp)) { it() } }.map { m -> m.measure(loose) } }.orEmpty()
        val topH = top.maxOf { it.height }
        val bottomH = bottom.maxOfOrNull { it.height } ?: 0
        val space = PaddingValues(16.dp, topH.toDp() + 14.dp, 16.dp, if (add.isEmpty()) 22.dp else add.maxOf { it.height }.toDp())
        val body = subcompose("body") {
            val fade = Modifier.fillMaxSize().graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithContent {
                drawContent()
                drawRect(Brush.verticalGradient(0f to Color.Transparent, .75f to Color.Transparent, 1f to Color.Black, endY = topH + 12.dp.toPx()), size = Size(size.width, topH + 12.dp.toPx()), blendMode = BlendMode.DstIn)
            }
            // Keeps the box being typed in clear of the title.
            val below = remember(topH) { object : BringIntoViewSpec {
                override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) =
                    if (offset < topH) offset - topH else if (offset + size > containerSize) minOf(offset + size - containerSize, offset - topH) else 0f
            } }
            CompositionLocalProvider(LocalBringIntoViewSpec provides below) {
                val nav = if (footer == null) WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() else 0.dp
                if (rows != null) LazyColumn(fade, lazy, PaddingValues(16.dp, space.calculateTopPadding(), 16.dp, space.calculateBottomPadding() + if (add.isEmpty()) nav else 0.dp), content = rows)
                else Column(fade.verticalScroll(scroll).padding(space).padding(bottom = if (add.isEmpty()) nav else 0.dp), content = content)
            }
        }.map { it.measure(area.copy(minHeight = area.maxHeight - bottomH, maxHeight = area.maxHeight - bottomH)) }
        layout(area.maxWidth, area.maxHeight) {
            body.forEach { it.place(0, 0) }
            top.forEach { it.place(0, 0) }
            bottom.forEach { it.place(0, area.maxHeight - bottomH) }
            add.forEach { it.place(area.maxWidth - it.width, area.maxHeight - it.height) }
        }
    }
}

/** A box for text that isn't secret. [buttons] sit inside it, at the end. */
@Composable
fun PlainField(
    label: String, state: TextFieldState, placeholder: String = "", keyboard: KeyboardType = KeyboardType.Text, capitals: KeyboardCapitalization = KeyboardCapitalization.None,
    lines: Int = 1, input: InputTransformation? = null, note: String = "", hint: String? = null, warning: (String) -> String? = { null },
    /** No label above the box, for the search box. */ bare: Boolean = false, start: @Composable () -> Unit = {}, buttons: @Composable RowScope.() -> Unit = {},
) = LabelledBox(if (bare) "" else label, note, state, hint, warning) { focus ->
    val p = LocalPalette.current
    start()
    BasicTextField(
        state, focus.weight(1f).semantics { contentDescription = label }, inputTransformation = input,
        textStyle = TextStyle(color = p.ink, fontSize = 17.sp, lineHeight = 23.sp), cursorBrush = SolidColor(p.accent),
        keyboardOptions = KeyboardOptions(capitals, autoCorrectEnabled = false, keyboardType = keyboard, imeAction = if (lines > 1) ImeAction.Default else ImeAction.Next),
        lineLimits = if (lines > 1) TextFieldLineLimits.MultiLine(lines) else TextFieldLineLimits.SingleLine,
        decorator = { inner -> Box(Modifier.padding(14.dp, 13.dp), if (lines > 1) Alignment.TopStart else Alignment.CenterStart) { if (state.text.isEmpty() && placeholder.isNotEmpty()) Text(placeholder, Modifier.clearAndSetSemantics {}, 17.sp, color = p.muted); inner() } },
    )
    buttons()
}

/** The label, glass box, hint and warning shared by every box in a form. The warning waits until the user moves on. */
@Composable
fun LabelledBox(label: String, note: String, state: TextFieldState, hint: String?, warning: (String) -> String?, content: @Composable RowScope.(focus: Modifier) -> Unit) {
    val p = LocalPalette.current
    var typing by remember { mutableStateOf(false) }
    Column(Modifier.padding(bottom = 16.dp)) {
        if (label.isNotEmpty()) Text(if (note.isEmpty()) label else "$label ($note)", Modifier.padding(bottom = 6.dp).clearAndSetSemantics {}, 15.sp, FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).glass(RoundedCornerShape(15.dp), p.field, p.ink.copy(alpha = .5f)).padding(end = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            content(Modifier.heightIn(min = 54.dp).onFocusChanged { typing = it.isFocused })
        }
        hint?.let { Hint(it, Modifier.padding(top = 6.dp)) }
        val problem = if (typing) null else warning(state.text.toString())
        Box(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) { problem?.let { Text(it, Modifier.padding(top = 6.dp), 15.sp, FontWeight.SemiBold, p.dangerText) } }
    }
}

@Composable
fun FieldButton(glyph: Glyph, label: String, onClick: () -> Unit) = Box(
    Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label }, Alignment.Center,
) { Icon(glyph, LocalPalette.current.accent) }

/** Password box. The keyboard is told not to learn or suggest (S19), and every box has a show button (U3). */
@Composable
fun SecretField(
    label: String, state: TextFieldState, hint: String? = null, last: Boolean = true, onDone: () -> Unit = {},
    digits: Boolean = false, note: String = "", warning: (String) -> String? = { null }, buttons: @Composable RowScope.() -> Unit = {},
) = LabelledBox(label, note, state, hint, warning) { focus ->
    val p = LocalPalette.current
    var shown by remember { mutableStateOf(false) }
    BasicSecureTextField(
        state,
        focus.weight(1f).semantics {
            contentDescription = label
            // Apps with accessibility access get dots, like people looking at the screen, unless the user taps Show.
            if (!shown) AnnotatedString("•".repeat(state.text.length)).let { editableText = it; inputText = it }
        },
        textStyle = TextStyle(color = p.ink, fontSize = 17.sp), cursorBrush = SolidColor(p.accent),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = if (digits) KeyboardType.NumberPassword else KeyboardType.Password, imeAction = if (last) ImeAction.Done else ImeAction.Next),
        onKeyboardAction = if (last) KeyboardActionHandler { onDone() } else null,
        textObfuscationMode = if (shown) TextObfuscationMode.Visible else TextObfuscationMode.RevealLastTyped,
        decorator = { inner -> Box(Modifier.padding(14.dp, 13.dp), Alignment.CenterStart) { inner() } },
    )
    FieldButton(if (shown) Glyph.HIDE else Glyph.EYE, if (shown) "Hide $label" else "Show $label") { shown = !shown }
    buttons()
}

@Composable
fun ErrorText(text: String?) {
    Box(Modifier.semantics { liveRegion = LiveRegionMode.Assertive }) {
        text?.let { Text(it, Modifier.padding(bottom = 14.dp), 15.sp, FontWeight.SemiBold, LocalPalette.current.dangerText) }
    }
}

@Composable
fun Note(text: String, glyph: Glyph = Glyph.INFO, fill: Color = LocalPalette.current.veil) = Row(
    Modifier.padding(bottom = 16.dp).fillMaxWidth().glass(RoundedCornerShape(16.dp), fill).padding(14.dp, 12.dp), Arrangement.spacedBy(12.dp),
) { Icon(glyph); Text(text, Modifier.weight(1f), 15.sp, rich = true) }

@Composable
fun Card(content: @Composable ColumnScope.() -> Unit) = Column(Modifier.padding(bottom = 16.dp).fillMaxWidth().glass(RoundedCornerShape(20.dp)), content = content)

@Composable
fun Divider() = Box(Modifier.fillMaxWidth().height(1.dp).background(LocalPalette.current.line))

@Composable
fun Line(glyph: Glyph, title: String, detail: String? = null, modifier: Modifier = Modifier, end: @Composable () -> Unit = {}) {
    val p = LocalPalette.current
    Row(modifier.fillMaxWidth().heightIn(min = 64.dp).padding(14.dp, 10.dp), Arrangement.spacedBy(13.dp), Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(p.tile), Alignment.Center) { Icon(glyph, p.accent) }
        Column(Modifier.weight(1f)) { Text(title, weight = FontWeight.SemiBold); detail?.let { Hint(it) } }
        end()
    }
}

@Composable
fun NavLine(glyph: Glyph, title: String, detail: String? = null, onClick: () -> Unit) =
    Line(glyph, title, detail, Modifier.clickable(role = Role.Button, onClick = onClick)) { Icon(Glyph.GO) }

@Composable
fun SwitchLine(glyph: Glyph, title: String, detail: String?, on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val p = LocalPalette.current
    Line(glyph, title, detail, Modifier.toggleable(on, enabled = enabled, role = Role.Switch, onValueChange = onChange)) {
        Box(Modifier.size(52.dp, 32.dp).clip(CircleShape).background(if (on) p.accent else p.muted.copy(alpha = if (enabled) .6f else .3f)).padding(4.dp), if (on) Alignment.CenterEnd else Alignment.CenterStart) {
            Box(Modifier.size(24.dp).background(if (on) p.onAccent else Color.White, CircleShape))
        }
    }
}

@Composable
fun Choice(title: String, on: Boolean, detail: String? = null, glyph: Glyph? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(
        Modifier.padding(bottom = 9.dp).fillMaxWidth().heightIn(min = 56.dp).glass(RoundedCornerShape(18.dp), p.field, if (on) p.accent else null)
            .selectable(on, enabled, Role.RadioButton, onClick = onClick).padding(16.dp, 12.dp),
        Arrangement.spacedBy(13.dp), Alignment.CenterVertically,
    ) {
        glyph?.let { Box(Modifier.size(40.dp).background(p.tile, CircleShape), Alignment.Center) { Icon(it, if (enabled) p.accent else p.muted) } }
        Column(Modifier.weight(1f)) { Text(title, weight = FontWeight.SemiBold, color = if (enabled) p.ink else p.muted); detail?.let { Hint(it) } }
        Box(Modifier.size(22.dp).drawBehind { drawCircle(if (on) p.accent else p.muted, size.minDimension / 2 - 1.dp.toPx(), style = Stroke(2.dp.toPx())); if (on) drawCircle(p.accent, 6.dp.toPx()) })
    }
}

@Composable
fun CheckLine(text: String, on: Boolean, onChange: (Boolean) -> Unit) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(6.dp)
    Row(Modifier.padding(bottom = 12.dp).fillMaxWidth().heightIn(min = 52.dp).toggleable(on, role = Role.Checkbox, onValueChange = onChange), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Box(Modifier.size(24.dp).clip(shape).background(if (on) p.accent else p.field).border(2.dp, if (on) p.accent else p.muted, shape), Alignment.Center) { if (on) Icon(Glyph.CHECK, p.onAccent, 18.dp, 3f) }
        Text(text, Modifier.weight(1f), weight = FontWeight.SemiBold)
    }
}

@Composable
fun Steps(step: Int) = Row(Modifier.padding(bottom = 18.dp).fillMaxWidth().clearAndSetSemantics { contentDescription = "Step $step of 4" }, Arrangement.spacedBy(6.dp)) {
    val p = LocalPalette.current
    repeat(4) { Box(Modifier.weight(1f).height(6.dp).clip(CircleShape).background(if (it < step) p.accent else p.ink.copy(alpha = .16f))) }
}

/** A lock on a piece of glass, with a solid circle showing softly through it. */
@Composable
fun GlassLock(modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Box(modifier.size(170.dp, 150.dp).drawBehind {
        fun d(v: Float) = v.dp.toPx()
        val big = Offset(d(120f), d(46f)); val small = Offset(d(35f), d(121f))
        drawCircle(p.accent, d(46f), big); drawCircle(p.shape1, d(29f), small)
        val tile = Path().apply { addRoundRect(RoundRect(d(26f), d(20f), d(142f), d(136f), CornerRadius(d(32f)))) }
        clipPath(tile) {
            drawRect(p.ground)
            for ((c, r, color) in listOf(Triple(big, 46f, p.accent), Triple(small, 29f, p.shape1))) {
                val outer = d(r + 14f)
                drawCircle(Brush.radialGradient(d(r - 14f) / outer to color, d(r) / outer to color.copy(alpha = .5f), 1f to color.copy(alpha = 0f), center = c, radius = outer), outer, c)
            }
            drawRect(Color.White.copy(alpha = if (p.behind < 1f) .16f else .45f))
        }
        drawPath(tile, p.edge, style = Stroke(1.5.dp.toPx()))
    }.clearAndSetSemantics {}, Alignment.Center) { Box(Modifier.padding(top = 6.dp)) { Icon(Glyph.LOCK, p.ink, 62.dp, 1.5f) } }
}

/** A panel that slides over the page. It is part of the same window, so the screenshot block covers it too. */
@Composable
fun SheetPanel(title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    Box(Modifier.fillMaxSize().background(Color(0x70080B14)).pointerInput(onClose) { detectTapGestures { onClose() } }.imePadding(), Alignment.BottomCenter) {
        Column(
            Modifier.statusBarsPadding().padding(top = 20.dp).fillMaxWidth().glass(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), p.sheet)
                .pointerInput(Unit) { detectTapGestures {} }.semantics { paneTitle = title }
                .verticalScroll(rememberScrollState()).padding(18.dp, 18.dp, 18.dp, 18.dp).navigationBarsPadding(),
        ) {
            Row(Modifier.padding(bottom = 12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { Heading(title, Modifier.weight(1f), size = 20.sp); IconBtn(Glyph.CLOSE, "Close", onClick = onClose) }
            content()
        }
    }
}
