package com.lyrnox.qingliao

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val LightColors = lightColorScheme(
    primary = Color(0xFF0F766E),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFCDEBE5),
    onPrimaryContainer = Color(0xFF00201C),
    inversePrimary = Color(0xFF7ED6C8),
    secondary = Color(0xFF4F635B),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD2E8DE),
    onSecondaryContainer = Color(0xFF0C1F19),
    tertiary = Color(0xFF3F6375),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFC3E8FC),
    onTertiaryContainer = Color(0xFF001F2B),
    background = Color(0xFFF6F4EE),
    onBackground = Color(0xFF1A1C1B),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1A1C1B),
    surfaceVariant = Color(0xFFE9EDE8),
    onSurfaceVariant = Color(0xFF414944),
    surfaceTint = Color(0xFF0F766E),
    inverseSurface = Color(0xFF2F3130),
    inverseOnSurface = Color(0xFFF0F1EE),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
    outline = Color(0xFF717974),
    outlineVariant = Color(0xFFC9D0CB),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFFDFCF9),
    surfaceDim = Color(0xFFDEDAD3),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF8F6F1),
    surfaceContainer = Color(0xFFF2F0EA),
    surfaceContainerHigh = Color(0xFFECE9E3),
    surfaceContainerHighest = Color(0xFFE6E3DD)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF7ED6C8),
    onPrimary = Color(0xFF003733),
    primaryContainer = Color(0xFF174C45),
    onPrimaryContainer = Color(0xFFA9F0E3),
    inversePrimary = Color(0xFF0F766E),
    secondary = Color(0xFFB6CCC3),
    onSecondary = Color(0xFF21342E),
    secondaryContainer = Color(0xFF374B44),
    onSecondaryContainer = Color(0xFFD2E8DE),
    tertiary = Color(0xFFA7CCE0),
    onTertiary = Color(0xFF0B3445),
    tertiaryContainer = Color(0xFF284B5C),
    onTertiaryContainer = Color(0xFFC3E8FC),
    background = Color(0xFF0F1413),
    onBackground = Color(0xFFE1E3E0),
    surface = Color(0xFF141A19),
    onSurface = Color(0xFFE1E3E0),
    surfaceVariant = Color(0xFF2A302E),
    onSurfaceVariant = Color(0xFFBFC9C4),
    surfaceTint = Color(0xFF7ED6C8),
    inverseSurface = Color(0xFFE1E3E0),
    inverseOnSurface = Color(0xFF2F3130),
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF601410),
    errorContainer = Color(0xFF8C1D18),
    onErrorContainer = Color(0xFFF9DEDC),
    outline = Color(0xFF89938E),
    outlineVariant = Color(0xFF3D4A46),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF343A39),
    surfaceDim = Color(0xFF0F1413),
    surfaceContainerLowest = Color(0xFF0A0F0E),
    surfaceContainerLow = Color(0xFF171D1C),
    surfaceContainer = Color(0xFF1B2220),
    surfaceContainerHigh = Color(0xFF252C2A),
    surfaceContainerHighest = Color(0xFF303735)
)

private val QingliaoShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

private val QingliaoTypography = Typography(
    headlineMedium = TextStyle(fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.2.sp),
    titleLarge = TextStyle(fontSize = 21.sp, lineHeight = 27.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.1.sp),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.Normal),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight.Normal),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium)
)

@Composable
fun QingliaoTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        shapes = QingliaoShapes,
        typography = QingliaoTypography,
        content = content
    )
}
