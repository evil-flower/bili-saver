package com.evilflower.bilisave.cmp.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val Pink = Color(0xFFFB7299)
val PinkDeep = Color(0xFFE94E7C)
val Blue = Color(0xFF00AEEC)
val Ink = Color(0xFF18191C)
val Sub = Color(0xFF9499A0)
val Line = Color(0xFFEDEDF0)
val Bg = Color(0xFFF5F5F7)
val Green = Color(0xFF2AC864)
val Red = Color(0xFFF5445B)

private val scheme = lightColorScheme(
    primary = Pink,
    onPrimary = Color.White,
    background = Bg,
    onBackground = Ink,
    surface = Color.White,
    onSurface = Ink,
    surfaceVariant = Color(0xFFF7F7F9),
    outline = Line
)

private val typo = Typography(
    titleLarge = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Ink),
    titleMedium = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink),
    bodyLarge = TextStyle(fontSize = 15.sp, color = Ink),
    bodyMedium = TextStyle(fontSize = 13.sp, color = Ink),
    bodySmall = TextStyle(fontSize = 12.sp, color = Sub),
    labelSmall = TextStyle(fontSize = 10.sp, color = Sub)
)

@Composable
fun BiliSaverTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = typo, content = content)
}
