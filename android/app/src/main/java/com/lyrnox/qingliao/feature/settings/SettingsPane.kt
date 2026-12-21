package com.lyrnox.qingliao.feature.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.lyrnox.qingliao.core.ui.UserAvatar
import com.lyrnox.qingliao.data.AccountRepository
import com.lyrnox.qingliao.core.network.ApiErrorMessages
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lyrnox.qingliao.BuildConfig
import com.lyrnox.qingliao.QingliaoApplication
import com.lyrnox.qingliao.core.ui.Avatar
import com.lyrnox.qingliao.feature.contacts.MyFriendCodeDialog

/**
 * 「我的」Tab：个人资料、外观主题、归档会话、存储与本地数据管理、隐私说明、关于与切换身份。
 * 大厅不支持的操作不展示；所有写操作走 SettingsViewModel Intent。
 */
@Composable
fun SettingsPane(onOpenConversation: (String) -> Unit) {
    val context = LocalContext.current
    val container = (context.applicationContext as QingliaoApplication).container
    val vm: SettingsViewModel = viewModel(
        factory = SettingsViewModel.factory(
            settingsRepository = container.settingsRepository,
            authRepository = container.authRepository,
            mediaRepository = container.mediaRepository,
            chatRepository = container.chatRepository,
        ),
    )
    val state by vm.uiState.collectAsState()
    var showAvatarDialog by remember { mutableStateOf(false) }
    var showAccountDialog by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                val file = saveAvatarFile(context, uri)
                if (file != null) {
                    container.preferences.setAvatarPath(file.absolutePath)
                    UserAvatar.update(file.absolutePath)
                    android.widget.Toast.makeText(context, "头像已更新", android.widget.Toast.LENGTH_SHORT).show()
                } else {
                    android.widget.Toast.makeText(context, "无法读取所选图片", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    LaunchedEffect(vm) {
        vm.effects.collect { effect ->
            when (effect) {
                is SettingsEffect.Toast ->
                    android.widget.Toast.makeText(context, effect.text, android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    SettingsContent(
        state = state,
        onIntent = vm::onIntent,
        onOpenConversation = onOpenConversation,
        onCopyId = { copyId(context, state) },
        accountLabel = if (container.accountRepository.hasAccount()) container.accountRepository.username() else "未设置",
        onEditAvatar = { showAvatarDialog = true },
        onOpenAccount = { showAccountDialog = true },
    )
    if (showAvatarDialog) {
        AlertDialog(
            onDismissRequest = { showAvatarDialog = false },
            title = { Text("修改头像") },
            text = { Text("头像只保存在本机，会显示在首页顶栏与「我的」页。") },
            confirmButton = {
                TextButton(onClick = { showAvatarDialog = false; avatarPicker.launch("image/*") }) { Text("从相册选择") }
            },
            dismissButton = {
                Row {
                    if (UserAvatar.path.isNotBlank()) {
                        TextButton(onClick = {
                            val old = UserAvatar.path
                            runCatching { File(old).delete() }
                            container.preferences.setAvatarPath("")
                            UserAvatar.update("")
                            showAvatarDialog = false
                        }) { Text("恢复默认") }
                    }
                    TextButton(onClick = { showAvatarDialog = false }) { Text("取消") }
                }
            },
        )
    }
    if (showAccountDialog) {
        AccountPasswordDialog(
            account = container.accountRepository,
            nickname = state.nickname,
            onDismiss = { showAccountDialog = false },
        )
    }
}

@Composable
private fun AccountPasswordDialog(
    account: AccountRepository,
    nickname: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var hasAccount by remember { mutableStateOf(account.hasAccount()) }
    var username by remember { mutableStateOf(account.username()) }
    var currentPassword by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var newPasswordConfirm by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(if (hasAccount) "修改密码" else "创建轻聊账号") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Text(
                    if (hasAccount) "账号 @$username 已绑定当前账号；密码保存在服务端（加盐哈希）。"
                    else "创建后可用账号密码在任意设备登录；账号数据保存在服务端，密码只保存加盐哈希。",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                if (!hasAccount) {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it; error = null },
                        label = { Text("账号（3–24 位字母/数字/_.-）") },
                        singleLine = true,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = newPassword,
                        onValueChange = { newPassword = it; error = null },
                        label = { Text("密码（至少 6 位）") },
                        singleLine = true,
                        enabled = !busy,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    OutlinedTextField(
                        value = currentPassword,
                        onValueChange = { currentPassword = it; error = null },
                        label = { Text("当前密码") },
                        singleLine = true,
                        enabled = !busy,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = newPassword,
                        onValueChange = { newPassword = it; error = null },
                        label = { Text("新密码（至少 6 位）") },
                        singleLine = true,
                        enabled = !busy,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = newPasswordConfirm,
                        onValueChange = { newPasswordConfirm = it; error = null },
                        label = { Text("确认新密码") },
                        singleLine = true,
                        enabled = !busy,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                error?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    if (busy) return@TextButton
                    if (hasAccount) {
                        when {
                            currentPassword.isEmpty() -> error = "请填写当前密码"
                            newPassword.length < 6 -> error = "新密码至少 6 位"
                            newPassword != newPasswordConfirm -> error = "两次输入的新密码不一致"
                            else -> {
                                busy = true
                                scope.launch {
                                    account.changePassword(currentPassword, newPassword).fold(
                                        onSuccess = {
                                            busy = false
                                            android.widget.Toast.makeText(context, "密码已修改", android.widget.Toast.LENGTH_SHORT).show()
                                            onDismiss()
                                        },
                                        onFailure = { e ->
                                            busy = false
                                            error = if (e is IllegalArgumentException) e.message else ApiErrorMessages.userMessage(e)
                                        },
                                    )
                                }
                            }
                        }
                    } else {
                        val validation = account.validate(username, newPassword)
                        if (validation != null) {
                            error = validation
                        } else {
                            busy = true
                            scope.launch {
                                account.register(username, newPassword, nickname.ifBlank { username }).fold(
                                    onSuccess = {
                                        busy = false
                                        android.widget.Toast.makeText(context, "账号已创建", android.widget.Toast.LENGTH_SHORT).show()
                                        onDismiss()
                                    },
                                    onFailure = { e ->
                                        busy = false
                                        error = if (e is IllegalArgumentException) e.message else ApiErrorMessages.userMessage(e)
                                    },
                                )
                            }
                        }
                    }
                },
            ) { Text(if (busy) "请稍候…" else if (hasAccount) "修改密码" else "创建账号") }
        },
        dismissButton = {
            Row {
                if (hasAccount) {
                    TextButton(enabled = !busy, onClick = {
                        account.setAccountUsername("")
                        hasAccount = false
                        username = ""
                        currentPassword = ""
                        newPassword = ""
                        newPasswordConfirm = ""
                        error = null
                    }) { Text("切换/注册账号") }
                }
                TextButton(enabled = !busy, onClick = onDismiss) { Text("取消") }
            }
        },
    )
}

private suspend fun saveAvatarFile(context: Context, uri: Uri): File? = withContext(Dispatchers.IO) {
    try {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 512) sample *= 2
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bitmap = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            ?: return@withContext null
        val file = File(context.filesDir, "avatar.jpg")
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        bitmap.recycle()
        file
    } catch (_: Throwable) {
        null
    }
}

private fun copyId(context: Context, state: SettingsUiState) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    cm?.setPrimaryClip(ClipData.newPlainText("轻聊 ID", "ID #${state.shortId}"))
}

@Composable
private fun SettingsContent(
    state: SettingsUiState,
    onIntent: (SettingsIntent) -> Unit,
    onOpenConversation: (String) -> Unit,
    onCopyId: () -> Unit,
    accountLabel: String = "未设置",
    onEditAvatar: () -> Unit = {},
    onOpenAccount: () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    if (state.loading) {
        Box(Modifier.fillMaxSize().testTag("settings_pane"), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                Spacer(Modifier.height(10.dp))
                Text("加载中…", color = colors.onSurfaceVariant, fontSize = 13.sp)
            }
        }
        return
    }

    Column(
        Modifier.fillMaxSize()
            .testTag("settings_pane")
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        // 个人资料卡
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = colors.surface,
            tonalElevation = 2.dp,
            border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                Modifier.fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(colors.primaryContainer, colors.surface)))
                    .padding(vertical = 22.dp, horizontal = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                SettingsAvatar(state.displayNickname, 76.dp)
                Spacer(Modifier.height(10.dp))
                Text(
                    state.displayNickname,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag("settings_nickname"),
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    "ID #${state.shortId}  ·  点击复制",
                    fontSize = 12.sp,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            onCopyId()
                            onIntent(SettingsIntent.CopyId)
                        }
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                        .testTag("settings_copy_id"),
                )
                Spacer(Modifier.height(4.dp))
                Surface(
                    onClick = onOpenAccount,
                    shape = RoundedCornerShape(10.dp),
                    color = colors.surfaceContainerHigh,
                    contentColor = colors.onSurfaceVariant,
                ) {
                    Text(
                        text = if (accountLabel == "未设置") "设置账号密码" else "账号 @$accountLabel",
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
        }

        state.error?.let { message ->
            Spacer(Modifier.height(10.dp))
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = colors.errorContainer,
                contentColor = colors.onErrorContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(message, fontSize = 13.sp, modifier = Modifier.padding(14.dp))
            }
        }

        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatCard("好友", state.friendCount.toString(), Modifier.weight(1f))
            StatCard("未读", state.unreadCount.toString(), Modifier.weight(1f))
            StatCard("归档", state.archived.size.toString(), Modifier.weight(1f))
        }

        Spacer(Modifier.height(14.dp))
        SectionTitle("资料")
        SettingsCard {
            SettingsRow("🖼️", "修改头像", value = if (UserAvatar.path.isNotBlank()) "已设置" else "首字头像") {
                onEditAvatar()
            }
            SettingsRow("✏️", "修改昵称", value = state.nickname.ifBlank { "—" }) {
                onIntent(SettingsIntent.OpenDialog(SettingsDialog.Nickname))
            }
            SettingsRow("🎫", "我的好友码", showDivider = false) {
                onIntent(SettingsIntent.OpenDialog(SettingsDialog.MyCode))
            }
        }

        Spacer(Modifier.height(14.dp))
        SectionTitle("账号")
        SettingsCard {
            SettingsRow("🔐", "账号与密码", value = accountLabel, showDivider = false) {
                onOpenAccount()
            }
        }

        Spacer(Modifier.height(14.dp))
        SectionTitle("外观")
        SettingsCard {
            SettingsRow("🎨", "主题", value = themeLabel(state.themeMode), showDivider = false) {
                onIntent(SettingsIntent.OpenDialog(SettingsDialog.Theme))
            }
        }

        Spacer(Modifier.height(14.dp))
        SectionTitle("会话")
        SettingsCard {
            SettingsRow("🗂️", "归档会话", value = state.archived.size.toString()) {
                onIntent(SettingsIntent.OpenDialog(SettingsDialog.Archived))
            }
            SettingsRow(
                "✅",
                "全部标为已读",
                enabled = state.unreadCount > 0,
                showDivider = false,
            ) { onIntent(SettingsIntent.MarkAllRead) }
        }

        Spacer(Modifier.height(14.dp))
        SectionTitle("存储与本地数据")
        SettingsCard {
            SettingsRow(
                "🖼️",
                "图片与媒体缓存",
                value = formatBytes(state.cacheBytes),
                enabled = state.cacheBytes > 0L,
            ) { onIntent(SettingsIntent.OpenDialog(SettingsDialog.ClearCache)) }
            // 只清理 kind=room 的私人房间；好友通讯录与公共大厅不受影响。没有可清理房间时整行不展示。
            if (state.localRoomCount > 0) {
                SettingsRow(
                    "🧹",
                    "清理本地房间",
                    value = state.localRoomCount.toString(),
                    showDivider = false,
                ) { onIntent(SettingsIntent.OpenDialog(SettingsDialog.ClearRooms)) }
            }
        }

        Spacer(Modifier.height(14.dp))
        SectionTitle("隐私与关于")
        SettingsCard {
            SettingsRow("🛡️", "隐私说明") {
                onIntent(SettingsIntent.OpenDialog(SettingsDialog.Privacy))
            }
            SettingsRow("ℹ️", "关于轻聊", value = "v${BuildConfig.VERSION_NAME}") {
                onIntent(SettingsIntent.OpenDialog(SettingsDialog.About))
            }
            SettingsRow("🔄", "切换身份", danger = true, showDivider = false) {
                onIntent(SettingsIntent.OpenDialog(SettingsDialog.SignOut))
            }
        }

        Spacer(Modifier.height(20.dp))
        Text(
            "轻聊 Android ${BuildConfig.VERSION_NAME} · 匿名聊天，好友保存在本机",
            fontSize = 11.sp,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
    }

    SettingsDialogsHost(
        state = state,
        onIntent = onIntent,
        onOpenConversation = onOpenConversation,
    )
}

@Composable
private fun SettingsDialogsHost(
    state: SettingsUiState,
    onIntent: (SettingsIntent) -> Unit,
    onOpenConversation: (String) -> Unit,
) {
    when (state.dialog) {
        SettingsDialog.None -> Unit
        SettingsDialog.Nickname -> NicknameDialog(
            input = state.nicknameInput,
            error = state.nicknameError,
            saving = state.nicknameSaving,
            onInput = { onIntent(SettingsIntent.NicknameInput(it)) },
            onSave = { onIntent(SettingsIntent.SubmitNickname) },
            onDismiss = { onIntent(SettingsIntent.DismissDialog) },
        )

        SettingsDialog.Theme -> ThemeDialog(
            current = state.themeMode,
            onSelect = { onIntent(SettingsIntent.SelectTheme(it)) },
            onDismiss = { onIntent(SettingsIntent.DismissDialog) },
        )

        SettingsDialog.Archived -> ArchivedDialog(
            archived = state.archived,
            onOpen = { roomId ->
                onIntent(SettingsIntent.OpenArchived(roomId))
                onOpenConversation(roomId)
            },
            onRestore = { onIntent(SettingsIntent.RestoreArchived(it)) },
            onDismiss = { onIntent(SettingsIntent.DismissDialog) },
        )

        SettingsDialog.ClearCache -> ConfirmDialog(
            title = "清除图片与媒体缓存",
            message = "将清除本机缓存的图片与媒体文件（当前 ${formatBytes(state.cacheBytes)}）。" +
                "不会影响会话、好友、草稿和待发送消息。",
            confirmLabel = if (state.cacheClearing) "清理中…" else "清除",
            busy = state.cacheClearing,
            onConfirm = { onIntent(SettingsIntent.ClearCache) },
            onDismiss = { onIntent(SettingsIntent.DismissDialog) },
        )

        SettingsDialog.ClearRooms -> ConfirmDialog(
            title = "清理本地房间",
            message = "从本机会话列表移除所有私人房间记录（共 ${state.localRoomCount} 个），" +
                "保留好友通讯录与公共大厅。不会删除服务器上的消息，对方不受影响。",
            confirmLabel = if (state.clearingRooms) "清理中…" else "清理",
            busy = state.clearingRooms,
            onConfirm = { onIntent(SettingsIntent.ClearLocalRooms) },
            onDismiss = { onIntent(SettingsIntent.DismissDialog) },
        )

        SettingsDialog.SignOut -> ConfirmDialog(
            title = "切换身份",
            message = "退出当前匿名身份后将清除本机登录凭据与敏感缓存，回到欢迎页重新输入昵称，重启后不会自动登录。" +
                "本地会话、好友通讯录与草稿保留。",
            confirmLabel = "退出",
            danger = true,
            onConfirm = { onIntent(SettingsIntent.SignOut) },
            onDismiss = { onIntent(SettingsIntent.DismissDialog) },
        )

        SettingsDialog.Privacy -> PrivacyDialog(onDismiss = { onIntent(SettingsIntent.DismissDialog) })
        SettingsDialog.About -> AboutDialog(onDismiss = { onIntent(SettingsIntent.DismissDialog) })
        SettingsDialog.MyCode -> MyFriendCodeDialog(
            state = state.friendCode,
            onRetry = { onIntent(SettingsIntent.RetryFriendCode) },
            onDismiss = { onIntent(SettingsIntent.DismissDialog) },
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
    )
}

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = colors.surface,
        tonalElevation = 2.dp,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) { content() }
    }
}

@Composable
private fun SettingsRow(
    icon: String,
    label: String,
    value: String? = null,
    danger: Boolean = false,
    enabled: Boolean = true,
    showDivider: Boolean = true,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val contentColor = when {
        !enabled -> colors.onSurfaceVariant.copy(alpha = 0.55f)
        danger -> colors.error
        else -> colors.onSurface
    }
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(icon, fontSize = 15.sp)
        Spacer(Modifier.width(10.dp))
        Text(
            label,
            fontSize = 15.sp,
            color = contentColor,
            modifier = Modifier.weight(1f),
        )
        if (value != null) {
            Text(
                value,
                fontSize = 13.sp,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        Text(
            "›",
            fontSize = 20.sp,
            color = colors.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.4f),
            modifier = Modifier.padding(start = 4.dp),
        )
    }
    if (showDivider) {
        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.45f))
    }
}

@Composable
private fun StatCard(label: String, value: String, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(colors.surface)
            .padding(vertical = 12.dp),
    ) {
        Text(value, fontSize = 19.sp, fontWeight = FontWeight.Bold, color = colors.primary)
        Spacer(Modifier.height(2.dp))
        Text(label, fontSize = 11.sp, color = colors.onSurfaceVariant)
    }
}

@Composable
private fun SettingsAvatar(name: String, size: Dp) {
    Avatar(name = name, size = size, useUserAvatar = true)
}

internal fun themeLabel(mode: Int): String = when (mode) {
    1 -> "浅色"
    2 -> "深色"
    else -> "跟随系统"
}

internal fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(java.util.Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(java.util.Locale.US, "%.1f MB", mb)
    return String.format(java.util.Locale.US, "%.2f GB", mb / 1024.0)
}
