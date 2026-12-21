package com.lyrnox.qingliao.feature.contacts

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lyrnox.qingliao.QingliaoApplication
import com.lyrnox.qingliao.data.model.Friend
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 联系人 Tab：好友通讯录（搜索、备注、置顶、免打扰、删除）+ 添加好友 + 我的 QLF1 好友码。
 * 只通过 ContactsViewModel 的 Intent 改数据；跨栏导航通过 onOpenConversation 上抛。
 */
@Composable
fun ContactsPane(onOpenConversation: (String) -> Unit) {
    val context = LocalContext.current
    val container = (context.applicationContext as QingliaoApplication).container
    val vm: ContactsViewModel = viewModel(factory = ContactsViewModel.factory(container.chatRepository))
    val state by vm.uiState.collectAsState()

    LaunchedEffect(vm) {
        vm.effects.collect { effect ->
            when (effect) {
                is ContactsEffect.Toast ->
                    android.widget.Toast.makeText(context, effect.text, android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    ContactsContent(
        state = state,
        onIntent = vm::onIntent,
        onOpenConversation = onOpenConversation,
    )
}

@Composable
private fun ContactsContent(
    state: ContactsUiState,
    onIntent: (ContactsIntent) -> Unit,
    onOpenConversation: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxSize().testTag("contacts_pane"),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = { onIntent(ContactsIntent.OpenAddFriend) },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("contacts_add_friend"),
            ) { Text("添加好友") }
            OutlinedButton(
                onClick = { onIntent(ContactsIntent.OpenMyCode) },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("contacts_my_code"),
            ) { Text("我的好友码") }
        }

        OutlinedTextField(
            value = state.query,
            onValueChange = { onIntent(ContactsIntent.QueryChange(it)) },
            label = { Text("搜索好友") },
            placeholder = { Text("搜索备注、昵称或房号") },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            trailingIcon = if (state.query.isNotEmpty()) {
                {
                    IconButton(onClick = { onIntent(ContactsIntent.ClearQuery) }) {
                        Text(
                            "✕",
                            fontSize = 15.sp,
                            modifier = Modifier.semantics { contentDescription = "清除搜索" },
                        )
                    }
                }
            } else null,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp).testTag("contacts_search"),
        )

        Spacer(Modifier.height(6.dp))
        Text(
            text = if (state.query.isBlank()) {
                "好友 · ${state.totalCount}"
            } else {
                "好友 · ${state.totalCount} · 匹配 ${state.friends.size}"
            },
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp),
        )

        state.error?.let { message ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = colors.errorContainer,
                contentColor = colors.onErrorContainer,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp).testTag("contacts_error"),
            ) {
                Row(
                    Modifier.padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(message, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = { onIntent(ContactsIntent.RetryLoad) }) { Text("重试") }
                }
            }
        }

        when {
            state.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                    Spacer(Modifier.height(10.dp))
                    Text("加载中…", color = colors.onSurfaceVariant, fontSize = 13.sp)
                }
            }

            state.isEmpty && state.error == null -> ContactsEmptyState(
                emoji = "👥",
                title = "还没有好友",
                subtitle = "把好友码发给对方，或粘贴对方的好友码添加",
                actionLabel = "添加好友",
                onAction = { onIntent(ContactsIntent.OpenAddFriend) },
            )

            state.noSearchResults -> ContactsEmptyState(
                emoji = "🔍",
                title = "没有找到好友",
                subtitle = "换个关键词试试",
                actionLabel = "清除搜索",
                onAction = { onIntent(ContactsIntent.ClearQuery) },
            )

            else -> LazyColumn(
                Modifier.fillMaxSize().testTag("contacts_list"),
                contentPadding = PaddingValues(top = 2.dp, bottom = 16.dp),
            ) {
                items(state.friends, key = { it.roomId }) { friend ->
                    FriendRow(
                        friend = friend,
                        onClick = { onOpenConversation(friend.roomId) },
                        onMore = { onIntent(ContactsIntent.OpenActions(friend.roomId)) },
                    )
                }
            }
        }
    }

    if (state.showMyCode) {
        MyFriendCodeDialog(
            state = state.friendCode,
            onRetry = { onIntent(ContactsIntent.RetryMyCode) },
            onDismiss = { onIntent(ContactsIntent.DismissMyCode) },
        )
    }

    if (state.showAddFriend) {
        AddFriendDialog(
            busy = state.addFriendBusy,
            error = state.addFriendError,
            onAdd = { onIntent(ContactsIntent.AddFriend(it)) },
            onDismiss = { onIntent(ContactsIntent.DismissAddFriend) },
        )
    }

    state.noteEditor?.let { editor ->
        FriendNoteDialog(
            editor = editor,
            saving = state.noteSaving,
            onSave = { onIntent(ContactsIntent.SaveNote(editor.roomId, it)) },
            onDismiss = { onIntent(ContactsIntent.DismissNote) },
        )
    }

    state.actionFriend?.let { friend ->
        FriendActionsDialog(
            friend = friend,
            onSetNote = { onIntent(ContactsIntent.RequestNote(friend.roomId)) },
            onTogglePinned = { onIntent(ContactsIntent.TogglePinned(friend.roomId)) },
            onToggleMuted = { onIntent(ContactsIntent.ToggleMuted(friend.roomId)) },
            onDelete = { onIntent(ContactsIntent.RequestDelete(friend.roomId)) },
            onDismiss = { onIntent(ContactsIntent.DismissActions) },
        )
    }

    state.pendingDelete?.let { friend ->
        DeleteFriendConfirmDialog(
            friend = friend,
            onConfirm = { onIntent(ContactsIntent.ConfirmDelete(friend.roomId)) },
            onDismiss = { onIntent(ContactsIntent.DismissDelete) },
        )
    }
}

@Composable
private fun FriendRow(
    friend: Friend,
    onClick: () -> Unit,
    onMore: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val conv = friend.conversation
    Row(
        Modifier.fillMaxWidth()
            .testTag("friend_row_${friend.roomId}")
            .clickable(onClick = onClick)
            .padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        InitialAvatar(name = friend.displayName, size = 46.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    friend.displayName,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (conv?.pinned == true) {
                    Spacer(Modifier.width(6.dp))
                    TagChip("置顶")
                }
                if (conv?.muted == true) {
                    Spacer(Modifier.width(4.dp))
                    TagChip("免打扰")
                }
            }
            val subtitle = buildString {
                if (friend.note.isNotBlank() && friend.name.isNotBlank() && friend.name != friend.note) {
                    append(friend.name)
                }
                val preview = conv?.preview?.trim().orEmpty()
                if (preview.isNotEmpty()) {
                    if (isNotEmpty()) append(" · ")
                    append(preview)
                }
                if (isEmpty()) append("房号 ${friend.roomId}")
            }
            Text(
                subtitle,
                fontSize = 12.sp,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            val ts = conv?.lastMessageAt ?: 0L
            if (ts > 0L) {
                Text(formatFriendTime(ts), fontSize = 11.sp, color = colors.onSurfaceVariant)
            }
            val unread = conv?.unreadCount ?: 0
            if (unread > 0) {
                Spacer(Modifier.height(4.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = colors.primary,
                    contentColor = colors.onPrimary,
                ) {
                    Text(
                        if (unread > 99) "99+" else unread.toString(),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }
        Spacer(Modifier.width(4.dp))
        IconButton(
            onClick = onMore,
            modifier = Modifier.size(48.dp).testTag("friend_more_${friend.roomId}"),
        ) {
            Text("⋯", fontSize = 20.sp, modifier = Modifier.semantics { contentDescription = "好友操作" })
        }
    }
    HorizontalDivider(
        color = colors.outlineVariant.copy(alpha = 0.35f),
        modifier = Modifier.padding(start = 72.dp),
    )
}

@Composable
internal fun TagChip(text: String) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Text(
            text,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
        )
    }
}

@Composable
internal fun InitialAvatar(name: String, size: Dp = 44.dp) {
    val colors = MaterialTheme.colorScheme
    val trimmed = name.trim()
    val initial = if (trimmed.isEmpty()) {
        "?"
    } else {
        String(Character.toChars(trimmed.codePointAt(0))).uppercase(Locale.getDefault())
    }
    val palette = listOf(
        colors.primaryContainer to colors.onPrimaryContainer,
        colors.secondaryContainer to colors.onSecondaryContainer,
        colors.tertiaryContainer to colors.onTertiaryContainer,
    )
    val (bg, fg) = palette[Math.floorMod(name.hashCode(), palette.size)]
    Box(
        Modifier.size(size).clip(CircleShape).background(bg),
        contentAlignment = Alignment.Center,
    ) {
        Text(initial, color = fg, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.38f).sp)
    }
}

@Composable
private fun ContactsEmptyState(
    emoji: String,
    title: String,
    subtitle: String,
    actionLabel: String,
    onAction: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier.size(84.dp).background(colors.primaryContainer.copy(alpha = 0.7f), CircleShape),
            contentAlignment = Alignment.Center,
        ) { Text(emoji, fontSize = 34.sp) }
        Spacer(Modifier.height(16.dp))
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text(
            subtitle,
            fontSize = 13.sp,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
            lineHeight = 19.sp,
        )
        Spacer(Modifier.height(14.dp))
        Button(
            onClick = onAction,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.heightIn(min = 48.dp),
        ) { Text(actionLabel) }
    }
}

private fun formatFriendTime(ts: Long): String {
    if (ts <= 0L) return ""
    val now = System.currentTimeMillis()
    val d = Date(ts)
    val dayFmt = SimpleDateFormat("yyyyMMdd", Locale.US)
    if (dayFmt.format(d) == dayFmt.format(Date(now))) return SimpleDateFormat("HH:mm", Locale.US).format(d)
    val diff = now - ts
    if (diff in 0 until 2 * 86_400_000L) return "昨天"
    if (diff in 0 until 7 * 86_400_000L) return SimpleDateFormat("E", Locale.CHINA).format(d)
    return SimpleDateFormat("yyyy/MM/dd", Locale.US).format(d)
}
