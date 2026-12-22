package com.lyrnox.qingliao.feature.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 聊天页 ViewModel（T6）。
 *
 * - 构造注入 [ChatController] 与 roomId，不继承 AndroidViewModel、不直接接触 Api/DAO/Context；
 * - 只暴露一个 [StateFlow]<[ChatUiState]> 与单一入口 [onEvent]；
 * - 一次性事件通过 [events]（SharedFlow）上抛，不放进 UiState；
 * - 旋转不重建 Controller/Socket；退出/切换由外部调用 Controller 的 closeRoom/pause。
 */
class ChatViewModel(
    private val controller: ChatController,
    val roomId: String,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val searchDebounceMs: Long = 350L,
) : ViewModel() {

    companion object {
        private const val SEARCH_DEBOUNCE_MS = 350L

        fun factory(controller: ChatController, roomId: String): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    if (modelClass.isAssignableFrom(ChatViewModel::class.java)) {
                        return ChatViewModel(controller, roomId) as T
                    }
                    throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
                }
            }
    }

    private data class LocalUi(
        val search: ChatSearchState = ChatSearchState(),
        val focusedMessageId: String? = null,
        val passwordDialogDismissed: Boolean = false,
    )

    private val localUi = MutableStateFlow(LocalUi())

    val state: StateFlow<ChatUiState> = combine(controller.state, localUi) { runtime, local ->
        // 跨房间隔离：共享 Controller 切换到其他房间后，旧房间 ViewModel 不再映射新房间状态
        if (runtime.roomId.isNotBlank() && runtime.roomId != roomId) null else mapState(runtime, local)
    }.filterNotNull().stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = ChatUiState(roomId = roomId, loading = true),
    )

    private val _events = MutableSharedFlow<ChatUiEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<ChatUiEvent> = _events.asSharedFlow()

    private var searchJob: Job? = null
    private var searchRequestId: Long = 0L
    private var opened = false
    private var foreground = true

    init {
        viewModelScope.launch {
            if (!opened) {
                opened = true
                controller.openRoom(roomId)
            }
        }
        viewModelScope.launch {
            controller.state.collect { rt ->
                if (rt.connection !is ChatConnectionState.AccessDenied && localUi.value.passwordDialogDismissed) {
                    localUi.value = localUi.value.copy(passwordDialogDismissed = false)
                }
            }
        }
    }

    /** UI → ViewModel 单一入口。 */
    fun onEvent(event: ChatEvent) {
        when (event) {
            is ChatEvent.DraftChanged -> {
                val gen = controller.currentGeneration()
                if (gen > 0L) controller.onDraftChanged(roomId, event.text, gen)
            }
            ChatEvent.Send -> send()
            ChatEvent.LoadOlder, ChatEvent.RetryLoadOlder -> loadOlder()
            is ChatEvent.RetrySend -> viewModelScope.launch {
                controller.retryOutbox(roomId, event.clientId, controller.currentGeneration())
            }
            is ChatEvent.CancelSend -> viewModelScope.launch {
                controller.cancelOutbox(roomId, event.clientId)
            }
            is ChatEvent.DeleteMessage -> viewModelScope.launch {
                val result = controller.deleteMessage(roomId, event.messageId, controller.currentGeneration())
                result.exceptionOrNull()?.message?.let { _events.tryEmit(ChatUiEvent.Toast(it)) }
            }
            ChatEvent.Refresh -> viewModelScope.launch { controller.refresh(roomId) }
            ChatEvent.Reconnect -> viewModelScope.launch { controller.reconnect(roomId) }
            is ChatEvent.SubmitPassword -> viewModelScope.launch {
                controller.submitPassword(roomId, event.password, controller.currentGeneration())
            }
            ChatEvent.DismissPasswordDialog -> {
                localUi.value = localUi.value.copy(passwordDialogDismissed = true)
            }
            ChatEvent.DismissBannerError -> controller.dismissBannerError(roomId)
            ChatEvent.DismissError -> controller.dismissError(roomId)
            is ChatEvent.SearchQueryChanged -> onSearchQueryChanged(event.query)
            ChatEvent.SearchSubmit -> runSearch(immediate = true)
            ChatEvent.SearchRetry -> runSearch(immediate = true)
            ChatEvent.SearchClose -> closeSearch()
            is ChatEvent.OpenSearchResult -> openSearchResult(event.messageId)
            ChatEvent.MarkRead -> viewModelScope.launch { controller.markRead(roomId, null) }
            ChatEvent.ClearUnreadDivider -> controller.clearUnreadDivider(roomId)
            ChatEvent.Typing -> controller.notifyTyping(roomId, controller.currentGeneration())
        }
    }

    /** 页面恢复（onStart / 回前台）：取消后台宽限期；已断开则缓存优先 + 重连 resync。 */
    fun onStart() {
        foreground = true
        viewModelScope.launch { controller.resume(roomId) }
    }

    /** 页面停止（onStop / 进后台）：立即落盘草稿；后台超过 30s 宽限期由 Controller 关闭 Socket。 */
    fun onStop() {
        foreground = false
        controller.flushDraftAsync(roomId)
        viewModelScope.launch { controller.pause(roomId) }
    }

    fun onForeground() = onStart()

    fun onBackground() = onStop()

    /** 手动刷新（错误横幅/离线恢复/下拉）。 */
    fun refresh() {
        viewModelScope.launch { controller.refresh(roomId) }
    }

    /**
     * 离开聊天页（DisposableEffect/返回/页面销毁）时调用：取消搜索等 ViewModel 协程、
     * 立即落盘草稿，并在 Controller 作用域内 closeRoom（主动关闭码 1000，不重连），
     * 防止 Activity 级复用的 ViewModel 持有 Socket/重连任务造成泄漏。
     */
    fun release() {
        searchJob?.cancel()
        searchRequestId += 1
        controller.flushDraftAsync(roomId)
        controller.closeRoomAsync(roomId)
    }

    override fun onCleared() {
        super.onCleared()
        release()
    }

    // ---------------------------------------------------------------- 内部动作

    private fun send() {
        val gen = controller.currentGeneration()
        val draft = controller.state.value.draft
        viewModelScope.launch {
            when (val result = controller.sendText(roomId, draft, gen)) {
                is ChatSendResult.Rejected -> _events.tryEmit(ChatUiEvent.Toast(result.message))
                ChatSendResult.Enqueued -> Unit
                ChatSendResult.Stale -> Unit
            }
        }
    }

    private fun loadOlder() {
        val gen = controller.currentGeneration()
        viewModelScope.launch {
            val result = controller.loadOlder(roomId, gen)
            if (result is ChatLoadOlderResult.Error && result.message == ChatRuntimeRules.ERROR_NETWORK) {
                _events.tryEmit(ChatUiEvent.Toast(result.message))
            }
        }
    }

    private fun onSearchQueryChanged(query: String) {
        searchJob?.cancel()
        searchRequestId += 1
        val current = localUi.value.search
        localUi.value = localUi.value.copy(
            search = current.copy(
                active = true,
                query = query,
                loading = false,
                results = emptyList(),
                error = null,
                searched = false,
            ),
        )
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        if (ChatRuntimeRules.validateSearchQuery(query) != null) return
        searchJob = viewModelScope.launch {
            delay(searchDebounceMs)
            executeSearch(query)
        }
    }

    private fun runSearch(immediate: Boolean) {
        searchJob?.cancel()
        val query = localUi.value.search.query
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            localUi.value = localUi.value.copy(
                search = localUi.value.search.copy(loading = false, results = emptyList(), error = null, searched = false),
            )
            return
        }
        val validation = ChatRuntimeRules.validateSearchQuery(query)
        if (validation != null) {
            localUi.value = localUi.value.copy(
                search = localUi.value.search.copy(loading = false, results = emptyList(), error = validation, searched = true),
            )
            return
        }
        if (immediate) {
            viewModelScope.launch { executeSearch(query) }
        } else {
            searchJob = viewModelScope.launch {
                delay(searchDebounceMs)
                executeSearch(query)
            }
        }
    }

    private suspend fun executeSearch(rawQuery: String) {
        val query = rawQuery.trim()
        val validation = ChatRuntimeRules.validateSearchQuery(query)
        if (validation != null) {
            localUi.value = localUi.value.copy(
                search = localUi.value.search.copy(loading = false, results = emptyList(), error = validation, searched = true),
            )
            return
        }
        val gen = controller.currentGeneration()
        if (gen <= 0L) return
        val requestId = ++searchRequestId
        localUi.value = localUi.value.copy(
            search = localUi.value.search.copy(active = true, query = rawQuery, loading = true, error = null),
        )
        val result = controller.search(roomId, query, gen)
        if (requestId != searchRequestId) return
        if (gen != controller.currentGeneration()) return
        val latestQuery = localUi.value.search.query
        if (latestQuery.trim() != query) return
        result.fold(
            onSuccess = { hits ->
                localUi.value = localUi.value.copy(
                    search = localUi.value.search.copy(
                        loading = false,
                        results = hits,
                        error = null,
                        searched = true,
                    ),
                )
            },
            onFailure = { error ->
                val msg = error.message ?: ChatRuntimeRules.ERROR_GENERIC
                if (msg == ChatRuntimeRules.ERROR_GENERIC && gen != controller.currentGeneration()) return@fold
                localUi.value = localUi.value.copy(
                    search = localUi.value.search.copy(
                        loading = false,
                        results = emptyList(),
                        error = msg,
                        searched = true,
                    ),
                )
            },
        )
    }

    private fun closeSearch() {
        searchJob?.cancel()
        searchRequestId += 1
        localUi.value = localUi.value.copy(search = ChatSearchState(), focusedMessageId = null)
    }

    private fun openSearchResult(messageId: String) {
        val messages = state.value.messages
        val found = ChatRuntimeRules.findLoadedMessageId(messages, messageId) != null
        if (!found) {
            _events.tryEmit(ChatUiEvent.Toast(ChatRuntimeRules.ERROR_NOT_IN_LOADED))
            return
        }
        localUi.value = localUi.value.copy(focusedMessageId = messageId)
        _events.tryEmit(ChatUiEvent.ScrollToMessage(messageId, true))
    }

    private fun mapState(rt: ChatRuntimeState, local: LocalUi): ChatUiState {
        val draftTrim = rt.draft.trim()
        val draftError = if (draftTrim.length > ChatRuntimeRules.MAX_TEXT_LENGTH) {
            ChatRuntimeRules.ERROR_TEXT_TOO_LONG
        } else {
            null
        }
        val unreadId = if (rt.showUnreadDivider) rt.firstUnreadMessageId else null
        val unreadIndex = if (unreadId != null) rt.messages.indexOfFirst { it.id == unreadId } else -1
        val now = clock()
        val typingUsers = ChatRuntimeRules.activeTypingUsers(rt.typingUsers, now)
        val accessDenied = rt.connection is ChatConnectionState.AccessDenied
        return ChatUiState(
            openGeneration = rt.generation,
            roomId = rt.roomId.ifBlank { roomId },
            roomName = rt.roomName,
            messages = rt.messages,
            draft = rt.draft,
            draftError = draftError,
            canSend = draftTrim.isNotEmpty() && draftError == null,
            loading = rt.loading,
            refreshing = rt.refreshing,
            empty = rt.messages.isEmpty() && !rt.loading && rt.error == null,
            error = rt.error,
            bannerError = rt.bannerError,
            offline = rt.offline,
            connection = rt.connection,
            hasMore = rt.hasMore,
            loadingOlder = rt.loadingOlder,
            loadOlderError = rt.loadOlderError,
            firstUnreadMessageId = if (unreadIndex >= 0) unreadId else null,
            firstUnreadIndex = unreadIndex,
            members = rt.members,
            onlineCount = rt.onlineCount,
            typingUsers = typingUsers,
            typingText = ChatRuntimeRules.typingText(typingUsers, now),
            search = local.search,
            focusedMessageId = local.focusedMessageId,
            sendingCount = rt.messages.count {
                it.delivery == ChatDeliveryStatus.PENDING ||
                    it.delivery == ChatDeliveryStatus.UPLOADING ||
                    it.delivery == ChatDeliveryStatus.SENDING
            },
            failedCount = rt.messages.count { it.delivery == ChatDeliveryStatus.FAILED },
            passwordDialogVisible = accessDenied && !local.passwordDialogDismissed,
            passwordError = rt.passwordError,
            authExpired = rt.authExpired || rt.connection is ChatConnectionState.AuthExpired,
            syncGap = rt.syncGap,
            resyncing = rt.resyncing,
        )
    }
}
