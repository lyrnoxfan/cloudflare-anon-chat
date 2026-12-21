package com.lyrnox.qingliao.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lyrnox.qingliao.BuildConfig
import com.lyrnox.qingliao.data.model.Conversation
import com.lyrnox.qingliao.data.model.ConversationKind
import com.lyrnox.qingliao.feature.contacts.InitialAvatar
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun NicknameDialog(
    input: String,
    error: String?,
    saving: Boolean,
    onInput: (String) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("修改昵称") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Text(
                    "昵称会作为你在房间里的显示名，长度 1–32 个字符，可以重名。",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 19.sp,
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = input,
                    onValueChange = onInput,
                    singleLine = true,
                    enabled = !saving,
                    label = { Text("昵称") },
                    isError = error != null,
                    supportingText = error?.let { { Text(it) } },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().testTag("settings_nickname_input"),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = onSave,
                enabled = !saving,
                modifier = Modifier.testTag("settings_nickname_save"),
            ) { Text(if (saving) "保存中…" else "保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !saving) { Text("取消") }
        },
    )
}

@Composable
internal fun ThemeDialog(
    current: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val options = listOf(0 to "跟随系统", 1 to "浅色", 2 to "深色")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("外观主题") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Text(
                    "主题立即生效并保存在本机，杀进程后保留。",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
                options.forEach { (mode, label) ->
                    ThemeOptionRow(
                        label = label,
                        selected = current == mode,
                        onClick = { onSelect(mode) },
                        modifier = Modifier.testTag("theme_option_$mode"),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

@Composable
private fun ThemeOptionRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            fontSize = 15.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) colors.primary else colors.onSurface,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Text("✓", fontSize = 16.sp, color = colors.primary, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
internal fun ArchivedDialog(
    archived: List<Conversation>,
    onOpen: (String) -> Unit,
    onRestore: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    // 大厅不支持归档/恢复等操作，防御性过滤。
    val list = archived.filter { it.kind != ConversationKind.LOBBY }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("归档会话") },
        text = {
            if (list.isEmpty()) {
                Text(
                    "暂无归档会话",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 14.sp,
                    modifier = Modifier.testTag("archived_empty"),
                )
            } else {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                ) {
                    list.forEach { conv ->
                        ArchivedRow(
                            conv = conv,
                            onOpen = { onOpen(conv.roomId) },
                            onRestore = { onRestore(conv.roomId) },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

@Composable
private fun ArchivedRow(
    conv: Conversation,
    onOpen: () -> Unit,
    onRestore: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth()
            .testTag("archived_row_${conv.roomId}")
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).clickable(onClick = onOpen).padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            InitialAvatar(conv.name.ifBlank { conv.roomId }, 40.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    conv.name.ifBlank { conv.roomId },
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val sub = buildString {
                    val preview = conv.preview.trim()
                    if (preview.isNotEmpty()) append(preview)
                    val ts = conv.lastMessageAt
                    if (ts > 0L) {
                        if (isNotEmpty()) append(" · ")
                        append(SimpleDateFormat("MM/dd HH:mm", Locale.US).format(Date(ts)))
                    }
                    if (isEmpty()) append("房号 ${conv.roomId}")
                }
                Text(
                    sub,
                    fontSize = 12.sp,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        TextButton(
            onClick = onRestore,
            modifier = Modifier.heightIn(min = 48.dp).testTag("archived_restore_${conv.roomId}"),
        ) { Text("恢复") }
    }
}

@Composable
internal fun ConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    busy: Boolean = false,
    danger: Boolean = false,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(title) },
        text = { Text(message, lineHeight = 21.sp) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                enabled = !busy,
                modifier = Modifier.testTag("confirm_action"),
            ) {
                Text(
                    confirmLabel,
                    color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") }
        },
    )
}

@Composable
internal fun PrivacyDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("隐私说明") },
        text = {
            Column(
                Modifier.fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
                    .testTag("privacy_content"),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                PrivacySection(
                    "匿名不等于加密",
                    "轻聊不提供端到端加密。你发送的文字、图片、语音、视频和文件会保存在服务器上，服务端可以读取与处理。请勿在聊天中发送密码、验证码等敏感信息。",
                )
                PrivacySection(
                    "匿名会话",
                    "昵称不是账号，可以重名。登录凭据是一枚有效期为 7 天的匿名会话 cookie，仅保存在应用私有存储中；退出或过期后需要重新输入昵称，不会自动登录。",
                )
                PrivacySection(
                    "好友与房间",
                    "好友通讯录只保存在本机，不是服务端好友关系，也没有好友申请或在线状态。删除好友只移除本机记录，不会删除或关闭服务器上的房间与消息，对方不受影响。",
                )
                PrivacySection(
                    "本机数据",
                    "会话、好友、消息缓存、草稿与待发送消息只保存在应用私有目录，不写入系统备份（allowBackup=false），也不跨设备同步。卸载应用或清除应用数据会删除这些本地内容。",
                )
                PrivacySection(
                    "权限与后台",
                    "应用仅使用网络、网络状态与麦克风权限；麦克风只在你主动录音时请求。不做后台常驻收消息，也不使用系统推送。",
                )
                PrivacySection(
                    "清理与切换身份",
                    "「清理本地房间」只移除私人房间的本机记录，保留好友通讯录与公共大厅；「清除图片与媒体缓存」不影响会话、好友、草稿与待发送消息。切换身份会清除本机登录凭据与敏感缓存，重启后不会自动登录。",
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("知道了") } },
    )
}

@Composable
private fun PrivacySection(title: String, body: String) {
    Column(Modifier.fillMaxWidth()) {
        Text(
            title,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(2.dp))
        Text(body, fontSize = 13.sp, lineHeight = 19.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun AboutDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("关于轻聊") },
        text = {
            Text(
                "轻聊 Android ${BuildConfig.VERSION_NAME}\n\n" +
                    "匿名聊天 · 好友通讯录。\n" +
                    "好友码以 QLF1. 开头，包含房间口令，请只分享给信任的人。\n\n" +
                    "匿名不等于端到端加密，服务端会保存聊天内容与媒体。",
                lineHeight = 21.sp,
            )
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("好的") } },
    )
}
