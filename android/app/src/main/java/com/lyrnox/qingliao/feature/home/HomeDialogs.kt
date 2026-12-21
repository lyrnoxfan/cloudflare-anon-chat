package com.lyrnox.qingliao.feature.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lyrnox.qingliao.MainViewModel
import java.security.SecureRandom

private val ROOM_ID_REGEX = Regex("^[A-Za-z0-9-]{1,80}$")

internal fun validateRoomId(raw: String): String? {
    val id = raw.trim()
    return when {
        id.isEmpty() -> "请填写房号"
        !ROOM_ID_REGEX.matches(id) -> "房号格式不正确"
        else -> null
    }
}

internal fun validateRoomName(raw: String): String? {
    val name = raw.trim()
    return when {
        name.isEmpty() -> "请填写房间名"
        name.length > 80 -> "房间名最多 80 个字符"
        else -> null
    }
}

internal fun validateNewPassword(raw: String): String? = when {
    raw.isEmpty() -> "请填写口令"
    raw.length < 8 -> "口令至少 8 个字符"
    raw.length > 128 -> "口令最多 128 个字符"
    else -> null
}

internal fun validateJoinPassword(raw: String): String? = when {
    raw.isEmpty() -> "请填写口令"
    raw.length < 8 -> "口令至少 8 个字符"
    raw.length > 128 -> "口令最多 128 个字符"
    else -> null
}

internal fun randomRoomPassword(length: Int = 16): String {
    val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
    val random = SecureRandom()
    return buildString(length) {
        repeat(length) { append(alphabet[random.nextInt(alphabet.length)]) }
    }
}

/** 首页覆盖层对话框类型（不新增顶级路由）。 */
sealed interface HomeDialog {
    data object CreateRoom : HomeDialog
    data object JoinRoom : HomeDialog
    data object AddFriend : HomeDialog
    data object MyFriendCode : HomeDialog
    data class FriendNote(val roomId: String, val current: String) : HomeDialog
}

@Composable
fun HomeDialogHost(
    dialog: HomeDialog?,
    onDismiss: () -> Unit,
    onOpenConversation: (String) -> Unit,
    submitCreateRoom: ((String, String, String, (String?, String?) -> Unit) -> Unit)? = null,
    submitJoinRoom: ((String, String, (String?, String?) -> Unit) -> Unit)? = null,
    submitAddFriend: ((String, (String?) -> Unit) -> Unit)? = null,
    loadMyFriendCode: ((onDone: (String?, String?) -> Unit) -> Unit)? = null,
    saveFriendNote: ((String, String, (String?) -> Unit) -> Unit)? = null,
) {
    when (dialog) {
        HomeDialog.CreateRoom -> if (submitCreateRoom != null) {
            CreateRoomDialog(
                onDismiss = onDismiss,
                onCreated = { roomId ->
                    if (roomId.isNotBlank()) onOpenConversation(roomId)
                    onDismiss()
                },
                submit = submitCreateRoom,
            )
        }
        HomeDialog.JoinRoom -> if (submitJoinRoom != null) {
            JoinRoomDialogContent(
                initialRoomId = "",
                onDismiss = onDismiss,
                onJoined = { roomId ->
                    if (roomId.isNotBlank()) onOpenConversation(roomId)
                    onDismiss()
                },
                submit = submitJoinRoom,
            )
        }
        HomeDialog.AddFriend -> if (submitAddFriend != null) {
            AddFriendDialogContent(onDismiss = onDismiss, onAdded = onDismiss, submit = submitAddFriend)
        }
        HomeDialog.MyFriendCode -> if (loadMyFriendCode != null) {
            MyFriendCodeDialogContent(onDismiss = onDismiss, load = loadMyFriendCode)
        }
        is HomeDialog.FriendNote -> if (saveFriendNote != null) {
            FriendNoteDialogContent(
                initialNote = dialog.current,
                onDismiss = onDismiss,
                onSave = { note -> saveFriendNote(dialog.roomId, note) { error -> if (error == null) onDismiss() } },
            )
        }
        null -> Unit
    }
}

@Composable
fun JoinRoomDialog(
    initialRoomId: String = "",
    onDismiss: () -> Unit,
    onJoined: (String) -> Unit,
) {
    val mainViewModel: MainViewModel = viewModel()
    JoinRoomDialogContent(
        initialRoomId = initialRoomId,
        onDismiss = onDismiss,
        onJoined = onJoined,
        submit = { roomId, password, onDone ->
            mainViewModel.joinRoom(roomId, password) { error ->
                onDone(if (error == null) roomId else null, error)
            }
        },
    )
}

@Composable
fun JoinRoomDialogContent(
    initialRoomId: String,
    onDismiss: () -> Unit,
    onJoined: (roomId: String) -> Unit,
    submit: (roomId: String, password: String, onDone: (roomId: String?, error: String?) -> Unit) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var roomId by remember(initialRoomId) { mutableStateOf(initialRoomId.trim()) }
    var password by remember { mutableStateOf("") }
    var roomError by remember { mutableStateOf<String?>(null) }
    var passwordError by remember { mutableStateOf<String?>(null) }
    var submitError by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun doJoin() {
        if (busy) return
        roomError = validateRoomId(roomId)
        passwordError = validateJoinPassword(password)
        submitError = null
        if (roomError != null || passwordError != null) return
        busy = true
        submit(roomId.trim(), password) { joinedRoomId, error ->
            busy = false
            if (error == null) onJoined(joinedRoomId ?: roomId.trim()) else submitError = error.ifBlank { "加入房间失败" }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("加入房间", fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Text(
                    "输入房号与口令，加入好友分享的房间。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = roomId,
                    onValueChange = { roomId = it.take(80); roomError = null; submitError = null },
                    label = { Text("房号") },
                    placeholder = { Text("例如：A1B2-C3D4") },
                    singleLine = true,
                    enabled = !busy,
                    isError = roomError != null,
                    supportingText = roomError?.let { { Text(it) } },
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.primary,
                        unfocusedBorderColor = colors.outlineVariant,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it.take(128); passwordError = null; submitError = null },
                    label = { Text("口令") },
                    singleLine = true,
                    enabled = !busy,
                    isError = passwordError != null,
                    supportingText = passwordError?.let { { Text(it) } },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { doJoin() }),
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.primary,
                        unfocusedBorderColor = colors.outlineVariant,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (submitError != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(submitError!!, color = colors.error, fontSize = 13.sp)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { doJoin() },
                enabled = !busy,
                shape = RoundedCornerShape(12.dp),
            ) {
                if (busy) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = colors.onPrimary)
                    Spacer(Modifier.width(8.dp))
                    Text("加入中…")
                } else {
                    Text("加入房间")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") }
        },
    )
}

@Composable
fun CreateRoomDialog(
    onDismiss: () -> Unit,
    onCreated: (roomId: String) -> Unit,
    submit: (name: String, password: String, customRoomId: String, onDone: (roomId: String?, error: String?) -> Unit) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var name by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var customRoomId by remember { mutableStateOf("") }
    var nameError by remember { mutableStateOf<String?>(null) }
    var passwordError by remember { mutableStateOf<String?>(null) }
    var roomIdError by remember { mutableStateOf<String?>(null) }
    var submitError by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun doCreate() {
        if (busy) return
        nameError = validateRoomName(name)
        passwordError = validateNewPassword(password)
        roomIdError = when {
            customRoomId.isBlank() -> null
            !customRoomId.trim().matches(Regex("[A-Za-z0-9-]{3,24}")) -> "房间号为 3–24 位字母、数字或连字符"
            customRoomId.trim().equals("lobby", ignoreCase = true) -> "该房间号不可用"
            else -> null
        }
        submitError = null
        if (nameError != null || passwordError != null || roomIdError != null) return
        busy = true
        submit(name.trim(), password, customRoomId.trim()) { createdRoomId, error ->
            busy = false
            if (error == null) onCreated(createdRoomId ?: name.trim()) else submitError = error.ifBlank { "创建房间失败" }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("新建房间", fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(80); nameError = null; submitError = null },
                    label = { Text("房间名") },
                    placeholder = { Text("例如：周末桌游") },
                    singleLine = true,
                    enabled = !busy,
                    isError = nameError != null,
                    supportingText = nameError?.let { { Text(it) } },
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.primary,
                        unfocusedBorderColor = colors.outlineVariant,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = customRoomId,
                    onValueChange = { customRoomId = it.filter { c -> c.isLetterOrDigit() || c == '-' }.take(24); roomIdError = null; submitError = null },
                    label = { Text("自定义房间号（可选）") },
                    placeholder = { Text("例如：zhoumo-2026；留空随机生成") },
                    singleLine = true,
                    enabled = !busy,
                    isError = roomIdError != null,
                    supportingText = { Text(roomIdError ?: "3–24 位字母、数字或连字符，全局唯一") },
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.primary,
                        unfocusedBorderColor = colors.outlineVariant,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it.take(128); passwordError = null; submitError = null },
                    label = { Text("房间口令（8–128 位）") },
                    singleLine = true,
                    enabled = !busy,
                    isError = passwordError != null,
                    supportingText = passwordError?.let { { Text(it) } },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { doCreate() }),
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.primary,
                        unfocusedBorderColor = colors.outlineVariant,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(4.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(
                        onClick = { password = randomRoomPassword(); passwordError = null; submitError = null },
                        enabled = !busy,
                    ) { Text("生成随机口令") }
                }
                if (submitError != null) {
                    Text(submitError!!, color = colors.error, fontSize = 13.sp)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { doCreate() },
                enabled = !busy,
                shape = RoundedCornerShape(12.dp),
            ) {
                if (busy) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = colors.onPrimary)
                    Spacer(Modifier.width(8.dp))
                    Text("创建中…")
                } else {
                    Text("创建并进入")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") }
        },
    )
}

@Composable
fun AddFriendDialogContent(
    onDismiss: () -> Unit,
    onAdded: () -> Unit,
    submit: (rawCode: String, onDone: (String?) -> Unit) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var code by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun doAdd() {
        if (busy) return
        val raw = code.trim()
        if (raw.isEmpty()) { error = "请粘贴好友码"; return }
        if (!raw.contains("QLF1.")) { error = "好友码无效"; return }
        busy = true
        error = null
        submit(raw) { err ->
            busy = false
            if (err == null) onAdded() else error = err.ifBlank { "添加好友失败" }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("添加好友", fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Text("粘贴对方分享的好友码（QLF1. 开头）。", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it; error = null },
                    label = { Text("好友码") },
                    placeholder = { Text("QLF1.…") },
                    enabled = !busy,
                    isError = error != null,
                    supportingText = error?.let { { Text(it) } },
                    maxLines = 4,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.primary,
                        unfocusedBorderColor = colors.outlineVariant,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(onClick = { doAdd() }, enabled = !busy, shape = RoundedCornerShape(12.dp)) {
                if (busy) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = colors.onPrimary)
                    Spacer(Modifier.width(8.dp))
                    Text("添加中…")
                } else Text("添加好友")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") } },
    )
}

@Composable
fun MyFriendCodeDialogContent(
    onDismiss: () -> Unit,
    load: (onDone: (String?, String?) -> Unit) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val clipboard = LocalClipboardManager.current
    var code by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(true) }
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        load { value, err ->
            busy = false
            if (err != null) error = err else code = value
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("我的好友码", fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                when {
                    busy -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("正在生成好友码…", fontSize = 14.sp)
                    }
                    error != null -> Column {
                        Text(error!!, color = colors.error, fontSize = 14.sp)
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = {
                            busy = true; error = null
                            load { value, err -> busy = false; if (err != null) error = err else code = value }
                        }) { Text("重试") }
                    }
                    code != null -> Column {
                        Text(
                            "把好友码发给对方，对方在「添加好友」里粘贴即可。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = code.orEmpty(),
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("好友码") },
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            shape = RoundedCornerShape(14.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = colors.outlineVariant,
                                unfocusedBorderColor = colors.outlineVariant,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = {
                                clipboard.setText(AnnotatedString(code.orEmpty()))
                                copied = true
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(if (copied) "已复制" else "复制好友码") }
                    }
                    else -> Text("暂无好友码", fontSize = 14.sp, color = colors.onSurfaceVariant)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

@Composable
fun FriendNoteDialogContent(
    initialNote: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var note by remember(initialNote) { mutableStateOf(initialNote) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("设置备注", fontWeight = FontWeight.Bold) },
        text = {
            OutlinedTextField(
                value = note,
                onValueChange = { note = it.take(40) },
                label = { Text("好友备注") },
                placeholder = { Text("留空则恢复原昵称") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(onClick = { onSave(note.trim()) }, shape = RoundedCornerShape(12.dp)) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
