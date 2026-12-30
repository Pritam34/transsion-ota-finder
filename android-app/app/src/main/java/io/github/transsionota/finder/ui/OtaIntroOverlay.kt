package io.github.transsionota.finder.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

private const val INTRO_MS = 3200
private const val OUTRO_AT = 2780f

private fun clamp01(v: Float, a: Float = 0f, b: Float = 1f) = max(a, min(b, v))
private fun easeOutCubic(x: Float): Float = 1f - (1f - x).pow(3)
private fun easeInOutCubic(x: Float): Float = if (x < 0.5f) 4f * x * x * x else 1f - (-2f * x + 2f).pow(3) / 2f
private fun easeOutBack(x: Float): Float {
    val c1 = 1.70158f
    val c3 = c1 + 1f
    return 1f + c3 * (x - 1f).pow(3) + c1 * (x - 1f).pow(2)
}

/**
 * 3.2-second Bubu & Dudu articulated walking intro adapted from ArundharaMods
 * Integrity Detector to Transsion OTA's mint-emerald & cyan palette (Infinix · TECNO · itel).
 */
@Composable
fun OtaIntroOverlay(
    colors: GlassColors,
    onOutroProgress: (Float) -> Unit,
    onFinished: () -> Unit,
    replayKey: Int = 0,
) {
    val scope = rememberCoroutineScope()
    val timeMs = remember { Animatable(0f) }
    val skipFade = remember { Animatable(1f) }
    val interaction = remember { MutableInteractionSource() }

    LaunchedEffect(replayKey) {
        skipFade.snapTo(1f)
        timeMs.snapTo(0f)
        onOutroProgress(0f)
        timeMs.animateTo(INTRO_MS.toFloat(), tween(INTRO_MS, easing = LinearEasing)) {
            if (value >= OUTRO_AT) {
                onOutroProgress(easeInOutCubic(clamp01((value - OUTRO_AT) / (INTRO_MS - OUTRO_AT))))
            }
        }
        onOutroProgress(1f)
        onFinished()
    }

    val t = timeMs.value
    val outro = if (t >= OUTRO_AT) easeInOutCubic(clamp01((t - OUTRO_AT) / (INTRO_MS - OUTRO_AT))) else 0f
    val alpha = (1f - outro) * skipFade.value
    val scaleVal = 1f + outro * 0.06f

    val isDark = colors.dark
    val seed = colors.seed
    val seed2 = colors.seed2
    val fg = colors.text
    val muted = colors.muted
    val cardBg = if (isDark) Color(0xFF0E1D21) else Color.White
    val screenBg = if (isDark) Color(0xFF081214) else Color(0xFFEAF5F3)
    val rowBg = if (isDark) Color(0xFF14282D) else Color.White
    val strokeCol = if (isDark) Color(0xFF2B524E) else Color(0xFFA9CFC9)

    val shieldBrush = remember {
        Brush.linearGradient(
            colorStops = arrayOf(0f to Color(0xFF00E6A8), 0.52f to Color(0xFF00C4C8), 1f to Color(0xFF0284C7)),
            start = Offset(-26f, -24f),
            end = Offset(26f, 25f),
        )
    }

    val titlePaint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
        }
    }
    val monoPaint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                this.alpha = alpha
                scaleX = scaleVal
                scaleY = scaleVal
            }
            .background(colors.bg)
            .clickable(interactionSource = interaction, indication = null) {
                scope.launch {
                    timeMs.stop()
                    onOutroProgress(1f)
                    skipFade.animateTo(0f, tween(160))
                    onFinished()
                }
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val logicalW = 300f
            val logicalH = 340f
            val rawFit = min(size.width / logicalW, size.height / logicalH)
            val fitScale = min(rawFit * 0.94f, 1.75f * density)
            val tx = (size.width - logicalW * fitScale) / 2f
            val ty = (size.height - logicalH * fitScale) / 2f

            translate(left = tx, top = ty) {
                scale(scaleX = fitScale, scaleY = fitScale, pivot = Offset.Zero) {
                    val walkT = clamp01(t / 820f)
                    val xOff = -150f * (1f - easeOutCubic(walkT))
                    val phoneX = 90f * (1f - easeOutCubic(clamp01((t - 60f) / 620f)))
                    val isWalking = t < 820f
                    val inInf = t in 820f..1369.9f
                    val inTec = t in 1370f..1919.9f
                    val inItel = t in 1920f..2379.9f
                    val isDone = t >= 2380f
                    val isScanning = inInf || inTec || inItel
                    val pct = if (isDone) 100 else (clamp01(t / 2380f) * 99f).roundToInt()

                    // Ambient emerald radial glow
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(seed.copy(alpha = 0.24f * clamp01(t / 500f)), Color.Transparent),
                            center = Offset(150f, 150f),
                            radius = 132f,
                        ),
                        radius = 132f,
                        center = Offset(150f, 150f),
                    )

                    // Floor line
                    drawLine(
                        brush = Brush.horizontalGradient(
                            listOf(Color.Transparent, seed.copy(alpha = 0.45f), Color.Transparent),
                            startX = 18f,
                            endX = 282f,
                        ),
                        start = Offset(18f, 224f),
                        end = Offset(282f, 224f),
                        strokeWidth = 1.5f,
                    )

                    // Header wordmark "Transsion OTA"
                    val bp = easeOutCubic(clamp01((t - 120f) / 360f))
                    val brandY = 46f - (1f - bp) * 8f
                    if (bp > 0.01f) {
                        titlePaint.color = fg.copy(alpha = bp).toArgb()
                        titlePaint.textSize = 16.5f
                        titlePaint.textAlign = android.graphics.Paint.Align.CENTER
                        drawContext.canvas.nativeCanvas.drawText("Transsion", 128f, brandY, titlePaint)
                        drawRoundRect(
                            color = seed.copy(alpha = 0.20f * bp),
                            topLeft = Offset(174f, brandY - 12f),
                            size = Size(34f, 15f),
                            cornerRadius = CornerRadius(4f, 4f),
                        )
                        monoPaint.color = seed.copy(alpha = bp).toArgb()
                        monoPaint.textSize = 9.5f
                        monoPaint.textAlign = android.graphics.Paint.Align.CENTER
                        drawContext.canvas.nativeCanvas.drawText("OTA", 191f, brandY - 1.5f, monoPaint)
                    }

                    // Sparkle burst on completion
                    if (isDone) {
                        val rp = clamp01((t - 2380f) / 420f)
                        drawCircle(
                            color = seed.copy(alpha = (1f - rp) * 0.72f),
                            radius = 16f + rp * 58f,
                            center = Offset(231f, 149f),
                            style = Stroke(width = 2.4f),
                        )
                        val spCols = listOf(Color(0xFF66E85A), Color(0xFF38BDF8), Color(0xFFFF6B6B), seed)
                        for (i in 0 until 12) {
                            val ang = (i / 12f) * (2f * PI.toFloat())
                            val dist = (1f - (1f - rp).pow(2.2f)) * (32f + (i % 3) * 14f)
                            drawCircle(
                                color = spCols[i % spCols.size].copy(alpha = 1f - rp),
                                radius = 3f * (1f - rp * 0.4f),
                                center = Offset(231f + cos(ang) * dist, 149f + sin(ang) * dist),
                            )
                        }
                    }

                    // Target phone with Infinix / TECNO / itel rows
                    val phoneAlpha = easeOutCubic(clamp01((t - 60f) / 300f))
                    if (phoneAlpha > 0.01f) {
                        translate(left = phoneX, top = 0f) {
                            drawOval(Color.Black.copy(alpha = 0.30f * phoneAlpha), Offset(198f, 219f), Size(66f, 10f))
                            drawRoundRect(cardBg.copy(alpha = phoneAlpha), Offset(191f, 79f), Size(80f, 140f), CornerRadius(15f, 15f))
                            drawRoundRect(strokeCol.copy(alpha = phoneAlpha), Offset(191f, 79f), Size(80f, 140f), CornerRadius(15f, 15f), style = Stroke(2f))
                            drawRoundRect(screenBg.copy(alpha = phoneAlpha), Offset(198f, 88f), Size(66f, 122f), CornerRadius(8f, 8f))

                            val rows = listOf(
                                Triple("Infinix", 108f, Color(0xFF56D854) to if (inInf) 1 else if (inTec || inItel || isDone) 2 else 0),
                                Triple("TECNO", 138f, Color(0xFF3898FF) to if (inTec) 1 else if (inItel || isDone) 2 else 0),
                                Triple("itel", 168f, Color(0xFFFF6161) to if (inItel) 1 else if (isDone) 2 else 0),
                            )
                            rows.forEach { (label, ry, info) ->
                                val (dotCol, st) = info
                                val ra = phoneAlpha * if (st == 0) 0.42f else 1f
                                drawRoundRect(rowBg.copy(alpha = ra), Offset(204f, ry), Size(54f, 22f), CornerRadius(6f, 6f))
                                drawRoundRect((if (st >= 1) dotCol else strokeCol).copy(alpha = ra), Offset(204f, ry), Size(54f, 22f), CornerRadius(6f, 6f), style = Stroke(1f))
                                monoPaint.color = (if (st >= 1) fg else muted).copy(alpha = ra).toArgb()
                                monoPaint.textSize = 7.8f
                                monoPaint.textAlign = android.graphics.Paint.Align.LEFT
                                drawContext.canvas.nativeCanvas.drawText(label, 209f, ry + 14f, monoPaint)
                                drawCircle(dotCol.copy(alpha = ra), 3.2f, Offset(249f, ry + 11f))
                            }

                            if (isScanning) {
                                val beamY = when {
                                    inInf -> 98f + clamp01((t - 820f) / 550f) * 32f
                                    inTec -> 130f + clamp01((t - 1370f) / 550f) * 32f
                                    else -> 162f + clamp01((t - 1920f) / 460f) * 32f
                                }
                                val clip = Path().apply { addRoundRect(RoundRect(Rect(198f, 88f, 264f, 210f), CornerRadius(8f, 8f))) }
                                clipPath(clip) {
                                    drawRect(
                                        Brush.verticalGradient(listOf(seed.copy(alpha = 0f), seed.copy(alpha = 0.85f)), beamY - 22f, beamY),
                                        Offset(198f, beamY - 22f),
                                        Size(66f, 22f),
                                    )
                                    drawLine(seed2, Offset(198f, beamY), Offset(264f, beamY), strokeWidth = 2f)
                                }
                            }

                            if (isDone) {
                                val sc = easeOutBack(clamp01((t - 2380f) / 300f))
                                val cp = easeOutCubic(clamp01((t - 2480f) / 220f))
                                translate(231f, 149f) {
                                    scale(sc, sc, Offset.Zero) {
                                        drawOtaShield(shieldBrush)
                                        val arrow = Path().apply {
                                            moveTo(0f, -10f); lineTo(0f, 7f)
                                            moveTo(-7f, 1f); lineTo(0f, 8f); lineTo(7f, 1f)
                                        }
                                        val pm = PathMeasure(); pm.setPath(arrow, false)
                                        val seg = Path(); pm.getSegment(0f, pm.length * cp, seg, true)
                                        drawPath(seg, Color.White, style = Stroke(4.2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                                    }
                                }
                            }
                        }
                    }

                    // Articulated Bubu & Dudu walk cycle
                    val cycle = (t / 230f) * (2f * PI.toFloat())
                    val swing = if (isWalking) 1f - walkT.pow(4) else 0f
                    val legAng = sin(cycle) * 24f * swing
                    val bob = if (isWalking) abs(sin(cycle)) * -5.5f * swing else sin(t / 260f) * -1.4f
                    val tilt = if (isWalking) sin(cycle) * 4f * swing else 0f

                    val shAlpha = if (isDark) 0.36f else 0.14f
                    drawOval(Color.Black.copy(alpha = shAlpha), Offset(49f + xOff, 219f), Size(38f, 9f))
                    drawOval(Color.Black.copy(alpha = shAlpha), Offset(115f + xOff, 219f), Size(38f, 9f))

                    translate(xOff, 0f) {
                        translate(68f, 178f + bob) {
                            drawIntroBubu(legAng, tilt, isDone, seed)
                        }
                        translate(134f, 178f + bob * 0.92f) {
                            drawIntroDudu(legAng, -tilt, isDone, shieldBrush)
                        }
                        if (isDone) {
                            val hp = clamp01((t - 2380f) / 280f)
                            val hs = 0.95f * easeOutBack(hp)
                            translate(101f, 126f - hp * 8f) {
                                scale(hs, hs, Offset.Zero) {
                                    val heart = Path().apply {
                                        moveTo(0f, 7f)
                                        cubicTo(-10f, -1f, -11f, -10f, -5f, -12f)
                                        cubicTo(-1.5f, -13f, 0f, -9.5f, 0f, -9.5f)
                                        cubicTo(0f, -9.5f, 1.5f, -13f, 5f, -12f)
                                        cubicTo(11f, -10f, 10f, -1f, 0f, 7f)
                                        close()
                                    }
                                    drawPath(heart, seed)
                                }
                            }
                        }
                    }

                    // Bottom loading pill bar
                    translate(30f, 250f) {
                        drawRoundRect(rowBg, Offset.Zero, Size(240f, 44f), CornerRadius(14f, 14f))
                        drawRoundRect(strokeCol, Offset.Zero, Size(240f, 44f), CornerRadius(14f, 14f), style = Stroke(1f))
                        titlePaint.color = fg.toArgb()
                        titlePaint.textSize = 10.5f
                        titlePaint.textAlign = android.graphics.Paint.Align.LEFT
                        val msg = when {
                            isWalking -> "Loading presets…"
                            inInf -> "Infinix verified"
                            inTec -> "TECNO verified"
                            inItel -> "itel verified"
                            else -> "Ready to fetch Full OTAs"
                        }
                        drawContext.canvas.nativeCanvas.drawText(msg, 14f, 20f, titlePaint)
                        monoPaint.color = seed.toArgb()
                        monoPaint.textSize = 10f
                        monoPaint.textAlign = android.graphics.Paint.Align.RIGHT
                        drawContext.canvas.nativeCanvas.drawText("$pct%", 226f, 20f, monoPaint)
                        drawRoundRect(screenBg, Offset(14f, 29f), Size(212f, 5f), CornerRadius(2.5f, 2.5f))
                        drawRoundRect(seed, Offset(14f, 29f), Size(212f * (pct / 100f), 5f), CornerRadius(2.5f, 2.5f))
                    }

                    monoPaint.color = muted.copy(alpha = 0.65f).toArgb()
                    monoPaint.textSize = 9.5f
                    monoPaint.textAlign = android.graphics.Paint.Align.CENTER
                    drawContext.canvas.nativeCanvas.drawText("Tap anywhere to skip", 150f, 320f, monoPaint)
                }
            }
        }
    }
}

private fun DrawScope.drawOtaShield(fillBrush: Brush) {
    val outer = Path().apply {
        moveTo(0f, -26f)
        cubicTo(13f, -26f, 23f, -22f, 27f, -20f)
        cubicTo(29f, -19f, 29.5f, -17f, 29.5f, -14f)
        lineTo(29.5f, -3f)
        cubicTo(29.5f, 13f, 16f, 22f, 0f, 28f)
        cubicTo(-16f, 22f, -29.5f, 13f, -29.5f, -3f)
        lineTo(-29.5f, -14f)
        cubicTo(-29.5f, -17f, -29f, -19f, -27f, -20f)
        cubicTo(-23f, -22f, -13f, -26f, 0f, -26f)
        close()
    }
    drawPath(outer, Color(0xFF061613))
    scale(0.87f, 0.87f, Offset.Zero) { drawPath(outer, brush = fillBrush) }
}

private fun DrawScope.drawIntroBubu(legAng: Float, headAng: Float, happy: Boolean, seed: Color) {
    val dark = Color(0xFF213F39)
    val cream = Color(0xFFF6FCFA)
    val ink = Color(0xFF152D28)
    val blush = Color(0xFFFF8AA8)
    rotate(legAng, Offset(-8f, 28f)) { drawRoundRect(dark, Offset(-13.5f, 28f), Size(11f, 17f), CornerRadius(5.5f, 5.5f)) }
    rotate(-legAng, Offset(8f, 28f)) { drawRoundRect(dark, Offset(2.5f, 28f), Size(11f, 17f), CornerRadius(5.5f, 5.5f)) }
    drawOval(cream, Offset(-22f, -3.5f), Size(44f, 39f))
    translate(0f, -16f) {
        rotate(headAng, Offset.Zero) {
            drawCircle(dark, 9f, Offset(-18f, -18f))
            drawCircle(dark, 9f, Offset(18f, -18f))
            drawOval(cream, Offset(-24.5f, -21f), Size(49f, 42f))
            drawOval(blush.copy(alpha = 0.62f), Offset(-18.5f, 0.7f), Size(10f, 5.6f))
            drawOval(blush.copy(alpha = 0.62f), Offset(8.5f, 0.7f), Size(10f, 5.6f))
            if (happy) {
                drawPath(Path().apply { moveTo(-12.5f, -1f); quadraticTo(-8.5f, -5.8f, -4.5f, -1f) }, ink, style = Stroke(2.2f, cap = StrokeCap.Round))
                drawPath(Path().apply { moveTo(4.5f, -1f); quadraticTo(8.5f, -5.8f, 12.5f, -1f) }, ink, style = Stroke(2.2f, cap = StrokeCap.Round))
            } else {
                drawCircle(ink, 3f, Offset(-8.2f, -2f)); drawCircle(ink, 3f, Offset(8.2f, -2f))
                drawCircle(Color.White, 1.0f, Offset(-9.0f, -3f)); drawCircle(Color.White, 1.0f, Offset(7.4f, -3f))
            }
            drawOval(ink, Offset(-2.2f, 0.7f), Size(4.4f, 3f))
            drawPath(Path().apply { moveTo(-4.5f, 5.5f); quadraticTo(0f, 9.8f, 4.5f, 5.5f) }, ink, style = Stroke(2f, cap = StrokeCap.Round))
        }
    }
    rotate(-30f, Offset(18f, 8f)) {
        drawRoundRect(dark, Offset(13.2f, 8f), Size(9.6f, 18f), CornerRadius(4.8f, 4.8f))
        drawCircle(seed.copy(alpha = 0.22f), 9f, Offset(19f, 27f))
        drawCircle(seed, 9f, Offset(19f, 27f), style = Stroke(2.4f))
    }
}

private fun DrawScope.drawIntroDudu(legAng: Float, headAng: Float, happy: Boolean, shieldBrush: Brush) {
    val cocoa = Color(0xFFC98262)
    val ear = Color(0xFF213F39)
    val ink = Color(0xFF152D28)
    val blush = Color(0xFFFF8AA8)
    rotate(-legAng, Offset(-8f, 28f)) { drawRoundRect(Color(0xFFA96548), Offset(-13.5f, 28f), Size(11f, 17f), CornerRadius(5.5f, 5.5f)) }
    rotate(legAng, Offset(8f, 28f)) { drawRoundRect(Color(0xFF93543A), Offset(2.5f, 28f), Size(11f, 17f), CornerRadius(5.5f, 5.5f)) }
    drawOval(cocoa, Offset(-21.5f, -3f), Size(43f, 38f))
    translate(0f, -15f) {
        rotate(headAng, Offset.Zero) {
            drawCircle(ear, 8.4f, Offset(-17f, -17f))
            drawCircle(ear, 8.4f, Offset(17f, -17f))
            drawOval(cocoa, Offset(-24f, -20.5f), Size(48f, 41f))
            drawOval(Color(0xFFF6FCFA).copy(alpha = 0.62f), Offset(-9f, -1.6f), Size(18f, 12.4f))
            drawOval(blush.copy(alpha = 0.56f), Offset(-17.7f, 0.9f), Size(9.4f, 5.2f))
            drawOval(blush.copy(alpha = 0.56f), Offset(8.3f, 0.9f), Size(9.4f, 5.2f))
            if (happy) {
                drawPath(Path().apply { moveTo(-11.8f, -1f); quadraticTo(-8f, -5.5f, -4.2f, -1f) }, ink, style = Stroke(2.2f, cap = StrokeCap.Round))
                drawPath(Path().apply { moveTo(4.2f, -1f); quadraticTo(8f, -5.5f, 11.8f, -1f) }, ink, style = Stroke(2.2f, cap = StrokeCap.Round))
            } else {
                drawCircle(ink, 2.9f, Offset(-7.8f, -2f)); drawCircle(ink, 2.9f, Offset(7.8f, -2f))
                drawCircle(Color.White, 1.0f, Offset(-8.6f, -3f)); drawCircle(Color.White, 1.0f, Offset(7.0f, -3f))
            }
            drawOval(ink, Offset(-2.1f, 0.8f), Size(4.2f, 2.8f))
            drawPath(
                Path().apply {
                    moveTo(-4.6f, 5.8f); quadraticTo(-2.3f, 8.8f, 0f, 5.8f)
                    quadraticTo(2.3f, 8.8f, 4.6f, 5.8f)
                },
                ink,
                style = Stroke(1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }
    if (!happy) {
        translate(22f, 18f) {
            scale(0.55f, 0.55f, Offset.Zero) { drawOtaShield(shieldBrush) }
        }
    }
}
