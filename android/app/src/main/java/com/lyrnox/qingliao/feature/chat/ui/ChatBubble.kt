package com.lyrnox.qingliao.feature.chat.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.LinkInteractionListener
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 单条消息气泡（Telegram 式分组圆角 + 尾角）。
 *
 * @param position 气泡在消息组中的位置，决定圆角与上间距。
 * @param showAuthor 是否在气泡上方显示发送者昵称（仅对方消息、组内首条）。
 * @param showAvatar 是否在左侧显示头像（仅对方消息、组内末条）；其他同组消息保留占位对齐。
 * @param maxBubbleWidth 由 ChatPane 按可用宽度计算：手机约 80% 宽，平板封顶 [CHAT_BUBBLE_MAX_WIDTH]。
 * @param highlighted 搜索/跳转定位后的短暂高亮。
 * @param mediaContent 可选媒体插槽（T8 富媒体组件）；为 null 时使用内置占位卡片。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatMessageBubble(
    message: ChatUiMessage,
    position: BubblePosition,
    showAuthor: Boolean,
    showAvatar: Boolean,
    palette: ChatPalette,
    maxBubbleWidth: Dp,
    highlighted: Boolean = false,
    onLongPress: (ChatUiMessage) -> Unit,
    onOpenMedia: (ChatUiMessage) -> Unit,
    onRetrySend: (ChatUiMessage) -> Unit,
    onOpenLink: (String) -> Unit,
    modifier: Modifier = Modifier,
    mediaContent: (@Composable (ChatUiMessage) -> Unit)? = null,
) {
    val mine = message.mine
    val failed = mine && message.delivery == ChatDeliveryState.FAILED
    val baseBg = when {
        message.deleted -> palette.deletedBubble
        failed -> palette.errorContainer
        mine -> palette.outgoingBubble
        else -> palette.incomingBubble
    }
    val textColor = when {
        message.deleted -> palette.deletedText
        failed -> palette.onErrorContainer
        mine -> palette.outgoingText
        else -> palette.incomingText
    }
    val metaColor = when {
        message.deleted -> palette.deletedText
        failed -> palette.onErrorContainer.copy(alpha = 0.82f)
        mine -> palette.outgoingMeta
        else -> palette.incomingMeta
    }
    val linkColor = when {
        message.deleted -> palette.deletedText
        failed -> palette.onErrorContainer
        mine -> palette.outgoingLink
        else -> palette.incomingLink
    }
    val shape = chatBubbleShape(mine, if (message.deleted) BubblePosition.SINGLE else position)
    val targetBg = if (highlighted) lerp(baseBg, palette.highlight, 0.42f) else baseBg
    val bg by animateColorAsState(targetValue = targetBg, animationSpec = tween(220), label = "chatBubbleBg")
    val bubbleBrush = if (mine && !failed && !message.deleted) {
        Brush.verticalGradient(
            listOf(
                lerp(bg, Color.White, if (palette.isDark) 0.06f else 0.08f),
                bg,
                lerp(bg, Color.Black, if (palette.isDark) 0.16f else 0.10f),
            )
        )
    } else {
        SolidColor(bg)
    }
    val hasMedia = !message.deleted && message.isAttachment
    val canOpen = hasMedia && !message.isOutbox && message.kind != "audio"
    val topPadding = if (position == BubblePosition.FIRST || position == BubblePosition.SINGLE) 6.dp else 2.dp
    val avatarName = message.nickname.ifBlank { "匿名" }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = topPadding, bottom = 1.dp),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom,
    ) {
        if (!mine) {
            Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                if (showAvatar) {
                    ChatAvatar(name = avatarName, size = 28.dp, palette = palette)
                }
            }
            Spacer(Modifier.width(8.dp))
        }
        Column(
            horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
            modifier = Modifier.widthIn(max = maxBubbleWidth),
        ) {
            if (!mine && showAuthor && !message.deleted) {
                Text(
                    text = avatarName,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = chatAuthorColor(avatarName, palette.isDark),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 3.dp),
                )
            }
            Box {
                Column(
                    modifier = Modifier
                        .clip(shape)
                        .background(bubbleBrush)
                        .then(
                            if (highlighted) {
                                Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, shape)
                            } else {
                                Modifier
                            },
                        )
                        .combinedClickable(
                            onClick = { if (canOpen) onOpenMedia(message) },
                            onLongClick = { if (!message.deleted) onLongPress(message) },
                            onLongClickLabel = if (message.deleted) null else "消息操作",
                        )
                        .padding(
                            horizontal = if (hasMedia) 5.dp else 12.dp,
                            vertical = if (hasMedia) 5.dp else 8.dp,
                        ),
                ) {
                    when {
                        message.deleted -> {
                            Text(
                                text = "消息已删除",
                                style = MaterialTheme.typography.bodyMedium,
                                fontStyle = FontStyle.Italic,
                                color = textColor,
                                modifier = Modifier.padding(horizontal = 2.dp, vertical = 1.dp),
                            )
                        }
                        message.kind == "text" || message.kind == "system" -> {
                            if (message.text.isNotEmpty()) {
                                ChatLinkText(
                                    text = message.text,
                                    color = textColor,
                                    linkColor = linkColor,
                                    onOpenLink = onOpenLink,
                                )
                            }
                        }
                        hasMedia -> {
                            val slot = mediaContent
                            if (slot != null) {
                                Box(Modifier.widthIn(max = (maxBubbleWidth - 10.dp).coerceAtLeast(120.dp))) {
                                    slot(message)
                                }
                            } else {
                                ChatMediaPlaceholder(
                                    message = message,
                                    palette = palette,
                                    maxWidth = (maxBubbleWidth - 10.dp).coerceAtMost(252.dp).coerceAtLeast(160.dp),
                                    enabled = canOpen,
                                    onOpenMedia = onOpenMedia,
                                )
                            }
                            if (message.text.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                ChatLinkText(
                                    text = message.text,
                                    color = textColor,
                                    linkColor = linkColor,
                                    onOpenLink = onOpenLink,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                        else -> {
                            Text(
                                text = message.text.ifBlank { "[消息]" },
                                style = MaterialTheme.typography.bodyLarge,
                                color = textColor,
                            )
                        }
                    }

                    if (message.delivery == ChatDeliveryState.UPLOADING && message.uploadProgress != null) {
                        Spacer(Modifier.height(4.dp))
                        LinearProgressIndicator(
                            progress = { message.uploadProgress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
                            color = textColor,
                            trackColor = textColor.copy(alpha = 0.22f),
                        )
                    }

                    if (failed && !message.localError.isNullOrBlank()) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = message.localError,
                            style = MaterialTheme.typography.labelSmall,
                            color = metaColor,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 2.dp),
                        )
                    }

                    ChatBubbleMeta(
                        message = message,
                        metaColor = metaColor,
                        errorColor = textColor,
                        palette = palette,
                        onRetrySend = onRetrySend,
                        modifier = Modifier
                            .align(Alignment.End)
                            .padding(
                                start = if (hasMedia) 7.dp else 8.dp,
                                end = if (hasMedia) 7.dp else 0.dp,
                                top = 2.dp,
                            ),
                    )
                }
            }
        }
    }
}

/** 气泡右下角时间与投递状态（只对自己发送的消息展示状态图标/文字）。 */
@Composable
private fun ChatBubbleMeta(
    message: ChatUiMessage,
    metaColor: Color,
    errorColor: Color,
    palette: ChatPalette,
    onRetrySend: (ChatUiMessage) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.End,
    ) {
        val time = formatClock(message.createdAt)
        if (time.isNotEmpty()) {
            Text(
                text = time,
                fontSize = 10.sp,
                lineHeight = 13.sp,
                color = metaColor,
            )
        }
        if (!message.mine) return@Row
        Spacer(Modifier.width(4.dp))
        when (message.delivery) {
            ChatDeliveryState.SYNCED -> {
                Icon(
                    ChatIcons.Check,
                    contentDescription = "已发送",
                    tint = metaColor,
                    modifier = Modifier.size(13.dp),
                )
            }
            ChatDeliveryState.PENDING -> {
                Icon(
                    ChatIcons.Clock,
                    contentDescription = "等待网络",
                    tint = metaColor,
                    modifier = Modifier.size(12.dp),
                )
                Spacer(Modifier.width(2.dp))
                Text("等待网络", fontSize = 10.sp, lineHeight = 13.sp, color = metaColor)
            }
            ChatDeliveryState.UPLOADING -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(10.dp),
                    strokeWidth = 1.4.dp,
                    color = metaColor,
                )
                Spacer(Modifier.width(3.dp))
                val pct = message.uploadProgress?.coerceIn(0f, 1f)?.let { " ${(it * 100).toInt()}%" } ?: ""
                Text("上传中$pct", fontSize = 10.sp, lineHeight = 13.sp, color = metaColor)
            }
            ChatDeliveryState.SENDING -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(10.dp),
                    strokeWidth = 1.4.dp,
                    color = metaColor,
                )
                Spacer(Modifier.width(3.dp))
                Text("发送中", fontSize = 10.sp, lineHeight = 13.sp, color = metaColor)
            }
            ChatDeliveryState.FAILED -> {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(
                            onClickLabel = "重试发送",
                            role = Role.Button,
                        ) { onRetrySend(message) }
                        .padding(horizontal = 2.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        ChatIcons.Error,
                        contentDescription = "发送失败",
                        tint = errorColor,
                        modifier = Modifier.size(13.dp),
                    )
                    Spacer(Modifier.width(3.dp))
                    Text(
                        text = "发送失败，点击重试",
                        fontSize = 10.sp,
                        lineHeight = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = errorColor,
                    )
                }
            }
            ChatDeliveryState.CANCELLED -> {
                Text("已取消", fontSize = 10.sp, lineHeight = 13.sp, color = metaColor)
            }
        }
    }
}

/** 系统提示消息（居中胶囊），支持长按复制。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatSystemMessage(
    message: ChatUiMessage,
    palette: ChatPalette,
    onLongPress: (ChatUiMessage) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.fillMaxWidth().padding(vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = palette.systemPill,
            contentColor = palette.systemText,
            modifier = Modifier
                .widthIn(max = 420.dp)
                .clip(RoundedCornerShape(12.dp))
                .combinedClickable(
                    onClick = {},
                    onLongClick = { onLongPress(message) },
                    onLongClickLabel = "消息操作",
                ),
        ) {
            Text(
                text = message.text,
                style = MaterialTheme.typography.bodySmall,
                color = palette.systemText,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
            )
        }
    }
}

/**
 * 富文本正文：自动识别 http(s) 链接并高亮可点击（LinkAnnotation），
 * 点击链接同时通知 [onOpenLink]；普通文本保持原样换行。
 */
@Composable
fun ChatLinkText(
    text: String,
    color: Color,
    linkColor: Color,
    onOpenLink: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val annotated: AnnotatedString = buildAnnotatedString {
        splitTextLinks(text).forEach { segment ->
            when (segment) {
                is ChatTextSegment.Plain -> append(segment.text)
                is ChatTextSegment.Link -> {
                    val url = segment.url
                    withLink(
                        LinkAnnotation.Url(
                            url = url,
                            styles = TextLinkStyles(
                                style = SpanStyle(
                                    color = linkColor,
                                    fontWeight = FontWeight.Medium,
                                    textDecoration = TextDecoration.Underline,
                                ),
                            ),
                            linkInteractionListener = LinkInteractionListener { onOpenLink(url) },
                        ),
                    ) {
                        append(url)
                    }
                }
            }
        }
    }
    Text(
        text = annotated,
        style = MaterialTheme.typography.bodyLarge,
        color = color,
        modifier = modifier,
    )
}

/** 内置媒体占位卡片：图片/视频/语音/文件（T8 未接入时的完整可用降级）。 */
@Composable
private fun ChatMediaPlaceholder(
    message: ChatUiMessage,
    palette: ChatPalette,
    maxWidth: Dp,
    enabled: Boolean,
    onOpenMedia: (ChatUiMessage) -> Unit,
) {
    val clickModifier = if (enabled) {
        Modifier.clickable(
            onClickLabel = "查看媒体",
            role = Role.Button,
        ) { onOpenMedia(message) }
    } else {
        Modifier
    }
    when (message.kind) {
        "image" -> {
            Box(
                modifier = Modifier
                    .width(maxWidth)
                    .height(156.dp)
                    .clip(RoundedCornerShape(15.dp))
                    .background(palette.mediaBg)
                    .then(clickModifier)
                    .semantics { contentDescription = "图片消息，点击查看" },
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        ChatIcons.Image,
                        contentDescription = null,
                        tint = palette.mediaContent,
                        modifier = Modifier.size(36.dp),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "[图片]",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.mediaContent,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = if (enabled) "点击查看" else "等待发送",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.mediaContent.copy(alpha = 0.78f),
                    )
                }
            }
        }
        "video" -> {
            Box(
                modifier = Modifier
                    .width(maxWidth)
                    .height(146.dp)
                    .clip(RoundedCornerShape(15.dp))
                    .background(palette.mediaBg)
                    .then(clickModifier)
                    .semantics { contentDescription = "视频消息，点击查看" },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(palette.unreadPillBg),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        ChatIcons.Play,
                        contentDescription = null,
                        tint = palette.unreadPillText,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = palette.systemPill,
                    contentColor = palette.systemText,
                    modifier = Modifier.align(Alignment.BottomStart).padding(8.dp),
                ) {
                    Text(
                        text = "[视频] " + formatDuration(message.duration),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }
        "audio" -> {
            Row(
                modifier = Modifier
                    .width(maxWidth)
                    .heightIn(min = 54.dp)
                    .clip(RoundedCornerShape(15.dp))
                    .background(palette.mediaBg)
                    .then(clickModifier)
                    .padding(horizontal = 8.dp, vertical = 8.dp)
                    .semantics { contentDescription = "语音消息，时长 ${formatDuration(message.duration)}" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier.size(36.dp).clip(CircleShape).background(palette.unreadPillBg),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        ChatIcons.Play,
                        contentDescription = null,
                        tint = palette.unreadPillText,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        repeat(20) { i ->
                            val barHeight = (5 + ((i * 7 + 3) % 13)).dp
                            Box(
                                Modifier
                                    .width(2.5.dp)
                                    .height(barHeight)
                                    .clip(RoundedCornerShape(1.dp))
                                    .background(palette.mediaContent.copy(alpha = 0.62f)),
                            )
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "语音 " + formatDuration(message.duration),
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.mediaContent,
                    )
                }
            }
        }
        else -> {
            Row(
                modifier = Modifier
                    .width(maxWidth)
                    .heightIn(min = 56.dp)
                    .clip(RoundedCornerShape(15.dp))
                    .background(palette.mediaBg)
                    .then(clickModifier)
                    .padding(horizontal = 8.dp, vertical = 8.dp)
                    .semantics { contentDescription = "文件 ${message.filename.ifBlank { "文件" }}" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background(palette.unreadPillBg),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        ChatIcons.File,
                        contentDescription = null,
                        tint = palette.unreadPillText,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = message.filename.ifBlank { "文件" },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = palette.incomingText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val size = formatFileSize(message.size)
                    Text(
                        text = if (size.isEmpty()) "点击查看" else size,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.mediaContent,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
