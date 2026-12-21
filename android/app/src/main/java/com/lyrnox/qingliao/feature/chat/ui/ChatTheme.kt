package com.lyrnox.qingliao.feature.chat.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp

/**
 * 聊天页语义色板：全部由当前 MaterialTheme.colorScheme 派生，
 * 不硬编码品牌色，浅色/深色自动适配（沿用项目 Theme.kt 的暖色青绿主题）。
 */
@Immutable
data class ChatPalette(
    val isDark: Boolean,
    val background: Color,
    val topBar: Color,
    val topBarContent: Color,
    val topBarMuted: Color,
    val incomingBubble: Color,
    val incomingText: Color,
    val incomingMeta: Color,
    val incomingLink: Color,
    val outgoingBubble: Color,
    val outgoingText: Color,
    val outgoingMeta: Color,
    val outgoingLink: Color,
    val deletedBubble: Color,
    val deletedText: Color,
    val systemPill: Color,
    val systemText: Color,
    val composer: Color,
    val composerField: Color,
    val composerBorder: Color,
    val composerBorderFocused: Color,
    val composerText: Color,
    val placeholder: Color,
    val wallpaperDoodle: Color,
    val divider: Color,
    val connectedDot: Color,
    val neutralDot: Color,
    val errorDot: Color,
    val errorContainer: Color,
    val onErrorContainer: Color,
    val infoContainer: Color,
    val onInfoContainer: Color,
    val unreadPillBg: Color,
    val unreadPillText: Color,
    val unreadLine: Color,
    val sheet: Color,
    val sheetContent: Color,
    val sheetMuted: Color,
    val highlight: Color,
    val searchHighlight: Color,
    val mediaBg: Color,
    val mediaContent: Color,
    val skeleton: Color,
    val fabContainer: Color,
    val onFabContainer: Color,
    val recordDot: Color,
    val avatarTextOnLight: Color,
    val avatarTextOnDark: Color,
)

/** 从 Material 3 配色构建聊天语义色板。 */
fun chatPaletteFrom(scheme: ColorScheme): ChatPalette {
    val dark = scheme.background.luminance() < 0.5f
    return ChatPalette(
        isDark = dark,
        background = scheme.background,
        topBar = scheme.surface,
        topBarContent = scheme.onSurface,
        topBarMuted = scheme.onSurfaceVariant,
        incomingBubble = scheme.surfaceContainerHigh,
        incomingText = scheme.onSurface,
        incomingMeta = scheme.onSurfaceVariant,
        incomingLink = scheme.primary,
        outgoingBubble = scheme.primary,
        outgoingText = scheme.onPrimary,
        outgoingMeta = scheme.onPrimary.copy(alpha = 0.74f),
        outgoingLink = scheme.onPrimary,
        deletedBubble = scheme.surfaceVariant.copy(alpha = 0.62f),
        deletedText = scheme.onSurfaceVariant,
        systemPill = scheme.surfaceContainerHigh.copy(alpha = 0.92f),
        systemText = scheme.onSurfaceVariant,
        composer = scheme.surface,
        composerField = scheme.surfaceContainerLow,
        composerBorder = scheme.outlineVariant,
        composerBorderFocused = scheme.primary.copy(alpha = 0.65f),
        composerText = scheme.onSurface,
        placeholder = scheme.onSurfaceVariant.copy(alpha = 0.78f),
        wallpaperDoodle = scheme.onSurface,
        divider = scheme.outlineVariant.copy(alpha = 0.65f),
        connectedDot = scheme.primary,
        neutralDot = scheme.outline,
        errorDot = scheme.error,
        errorContainer = scheme.errorContainer,
        onErrorContainer = scheme.onErrorContainer,
        infoContainer = scheme.secondaryContainer,
        onInfoContainer = scheme.onSecondaryContainer,
        unreadPillBg = scheme.primaryContainer,
        unreadPillText = scheme.onPrimaryContainer,
        unreadLine = scheme.primary.copy(alpha = 0.55f),
        sheet = scheme.surfaceContainerLow,
        sheetContent = scheme.onSurface,
        sheetMuted = scheme.onSurfaceVariant,
        highlight = scheme.primaryContainer,
        searchHighlight = scheme.primary.copy(alpha = 0.22f),
        mediaBg = scheme.surfaceContainerHighest,
        mediaContent = scheme.onSurfaceVariant,
        skeleton = scheme.surfaceContainerHigh,
        fabContainer = scheme.primaryContainer,
        onFabContainer = scheme.onPrimaryContainer,
        recordDot = scheme.error,
        avatarTextOnLight = Color.Black,
        avatarTextOnDark = Color.White,
    )
}

@Composable
fun rememberChatPalette(): ChatPalette {
    val scheme = MaterialTheme.colorScheme
    return remember(scheme) { chatPaletteFrom(scheme) }
}

/** 依据昵称/作者 id 稳定生成头像与昵称颜色（色相来自哈希，明度随深浅主题调整）。 */
fun chatAuthorColor(key: String, isDark: Boolean): Color {
    val normalized = key.ifBlank { "匿名" }
    val hash = normalized.hashCode()
    val hue = ((hash and 0x7fffffff) % 360).toFloat()
    val lightness = if (isDark) 0.68f else 0.38f
    return Color.hsl(hue = hue, saturation = 0.46f, lightness = lightness)
}

/** 头像底色上保证对比度的前景色。 */
fun chatOnAvatarColor(background: Color, palette: ChatPalette): Color =
    if (background.luminance() > 0.5f) palette.avatarTextOnLight else palette.avatarTextOnDark

/** 依据气泡所在组位置计算非对称圆角（Telegram 式分组气泡）。 */
fun chatBubbleShape(mine: Boolean, position: BubblePosition): RoundedCornerShape {
    val big = 20.dp
    val small = 6.dp
    return if (mine) {
        RoundedCornerShape(
            topStart = big,
            topEnd = if (position == BubblePosition.FIRST || position == BubblePosition.SINGLE) big else small,
            bottomEnd = if (position == BubblePosition.LAST || position == BubblePosition.SINGLE) small else big,
            bottomStart = big,
        )
    } else {
        RoundedCornerShape(
            topStart = if (position == BubblePosition.FIRST || position == BubblePosition.SINGLE) big else small,
            topEnd = big,
            bottomEnd = big,
            bottomStart = if (position == BubblePosition.LAST || position == BubblePosition.SINGLE) small else big,
        )
    }
}

/** 获取昵称首字符作为头像文字（CJK 取首字，拉丁取首字母大写）。 */
fun chatInitial(name: String): String {
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return "?"
    val first = trimmed.codePointAt(0)
    return String(Character.toChars(first)).uppercase()
}
