package com.lyrnox.qingliao.feature.chat.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lyrnox.qingliao.data.ChatRepository
import com.lyrnox.qingliao.feature.chat.ChatUiEvent
import com.lyrnox.qingliao.feature.chat.ChatViewModel
import com.lyrnox.qingliao.feature.chat.RepositoryChatRuntime
import kotlinx.coroutines.CoroutineScope

/**
 * 聊天页装配入口：把 T6 [ChatViewModel] 接到 T7 [ChatPane]。
 *
 * 运行时由宿主注入（2.0 新 ChatRepository 运行时构造的 ChatController / ChatViewModel）；
 * 本文件不创建 LegacyChatBackend、不读写旧 Cookie、不直接接触 Repository / Context（仅 Toast 用 applicationContext）。
 *
 * 负责：
 * - 收集 `state`（collectAsStateWithLifecycle）并映射为 UI 状态；
 * - 收集一次性事件（Toast、ScrollToMessage → [ChatJumpTarget]）；
 * - 绑定前后台生命周期（onStart / onStop，控制后台宽限与重连）；
 * - 把 UI 回调桥接到 `ChatEvent`。
 *
 * @param roomKind 会话类型 "lobby" / "room" / "friend"；房间 id 为 "lobby" 时强制按大厅处理，避免传错。
 * @param mediaContent 可选媒体插槽（T8 富媒体组件）；不传则用内置占位卡片。
 * @param onOpenMedia 点击图片/视频/语音/文件时上抛完整消息；宿主一行映射到
 *   `MediaRef(roomId, messageId, kind)` 或 T8 的 `MediaViewerRequest`（见 [toMediaRefOrNull]）。
 */
@Composable
fun ChatRoute(
    viewModel: ChatViewModel,
    showBack: Boolean,
    onBack: () -> Unit,
    onOpenMedia: (ChatUiMessage) -> Unit,
    modifier: Modifier = Modifier,
    roomKind: String = "",
    mediaContent: (@Composable (ChatUiMessage) -> Unit)? = null,
    onSaveMedia: (ChatUiMessage) -> Unit = {},
    onAttachClick: () -> Unit = {},
    onMicClick: () -> Unit = {},
    onStopRecording: () -> Unit = {},
    onCancelRecording: () -> Unit = {},
    onShareRoom: () -> Unit = {},
    onVoiceCall: () -> Unit = {},
    onVideoCall: () -> Unit = {},
    recording: Boolean = false,
    recordSeconds: Int = 0,
) {
    val runtimeState by viewModel.state.collectAsStateWithLifecycle()
    val effectiveRoomKind = if (runtimeState.roomId == "lobby") "lobby" else roomKind.ifBlank { "room" }
    // 草稿/连接态每秒变化时复用已映射消息列表，避免整表重建导致输入和发送卡顿。
    val uiMessages = remember(runtimeState.messages, runtimeState.roomId) {
        runtimeState.messages.map { it.toUiMessage(fallbackRoomId = runtimeState.roomId) }
    }
    val state = remember(runtimeState, effectiveRoomKind, recording, recordSeconds, uiMessages) {
        runtimeState.toUiState(
            effectiveRoomKind,
            recording = recording,
            recordSeconds = recordSeconds,
            precomputedMessages = uiMessages,
        )
    }
    val context = LocalContext.current
    var jumpTarget by remember(viewModel.roomId) { mutableStateOf<ChatJumpTarget?>(null) }
    var jumpToken by remember(viewModel.roomId) { mutableLongStateOf(0L) }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is ChatUiEvent.Toast -> {
                    Toast.makeText(context.applicationContext, event.message, Toast.LENGTH_SHORT).show()
                }
                is ChatUiEvent.ScrollToMessage -> {
                    if (event.foundInLoaded) {
                        jumpToken += 1L
                        jumpTarget = ChatJumpTarget(event.messageId, jumpToken)
                    } else {
                        Toast.makeText(
                            context.applicationContext,
                            "该消息不在当前已加载记录中",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
                ChatUiEvent.ScrollToBottom -> Unit
            }
        }
    }

    // 旋转/恢复后若仍带 focusedMessageId，重新定位并高亮一次。
    LaunchedEffect(runtimeState.focusedMessageId) {
        val id = runtimeState.focusedMessageId
        if (!id.isNullOrBlank()) {
            jumpToken += 1L
            jumpTarget = ChatJumpTarget(id, jumpToken)
        }
    }

    LifecycleStartEffect(viewModel) {
        viewModel.onStart()
        onStopOrDispose { viewModel.onStop() }
    }

    // 真正离开页面（返回/切换会话/页面销毁）时释放：落盘草稿并主动 closeRoom（1000，不重连）。
    // 旋转等配置变更期间保留房间，避免断开 Socket 后无法自动恢复。
    val hostContext = LocalContext.current
    DisposableEffect(viewModel) {
        onDispose {
            val changingConfigurations = hostContext.findActivity()?.isChangingConfigurations == true
            if (!changingConfigurations) viewModel.release()
        }
    }

    val callbacks = remember(
        viewModel,
        onOpenMedia,
        onSaveMedia,
        onAttachClick,
        onMicClick,
        onStopRecording,
        onCancelRecording,
        onShareRoom,
        onVoiceCall,
        onVideoCall,
    ) {
        chatUiCallbacks(
            viewModel = viewModel,
            onOpenMedia = onOpenMedia,
            onSaveMedia = onSaveMedia,
            onAttachClick = onAttachClick,
            onMicClick = onMicClick,
            onStopRecording = onStopRecording,
            onCancelRecording = onCancelRecording,
            onShareRoom = onShareRoom,
            onVoiceCall = onVoiceCall,
            onVideoCall = onVideoCall,
        )
    }

    ChatPane(
        state = state,
        actions = callbacks,
        showBack = showBack,
        onBack = onBack,
        modifier = modifier,
        jumpTarget = jumpTarget,
        mediaContent = mediaContent,
    )
}

/**
 * 宿主注入工厂的 ChatRoute 重载（推荐 T5/AppShell 使用）。
 *
 * [viewModelFactory] 必须由宿主基于 2.0 新 ChatRepository 运行时构造
 * （例如 `ChatViewModel.factory(repositoryController, roomId)`），本入口不内置任何 Legacy 后端。
 * [roomKindProvider] 可按 roomId 从会话列表查出 "lobby"/"room"/"friend"；id 为 "lobby" 时始终按大厅处理。
 */
@Composable
fun ChatRoute(
    roomId: String,
    viewModelFactory: ViewModelProvider.Factory,
    showBack: Boolean,
    onBack: () -> Unit,
    onOpenMedia: (ChatUiMessage) -> Unit,
    modifier: Modifier = Modifier,
    roomKindProvider: (String) -> String = { if (it == "lobby") "lobby" else "room" },
    mediaContent: (@Composable (ChatUiMessage) -> Unit)? = null,
    onSaveMedia: (ChatUiMessage) -> Unit = {},
    onAttachClick: () -> Unit = {},
    onMicClick: () -> Unit = {},
    onStopRecording: () -> Unit = {},
    onCancelRecording: () -> Unit = {},
    onShareRoom: () -> Unit = {},
    onVoiceCall: () -> Unit = {},
    onVideoCall: () -> Unit = {},
    recording: Boolean = false,
    recordSeconds: Int = 0,
) {
    val vm: ChatViewModel = viewModel(
        key = "chat:$roomId",
        factory = viewModelFactory,
    )
    ChatRoute(
        viewModel = vm,
        showBack = showBack,
        onBack = onBack,
        onOpenMedia = onOpenMedia,
        modifier = modifier,
        roomKind = roomKindProvider(roomId),
        mediaContent = mediaContent,
        onSaveMedia = onSaveMedia,
        onAttachClick = onAttachClick,
        onMicClick = onMicClick,
        onStopRecording = onStopRecording,
        onCancelRecording = onCancelRecording,
        onShareRoom = onShareRoom,
        onVoiceCall = onVoiceCall,
        onVideoCall = onVideoCall,
        recording = recording,
        recordSeconds = recordSeconds,
    )
}

/**
 * 宿主注入 2.0 新 [ChatRepository] 的 ChatRoute 重载（不使用 LegacyChatBackend / 旧 Cookie）。
 *
 * 内部通过 [RepositoryChatRuntime.factory] 创建绑定新运行时的 ViewModel；
 * [scope] 建议传 AppContainer 的应用级 CoroutineScope（不传则使用 T6 默认 IO 作用域）。
 */
@Composable
fun ChatRoute(
    roomId: String,
    repository: ChatRepository,
    showBack: Boolean,
    onBack: () -> Unit,
    onOpenMedia: (ChatUiMessage) -> Unit,
    modifier: Modifier = Modifier,
    roomKindProvider: (String) -> String = { if (it == "lobby") "lobby" else "room" },
    scope: CoroutineScope? = null,
    mediaContent: (@Composable (ChatUiMessage) -> Unit)? = null,
    onSaveMedia: (ChatUiMessage) -> Unit = {},
    onAttachClick: () -> Unit = {},
    onMicClick: () -> Unit = {},
    onStopRecording: () -> Unit = {},
    onCancelRecording: () -> Unit = {},
    onShareRoom: () -> Unit = {},
    onVoiceCall: () -> Unit = {},
    onVideoCall: () -> Unit = {},
    recording: Boolean = false,
    recordSeconds: Int = 0,
) {
    val factory = remember(repository, roomId, scope) {
        if (scope != null) {
            RepositoryChatRuntime.factory(repository, roomId, scope)
        } else {
            RepositoryChatRuntime.factory(repository, roomId)
        }
    }
    ChatRoute(
        roomId = roomId,
        viewModelFactory = factory,
        showBack = showBack,
        onBack = onBack,
        onOpenMedia = onOpenMedia,
        modifier = modifier,
        roomKindProvider = roomKindProvider,
        mediaContent = mediaContent,
        onSaveMedia = onSaveMedia,
        onAttachClick = onAttachClick,
        onMicClick = onMicClick,
        onStopRecording = onStopRecording,
        onCancelRecording = onCancelRecording,
        onShareRoom = onShareRoom,
        onVoiceCall = onVoiceCall,
        onVideoCall = onVideoCall,
        recording = recording,
        recordSeconds = recordSeconds,
    )
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
