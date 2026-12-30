package io.github.transsionota.finder.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Sticky floating Liquid Glass pill bottom dock with 3 clean tabs
 * (Updates · Devices · Partitions), spring-sliding active pill, drag-to-switch,
 * and scroll-direction auto-hide — ported from ArundharaMods Integrity Detector.
 */
@Composable
fun FloatingNavDock(
    tabs: List<AppTab>,
    selectedTab: AppTab,
    pagerFraction: Float,
    visible: Boolean,
    colors: GlassColors,
    onSelect: (AppTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val hidden = remember { Animatable(if (visible) 0f else 1f) }
    LaunchedEffect(visible) {
        if (visible) {
            hidden.animateTo(0f, spring(dampingRatio = 0.82f, stiffness = 300f))
        } else {
            hidden.animateTo(1f, tween(durationMillis = 260, easing = FastOutSlowInEasing))
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                val p = hidden.value.coerceIn(0f, 1.1f)
                val vis = (1f - p).coerceIn(0f, 1f)
                translationY = p * (size.height * 1.15f)
                alpha = vis
                val sc = 0.94f + 0.06f * vis
                scaleX = sc
                scaleY = sc
            }
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .widthIn(max = 390.dp)
                .fillMaxWidth()
                .shadow(elevation = 14.dp, shape = CircleShape, clip = false)
                .background(
                    color = colors.surfaceSolid.copy(alpha = if (colors.dark) 0.90f else 0.94f),
                    shape = CircleShape,
                )
                .appCardSurface(colors = colors, shape = CircleShape)
                .padding(5.dp),
        ) {
            val tabCount = tabs.size
            val gap = 4.dp
            val slotW = (maxWidth - gap * (tabCount - 1)) / tabCount
            val density = LocalDensity.current
            val stepPx = with(density) { (slotW + gap).toPx() }.coerceAtLeast(1f)
            var isDragging by remember { mutableStateOf(false) }
            var dragFraction by remember { mutableFloatStateOf(selectedTab.ordinal.toFloat()) }
            var settlingTarget by remember { mutableStateOf<Float?>(null) }

            LaunchedEffect(pagerFraction, settlingTarget) {
                val st = settlingTarget
                if (st != null && abs(pagerFraction - st) < 0.02f) {
                    settlingTarget = null
                }
            }

            val smoothFraction = when {
                isDragging -> dragFraction
                settlingTarget != null -> {
                    val settled by animateFloatAsState(
                        targetValue = settlingTarget!!,
                        animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing),
                        label = "dockPillSettle",
                    )
                    settled
                }
                else -> pagerFraction.coerceIn(0f, (tabCount - 1).toFloat())
            }
            val pillOffset = (slotW + gap) * smoothFraction

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(stepPx, tabs) {
                        detectHorizontalDragGestures(
                            onDragStart = {
                                settlingTarget = null
                                isDragging = true
                                dragFraction = pagerFraction.coerceIn(0f, (tabCount - 1).toFloat())
                            },
                            onHorizontalDrag = { _, dragAmount ->
                                dragFraction = (dragFraction + dragAmount / stepPx).coerceIn(0f, (tabCount - 1).toFloat())
                            },
                            onDragEnd = {
                                val targetIdx = dragFraction.roundToInt().coerceIn(0, tabCount - 1)
                                settlingTarget = targetIdx.toFloat()
                                isDragging = false
                                onSelect(tabs[targetIdx])
                            },
                            onDragCancel = {
                                settlingTarget = null
                                isDragging = false
                            },
                        )
                    },
            ) {
                // Sliding Liquid Glass accent pill
                Box(
                    modifier = Modifier
                        .offset(x = pillOffset)
                        .width(slotW)
                        .height(42.dp)
                        .appAccentSurface(colors, CircleShape),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    tabs.forEach { tab ->
                        val selected = tab == selectedTab
                        val scale by animateFloatAsState(
                            targetValue = if (selected) 1f else 0.95f,
                            animationSpec = tween(durationMillis = 180),
                            label = "dockTabScale",
                        )
                        val icon = when (tab) {
                            AppTab.UPDATES -> AppIcons.Download
                            AppTab.DEVICES -> AppIcons.Devices
                            AppTab.PARTITIONS -> AppIcons.Layers
                        }
                        val fg = if (selected) onAccentColor(colors.seed) else colors.muted
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .height(42.dp)
                                .clip(CircleShape)
                                .selectable(
                                    selected = selected,
                                    role = Role.Tab,
                                    onClick = { onSelect(tab) },
                                )
                                .padding(horizontal = 6.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = tab.label,
                                tint = fg,
                                modifier = Modifier
                                    .size(17.dp)
                                    .graphicsLayer {
                                        scaleX = scale
                                        scaleY = scale
                                    },
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = tab.label,
                                color = fg,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.graphicsLayer {
                                    scaleX = scale
                                    scaleY = scale
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
