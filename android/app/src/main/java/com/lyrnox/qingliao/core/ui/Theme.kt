package com.lyrnox.qingliao.core.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 轻聊 2.0 设计系统入口。
 *
 * 使用方式：
 * ```
 * QingliaoTheme(darkTheme = dark) {
 *     // 页面与组件
 * }
 * ```
 *
 * 颜色优先使用 `MaterialTheme.colorScheme`；成功/警告/信息/未读等扩展语义色使用
 * `MaterialTheme.qingliaoColors`，功能代码不要硬编码颜色。
 */

private val LightColors = lightColorScheme(
    primary = Color(0xFF0B7A6B),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD3EFE8),
    onPrimaryContainer = Color(0xFF04342D),
    inversePrimary = Color(0xFF7FD9C8),
    secondary = Color(0xFF506E66),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD8EBE5),
    onSecondaryContainer = Color(0xFF0C2A23),
    tertiary = Color(0xFF3F6B8A),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFD6E8F6),
    onTertiaryContainer = Color(0xFF062337),
    background = Color(0xFFF4F7F6),
    onBackground = Color(0xFF18211F),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF18211F),
    surfaceVariant = Color(0xFFE4EEEC),
    onSurfaceVariant = Color(0xFF40514C),
    surfaceTint = Color(0xFF0B7A6B),
    inverseSurface = Color(0xFF2C3532),
    inverseOnSurface = Color(0xFFEFF4F2),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
    outline = Color(0xFF71847F),
    outlineVariant = Color(0xFFCFDDD8),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFDCE5E2),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF8FBFA),
    surfaceContainer = Color(0xFFF1F6F4),
    surfaceContainerHigh = Color(0xFFE9F1EE),
    surfaceContainerHighest = Color(0xFFE0EBE7),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF7FD9C8),
    onPrimary = Color(0xFF003731),
    primaryContainer = Color(0xFF155049),
    onPrimaryContainer = Color(0xFFA9F0E4),
    inversePrimary = Color(0xFF0B7A6B),
    secondary = Color(0xFFB4CCC4),
    onSecondary = Color(0xFF20342F),
    secondaryContainer = Color(0xFF364D46),
    onSecondaryContainer = Color(0xFFD8EBE5),
    tertiary = Color(0xFFA8CCE2),
    onTertiary = Color(0xFF0B3445),
    tertiaryContainer = Color(0xFF274B5D),
    onTertiaryContainer = Color(0xFFD6E8F6),
    background = Color(0xFF0D1413),
    onBackground = Color(0xFFE0E6E3),
    surface = Color(0xFF121A18),
    onSurface = Color(0xFFE0E6E3),
    surfaceVariant = Color(0xFF26302D),
    onSurfaceVariant = Color(0xFFBAC8C3),
    surfaceTint = Color(0xFF7FD9C8),
    inverseSurface = Color(0xFFE0E6E3),
    inverseOnSurface = Color(0xFF2C3532),
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF601410),
    errorContainer = Color(0xFF8C1D18),
    onErrorContainer = Color(0xFFF9DEDC),
    outline = Color(0xFF85948F),
    outlineVariant = Color(0xFF364541),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF34423E),
    surfaceDim = Color(0xFF0D1413),
    surfaceContainerLowest = Color(0xFF080D0C),
    surfaceContainerLow = Color(0xFF151E1C),
    surfaceContainer = Color(0xFF1A2422),
    surfaceContainerHigh = Color(0xFF232E2B),
    surfaceContainerHighest = Color(0xFF2D3A36),
)

private val QingliaoShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

private val QingliaoTypography = Typography(
    headlineMedium = TextStyle(
        fontSize = 26.sp,
        lineHeight = 32.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.2.sp,
    ),
    titleLarge = TextStyle(
        fontSize = 21.sp,
        lineHeight = 27.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.1.sp,
    ),
    titleMedium = TextStyle(
        fontSize = 16.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.SemiBold,
    ),
    titleSmall = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.SemiBold,
    ),
    bodyLarge = TextStyle(
        fontSize = 15.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.Normal,
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Normal,
    ),
    bodySmall = TextStyle(
        fontSize = 12.sp,
        lineHeight = 17.sp,
        fontWeight = FontWeight.Normal,
    ),
    labelLarge = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.SemiBold,
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Medium,
    ),
    labelSmall = TextStyle(
        fontSize = 11.sp,
        lineHeight = 15.sp,
        fontWeight = FontWeight.Medium,
    ),
)

/** 通用尺寸常量：48dp 最小触控、页边距、顶栏高度等。 */
object QingliaoDimens {
    val MinTouchTarget = 48.dp
    val ScreenHorizontalPadding = 16.dp
    val ScreenVerticalPadding = 12.dp
    val HeaderMinHeight = 56.dp
    val AvatarDefaultSize = 44.dp
}

/**
 * 扩展语义色：成功、警告、信息、在线状态与未读徽标。
 * 这些颜色不进入 Material 3 标准 ColorScheme，但全部提供浅色/深色对应值，
 * 通过 `MaterialTheme.qingliaoColors` 读取。
 */
@Immutable
data class QingliaoColors(
    val isDark: Boolean,
    val success: Color,
    val onSuccess: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val onWarning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val info: Color,
    val onInfo: Color,
    val infoContainer: Color,
    val onInfoContainer: Color,
    val online: Color,
    val offline: Color,
    val unread: Color,
    val onUnread: Color,
    val avatarPalette: List<Color>,
    val onAvatar: Color,
)

/** 头像底色板（与 1.3.3 保持同一暖青家族，全部满足白字 ≥ 4.5:1 对比度）。 */
val DefaultAvatarPalette: List<Color> = listOf(
    Color(0xFF2E7D6F),
    Color(0xFF3F6F9A),
    Color(0xFF5D7F48),
    Color(0xFF9A6A32),
    Color(0xFF8C4F58),
    Color(0xFF4B6D78),
    Color(0xFF7C5A3A),
    Color(0xFF2F8B8B),
)

private val LightQingliaoColors = QingliaoColors(
    isDark = false,
    success = Color(0xFF2E7D4F),
    onSuccess = Color(0xFFFFFFFF),
    successContainer = Color(0xFFD4F0DD),
    onSuccessContainer = Color(0xFF0B3B20),
    warning = Color(0xFF8A5A00),
    onWarning = Color(0xFFFFFFFF),
    warningContainer = Color(0xFFFFE2B8),
    onWarningContainer = Color(0xFF3B2500),
    info = Color(0xFF2F5F8A),
    onInfo = Color(0xFFFFFFFF),
    infoContainer = Color(0xFFD5E7F7),
    onInfoContainer = Color(0xFF0E2D46),
    online = Color(0xFF2E9E5B),
    offline = Color(0xFF7A8480),
    unread = Color(0xFF0F766E),
    onUnread = Color(0xFFFFFFFF),
    avatarPalette = DefaultAvatarPalette,
    onAvatar = Color(0xFFFFFFFF),
)

private val DarkQingliaoColors = QingliaoColors(
    isDark = true,
    success = Color(0xFF7FD6A0),
    onSuccess = Color(0xFF00391C),
    successContainer = Color(0xFF1F5A36),
    onSuccessContainer = Color(0xFFB9F3CC),
    warning = Color(0xFFF2C46B),
    onWarning = Color(0xFF402D00),
    warningContainer = Color(0xFF5C4300),
    onWarningContainer = Color(0xFFFFE2B0),
    info = Color(0xFF9CC9EC),
    onInfo = Color(0xFF003354),
    infoContainer = Color(0xFF1E4A6B),
    onInfoContainer = Color(0xFFCDE8FF),
    online = Color(0xFF7FD6A0),
    offline = Color(0xFF9AA5A0),
    unread = Color(0xFF7ED6C8),
    onUnread = Color(0xFF003733),
    avatarPalette = DefaultAvatarPalette,
    onAvatar = Color(0xFFFFFFFF),
)

val LocalQingliaoColors = staticCompositionLocalOf { LightQingliaoColors }

/** 读取扩展语义色：`MaterialTheme.qingliaoColors.success`。 */
val MaterialTheme.qingliaoColors: QingliaoColors
    @Composable
    @ReadOnlyComposable
    get() = LocalQingliaoColors.current

/**
 * 轻聊 2.0 主题：暖青浅色/深色 Material 3 配色、圆角、字体与扩展语义色。
 * 默认跟随系统深浅色；外观设置由 App 壳传入 `darkTheme`。
 */
@Composable
fun QingliaoTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkColors else LightColors
    val extendedColors = if (darkTheme) DarkQingliaoColors else LightQingliaoColors
    CompositionLocalProvider(LocalQingliaoColors provides extendedColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            shapes = QingliaoShapes,
            typography = QingliaoTypography,
            content = content,
        )
    }
}
