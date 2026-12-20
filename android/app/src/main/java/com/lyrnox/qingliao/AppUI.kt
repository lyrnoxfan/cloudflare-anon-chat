package com.lyrnox.qingliao

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import java.text.SimpleDateFormat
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

@Composable
fun Avatar(name: String, size: Dp = 44.dp) {
    val initial = name.trim().take(1).uppercase().ifEmpty { "?" }
    Box(
        modifier = Modifier.size(size).clip(CircleShape).background(avatarColor(name)),
        contentAlignment = Alignment.Center
    ) { Text(initial, color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.38f).sp) }
}

@Composable
fun UnreadBadge(count: Int) {
    Text(
        text = if (count > 99) "99+" else "$count",
        color = Color.White,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.primary)
            .padding(horizontal = 6.dp, vertical = 2.dp)
    )
}

@Composable
fun QingliaoApp(vm: MainViewModel = viewModel()) {
    val ctx = LocalContext.current
    LaunchedEffect(vm.notice) {
        vm.notice?.let { android.widget.Toast.makeText(ctx, it, android.widget.Toast.LENGTH_SHORT).show(); vm.clearNotice() }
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
}

@Composable
fun WelcomeScreen(vm: MainViewModel) {
    var name by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(modifier = Modifier.size(72.dp).clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center) { Text("聊", color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Bold) }
        Spacer(Modifier.height(20.dp))
        Text("轻聊", fontSize = 32.sp, fontWeight = FontWeight.Bold)
        Text("匿名聊天 · 好友通讯录", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
        Spacer(Modifier.height(28.dp))
        OutlinedTextField(
            value = name, onValueChange = { name = it; error = null },
            label = { Text("昵称") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            isError = error != null, supportingText = error?.let { { Text(it) } }
        )
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = {
                val v = name.trim()
                if (v.isEmpty()) error = "请填写昵称" else if (!busy) {
                    busy = true
                    vm.signIn(v) { e -> busy = false; error = e }
                }
            },
            enabled = !busy, modifier = Modifier.fillMaxWidth().height(48.dp)
        ) { Text(if (busy) "进入中…" else "进入轻聊") }
        Text("昵称不是账号，可以重名", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp,
            modifier = Modifier.padding(top = 12.dp))
    }
}

@Composable
fun HomeScreen(vm: MainViewModel) {
    var dialog by remember { mutableStateOf("") }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { HomeTopBar(vm) { dialog = "plusMenu" } },
        bottomBar = {
            val unread = vm.conversations.sumOf { it.unread }
            NavigationBar {
                NavigationBarItem(selected = vm.tab == 0, onClick = { vm.tab = 0 },
                    icon = { BadgedBox(badge = { if (unread > 0) Badge { Text(if (unread > 99) "99+" else "$unread") } }) { Text("💬") } },
                    label = { Text("聊天") })
                NavigationBarItem(selected = vm.tab == 1, onClick = { vm.tab = 1 },
                    icon = { Text("👥") }, label = { Text("联系人") })
                NavigationBarItem(selected = vm.tab == 2, onClick = { vm.tab = 2 },
                    icon = { Text("👤") }, label = { Text("我的") })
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
        else -> if (dialog.startsWith("noteFor:")) NoteDialog(vm, dialog.removePrefix("noteFor:")) { dialog = "" }
    }
}

@Composable
fun HomeTopBar(vm: MainViewModel, onPlus: () -> Unit) {
    Column(modifier = Modifier.background(MaterialTheme.colorScheme.surface)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(vm.nickname.ifBlank { "轻聊" }, 38.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("轻聊", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text(vm.nickname.ifBlank { "未设置昵称" }, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("＋", fontSize = 26.sp, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.primaryContainer)
                    .padding(horizontal = 12.dp, vertical = 2.dp).clickable { onPlus() })
        }
        OutlinedTextField(
            value = vm.query, onValueChange = { vm.query = it },
            placeholder = { Text("搜索会话、好友") }, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
        )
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
    val q = vm.query.trim().lowercase()
    val list = vm.conversations.filter {
        (filter == 0 || (filter == 1 && it.unread > 0) || (filter == 2 && it.kind == "room")) &&
            (q.isEmpty() || (it.name + " " + it.preview).lowercase().contains(q))
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
            FilterChip(selected = filter == 0, onClick = { filter = 0 }, label = { Text("全部") }, modifier = Modifier.padding(end = 6.dp))
            FilterChip(selected = filter == 1, onClick = { filter = 1 }, label = { Text("未读") }, modifier = Modifier.padding(end = 6.dp))
            FilterChip(selected = filter == 2, onClick = { filter = 2 }, label = { Text("房间") })
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { onDialog("createRoom") }) { Text("新建") }
        }
        if (list.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(if (q.isEmpty()) "还没有会话" else "没有找到会话", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                items(list, key = { it.roomId }) { c ->
                    ConversationRow(c, onClick = { vm.openChat(c) }, onLongClick = { menuFor = c })
                    HorizontalDivider(Modifier.padding(start = 70.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                }
            }
        }
    }
    menuFor?.let { ConversationMenu(vm, it) { menuFor = null } }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ConversationRow(c: Conversation, onClick: () -> Unit, onLongClick: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Avatar(c.name, 46.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(c.name, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(c.preview.ifBlank { if (c.kind == "lobby") "公开大厅 · 所有在线的人" else "暂无消息" },
                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(timeText(c.time), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (c.unread > 0) { Spacer(Modifier.height(3.dp)); UnreadBadge(c.unread) }
        }
    }
}

@Composable
fun ConversationMenu(vm: MainViewModel, c: Conversation, onClose: () -> Unit) {
    AlertDialog(onDismissRequest = onClose, confirmButton = {}, title = { Text(c.name) }, text = {
        Column {
            TextButton(onClick = { vm.setPinned(c, !c.pinned); onClose() }) { Text(if (c.pinned) "取消置顶" else "置顶会话") }
            TextButton(onClick = { vm.setMuted(c, !c.muted); onClose() }) { Text(if (c.muted) "取消免打扰" else "消息免打扰") }
            TextButton(onClick = { vm.markRead(c); onClose() }) { Text("标为已读") }
            TextButton(onClick = { vm.setArchived(c, !c.archived); onClose() }) { Text(if (c.archived) "取消归档" else "归档会话") }
            TextButton(onClick = { vm.removeConversation(c); onClose() }) { Text("删除会话") }
        }
    })
}

@Composable
fun ContactsTab(vm: MainViewModel, onDialog: (String) -> Unit) {
    var menuFor by remember { mutableStateOf<Conversation?>(null) }
    val q = vm.query.trim().lowercase()
    val list = vm.friends.filter { q.isEmpty() || it.name.lowercase().contains(q) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(12.dp)) {
            Button(onClick = { onDialog("addFriend") }, modifier = Modifier.weight(1f)) { Text("添加好友") }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = { onDialog("myCode") }, modifier = Modifier.weight(1f)) { Text("我的好友码") }
        }
        Text("好友 · ${vm.friends.size}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp))
        if (list.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(if (q.isEmpty()) "还没有好友，粘贴好友码添加" else "没有找到好友", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                items(list, key = { it.roomId }) { f ->
                    ConversationRow(f, onClick = { vm.openChat(f) }, onLongClick = { menuFor = f })
                    HorizontalDivider(Modifier.padding(start = 70.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                }
            }
        }
    }
    menuFor?.let { f ->
        AlertDialog(onDismissRequest = { menuFor = null }, confirmButton = {}, title = { Text(f.name) }, text = {
            Column {
                TextButton(onClick = { onDialog("noteFor:" + f.roomId); menuFor = null }) { Text("设置备注") }
                TextButton(onClick = { vm.setPinned(f, !f.pinned); menuFor = null }) { Text(if (f.pinned) "取消置顶" else "置顶") }
                TextButton(onClick = { vm.setMuted(f, !f.muted); menuFor = null }) { Text(if (f.muted) "取消免打扰" else "免打扰") }
                TextButton(onClick = { vm.removeFriend(f.roomId); menuFor = null }) { Text("删除好友") }
            }
        })
    }
}

@Composable
fun MeTab(vm: MainViewModel, onDialog: (String) -> Unit) {
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Avatar(vm.nickname.ifBlank { "我" }, 76.dp)
            Spacer(Modifier.height(10.dp))
            Text(vm.nickname.ifBlank { "未设置昵称" }, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text("ID #" + vm.identity.take(8).ifEmpty { "--------" }, fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            Stat("好友", vm.friends.size.toString())
            Stat("未读", vm.conversations.sumOf { it.unread }.toString())
            Stat("归档", vm.archivedCount.toString())
        }
        Spacer(Modifier.height(12.dp))
        MeRow("修改昵称") { onDialog("nickname") }
        MeRow("我的好友码") { onDialog("myCode") }
        MeRow("归档会话") { onDialog("archived") }
        MeRow("全部标为已读") { vm.markAllRead() }
        MeRow("关于轻聊 " + BuildConfig.VERSION_NAME) { onDialog("about") }
    }
}

@Composable
private fun Stat(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surface).padding(18.dp, 10.dp)) {
        Text(value, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MeRow(label: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 14.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 15.sp, modifier = Modifier.weight(1f))
        Text("›", fontSize = 20.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
}

@Composable
fun ChatScreen(vm: MainViewModel) {
    val c = vm.chat ?: return
    val state = rememberLazyListState()
    LaunchedEffect(vm.messages.size) { if (vm.messages.isNotEmpty()) state.animateScrollToItem(vm.messages.size - 1) }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { vm.closeChat() }) { Text("←", fontSize = 26.sp) }
                Avatar(c.name, 36.dp)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(c.name, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(vm.chatStatus + if (vm.chatMembers > 0) " · ${vm.chatMembers} 人在线" else "", fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        bottomBar = {
            Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(value = vm.chatInput, onValueChange = { vm.chatInput = it; vm.sendTyping() },
                    placeholder = { Text("说点什么…") }, modifier = Modifier.weight(1f), maxLines = 4)
                Spacer(Modifier.width(6.dp))
                Button(onClick = { vm.sendMessage() }, enabled = vm.chatInput.isNotBlank() && !vm.chatSending) { Text("发送") }
            }
        }
    ) { inner ->
        Column(Modifier.fillMaxSize().padding(inner)) {
            vm.chatError?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(8.dp)) }
            if (vm.chatStatus.startsWith("已断开") || vm.chatStatus.contains("重连")) {
                Text(vm.chatStatus, color = MaterialTheme.colorScheme.error, fontSize = 12.sp, modifier = Modifier.padding(6.dp))
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 10.dp), state = state) {
                if (vm.chatLoading) item { Text("加载中…", modifier = Modifier.padding(8.dp)) }
                if (vm.messages.isNotEmpty()) item {
                    TextButton(onClick = { vm.loadMore() }) { Text("加载更早消息") }
                }
                items(vm.messages, key = { it.id }) { m ->
                    ChatBubble(vm, m)
                }
                item { if (vm.chatTyping.isNotEmpty()) Text(vm.chatTyping, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}

@Composable
private fun ChatBubble(vm: MainViewModel, m: ChatMessage) {
    val mine = m.mine
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
        Column(horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
            if (!mine) Text(m.nickname, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Box(Modifier.clip(RoundedCornerShape(16.dp))
                .background(if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                .padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text(if (m.deleted) "消息已删除" else if (m.kind == "text") m.text else m.preview(),
                    fontSize = 15.sp,
                    color = if (m.deleted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
            }
            Text(timeText(m.created), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun AddFriendDialog(vm: MainViewModel, onClose: () -> Unit) {
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = onClose, title = { Text("添加好友") },
        text = { Column { Text("粘贴对方的好友码（QLF1. 开头）"); OutlinedTextField(text, { text = it }, label = { Text("好友码") }, singleLine = true); error?.let { Text(it, color = MaterialTheme.colorScheme.error) } } },
        confirmButton = { TextButton(onClick = { busy = true; vm.addFriend(text) { e -> busy = false; error = e; if (e == null) onClose() } }, enabled = !busy) { Text("添加") } },
        dismissButton = { TextButton(onClick = onClose) { Text("取消") } })
}

@Composable
fun MyCodeDialog(vm: MainViewModel, onClose: () -> Unit) {
    var code by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { vm.myFriendCode { c, e -> code = c; error = e } }
    AlertDialog(onDismissRequest = onClose, title = { Text("我的好友码") },
        text = {
            Column {
                if (error != null) Text(error!!, color = MaterialTheme.colorScheme.error)
                else if (code == null) Text("正在生成…")
                else {
                    Text("发给对方，让其在「联系人 → 添加好友」粘贴：")
                    Text(code!!, fontSize = 13.sp, modifier = Modifier.padding(8.dp).background(MaterialTheme.colorScheme.surfaceVariant).padding(8.dp))
                    TextButton(onClick = {
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("轻聊好友码", code)); vm.toast("已复制好友码")
                    }) { Text("复制好友码") }
                }
            }
        }, confirmButton = { TextButton(onClick = onClose) { Text("关闭") } })
}

@Composable
fun NicknameDialog(vm: MainViewModel, onClose: () -> Unit) {
    var name by remember { mutableStateOf(vm.nickname) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = onClose, title = { Text("修改昵称") },
        text = { Column { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("昵称") }); error?.let { Text(it, color = MaterialTheme.colorScheme.error) } } },
        confirmButton = { TextButton(onClick = { vm.saveNickname(name.trim()) { e -> error = e; if (e == null) onClose() } }) { Text("保存") } },
        dismissButton = { TextButton(onClick = onClose) { Text("取消") } })
}

@Composable
fun CreateRoomDialog(vm: MainViewModel, onClose: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = onClose, title = { Text("创建私人房间") },
        text = { Column { OutlinedTextField(name, { name = it }, label = { Text("房间名称") }, singleLine = true); OutlinedTextField(password, { password = it }, label = { Text("房间口令（至少 8 位）") }, singleLine = true); error?.let { Text(it, color = MaterialTheme.colorScheme.error) } } },
        confirmButton = { TextButton(onClick = { if (password.length < 8) error = "口令至少 8 个字符" else vm.createRoom(name.trim(), password) { e -> error = e; if (e == null) onClose() } }) { Text("创建") } },
        dismissButton = { TextButton(onClick = onClose) { Text("取消") } })
}

@Composable
fun JoinRoomDialog(vm: MainViewModel, onClose: () -> Unit) {
    var id by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = onClose, title = { Text("通过房号加入") },
        text = { Column { OutlinedTextField(id, { id = it }, label = { Text("房号") }, singleLine = true); OutlinedTextField(password, { password = it }, label = { Text("房间口令") }, singleLine = true); error?.let { Text(it, color = MaterialTheme.colorScheme.error) } } },
        confirmButton = { TextButton(onClick = { vm.joinRoom(id.trim(), password) { e -> error = e; if (e == null) onClose() } }) { Text("加入") } },
        dismissButton = { TextButton(onClick = onClose) { Text("取消") } })
}

@Composable
fun PlusMenuDialog(choose: (String) -> Unit) {
    AlertDialog(onDismissRequest = { choose("") }, title = { Text("新建") }, text = {
        Column {
            TextButton(onClick = { choose("createRoom") }) { Text("创建私人房间") }
            TextButton(onClick = { choose("joinRoom") }) { Text("通过房号加入") }
            TextButton(onClick = { choose("addFriend") }) { Text("添加好友") }
        }
    }, confirmButton = {}, dismissButton = { TextButton(onClick = { choose("") }) { Text("取消") } })
}

@Composable
fun ArchivedDialog(vm: MainViewModel, onClose: () -> Unit) {
    val list = vm.store.chats(true)
    AlertDialog(onDismissRequest = onClose, title = { Text("归档会话") }, text = {
        if (list.isEmpty()) Text("暂无归档会话") else Column {
            list.forEach { c -> TextButton(onClick = { vm.setArchived(c, false); onClose() }) { Text("恢复：" + c.name) } }
        }
    }, confirmButton = { TextButton(onClick = onClose) { Text("关闭") } })
}

@Composable
fun AboutDialog(onClose: () -> Unit) {
    AlertDialog(onDismissRequest = onClose, title = { Text("关于轻聊") },
        text = { Text("轻聊 ${BuildConfig.VERSION_NAME}\n\n全新 Compose 重写版。\n匿名不等于端到端加密，服务端会保存聊天内容。") },
        confirmButton = { TextButton(onClick = onClose) { Text("好的") } })
}


@Composable
fun NoteDialog(vm: MainViewModel, roomId: String, onClose: () -> Unit) {
    var note by remember { mutableStateOf(vm.store.friendNote(roomId)) }
    AlertDialog(onDismissRequest = onClose, title = { Text("设置备注") },
        text = { OutlinedTextField(note, { note = it }, singleLine = true, label = { Text("备注名（留空则显示原名）") }) },
        confirmButton = { TextButton(onClick = { vm.setFriendNote(roomId, note.trim()); onClose() }) { Text("保存") } },
        dismissButton = { TextButton(onClick = onClose) { Text("取消") } })
}
