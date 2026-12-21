package com.lyrnox.qingliao.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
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
import com.lyrnox.qingliao.data.model.MediaRef
import com.lyrnox.qingliao.feature.chat.ChatViewModel
import com.lyrnox.qingliao.feature.chat.RepositoryChatRuntime
import com.lyrnox.qingliao.feature.chat.ui.ChatRoute
import com.lyrnox.qingliao.feature.contacts.ContactsPane
import com.lyrnox.qingliao.feature.home.JoinRoomDialogContent
import com.lyrnox.qingliao.feature.media.MediaViewer
import com.lyrnox.qingliao.feature.settings.SettingsPane
import com.lyrnox.qingliao.ui.auth.RepositoryAuthRoute
import com.lyrnox.qingliao.ui.home.RepositoryChatsPane
import com.lyrnox.qingliao.ui.navigation.AppShellState
import com.lyrnox.qingliao.ui.navigation.AppShellViewModel
import com.lyrnox.qingliao.ui.navigation.BootState
import com.lyrnox.qingliao.ui.navigation.HomeTab

/**
 * 2.0 统一 App 壳（T6）：
 * - 启动迁移（StorageGate / AppContainer.storageReady）与迁移失败阻断页；
 * - AuthRepository.authState 驱动欢迎页 ↔ 首页；登录入口走 RepositoryAuthRoute（不创建旧 MainViewModel）；
 * - 手机单栏：底部三 Tab 首页 + 全屏聊天；宽屏（≥ 840dp）：导航栏 + 列表 + 右栏聊天双栏；
 * - 三 Tab 注入 RepositoryChatsPane / ContactsPane / SettingsPane；聊天注入 RepositoryChatRuntime + ChatViewModel；
 * - 媒体查看为全窗口 Dialog 覆盖层；深链 pendingJoinRoom 走 JoinRoomDialogContent（ChatRepository.joinRoom）；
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
            Dialog(
                onDismissRequest = viewModel::closeMedia,
                properties = DialogProperties(
                    usePlatformDefaultWidth = false,
                    decorFitsSystemWindows = false,
                    dismissOnClickOutside = false,
                ),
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
                RepositoryChatPane(
                    container = container,
                    chatScope = viewModel.chatScope,
                    roomId = roomId,
                    chatEpoch = state.chatEpoch,
                    showBack = false,
                    onBack = viewModel::closeConversation,
                    onOpenMedia = viewModel::openMedia,
                )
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
            Avatar(name = nickname.ifBlank { "轻聊" }, size = 40.dp)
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
    // 每次进入聊天使用独立 epoch：新 Controller/ViewModel，避免复用已 release 的房间状态。
    val factory = remember(container, roomId, chatEpoch) {
        RepositoryChatRuntime.factory(container.chatRepository, roomId, chatScope)
    }
    val chatViewModel: ChatViewModel = viewModel(
        key = "repo_chat:$roomId:$chatEpoch",
        factory = factory,
    )
    // 离开聊天页（返回/切换会话/销毁）时释放 Socket、落盘草稿并关闭房间；
    // 旋转/配置变更不释放，保持 Socket 与草稿状态（ARCHITECTURE §3.5.5）。
    val activity = LocalContext.current as? Activity
    DisposableEffect(chatViewModel, activity) {
        onDispose {
            if (activity?.isChangingConfigurations != true) {
                chatViewModel.release()
            }
        }
    }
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
    )
}
