package com.lyrnox.qingliao.core.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File

/** 当前登录用户的本机头像路径（空串表示使用首字头像）。由 AppContainer 启动时与设置页更新。 */
object UserAvatar {
    var path by mutableStateOf("")
        private set

    fun update(value: String) {
        path = value
    }
}

/**
 * 圆形首字头像：按昵称稳定取色，渐变色块上显示首字符。
 *
 * 默认视为装饰元素（读屏不重复朗读旁边已有的昵称）；需要单独朗读时传 [contentDescription]。
 */
@Composable
fun Avatar(
    name: String,
    size: Dp = 44.dp,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    useUserAvatar: Boolean = false,
) {
    val trimmed = name.trim()
    val initial = remember(trimmed) { avatarInitial(trimmed) }
    val palette = MaterialTheme.qingliaoColors.avatarPalette
    val base = remember(trimmed, palette) { avatarColor(trimmed, palette) }
    val light = remember(base) { lerp(base, Color.White, 0.16f) }
    val dark = remember(base) { lerp(base, Color.Black, 0.10f) }
    val foreground = MaterialTheme.qingliaoColors.onAvatar
    val accessibility = if (contentDescription != null) {
        Modifier.semantics { this.contentDescription = contentDescription }
    } else {
        Modifier.clearAndSetSemantics {}
    }
    val customBitmap = if (useUserAvatar && UserAvatar.path.isNotBlank()) {
        remember(UserAvatar.path) {
            runCatching { BitmapFactory.decodeFile(File(UserAvatar.path).absolutePath) }.getOrNull()
        }
    } else null
    if (customBitmap != null) {
        Image(
            bitmap = customBitmap.asImageBitmap(),
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = modifier.size(size).clip(CircleShape).then(accessibility),
        )
        return
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(Brush.linearGradient(listOf(light, base, dark)))
            .then(accessibility),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initial,
            color = foreground,
            fontWeight = FontWeight.Bold,
            fontSize = (size.value * 0.38f).sp,
            lineHeight = (size.value * 0.46f).sp,
            maxLines = 1,
            softWrap = false,
            textAlign = TextAlign.Center,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

/** 取昵称首个码点并转大写；空名称返回 "?"。 */
fun avatarInitial(name: String): String {
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return "?"
    val first = trimmed.codePointAt(0)
    return String(Character.toChars(first)).uppercase()
}

/** 按名称哈希从色板稳定取头像底色。 */
fun avatarColor(key: String, palette: List<Color> = DefaultAvatarPalette): Color {
    if (palette.isEmpty()) return DefaultAvatarPalette[0]
    val normalized = key.trim().ifEmpty { "?" }
    return palette[Math.floorMod(normalized.hashCode(), palette.size)]
}
