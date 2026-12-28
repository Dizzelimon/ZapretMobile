package com.zapretmobile.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object ZapretColors {
    val Background = Color(0xFF0B1018)
    val Surface = Color(0xFF121A26)
    val SurfaceVariant = Color(0xFF1A2436)
    val SurfaceElevated = Color(0xFF1E2B40)
    val Border = Color(0xFF283750)
    val Primary = Color(0xFF38BDF8)
    val PrimaryContainer = Color(0xFF0C3654)
    val Connected = Color(0xFF34D399)
    val ConnectedContainer = Color(0xFF0D3B2E)
    val Warning = Color(0xFFFBBF24)
    val Error = Color(0xFFF87171)
    val ErrorContainer = Color(0xFF45191F)
    val TextPrimary = Color(0xFFF1F5F9)
    val TextSecondary = Color(0xFF94A3B8)
    val TextMuted = Color(0xFF64748B)
}

private val DarkColors = darkColorScheme(
    primary = ZapretColors.Primary,
    onPrimary = Color(0xFF041A2B),
    primaryContainer = ZapretColors.PrimaryContainer,
    onPrimaryContainer = Color(0xFFBAE6FD),
    secondary = ZapretColors.Connected,
    onSecondary = Color(0xFF04261B),
    secondaryContainer = ZapretColors.ConnectedContainer,
    onSecondaryContainer = Color(0xFFA7F3D0),
    tertiary = ZapretColors.Warning,
    error = ZapretColors.Error,
    errorContainer = ZapretColors.ErrorContainer,
    onErrorContainer = Color(0xFFFECACA),
    background = ZapretColors.Background,
    onBackground = ZapretColors.TextPrimary,
    surface = ZapretColors.Surface,
    onSurface = ZapretColors.TextPrimary,
    surfaceVariant = ZapretColors.SurfaceVariant,
    onSurfaceVariant = ZapretColors.TextSecondary,
    outline = ZapretColors.Border
)

private val AppTypography = Typography(
    headlineSmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Normal,
        fontSize = 11.sp,
        lineHeight = 15.sp
    )
)

@Composable
fun ZapretMobileTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkColors,
        typography = AppTypography,
        content = content
    )
}
