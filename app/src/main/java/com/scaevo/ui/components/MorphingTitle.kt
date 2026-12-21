package com.scaevo.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.scaevo.ui.theme.LocalAppearance

internal const val SelectionMotionMillis = 260

private data class Glyph(val char: Char, val layout: TextLayoutResult, val x: Float,
                         val scale: Float = 1f, val alpha: Float = 1f)
private data class TitleLayout(val text: String, val layout: TextLayoutResult, val glyphs: List<Glyph>)
private data class GlyphMove(val from: Glyph, val to: Glyph)
private data class TitleMotion(val target: TitleLayout, val moves: List<GlyphMove>)

@Composable
fun MorphingTitle(title: String, modifier: Modifier = Modifier,
                  style: TextStyle = MaterialTheme.typography.headlineMedium) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val target = remember(title, style, measurer, density) { measureTitle(title, style, measurer) }
    val color = MaterialTheme.colorScheme.onSurface
    val reduced = LocalAppearance.current.reducedMotion
    val progress = remember { Animatable(1f) }
    var motion by remember { mutableStateOf(TitleMotion(target, emptyList())) }
    LaunchedEffect(target, reduced) {
        if (motion.target != target) {
            val visible = visibleGlyphs(motion, progress.value)
            motion = TitleMotion(target, makeMoves(visible, target.glyphs))
            progress.snapTo(0f)
        }
        if (reduced) progress.snapTo(1f)
        else if (progress.value < 1f) progress.animateTo(1f, tween(SelectionMotionMillis))
    }
    val height = with(density) { target.layout.size.height.toDp().coerceAtLeast(36.dp) }
    Canvas(modifier.fillMaxWidth().height(height).semantics { contentDescription = title; heading() }) {
        if (progress.value >= 1f && motion.target == target) {
            drawText(target.layout, color = color)
        } else {
            visibleGlyphs(motion, progress.value).forEach { glyph ->
                scale(glyph.scale.coerceAtLeast(.001f), pivot = Offset(glyph.x, 0f)) {
                    drawText(glyph.layout, color = color, topLeft = Offset(glyph.x, 0f), alpha = glyph.alpha)
                }
            }
        }
    }
}

private fun measureTitle(text: String, style: TextStyle, measurer: TextMeasurer): TitleLayout {
    val layout = measurer.measure(text, style)
    val glyphs = text.mapIndexed { index, char ->
        Glyph(char, measurer.measure(char.toString(), style), layout.getBoundingBox(index).left)
    }
    return TitleLayout(text, layout, glyphs)
}

private fun visibleGlyphs(motion: TitleMotion, fraction: Float): List<Glyph> {
    if (motion.moves.isEmpty() || fraction >= 1f) return motion.target.glyphs
    return motion.moves.map { move ->
        move.from.copy(x = mix(move.from.x, move.to.x, fraction),
            scale = mix(move.from.scale, move.to.scale, fraction),
            alpha = mix(move.from.alpha, move.to.alpha, fraction))
    }.filter { it.alpha > .001f && it.scale > .001f }
}

private fun mix(start: Float, end: Float, fraction: Float) = start + (end - start) * fraction

private fun makeMoves(source: List<Glyph>, target: List<Glyph>): List<GlyphMove> {
    val limited = source.sortedByDescending { it.alpha * it.scale }
        .take(maxOf(1, target.size * 2)).sortedBy { it.x }
    val matches = matchGlyphs(limited, target)
    val outgoing = limited.mapIndexed { index, glyph ->
        val destination = matches[index]?.let(target::get)
        val slot = target.getOrNull(index.coerceAtMost(target.lastIndex))?.x ?: glyph.x
        GlyphMove(glyph, destination ?: glyph.copy(x = slot, scale = 0f, alpha = 0f))
    }
    val incoming = target.mapIndexedNotNull { index, glyph ->
        if (index in matches.values) null else {
            val slot = limited.getOrNull(index.coerceAtMost(limited.lastIndex))?.x ?: glyph.x
            GlyphMove(glyph.copy(x = slot, scale = 0f, alpha = 0f), glyph)
        }
    }
    return outgoing + incoming
}

private fun matchGlyphs(source: List<Glyph>, target: List<Glyph>): Map<Int, Int> {
    var cursor = 0
    return buildMap {
        source.forEachIndexed { index, glyph ->
            val found = (cursor until target.size).firstOrNull { target[it].char == glyph.char }
            if (found != null) { put(index, found); cursor = found + 1 }
        }
    }
}
