package com.huddle.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private val Teal = Color(0xFF0E7C7B)
private val Navy = Color(0xFF1B2A4A)
private val Mint = Color(0xFFEAF2F1)

private val Light = lightColorScheme(
    primary = Teal,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3ECE8),
    onPrimaryContainer = Color(0xFF063F3E),
    secondary = Navy,
    onSecondary = Color.White,
    secondaryContainer = Mint,
    onSecondaryContainer = Navy,
    tertiary = Color(0xFF8A5A00),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFE9C4),
    onTertiaryContainer = Color(0xFF4A3000),
    background = Color(0xFFFAFCFC),
    onBackground = Navy,
    surface = Color(0xFFFAFCFC),
    onSurface = Navy,
    surfaceVariant = Mint,
    onSurfaceVariant = Color(0xFF515C66),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF4F8F7),
    surfaceContainer = Color(0xFFEFF4F4),
    surfaceContainerHigh = Mint,
    surfaceContainerHighest = Color(0xFFE2ECEB),
    outline = Color(0xFF76828A),
    outlineVariant = Color(0xFFD3DDDC),
    error = Color(0xFFB3261E),
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF5F1410),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF6FD3C7),
    onPrimary = Color(0xFF003735),
    primaryContainer = Color(0xFF0B5453),
    onPrimaryContainer = Color(0xFFD3ECE8),
    secondary = Color(0xFFB9C7E4),
    onSecondary = Navy,
    secondaryContainer = Color(0xFF23314A),
    onSecondaryContainer = Color(0xFFDCE4F5),
    tertiary = Color(0xFFF2C063),
    onTertiary = Color(0xFF3F2A00),
    tertiaryContainer = Color(0xFF5A3F00),
    onTertiaryContainer = Color(0xFFFFE9C4),
    background = Color(0xFF0F1720),
    onBackground = Color(0xFFE4EBEE),
    surface = Color(0xFF0F1720),
    onSurface = Color(0xFFE4EBEE),
    surfaceVariant = Color(0xFF1E2A36),
    onSurfaceVariant = Color(0xFFA9B6BF),
    surfaceContainerLowest = Color(0xFF0B1118),
    surfaceContainerLow = Color(0xFF141E28),
    surfaceContainer = Color(0xFF182330),
    surfaceContainerHigh = Color(0xFF1E2A36),
    surfaceContainerHighest = Color(0xFF263442),
    outline = Color(0xFF7D8B95),
    outlineVariant = Color(0xFF33424F),
)

private val Base = Typography()
private val Type = Base.copy(
    headlineMedium = Base.headlineMedium.copy(fontWeight = FontWeight.Bold),
    titleLarge = Base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
    titleMedium = Base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
)

private val Rounded = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
)

@Composable
fun HuddleTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) Dark else Light,
        typography = Type,
        shapes = Rounded,
        content = content,
    )
}
