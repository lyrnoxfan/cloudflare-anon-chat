package com.lyrnox.qingliao.feature.chat.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 宽屏下聊天内容区（顶栏/消息/输入区）的最大宽度，避免平板上被无限拉伸。 */
val CHAT_CONTENT_MAX_WIDTH: Dp = 860.dp

/** 平板上气泡的最大宽度（lead 的 T0 要求：平板气泡必须有上限）。 */
val CHAT_BUBBLE_MAX_WIDTH: Dp = 560.dp

/** 宽屏双栏阈值，与 ARCHITECTURE.md §2.1 保持一致。 */
val CHAT_WIDE_LAYOUT_MIN_WIDTH: Dp = 840.dp

/** 聊天列表栏宽度（宽屏双栏时使用，320–380dp）。 */
val CHAT_LIST_PANE_WIDTH: Dp = 348.dp

/**
 * 计算顶栏状态文案与状态点颜色。
 * 只有 [ChatConnectionPhase.CONNECTED] 且非离线时才使用“已连接”与主色点；
 * 连接建立前一律中性色“正在连接…”，不会提前显示绿色已连接。
 */
fun chatConnectionStatus(state: ChatUiState, palette: ChatPalette): Pair<String, Color> {
    if (state.offline) return "网络不可用，等待恢复" to palette.errorDot
    return when (state.connection) {
        ChatConnectionPhase.IDLE -> "未连接" to palette.neutralDot
        ChatConnectionPhase.CONNECTING -> "正在连接…" to palette.neutralDot
        ChatConnectionPhase.CONNECTED -> {
            val text = if (state.onlineCount > 0) "已连接 · ${state.onlineCount} 人在线" else "已连接"
            text to palette.connectedDot
        }
        ChatConnectionPhase.RECONNECTING -> "已断开，正在重连…" to palette.errorDot
        ChatConnectionPhase.WAITING_FOR_NETWORK -> "网络不可用，等待恢复" to palette.errorDot
        ChatConnectionPhase.ACCESS_DENIED -> "需要房间口令" to palette.errorDot
        ChatConnectionPhase.AUTH_EXPIRED -> "会话已过期" to palette.errorDot
        ChatConnectionPhase.NOT_FOUND -> "房间不存在或已删除" to palette.errorDot
        ChatConnectionPhase.FAILED -> state.connectionDetail.ifBlank { "连接失败" } to palette.errorDot
    }
}

/** 圆形文字头像（装饰性，默认不参与读屏；外部有名称文本时避免重复朗读）。 */
@Composable
fun ChatAvatar(
    name: String,
    size: Dp,
    palette: ChatPalette,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
) {
    val fill = chatAuthorColor(name, palette.isDark)
    val onFill = chatOnAvatarColor(fill, palette)
    val semanticsModifier = if (contentDescription != null) {
        Modifier.semantics { this.contentDescription = contentDescription }
    } else {
        Modifier.clearAndSetSemantics { }
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(fill)
            .then(semanticsModifier),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = chatInitial(name),
            color = onFill,
            fontWeight = FontWeight.Bold,
            fontSize = (size.value * 0.4f).sp,
            maxLines = 1,
        )
    }
}

/**
 * 聊天页顶栏：返回、头像、房间名、连接状态/输入中、搜索入口、更多菜单。
 * 搜索激活时切换为搜索输入行；搜索态下不显示更多菜单。
 */
@Composable
fun ChatTopBar(
    state: ChatUiState,
    palette: ChatPalette,
    showBack: Boolean,
    searchActive: Boolean,
    searchQuery: String,
    onBack: () -> Unit,
    onSearchClick: () -> Unit,
    onQueryChange: (String) -> Unit,
    onCloseSearch: () -> Unit,
    onOpenMembers: () -> Unit,
    onCopyRoomLink: () -> Unit,
    onCopyRoomId: () -> Unit,
    onShareRoom: () -> Unit,
    onVoiceCall: () -> Unit = {},
    onVideoCall: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = palette.topBar,
        contentColor = palette.topBarContent,
        tonalElevation = 2.dp,
        shadowElevation = 1.dp,
    ) {
        Box(
            modifier = Modifier.fillMaxWidth().statusBarsPadding(),
            contentAlignment = Alignment.Center,
        ) {
            if (searchActive) {
                ChatSearchTopRow(
                    query = searchQuery,
                    searching = state.searching,
                    palette = palette,
                    onQueryChange = onQueryChange,
                    onClose = onCloseSearch,
                )
            } else {
                ChatNormalTopRow(
                    state = state,
                    palette = palette,
                    showBack = showBack,
                    onBack = onBack,
                    onSearchClick = onSearchClick,
                    onOpenMembers = onOpenMembers,
                    onCopyRoomLink = onCopyRoomLink,
                    onCopyRoomId = onCopyRoomId,
                    onShareRoom = onShareRoom,
                    onVoiceCall = onVoiceCall,
                    onVideoCall = onVideoCall,
                )
            }
        }
    }
}

@Composable
private fun ChatNormalTopRow(
    state: ChatUiState,
    palette: ChatPalette,
    showBack: Boolean,
    onBack: () -> Unit,
    onSearchClick: () -> Unit,
    onOpenMembers: () -> Unit,
    onCopyRoomLink: () -> Unit,
    onCopyRoomId: () -> Unit,
    onShareRoom: () -> Unit,
    onVoiceCall: () -> Unit = {},
    onVideoCall: () -> Unit = {},
) {
    val (statusText, statusColor) = chatConnectionStatus(state, palette)
    var menuOpen by remember { mutableStateOf(false) }
    val displayName = state.roomName.ifBlank { if (state.isLobby) "公共大厅" else "聊天" }
    Row(
        modifier = Modifier
            .widthIn(max = CHAT_CONTENT_MAX_WIDTH)
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showBack) {
            IconButton(onClick = onBack) {
                Icon(ChatIcons.Back, contentDescription = "返回", tint = palette.topBarContent)
            }
        } else {
            Spacer(Modifier.width(8.dp))
        }
        Row(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(14.dp))
                .clickable(onClickLabel = "查看成员", role = Role.Button, onClick = onOpenMembers)
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChatAvatar(
                name = displayName,
                size = 38.dp,
                palette = palette,
                contentDescription = null,
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.topBarContent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(1.dp))
                if (state.typingLabel.isNotBlank()) {
                    Text(
                        text = state.typingLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(statusColor),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (statusColor == palette.errorDot) palette.errorDot else palette.topBarMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        IconButton(onClick = onVoiceCall) {
            Icon(ChatIcons.Phone, contentDescription = "语音通话", tint = palette.topBarContent)
        }
        IconButton(onClick = onVideoCall) {
            Icon(ChatIcons.Video, contentDescription = "视频通话", tint = palette.topBarContent)
        }
        IconButton(onClick = onSearchClick) {
            Icon(ChatIcons.Search, contentDescription = "搜索消息", tint = palette.topBarContent)
        }
        Box {
            IconButton(onClick = { menuOpen = true }) {
                Icon(ChatIcons.More, contentDescription = "更多操作", tint = palette.topBarContent)
            }
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                containerColor = palette.sheet,
            ) {
                DropdownMenuItem(
                    text = { Text("搜索消息", color = palette.sheetContent) },
                    leadingIcon = { Icon(ChatIcons.Search, null, tint = palette.sheetMuted) },
                    onClick = { menuOpen = false; onSearchClick() },
                )
                DropdownMenuItem(
                    text = { Text("查看成员", color = palette.sheetContent) },
                    leadingIcon = { Icon(ChatIcons.Members, null, tint = palette.sheetMuted) },
                    onClick = { menuOpen = false; onOpenMembers() },
                )
                DropdownMenuItem(
                    text = { Text("复制房间链接", color = palette.sheetContent) },
                    leadingIcon = { Icon(ChatIcons.Link, null, tint = palette.sheetMuted) },
                    onClick = { menuOpen = false; onCopyRoomLink() },
                )
                // 大厅没有房号可复制；也不展示任何置顶/归档/删除会话等大厅不支持的操作。
                if (!state.isLobby) {
                    DropdownMenuItem(
                        text = { Text("复制房号", color = palette.sheetContent) },
                        leadingIcon = { Icon(ChatIcons.Copy, null, tint = palette.sheetMuted) },
                        onClick = { menuOpen = false; onCopyRoomId() },
                    )
                }
                DropdownMenuItem(
                    text = { Text("分享房间", color = palette.sheetContent) },
                    leadingIcon = { Icon(ChatIcons.Share, null, tint = palette.sheetMuted) },
                    onClick = { menuOpen = false; onShareRoom() },
                )
            }
        }
    }
}

@Composable
private fun ChatSearchTopRow(
    query: String,
    searching: Boolean,
    palette: ChatPalette,
    onQueryChange: (String) -> Unit,
    onClose: () -> Unit,
) {
    val focusManager = LocalFocusManager.current
    Row(
        modifier = Modifier
            .widthIn(max = CHAT_CONTENT_MAX_WIDTH)
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onClose) {
            Icon(ChatIcons.Back, contentDescription = "退出搜索", tint = palette.topBarContent)
        }
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.weight(1f),
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = palette.topBarContent),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
            decorationBox = { innerTextField ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.composerField, RoundedCornerShape(22.dp))
                        .border(1.dp, palette.composerBorder, RoundedCornerShape(22.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        ChatIcons.Search,
                        contentDescription = null,
                        tint = palette.topBarMuted,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.weight(1f)) {
                        if (query.isEmpty()) {
                            Text(
                                text = "搜索消息…",
                                style = MaterialTheme.typography.bodyLarge,
                                color = palette.placeholder,
                                maxLines = 1,
                            )
                        }
                        innerTextField()
                    }
                }
            },
        )
        if (searching) {
            Spacer(Modifier.width(8.dp))
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        if (query.isNotEmpty()) {
            IconButton(onClick = { onQueryChange("") }) {
                Icon(ChatIcons.Close, contentDescription = "清空搜索词", tint = palette.topBarMuted)
            }
        } else {
            Spacer(Modifier.width(8.dp))
        }
    }
}

/** 无网络轻量横幅：保留本地内容与草稿，不弹 toast。 */
@Composable
fun ChatOfflineBanner(palette: ChatPalette, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = palette.infoContainer,
        contentColor = palette.onInfoContainer,
    ) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Row(
                modifier = Modifier
                    .widthIn(max = CHAT_CONTENT_MAX_WIDTH)
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(ChatIcons.Error, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "当前无网络，显示本地内容",
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** 连接异常横幅（重连中 / 等待网络 / 需要口令），带文字说明与操作按钮，不只靠颜色。 */
@Composable
fun ChatConnectionBanner(
    state: ChatUiState,
    palette: ChatPalette,
    onRetryConnect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val text: String
    val actionLabel: String
    when (state.connection) {
        ChatConnectionPhase.RECONNECTING -> {
            text = if (state.connectionDetail.isNotBlank()) state.connectionDetail else "已断开，正在重连…"
            actionLabel = "重连"
        }
        ChatConnectionPhase.WAITING_FOR_NETWORK -> {
            text = "网络不可用，等待恢复"
            actionLabel = "重连"
        }
        ChatConnectionPhase.ACCESS_DENIED -> {
            text = "房间口令已失效，请重新输入口令"
            actionLabel = "输入口令"
        }
        ChatConnectionPhase.FAILED -> {
            text = state.connectionDetail.ifBlank { "连接失败，请重试" }
            actionLabel = "重试"
        }
        else -> return
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = palette.errorContainer,
        contentColor = palette.onErrorContainer,
    ) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Row(
                modifier = Modifier
                    .widthIn(max = CHAT_CONTENT_MAX_WIDTH)
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 4.dp, top = 2.dp, bottom = 2.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(ChatIcons.Error, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                TextButton(onClick = onRetryConnect) {
                    Text(actionLabel, color = palette.onErrorContainer, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/** 非阻塞错误横幅：可重试错误提供“重试”，可关闭，liveRegion 供读屏播报。 */
@Composable
fun ChatErrorBanner(
    error: ChatUiError,
    palette: ChatPalette,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = palette.errorContainer,
        contentColor = palette.onErrorContainer,
    ) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Row(
                modifier = Modifier
                    .widthIn(max = CHAT_CONTENT_MAX_WIDTH)
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 2.dp, top = 2.dp, bottom = 2.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(ChatIcons.Error, contentDescription = "错误", modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = error.message,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                if (error.retryable) {
                    TextButton(onClick = onRetry) {
                        Text("重试", color = palette.onErrorContainer, fontWeight = FontWeight.SemiBold)
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        ChatIcons.Close,
                        contentDescription = "关闭错误提示",
                        tint = palette.onErrorContainer,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

/** 日期分隔（今天 / 昨天 / M月d日 / yyyy年M月d日）。 */
@Composable
fun ChatDateSeparator(label: String, palette: ChatPalette, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.fillMaxWidth().padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(shape = RoundedCornerShape(12.dp), color = palette.systemPill) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = palette.systemText,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
    }
}

/** 未读分隔线：文字 + 数字，不只用颜色表达。 */
@Composable
fun ChatUnreadDivider(count: Int, palette: ChatPalette, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f).height(1.dp).background(palette.unreadLine))
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = palette.unreadPillBg,
            contentColor = palette.unreadPillText,
        ) {
            Text(
                text = if (count > 0) "$count 条未读消息" else "未读消息",
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
        Box(Modifier.weight(1f).height(1.dp).background(palette.unreadLine))
    }
}

/** “对方正在输入…”气泡。 */
@Composable
fun ChatTypingIndicator(label: String, palette: ChatPalette, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.Start,
    ) {
        Surface(
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomEnd = 20.dp, bottomStart = 6.dp),
            color = palette.incomingBubble,
            contentColor = palette.incomingText,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(5.dp).clip(CircleShape).background(palette.incomingMeta.copy(alpha = 0.45f)))
                Spacer(Modifier.width(3.dp))
                Box(Modifier.size(5.dp).clip(CircleShape).background(palette.incomingMeta.copy(alpha = 0.7f)))
                Spacer(Modifier.width(3.dp))
                Box(Modifier.size(5.dp).clip(CircleShape).background(palette.incomingMeta))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.incomingMeta,
                )
            }
        }
    }
}

/** 首屏加载骨架 + “加载中…”文案。 */
@Composable
fun ChatLoadingSkeleton(palette: ChatPalette, modifier: Modifier = Modifier) {
    val specs = listOf(
        Triple(false, 0.58f, 44.dp),
        Triple(false, 0.74f, 56.dp),
        Triple(true, 0.46f, 38.dp),
        Triple(true, 0.68f, 52.dp),
        Triple(false, 0.4f, 38.dp),
        Triple(false, 0.7f, 56.dp),
        Triple(true, 0.62f, 44.dp),
        Triple(false, 0.5f, 42.dp),
    )
    Box(modifier.fillMaxSize().semantics { contentDescription = "正在加载消息" }) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            specs.forEach { (mine, fraction, height) ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(fraction)
                            .height(height)
                            .clip(RoundedCornerShape(18.dp))
                            .background(palette.skeleton),
                    )
                }
            }
        }
        Row(
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(8.dp))
            Text("加载中…", style = MaterialTheme.typography.bodySmall, color = palette.topBarMuted)
        }
    }
}

/** 聊天无消息空态（不遮挡输入区）。 */
@Composable
fun ChatEmptyState(palette: ChatPalette, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize().padding(horizontal = 32.dp).padding(bottom = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier.size(76.dp).clip(CircleShape).background(palette.unreadPillBg),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                ChatIcons.ChatBubble,
                contentDescription = null,
                tint = palette.unreadPillText,
                modifier = Modifier.size(36.dp),
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = "还没有消息，打个招呼吧",
            style = MaterialTheme.typography.titleMedium,
            color = palette.topBarContent,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "发送第一条消息，开始聊天",
            style = MaterialTheme.typography.bodyMedium,
            color = palette.topBarMuted,
            textAlign = TextAlign.Center,
        )
    }
}

/** 整页错误态（仅当没有任何缓存消息时显示）。 */
@Composable
fun ChatPageError(
    error: ChatUiError,
    palette: ChatPalette,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxSize().padding(horizontal = 32.dp).semantics { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier.size(72.dp).clip(CircleShape).background(palette.errorContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                ChatIcons.Error,
                contentDescription = null,
                tint = palette.onErrorContainer,
                modifier = Modifier.size(34.dp),
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = "消息加载失败",
            style = MaterialTheme.typography.titleMedium,
            color = palette.topBarContent,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = error.message,
            style = MaterialTheme.typography.bodyMedium,
            color = palette.topBarMuted,
            textAlign = TextAlign.Center,
        )
        if (error.retryable) {
            Spacer(Modifier.height(18.dp))
            Button(onClick = onRetry) {
                Icon(ChatIcons.Retry, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("重试")
            }
        }
    }
}

/** 列表顶部“加载更早消息”行：加载中 / 失败重试 / 可加载。 */
@Composable
fun ChatLoadOlderRow(
    hasMore: Boolean,
    loading: Boolean,
    error: String?,
    palette: ChatPalette,
    onLoadOlder: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!hasMore && !loading && error == null) return
    Box(
        modifier = modifier.fillMaxWidth().padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        when {
            loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(8.dp))
                Text("加载更早消息…", style = MaterialTheme.typography.bodySmall, color = palette.topBarMuted)
            }
            error != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.errorDot,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                TextButton(onClick = onLoadOlder) { Text("重试") }
            }
            hasMore -> TextButton(onClick = onLoadOlder) {
                Icon(ChatIcons.Clock, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("加载更早消息")
            }
        }
    }
}

/**
 * 回到底部/新消息悬浮按钮。
 * 不在底部时才显示；有新消息时展开为“↓ N 条新消息”，同时提供 contentDescription。
 */
@Composable
fun ChatScrollToBottomButton(
    visible: Boolean,
    newCount: Int,
    palette: ChatPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn() + scaleIn(initialScale = 0.86f),
        exit = fadeOut() + scaleOut(targetScale = 0.86f),
    ) {
        val description = if (newCount > 0) "回到底部，$newCount 条新消息" else "回到底部"
        Surface(
            onClick = onClick,
            shape = if (newCount > 0) RoundedCornerShape(24.dp) else CircleShape,
            color = palette.fabContainer,
            contentColor = palette.onFabContainer,
            tonalElevation = 2.dp,
            shadowElevation = 4.dp,
            modifier = Modifier
                .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                .semantics { contentDescription = description },
        ) {
            Row(
                modifier = Modifier.padding(
                    horizontal = if (newCount > 0) 14.dp else 12.dp,
                    vertical = 11.dp,
                ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(
                    ChatIcons.ArrowDown,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                if (newCount > 0) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "$newCount 条新消息",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** 聊天背景的 Telegram 式淡纹壁纸（确定性图案，无动画，不抢内容）。 */
@Composable
fun ChatWallpaper(palette: ChatPalette, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val spacing = 78.dp.toPx()
        val r = 9.dp.toPx()
        val alpha = 0.05f
        var row = 0
        var y = spacing / 2f
        while (y < size.height + spacing) {
            var col = 0
            var x = if (row % 2 == 0) spacing / 2f else spacing
            while (x < size.width + spacing) {
                val kind = (row * 7 + col * 13) and 3
                when (kind) {
                    0 -> drawCircle(
                        color = palette.wallpaperDoodle,
                        radius = r * 0.34f,
                        center = Offset(x, y),
                        alpha = alpha,
                    )
                    1 -> drawRoundRect(
                        color = palette.wallpaperDoodle,
                        topLeft = Offset(x - r, y - r * 0.62f),
                        size = Size(r * 2f, r * 1.24f),
                        cornerRadius = CornerRadius(r * 0.5f, r * 0.5f),
                        alpha = alpha,
                    )
                    2 -> drawLine(
                        color = palette.wallpaperDoodle,
                        start = Offset(x - r * 0.55f, y),
                        end = Offset(x + r * 0.55f, y),
                        strokeWidth = 1.6.dp.toPx(),
                        alpha = alpha,
                    )
                    else -> {
                        drawLine(
                            color = palette.wallpaperDoodle,
                            start = Offset(x - r * 0.4f, y - r * 0.4f),
                            end = Offset(x + r * 0.4f, y + r * 0.4f),
                            strokeWidth = 1.6.dp.toPx(),
                            alpha = alpha,
                        )
                        drawLine(
                            color = palette.wallpaperDoodle,
                            start = Offset(x + r * 0.4f, y - r * 0.4f),
                            end = Offset(x - r * 0.4f, y + r * 0.4f),
                            strokeWidth = 1.6.dp.toPx(),
                            alpha = alpha,
                        )
                    }
                }
                x += spacing
                col++
            }
            y += spacing
            row++
        }
    }
}
