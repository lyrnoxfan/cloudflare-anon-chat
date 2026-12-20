package com.lyrnox.qingliao

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Light = lightColorScheme(
    primary = Color(0xFF0F766E),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCDEBE5),
    onPrimaryContainer = Color(0xFF00201C),
    secondary = Color(0xFF4F635B),
    background = Color(0xFFF6F4EE),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFE9EDE8),
    onSurface = Color(0xFF1A1C1B),
    onSurfaceVariant = Color(0xFF414944),
    outline = Color(0xFFD5DBD6),
    error = Color(0xFFB3261E)
)

private val Dark = darkColorScheme(
    primary = Color(0xFF7ED6C8),
    onPrimary = Color(0xFF003733),
    primaryContainer = Color(0xFF174C45),
    onPrimaryContainer = Color(0xFFA9F0E3),
    secondary = Color(0xFFB6CCC3),
    background = Color(0xFF121615),
    surface = Color(0xFF1B201F),
    surfaceVariant = Color(0xFF2A302E),
    onSurface = Color(0xFFE1E3E0),
    onSurfaceVariant = Color(0xFFBFC9C4),
    outline = Color(0xFF3D4A46),
    error = Color(0xFFF2B8B5)
)

@Composable
fun QingliaoTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
