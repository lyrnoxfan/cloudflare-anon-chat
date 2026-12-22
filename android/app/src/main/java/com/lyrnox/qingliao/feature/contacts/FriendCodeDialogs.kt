package com.lyrnox.qingliao.feature.contacts

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Button
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lyrnox.qingliao.data.model.Friend

/** 我的好友码（QLF1）：展示、复制、系统分享。加载/失败状态由 ViewModel 提供。 */
@Composable
fun MyFriendCodeDialog(
    state: FriendCodeUiState,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("我的好友码") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                when (state) {
                    FriendCodeUiState.Idle, FriendCodeUiState.Loading -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(vertical = 8.dp),
                    ) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.size(10.dp))
                        Text("正在生成…", color = colors.onSurfaceVariant, fontSize = 13.sp)
                    }

                    is FriendCodeUiState.Failed -> Column(Modifier.fillMaxWidth()) {
                        Text(state.message, color = colors.error, fontSize = 13.sp)
                        Spacer(Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = onRetry,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text("重试") }
                    }

                    is FriendCodeUiState.Ready -> Column(Modifier.fillMaxWidth()) {
                        Text(
                            "发给对方，让其在「联系人 → 添加好友」粘贴。好友码包含房间口令，只分享给你信任的人。",
                            fontSize = 13.sp,
                            color = colors.onSurfaceVariant,
                            lineHeight = 19.sp,
                        )
                        Spacer(Modifier.height(10.dp))
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = colors.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            SelectionContainer {
                                Text(
                                    state.code,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp,
                                    modifier = Modifier
                                        .heightIn(max = 180.dp)
                                        .verticalScroll(rememberScrollState())
                                        .padding(10.dp)
                                        .testTag("my_code_value"),
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = {
                                    copyFriendCode(context, state.code)
                                    android.widget.Toast
                                        .makeText(context, "已复制好友码", android.widget.Toast.LENGTH_SHORT).show()
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("my_code_copy"),
                            ) { Text("复制好友码") }
                            Spacer(Modifier.size(10.dp))
                            Button(
                                onClick = { shareFriendCode(context, state.code) },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("my_code_share"),
                            ) { Text("分享") }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

/** 添加好友：粘贴/输入整段文本（允许包含 QLF1. 片段），本地先校验再交给 Repository。 */
@Composable
internal fun AddFriendDialog(
    busy: Boolean,
    error: String?,
    onAdd: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var text by rememberSaveable { mutableStateOf("") }
    var localError by rememberSaveable { mutableStateOf<String?>(null) }
    val shownError = localError ?: error
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("添加好友") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Text(
                    "粘贴对方的好友码（QLF1. 开头），也支持整段消息里带好友码。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it; localError = null },
                    label = { Text("好友码") },
                    placeholder = { Text("QLF1.…") },
                    singleLine = false,
                    maxLines = 5,
                    enabled = !busy,
                    isError = shownError != null,
                    supportingText = shownError?.let { { Text(it) } },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().testTag("add_friend_input"),
                )
                TextButton(
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        val clip = cm?.primaryClip
                            ?.takeIf { it.itemCount > 0 }
                            ?.getItemAt(0)
                            ?.coerceToText(context)
                            ?.toString()
                            .orEmpty()
                            .trim()
                        if (clip.isNotEmpty()) {
                            text = clip
                            localError = null
                        } else {
                            localError = "剪贴板为空"
                        }
                    },
                    enabled = !busy,
                ) { Text("从剪贴板粘贴") }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val value = text.trim()
                    when {
                        value.isEmpty() -> localError = "请粘贴好友码"
                        !value.contains("QLF1.") -> localError = "好友码无效"
                        else -> {
                            localError = null
                            onAdd(value)
                        }
                    }
                },
                enabled = !busy,
                modifier = Modifier.testTag("add_friend_confirm"),
            ) { Text(if (busy) "添加中…" else "添加") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") }
        },
    )
}

/** 好友备注：仅本机保存，留空恢复显示原名。 */
@Composable
internal fun FriendNoteDialog(
    editor: NoteEditorState,
    saving: Boolean,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by rememberSaveable(editor.roomId) { mutableStateOf(editor.initialNote) }
    var localError by rememberSaveable(editor.roomId) { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("设置备注") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Text(
                    "备注仅保存在本机，用于显示「${editor.displayName}」。留空则恢复显示原名。",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 19.sp,
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it; localError = null },
                    label = { Text("备注名") },
                    singleLine = true,
                    enabled = !saving,
                    isError = localError != null,
                    supportingText = localError?.let { { Text(it) } },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().testTag("friend_note_input"),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val v = text.trim()
                    if (v.length > 64) localError = "备注最多 64 个字符" else onSave(v)
                },
                enabled = !saving,
                modifier = Modifier.testTag("friend_note_save"),
            ) { Text(if (saving) "保存中…" else "保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !saving) { Text("取消") }
        },
    )
}

/** 好友操作菜单：备注 / 置顶 / 免打扰 / 删除。 */
@Composable
internal fun FriendActionsDialog(
    friend: Friend,
    onSetNote: () -> Unit,
    onTogglePinned: () -> Unit,
    onToggleMuted: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val conv = friend.conversation
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(friend.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                ContactActionRow("设置备注", onClick = onSetNote)
                ContactActionRow(
                    if (conv?.pinned == true) "取消置顶" else "置顶",
                    onClick = onTogglePinned,
                )
                ContactActionRow(
                    if (conv?.muted == true) "取消免打扰" else "免打扰",
                    onClick = onToggleMuted,
                )
                ContactActionRow("删除好友", danger = true, onClick = onDelete)
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 删除好友二次确认：只删本机记录，不删服务端房间，不影响对方。 */
@Composable
internal fun DeleteFriendConfirmDialog(
    friend: Friend,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("删除好友") },
        text = {
            Text(
                "将「${friend.displayName}」从本机通讯录移除，并移除对应会话记录。" +
                    "不会删除服务器上的房间或消息，对方不受影响。",
                lineHeight = 21.sp,
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.testTag("friend_delete_confirm")) {
                Text("删除", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
internal fun ContactActionRow(
    label: String,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    Row(
        Modifier.fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = color, modifier = Modifier.weight(1f))
    }
}

private fun copyFriendCode(context: Context, code: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    cm?.setPrimaryClip(ClipData.newPlainText("轻聊好友码", code))
}

private fun shareFriendCode(context: Context, code: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, "加我轻聊好友，好友码：$code")
    }
    try {
        context.startActivity(Intent.createChooser(send, "分享好友码"))
    } catch (e: Exception) {
        android.widget.Toast.makeText(context, "没有可用的分享应用", android.widget.Toast.LENGTH_SHORT).show()
    }
}
