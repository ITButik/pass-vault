package com.itbutik.passvault

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.itbutik.passvault.ui.DuskDark
import com.itbutik.passvault.ui.DuskLight
import com.itbutik.passvault.ui.Palette
import org.junit.Assert.assertTrue
import org.junit.Test

/** Text must stay readable on every background it can land on: at least 4.5 to 1, the usual accessibility rule (U7, U8). */
class ContrastTest {
    private fun ratio(a: Color, b: Color): Float { val x = a.luminance() + .05f; val y = b.luminance() + .05f; return maxOf(x, y) / minOf(x, y) }

    private fun check(name: String, p: Palette) {
        // The bare backdrop, and the same places seen through glass.
        val bare = listOf(p.ground, p.shape1, p.shape2, p.shape3)
        val behind = listOf(p.ground) + listOf(p.shape1, p.shape2, p.shape3).map { it.copy(alpha = p.behind).compositeOver(p.ground) }
        fun on(fill: Color) = behind.map { fill.compositeOver(it) }
        fun need(what: String, text: Color, backs: List<Color>) = backs.forEach { assertTrue("$name: $what is %.2f".format(ratio(text, it)), ratio(text, it) >= 4.5f) }
        need("text on the backdrop", p.ink, bare); need("quiet text on the backdrop", p.muted, bare)
        for ((fill, where) in listOf(p.veil to "glass", p.field to "a box", p.sheet to "a panel", p.warn to "a warning", p.danger to "a danger note")) { need("text on $where", p.ink, on(fill)) }
        for ((fill, where) in listOf(p.veil to "glass", p.field to "a box", p.sheet to "a panel")) { need("quiet text on $where", p.muted, on(fill)) }
        need("error on a panel", p.dangerText, on(p.sheet)); need("error on the backdrop", p.dangerText, bare)
        need("link on a panel", p.link, on(p.sheet)); need("link on the backdrop", p.link, bare); need("button text", p.onAccent, listOf(p.accent)); need("delete button", Color.White, listOf(Color(0xFFB3261E)))
    }
    @Test fun light() = check("light", DuskLight)
    @Test fun dark() = check("dark", DuskDark)
}
