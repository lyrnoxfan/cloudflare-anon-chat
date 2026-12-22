package com.lyrnox.qingliao.feature.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private data class MenuActionItem(
    val label: String,
    val icon: ImageVector,
    val danger: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * 长按消息后的 Telegram 式操作面板。
 *
 * 动作按消息状态动态生成：
 * - 仅本人已确认且未删除消息出现“删除消息”；他人消息没有删除入口。
 * - 失败/待发 Outbox 才出现“重试发送 / 取消发送”。
 * - 附件消息才出现“查看/播放 / 保存到本地”。
 * - 含 http(s) 链接才出现“打开链接 / 复制链接”。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatMessageActionSheet(
    message: ChatUiMessage,
    palette: ChatPalette,
    onDismiss: () -> Unit,
    onCopyText: (String) -> Unit,
    onCopyLink: (String) -> Unit,
    onOpenLink: (String) -> Unit,
    onOpenMedia: (ChatUiMessage) -> Unit,
    onSaveMedia: (ChatUiMessage) -> Unit,
    onRetrySend: (ChatUiMessage) -> Unit,
    onCancelOutbox: (ChatUiMessage) -> Unit,
    onDeleteMessage: (ChatUiMessage) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val link = if (!message.deleted) findFirstUrl(message.text) else null
    val copyText = message.copyableText
    val canOpenMedia = message.isAttachment && !message.isOutbox
    val canSaveMedia = message.isAttachment
    val canRetry = message.canRetry
    val canCancel = message.canCancelOutbox
    val canDelete = message.canDelete

    val quickActions = buildList {
        if (copyText != null) add(MenuActionItem("复制", ChatIcons.Copy) { onCopyText(copyText) })
        if (link != null) add(MenuActionItem("复制链接", ChatIcons.Link) { onCopyLink(link) })
        if (canOpenMedia) add(MenuActionItem("查看", ChatIcons.OpenExternal) { onOpenMedia(message) })
        if (canSaveMedia) add(MenuActionItem("保存", ChatIcons.Save) { onSaveMedia(message) })
        if (canRetry) add(MenuActionItem("重试", ChatIcons.Retry) { onRetrySend(message) })
        if (canCancel) add(MenuActionItem("取消发送", ChatIcons.Close) { onCancelOutbox(message) })
        if (canDelete) add(MenuActionItem("删除", ChatIcons.Delete, danger = true) { onDeleteMessage(message) })
    }

    val rows = buildList {
        if (copyText != null) add(MenuActionItem("复制文字", ChatIcons.Copy) { onCopyText(copyText) })
        if (link != null) {
            add(MenuActionItem("打开链接", ChatIcons.OpenExternal) { onOpenLink(link) })
            add(MenuActionItem("复制链接", ChatIcons.Link) { onCopyLink(link) })
        }
        if (canOpenMedia) {
            val label = when (message.kind) {
                "audio" -> "播放语音"
                "image" -> "查看图片"
                "video" -> "播放视频"
                else -> "查看文件"
            }
            add(MenuActionItem(label, ChatIcons.OpenExternal) { onOpenMedia(message) })
        }
        if (canSaveMedia) add(MenuActionItem("保存到本地", ChatIcons.Save) { onSaveMedia(message) })
        if (canRetry) add(MenuActionItem("重试发送", ChatIcons.Retry) { onRetrySend(message) })
        if (canCancel) add(MenuActionItem("取消发送", ChatIcons.Close) { onCancelOutbox(message) })
        if (canDelete) add(MenuActionItem("删除消息", ChatIcons.Delete, danger = true) { onDeleteMessage(message) })
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.sheet,
        contentColor = palette.sheetContent,
        dragHandle = { BottomSheetDefaults.DragHandle(color = palette.sheetMuted.copy(alpha = 0.5f)) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                .navigationBarsPadding(),
        ) {
            // 消息预览
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = palette.incomingBubble,
                contentColor = palette.incomingText,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    val displayName = message.nickname.ifBlank { if (message.mine) "我" else "匿名" }
                    ChatAvatar(name = displayName, size = 32.dp, palette = palette)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = if (message.mine) "我" else displayName,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (message.mine) MaterialTheme.colorScheme.primary else palette.incomingMeta,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            val time = formatClock(message.createdAt)
                            if (time.isNotEmpty()) {
                                Text(
                                    text = time,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.incomingMeta,
                                    maxLines = 1,
                                )
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = chatMessagePreview(message),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.incomingText,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            if (quickActions.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    quickActions.forEach { action ->
                        Column(
                            modifier = Modifier
                                .width(72.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(
                                    onClickLabel = action.label,
                                    role = Role.Button,
                                ) {
                                    onDismiss()
                                    action.onClick()
                                }
                                .padding(vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(if (action.danger) palette.errorContainer else palette.incomingBubble),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    action.icon,
                                    contentDescription = null,
                                    tint = if (action.danger) palette.onErrorContainer else palette.sheetContent,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = action.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (action.danger) palette.errorDot else palette.sheetContent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = palette.divider)
            Spacer(Modifier.height(4.dp))

            if (rows.isEmpty()) {
                Text(
                    text = "这条消息没有可执行的操作",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.sheetMuted,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 14.dp),
                )
            } else {
                rows.forEach { row ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(
                                onClickLabel = row.label,
                                role = Role.Button,
                            ) {
                                onDismiss()
                                row.onClick()
                            }
                            .padding(horizontal = 8.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            row.icon,
                            contentDescription = null,
                            tint = if (row.danger) palette.errorDot else palette.sheetMuted,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(14.dp))
                        Text(
                            text = row.label,
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (row.danger) palette.errorDot else palette.sheetContent,
                        )
                    }
                }
            }
        }
    }
}

/** 成员列表底部面板；无成员信息时展示空态，已知在线人数时补充显示。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatMembersSheet(
    roomName: String,
    members: List<ChatUiMember>,
    onlineCount: Int,
    palette: ChatPalette,
    onDismiss: () -> Unit,
    currentUserId: String = "",
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.sheet,
        contentColor = palette.sheetContent,
        dragHandle = { BottomSheetDefaults.DragHandle(color = palette.sheetMuted.copy(alpha = 0.5f)) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                .navigationBarsPadding(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "成员",
                        style = MaterialTheme.typography.titleLarge,
                        color = palette.sheetContent,
                    )
                    if (roomName.isNotBlank()) {
                        Text(
                            text = roomName,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.sheetMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (onlineCount > 0) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.unreadPillBg,
                        contentColor = palette.unreadPillText,
                    ) {
                        Text(
                            text = "$onlineCount 人在线",
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }
            if (members.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier.size(60.dp).clip(CircleShape).background(palette.incomingBubble),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            ChatIcons.Members,
                            contentDescription = null,
                            tint = palette.sheetMuted,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "暂无成员信息",
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.sheetContent,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (onlineCount > 0) "当前 $onlineCount 人在线" else "等待成员列表更新",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.sheetMuted,
                    )
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                    itemsIndexed(
                        items = members,
                        key = { index, member -> "member:${member.id}:$index" },
                    ) { index, member ->
                        val name = member.nickname.ifBlank { "匿名" }
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ChatAvatar(name = name, size = 36.dp, palette = palette)
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = name,
                                style = MaterialTheme.typography.bodyLarge,
                                color = palette.sheetContent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (currentUserId.isNotBlank() && member.id == currentUserId) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = palette.incomingBubble,
                                    contentColor = palette.sheetMuted,
                                ) {
                                    Text(
                                        text = "我",
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        }
                        if (index < members.lastIndex) {
                            HorizontalDivider(color = palette.divider)
                        }
                    }
                }
            }
        }
    }
}
