package io.github.transsionota.finder.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object AppColors {
    val Emerald = Color(0xFF00D6A1)
    val EmeraldDark = Color(0xFF00A87E)
    val EmeraldContainer = Color(0xFF0B352A)
    val BgDark = Color(0xFF0B0F14)
    val SurfaceDark = Color(0xFF131922)
    val SurfaceElevated = Color(0xFF1A222E)
    val BorderDark = Color(0xFF253040)
    val TextPrimaryDark = Color(0xFFEAF1F7)
    val TextMutedDark = Color(0xFF8FA0B5)
    val Amber = Color(0xFFFFB74D)
    val AmberContainer = Color(0xFF3A280A)
    val Sky = Color(0xFF4FC3F7)
    val SkyContainer = Color(0xFF0B2E40)
    val Danger = Color(0xFFFF6B6B)
    val DangerContainer = Color(0xFF3C1616)
}

private val DarkColors = darkColorScheme(
    primary = AppColors.Emerald,
    onPrimary = Color(0xFF002117),
    primaryContainer = AppColors.EmeraldContainer,
    onPrimaryContainer = Color(0xFF7DFFD8),
    secondary = AppColors.Sky,
    onSecondary = Color(0xFF002636),
    secondaryContainer = AppColors.SkyContainer,
    onSecondaryContainer = Color(0xFFB3E5FC),
    tertiary = AppColors.Amber,
    background = AppColors.BgDark,
    onBackground = AppColors.TextPrimaryDark,
    surface = AppColors.SurfaceDark,
    onSurface = AppColors.TextPrimaryDark,
    surfaceVariant = AppColors.SurfaceElevated,
    onSurfaceVariant = AppColors.TextMutedDark,
    outline = AppColors.BorderDark,
    error = AppColors.Danger,
    errorContainer = AppColors.DangerContainer,
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF008764),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCFF7E9),
    onPrimaryContainer = Color(0xFF003828),
    secondary = Color(0xFF0277BD),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD6F0FF),
    onSecondaryContainer = Color(0xFF003252),
    tertiary = Color(0xFFC96A00),
    background = Color(0xFFF3F6F9),
    onBackground = Color(0xFF101820),
    surface = Color.White,
    onSurface = Color(0xFF101820),
    surfaceVariant = Color(0xFFE7EDF3),
    onSurfaceVariant = Color(0xFF4F5F73),
    outline = Color(0xFFCFD8E3),
    error = Color(0xFFC62828),
    errorContainer = Color(0xFFFFE5E5),
)

private val AppTypography = Typography(
    headlineSmall = TextStyle(
        fontSize = 22.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.2).sp,
    ),
    titleLarge = TextStyle(
        fontSize = 18.sp,
        fontWeight = FontWeight.SemiBold,
    ),
    titleMedium = TextStyle(
        fontSize = 16.sp,
        fontWeight = FontWeight.SemiBold,
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodySmall = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.2.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = 11.sp,
        lineHeight = 15.sp,
    ),
)

@Composable
fun TranssionOtaTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = AppTypography,
        content = content,
    )
}
