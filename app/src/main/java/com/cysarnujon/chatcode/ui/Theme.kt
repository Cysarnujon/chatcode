package com.cysarnujon.chatcode.ui

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.googlefonts.Font
import androidx.compose.ui.text.googlefonts.GoogleFont
import androidx.compose.ui.unit.sp
import com.cysarnujon.chatcode.R

object Palette {
    val Background = Color(0xFF000000)
    val Surface = Color(0xFF121212)
    val SurfaceHigh = Color(0xFF1C1C1C)
    val SurfaceHigher = Color(0xFF262626)
    val Border = Color(0xFF2E2E2E)
    val Text = Color(0xFFF5F5F5)
    val TextMuted = Color(0xFFA3A3A3)
    val TextFaint = Color(0xFF737373)
    val Accent = Color(0xFFE879F9)
    val Danger = Color(0xFFF87171)
    val Success = Color(0xFF4ADE80)
}

private val provider = GoogleFont.Provider(
    providerAuthority = "com.google.android.gms.fonts",
    providerPackage = "com.google.android.gms",
    certificates = R.array.com_google_android_gms_fonts_certs
)

private val bricolage = GoogleFont("Bricolage Grotesque")

val AppFont = FontFamily(
    Font(googleFont = bricolage, fontProvider = provider, weight = FontWeight.Normal),
    Font(googleFont = bricolage, fontProvider = provider, weight = FontWeight.Medium),
    Font(googleFont = bricolage, fontProvider = provider, weight = FontWeight.SemiBold),
    Font(googleFont = bricolage, fontProvider = provider, weight = FontWeight.Bold)
)

private fun style(size: Int, weight: FontWeight = FontWeight.Normal, line: Int = (size * 1.4).toInt()) =
    TextStyle(fontFamily = AppFont, fontSize = size.sp, fontWeight = weight, lineHeight = line.sp)

private val typography = Typography(
    displaySmall = style(30, FontWeight.Bold),
    headlineMedium = style(26, FontWeight.Bold),
    headlineSmall = style(22, FontWeight.Bold),
    titleLarge = style(21, FontWeight.Bold),
    titleMedium = style(17, FontWeight.SemiBold),
    titleSmall = style(15, FontWeight.SemiBold),
    bodyLarge = style(16, line = 24),
    bodyMedium = style(14, line = 20),
    bodySmall = style(12, line = 16),
    labelLarge = style(14, FontWeight.SemiBold),
    labelMedium = style(12, FontWeight.SemiBold),
    labelSmall = style(11, FontWeight.Medium)
)

private val colors = darkColorScheme(
    primary = Color.White,
    onPrimary = Color.Black,
    secondary = Palette.Accent,
    onSecondary = Color.Black,
    background = Palette.Background,
    onBackground = Palette.Text,
    surface = Palette.Background,
    onSurface = Palette.Text,
    surfaceVariant = Palette.SurfaceHigh,
    onSurfaceVariant = Palette.TextMuted,
    surfaceContainer = Palette.Surface,
    surfaceContainerHigh = Palette.SurfaceHigh,
    surfaceContainerHighest = Palette.SurfaceHigher,
    surfaceContainerLow = Palette.Surface,
    outline = Palette.Border,
    outlineVariant = Palette.Border,
    error = Palette.Danger
)

@Composable
fun ChatCodeTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, typography = typography) {
        // Sem isto, textos e ícones sem cor própria saem pretos (cor padrão do Compose
        // fora de um Surface) e somem no fundo preto.
        CompositionLocalProvider(
            LocalContentColor provides Palette.Text,
            content = content
        )
    }
}
