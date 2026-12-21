package com.lyrnox.qingliao

import android.content.ClipData
import android.content.ClipboardManager
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private val AVATAR_COLORS = listOf(
    Color(0xFF2F7A6D), Color(0xFF4F6D9A), Color(0xFF8A6AA5), Color(0xFFB07A35),
    Color(0xFF5A8F58), Color(0xFFA95874), Color(0xFF617B8A), Color(0xFF9A5B45)
)

private fun avatarColor(key: String): Color = AVATAR_COLORS[Math.floorMod(key.hashCode(), AVATAR_COLORS.size)]

private fun timeText(ts: Long): String {
    if (ts <= 0) return ""
    val d = Date(ts); val now = Date()
    val day = SimpleDateFormat("yyyyMMdd", Locale.US)
    if (day.format(d) == day.format(now)) return SimpleDateFormat("HH:mm", Locale.US).format(d)
    val diff = now.time - ts
    if (diff in 0 until 2 * 86400000L) return "昨天"
    if (diff in 0 until 7 * 86400000L) return SimpleDateFormat("E", Locale.CHINA).format(d)
    return SimpleDateFormat("yyyy/MM/dd", Locale.US).format(d)
}

private fun clockText(ts: Long): String =
    if (ts <= 0) "" else SimpleDateFormat("HH:mm", Locale.US).format(Date(ts))

private fun dayKey(ts: Long): String =
    SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(if (ts <= 0) 0L else ts))

private fun startOfDay(ts: Long): Long {
    val cal = Calendar.getInstance()
    cal.timeInMillis = ts
    cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0)
    cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
    return cal.timeInMillis
}

private fun dateSeparatorText(ts: Long): String {
    if (ts <= 0) return ""
    val day = startOfDay(ts)
    val today = startOfDay(System.currentTimeMillis())
    val diffDays = Math.round((today - day).toDouble() / 86400000.0).toInt()
    if (diffDays == 0) return "今天"
    if (diffDays == 1) return "昨天"
    val y = Calendar.getInstance().apply { timeInMillis = ts }.get(Calendar.YEAR)
    val nowY = Calendar.getInstance().get(Calendar.YEAR)
    return if (y == nowY) SimpleDateFormat("M月d日", Locale.CHINA).format(Date(ts))
    else SimpleDateFormat("yyyy年M月d日", Locale.CHINA).format(Date(ts))
}


private fun formatSize(bytes: Long): String {
    if (bytes <= 0) return ""
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
    return String.format(Locale.US, "%.1f MB", kb / 1024.0)
}

private fun copyToClipboard(ctx: Context, label: String, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}

@Composable
fun Avatar(name: String, size: Dp = 44.dp) {
    val trimmed = name.trim()
    val initial = if (trimmed.isEmpty()) "?" else String(Character.toChars(trimmed.codePointAt(0))).uppercase()
    val base = avatarColor(name)
    val light = lerp(base, Color.White, 0.22f)
    Box(
        modifier = Modifier.size(size).clip(CircleShape)
            .background(Brush.linearGradient(listOf(light, base))),
        contentAlignment = Alignment.Center
    ) {
        Text(
            initial, color = Color.White, fontWeight = FontWeight.Bold,
            fontSize = (size.value * 0.38f).sp
        )
    }
}

@Composable
fun UnreadBadge(count: Int) {
    Text(
        text = if (count > 99) "99+" else "$count",
        color = MaterialTheme.colorScheme.onPrimary,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.primary)
            .padding(horizontal = 6.dp, vertical = 2.dp)
    )
}

@Composable
fun EmptyState(emoji: String, title: String, subtitle: String, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            Modifier.size(84.dp).clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)),
            contentAlignment = Alignment.Center
        ) { Text(emoji, fontSize = 34.sp) }
        Spacer(Modifier.height(16.dp))
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text(
            subtitle, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center, lineHeight = 19.sp
        )
    }
}

@Composable
fun QingliaoApp(vm: MainViewModel = viewModel()) {
    val ctx = LocalContext.current
    LaunchedEffect(vm.notice) {
        vm.notice?.let {
            android.widget.Toast.makeText(ctx, it, android.widget.Toast.LENGTH_SHORT).show()
            vm.clearNotice()
        }
    }
    if (!vm.signedIn) {
        WelcomeScreen(vm)
    } else {
        val opened = vm.chat
        if (opened != null) {
            BackHandler { vm.closeChat() }
            ChatScreen(vm)
        } else {
            HomeScreen(vm)
        }
    }
    val pending = vm.pendingJoinRoom
    if (vm.signedIn && pending != null) {
        JoinRoomDialog(vm, initialId = pending) { vm.pendingJoinRoom = null }
    }
}

@Composable
fun WelcomeScreen(vm: MainViewModel) {
    var name by remember { mutableStateOf(vm.store.nickname()) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier.fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        colors.primaryContainer.copy(alpha = 0.75f),
                        colors.background,
                        colors.background
                    )
                )
            )
            .systemBarsPadding()
            .imePadding()
    ) {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 26.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                shadowElevation = 10.dp,
                color = Color.Transparent,
                modifier = Modifier.size(88.dp)
            ) {
                Box(
                    modifier = Modifier.fillMaxSize()
                        .background(Brush.linearGradient(listOf(colors.primary, colors.tertiary))),
                    contentAlignment = Alignment.Center
                ) {
                    Text("聊", color = Color.White, fontSize = 40.sp, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(18.dp))
            Text("轻聊", fontSize = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp, color = colors.onBackground)
            Spacer(Modifier.height(6.dp))
            Text("匿名聊天 · 好友通讯录", color = colors.onSurfaceVariant, fontSize = 14.sp, letterSpacing = 0.5.sp)
            Spacer(Modifier.height(30.dp))
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = colors.surface,
                tonalElevation = 3.dp,
                shadowElevation = 4.dp,
                border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.6f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(20.dp)) {
                    Text("先起个昵称", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = name, onValueChange = { name = it; error = null },
                        label = { Text("昵称") }, placeholder = { Text("例如：小明") }, singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = colors.primary,
                            unfocusedBorderColor = colors.outlineVariant
                        ),
                        modifier = Modifier.fillMaxWidth(),
                        isError = error != null, supportingText = error?.let { { Text(it) } }
                    )
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = {
                            val v = name.trim()
                            if (v.isEmpty()) error = "请填写昵称" else if (!busy) {
                                busy = true
                                vm.signIn(v) { e -> busy = false; error = e }
                            }
                        },
                        enabled = !busy,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth().height(52.dp)
                    ) { Text(if (busy) "进入中…" else "进入轻聊", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
                }
            }
            Text(
                "昵称不是账号，可以重名",
                color = colors.onSurfaceVariant, fontSize = 12.sp,
                modifier = Modifier.padding(top = 14.dp)
            )
        }
    }
}

@Composable
fun HomeScreen(vm: MainViewModel) {
    var dialog by remember { mutableStateOf("") }
    val colors = MaterialTheme.colorScheme
    Scaffold(
        containerColor = colors.background,
        topBar = { HomeTopBar(vm) { dialog = "plusMenu" } },
        bottomBar = {
            val unread = vm.conversations.sumOf { it.unread }
            NavigationBar(containerColor = colors.surface, tonalElevation = 3.dp) {
                NavigationBarItem(
                    selected = vm.tab == 0, onClick = { vm.switchTab(0) },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = colors.onPrimaryContainer,
                        indicatorColor = colors.primaryContainer
                    ),
                    icon = {
                        BadgedBox(badge = {
                            if (unread > 0) Badge(containerColor = colors.error, contentColor = colors.onError) {
                                Text(if (unread > 99) "99+" else "$unread")
                            }
                        }) { Text("💬", fontSize = 18.sp) }
                    },
                    label = { Text("聊天") }
                )
                NavigationBarItem(
                    selected = vm.tab == 1, onClick = { vm.switchTab(1) },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = colors.onPrimaryContainer,
                        indicatorColor = colors.primaryContainer
                    ),
                    icon = { Text("👥", fontSize = 18.sp) }, label = { Text("联系人") }
                )
                NavigationBarItem(
                    selected = vm.tab == 2, onClick = { vm.switchTab(2) },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = colors.onPrimaryContainer,
                        indicatorColor = colors.primaryContainer
                    ),
                    icon = { Text("👤", fontSize = 18.sp) }, label = { Text("我的") }
                )
            }
        }
    ) { inner ->
        Column(Modifier.fillMaxSize().padding(inner)) {
            when (vm.tab) {
                0 -> ChatsTab(vm) { dialog = it }
                1 -> ContactsTab(vm) { dialog = it }
                else -> MeTab(vm) { dialog = it }
            }
        }
    }
    when (dialog) {
        "plusMenu" -> PlusMenuDialog { dialog = it }
        "addFriend" -> AddFriendDialog(vm) { dialog = "" }
        "myCode" -> MyCodeDialog(vm) { dialog = "" }
        "createRoom" -> CreateRoomDialog(vm) { dialog = "" }
        "joinRoom" -> JoinRoomDialog(vm) { dialog = "" }
        "nickname" -> NicknameDialog(vm) { dialog = "" }
        "archived" -> ArchivedDialog(vm) { dialog = "" }
        "about" -> AboutDialog { dialog = "" }
        "signOut" -> SignOutDialog(vm) { dialog = "" }
        "theme" -> ThemeDialog(vm) { dialog = "" }
        "clearRooms" -> ClearRoomsDialog(vm) { dialog = "" }
        else -> if (dialog.startsWith("noteFor:")) NoteDialog(vm, dialog.removePrefix("noteFor:")) { dialog = "" }
    }
}

@Composable
fun HomeTopBar(vm: MainViewModel, onPlus: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier.fillMaxWidth()
            .background(colors.surface)
            .statusBarsPadding()
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Avatar(vm.nickname.ifBlank { "轻聊" }, 40.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("轻聊", fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp)
                Text(
                    vm.nickname.ifBlank { "未设置昵称" }, fontSize = 12.sp,
                    color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            Surface(
                onClick = onPlus,
                shape = CircleShape,
                color = colors.primaryContainer,
                contentColor = colors.onPrimaryContainer,
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text("＋", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        if (vm.tab != 2) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = colors.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp)
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("🔍", fontSize = 14.sp)
                BasicTextField(
                    value = vm.query,
                    onValueChange = { vm.query = it },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
                    cursorBrush = SolidColor(colors.primary),
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 11.dp),
                    decorationBox = { inner ->
                        Box {
                            if (vm.query.isEmpty()) {
                                Text(
                                    "搜索会话、好友", color = colors.onSurfaceVariant,
                                    fontSize = 14.sp, modifier = Modifier.padding(vertical = 0.dp)
                                )
                            }
                            inner()
                        }
                    }
                )
                if (vm.query.isNotEmpty()) {
                    Text(
                        "✕", fontSize = 13.sp, color = colors.onSurfaceVariant,
                        modifier = Modifier.clip(CircleShape).clickable { vm.query = "" }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                }
            }
        }
        }
        Spacer(Modifier.height(10.dp))
        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.55f))
    }
}

@Composable
fun QuickActions(vm: MainViewModel, dialog: (String) -> Unit) {
    // Kept as a placeholder for top-level shortcuts (currently used from tabs below).
}

@Composable
private fun TopPlusButton(onClick: () -> Unit) {
    TextButton(onClick = onClick) { Text("＋") }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatsTab(vm: MainViewModel, onDialog: (String) -> Unit) {
    var filter by remember { mutableStateOf(0) }
    var menuFor by remember { mutableStateOf<Conversation?>(null) }
    val colors = MaterialTheme.colorScheme
    val q = vm.query.trim().lowercase()
    val list = vm.conversations.filter {
        (filter == 0 || (filter == 1 && it.unread > 0) || (filter == 2 && it.kind == "room")) &&
            (q.isEmpty() || (it.name + " " + it.preview).lowercase().contains(q))
    }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = filter == 0, onClick = { filter = 0 }, label = { Text("全部") },
                shape = RoundedCornerShape(12.dp),
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = colors.primaryContainer, selectedLabelColor = colors.onPrimaryContainer),
                modifier = Modifier.padding(end = 6.dp)
            )
            FilterChip(
                selected = filter == 1, onClick = { filter = 1 }, label = { Text("未读") },
                shape = RoundedCornerShape(12.dp),
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = colors.primaryContainer, selectedLabelColor = colors.onPrimaryContainer),
                modifier = Modifier.padding(end = 6.dp)
            )
            FilterChip(
                selected = filter == 2, onClick = { filter = 2 }, label = { Text("房间") },
                shape = RoundedCornerShape(12.dp),
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = colors.primaryContainer, selectedLabelColor = colors.onPrimaryContainer)
            )
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { onDialog("createRoom") }) { Text("新建") }
        }
        if (list.isEmpty()) {
            EmptyState(
                emoji = if (q.isEmpty()) "💬" else "🔍",
                title = if (q.isEmpty()) "还没有会话" else "没有找到会话",
                subtitle = if (q.isEmpty()) "在联系人里添加好友，或者新建一个房间开始聊天" else "换个关键词试试"
            )
        } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 4.dp)
            ) {
                items(list, key = { it.roomId }) { c ->
                    ConversationRow(c, onClick = { vm.openChat(c) }, onLongClick = { menuFor = c })
                }
            }
        }
    }
    menuFor?.let { ConversationMenu(vm, it) { menuFor = null } }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ConversationRow(c: Conversation, onClick: () -> Unit, onLongClick: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    val bg = if (c.pinned) colors.primaryContainer.copy(alpha = 0.38f) else Color.Transparent
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(bg)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box {
            Avatar(c.name, 50.dp)
            if (c.kind == "room" || c.kind == "lobby") {
                Surface(
                    shape = CircleShape,
                    color = colors.primary,
                    border = BorderStroke(2.dp, colors.surface),
                    modifier = Modifier.size(20.dp).align(Alignment.BottomEnd)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            if (c.kind == "lobby") "厅" else "房",
                            color = colors.onPrimary, fontSize = 9.sp, fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (c.pinned) {
                    Text("📌", fontSize = 11.sp)
                    Spacer(Modifier.width(3.dp))
                }
                Text(
                    c.name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (c.muted) {
                    Spacer(Modifier.width(4.dp))
                    Text("🔕", fontSize = 11.sp)
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                c.preview.ifBlank { if (c.kind == "lobby") "公开大厅 · 所有在线的人" else "暂无消息" },
                fontSize = 13.sp, color = colors.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                timeText(c.time), fontSize = 11.sp,
                color = if (c.unread > 0 && !c.muted) colors.primary else colors.onSurfaceVariant,
                fontWeight = if (c.unread > 0) FontWeight.SemiBold else FontWeight.Normal
            )
            if (c.unread > 0) {
                Spacer(Modifier.height(4.dp))
                if (c.muted) {
                    Text(
                        if (c.unread > 99) "99+" else "${c.unread}",
                        color = colors.onSurfaceVariant, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(10.dp))
                            .background(colors.surfaceVariant).padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                } else UnreadBadge(c.unread)
            }
        }
    }
}

@Composable
fun ConversationMenu(vm: MainViewModel, c: Conversation, onClose: () -> Unit) {
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = {},
        title = { Text(c.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                MenuRow(if (c.pinned) "取消置顶" else "置顶会话") { vm.setPinned(c, !c.pinned); onClose() }
                MenuRow(if (c.muted) "取消免打扰" else "消息免打扰") { vm.setMuted(c, !c.muted); onClose() }
                if (c.password.isNotBlank()) MenuRow("复制房间口令") {
                    copyToClipboard(ctx, "轻聊房间口令", c.password)
                    vm.toast("房间口令已复制")
                    onClose()
                }
                if (c.unread > 0) MenuRow("标为已读") { vm.markRead(c); onClose() }
                else MenuRow("标为未读") { vm.markUnread(c); onClose() }
                MenuRow(if (c.archived) "取消归档" else "归档会话") { vm.setArchived(c, !c.archived); onClose() }
                MenuRow("删除会话", danger = true) { vm.removeConversation(c); onClose() }
            }
        }
    )
}

@Composable
private fun MenuRow(label: String, danger: Boolean = false, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(
            label,
            color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
fun ContactsTab(vm: MainViewModel, onDialog: (String) -> Unit) {
    var menuFor by remember { mutableStateOf<Conversation?>(null) }
    val colors = MaterialTheme.colorScheme
    val q = vm.query.trim().lowercase()
    val list = vm.friends.filter { q.isEmpty() || it.name.lowercase().contains(q) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
            Button(
                onClick = { onDialog("addFriend") },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f).height(44.dp)
            ) { Text("添加好友") }
            Spacer(Modifier.width(10.dp))
            OutlinedButton(
                onClick = { onDialog("myCode") },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f).height(44.dp)
            ) { Text("我的好友码") }
        }
        Text(
            "好友 · ${vm.friends.size}", fontSize = 12.sp, fontWeight = FontWeight.Medium,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp)
        )
        if (list.isEmpty()) {
            EmptyState(
                emoji = if (q.isEmpty()) "👥" else "🔍",
                title = if (q.isEmpty()) "还没有好友" else "没有找到好友",
                subtitle = if (q.isEmpty()) "把好友码发给对方，或粘贴对方的好友码添加" else "换个关键词试试"
            )
        } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 4.dp)
            ) {
                items(list, key = { it.roomId }) { f ->
                    ConversationRow(f, onClick = { vm.openChat(f) }, onLongClick = { menuFor = f })
                }
            }
        }
    }
    menuFor?.let { f ->
        AlertDialog(
            onDismissRequest = { menuFor = null },
            confirmButton = {},
            title = { Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(Modifier.fillMaxWidth()) {
                    MenuRow("设置备注") { onDialog("noteFor:" + f.roomId); menuFor = null }
                    MenuRow(if (f.pinned) "取消置顶" else "置顶") { vm.setPinned(f, !f.pinned); menuFor = null }
                    MenuRow(if (f.muted) "取消免打扰" else "免打扰") { vm.setMuted(f, !f.muted); menuFor = null }
                    MenuRow("删除好友", danger = true) { vm.removeFriend(f.roomId); menuFor = null }
                }
            }
        )
    }
}

@Composable
fun MeTab(vm: MainViewModel, onDialog: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 14.dp)) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = Color.Transparent,
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                Modifier.fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(colors.primaryContainer, colors.surface)))
                    .padding(vertical = 22.dp, horizontal = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Avatar(vm.nickname.ifBlank { "我" }, 76.dp)
                Spacer(Modifier.height(10.dp))
                Text(vm.nickname.ifBlank { "未设置昵称" }, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(2.dp))
                Text(
                    "ID #" + vm.identity.take(8).ifEmpty { "--------" } + "  ·  点击复制", fontSize = 12.sp,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                        val id = "ID #" + vm.identity.take(8).ifEmpty { "--------" }
                        copyToClipboard(ctx, "轻聊 ID", id)
                        vm.toast("已复制 ID")
                    }.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Stat("好友", vm.friends.size.toString(), Modifier.weight(1f))
            Stat("未读", vm.conversations.sumOf { it.unread }.toString(), Modifier.weight(1f))
            Stat("归档", vm.archivedCount.toString(), Modifier.weight(1f))
        }
        Spacer(Modifier.height(14.dp))
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = colors.surface,
            tonalElevation = 2.dp,
            border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
                MeRow("✏️", "修改昵称") { onDialog("nickname") }
                MeRow("🎫", "我的好友码") { onDialog("myCode") }
                MeRow("🗂️", "归档会话") { onDialog("archived") }
                MeRow("✅", "全部标为已读") { vm.markAllRead() }
                MeRow("🧹", "清理本地房间") { onDialog("clearRooms") }
                MeRow("🖼️", "清理图片缓存") { vm.clearMediaCache() }
                MeRow("🎨", "外观 · " + themeLabel(vm.themeMode)) { onDialog("theme") }
                MeRow("🔄", "切换身份") { onDialog("signOut") }
                MeRow("ℹ️", "关于轻聊 " + BuildConfig.VERSION_NAME, showDivider = false) { onDialog("about") }
            }
        }
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier.clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surface)
            .padding(vertical = 12.dp)
    ) {
        Text(value, fontSize = 19.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(2.dp))
        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MeRow(icon: String, label: String, showDivider: Boolean = true, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick)
            .padding(vertical = 13.dp, horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(icon, fontSize = 15.sp)
        Spacer(Modifier.width(10.dp))
        Text(label, fontSize = 15.sp, modifier = Modifier.weight(1f))
        Text("›", fontSize = 20.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (showDivider) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    }
}

@Composable
fun ChatScreen(vm: MainViewModel) {
    val c = vm.chat ?: return
    val colors = MaterialTheme.colorScheme
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val nearBottom by remember {
        derivedStateOf {
            val info = state.layoutInfo
            val total = info.totalItemsCount
            total == 0 || (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= total - 2
        }
    }
    val attachPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) vm.sendAttachment(uri)
    }
    val recordPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.toggleRecording() else vm.toast("需要麦克风权限才能录音")
    }
    var showMembers by remember { mutableStateOf(false) }
    var showSearch by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    var lastScrolledId by remember(c.roomId) { mutableStateOf<String?>(null) }
    var didInitialScroll by remember(c.roomId) { mutableStateOf(false) }
    val lastId = vm.messages.lastOrNull()?.id
    LaunchedEffect(lastId) {
        if (lastId != null && lastId != lastScrolledId) {
            lastScrolledId = lastId
            val lastVisible = state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            val nearBottom = lastVisible < 0 || lastVisible >= vm.messages.lastIndex - 1
            val mineJustSent = vm.messages.lastOrNull()?.mine == true
            if (!didInitialScroll) {
                state.scrollToItem(vm.messages.lastIndex)
                didInitialScroll = true
            } else if (nearBottom || mineJustSent) {
                state.animateScrollToItem(vm.messages.lastIndex)
            }
        }
    }
    val disconnected = vm.chatStatus.startsWith("已断开") || vm.chatStatus.contains("重连") || vm.chatStatus == "连接失败"
    Scaffold(
        containerColor = colors.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            Surface(color = colors.surface, tonalElevation = 2.dp, shadowElevation = 2.dp) {
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { vm.closeChat() }) {
                        Text("←", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = colors.onSurface)
                    }
                    Row(
                        Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                            .clickable { showMembers = true }
                            .padding(horizontal = 4.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Avatar(c.name, 38.dp)
                        Spacer(Modifier.width(9.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                c.name, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            val status = buildString {
                                append(vm.chatStatus.ifBlank { "连接中…" })
                                if (vm.chatMembers > 0) append(" · ${vm.chatMembers} 人在线")
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(7.dp).clip(CircleShape).background(if (disconnected) colors.error else colors.primary))
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    status, fontSize = 11.sp,
                                    color = if (disconnected) colors.error else colors.onSurfaceVariant,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    IconButton(onClick = { showSearch = true }) {
                        Text("🔍", fontSize = 17.sp)
                    }
                    Box {
                        IconButton(onClick = { showMenu = true }) { Text("⋯", fontSize = 22.sp) }
                        DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                            DropdownMenuItem(text = { Text("成员列表") }, onClick = { showMenu = false; showMembers = true })
                            DropdownMenuItem(text = { Text("搜索消息") }, onClick = { showMenu = false; showSearch = true })
                            DropdownMenuItem(text = { Text("复制房间链接") }, onClick = {
                                showMenu = false
                                val link = if (c.kind == "lobby") "https://chat.lyrnox.com/" else "https://chat.lyrnox.com/?room=${c.roomId}"
                                copyToClipboard(ctx, "轻聊房间", link)
                                vm.toast(if (c.kind == "lobby") "大厅链接已复制" else "房间链接已复制，口令请另行告知对方")
                            })
                            if (c.kind != "lobby") DropdownMenuItem(text = { Text("复制房号") }, onClick = {
                                showMenu = false
                                copyToClipboard(ctx, "轻聊房号", c.roomId)
                                vm.toast("房号已复制：${c.roomId}")
                            })
                            DropdownMenuItem(text = { Text("分享房间链接") }, onClick = {
                                showMenu = false
                                val link = if (c.kind == "lobby") "https://chat.lyrnox.com/" else "https://chat.lyrnox.com/?room=${c.roomId}"
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, if (c.kind == "lobby") "来轻聊公共大厅聊天：$link" else "来轻聊房间 ${c.name}：$link")
                                }
                                ctx.startActivity(Intent.createChooser(send, "分享房间"))
                            })
                        }
                    }
                }
            }
        },
        bottomBar = {
            Surface(color = colors.surface, tonalElevation = 3.dp, shadowElevation = 3.dp) {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().imePadding()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    IconButton(
                        onClick = {
                            if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                                vm.toggleRecording()
                            } else recordPermission.launch(Manifest.permission.RECORD_AUDIO)
                        },
                        enabled = !vm.chatUploading
                    ) {
                        if (vm.recording) Text("⏹ ${vm.recordSeconds}s", fontSize = 11.sp, color = colors.error)
                        else Text("🎤", fontSize = 18.sp)
                    }
                    IconButton(onClick = { attachPicker.launch("*/*") }, enabled = !vm.chatUploading) {
                        if (vm.chatUploading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        else Text("📎", fontSize = 18.sp)
                    }
                    OutlinedTextField(
                        value = vm.chatInput,
                        onValueChange = { if (it.length <= 4000) { vm.chatInput = it; vm.sendTyping() } },
                        placeholder = { Text("说点什么…") },
                        modifier = Modifier.weight(1f),
                        maxLines = 4,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { vm.sendMessage() }),
                        shape = RoundedCornerShape(22.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = colors.surfaceContainerLow,
                            unfocusedContainerColor = colors.surfaceContainerLow,
                            focusedBorderColor = colors.primary.copy(alpha = 0.65f),
                            unfocusedBorderColor = colors.outlineVariant
                        )
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = { vm.sendMessage() },
                        enabled = vm.chatInput.isNotBlank() && !vm.chatSending,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
                        modifier = Modifier.padding(bottom = 4.dp)
                    ) {
                        if (vm.chatSending) CircularProgressIndicator(
                            Modifier.size(16.dp), strokeWidth = 2.dp, color = colors.onPrimary
                        ) else Text("发送", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    ) { inner ->
        Column(Modifier.fillMaxSize().padding(inner)) {
            vm.chatError?.let {
                Surface(color = colors.errorContainer, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(it, color = colors.onErrorContainer, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        TextButton(onClick = { vm.chat?.let { c2 -> vm.openChat(c2) } }) { Text("重试", color = colors.onErrorContainer) }
                    }
                }
            }
            if (disconnected) {
                Surface(color = colors.errorContainer, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(vm.chatStatus, color = colors.onErrorContainer, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        TextButton(onClick = { vm.reconnectNow() }) { Text("重连", color = colors.onErrorContainer) }
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                Modifier.fillMaxSize().padding(horizontal = 10.dp),
                state = state,
                contentPadding = PaddingValues(top = 6.dp, bottom = 10.dp)
            ) {
                if (vm.chatLoading && vm.messages.isEmpty()) item(key = "loading") {
                    Row(
                        Modifier.fillMaxWidth().padding(16.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("加载中…", fontSize = 13.sp, color = colors.onSurfaceVariant)
                    }
                }
                if (vm.chatHasMore && vm.messages.isNotEmpty()) item(key = "loadMore") {
                    Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                        if (vm.chatLoading) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        } else {
                            TextButton(onClick = { vm.loadMore() }) { Text("加载更早消息") }
                        }
                    }
                }
                itemsIndexed(vm.messages, key = { _, m -> m.id }) { idx, m ->
                    val prev = vm.messages.getOrNull(idx - 1)
                    val showDate = prev == null || dayKey(prev.created) != dayKey(m.created)
                    Column {
                        if (showDate) DateSeparator(m.created)
                        val showName = prev == null || prev.nickname != m.nickname || prev.mine != m.mine ||
                            (m.created - prev.created) > 300000L
                        ChatBubble(vm, m, showName)
                    }
                }
                if (vm.chatTyping.isNotEmpty()) item(key = "typing") {
                    Text(
                        vm.chatTyping, fontSize = 12.sp, color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(start = 10.dp, top = 4.dp, bottom = 4.dp)
                    )
                }
                if (vm.messages.isEmpty() && !vm.chatLoading) item(key = "empty") {
                    Box(Modifier.fillMaxWidth().padding(vertical = 60.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("👋", fontSize = 34.sp)
                            Spacer(Modifier.height(8.dp))
                            Text("还没有消息，打个招呼吧", fontSize = 14.sp, color = colors.onSurfaceVariant)
                        }
                    }
                }
            }
            if (!nearBottom && vm.messages.isNotEmpty()) {
                Surface(
                    onClick = { scope.launch { state.animateScrollToItem(vm.messages.lastIndex) } },
                    shape = CircleShape, color = colors.primaryContainer,
                    contentColor = colors.onPrimaryContainer, shadowElevation = 4.dp,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = 10.dp)
                ) {
                    Text("↓", fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                }
            }
            }
        }
    }
    if (showMembers) MembersDialog(vm) { showMembers = false }
    if (showSearch) ChatSearchDialog(vm, onJump = { id ->
        val idx = vm.messages.indexOfFirst { it.id == id }
        if (idx >= 0) scope.launch { state.animateScrollToItem(idx) } else vm.toast("该消息不在当前已加载记录中")
    }) { showSearch = false }
}

@Composable
private fun DateSeparator(ts: Long) {
    val label = dateSeparatorText(ts)
    if (label.isEmpty()) return
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Text(
                label, fontSize = 11.sp, fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatBubble(vm: MainViewModel, m: ChatMessage, showName: Boolean = true) {
    val mine = m.mine
    val ctx = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val maxBubbleWidth = (LocalConfiguration.current.screenWidthDp.dp * 0.78f)
    var menu by remember(m.id) { mutableStateOf(false) }
    val shape = if (mine) RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomEnd = 6.dp, bottomStart = 20.dp)
    else RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomEnd = 20.dp, bottomStart = 6.dp)
    val bubbleColor = when {
        m.deleted -> colors.surfaceVariant.copy(alpha = 0.65f)
        mine -> colors.primary
        else -> colors.surfaceContainerHigh
    }
    val textColor = when {
        m.deleted -> colors.onSurfaceVariant
        mine -> colors.onPrimary
        else -> colors.onSurface
    }
    val body = when {
        m.deleted -> "消息已删除"
        m.kind == "text" || m.kind == "system" -> m.text
        m.kind == "file" -> {
            val name = m.filename.ifBlank { "文件" }
            val size = formatSize(m.size)
            if (size.isEmpty()) "[文件] $name" else "[文件] $name\n$size"
        }
        else -> m.preview()
    }
    val link = remember(body) {
        Regex("https?://[\\w\\-._~:/?#\\[\\]@!$&'()*+,;=%]+").find(body)?.value
    }
    if (m.kind == "system" && !m.deleted) {
        Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
            Surface(shape = RoundedCornerShape(12.dp), color = colors.surfaceVariant.copy(alpha = 0.7f)) {
                Text(
                    m.text, fontSize = 12.sp, color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }
        return
    }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start
    ) {
        Column(horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
            if (!mine && !m.deleted && showName) {
                Text(
                    m.nickname.ifBlank { "匿名" }, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                    color = avatarColor(m.nickname), modifier = Modifier.padding(start = 8.dp, bottom = 2.dp)
                )
            }
            Box {
                Column(
                    Modifier.widthIn(max = maxBubbleWidth)
                        .clip(shape)
                        .background(bubbleColor)
                        .combinedClickable(onClick = {}, onLongClick = { menu = true })
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    if (m.kind == "image" && !m.deleted) {
                        MessageImage(vm, m)
                    } else if (m.kind == "audio" && !m.deleted) {
                        AudioBubble(vm, m, textColor)
                    } else {
                        Text(body, fontSize = 15.sp, color = textColor, lineHeight = 21.sp)
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        clockText(m.created), fontSize = 10.sp,
                        color = textColor.copy(alpha = 0.65f),
                        modifier = Modifier.align(Alignment.End)
                    )
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (!m.deleted && link != null) {
                        DropdownMenuItem(
                            text = { Text("打开链接") },
                            onClick = {
                                menu = false
                                try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) }
                                catch (_: Exception) { vm.toast("没有可打开链接的应用") }
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("复制链接") },
                            onClick = {
                                menu = false
                                copyToClipboard(ctx, "轻聊链接", link)
                                vm.toast("已复制链接")
                            }
                        )
                    }
                    if (!m.deleted && body.isNotBlank()) {
                        DropdownMenuItem(
                            text = { Text("复制文字") },
                            onClick = {
                                copyToClipboard(ctx, "轻聊消息", body)
                                vm.toast("已复制消息")
                                menu = false
                            }
                        )
                    }
                    if (!m.deleted && m.kind != "text" && m.kind != "system") {
                        DropdownMenuItem(
                            text = { Text("保存到文件") },
                            onClick = {
                                menu = false
                                vm.saveMedia(m)
                            }
                        )
                    }
                    if (mine && !m.deleted) {
                        DropdownMenuItem(
                            text = { Text("删除消息", color = colors.error) },
                            onClick = {
                                menu = false
                                vm.deleteMessage(m)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MembersDialog(vm: MainViewModel, onClose: () -> Unit) {
    val names = vm.chatMemberNames
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("成员" + if (vm.chatMembers > 0) " · ${vm.chatMembers} 人" else "") },
        text = {
            if (names.isEmpty()) {
                Text(
                    "暂无成员信息" + if (vm.chatMembers > 0) "（当前 ${vm.chatMembers} 人在线）" else "",
                    color = colors.onSurfaceVariant, fontSize = 14.sp
                )
            } else {
                Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
                    names.forEach { name ->
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Avatar(name, 32.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(name, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("关闭") } }
    )
}

@Composable
private fun ChatSearchDialog(vm: MainViewModel, onJump: ((String) -> Unit)? = null, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var q by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<ChatMessage>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    fun runSearch() {
        val query = q.trim()
        if (query.isEmpty()) { error = "请输入搜索关键词"; return }
        loading = true
        error = null
        vm.searchMessages(query) { list, err ->
            loading = false
            if (err != null) {
                error = err
                results = null
            } else {
                results = list ?: emptyList()
                error = null
            }
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("搜索消息") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = q,
                        onValueChange = { q = it; error = null },
                        singleLine = true,
                        placeholder = { Text("输入关键词") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { runSearch() }),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = { runSearch() },
                        enabled = !loading && q.isNotBlank(),
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                    ) { Text("搜索") }
                }
                error?.let {
                    Text(
                        it, color = colors.error, fontSize = 12.sp,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
                if (loading) {
                    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    }
                }
                results?.let { list ->
                    if (list.isEmpty()) {
                        Text(
                            "没有找到相关消息", color = colors.onSurfaceVariant,
                            fontSize = 14.sp, modifier = Modifier.padding(top = 12.dp)
                        )
                    } else {
                        Column(
                            Modifier.fillMaxWidth().padding(top = 8.dp)
                                .heightIn(max = 300.dp).verticalScroll(rememberScrollState())
                        ) {
                            list.forEach { m ->
                                val body = if (m.deleted) "消息已删除" else if (m.kind == "text" || m.kind == "system") m.text else m.preview()
                                Column(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                        .clickable {
                                            if (onJump != null && vm.messages.any { it.id == m.id }) {
                                                onJump(m.id)
                                                onClose()
                                            } else if (!m.deleted && body.isNotBlank()) {
                                                copyToClipboard(ctx, "轻聊消息", body)
                                                vm.toast("已复制消息")
                                            }
                                        }
                                        .padding(horizontal = 8.dp, vertical = 6.dp)
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            m.nickname.ifBlank { "匿名" }, fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold, color = avatarColor(m.nickname),
                                            modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis
                                        )
                                        Text(timeText(m.created), fontSize = 11.sp, color = colors.onSurfaceVariant)
                                    }
                                    Spacer(Modifier.height(2.dp))
                                    Text(body, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.45f))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("关闭") } }
    )
}

@Composable
fun AddFriendDialog(vm: MainViewModel, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("添加好友") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Text("粘贴对方的好友码（QLF1. 开头）", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = text, onValueChange = { text = it; error = null },
                    label = { Text("好友码") }, singleLine = true,
                    shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
                TextButton(onClick = {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
                    if (clip.isNotBlank()) { text = clip; error = null } else error = "剪贴板为空"
                }) { Text("从剪贴板粘贴") }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                busy = true
                vm.addFriend(text) { e -> busy = false; error = e; if (e == null) onClose() }
            }, enabled = !busy) { Text("添加") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("取消") } }
    )
}

@Composable
fun MyCodeDialog(vm: MainViewModel, onClose: () -> Unit) {
    var code by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val ctx = LocalContext.current
    val colors = MaterialTheme.colorScheme
    LaunchedEffect(Unit) { vm.myFriendCode { c, e -> code = c; error = e } }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("我的好友码") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                if (error != null) Text(error!!, color = colors.error)
                else if (code == null) Text("正在生成…", color = colors.onSurfaceVariant)
                else {
                    Text("发给对方，让其在「联系人 → 添加好友」粘贴：", fontSize = 13.sp, color = colors.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        code!!, fontSize = 13.sp,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .background(colors.surfaceContainerHigh).padding(10.dp)
                    )
                    Spacer(Modifier.height(4.dp))
                    Row {
                        TextButton(onClick = {
                            copyToClipboard(ctx, "轻聊好友码", code!!)
                            vm.toast("已复制好友码")
                        }) { Text("复制好友码") }
                        TextButton(onClick = {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, "加我轻聊好友，好友码：${code}")
                            }
                            ctx.startActivity(Intent.createChooser(send, "分享好友码"))
                        }) { Text("分享") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("关闭") } }
    )
}

@Composable
fun NicknameDialog(vm: MainViewModel, onClose: () -> Unit) {
    var name by remember { mutableStateOf(vm.nickname) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("修改昵称") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it; error = null },
                    singleLine = true, label = { Text("昵称") },
                    shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val v = name.trim()
                if (v.isEmpty()) error = "请填写昵称"
                else vm.saveNickname(v) { e -> error = e; if (e == null) onClose() }
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("取消") } }
    )
}

@Composable
fun CreateRoomDialog(vm: MainViewModel, onClose: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("创建私人房间") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text("房间名称") }, singleLine = true,
                    shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = password, onValueChange = { password = it; error = null },
                    label = { Text("房间口令（至少 8 位）") }, singleLine = true,
                    shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (name.trim().isEmpty()) error = "请填写房间名称"
                else if (password.length < 8) error = "口令至少 8 个字符"
                else vm.createRoom(name.trim(), password) { e -> error = e; if (e == null) onClose() }
            }) { Text("创建") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("取消") } }
    )
}

@Composable
fun JoinRoomDialog(vm: MainViewModel, initialId: String = "", onClose: () -> Unit) {
    var id by remember { mutableStateOf(initialId) }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("通过房号加入") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = id, onValueChange = { id = it; error = null },
                    label = { Text("房号") }, singleLine = true,
                    shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = password, onValueChange = { password = it; error = null },
                    label = { Text("房间口令") }, singleLine = true,
                    shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val v = id.trim()
                if (!v.matches(Regex("[A-Za-z0-9-]{1,80}"))) error = "房号格式不正确"
                else if (password.isEmpty()) error = "请填写房间口令"
                else vm.joinRoom(v, password) { e -> error = e; if (e == null) onClose() }
            }) { Text("加入") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("取消") } }
    )
}

@Composable
fun PlusMenuDialog(choose: (String) -> Unit) {
    AlertDialog(
        onDismissRequest = { choose("") },
        title = { Text("新建") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                MenuRow("创建私人房间") { choose("createRoom") }
                MenuRow("通过房号加入") { choose("joinRoom") }
                MenuRow("添加好友") { choose("addFriend") }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = { choose("") }) { Text("取消") } }
    )
}

@Composable
fun ArchivedDialog(vm: MainViewModel, onClose: () -> Unit) {
    val list = vm.store.chats(true)
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("归档会话") },
        text = {
            if (list.isEmpty()) Text("暂无归档会话", color = MaterialTheme.colorScheme.onSurfaceVariant)
            else Column(Modifier.fillMaxWidth().heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
                list.forEach { c ->
                    MenuRow("恢复：" + c.name) { vm.setArchived(c, false); onClose() }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("关闭") } }
    )
}

@Composable
fun AboutDialog(onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("关于轻聊") },
        text = { Text("轻聊 ${BuildConfig.VERSION_NAME}\n\n全新 Compose 重写版。\n匿名不等于端到端加密，服务端会保存聊天内容。", lineHeight = 21.sp) },
        confirmButton = { TextButton(onClick = onClose) { Text("好的") } }
    )
}

@Composable
fun NoteDialog(vm: MainViewModel, roomId: String, onClose: () -> Unit) {
    var note by remember { mutableStateOf(vm.store.friendNote(roomId)) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("设置备注") },
        text = {
            OutlinedTextField(
                value = note, onValueChange = { note = it },
                singleLine = true, label = { Text("备注名（留空则显示原名）") },
                shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = { TextButton(onClick = { vm.setFriendNote(roomId, note.trim()); onClose() }) { Text("保存") } },
        dismissButton = { TextButton(onClick = onClose) { Text("取消") } }
    )
}


@Composable
private fun MessageImage(vm: MainViewModel, m: ChatMessage) {
    val roomId = vm.chat?.roomId ?: return
    var bitmap by remember(m.id) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var failed by remember(m.id) { mutableStateOf(false) }
    LaunchedEffect(m.id) {
        val bmp = withContext(Dispatchers.IO) {
            val bytes = vm.api.loadMedia(roomId, m.id) ?: return@withContext null
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }
        if (bmp != null) bitmap = bmp.asImageBitmap() else failed = true
    }
    var open by remember(m.id) { mutableStateOf(false) }
    when {
        bitmap != null -> Image(
            bitmap = bitmap!!, contentDescription = "图片消息",
            contentScale = ContentScale.Crop,
            modifier = Modifier.widthIn(max = 220.dp).heightIn(max = 260.dp).clip(RoundedCornerShape(12.dp))
                .clickable { open = true }
        )
        failed -> Text("[图片] 加载失败", fontSize = 14.sp)
        else -> Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(6.dp))
            Text("[图片]", fontSize = 14.sp)
        }
    }
    if (open && bitmap != null) {
        Dialog(onDismissRequest = { open = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().background(Color.Black).clickable { open = false }, contentAlignment = Alignment.Center) {
                Image(bitmap = bitmap!!, contentDescription = "图片消息大图", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}


@Composable
fun SignOutDialog(vm: MainViewModel, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("切换身份") },
        text = { Text("退出当前匿名身份并回到欢迎页？本地会话和好友通讯录会保留。") },
        confirmButton = {
            TextButton(onClick = { vm.signOut(); onClose() }) { Text("切换身份", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("取消") } }
    )
}


@Composable
private fun AudioBubble(vm: MainViewModel, m: ChatMessage, tint: Color) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var playing by remember(m.id) { mutableStateOf(false) }
    var loading by remember(m.id) { mutableStateOf(false) }
    var player by remember(m.id) { mutableStateOf<MediaPlayer?>(null) }
    fun stop() {
        try { player?.stop() } catch (_: Exception) {}
        try { player?.release() } catch (_: Exception) {}
        player = null; playing = false
    }
    DisposableEffect(m.id) { onDispose { stop() } }
    Row(
        Modifier.clip(RoundedCornerShape(12.dp)).clickable(enabled = !loading) {
            if (playing) { stop(); return@clickable }
            val roomId = vm.chat?.roomId ?: return@clickable
            loading = true
            scope.launch {
                val bytes = withContext(Dispatchers.IO) { vm.api.loadMedia(roomId, m.id) }
                if (bytes == null) { loading = false; vm.toast("语音加载失败"); return@launch }
                val file = File(ctx.cacheDir, "voice-${m.id}.m4a")
                val mp = withContext(Dispatchers.IO) {
                    file.writeBytes(bytes)
                    MediaPlayer().apply { setDataSource(file.absolutePath); prepare() }
                }
                loading = false
                mp.setOnCompletionListener { stop() }
                mp.start()
                player = mp; playing = true
            }
        }.padding(horizontal = 2.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(if (loading) "…" else if (playing) "⏸" else "▶", fontSize = 16.sp, color = tint)
        Spacer(Modifier.width(6.dp))
        Text(
            if (m.duration > 0) "语音 ${m.duration.toInt()}″" else "语音",
            fontSize = 15.sp, color = tint
        )
    }
}


private fun themeLabel(mode: Int): String = when (mode) {
    1 -> "浅色"
    2 -> "深色"
    else -> "跟随系统"
}

@Composable
fun ThemeDialog(vm: MainViewModel, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("外观") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                listOf(0 to "跟随系统", 1 to "浅色", 2 to "深色").forEach { (mode, label) ->
                    MenuRow(label + if (vm.themeMode == mode) "  ✓" else "") {
                        vm.changeThemeMode(mode)
                        onClose()
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("关闭") } }
    )
}


@Composable
fun ClearRoomsDialog(vm: MainViewModel, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("清理本地房间") },
        text = { Text("从本机会话列表移除所有私人房间记录（好友通讯录保留），不会删除服务器上的消息。") },
        confirmButton = {
            TextButton(onClick = { vm.clearLocalRooms(); vm.toast("已清理本地房间"); onClose() }) {
                Text("清理", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("取消") } }
    )
}
