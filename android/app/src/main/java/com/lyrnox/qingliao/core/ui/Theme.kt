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
    surfaceContainerHighest = Color(0xFFE6E3DD),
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
    surfaceContainerHighest = Color(0xFF303735),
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
    Color(0xFF2F7A6D),
    Color(0xFF44648F),
    Color(0xFF7A5C99),
    Color(0xFF8F6428),
    Color(0xFF4C7F4A),
    Color(0xFF9A4F6B),
    Color(0xFF55707E),
    Color(0xFF8E523D),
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
