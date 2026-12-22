package com.lyrnox.qingliao.feature.home

import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lyrnox.qingliao.Conversation
import com.lyrnox.qingliao.MainViewModel
import com.lyrnox.qingliao.core.ui.Avatar

/**
 * 会话 Tab 的纯无状态内容：搜索框、筛选 Chips、会话列表与空态。
 * 可直接传入构造好的 [HomeUiState] 做 Compose UI 测试。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatsPaneContent(
    state: HomeUiState,
    onEvent: (HomeEvent) -> Unit,
    onOpenConversation: (String) -> Unit,
    modifier: Modifier = Modifier,
    selectedRoomId: String? = null,
    onCreateRoom: (() -> Unit)? = null,
    onJoinRoom: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    var menuFor by remember { mutableStateOf<Conversation?>(null) }

    Column(modifier.fillMaxSize()) {
        if (state.error != null) {
            HomeBanner(
                text = state.error,
                isError = true,
                actionLabel = "重试",
                onAction = { onEvent(HomeEvent.Refresh) },
            )
        }
        if (state.offline) {
            HomeBanner(text = "当前无网络，显示本地内容")
        }
        HomeSearchField(
            value = state.query,
            onValueChange = { onEvent(HomeEvent.QueryChanged(it)) },
            placeholder = "搜索会话、消息或好友",
        )
        HomeFilterRow(
            selected = state.filter,
            onSelect = { onEvent(HomeEvent.FilterChanged(it)) },
        )
        Spacer(Modifier.height(4.dp))
        when {
            state.loading && state.conversations.isEmpty() -> {
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                    Spacer(Modifier.height(12.dp))
                    Text("加载中…", fontSize = 13.sp, color = colors.onSurfaceVariant)
                }
            }
            state.visibleConversations.isEmpty() -> {
                if (state.hasActiveFilter) {
                    HomeEmptyState(
                        icon = QIconType.SEARCH,
                        title = "没有找到会话",
                        subtitle = "换个关键词，或清除当前筛选条件再试试。",
                        actionLabel = "清除筛选",
                        onAction = { onEvent(HomeEvent.ClearFilters) },
                    )
                } else {
                    HomeEmptyState(
                        icon = QIconType.CHATS,
                        title = "还没有会话",
                        subtitle = "在联系人里添加好友，或新建一个房间开始聊天。",
                        actionLabel = if (onCreateRoom != null) "新建房间" else null,
                        onAction = onCreateRoom,
                    )
                }
            }
            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 2.dp, bottom = 96.dp),
                ) {
                    items(state.visibleConversations, key = { it.roomId }) { conversation ->
                        ConversationRowItem(
                            conversation = conversation,
                            selected = conversation.roomId == selectedRoomId,
                            onClick = { onOpenConversation(conversation.roomId) },
                            // 公共大厅不支持置顶/免打扰/归档/已读/删除/口令等会话操作，不弹出菜单。
                            onLongClick = if (conversation.kind == "lobby") null else {
                                { menuFor = conversation }
                            },
                        )
                    }
                }
            }
        }
    }

    menuFor?.let { conversation ->
        ConversationMenuDialog(
            conversation = conversation,
            onEvent = onEvent,
            onDismiss = { menuFor = null },
            onCopyPassword = if (conversation.password.isNotBlank()) {
                {
                    clipboard.setText(AnnotatedString(conversation.password))
                    Toast.makeText(context, "房间口令已复制", Toast.LENGTH_SHORT).show()
                    menuFor = null
                }
            } else null,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ConversationRowItem(
    conversation: Conversation,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val background = when {
        selected -> colors.primaryContainer.copy(alpha = 0.48f)
        conversation.pinned -> colors.surfaceContainerLow
        else -> Color.Transparent
    }
    val hasUnread = conversation.unread > 0 && !conversation.muted
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(background)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            Avatar(conversation.name, 52.dp)
            if (conversation.kind == "room" || conversation.kind == "lobby") {
                Surface(
                    shape = CircleShape,
                    color = colors.primary,
                    modifier = Modifier
                        .size(20.dp)
                        .align(Alignment.BottomEnd)
                        .clearAndSetSemantics {},
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            if (conversation.kind == "lobby") "厅" else "房",
                            color = colors.onPrimary,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (conversation.pinned) {
                    QIcon(QIconType.PIN, size = 12.dp, tint = colors.primary)
                    Spacer(Modifier.width(3.dp))
                }
                Text(
                    text = conversation.name,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (conversation.muted) {
                    Spacer(Modifier.width(4.dp))
                    QIcon(QIconType.MUTE, size = 13.dp, tint = colors.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = conversationPreview(conversation),
                fontSize = 13.sp,
                color = if (hasUnread) colors.onSurface else colors.onSurfaceVariant,
                fontWeight = if (hasUnread) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = homeConversationTime(conversation.time),
                fontSize = 11.sp,
                color = if (hasUnread) colors.primary else colors.onSurfaceVariant,
                fontWeight = if (hasUnread) FontWeight.SemiBold else FontWeight.Normal,
            )
            if (conversation.unread > 0) {
                Spacer(Modifier.height(4.dp))
                HomeUnreadBadge(conversation.unread, muted = conversation.muted)
            }
        }
    }
}

internal fun conversationPreview(c: Conversation): String {
    if (c.preview.isNotBlank()) return c.preview
    return when (c.kind) {
        "lobby" -> "公开大厅 · 所有在线的人"
        "friend" -> "打个招呼吧"
        else -> "暂无消息"
    }
}

@Composable
fun ConversationMenuDialog(
    conversation: Conversation,
    onEvent: (HomeEvent) -> Unit,
    onDismiss: () -> Unit,
    onCopyPassword: (() -> Unit)? = null,
) {
    // 公共大厅仅支持进入聊天，其余会话菜单项均为不支持操作，整体隐藏。
    if (conversation.kind == "lobby") return
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                conversation.name,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(Modifier.fillMaxWidth()) {
                MenuActionRow(
                    label = if (conversation.pinned) "取消置顶" else "置顶会话",
                    icon = QIconType.PIN,
                ) { onEvent(HomeEvent.SetPinned(conversation.roomId, !conversation.pinned)); onDismiss() }
                MenuActionRow(
                    label = if (conversation.muted) "取消免打扰" else "消息免打扰",
                    icon = QIconType.MUTE,
                ) { onEvent(HomeEvent.SetMuted(conversation.roomId, !conversation.muted)); onDismiss() }
                if (onCopyPassword != null) {
                    MenuActionRow(label = "复制房间口令", icon = QIconType.LOCK) { onCopyPassword() }
                }
                if (conversation.unread > 0) {
                    MenuActionRow(label = "标为已读", icon = QIconType.CHECK) {
                        onEvent(HomeEvent.MarkRead(conversation.roomId)); onDismiss()
                    }
                } else {
                    MenuActionRow(label = "标为未读", icon = QIconType.CHECK) {
                        onEvent(HomeEvent.MarkUnread(conversation.roomId)); onDismiss()
                    }
                }
                MenuActionRow(
                    label = if (conversation.archived) "取消归档" else "归档会话",
                    icon = QIconType.ARCHIVE,
                ) { onEvent(HomeEvent.SetArchived(conversation.roomId, !conversation.archived)); onDismiss() }
                MenuDivider()
                MenuActionRow(
                    label = "删除会话",
                    icon = QIconType.DELETE,
                    danger = true,
                ) { onEvent(HomeEvent.RemoveConversation(conversation.roomId)); onDismiss() }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
    )
}

/**
 * 契约入口：会话列表 Pane（T7）。
 * 过渡期通过 [MainViewModel] 适配；T4/T7 落地后可替换为 ChatRepository 驱动。
 */
@Composable
fun ChatsPane(onOpenConversation: (String) -> Unit) {
    val mainViewModel: MainViewModel = viewModel()
    ChatsPane(onOpenConversation = onOpenConversation, mainViewModel = mainViewModel)
}

@Composable
fun ChatsPane(
    onOpenConversation: (String) -> Unit,
    mainViewModel: MainViewModel,
) {
    val homeViewModel = rememberHomeViewModel(mainViewModel)
    val state by homeViewModel.state.collectAsState()
    var dialog by remember { mutableStateOf<HomeDialog?>(null) }

    ChatsPaneContent(
        state = state,
        onEvent = homeViewModel::onEvent,
        onOpenConversation = onOpenConversation,
        selectedRoomId = null,
        onCreateRoom = { dialog = HomeDialog.CreateRoom },
        onJoinRoom = { dialog = HomeDialog.JoinRoom },
    )
    HomeDialogHost(
        dialog = dialog,
        onDismiss = { dialog = null },
        onOpenConversation = onOpenConversation,
        submitCreateRoom = homeViewModel::createRoom,
        submitJoinRoom = homeViewModel::joinRoom,
        submitAddFriend = homeViewModel::addFriend,
        loadMyFriendCode = homeViewModel::myFriendCode,
    )
}
