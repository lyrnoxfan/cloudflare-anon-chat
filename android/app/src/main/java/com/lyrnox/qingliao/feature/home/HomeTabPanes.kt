package com.lyrnox.qingliao.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lyrnox.qingliao.BuildConfig
import com.lyrnox.qingliao.Conversation
import com.lyrnox.qingliao.core.ui.Avatar
import com.lyrnox.qingliao.core.ui.PrimaryButton
import com.lyrnox.qingliao.core.ui.SecondaryButton

/** 联系人 Tab：好友搜索、添加好友、我的好友码与空态。T9 落地后可整体替换为 ContactsPane。 */
@Composable
fun ContactsTabContent(
    state: HomeUiState,
    onEvent: (HomeEvent) -> Unit,
    onOpenConversation: (String) -> Unit,
    modifier: Modifier = Modifier,
    selectedRoomId: String? = null,
    onAddFriend: (() -> Unit)? = null,
    onMyCode: (() -> Unit)? = null,
    onEditNote: ((Conversation) -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    var query by remember { mutableStateOf("") }
    var menuFor by remember { mutableStateOf<Conversation?>(null) }
    val q = query.trim().lowercase()
    val friends = state.friends.filter { f ->
        q.isEmpty() || f.name.lowercase().contains(q) || f.preview.lowercase().contains(q)
    }

    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (onAddFriend != null) {
                PrimaryButton(
                    text = "添加好友",
                    onClick = onAddFriend,
                    modifier = Modifier.weight(1f),
                )
            }
            if (onMyCode != null) {
                SecondaryButton(
                    text = "我的好友码",
                    onClick = onMyCode,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        if (state.friends.isNotEmpty() || query.isNotBlank()) {
            HomeSearchField(
                value = query,
                onValueChange = { query = it.take(80) },
                placeholder = "搜索好友",
            )
            Text(
                text = "好友 · ${state.friends.size}",
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp),
            )
        }
        if (friends.isEmpty()) {
            if (q.isNotEmpty()) {
                HomeEmptyState(
                    icon = QIconType.SEARCH,
                    title = "没有找到好友",
                    subtitle = "换个关键词试试。",
                    actionLabel = "清除搜索",
                    onAction = { query = "" },
                )
            } else {
                HomeEmptyState(
                    icon = QIconType.CONTACTS,
                    title = "还没有好友",
                    subtitle = "把好友码发给对方，或粘贴对方的好友码添加。",
                    actionLabel = if (onAddFriend != null) "添加好友" else null,
                    onAction = onAddFriend,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 96.dp),
            ) {
                items(friends, key = { it.roomId }) { friend ->
                    ConversationRowItem(
                        conversation = friend,
                        selected = friend.roomId == selectedRoomId,
                        onClick = { onOpenConversation(friend.roomId) },
                        onLongClick = { menuFor = friend },
                    )
                }
            }
        }
    }

    menuFor?.let { friend ->
        AlertDialog(
            onDismissRequest = { menuFor = null },
            title = {
                Text(friend.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
            },
            text = {
                Column(Modifier.fillMaxWidth()) {
                    if (onEditNote != null) {
                        MenuActionRow(label = "设置备注", icon = QIconType.PROFILE) {
                            onEditNote(friend)
                            menuFor = null
                        }
                    }
                    MenuActionRow(
                        label = if (friend.pinned) "取消置顶" else "置顶好友",
                        icon = QIconType.PIN,
                    ) { onEvent(HomeEvent.SetPinned(friend.roomId, !friend.pinned)); menuFor = null }
                    MenuActionRow(
                        label = if (friend.muted) "取消免打扰" else "免打扰",
                        icon = QIconType.MUTE,
                    ) { onEvent(HomeEvent.SetMuted(friend.roomId, !friend.muted)); menuFor = null }
                    MenuDivider()
                    MenuActionRow(label = "删除好友", icon = QIconType.DELETE, danger = true) {
                        onEvent(HomeEvent.RemoveFriend(friend.roomId))
                        menuFor = null
                    }
                }
            },
            confirmButton = { TextButton(onClick = { menuFor = null }) { Text("关闭") } },
        )
    }
}

private fun themeLabel(mode: Int): String = when (mode) {
    1 -> "浅色"
    2 -> "深色"
    else -> "跟随系统"
}

/** 我的 Tab：资料卡、统计与设置入口。T10 落地后可整体替换为 SettingsPane。 */
@Composable
fun SettingsTabContent(
    state: HomeUiState,
    onEvent: (HomeEvent) -> Unit,
    modifier: Modifier = Modifier,
    onEditNickname: (() -> Unit)? = null,
    onMyCode: (() -> Unit)? = null,
    onOpenArchived: (() -> Unit)? = null,
    onChooseTheme: (() -> Unit)? = null,
    onSignOut: (() -> Unit)? = null,
    onAbout: (() -> Unit)? = null,
    onClearLocalRooms: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val idText = "ID #" + state.identity.take(8).ifEmpty { "--------" }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = Color.Transparent,
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(colors.primaryContainer, colors.surface)))
                    .padding(vertical = 14.dp, horizontal = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Avatar(state.nickname.ifBlank { "我" }, 60.dp)
                Spacer(Modifier.height(6.dp))
                Text(
                    state.nickname.ifBlank { "未设置昵称" },
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.onSurface,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "$idText  ·  点击复制",
                    fontSize = 12.sp,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            clipboard.setText(AnnotatedString(idText))
                            android.widget.Toast.makeText(context, "已复制 ID", android.widget.Toast.LENGTH_SHORT).show()
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatCell("好友", state.friends.size.toString(), Modifier.weight(1f))
            StatCell("未读", state.unreadTotal.toString(), Modifier.weight(1f))
            StatCell("归档", state.archivedCount.toString(), Modifier.weight(1f))
        }
        Spacer(Modifier.height(10.dp))
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = colors.surface,
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
                if (onEditNickname != null) {
                    SettingsRow(QIconType.PROFILE, "修改昵称", onClick = onEditNickname)
                }
                if (onMyCode != null) {
                    SettingsRow(QIconType.LOCK, "我的好友码", onClick = onMyCode)
                }
                if (onOpenArchived != null) {
                    SettingsRow(
                        QIconType.ARCHIVE,
                        "归档会话",
                        trailing = if (state.archivedCount > 0) state.archivedCount.toString() else null,
                        onClick = onOpenArchived,
                    )
                }
                SettingsRow(QIconType.CHECK, "全部标为已读") { onEvent(HomeEvent.MarkAllRead) }
                SettingsRow(QIconType.CLOSE, "清理图片缓存") { onEvent(HomeEvent.ClearMediaCache) }
                if (onClearLocalRooms != null) {
                    SettingsRow(QIconType.DELETE, "清理本地房间", onClick = onClearLocalRooms)
                }
                if (onChooseTheme != null) {
                    SettingsRow(QIconType.ROOM, "外观 · ${themeLabel(state.themeMode)}", onClick = onChooseTheme)
                }
                if (onSignOut != null) {
                    SettingsRow(QIconType.BACK, "切换身份", onClick = onSignOut)
                }
                if (onAbout != null) {
                    SettingsRow(
                        QIconType.MORE,
                        "关于轻聊 ${BuildConfig.VERSION_NAME}",
                        showDivider = false,
                        onClick = onAbout,
                    )
                }
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun StatCell(label: String, value: String, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(colors.surface)
            .padding(vertical = 8.dp),
    ) {
        Text(value, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = colors.primary)
        Spacer(Modifier.height(2.dp))
        Text(label, fontSize = 11.sp, color = colors.onSurfaceVariant)
    }
}

@Composable
private fun SettingsRow(
    icon: QIconType,
    label: String,
    trailing: String? = null,
    showDivider: Boolean = true,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp, horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(colors.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            QIcon(icon, size = 17.dp, tint = colors.onSecondaryContainer)
        }
        Spacer(Modifier.width(12.dp))
        Text(label, fontSize = 15.sp, color = colors.onSurface, modifier = Modifier.weight(1f))
        if (trailing != null) {
            Text(trailing, fontSize = 13.sp, color = colors.onSurfaceVariant)
            Spacer(Modifier.width(6.dp))
        }
        Text("›", fontSize = 20.sp, color = colors.onSurfaceVariant)
    }
    if (showDivider) {
        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 8.dp),
            color = colors.outlineVariant.copy(alpha = 0.45f),
        )
    }
}
