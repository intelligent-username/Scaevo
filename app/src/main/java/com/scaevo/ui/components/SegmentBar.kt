package com.scaevo.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.scaevo.ui.theme.LocalAppearance

@Composable
fun SegmentBar(labels: List<String>, selected: Int, modifier: Modifier = Modifier,
               minCell: Dp = 64.dp, onSelect: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val duration = if (LocalAppearance.current.reducedMotion) 0 else SelectionMotionMillis
    val scroll = rememberScrollState()
    val inner = RoundedCornerShape(14.dp)
    val outer = RoundedCornerShape(18.dp)
    val density = LocalDensity.current
    BoxWithConstraints(modifier.fillMaxWidth().clip(outer).background(colors.surfaceVariant)
        .border(1.dp, colors.onSurface.copy(alpha = .09f), outer).padding(4.dp)) {
        val width = with(density) {
            maxOf(constraints.maxWidth / labels.size, (minCell * fontScale.coerceAtLeast(1f)).roundToPx()).toDp()
        }
        val viewport = maxWidth
        val position by animateDpAsState(width * selected, tween(duration), label = "Selected tab")
        LaunchedEffect(selected, width, viewport) {
            val left = with(density) { (width * selected + (width - viewport) / 2).roundToPx() }
            if (duration == 0) scroll.scrollTo(left) else scroll.animateScrollTo(left, tween(duration))
        }
        Box(Modifier.align(Alignment.Center).horizontalScroll(scroll, enabled = width * labels.size > viewport)) {
            Box(Modifier.matchParentSize()) {
                Box(Modifier.offset(x = position).width(width).fillMaxHeight()
                    .shadow(2.dp, inner).background(colors.surface, inner).border(1.dp, colors.primary, inner))
            }
            Row(Modifier.selectableGroup().height(IntrinsicSize.Min)) {
                labels.forEachIndexed { i, label ->
                    val emphasis by animateFloatAsState(if (i == selected) 1f else .96f, tween(duration), label = "Tab emphasis")
                    val interaction = remember { MutableInteractionSource() }
                    val pressed by interaction.collectIsPressedAsState()
                    Box(Modifier.width(width).fillMaxHeight().heightIn(min = 48.dp).clip(inner)
                        .background(if (pressed) colors.primary.copy(alpha = .14f) else Color.Transparent)
                        .selectable(i == selected, interactionSource = interaction, indication = null,
                            role = Role.Tab) { onSelect(i) }
                        .padding(horizontal = 2.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
                        Text(label, Modifier.graphicsLayer { scaleX = emphasis; scaleY = emphasis },
                            textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (i == selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (i == selected) colors.primary else colors.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
