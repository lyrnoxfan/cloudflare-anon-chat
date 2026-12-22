package com.lyrnox.qingliao.feature.chat.ui

import com.lyrnox.qingliao.feature.chat.ChatConnectionState
import com.lyrnox.qingliao.feature.chat.ChatDeliveryStatus
import com.lyrnox.qingliao.feature.chat.ChatEvent
import com.lyrnox.qingliao.feature.chat.ChatMessageItem
import com.lyrnox.qingliao.feature.chat.ChatUiState as RuntimeChatUiState
import com.lyrnox.qingliao.feature.chat.ChatViewModel
import com.lyrnox.qingliao.data.model.MediaRef

/**
 * T6 运行时模型 → T7 UI 模型的单向适配（仅依赖 feature.chat 的公开只读状态与事件入口）。
 *
 * 说明：
 * - T6 的 `ChatUiState` 不含 `roomKind`，由宿主按会话来源传入（"lobby" / "room" / "friend"）。
 * - T6 的搜索状态由 ViewModel 维护（active/query/loading/results/error/searched），
 *   ChatPane 内部只维护搜索输入框是否展开与本地输入文本，结果仍以 T6 状态为准。
 * - T6 的 `focusedMessageId` 与 `ChatUiEvent.ScrollToMessage` 在 [ChatRoute] 中转换为 [ChatJumpTarget]。
 */

fun ChatMessageItem.toUiMessage(fallbackRoomId: String = ""): ChatUiMessage = ChatUiMessage(
    id = id,
    clientId = clientId,
    roomId = roomId.ifBlank { fallbackRoomId },
    nickname = nickname,
    authorId = authorId,
    kind = kind,
    text = text,
    mine = mine,
    createdAt = createdAt,
    deleted = deleted,
    filename = filename,
    mime = mime,
    size = size,
    duration = duration,
    delivery = when (delivery) {
        ChatDeliveryStatus.SYNCED -> ChatDeliveryState.SYNCED
        ChatDeliveryStatus.PENDING -> ChatDeliveryState.PENDING
        ChatDeliveryStatus.UPLOADING -> ChatDeliveryState.UPLOADING
        ChatDeliveryStatus.SENDING -> ChatDeliveryState.SENDING
        ChatDeliveryStatus.FAILED -> ChatDeliveryState.FAILED
        ChatDeliveryStatus.CANCELLED -> ChatDeliveryState.CANCELLED
    },
    localError = localError,
    uploadProgress = uploadProgress,
)

/** 把 T6 的 [RuntimeChatUiState] 映射为纯展示的 [ChatUiState]；房间 id 为 "lobby" 时强制按大厅处理。 */
fun RuntimeChatUiState.toUiState(
    roomKind: String = "",
    recording: Boolean = false,
    recordSeconds: Int = 0,
    precomputedMessages: List<ChatUiMessage>? = null,
): ChatUiState {
    val effectiveRoomKind = when {
        roomId == "lobby" -> "lobby"
        roomKind.isNotBlank() -> roomKind
        else -> "room"
    }
    val uiMessages = precomputedMessages ?: messages.map { it.toUiMessage(fallbackRoomId = roomId) }
    val dividerId = if (hasUnreadDivider) firstUnreadMessageId else null
    val dividerCount = if (dividerId != null && firstUnreadIndex in uiMessages.indices) {
        uiMessages.size - firstUnreadIndex
    } else {
        0
    }
    val phase = when (connection) {
        ChatConnectionState.Idle -> ChatConnectionPhase.IDLE
        ChatConnectionState.Connecting -> ChatConnectionPhase.CONNECTING
        ChatConnectionState.Connected -> ChatConnectionPhase.CONNECTED
        is ChatConnectionState.Reconnecting -> ChatConnectionPhase.RECONNECTING
        is ChatConnectionState.WaitingForNetwork -> ChatConnectionPhase.WAITING_FOR_NETWORK
        is ChatConnectionState.AccessDenied -> ChatConnectionPhase.ACCESS_DENIED
        ChatConnectionState.AuthExpired -> ChatConnectionPhase.AUTH_EXPIRED
        is ChatConnectionState.NotFound -> ChatConnectionPhase.NOT_FOUND
        is ChatConnectionState.Failed -> ChatConnectionPhase.FAILED
    }
    val detail = when (val c = connection) {
        is ChatConnectionState.AccessDenied -> c.message
        is ChatConnectionState.NotFound -> c.message
        is ChatConnectionState.Failed -> c.message
        else -> ""
    }
    val retryablePageError = connection !is ChatConnectionState.NotFound
    return ChatUiState(
        roomId = roomId,
        roomName = roomName,
        roomKind = effectiveRoomKind,
        connection = phase,
        connectionDetail = detail,
        onlineCount = onlineCount,
        members = members.map { ChatUiMember(id = it.id, nickname = it.nickname) },
        messages = uiMessages,
        initialLoading = loading,
        refreshing = refreshing || resyncing || syncing,
        pageError = error?.let { ChatUiError(it, retryable = retryablePageError) },
        bannerError = bannerError?.let { ChatUiError(it, retryable = true) },
        offline = offline,
        hasMore = hasMore,
        loadingMore = loadingOlder,
        loadMoreError = loadOlderError,
        unreadDividerMessageId = dividerId,
        unreadDividerCount = dividerCount,
        draft = draft,
        draftError = draftError,
        typingLabel = typingText.orEmpty(),
        sending = sendingCount > 0,
        uploadProgress = uiMessages.lastOrNull {
            it.delivery == ChatDeliveryState.UPLOADING && it.uploadProgress != null
        }?.uploadProgress,
        recording = recording,
        recordSeconds = recordSeconds,
        searching = search.loading,
        searchResults = search.results.map {
            ChatSearchHitUi(
                id = it.id,
                nickname = it.nickname,
                kind = it.kind,
                snippet = it.snippet,
                filename = it.filename,
                createdAt = it.createdAt,
                mine = it.mine,
            )
        },
        searchError = search.error,
        searchHasMore = false,
        searchLoadingMore = false,
        searchSearched = search.searched || search.loading,
        passwordDialogVisible = passwordDialogVisible,
        passwordError = passwordError,
        syncGap = syncGap,
        syncGapText = syncGapText,
    )
}

/** 媒体回调映射辅助：把聊天消息转为 T4/T8 共用的 [MediaRef]；仅本地未确认的乐观消息返回 null。 */
fun ChatUiMessage.toMediaRefOrNull(): MediaRef? =
    id.takeIf { it.isNotBlank() && !deleted && isAttachment }?.let { MediaRef(roomId, it, kind) }

/**
 * 把 UI 回调桥接到 T6 的单一事件入口 [ChatViewModel.onEvent]。
 *
 * - 搜索：ChatPane 已做 320ms 输入防抖，这里再发 `SearchSubmit` 让 ViewModel 立即执行，
 *   避免叠加 T6 内部 350ms 防抖造成双倍延迟。
 * - 附件选择、录音权限、媒体查看/保存、分享需要 Context/ActivityResult，
 *   由宿主通过参数注入；未注入时对应按钮为空操作。
 */
fun chatUiCallbacks(
    viewModel: ChatViewModel,
    onOpenMedia: (ChatUiMessage) -> Unit = {},
    onSaveMedia: (ChatUiMessage) -> Unit = {},
    onAttachClick: () -> Unit = {},
    onMicClick: () -> Unit = {},
    onStopRecording: () -> Unit = {},
    onCancelRecording: () -> Unit = {},
    onShareRoom: () -> Unit = {},
    onOpenMembers: () -> Unit = {},
    onVoiceCall: () -> Unit = {},
    onVideoCall: () -> Unit = {},
): ChatUiCallbacks = ChatUiCallbacks(
    onDraftChange = { text ->
        viewModel.onEvent(ChatEvent.DraftChanged(text))
        if (text.isNotBlank()) viewModel.onEvent(ChatEvent.Typing)
    },
    onSend = { viewModel.onEvent(ChatEvent.Send) },
    onRetrySend = { message ->
        message.clientId.takeIf { it.isNotBlank() }?.let { viewModel.onEvent(ChatEvent.RetrySend(it)) }
    },
    onCancelOutbox = { message ->
        message.clientId.takeIf { it.isNotBlank() }?.let { viewModel.onEvent(ChatEvent.CancelSend(it)) }
    },
    onDeleteMessage = { message ->
        message.id.takeIf { it.isNotBlank() }?.let { viewModel.onEvent(ChatEvent.DeleteMessage(it)) }
    },
    onLoadOlder = { viewModel.onEvent(ChatEvent.LoadOlder) },
    onRetryConnect = { viewModel.onEvent(ChatEvent.Reconnect) },
    onRetryInitial = { viewModel.onEvent(ChatEvent.Refresh) },
    onDismissBannerError = { viewModel.onEvent(ChatEvent.DismissBannerError) },
    onRetryBannerError = { viewModel.onEvent(ChatEvent.Refresh) },
    onOpenMedia = onOpenMedia,
    onSaveMedia = onSaveMedia,
    onSearch = { query ->
        viewModel.onEvent(ChatEvent.SearchQueryChanged(query))
        viewModel.onEvent(ChatEvent.SearchSubmit)
    },
    onClearSearch = { viewModel.onEvent(ChatEvent.SearchClose) },
    onLoadMoreSearch = {},
    onJumpToSearchResult = { hit ->
        hit.id.takeIf { it.isNotBlank() }?.let { viewModel.onEvent(ChatEvent.OpenSearchResult(it)) }
    },
    onAttachClick = onAttachClick,
    onMicClick = onMicClick,
    onStopRecording = onStopRecording,
    onCancelRecording = onCancelRecording,
    onOpenMembers = onOpenMembers,
    onShareRoom = onShareRoom,
    onVoiceCall = onVoiceCall,
    onVideoCall = onVideoCall,
    onSubmitPassword = { password -> viewModel.onEvent(ChatEvent.SubmitPassword(password)) },
    onDismissPasswordDialog = { viewModel.onEvent(ChatEvent.DismissPasswordDialog) },
)
