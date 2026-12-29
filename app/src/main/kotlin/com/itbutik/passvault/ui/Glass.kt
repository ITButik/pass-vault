package com.itbutik.passvault.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.hypot
import kotlin.math.max

/** The Dusk colours. [veil] is how much the glass covers the shapes behind it: higher is more solid. */
@Immutable
class Palette(
    val ground: Color, val shape1: Color, val shape2: Color, val shape3: Color,
    val ink: Color, val muted: Color, val accent: Color, val onAccent: Color,
    val veil: Color, val field: Color, val edge: Color, val line: Color, val tile: Color, val sheet: Color,
    val warn: Color, val danger: Color, val dangerText: Color, /** The accent, dark enough to read on the bare backdrop. */ val link: Color, val behind: Float,
)

val DuskLight = Palette(
    ground = Color(0xFFECEEF5), shape1 = Color(0xFF9FACDF), shape2 = Color(0xFFE8BFC6), shape3 = Color(0xFFA9D0E2),
    ink = Color(0xFF191D2E), muted = Color(0xFF3C4051), accent = Color(0xFF3B4A94), onAccent = Color.White,
    veil = Color.White.copy(alpha = .7f), field = Color.White.copy(alpha = .8f), edge = Color.White.copy(alpha = .9f),
    line = Color(0x21191D2E), tile = Color.White.copy(alpha = .66f), sheet = Color.White.copy(alpha = .9f),
    warn = Color(0xE6FFF3D6), danger = Color(0xE6FFE2DE), dangerText = Color(0xFF811711), link = Color(0xFF303D79), behind = 1f,
)
val DuskDark = Palette(
    ground = Color(0xFF0E1019), shape1 = Color(0xFF333F77), shape2 = Color(0xFF5E3843), shape3 = Color(0xFF27505F),
    ink = Color(0xFFF1F3F7), muted = Color(0xFFD0D3DC), accent = Color(0xFFBCC7F8), onAccent = Color(0xFF0E1019),
    veil = Color.White.copy(alpha = .09f), field = Color.White.copy(alpha = .12f), edge = Color.White.copy(alpha = .22f),
    line = Color.White.copy(alpha = .13f), tile = Color.White.copy(alpha = .12f), sheet = Color(0xF01B1E2B),
    warn = Color(0x73825F19), danger = Color(0x808C2828), dangerText = Color(0xFFFFACA3), link = Color(0xFFBCC7F8), behind = .6f,
)

val LocalPalette = staticCompositionLocalOf { DuskLight }
private val LocalStage = staticCompositionLocalOf { Stage() }

/** Where the backdrop is, so each piece of glass can draw the blurred shapes that sit behind it. */
class Stage { var size by mutableStateOf(IntSize.Zero); var origin by mutableStateOf(Offset.Zero) }

/** Draws the backdrop's circles. [soft] fades their edges, which is what frosted glass does to them. */
private fun DrawScope.shapes(p: Palette, stage: Size, soft: Float, alpha: Float, at: Offset = Offset.Zero) {
    fun circle(x: Float, y: Float, share: Float, color: Color) {
        val c = Offset(stage.width * x, stage.height * y)
        val r = share * hypot(max(c.x, stage.width - c.x), max(c.y, stage.height - c.y))
        // Skips circles that don't touch this piece of glass, so long lists stay smooth.
        val near = Offset((c.x - at.x).coerceIn(0f, size.width), (c.y - at.y).coerceIn(0f, size.height)) + at - c
        if (near.getDistance() > r + soft) return
        if (soft == 0f) drawCircle(color, r, c)
        else {
            val outer = r + soft
            val clear = color.copy(alpha = 0f)
            drawCircle(Brush.radialGradient((r - soft) / outer to color.copy(alpha = alpha), r / outer to color.copy(alpha = alpha * .5f), 1f to clear, center = c, radius = outer), outer, c)
        }
    }
    circle(.14f, .98f, .17f, p.shape1); circle(.88f, .70f, .21f, p.shape3)
    circle(.04f, .43f, .23f, p.shape2); circle(.92f, .13f, .25f, p.shape1)
}

@Composable
fun Backdrop(dark: Boolean = isSystemInDarkTheme(), content: @Composable BoxScope.() -> Unit) {
    val palette = if (dark) DuskDark else DuskLight
    val stage = remember { Stage() }
    CompositionLocalProvider(LocalPalette provides palette, LocalStage provides stage) {
        Box(Modifier.fillMaxSize().onSizeChanged { stage.size = it }.onGloballyPositioned { stage.origin = it.positionInWindow() }
            .drawBehind { drawRect(palette.ground); shapes(palette, size, 0f, 1f) }, content = content)
    }
}

/**
 * Frosted glass: the shapes behind it, blurred, under a pale veil with a bright edge. The backdrop never moves,
 * so the blur can be drawn directly. That looks the same on Android 11 and costs slow phones nothing.
 */
fun Modifier.glass(shape: Shape, fill: Color? = null, edge: Color? = null): Modifier = composed {
    val p = LocalPalette.current
    val stage = LocalStage.current
    var at by remember { mutableStateOf<LayoutCoordinates?>(null, androidx.compose.runtime.neverEqualPolicy()) }
    clip(shape).onGloballyPositioned { at = it }.drawBehind {
        val here = (at?.takeIf { it.isAttached }?.positionInWindow() ?: Offset.Zero) - stage.origin
        drawRect(p.ground)
        drawContext.canvas.save(); drawContext.transform.translate(-here.x, -here.y)
        shapes(p, Size(stage.size.width.toFloat(), stage.size.height.toFloat()), 26.dp.toPx(), p.behind, here)
        drawContext.canvas.restore()
        drawRect(fill ?: p.veil)
        drawOutline(shape.createOutline(size, layoutDirection, this), edge ?: p.edge, style = Stroke(2.dp.toPx()))
    }
}

enum class Glyph(val data: String) {
    BACK("M15 5l-7 7 7 7"), CLOSE("M6 6l12 12M18 6L6 18"), GO("M9 5l7 7-7 7"),
    LOCK("M6 11h12v9H6z M8.5 11V8a3.5 3.5 0 0 1 7 0v3"),
    SETTINGS("M4 7h9M17 7h3M4 17h3M11 17h9M15 4.5v5M9 14.5v5"),
    EYE("M2.5 12S6 5.5 12 5.5 21.5 12 21.5 12 18 18.5 12 18.5 2.5 12 2.5 12z M12 9a3 3 0 1 0 0 6 3 3 0 0 0 0 -6z"),
    HIDE("M4 4l16 16 M9.5 5.9A9 9 0 0 1 12 5.5c6 0 9.5 6.5 9.5 6.5a16 16 0 0 1 -2.7 3.4 M6 7.7A16 16 0 0 0 2.5 12S6 18.5 12 18.5a9 9 0 0 0 4 -0.9"),
    FINGER("M6 17c1 -2 1 -3.5 1 -5a5 5 0 0 1 10 0c0 3 -0.5 5 -1.5 7.5 M9.5 20c1.5 -3 2 -5 2 -8 M4 13c0 -6 3 -9 8 -9s8 3.5 8 8c0 1.5 0 3 -0.3 4.5 M12.5 21c0.8 -1.5 1.3 -3 1.6 -4.5"),
    PASSWORD("M4 8h16v9H4z M8 12.5h0.01 M12 12.5h0.01 M16 12.5h0.01"),
    KEY("M8 11a4 4 0 1 0 0 8 4 4 0 0 0 0 -8z M11 12l8 -8 M15.5 7.5l3 3"),
    CLOCK("M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0 -18z M12 7v5l3 2"), BACKUP("M12 15V4M8 8l4 -4 4 4M4 14v6h16v-6"),
    WARN("M12 4l9 16H3z M12 10v4 M12 17h0.01"), INFO("M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0 -18z M12 11v5 M12 8h0.01"),
    PHONE("M7 3h10v18H7z M11 18h2"), OPEN("M6 11h12v9H6z M8.5 11V8a3.5 3.5 0 0 1 6.8 -1.2"),
    PLUS("M12 5v14M5 12h14"), CHECK("M5 12l5 5L19 7"), FIND("M11 4a7 7 0 1 0 0 14 7 7 0 0 0 0 -14z M16 16l4.5 4.5"),
    COPY("M9 9h11v11H9z M5 15H4V4h11v1"), EDIT("M4 20l1 -4.5L16 4.5l3.5 3.5L8.5 19z M14 6.5l3.5 3.5"),
    BIN("M4 7h16 M9 7V4h6v3 M6 7l1 13h10l1 -13 M10 11v5 M14 11v5"),
    GLOBE("M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0 -18z M3 12h18 M12 3c3 3 3.5 6 3.5 9s-0.5 6 -3.5 9c-3 -3 -3.5 -6 -3.5 -9S9 6 12 3"),
    MAIL("M3 6h18v13H3z M3 7l9 7 9 -7"), BANK("M3 10l9 -6 9 6z M5 10v8M10 10v8M14 10v8M19 10v8M3 20h18"),
    CARD("M3 6h18v13H3z M3 10h18M6 15h4"), UPI("M7 3h10v18H7z M11 18h2M10 8h4M10 11h4M12 8v6"),
    WIFI("M2.5 9a14 14 0 0 1 19 0 M6 13a9 9 0 0 1 12 0 M9 16.5a4.5 4.5 0 0 1 6 0 M12 20h0.01"),
    NOTE("M5 3h10l4 4v14H5z M9 11h6M9 15h6"),
    DOWN("M12 4v11M8 11l4 4 4 -4M4 14v6h16v-6"), GRID("M4 4h7v7H4z M13 4h7v7h-7z M4 13h7v7H4z M13 13h7v7h-7z"),
    CAR("M4 16v-4l2 -5h12l2 5v4z M4 12h16 M7 16v2 M17 16v2"), HOUSE("M4 11l8 -7 8 7v9H4z M10 20v-6h4v6"),
    HEART("M12 20S4 15 4 9a4 4 0 0 1 8 -1.5A4 4 0 0 1 20 9c0 6 -8 11 -8 11z"),
    ID("M3 5h18v14H3z M8.5 9a2 2 0 1 0 0 4 2 2 0 0 0 0 -4z M5.5 16c0.5 -1.5 5.5 -1.5 6 0 M15 10h3 M15 14h3");

    companion object {
        /** The icon saved with an item type. */
        fun ofType(icon: String) = when (icon) { "globe" -> GLOBE; "mail" -> MAIL; "bank" -> BANK; "card" -> CARD; "upi" -> UPI; "wifi" -> WIFI
            "id" -> ID; "car" -> CAR; "home" -> HOUSE; "heart" -> HEART; "key" -> KEY; "dots" -> PASSWORD; else -> NOTE }
    }
}

@Composable
fun Icon(glyph: Glyph, tint: Color = LocalPalette.current.ink, size: Dp = 24.dp, line: Float = 1.9f) {
    val path = remember(glyph) { PathParser().parsePathString(glyph.data).toPath() }
    Canvas(Modifier.size(size)) {
        scale(this.size.width / 24f, Offset.Zero) { drawPath(path, tint, style = Stroke(line, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
    }
}
