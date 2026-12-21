package com.scaevo.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.scaevo.ui.theme.LocalAppearance
import kotlin.math.roundToInt

@Composable
internal fun ChartTouchArea(
    key: Any,
    modifier: Modifier = Modifier,
    hit: (Offset, Size) -> String?,
    content: @Composable (Modifier) -> Unit
) {
    var selection by remember(key) { mutableStateOf<Pair<Offset, String>?>(null) }
    val currentHit by rememberUpdatedState(hit)
    DisposableEffect(key) { onDispose { selection = null } }
    val touch = modifier.pointerInput(key) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val dimensions = Size(size.width.toFloat(), size.height.toFloat())
                selection = currentHit(down.position, dimensions)?.let { down.position to it }
                var scrubbing = false
                try { do {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    val change = event.changes.firstOrNull { it.id == down.id }
                    if (change == null || change.isConsumed || !change.pressed) {
                        selection = null
                        break
                    }
                    selection = currentHit(change.position, dimensions)?.let { change.position to it }
                    val travel = change.position - down.position
                    if (!scrubbing && kotlin.math.abs(travel.x) > viewConfiguration.touchSlop &&
                        kotlin.math.abs(travel.x) > kotlin.math.abs(travel.y)) scrubbing = true
                    // Horizontal inspection belongs to the graph, not the parent tab gesture.
                    if (scrubbing) change.consume()
                    val final = awaitPointerEvent(PointerEventPass.Final)
                    if (!scrubbing && final.changes.any { it.id == down.id && it.isConsumed }) break
                } while (true) } finally { selection = null }
            }
        }
    Box(touch) {
        content(Modifier.fillMaxSize())
        selection?.let { (point, text) -> ChartBubble(point, text) }
    }
}

@Composable
private fun ChartBubble(point: Offset, text: String) {
    val density = LocalDensity.current
    val margin = with(density) { 8.dp.roundToPx() }
    var tail by remember { mutableStateOf(.5f to false) }
    val position = remember(point, margin) {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize,
                layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
                val xTouch = anchorBounds.left + point.x.roundToInt()
                val yTouch = anchorBounds.top + point.y.roundToInt()
                val x = (xTouch - popupContentSize.width / 2)
                    .coerceIn(margin, (windowSize.width - popupContentSize.width - margin).coerceAtLeast(margin))
                val below = yTouch - popupContentSize.height < margin
                val y = (if (below) yTouch else yTouch - popupContentSize.height)
                    .coerceIn(margin, (windowSize.height - popupContentSize.height - margin).coerceAtLeast(margin))
                val fraction = ((xTouch - x).toFloat() / popupContentSize.width.coerceAtLeast(1)).coerceIn(.1f, .9f)
                val next = fraction to below
                if (tail != next) tail = next
                return IntOffset(x, y)
            }
        }
    }
    val reduced = LocalAppearance.current.reducedMotion
    var visible by remember { mutableStateOf(reduced) }
    androidx.compose.runtime.LaunchedEffect(Unit) { visible = true }
    val scale by animateFloatAsState(if (visible) 1f else .4f,
        tween(if (reduced) 0 else 120), label = "Chart detail")
    Popup(popupPositionProvider = position, properties = PopupProperties(focusable = false, clippingEnabled = true)) {
        val color = MaterialTheme.colorScheme.inverseSurface
        Box(Modifier.wrapContentSize().graphicsLayer {
            scaleX = scale; scaleY = scale
            transformOrigin = TransformOrigin(tail.first, if (tail.second) 0f else 1f)
        }.drawBehind {
            val x = size.width * tail.first
            val edge = if (tail.second) 0f else size.height
            val direction = if (tail.second) 1f else -1f
            drawCircle(color, 3.dp.toPx(), Offset(x, edge + direction * 3.dp.toPx()))
            drawCircle(color, 6.dp.toPx(), Offset(x, edge + direction * 10.dp.toPx()))
        }) {
            Surface(Modifier.padding(vertical = 10.dp).widthIn(max = 180.dp),
                shape = RoundedCornerShape(18.dp), color = color,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    text.lineSequence().take(5).forEach { line ->
                        Text(line, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}
