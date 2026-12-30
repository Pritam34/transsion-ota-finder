package io.github.transsionota.finder.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.transsionota.finder.core.DebugLogEntry
import kotlin.math.roundToInt

private val RealOverlayEase = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)

/**
 * Real-time Liquid Glass progress overlay — ZERO fake hex loops, ZERO oscillating
 * percentages. Displays strictly real network/manifest bytes, actual stage ticks,
 * and the latest real log events emitted by CheckinClient & PayloadExtractor.
 */
@Composable
fun OtaLoadingOverlay(
    visible: Boolean,
    title: String,
    subtitle: String,
    stageIndex: Int,
    realProgressFraction: Float?,
    recentEvents: List<DebugLogEntry>,
    stages: List<String>,
    colors: GlassColors,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(220, easing = RealOverlayEase)),
        exit = fadeOut(tween(220, easing = RealOverlayEase)),
    ) {
        val smoothReal by animateFloatAsState(
            targetValue = (realProgressFraction ?: 0f).coerceIn(0f, 1f),
            animationSpec = tween(durationMillis = 160, easing = RealOverlayEase),
            label = "realByteProgress",
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.bg.copy(alpha = 0.90f)),
        ) {
            GlassAmbientBackdrop(colors = colors, modifier = Modifier.fillMaxSize())

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                BearDuoPeek(mood = BearMood.SCAN)
                Spacer(Modifier.height(4.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .appCardSurface(colors = colors, shape = RoundedCornerShape(24.dp))
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = title,
                        color = colors.text,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = subtitle,
                        color = colors.muted,
                        fontSize = 12.5.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )

                    Spacer(Modifier.height(16.dp))

                    // Strictly real byte progress when total is known; honest indeterminate otherwise
                    if (realProgressFraction != null) {
                        val pct = (smoothReal * 100f).roundToInt().coerceIn(0, 100)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("Downloading", color = colors.muted, fontSize = 11.sp)
                            Text(
                                text = "$pct%",
                                color = colors.seed,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { smoothReal },
                            color = colors.seed,
                            trackColor = colors.surfaceSoft,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(7.dp)
                                .clip(CircleShape),
                        )
                    } else {
                        LinearProgressIndicator(
                            color = colors.seed,
                            trackColor = colors.surfaceSoft,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(7.dp)
                                .clip(CircleShape),
                        )
                    }

                    Spacer(Modifier.height(16.dp))

                    // Real stage ticks (no loops)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        stages.forEachIndexed { idx, label ->
                            val done = idx < stageIndex
                            val active = idx == stageIndex
                            val col = when {
                                done -> colors.pass
                                active -> colors.seed
                                else -> colors.muted.copy(alpha = 0.55f)
                            }
                            val mark = when {
                                done -> "✓"
                                active -> "●"
                                else -> "○"
                            }
                            Text(
                                text = "$mark $label",
                                color = col,
                                fontSize = 9.5.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.SemiBold,
                            )
                        }
                    }

                    // Last 4 REAL live events (only real responses/offsets/bytes)
                    if (recentEvents.isNotEmpty()) {
                        Spacer(Modifier.height(14.dp))
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(colors.surfaceSoft)
                                .border(1.dp, colors.border.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            recentEvents.takeLast(4).forEach { entry ->
                                Text(
                                    text = "${entry.timestamp}  ${entry.message}",
                                    color = if (entry.isError) colors.err else colors.text.copy(alpha = 0.85f),
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
