package com.evilflower.bilisave.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 设计系统：沿用 BiliNext 的调色板 / 排版 / 版式结构，强调色换成 bili-saver 的 B 站粉。
 */
@Immutable
data class BiliPalette(
    val isDark: Boolean,
    val accent: Color,
    val accentAlt: Color,
    val background: Color,
    val surface: Color,
    val surfaceRaised: Color,
    val surfaceSunken: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val divider: Color,
    val glassTint: Color,
    val glassBorder: Color,
    val scrim: Color,
    val success: Color,
    val danger: Color,
    val warning: Color,
    val info: Color,
)

val LightPalette = BiliPalette(
    isDark = false,
    accent = Color(0xFFFB7299),
    accentAlt = Color(0xFFFF9DBC),
    background = Color(0xFFF0F0F7),
    surface = Color(0xFFFAF8FF),
    surfaceRaised = Color(0xFFFFFFFF),
    surfaceSunken = Color(0xFFF1F1F8),
    textPrimary = Color(0xFF2B2B35),
    textSecondary = Color(0xFF5E5F6E),
    textTertiary = Color(0xFF8F90A0),
    divider = Color(0xFFE7E6F0),
    glassTint = Color(0x66FFFFFF),
    glassBorder = Color(0x99FFFFFF),
    scrim = Color(0x660A0D12),
    success = Color(0xFF2AC864),
    danger = Color(0xFFF5445B),
    warning = Color(0xFFE5A21B),
    info = Color(0xFF00AEEC),
)

val LocalBiliPalette = staticCompositionLocalOf { LightPalette }

/** 页面背景：淡灰紫蓝底 + 粉 / 蓝 / 紫三处柔和色晕（bili-saver 的视觉标识）。 */
fun Modifier.biliPageBackground(palette: BiliPalette = LightPalette): Modifier = drawBehind {
    drawRect(
        Brush.verticalGradient(listOf(Color(0xFFEEEFF7), Color(0xFFF7F5FB)))
    )
    val w = size.width
    val h = size.height
    // 左上粉
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(Color(0x40FB7299), Color(0x14FB7299), Color.Transparent),
            center = Offset(w * 0.08f, h * 0.06f),
            radius = w * 0.85f,
        ),
        radius = w * 0.85f,
        center = Offset(w * 0.08f, h * 0.06f),
    )
    // 右上蓝
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(Color(0x2E4FB8FF), Color(0x0E4FB8FF), Color.Transparent),
            center = Offset(w * 0.94f, h * 0.20f),
            radius = w * 0.8f,
        ),
        radius = w * 0.8f,
        center = Offset(w * 0.94f, h * 0.20f),
    )
    // 左下紫
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(Color(0x28B07CFF), Color(0x0CB07CFF), Color.Transparent),
            center = Offset(w * 0.16f, h * 0.88f),
            radius = w * 0.85f,
        ),
        radius = w * 0.85f,
        center = Offset(w * 0.16f, h * 0.88f),
    )
}

private val BiliTypography = Typography(
    displayLarge = TextStyle(fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
    headlineLarge = TextStyle(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
    headlineMedium = TextStyle(fontSize = 21.sp, lineHeight = 27.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.1).sp),
    headlineSmall = TextStyle(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.Normal),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp, fontWeight = FontWeight.Normal),
    bodySmall = TextStyle(fontSize = 12.5.sp, lineHeight = 18.sp, fontWeight = FontWeight.Normal),
    labelLarge = TextStyle(fontSize = 13.5.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium),
)

private val BiliShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun BiliSaverTheme(content: @Composable () -> Unit) {
    val palette = LightPalette
    val scheme = lightColorScheme(
        primary = palette.accent,
        onPrimary = Color.White,
        primaryContainer = palette.accent.copy(alpha = 0.14f),
        onPrimaryContainer = palette.accent,
        secondary = palette.textSecondary,
        onSecondary = Color.White,
        secondaryContainer = palette.surfaceSunken,
        onSecondaryContainer = palette.textPrimary,
        tertiary = palette.info,
        background = palette.background,
        onBackground = palette.textPrimary,
        surface = palette.surface,
        onSurface = palette.textPrimary,
        surfaceVariant = palette.surfaceRaised,
        onSurfaceVariant = palette.textSecondary,
        surfaceContainer = Color(0xFFF3F2FA),
        surfaceContainerHigh = Color(0xFFEDECF6),
        surfaceContainerHighest = Color(0xFFE7E6F0),
        surfaceContainerLow = Color(0xFFF8F7FD),
        surfaceContainerLowest = Color.White,
        surfaceTint = Color.Transparent,
        outline = Color(0xFFC9C8D8),
        outlineVariant = palette.divider,
        error = palette.danger,
        onError = Color.White,
        scrim = palette.scrim,
    )
    MaterialTheme(colorScheme = scheme, typography = BiliTypography, shapes = BiliShapes) {
        CompositionLocalProvider(LocalBiliPalette provides palette, content = content)
    }
}
