package io.github.transsionota.finder.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Contrasting foreground for content drawn on top of an accent surface. */
fun onAccentColor(accent: Color): Color =
    if (accent.luminance() > 0.45f) Color(0xFF041C16) else Color(0xFFF6FFFC)

enum class BearMood { IDLE, SCAN, OK, WARN, ERR }

/**
 * Adapted Liquid Glass palette from ArundharaMods Integrity Detector, tuned to
 * Transsion OTA's soft mint-emerald / teal-cyan identity (matching Option 11A icon).
 */
data class GlassColors(
    val bg: Color,
    val surface: Color,
    val surfaceSolid: Color,
    val surfaceSoft: Color,
    val border: Color,
    val text: Color,
    val muted: Color,
    val seed: Color,
    val seed2: Color,
    val pass: Color,
    val warn: Color,
    val err: Color,
    val cardRadiusDp: Float = 26f,
    val dark: Boolean = true,
)

object AppColors {
    val Emerald = Color(0xFF00E5A8)
    val EmeraldDark = Color(0xFF00B386)
    val EmeraldContainer = Color(0xFF0A332A)
    val Sky = Color(0xFF38BDF8)
    val SkyContainer = Color(0xFF092A3D)
    val Amber = Color(0xFFFFB74D)
    val AmberContainer = Color(0xFF3B270A)
    val Danger = Color(0xFFFF6B6B)
    val DangerContainer = Color(0xFF3B1517)
}

fun rememberGlassColors(dark: Boolean): GlassColors {
    val seed = if (dark) Color(0xFF00E2A8) else Color(0xFF009B76)
    val seed2 = if (dark) Color(0xFF22C7E8) else Color(0xFF0284C7)
    val bg = if (dark) Color(0xFF071112) else Color(0xFFEFF6F5)
    val surface = if (dark) {
        lerp(Color(0xFF0C181B), seed, 0.08f).copy(alpha = 0.72f)
    } else {
        lerp(Color.White, seed, 0.04f).copy(alpha = 0.56f)
    }
    val surfaceSolid = if (dark) Color(0xFF0F1D21) else Color(0xFFFBFFFE)
    val surfaceSoft = if (dark) {
        lerp(Color(0xFF14272C), seed, 0.10f).copy(alpha = 0.68f)
    } else {
        lerp(Color.White, seed, 0.07f).copy(alpha = 0.50f)
    }
    return GlassColors(
        bg = bg,
        surface = surface,
        surfaceSolid = surfaceSolid,
        surfaceSoft = surfaceSoft,
        border = Color.White.copy(alpha = if (dark) 0.22f else 0.52f),
        text = if (dark) Color(0xFFEAF7F5) else Color(0xFF0F2120),
        muted = if (dark) Color(0xFF8FB0AE) else Color(0xFF4C6A68),
        seed = seed,
        seed2 = seed2,
        pass = if (dark) Color(0xFF2BE092) else Color(0xFF128C5C),
        warn = if (dark) Color(0xFFFFB74D) else Color(0xFFC27808),
        err = if (dark) Color(0xFFFF6B6B) else Color(0xFFC62828),
        cardRadiusDp = 24f,
        dark = dark,
    )
}

@Composable
fun glassSwitchColors(colors: GlassColors): SwitchColors = SwitchDefaults.colors(
    checkedThumbColor = onAccentColor(colors.seed),
    checkedTrackColor = colors.seed,
    checkedBorderColor = colors.seed,
    uncheckedThumbColor = colors.muted,
    uncheckedTrackColor = colors.surfaceSoft,
    uncheckedBorderColor = colors.border,
)

/** Liquid Glass translucent card surface with radial refraction, top gloss, and specular rim. */
fun Modifier.appCardSurface(
    colors: GlassColors,
    shape: Shape,
    borderTint: Color? = null,
    useSolidFallback: Boolean = false,
): Modifier {
    val base = this.clip(shape)
    if (useSolidFallback) {
        return base
            .background(colors.surfaceSolid)
            .border(1.dp, borderTint ?: colors.border, shape)
    }
    val dark = colors.dark
    return base.drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val w = size.width
        val h = size.height
        val topSheen = if (dark) lerp(colors.surface, Color.White, 0.08f) else Color.White.copy(alpha = 0.78f)
        val baseFill = Brush.verticalGradient(
            0f to topSheen,
            0.24f to colors.surface,
            1f to colors.surface.copy(alpha = colors.surface.alpha * (if (dark) 0.94f else 0.90f)),
            startY = 0f,
            endY = h,
        )
        val seedRefraction = Brush.radialGradient(
            colors = listOf(colors.seed.copy(alpha = if (dark) 0.12f else 0.13f), Color.Transparent),
            center = Offset(w * 0.12f, 0f),
            radius = w * 0.90f,
        )
        val seed2Refraction = Brush.radialGradient(
            colors = listOf(colors.seed2.copy(alpha = if (dark) 0.09f else 0.10f), Color.Transparent),
            center = Offset(w * 0.92f, h * 0.96f),
            radius = w * 0.85f,
        )
        val topGloss = Brush.verticalGradient(
            0f to Color.White.copy(alpha = if (dark) 0.09f else 0.45f),
            0.14f to Color.White.copy(alpha = if (dark) 0.02f else 0.14f),
            0.32f to Color.Transparent,
            startY = 0f,
            endY = h,
        )
        val rim = if (borderTint != null) {
            Brush.verticalGradient(
                0f to borderTint.copy(alpha = 0.78f),
                0.5f to borderTint.copy(alpha = 0.36f),
                1f to colors.seed2.copy(alpha = 0.30f),
                startY = 0f,
                endY = h,
            )
        } else {
            Brush.verticalGradient(
                0f to Color.White.copy(alpha = if (dark) 0.28f else 0.92f),
                0.38f to Color.White.copy(alpha = if (dark) 0.10f else 0.42f),
                1f to colors.seed.copy(alpha = 0.22f),
                startY = 0f,
                endY = h,
            )
        }
        onDrawBehind {
            drawRect(brush = baseFill)
            drawRect(brush = seedRefraction)
            drawRect(brush = seed2Refraction)
            drawRect(brush = topGloss)
            drawOutline(outline, brush = rim, style = Stroke(width = 1.dp.toPx()))
        }
    }
}

/** Liquid Glass gradient accent surface for primary CTAs and floating dock active pill. */
fun Modifier.appAccentSurface(colors: GlassColors, shape: Shape): Modifier {
    val dark = colors.dark
    val top = lerp(colors.seed, Color.White, if (dark) 0.16f else 0.20f)
    val bottom = lerp(colors.seed, colors.seed2, 0.45f)
    return this
        .clip(shape)
        .drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            val h = size.height
            val body = Brush.verticalGradient(
                0f to top,
                0.48f to colors.seed,
                1f to bottom,
                startY = 0f,
                endY = h,
            )
            val gloss = Brush.verticalGradient(
                0f to Color.White.copy(alpha = if (dark) 0.20f else 0.26f),
                0.38f to Color.White.copy(alpha = 0.05f),
                0.56f to Color.Transparent,
                startY = 0f,
                endY = h,
            )
            val rim = Brush.verticalGradient(
                0f to Color.White.copy(alpha = if (dark) 0.40f else 0.70f),
                0.52f to Color.White.copy(alpha = 0.14f),
                1f to colors.seed2.copy(alpha = 0.42f),
                startY = 0f,
                endY = h,
            )
            onDrawBehind {
                drawRect(brush = body)
                drawRect(brush = gloss)
                drawOutline(outline, brush = rim, style = Stroke(width = 1.dp.toPx()))
            }
        }
}

/** Vivid soft ambient mesh backdrop refracted by Liquid Glass cards. */
@Composable
fun GlassAmbientBackdrop(colors: GlassColors, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val dark = colors.dark
        val sky = lerp(colors.seed2, Color(0xFF3B82F6), 0.48f)
        val mint = Color(0xFF00E5A8)
        val violet = Color(0xFF7C6BFF)

        val topBase = lerp(colors.bg, colors.seed, if (dark) 0.22f else 0.18f)
        val midBase = lerp(colors.bg, sky, if (dark) 0.14f else 0.12f)
        val botBase = lerp(colors.bg, mint, if (dark) 0.10f else 0.12f)
        drawRect(
            brush = Brush.verticalGradient(
                0f to topBase,
                0.50f to midBase,
                1f to botBase,
                startY = 0f,
                endY = h,
            ),
        )

        fun orb(color: Color, cx: Float, cy: Float, radius: Float, alpha: Float) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(color.copy(alpha = alpha), color.copy(alpha = alpha * 0.48f), Color.Transparent),
                    center = Offset(w * cx, h * cy),
                    radius = w * radius,
                ),
                radius = w * radius,
                center = Offset(w * cx, h * cy),
            )
        }

        orb(colors.seed, 0.04f, 0.04f, 0.96f, if (dark) 0.42f else 0.48f)
        orb(sky, 0.98f, 0.18f, 0.92f, if (dark) 0.36f else 0.38f)
        orb(mint, 0.06f, 0.64f, 0.84f, if (dark) 0.28f else 0.32f)
        orb(violet, 0.62f, 0.94f, 0.86f, if (dark) 0.26f else 0.22f)
        orb(colors.seed2, 0.90f, 0.82f, 0.72f, if (dark) 0.24f else 0.26f)

        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color.White.copy(alpha = if (dark) 0.08f else 0.48f), Color.Transparent),
                center = Offset(w * 0.34f, h * 0.02f),
                radius = w * 0.72f,
            ),
            radius = w * 0.72f,
            center = Offset(w * 0.34f, h * 0.02f),
        )
    }
}

private val AppTypography = Typography(
    headlineSmall = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
    titleLarge = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.2.sp),
    labelSmall = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp),
)

@Composable
fun TranssionOtaTheme(
    colors: GlassColors,
    content: @Composable () -> Unit,
) {
    val scheme = if (colors.dark) {
        darkColorScheme(
            primary = colors.seed,
            onPrimary = onAccentColor(colors.seed),
            primaryContainer = lerp(colors.surfaceSolid, colors.seed, 0.22f),
            onPrimaryContainer = Color(0xFFA7FFE6),
            secondary = colors.seed2,
            onSecondary = Color(0xFF002130),
            secondaryContainer = Color(0xFF092A3D),
            onSecondaryContainer = Color(0xFFB3E5FC),
            tertiary = colors.warn,
            background = colors.bg,
            onBackground = colors.text,
            surface = colors.surfaceSolid,
            onSurface = colors.text,
            surfaceVariant = colors.surfaceSoft,
            onSurfaceVariant = colors.muted,
            outline = colors.border,
            error = colors.err,
            errorContainer = AppColors.DangerContainer,
        )
    } else {
        lightColorScheme(
            primary = colors.seed,
            onPrimary = Color.White,
            primaryContainer = Color(0xFFCFF8EC),
            onPrimaryContainer = Color(0xFF003B2C),
            secondary = colors.seed2,
            onSecondary = Color.White,
            secondaryContainer = Color(0xFFD6F0FF),
            onSecondaryContainer = Color(0xFF003252),
            tertiary = colors.warn,
            background = colors.bg,
            onBackground = colors.text,
            surface = colors.surfaceSolid,
            onSurface = colors.text,
            surfaceVariant = Color(0xFFE1EFEC),
            onSurfaceVariant = colors.muted,
            outline = Color(0xFFC2DDD8),
            error = colors.err,
            errorContainer = Color(0xFFFFE5E5),
        )
    }
    MaterialTheme(colorScheme = scheme, typography = AppTypography, content = content)
}
