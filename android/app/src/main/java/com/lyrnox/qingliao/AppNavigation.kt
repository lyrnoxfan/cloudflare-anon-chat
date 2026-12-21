package com.lyrnox.qingliao

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lyrnox.qingliao.core.ui.EmptyState
import com.lyrnox.qingliao.core.ui.PrimaryButton
import com.lyrnox.qingliao.core.ui.QingliaoIconButton
import com.lyrnox.qingliao.core.ui.QingliaoIcons
import com.lyrnox.qingliao.feature.auth.AuthRoute
import com.lyrnox.qingliao.feature.home.HomeActions
import com.lyrnox.qingliao.feature.home.HomeEvent
import com.lyrnox.qingliao.feature.home.HomeShell
import com.lyrnox.qingliao.feature.home.JoinRoomDialogContent
import com.lyrnox.qingliao.feature.home.WIDE_BREAKPOINT_DP
import com.lyrnox.qingliao.feature.home.rememberHomeViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 2.0 轻量路由模型（不引入 Navigation Compose）。 */
sealed interface AppRoute {
    data object Auth : AppRoute
    data object Home : AppRoute
    data class Chat(val roomId: String) : AppRoute
    data class Media(val target: MediaTarget) : AppRoute
}

/** 媒体查看目标；T4 的 MediaRef 落地后可直接映射。 */
data class MediaTarget(
    val roomId: String,
    val messageId: String,
    val kind: String = "image",
)

enum class HomeTab { CHATS, CONTACTS, SETTINGS }

/**
 * 全局导航壳状态：
 * - [route] 只在单栏模式表示 Auth / Home / Chat / Media；
 * - [activeRoomId] 是“当前聊天”的唯一事实源，宽屏双栏也依赖它；
 * - [mediaViewer] 为覆盖层，不销毁聊天状态；
 * - [pendingJoinRoom] 为深链待消费房号，登录后弹加入对话框；
 * - [storageReady] 由 T3 StorageGate 驱动，未就绪时展示启动页。
 */
data class AppShellState(
    val route: AppRoute = AppRoute.Auth,
    val tab: HomeTab = HomeTab.CHATS,
    val activeRoomId: String? = null,
    val mediaViewer: MediaTarget? = null,
    val pendingJoinRoom: String? = null,
    val storageReady: Boolean = false,
)

/**
 * 轻量 App 壳 ViewModel：只负责路由 / Tab / 当前会话 / 媒体覆盖 / 深链，
 * 不持有消息列表、输入框与上传状态。通过 SavedStateHandle 跨进程恢复。
 */
class AppShellViewModel(private val savedStateHandle: SavedStateHandle) : ViewModel() {

    private val _state = MutableStateFlow(restore())
    val state: StateFlow<AppShellState> = _state.asStateFlow()

    private fun restore(): AppShellState {
        val tab = HomeTab.entries.firstOrNull { it.name == savedStateHandle.get<String>(KEY_TAB) }
            ?: HomeTab.CHATS
        val activeRoom = savedStateHandle.get<String>(KEY_ACTIVE_ROOM)?.takeIf { it.isNotBlank() }
        val pending = savedStateHandle.get<String>(KEY_PENDING_JOIN)?.takeIf { it.isNotBlank() }
        val mediaRoom = savedStateHandle.get<String>(KEY_MEDIA_ROOM)
        val mediaMessage = savedStateHandle.get<String>(KEY_MEDIA_MSG)
        val media = if (!mediaRoom.isNullOrBlank() && !mediaMessage.isNullOrBlank()) {
            MediaTarget(
                roomId = mediaRoom,
                messageId = mediaMessage,
                kind = savedStateHandle.get<String>(KEY_MEDIA_KIND) ?: "image",
            )
        } else {
            null
        }
        return AppShellState(
            route = if (activeRoom != null) AppRoute.Chat(activeRoom) else AppRoute.Auth,
            tab = tab,
            activeRoomId = activeRoom,
            mediaViewer = media,
            pendingJoinRoom = pending,
            storageReady = false,
        )
    }

    fun setStorageReady(ready: Boolean) {
        update(_state.value.copy(storageReady = ready))
    }

    fun onAuthStateChanged(signedIn: Boolean) {
        val current = _state.value
        if (signedIn) {
            if (current.route == AppRoute.Auth) {
                update(current.copy(route = AppRoute.Home))
            }
        } else {
            update(current.copy(route = AppRoute.Auth, activeRoomId = null, mediaViewer = null))
        }
    }

    fun selectTab(tab: HomeTab) {
        val current = _state.value
        if (current.tab != tab) update(current.copy(tab = tab))
    }

    fun openConversation(roomId: String) {
        val id = roomId.trim()
        if (id.isEmpty()) return
        update(_state.value.copy(route = AppRoute.Chat(id), activeRoomId = id, mediaViewer = null))
    }

    fun closeConversation() {
        val current = _state.value
        update(current.copy(route = AppRoute.Home, activeRoomId = null, mediaViewer = null))
    }

    fun openMedia(target: MediaTarget) {
        update(_state.value.copy(mediaViewer = target))
    }

    fun closeMedia() {
        update(_state.value.copy(mediaViewer = null))
    }

    fun requestJoinRoom(roomId: String) {
        val id = roomId.trim()
        if (id.isEmpty()) return
        update(_state.value.copy(pendingJoinRoom = id))
    }

    fun consumePendingJoin() {
        update(_state.value.copy(pendingJoinRoom = null))
    }

    /** 宽度跨越 840dp 断点时同步 route：宽屏始终 Home 双栏，窄屏有聊天则落 Chat。 */
    fun onWideChanged(wide: Boolean) {
        val current = _state.value
        if (wide) {
            if (current.route is AppRoute.Chat) {
                update(current.copy(route = AppRoute.Home))
            }
        } else {
            val room = current.activeRoomId
            if (room != null && current.route != AppRoute.Chat(room)) {
                update(current.copy(route = AppRoute.Chat(room)))
            }
        }
    }

    private fun update(next: AppShellState) {
        _state.value = next
        savedStateHandle[KEY_TAB] = next.tab.name
        savedStateHandle[KEY_ACTIVE_ROOM] = next.activeRoomId
        savedStateHandle[KEY_PENDING_JOIN] = next.pendingJoinRoom
        savedStateHandle[KEY_MEDIA_ROOM] = next.mediaViewer?.roomId
        savedStateHandle[KEY_MEDIA_MSG] = next.mediaViewer?.messageId
        savedStateHandle[KEY_MEDIA_KIND] = next.mediaViewer?.kind
    }

    private companion object {
        const val KEY_TAB = "shell_tab"
        const val KEY_ACTIVE_ROOM = "shell_active_room"
        const val KEY_PENDING_JOIN = "shell_pending_join"
        const val KEY_MEDIA_ROOM = "shell_media_room"
        const val KEY_MEDIA_MSG = "shell_media_message"
        const val KEY_MEDIA_KIND = "shell_media_kind"
    }
}

/**
 * 2.0 统一 App 壳：启动恢复 / 欢迎登录 / 三 Tab 首页 / 全屏聊天 / 宽屏双栏 / 媒体覆盖 / 深链。
 *
 * 过渡期通过 [MainViewModel] 与现有 AppUI 对话框适配；
 * T7–T10 落地后可直接注入 [contactsPane]、[settingsPane]、[chatPane]、[mediaViewer] 插槽。
 */
@Composable
fun QingliaoAppShell(
    mainViewModel: MainViewModel = viewModel(),
    shellViewModel: AppShellViewModel = viewModel(),
    contactsPane: (@Composable (onOpenConversation: (String) -> Unit) -> Unit)? = null,
    settingsPane: (@Composable (onOpenConversation: (String) -> Unit) -> Unit)? = null,
    chatPane: (@Composable (roomId: String, showBack: Boolean, onBack: () -> Unit) -> Unit)? = null,
    mediaViewer: (@Composable (target: MediaTarget, onClose: () -> Unit) -> Unit)? = null,
    awaitStorageReady: (suspend () -> Boolean)? = null,
) {
    val state by shellViewModel.state.collectAsState()
    val signedIn = mainViewModel.signedIn
    val configuration = LocalConfiguration.current
    val wide = configuration.screenWidthDp >= WIDE_BREAKPOINT_DP
    val homeViewModel = rememberHomeViewModel(mainViewModel)
    val homeState by homeViewModel.state.collectAsState()
    val context = LocalContext.current
    val appContext = context.applicationContext
    val container = remember(appContext) { (appContext as? QingliaoApplication)?.container }
    var appDialog by remember { mutableStateOf<String?>(null) }
    var storageFailure by remember { mutableStateOf<String?>(null) }
    var storageRetry by remember { mutableStateOf(0) }

    // storageReady 只由 StorageGate / AppContainer 驱动（含失败重试），不再默认 true。
    LaunchedEffect(container, storageRetry) {
        shellViewModel.setStorageReady(false)
        storageFailure = null
        val ready = try {
            when {
                awaitStorageReady != null -> awaitStorageReady()
                container != null -> {
                    // 首次等待 StorageGate 迁移结果；失败重试时调用容器 retryMigration() 重新迁移。
                    val result = if (storageRetry > 0) {
                        container.retryMigration()
                    } else {
                        container.storageReady.await()
                    }
                    result.ready
                }
                // 无 2.0 容器的预览/测试环境：由当前启动流程显式放行。
                else -> true
            }
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (_: Exception) {
            false
        }
        shellViewModel.setStorageReady(ready)
        if (!ready) storageFailure = "本地数据准备失败，请重试"
    }

    LaunchedEffect(signedIn) { shellViewModel.onAuthStateChanged(signedIn) }
    LaunchedEffect(wide) { shellViewModel.onWideChanged(wide) }

    // 深链：未登录时保留，登录后自动弹出加入房间对话框（契约 §2.4）。
    LaunchedEffect(mainViewModel.pendingJoinRoom, signedIn) {
        val pending = mainViewModel.pendingJoinRoom
        if (signedIn && !pending.isNullOrBlank()) shellViewModel.requestJoinRoom(pending)
    }

    // 与旧 MainViewModel.chat 同步：ChatScreen 内部返回或从归档打开会话时，路由随之更新。
    val openedRoomId = mainViewModel.chat?.roomId
    LaunchedEffect(openedRoomId) {
        if (openedRoomId != null) {
            if (state.activeRoomId != openedRoomId) shellViewModel.openConversation(openedRoomId)
        } else if (state.activeRoomId != null) {
            shellViewModel.closeConversation()
        }
    }

    LaunchedEffect(mainViewModel.notice) {
        mainViewModel.notice?.let {
            android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show()
            mainViewModel.clearNotice()
        }
    }

    val openConversation: (String) -> Unit = { roomId ->
        val id = roomId.trim()
        val target = mainViewModel.conversations.firstOrNull { it.roomId == id }
            ?: mainViewModel.friends.firstOrNull { it.roomId == id }
            ?: if (id == Store.LOBBY_ID) {
                Conversation(Store.LOBBY_ID, Store.LOBBY_NAME, "lobby")
            } else {
                Conversation(id, "聊天", "room")
            }
        val opened = mainViewModel.chat
        if (opened?.roomId != target.roomId || opened.kind != target.kind) {
            mainViewModel.openChat(target)
        }
        shellViewModel.openConversation(target.roomId)
    }

    val closeConversation: () -> Unit = {
        mainViewModel.closeChat()
        shellViewModel.closeConversation()
    }

    val homeActions = HomeActions(
        submitCreateRoom = homeViewModel::createRoom,
        submitJoinRoom = homeViewModel::joinRoom,
        submitAddFriend = homeViewModel::addFriend,
        loadMyFriendCode = homeViewModel::myFriendCode,
        saveFriendNote = homeViewModel::saveFriendNote,
        onEditNickname = { appDialog = "nickname" },
        onOpenArchived = { appDialog = "archived" },
        onChooseTheme = { appDialog = "theme" },
        onSignOut = { appDialog = "signOut" },
        onAbout = { appDialog = "about" },
        onClearLocalRooms = { appDialog = "clearRooms" },
    )

    Box(Modifier.fillMaxSize()) {
        when {
            !state.storageReady -> AppBootScreen(
                error = storageFailure,
                onRetry = if (storageFailure != null) {
                    { storageRetry += 1 }
                } else null,
            )
            !signedIn -> AuthRoute(onAuthenticated = { shellViewModel.onAuthStateChanged(true) })
            else -> {
                val effectiveRoute = if (state.route == AppRoute.Auth) AppRoute.Home else state.route
                val activeRoom = state.activeRoomId

                if (wide) {
                    if (activeRoom != null) {
                        BackHandler { closeConversation() }
                    }
                    HomeShell(
                        state = homeState,
                        activeTab = state.tab,
                        onTabSelected = shellViewModel::selectTab,
                        onEvent = homeViewModel::onEvent,
                        onOpenConversation = openConversation,
                        actions = homeActions,
                        selectedRoomId = activeRoom,
                        detail = if (activeRoom != null) {
                            {
                                val pane = chatPane
                                if (pane != null) {
                                    pane(activeRoom, false, closeConversation)
                                } else {
                                    DefaultChatPane(mainViewModel, activeRoom, showBack = false, onBack = closeConversation)
                                }
                            }
                        } else null,
                        wide = true,
                        contactsContent = contactsPane?.let { pane -> { pane(openConversation) } },
                        settingsContent = settingsPane?.let { pane -> { pane(openConversation) } },
                    )
                } else if (effectiveRoute is AppRoute.Chat && activeRoom != null) {
                    BackHandler { closeConversation() }
                    val pane = chatPane
                    if (pane != null) {
                        pane(activeRoom, true, closeConversation)
                    } else {
                        DefaultChatPane(mainViewModel, activeRoom, showBack = true, onBack = closeConversation)
                    }
                } else {
                    HomeShell(
                        state = homeState,
                        activeTab = state.tab,
                        onTabSelected = shellViewModel::selectTab,
                        onEvent = homeViewModel::onEvent,
                        onOpenConversation = openConversation,
                        actions = homeActions,
                        selectedRoomId = null,
                        wide = false,
                        contactsContent = contactsPane?.let { pane -> { pane(openConversation) } },
                        settingsContent = settingsPane?.let { pane -> { pane(openConversation) } },
                    )
                }
            }
        }

        if (state.storageReady && signedIn) {
            state.mediaViewer?.let { target ->
                Dialog(
                    onDismissRequest = { shellViewModel.closeMedia() },
                    properties = DialogProperties(
                        usePlatformDefaultWidth = false,
                        decorFitsSystemWindows = false,
                    ),
                ) {
                    if (mediaViewer != null) {
                        mediaViewer(target) { shellViewModel.closeMedia() }
                    } else {
                        DefaultMediaPlaceholder(target) { shellViewModel.closeMedia() }
                    }
                }
            }

            state.pendingJoinRoom?.let { pending ->
                JoinRoomDialogContent(
                    initialRoomId = pending,
                    onDismiss = {
                        shellViewModel.consumePendingJoin()
                        mainViewModel.pendingJoinRoom = null
                    },
                    onJoined = { roomId ->
                        shellViewModel.consumePendingJoin()
                        mainViewModel.pendingJoinRoom = null
                        openConversation(roomId)
                    },
                    submit = { roomId, password, done ->
                        mainViewModel.joinRoom(roomId, password) { error ->
                            done(if (error == null) roomId else null, error)
                        }
                    },
                )
            }
        }
    }

    // 我的 Tab 的二级对话框复用现有 AppUI 对话框，避免过渡期重复实现。
    val dialogKey = appDialog
    when {
        dialogKey == null -> Unit
        dialogKey == "nickname" -> NicknameDialog(mainViewModel) { appDialog = null }
        dialogKey == "archived" -> ArchivedDialog(mainViewModel) { appDialog = null }
        dialogKey == "theme" -> ThemeDialog(mainViewModel) { appDialog = null }
        dialogKey == "signOut" -> SignOutDialog(mainViewModel) { appDialog = null }
        dialogKey == "about" -> AboutDialog { appDialog = null }
        dialogKey == "clearRooms" -> ClearRoomsDialog(mainViewModel) { appDialog = null }
        dialogKey.startsWith("note:") -> NoteDialog(mainViewModel, dialogKey.removePrefix("note:")) { appDialog = null }
    }
}

@Composable
private fun AppBootScreen(
    error: String? = null,
    onRetry: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    0f to colors.primaryContainer.copy(alpha = 0.85f),
                    0.5f to colors.background,
                    1f to colors.background,
                )
            )
            .systemBarsPadding(),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = Color.Transparent,
                shadowElevation = 10.dp,
                modifier = Modifier.size(84.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Brush.linearGradient(listOf(colors.primary, colors.tertiary))),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = QingliaoIcons.Send,
                        contentDescription = null,
                        tint = colors.onPrimary,
                        modifier = Modifier.size(38.dp),
                    )
                }
            }
            Spacer(Modifier.height(18.dp))
            Text("轻聊", fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp, color = colors.onBackground)
            Spacer(Modifier.height(18.dp))
            if (error == null) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp, color = colors.primary)
                Spacer(Modifier.height(10.dp))
                Text("正在准备本地数据…", fontSize = 13.sp, color = colors.onSurfaceVariant)
            } else {
                Text(
                    text = error,
                    fontSize = 13.sp,
                    color = colors.error,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 24.dp),
                )
                if (onRetry != null) {
                    Spacer(Modifier.height(14.dp))
                    PrimaryButton(text = "重试", onClick = onRetry)
                }
            }
        }
    }
}

/**
 * 过渡期默认聊天 Pane：复用 1.3.3 的 ChatScreen。
 * T7/T8 落地后通过 QingliaoAppShell(chatPane = { ... }) 注入新 ChatPane。
 */
@Composable
private fun DefaultChatPane(
    mainViewModel: MainViewModel,
    roomId: String,
    showBack: Boolean,
    onBack: () -> Unit,
) {
    val opened = mainViewModel.chat
    if (opened != null && opened.roomId == roomId) {
        ChatScreen(mainViewModel)
        return
    }
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .padding(16.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (showBack) {
                QingliaoIconButton(
                    icon = QingliaoIcons.Back,
                    contentDescription = "返回",
                    onClick = onBack,
                )
            }
            Text(
                text = "聊天",
                fontSize = 21.sp,
                fontWeight = FontWeight.Bold,
                color = colors.onSurface,
                modifier = Modifier.padding(start = 4.dp),
            )
        }
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
        ) {
            EmptyState(
                title = "正在打开会话…",
                subtitle = "会话内容由聊天模块加载。",
                icon = QingliaoIcons.List,
                action = if (showBack) {
                    { PrimaryButton(text = "返回首页", onClick = onBack) }
                } else null,
            )
        }
    }
}

@Composable
private fun DefaultMediaPlaceholder(target: MediaTarget, onClose: () -> Unit) {
    Surface(color = Color.Black, modifier = Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().systemBarsPadding()) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    imageVector = QingliaoIcons.Info,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(42.dp),
                )
                Spacer(Modifier.height(16.dp))
                Text("媒体查看", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "图片 / 视频查看器由媒体模块接入。",
                    color = Color.White.copy(alpha = 0.7f),
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                )
            }
            QingliaoIconButton(
                icon = QingliaoIcons.Close,
                contentDescription = "关闭媒体",
                onClick = onClose,
                tint = Color.White,
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
            )
        }
    }
}
