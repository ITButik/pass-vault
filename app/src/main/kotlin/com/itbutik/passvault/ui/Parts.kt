package com.itbutik.passvault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
) = BasicText(rich(text), modifier, TextStyle(color = color, fontSize = size, lineHeight = size * 1.35f, fontWeight = weight, textAlign = align))

/** Text between ** marks is bold. */
private fun rich(text: String): AnnotatedString = buildAnnotatedString {
    text.split("**").forEachIndexed { i, part -> if (i % 2 == 1) withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(part) } else append(part) }
}

@Composable
fun Hint(text: String, modifier: Modifier = Modifier) = Text(text, modifier, 14.sp, color = LocalPalette.current.muted)

@Composable
fun Heading(text: String, modifier: Modifier = Modifier, align: TextAlign = TextAlign.Start, size: TextUnit = 18.sp) =
    Text(text, modifier.semantics { heading() }, size, FontWeight.Bold, align = align)

enum class Look { MAIN, SECOND, LINK }

@Composable
fun Btn(text: String, modifier: Modifier = Modifier, look: Look = Look.MAIN, icon: Glyph? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(18.dp)
    val ink = when (look) { Look.MAIN -> p.onAccent; Look.SECOND -> p.ink; Look.LINK -> p.accent }
    Row(
        modifier.fillMaxWidth().heightIn(min = if (look == Look.LINK) 48.dp else 56.dp)
            .then(when (look) { Look.MAIN -> Modifier.clip(shape).background(if (enabled) p.accent else p.accent.copy(alpha = .45f)); Look.SECOND -> Modifier.glass(shape); Look.LINK -> Modifier.clip(shape) })
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 18.dp, vertical = 10.dp),
        Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
    ) {
        icon?.let { Icon(it, ink) }
        Text(text, size = 17.sp, weight = FontWeight.Bold, color = ink, align = TextAlign.Center)
    }
}

@Composable
fun IconBtn(glyph: Glyph, label: String, onClick: () -> Unit) = Box(
    Modifier.size(48.dp).clip(RoundedCornerShape(15.dp)).background(LocalPalette.current.tile)
        .clickable(role = Role.Button, onClickLabel = label, onClick = onClick).semantics { contentDescription = label },
    Alignment.Center,
) { Icon(glyph) }

/** A page: glass title bar on top, buttons at the bottom, and content that scrolls behind both. */
@Composable
fun Page(title: String, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}, footer: (@Composable ColumnScope.() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState()
    SubcomposeLayout(Modifier.fillMaxSize().imePadding()) { area ->
        val loose = area.copy(minWidth = 0, minHeight = 0)
        val top = subcompose("top") {
            Row(
                Modifier.statusBarsPadding().padding(start = 10.dp, end = 10.dp, top = 8.dp).fillMaxWidth().heightIn(min = 64.dp).glass(RoundedCornerShape(24.dp)).padding(8.dp),
                Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
            ) {
                onBack?.let { IconBtn(Glyph.BACK, "Back", it) }
                Heading(title, Modifier.weight(1f).padding(horizontal = 6.dp), size = 22.sp)
                actions()
            }
        }.map { it.measure(loose) }
        val bottom = footer?.let {
            subcompose("bottom") {
                Column(
                    Modifier.fillMaxWidth().glass(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)).padding(16.dp, 12.dp, 16.dp, 14.dp).navigationBarsPadding(),
                    Arrangement.spacedBy(10.dp), content = it,
                )
            }.map { m -> m.measure(loose) }
        }.orEmpty()
        val topH = top.maxOf { it.height }
        val bottomH = bottom.maxOfOrNull { it.height } ?: 0
        val body = subcompose("body") {
            Column(
                Modifier.fillMaxSize().verticalScroll(scroll).padding(start = 16.dp, end = 16.dp, top = topH.toDp() + 18.dp, bottom = bottomH.toDp() + 22.dp)
                    .then(if (footer == null) Modifier.navigationBarsPadding() else Modifier),
                content = content,
            )
        }.map { it.measure(area) }
        layout(area.maxWidth, area.maxHeight) {
            body.forEach { it.place(0, 0) }
            top.forEach { it.place(0, 0) }
            bottom.forEach { it.place(0, area.maxHeight - bottomH) }
        }
    }
}

/** Password box. The keyboard is told not to learn or suggest (S19), and every box has a show button (U3). */
@Composable
fun SecretField(label: String, state: TextFieldState, hint: String? = null, last: Boolean = true, onDone: () -> Unit = {}) {
    val p = LocalPalette.current
    var shown by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(15.dp)
    Column(Modifier.padding(bottom = 16.dp)) {
        Text(label, Modifier.padding(bottom = 6.dp).clearAndSetSemantics {}, 15.sp, FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).glass(shape, p.field, p.ink.copy(alpha = .5f)).padding(end = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicSecureTextField(
                state, Modifier.weight(1f).semantics { contentDescription = label },
                textStyle = TextStyle(color = p.ink, fontSize = 17.sp), cursorBrush = SolidColor(p.accent),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = if (last) ImeAction.Done else ImeAction.Next),
                onKeyboardAction = if (last) KeyboardActionHandler { onDone() } else null,
                textObfuscationMode = if (shown) TextObfuscationMode.Visible else TextObfuscationMode.RevealLastTyped,
                decorator = { inner -> Box(Modifier.padding(14.dp, 13.dp), Alignment.CenterStart) { inner() } },
            )
            Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { shown = !shown }
                .semantics { contentDescription = if (shown) "Hide $label" else "Show $label" }, Alignment.Center) { Icon(if (shown) Glyph.HIDE else Glyph.EYE, p.accent) }
        }
        hint?.let { Hint(it, Modifier.padding(top = 6.dp)) }
    }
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
) { Icon(glyph); Text(text, Modifier.weight(1f), 15.sp) }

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
fun Choice(title: String, on: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(
        Modifier.padding(bottom = 9.dp).fillMaxWidth().heightIn(min = 56.dp).glass(RoundedCornerShape(18.dp), p.field, if (on) p.accent else null)
            .selectable(on, role = Role.RadioButton, onClick = onClick).padding(16.dp, 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), weight = FontWeight.SemiBold)
        Box(Modifier.size(22.dp).drawBehind { drawCircle(if (on) p.accent else p.muted, size.minDimension / 2 - 1.dp.toPx(), style = Stroke(2.dp.toPx())); if (on) drawCircle(p.accent, 6.dp.toPx()) })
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
    Box(Modifier.fillMaxSize().background(Color(0x70080B14)).clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Close", onClick = onClose).imePadding(), Alignment.BottomCenter) {
        Column(
            Modifier.statusBarsPadding().padding(top = 20.dp).fillMaxWidth().glass(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), p.sheet)
                .clickable(remember { MutableInteractionSource() }, null) {}.semantics { paneTitle = title }
                .verticalScroll(rememberScrollState()).padding(18.dp, 18.dp, 18.dp, 18.dp).navigationBarsPadding(),
        ) {
            Row(Modifier.padding(bottom = 12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { Heading(title, Modifier.weight(1f), size = 20.sp); IconBtn(Glyph.CLOSE, "Close", onClose) }
            content()
        }
    }
}
