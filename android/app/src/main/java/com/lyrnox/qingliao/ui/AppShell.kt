package com.lyrnox.qingliao.ui

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lyrnox.qingliao.QingliaoApplication
import com.lyrnox.qingliao.core.AppContainer
import com.lyrnox.qingliao.core.ui.Avatar
import com.lyrnox.qingliao.core.ui.ConnectionBanner
import com.lyrnox.qingliao.core.ui.EmptyState
import com.lyrnox.qingliao.core.ui.ErrorState
import com.lyrnox.qingliao.core.ui.LoadingState
import com.lyrnox.qingliao.core.ui.QingliaoIcons
import com.lyrnox.qingliao.data.model.AuthState
import com.lyrnox.qingliao.data.model.MediaRef
import com.lyrnox.qingliao.feature.call.CallOverlay
import com.lyrnox.qingliao.feature.call.CallSession
import com.lyrnox.qingliao.feature.call.CallUiState
import com.lyrnox.qingliao.feature.call.RemoteCallVideo
import com.lyrnox.qingliao.feature.chat.ChatViewModel
import com.lyrnox.qingliao.feature.chat.RepositoryChatRuntime
import com.lyrnox.qingliao.feature.chat.ui.ChatRoute
import com.lyrnox.qingliao.feature.chat.ui.ChatUiMessage
import com.lyrnox.qingliao.feature.chat.ui.formatFileSize
import com.lyrnox.qingliao.feature.contacts.ContactsPane
import com.lyrnox.qingliao.feature.home.JoinRoomDialogContent
import com.lyrnox.qingliao.feature.media.ExoPlayerAudioEngine
import com.lyrnox.qingliao.feature.media.ImageLoader
import com.lyrnox.qingliao.feature.media.MediaViewer
import com.lyrnox.qingliao.feature.media.VoiceMessageButton
import com.lyrnox.qingliao.feature.media.VoicePlaybackController
import com.lyrnox.qingliao.feature.media.VoiceRecorder
import com.lyrnox.qingliao.feature.media.formatPlaybackTime
import com.lyrnox.qingliao.feature.settings.SettingsPane
import com.lyrnox.qingliao.ui.auth.RepositoryAuthRoute
import com.lyrnox.qingliao.ui.home.RepositoryChatsPane
import com.lyrnox.qingliao.ui.navigation.AppShellState
import com.lyrnox.qingliao.ui.navigation.AppShellViewModel
import com.lyrnox.qingliao.ui.navigation.BootState
import com.lyrnox.qingliao.ui.navigation.HomeTab
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.core.content.ContextCompat
import java.io.File
import org.json.JSONObject
import org.webrtc.EglBase
import org.webrtc.VideoTrack

/**
 * 2.0 统一 App 壳（T6）：
 * - 启动迁移（StorageGate / AppContainer.storageReady）与迁移失败阻断页；
 * - AuthRepository.authState 驱动欢迎页 ↔ 首页；登录入口走 RepositoryAuthRoute（不创建旧 MainViewModel）；
 * - 手机单栏：底部三 Tab 首页 + 全屏聊天；宽屏（≥ 840dp）：导航栏 + 列表 + 右栏聊天双栏；
 * - 三 Tab 注入 RepositoryChatsPane / ContactsPane / SettingsPane；聊天注入 RepositoryChatRuntime + ChatViewModel；
 * - 媒体查看为 Activity 内全屏覆盖层；深链 pendingJoinRoom 走 JoinRoomDialogContent（ChatRepository.joinRoom）；
 * - 返回键顺序：媒体 → 聊天 → 首页；宽屏保留当前聊天，仅清空右栏。
 */
@Composable
fun AppShell(
    viewModel: AppShellViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val container = remember(context) {
        (context.applicationContext as QingliaoApplication).container
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        val wide = maxWidth >= WIDE_BREAKPOINT_DP.dp
        LaunchedEffect(wide) { viewModel.onWideChanged(wide) }

        when {
            !state.storageReady -> {
                if (state.bootState == BootState.FAILED) {
                    MigrationFailedScreen(
                        canRetry = state.canRetryMigration,
                        onRetry = viewModel::retryMigration,
                    )
                } else {
                    BootScreen("正在准备本地数据…")
                }
            }

            state.authRestoring -> BootScreen("正在恢复会话…")

            !state.signedIn -> {
                AuthScreenWithNotice(
                    notice = state.authNotice,
                    container = container,
                    authEpoch = state.authEpoch,
                    onAuthenticated = viewModel::onAuthenticated,
                )
            }

            else -> {
                val activeRoom = state.activeRoomId
                when {
                    wide -> WideHome(
                        state = state,
                        viewModel = viewModel,
                        container = container,
                    )
                    activeRoom != null -> {
                        BackHandler { viewModel.closeConversation() }
                        Surface(
                            modifier = Modifier.fillMaxSize(),
                            color = MaterialTheme.colorScheme.background,
                        ) {
                            key(activeRoom, state.chatEpoch) {
                                RepositoryChatPane(
                                    container = container,
                                    chatScope = viewModel.chatScope,
                                    roomId = activeRoom,
                                    chatEpoch = state.chatEpoch,
                                    showBack = true,
                                    onBack = viewModel::closeConversation,
                                    onOpenMedia = viewModel::openMedia,
                                )
                            }
                        }
                    }
                    else -> NarrowHome(
                        state = state,
                        viewModel = viewModel,
                    )
                }
            }
        }

        // 媒体查看覆盖层：不销毁聊天状态；返回键先关媒体。
        val media = state.mediaViewer
        if (media != null && state.storageReady && state.signedIn) {
            val mediaFocus = remember { FocusRequester() }
            val focusManager = LocalFocusManager.current
            val keyboard = LocalSoftwareKeyboardController.current
            LaunchedEffect(media) {
                focusManager.clearFocus(force = true)
                keyboard?.hide()
                mediaFocus.requestFocus()
            }
            Box(
                Modifier.fillMaxSize().background(Color.Black)
                    .focusRequester(mediaFocus).focusable()
                    .pointerInput(Unit) {
                        // 保留子控件手势，在 Final 阶段消费空白区事件，防止穿透聊天。
                        awaitPointerEventScope {
                            while (true) {
                                awaitPointerEvent(PointerEventPass.Final).changes.forEach { it.consume() }
                            }
                        }
                    },
            ) {
                MediaViewer(
                    ref = media,
                    onClose = viewModel::closeMedia,
                    fileLoader = container.mediaRepository.fileLoader,
                )
            }
        }

        // 深链加入房间：已登录后消费 pendingJoinRoom；取消即清除，不重复弹出。
        val pendingJoin = state.pendingJoinRoom
        if (state.storageReady && state.signedIn && pendingJoin != null) {
            JoinRoomDialogContent(
                initialRoomId = pendingJoin,
                onDismiss = viewModel::consumePendingJoin,
                onJoined = { joinedRoomId ->
                    viewModel.consumePendingJoin()
                    viewModel.openConversation(joinedRoomId)
                },
                submit = { roomId, password, onDone ->
                    viewModel.joinRoom(roomId, password, onDone)
                },
            )
        }
    }
}

private const val WIDE_BREAKPOINT_DP = 840

private val HomeTab.label: String
    get() = when (this) {
        HomeTab.CHATS -> "聊天"
        HomeTab.CONTACTS -> "联系人"
        HomeTab.SETTINGS -> "我的"
    }

private val HomeTab.subtitle: String
    get() = when (this) {
        HomeTab.CHATS -> "会话与消息"
        HomeTab.CONTACTS -> "好友与好友码"
        HomeTab.SETTINGS -> "资料与设置"
    }

private fun HomeTab.icon() = when (this) {
    HomeTab.CHATS -> QingliaoIcons.List
    HomeTab.CONTACTS -> QingliaoIcons.Person
    HomeTab.SETTINGS -> QingliaoIcons.Settings
}

// ---------------------------------------------------------------------- 启动 / 登录

@Composable
private fun BootScreen(text: String) {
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
            Box(
                modifier = Modifier
                    .size(84.dp)
                    .clip(RoundedCornerShape(28.dp))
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
            Spacer(Modifier.height(18.dp))
            Text(
                text = "轻聊",
                fontSize = 30.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 3.sp,
                color = colors.onBackground,
            )
            Spacer(Modifier.height(18.dp))
            LoadingState(text = text)
        }
    }
}

@Composable
private fun MigrationFailedScreen(canRetry: Boolean, onRetry: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .systemBarsPadding()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            ErrorState(
                message = "本地数据升级失败",
                onRetry = if (canRetry) onRetry else null,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = "旧数据已保留，请重试或重启应用。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun AuthScreenWithNotice(
    notice: String?,
    container: AppContainer,
    authEpoch: Int,
    onAuthenticated: () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        RepositoryAuthRoute(
            container = container,
            authEpoch = authEpoch,
            onAuthenticated = onAuthenticated,
        )
        if (!notice.isNullOrBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            ) {
                Text(
                    text = notice,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }
    }
}

// ---------------------------------------------------------------------- 首页

@Composable
private fun NarrowHome(
    state: AppShellState,
    viewModel: AppShellViewModel,
) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            AppTopBar(tab = state.tab, nickname = state.nickname)
        },
        bottomBar = {
            AppBottomBar(
                activeTab = state.tab,
                unreadTotal = state.unreadTotal,
                onTabSelected = viewModel::selectTab,
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            MigrationBanner(state = state, viewModel = viewModel)
            Box(Modifier.fillMaxSize()) {
                HomeTabContent(tab = state.tab, onOpenConversation = viewModel::openConversation)
            }
        }
    }
}

@Composable
private fun WideHome(
    state: AppShellState,
    viewModel: AppShellViewModel,
    container: AppContainer,
) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxSize().background(colors.background)) {
        AppNavigationRail(
            activeTab = state.tab,
            unreadTotal = state.unreadTotal,
            onTabSelected = viewModel::selectTab,
        )
        VerticalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
        Surface(
            color = colors.surface,
            modifier = Modifier.width(360.dp).fillMaxHeight(),
        ) {
            Column(Modifier.fillMaxSize()) {
                AppTopBar(tab = state.tab, nickname = state.nickname)
                MigrationBanner(state = state, viewModel = viewModel)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    HomeTabContent(tab = state.tab, onOpenConversation = viewModel::openConversation)
                }
            }
        }
        VerticalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .background(colors.surfaceContainerLowest),
        ) {
            val roomId = state.activeRoomId
            if (roomId != null) {
                BackHandler { viewModel.closeConversation() }
                key(roomId, state.chatEpoch) {
                    RepositoryChatPane(
                        container = container,
                        chatScope = viewModel.chatScope,
                        roomId = roomId,
                        chatEpoch = state.chatEpoch,
                        showBack = false,
                        onBack = viewModel::closeConversation,
                        onOpenMedia = viewModel::openMedia,
                    )
                }
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    EmptyState(
                        title = "选择一个会话开始聊天",
                        subtitle = "从左侧列表选择会话，消息会显示在这里。",
                        icon = QingliaoIcons.List,
                    )
                }
            }
        }
    }
}

@Composable
private fun MigrationBanner(state: AppShellState, viewModel: AppShellViewModel) {
    val notice = state.migrationNotice ?: return
    ConnectionBanner(
        text = notice,
        actionLabel = if (state.canRetryMigration) "重试" else "知道了",
        onAction = {
            if (state.canRetryMigration) viewModel.retryMigration() else viewModel.dismissMigrationNotice()
        },
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

@Composable
private fun HomeTabContent(tab: HomeTab, onOpenConversation: (String) -> Unit) {
    when (tab) {
        HomeTab.CHATS -> RepositoryChatsPane(onOpenConversation = onOpenConversation)
        HomeTab.CONTACTS -> ContactsPane(onOpenConversation = onOpenConversation)
        HomeTab.SETTINGS -> SettingsPane(onOpenConversation = onOpenConversation)
    }
}

@Composable
private fun AppTopBar(tab: HomeTab, nickname: String) {
    val colors = MaterialTheme.colorScheme
    Surface(
        color = colors.surface,
        contentColor = colors.onSurface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .heightIn(min = 64.dp)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Avatar(name = nickname.ifBlank { "轻聊" }, size = 40.dp, useUserAvatar = true)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (tab == HomeTab.CHATS) "轻聊" else tab.label,
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (tab == HomeTab.CHATS) {
                        nickname.ifBlank { "未设置昵称" }
                    } else {
                        tab.subtitle
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun AppBottomBar(
    activeTab: HomeTab,
    unreadTotal: Int,
    onTabSelected: (HomeTab) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    NavigationBar(
        containerColor = colors.surface,
        tonalElevation = 3.dp,
    ) {
        HomeTab.entries.forEach { tab ->
            val selected = tab == activeTab
            NavigationBarItem(
                selected = selected,
                onClick = { onTabSelected(tab) },
                icon = {
                    BadgedBox(
                        badge = {
                            if (tab == HomeTab.CHATS && unreadTotal > 0) {
                                Badge(
                                    containerColor = colors.error,
                                    contentColor = colors.onError,
                                ) {
                                    Text(if (unreadTotal > 99) "99+" else unreadTotal.toString())
                                }
                            }
                        },
                    ) {
                        Icon(
                            imageVector = tab.icon(),
                            contentDescription = null,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                },
                label = { Text(tab.label) },
            )
        }
    }
}

@Composable
private fun AppNavigationRail(
    activeTab: HomeTab,
    unreadTotal: Int,
    onTabSelected: (HomeTab) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    NavigationRail(
        containerColor = colors.surface,
        modifier = Modifier.fillMaxHeight().width(84.dp),
    ) {
        Spacer(Modifier.height(8.dp))
        HomeTab.entries.forEach { tab ->
            val selected = tab == activeTab
            NavigationRailItem(
                selected = selected,
                onClick = { onTabSelected(tab) },
                modifier = Modifier.padding(vertical = 4.dp),
                icon = {
                    BadgedBox(
                        badge = {
                            if (tab == HomeTab.CHATS && unreadTotal > 0) {
                                Badge(
                                    containerColor = colors.error,
                                    contentColor = colors.onError,
                                ) {
                                    Text(if (unreadTotal > 99) "99+" else unreadTotal.toString())
                                }
                            }
                        },
                    ) {
                        Icon(
                            imageVector = tab.icon(),
                            contentDescription = null,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                },
                label = { Text(tab.label) },
            )
        }
    }
}

// ---------------------------------------------------------------------- 聊天 / 媒体

@Composable
private fun RepositoryChatPane(
    container: AppContainer,
    chatScope: kotlinx.coroutines.CoroutineScope,
    roomId: String,
    chatEpoch: Int,
    showBack: Boolean,
    onBack: () -> Unit,
    onOpenMedia: (MediaRef) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // 每次进入聊天使用独立 epoch：新 Controller/ViewModel，避免复用已 release 的房间状态。
    val factory = remember(container, roomId, chatEpoch) {
        RepositoryChatRuntime.factory(container.chatRepository, roomId, chatScope)
    }
    val chatViewModel: ChatViewModel = viewModel(
        key = "repo_chat:$roomId:$chatEpoch",
        factory = factory,
    )
    val activity = context as? Activity
    DisposableEffect(chatViewModel, activity) {
        onDispose {
            if (activity?.isChangingConfigurations != true) {
                chatViewModel.release()
            }
        }
    }

    // 语音气泡内播放：全局单播放，不跳转全屏。
    val voiceController = remember(container, roomId) {
        VoicePlaybackController(
            scope = scope,
            resolveFile = { room, messageId ->
                loadVoiceFile(container, room, messageId)
            },
            engineFactory = { ExoPlayerAudioEngine(context) },
        )
    }
    DisposableEffect(voiceController) {
        onDispose { voiceController.release() }
    }

    // 录音：最长 60 秒，停止后自动上传为语音消息。
    val recorder = remember { VoiceRecorder(context) }
    var recording by remember { mutableStateOf(false) }
    var recordSeconds by remember { mutableIntStateOf(0) }
    var recordStartedAt by remember { mutableLongStateOf(0L) }
    val finishRecording: (Boolean) -> Unit = { cancelled ->
        if (recording) {
            val result = if (cancelled) {
                recorder.cancel()
                null
            } else {
                recorder.stop()
            }
            recording = false
            recordSeconds = 0
            if (cancelled) {
                // 取消不发送。
            } else if (result == null) {
                Toast.makeText(context, "录音时间太短", Toast.LENGTH_SHORT).show()
            } else {
                val (file, seconds) = result
                scope.launch {
                    val prepared = container.mediaRepository.prepareRecording(file, seconds).getOrNull()
                    if (prepared == null) {
                        Toast.makeText(context, "语音处理失败", Toast.LENGTH_SHORT).show()
                    } else {
                        val sent = container.chatRepository.sendAttachment(roomId, prepared)
                        if (sent.isFailure) {
                            Toast.makeText(context, sent.exceptionOrNull()?.message ?: "语音发送失败", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
    }
    val startRecording: () -> Unit = {
        val started = recorder.start()
        started.fold(
            onSuccess = {
                recording = true
                recordSeconds = 0
                recordStartedAt = SystemClock.elapsedRealtime()
            },
            onFailure = { Toast.makeText(context, it.message ?: "无法开始录音", Toast.LENGTH_SHORT).show() },
        )
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startRecording() else Toast.makeText(context, "需要麦克风权限才能录音", Toast.LENGTH_SHORT).show()
    }
    var showAttachMenu by remember { mutableStateOf(false) }
    val attachPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                val prepared = container.mediaRepository.prepareFromUri(uri).getOrNull()
                if (prepared == null) {
                    Toast.makeText(context, "无法读取文件", Toast.LENGTH_SHORT).show()
                } else {
                    val sent = container.chatRepository.sendAttachment(roomId, prepared)
                    if (sent.isFailure) {
                        Toast.makeText(context, sent.exceptionOrNull()?.message ?: "发送失败", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }
    LaunchedEffect(recording) {
        if (!recording) return@LaunchedEffect
        while (recording) {
            delay(200)
            recordSeconds = ((SystemClock.elapsedRealtime() - recordStartedAt) / 1000L).toInt().coerceAtLeast(0)
            if (recordSeconds >= 60) {
                finishRecording(false)
                break
            }
        }
    }
    DisposableEffect(Unit) {
        onDispose { recorder.cancel() }
    }

    var callSession by remember { mutableStateOf<CallSession?>(null) }
    var localCallTrack by remember { mutableStateOf<VideoTrack?>(null) }
    var localCallEgl by remember { mutableStateOf<EglBase.Context?>(null) }
    var remoteCallVideo by remember { mutableStateOf<RemoteCallVideo?>(null) }
    var pendingCall by remember { mutableStateOf<JSONObject?>(null) }
    var pendingCallKind by remember { mutableStateOf("audio") }
    var pendingCallId by remember { mutableStateOf<String?>(null) }
    val authState by container.authRepository.authState.collectAsStateWithLifecycle()
    val selfId = (authState as? AuthState.SignedIn)?.profile?.id.orEmpty()

    val beginCall: (String, String?) -> Unit = { callKind, existingCallId ->
        val session = CallSession(context, container.api, roomId, selfId, callKind, callIdOrNull = existingCallId)
        session.listener = object : CallSession.Listener {
            override fun onLocalVideo(track: VideoTrack?, eglContext: EglBase.Context?) {
                localCallTrack = track
                localCallEgl = eglContext
            }
            override fun onRemoteVideo(video: RemoteCallVideo?) {
                remoteCallVideo = video
            }
        }
        callSession = session
        pendingCall = null
        pendingCallId = null
        session.start()
    }
    val callPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        if (grants.values.all { it }) beginCall(pendingCallKind, pendingCallId)
        else Toast.makeText(context, "需要麦克风/摄像头权限才能通话", Toast.LENGTH_SHORT).show()
    }
    val requestCall: (String, String?) -> Unit = { callKind, existingCallId ->
        scope.launch {
            var kindToUse = callKind
            var idToUse = existingCallId
            if (idToUse == null) {
                val existing = runCatching {
                    container.api.callApi(roomId, "call-state", null, null).optJSONObject("call")
                }.getOrNull()
                if (existing != null && existing.optString("id").isNotEmpty()) {
                    kindToUse = existing.optString("kind", callKind).ifBlank { callKind }
                    idToUse = existing.optString("id")
                }
            }
            pendingCallKind = kindToUse
            pendingCallId = idToUse
            val needed = if (kindToUse == "video") {
                arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
            } else arrayOf(Manifest.permission.RECORD_AUDIO)
            val missing = needed.filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
            if (missing.isEmpty()) beginCall(kindToUse, idToUse) else callPermissions.launch(missing.toTypedArray())
        }
    }
    val currentCall by rememberUpdatedState(callSession)
    DisposableEffect(Unit) { onDispose { currentCall?.stop() } }

    LaunchedEffect(roomId, chatEpoch) {
        while (isActive) {
            if (callSession == null) {
                try {
                    val call = container.api.callApi(roomId, "call-state", null, null).optJSONObject("call")
                    if (call != null && call.optBoolean("invited") && !call.optBoolean("joined")) pendingCall = call
                    else pendingCall = null
                } catch (_: Throwable) {
                    // 房间可能未启用通话或暂时离线，忽略轮询错误。
                }
            }
            delay(3000)
        }
    }

    Box(Modifier.fillMaxSize()) {
    ChatRoute(
        viewModel = chatViewModel,
        showBack = showBack,
        onBack = onBack,
        onOpenMedia = { message ->
            if (message.id.isNotBlank()) {
                onOpenMedia(
                    MediaRef(
                        roomId = message.roomId.ifBlank { roomId },
                        messageId = message.id,
                        kind = message.kind.ifBlank { "image" },
                    )
                )
            }
        },
        mediaContent = { message ->
            ChatMediaContent(
                container = container,
                message = message,
                fallbackRoomId = roomId,
                voiceController = voiceController,
                onOpenMedia = { m ->
                    if (m.id.isNotBlank()) {
                        onOpenMedia(MediaRef(m.roomId.ifBlank { roomId }, m.id, m.kind.ifBlank { "image" }))
                    }
                },
            )
        },
        onAttachClick = { showAttachMenu = true },
        onMicClick = {
            if (recording) {
                finishRecording(false)
            } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                startRecording()
            } else {
                micPermission.launch(Manifest.permission.RECORD_AUDIO)
            }
        },
        onStopRecording = { finishRecording(false) },
        onCancelRecording = { finishRecording(true) },
        onShareRoom = {
            val link = if (roomId == "lobby") "https://chat.lyrnox.com/" else "https://chat.lyrnox.com/?room=$roomId"
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("轻聊房间", link))
            Toast.makeText(context, "房间链接已复制", Toast.LENGTH_SHORT).show()
        },
        onVoiceCall = { requestCall("audio", null) },
        onVideoCall = { requestCall("video", null) },
        recording = recording,
        recordSeconds = recordSeconds,
    )
    }

    if (showAttachMenu) {
        AlertDialog(
            onDismissRequest = { showAttachMenu = false },
            title = { Text("发送内容") },
            text = {
                Column(Modifier.fillMaxWidth()) {
                    listOf(
                        "图片" to "image/*",
                        "视频" to "video/*",
                        "文件" to "*/*",
                    ).forEach { (label, mime) ->
                        TextButton(
                            onClick = {
                                showAttachMenu = false
                                attachPicker.launch(mime)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(label) }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAttachMenu = false }) { Text("取消") }
            },
        )
    }

    val invite = pendingCall
    if (invite != null && callSession == null) {
        val inviteKind = invite.optString("kind", "audio")
        AlertDialog(
            onDismissRequest = {},
            title = { Text(if (inviteKind == "video") "视频通话邀请" else "语音通话邀请") },
            text = { Text("房间里有新的通话邀请，是否接听？") },
            confirmButton = {
                TextButton(onClick = {
                    val id = invite.optString("id")
                    pendingCall = null
                    requestCall(inviteKind, id)
                }) { Text("接听") }
            },
            dismissButton = {
                TextButton(onClick = {
                    val id = invite.optString("id")
                    pendingCall = null
                    scope.launch {
                        runCatching {
                            container.api.callApi(roomId, "call-decline", JSONObject().put("callId", id), null)
                        }
                    }
                }) { Text("拒绝") }
            },
        )
    }
    val activeCall = callSession
    if (activeCall != null) {
        ActiveCallOverlay(
            session = activeCall,
            peerName = "通话中的房间",
            localTrack = localCallTrack,
            localEgl = localCallEgl,
            remoteVideo = remoteCallVideo,
            onEnd = {
                activeCall.stop()
                callSession = null
                localCallTrack = null
                localCallEgl = null
                remoteCallVideo = null
            },
        )
    }
}

@Composable
private fun ActiveCallOverlay(
    session: CallSession,
    peerName: String,
    localTrack: VideoTrack?,
    localEgl: EglBase.Context?,
    remoteVideo: RemoteCallVideo?,
    onEnd: () -> Unit,
) {
    val state by session.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.phase) {
        if (state.phase == com.lyrnox.qingliao.feature.call.CallPhase.ENDED) {
            delay(900)
            onEnd()
        }
    }
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnClickOutside = false,
        ),
    ) {
        CallOverlay(
            state = state,
            peerName = peerName,
            localTrack = localTrack,
            localEgl = localEgl,
            remoteVideo = remoteVideo,
            onToggleMic = { session.toggleMic() },
            onToggleCamera = { session.toggleCamera() },
            onEnd = onEnd,
        )
    }
}

/** 语音文件加载统一走媒体缓存；缓存层自身在 IO 线程执行下载与写盘。 */
private suspend fun loadVoiceFile(
    container: AppContainer,
    roomId: String,
    messageId: String,
): Result<File> = container.mediaRepository.ensureCached(roomId, messageId, "audio")

@Composable
private fun ChatMediaContent(
    container: AppContainer,
    message: ChatUiMessage,
    fallbackRoomId: String,
    voiceController: VoicePlaybackController,
    onOpenMedia: (ChatUiMessage) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val tint = if (message.mine) colors.onPrimary else colors.onSurface
    val room = message.roomId.ifBlank { fallbackRoomId }
    if (message.isOutbox || message.id.isBlank()) {
        ChatMediaSlotCard(
            title = when (message.kind) {
                "audio" -> "语音消息"
                "image" -> "图片"
                "video" -> "视频"
                "file" -> message.filename.ifBlank { "文件" }
                else -> "媒体"
            },
            subtitle = message.localError ?: "正在发送…",
            tint = tint,
            onClick = {},
        )
        return
    }
    if (message.kind == "audio" && message.mime.isBlank() && message.size <= 0L) {
        ChatMediaSlotCard(title = "语音消息", subtitle = "语音文件不可用", tint = tint, onClick = {})
        return
    }
    when (message.kind) {
        "audio" -> VoiceMessageButton(
            controller = voiceController,
            roomId = room,
            messageId = message.id,
            durationSeconds = message.duration,
            tint = tint,
        )
        "image" -> ChatImageThumbnail(container, message, room, onOpenMedia)
        "video" -> ChatVideoThumbnail(container, message, room, onOpenMedia)
        "file" -> ChatMediaSlotCard(
            title = message.filename.ifBlank { "文件" },
            subtitle = listOf(formatFileSize(message.size), "点击查看").filter { it.isNotBlank() }.joinToString(" · "),
            tint = tint,
            onClick = { onOpenMedia(message) },
        )
        else -> ChatMediaSlotCard("媒体", "点击查看", tint) { onOpenMedia(message) }
    }
}

@Composable
private fun ChatMediaSlotCard(title: String, subtitle: String, tint: Color, onClick: () -> Unit) {
    Column(
        Modifier.widthIn(max = 220.dp).clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Text(title, color = tint, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (subtitle.isNotBlank()) Text(subtitle, color = tint.copy(alpha = 0.72f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ChatImageThumbnail(
    container: AppContainer,
    message: ChatUiMessage,
    roomId: String,
    onOpenMedia: (ChatUiMessage) -> Unit,
) {
    var bitmap by remember(message.id) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(message.id) { mutableStateOf(false) }
    LaunchedEffect(message.id, roomId) {
        val result = withContext(Dispatchers.IO) {
            val file = container.mediaRepository.ensureCached(roomId, message.id, "image").getOrNull()
            if (file != null) ImageLoader.decodeSampled(file, 720) else null
        }
        if (result != null) bitmap = result else failed = true
    }
    Box(
        Modifier.width(220.dp).height(170.dp).clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable { onOpenMedia(message) },
        contentAlignment = Alignment.Center,
    ) {
        val bmp = bitmap
        when {
            bmp != null -> Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "图片消息，点击查看大图",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            failed -> Text("[图片] 加载失败，点击查看", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            else -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        }
    }
}

@Composable
private fun ChatVideoThumbnail(
    container: AppContainer,
    message: ChatUiMessage,
    roomId: String,
    onOpenMedia: (ChatUiMessage) -> Unit,
) {
    var bitmap by remember(message.id) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(message.id) { mutableStateOf(false) }
    var durationMs by remember(message.id) {
        mutableLongStateOf((message.duration * 1000.0).toLong().coerceAtLeast(0L))
    }
    LaunchedEffect(message.id, roomId) {
        val result = withContext(Dispatchers.IO) {
            val file = container.mediaRepository.ensureCached(roomId, message.id, "video").getOrNull()
                ?: return@withContext null
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(file.absolutePath)
                val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 0L
                val original = retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST)
                val scaled = original?.let { frame ->
                    val maxSide = maxOf(frame.width, frame.height)
                    if (maxSide <= 720) frame else {
                        val scale = 720f / maxSide.toFloat()
                        Bitmap.createScaledBitmap(
                            frame,
                            (frame.width * scale).toInt().coerceAtLeast(1),
                            (frame.height * scale).toInt().coerceAtLeast(1),
                            true,
                        ).also { if (it !== frame) frame.recycle() }
                    }
                }
                scaled to duration
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { retriever.release() }
            }
        }
        if (result != null) {
            bitmap = result.first
            if (result.second > 0L) durationMs = result.second
            failed = result.first == null
        } else {
            failed = true
        }
    }
    Box(
        Modifier.width(220.dp).height(170.dp).clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF182321))
            .clickable { onOpenMedia(message) },
        contentAlignment = Alignment.Center,
    ) {
        val bmp = bitmap
        when {
            bmp != null -> Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "视频预览，点击播放",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            failed -> Text("视频 · 点击播放", color = Color.White.copy(alpha = 0.86f), fontSize = 13.sp)
            else -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = Color.White)
        }
        Box(
            Modifier.size(48.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.48f)),
            contentAlignment = Alignment.Center,
        ) {
            Text("▶", color = Color.White, fontSize = 18.sp)
        }
        Text(
            text = if (durationMs > 0L) formatPlaybackTime(durationMs) else "视频",
            color = Color.White,
            fontSize = 11.sp,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(8.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(Color.Black.copy(alpha = 0.55f))
                .padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}
