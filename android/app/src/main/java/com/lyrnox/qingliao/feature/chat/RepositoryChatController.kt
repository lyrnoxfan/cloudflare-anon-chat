package com.lyrnox.qingliao.feature.chat

import androidx.lifecycle.ViewModelProvider
import com.lyrnox.qingliao.core.network.ApiException
import com.lyrnox.qingliao.core.network.ConnectionState
import com.lyrnox.qingliao.data.ChatRepository
import com.lyrnox.qingliao.data.model.ChatMessage as DomainChatMessage
import com.lyrnox.qingliao.data.model.DeliveryState
import com.lyrnox.qingliao.data.model.LoadMoreResult
import com.lyrnox.qingliao.data.model.SearchResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

/**
 * 2.0 正式运行时的 [ChatController] 适配器：直接绑定 T4 [ChatRepository]。
 *
 * 与 [ChatRuntimeController]（基线兼容实现，自带 Socket/Outbox/重连/草稿）不同，
 * 这里所有事实源都在 Repository（Room + Outbox + 连接状态机），适配器只负责：
 * - 把 Repository 的 Flow（消息/草稿/同步状态/成员/输入中/连接态）映射为 [ChatRuntimeState]；
 * - 把 [ChatController] 动作转发给 Repository，并保持 `(roomId, openGeneration)` 隔离；
 * - 草稿 300ms 去抖写入 Repository；搜索/发送/删除结果映射为用户可见错误文案。
 *
 * 公开方法（T7/T8 注入入口）：
 * - [RepositoryChatRuntime.createController]
 * - [RepositoryChatRuntime.factory] / [RepositoryChatRuntime.createViewModel]
 */
class RepositoryChatController(
    private val repository: ChatRepository,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val draftDebounceMs: Long = ChatRuntimeRules.DRAFT_DEBOUNCE_MS,
    private val typingTtlMs: Long = ChatRuntimeRules.TYPING_TTL_MS,
) : ChatController {

    private val lock = Any()
    private val generationCounter = AtomicLong(0L)
    private var generation: Long = 0L
    private var activeRoomId: String? = null
    private var roomJobs: List<Job> = emptyList()
    private var draftDebounceJob: Job? = null
    private var pendingUnread: Int = 0
    private var unreadCaptured: Boolean = false
    private var typingClearJob: Job? = null

    private val _state = MutableStateFlow(ChatRuntimeState())
    override val state: StateFlow<ChatRuntimeState> = _state.asStateFlow()

    override fun currentGeneration(): Long = synchronized(lock) { generation }

    override suspend fun openRoom(roomId: String) {
        val room = roomId.trim()
        if (room.isEmpty()) return
        var gen = 0L
        var previous: String? = null
        synchronized(lock) {
            previous = activeRoomId
            generation = generationCounter.incrementAndGet()
            gen = generation
            activeRoomId = room
            roomJobs.forEach { it.cancel() }
            roomJobs = emptyList()
            draftDebounceJob?.cancel(); draftDebounceJob = null
            typingClearJob?.cancel(); typingClearJob = null
            pendingUnread = 0
            unreadCaptured = false
            _state.value = ChatRuntimeState(
                roomId = room,
                generation = gen,
                loading = true,
                connection = ChatConnectionState.Connecting,
            )
        }
        val prevRoom = previous
        if (prevRoom != null && prevRoom != room) {
            try { repository.closeRoom(prevRoom) } catch (_: Exception) {}
        }
        // 打开前捕获未读数，用于计算未读分隔线（openRoom 会把未读清零）
        val unreadBefore = try {
            repository.observeConversation(room).first()?.unreadCount ?: 0
        } catch (_: Exception) {
            0
        }
        synchronized(lock) {
            if (gen == generation && activeRoomId == room) pendingUnread = unreadBefore
        }
        launchRoomCollectors(room, gen)
        try {
            repository.openRoom(room)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isCurrent(room, gen)) return
            val msg = mapRepoError(e)
            updateIfCurrent(room, gen) { st ->
                st.copy(
                    loading = false,
                    error = if (st.messages.isEmpty()) msg else st.error,
                    bannerError = if (st.messages.isNotEmpty()) msg else st.bannerError,
                )
            }
        }
    }

    private fun launchRoomCollectors(room: String, gen: Long) {
        val jobs = ArrayList<Job>()
        jobs += scope.launch {
            try {
                repository.observeMessages(room).collect { list ->
                    if (!isCurrent(room, gen)) return@collect
                    val mapped = list.map { it.toItem(room) }
                    updateIfCurrent(room, gen) { st ->
                        val anchor = when {
                            st.firstUnreadMessageId != null && st.showUnreadDivider -> st.firstUnreadMessageId
                            !unreadCaptured && pendingUnread > 0 -> ChatRuntimeRules.unreadAnchorId(mapped, pendingUnread)
                            else -> null
                        }
                        if (anchor != null) unreadCaptured = true
                        st.copy(
                            messages = mapped,
                            loading = false,
                            refreshing = false,
                            firstUnreadMessageId = anchor ?: st.firstUnreadMessageId,
                            showUnreadDivider = (anchor ?: st.firstUnreadMessageId) != null,
                        )
                    }
                }
            } catch (_: CancellationException) {
            } catch (_: Exception) {
            }
        }
        jobs += scope.launch {
            try {
                repository.observeDraft(room).collect { text ->
                    if (!isCurrent(room, gen)) return@collect
                    updateIfCurrent(room, gen) { it.copy(draft = text) }
                }
            } catch (_: CancellationException) {
            } catch (_: Exception) {
            }
        }
        jobs += scope.launch {
            try {
                repository.observeSyncState(room).collect { sync ->
                    if (!isCurrent(room, gen)) return@collect
                    updateIfCurrent(room, gen) {
                        it.copy(
                            resyncing = sync.resyncing,
                            syncGap = sync.gap,
                            hasMore = sync.hasMore,
                        )
                    }
                }
            } catch (_: CancellationException) {
            } catch (_: Exception) {
            }
        }
        jobs += scope.launch {
            try {
                repository.observePresence(room).collect { presence ->
                    if (!isCurrent(room, gen)) return@collect
                    val members = ChatRuntimeRules.dedupeMembers(
                        presence.members.map { ChatMember(id = it.id, nickname = it.nickname) },
                    )
                    updateIfCurrent(room, gen) {
                        it.copy(members = members, onlineCount = if (presence.count > 0) presence.count else members.size)
                    }
                }
            } catch (_: CancellationException) {
            } catch (_: Exception) {
            }
        }
        jobs += scope.launch {
            try {
                repository.observeTyping(room).collect { label ->
                    if (!isCurrent(room, gen)) return@collect
                    if (label.isNullOrBlank()) {
                        updateIfCurrent(room, gen) { it.copy(typingUsers = emptyList()) }
                    } else {
                        val nickname = label.removeSuffix(" 正在输入…").trim()
                        val expires = clock() + typingTtlMs
                        updateIfCurrent(room, gen) {
                            it.copy(typingUsers = listOf(ChatTypingUser("repo:$nickname", nickname, expires)))
                        }
                        synchronized(lock) {
                            typingClearJob?.cancel()
                            typingClearJob = scope.launch {
                                try { delay(typingTtlMs + 50) } catch (_: CancellationException) { return@launch }
                                if (!isCurrent(room, gen)) return@launch
                                updateIfCurrent(room, gen) { it.copy(typingUsers = emptyList()) }
                            }
                        }
                    }
                }
            } catch (_: CancellationException) {
            } catch (_: Exception) {
            }
        }
        jobs += scope.launch {
            try {
                repository.observeConversation(room).collect { conv ->
                    if (!isCurrent(room, gen)) return@collect
                    if (conv != null) {
                        updateIfCurrent(room, gen) { it.copy(roomName = conv.name) }
                    }
                }
            } catch (_: CancellationException) {
            } catch (_: Exception) {
            }
        }
        jobs += scope.launch {
            try {
                repository.connectionState.collect { conn ->
                    if (!isCurrent(room, gen)) return@collect
                    val mapped = conn.toChatConnection()
                    updateIfCurrent(room, gen) { st ->
                        val nowOnline = mapped is ChatConnectionState.WaitingForNetwork
                        st.copy(
                            connection = mapped,
                            offline = nowOnline,
                            authExpired = mapped is ChatConnectionState.AuthExpired,
                            bannerError = when {
                                mapped is ChatConnectionState.AccessDenied && st.bannerError == null -> mapped.message
                                mapped is ChatConnectionState.Connected -> null
                                else -> st.bannerError
                            },
                        )
                    }
                }
            } catch (_: CancellationException) {
            } catch (_: Exception) {
            }
        }
        synchronized(lock) {
            if (gen == generation && activeRoomId == room) {
                roomJobs = jobs
            } else {
                jobs.forEach { it.cancel() }
            }
        }
    }

    override suspend fun closeRoom(roomId: String) {
        var draft = ""
        synchronized(lock) {
            if (activeRoomId != roomId) return
            draft = _state.value.draft
            generation = generationCounter.incrementAndGet()
            activeRoomId = null
            roomJobs.forEach { it.cancel() }
            roomJobs = emptyList()
            draftDebounceJob?.cancel(); draftDebounceJob = null
            typingClearJob?.cancel(); typingClearJob = null
            _state.value = ChatRuntimeState()
        }
        if (draft.isNotEmpty()) {
            try { repository.saveDraft(roomId, draft) } catch (_: Exception) {}
        }
        try { repository.closeRoom(roomId) } catch (_: Exception) {}
    }

    override fun closeRoomAsync(roomId: String) {
        scope.launch { closeRoom(roomId) }
    }

    override suspend fun refresh(roomId: String) {
        val gen = currentGeneration()
        if (!isCurrent(roomId, gen)) return
        try {
            repository.reconnect(roomId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isCurrent(roomId, gen)) return
            val msg = mapRepoError(e)
            updateIfCurrent(roomId, gen) {
                it.copy(bannerError = if (it.messages.isNotEmpty()) msg else it.bannerError, error = if (it.messages.isEmpty()) msg else it.error)
            }
        }
    }

    override suspend fun loadOlder(roomId: String, generation: Long): ChatLoadOlderResult {
        if (!isCurrent(roomId, generation)) return ChatLoadOlderResult.Stale
        if (_state.value.loadingOlder) return ChatLoadOlderResult.Busy
        updateIfCurrent(roomId, generation) { it.copy(loadingOlder = true, loadOlderError = null) }
        return try {
            val result = repository.loadOlder(roomId)
            if (!isCurrent(roomId, generation)) return ChatLoadOlderResult.Stale
            when (result) {
                is LoadMoreResult.Success -> {
                    updateIfCurrent(roomId, generation) { it.copy(loadingOlder = false, loadOlderError = null) }
                    ChatLoadOlderResult.Success(result.loaded, result.hasMore)
                }
                LoadMoreResult.NoMore -> {
                    updateIfCurrent(roomId, generation) { it.copy(loadingOlder = false, loadOlderError = null) }
                    ChatLoadOlderResult.NoMore
                }
                is LoadMoreResult.Error -> {
                    updateIfCurrent(roomId, generation) { it.copy(loadingOlder = false, loadOlderError = result.message) }
                    ChatLoadOlderResult.Error(result.message, result.retryable)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isCurrent(roomId, generation)) return ChatLoadOlderResult.Stale
            val msg = mapRepoError(e)
            updateIfCurrent(roomId, generation) { it.copy(loadingOlder = false, loadOlderError = msg) }
            ChatLoadOlderResult.Error(msg, true)
        }
    }

    override suspend fun sendText(roomId: String, text: String, generation: Long): ChatSendResult {
        if (!isCurrent(roomId, generation)) return ChatSendResult.Stale
        val error = ChatRuntimeRules.validateOutgoingText(text)
        if (error != null) return ChatSendResult.Rejected(error)
        val result = try {
            repository.sendText(roomId, text)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return ChatSendResult.Rejected(mapRepoError(e))
        }
        if (!isCurrent(roomId, generation)) return ChatSendResult.Stale
        return result.fold(
            onSuccess = {
                synchronized(lock) { draftDebounceJob?.cancel(); draftDebounceJob = null }
                updateIfCurrent(roomId, generation) { it.copy(draft = "") }
                ChatSendResult.Enqueued
            },
            onFailure = { e ->
                val msg = if (e is IllegalArgumentException) e.message ?: ChatRuntimeRules.ERROR_BAD_REQUEST else mapRepoError(e)
                ChatSendResult.Rejected(msg)
            },
        )
    }

    override suspend fun retryOutbox(roomId: String, clientId: String, generation: Long) {
        if (!isCurrent(roomId, generation)) return
        try { repository.retryOutbox(roomId, clientId) } catch (_: Exception) {}
    }

    override suspend fun cancelOutbox(roomId: String, clientId: String) {
        val gen = currentGeneration()
        if (!isCurrent(roomId, gen)) return
        try { repository.cancelOutbox(roomId, clientId) } catch (_: Exception) {}
    }

    override suspend fun deleteMessage(roomId: String, messageId: String, generation: Long): Result<Unit> {
        if (!isCurrent(roomId, generation)) return Result.failure(IllegalStateException(ChatRuntimeRules.ERROR_GENERIC))
        return try {
            val result = repository.deleteMessage(roomId, messageId)
            if (!isCurrent(roomId, generation)) return Result.failure(IllegalStateException(ChatRuntimeRules.ERROR_GENERIC))
            result.fold(
                onSuccess = { Result.success(Unit) },
                onFailure = { e -> Result.failure(IllegalStateException(mapRepoError(e))) },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isCurrent(roomId, generation)) return Result.failure(IllegalStateException(ChatRuntimeRules.ERROR_GENERIC))
            Result.failure(IllegalStateException(mapRepoError(e)))
        }
    }

    override suspend fun search(roomId: String, query: String, generation: Long): Result<List<ChatSearchHit>> {
        val error = ChatRuntimeRules.validateSearchQuery(query)
        if (error != null) return Result.failure(IllegalArgumentException(error))
        if (!isCurrent(roomId, generation)) return Result.failure(IllegalStateException(ChatRuntimeRules.ERROR_GENERIC))
        return try {
            val result = repository.search(roomId, query.trim())
            if (!isCurrent(roomId, generation)) return Result.failure(IllegalStateException(ChatRuntimeRules.ERROR_GENERIC))
            result.fold(
                onSuccess = { hits ->
                    Result.success(
                        hits.map { hit ->
                            ChatSearchHit(
                                id = hit.id,
                                nickname = hit.nickname,
                                kind = hit.kind,
                                snippet = hit.snippet,
                                filename = hit.filename,
                                createdAt = hit.created,
                                mine = hit.mine,
                            )
                        },
                    )
                },
                onFailure = { e ->
                    val msg = if (e is IllegalArgumentException) e.message ?: ChatRuntimeRules.ERROR_BAD_REQUEST else mapRepoError(e)
                    Result.failure(IllegalStateException(msg))
                },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isCurrent(roomId, generation)) return Result.failure(IllegalStateException(ChatRuntimeRules.ERROR_GENERIC))
            Result.failure(IllegalStateException(mapRepoError(e)))
        }
    }

    override suspend fun submitPassword(roomId: String, password: String, generation: Long) {
        if (!isCurrent(roomId, generation)) return
        val pwd = password.trim()
        if (pwd.isEmpty()) {
            updateIfCurrent(roomId, generation) { it.copy(passwordError = ChatRuntimeRules.ERROR_WRONG_PASSWORD) }
            return
        }
        updateIfCurrent(roomId, generation) { it.copy(passwordError = null) }
        val result = try {
            repository.joinRoom(roomId, pwd)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        if (!isCurrent(roomId, generation)) return
        result.fold(
            onSuccess = {
                updateIfCurrent(roomId, generation) {
                    it.copy(connection = ChatConnectionState.Connecting, passwordError = null, bannerError = null)
                }
                try { repository.reconnect(roomId) } catch (_: Exception) {}
            },
            onFailure = { e ->
                val status = (e as? ApiException)?.status
                when {
                    status == 403 -> updateIfCurrent(roomId, generation) {
                        it.copy(passwordError = ChatRuntimeRules.ERROR_WRONG_PASSWORD)
                    }
                    status == 404 -> updateIfCurrent(roomId, generation) {
                        it.copy(connection = ChatConnectionState.NotFound(ChatRuntimeRules.ERROR_NOT_FOUND), passwordError = null)
                    }
                    status == 429 -> updateIfCurrent(roomId, generation) {
                        it.copy(passwordError = ChatRuntimeRules.ERROR_RATE_LIMITED)
                    }
                    else -> updateIfCurrent(roomId, generation) {
                        it.copy(passwordError = if (e is IllegalArgumentException) e.message ?: ChatRuntimeRules.ERROR_BAD_REQUEST else mapRepoError(e))
                    }
                }
            },
        )
    }

    override suspend fun reconnect(roomId: String) {
        val gen = currentGeneration()
        if (!isCurrent(roomId, gen)) return
        try {
            repository.reconnect(roomId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isCurrent(roomId, gen)) return
            updateIfCurrent(roomId, gen) {
                it.copy(connection = ChatConnectionState.Failed(mapRepoError(e), retryable = true))
            }
        }
    }

    override suspend fun markRead(roomId: String, messageId: String?) {
        val gen = currentGeneration()
        if (!isCurrent(roomId, gen)) return
        try { repository.markRead(roomId, messageId) } catch (_: Exception) {}
    }

    override fun onDraftChanged(roomId: String, text: String, generation: Long) {
        if (!updateIfCurrent(roomId, generation) { it.copy(draft = text) }) return
        synchronized(lock) {
            if (!isCurrentLocked(roomId, generation)) return
            draftDebounceJob?.cancel()
            draftDebounceJob = scope.launch {
                try {
                    delay(draftDebounceMs)
                } catch (_: CancellationException) {
                    return@launch
                }
                if (!isCurrent(roomId, generation)) return@launch
                try { repository.saveDraft(roomId, text) } catch (_: Exception) {}
            }
        }
    }

    override suspend fun flushDraft(roomId: String) {
        synchronized(lock) {
            draftDebounceJob?.cancel(); draftDebounceJob = null
        }
        val text = _state.value.let { if (it.roomId == roomId) it.draft else null } ?: return
        try { repository.saveDraft(roomId, text) } catch (_: Exception) {}
    }

    override fun flushDraftAsync(roomId: String) {
        synchronized(lock) {
            draftDebounceJob?.cancel(); draftDebounceJob = null
        }
        val text = _state.value.let { if (it.roomId == roomId) it.draft else null } ?: return
        scope.launch {
            try { repository.saveDraft(roomId, text) } catch (_: Exception) {}
        }
    }

    override fun clearUnreadDivider(roomId: String) {
        val gen = currentGeneration()
        updateIfCurrent(roomId, gen) { it.copy(showUnreadDivider = false, firstUnreadMessageId = null) }
    }

    override fun dismissBannerError(roomId: String) {
        val gen = currentGeneration()
        updateIfCurrent(roomId, gen) { it.copy(bannerError = null) }
    }

    override fun dismissError(roomId: String) {
        val gen = currentGeneration()
        updateIfCurrent(roomId, gen) { it.copy(error = null) }
    }

    override fun notifyTyping(roomId: String, generation: Long) {
        // ChatRepository 未暴露客户端 typing 发送入口；输入中展示由服务端广播驱动。
    }

    override suspend fun pause(roomId: String) {
        // 草稿立即落盘；Socket 生命周期由 AppShell 调 ChatRepository.closeRoom 管理（后台 30s 宽限）。
        flushDraft(roomId)
    }

    override suspend fun resume(roomId: String) {
        val gen = currentGeneration()
        if (!isCurrent(roomId, gen)) return
        val conn = _state.value.connection
        if (conn is ChatConnectionState.Idle || conn is ChatConnectionState.WaitingForNetwork || conn is ChatConnectionState.Reconnecting) {
            try { repository.openRoom(roomId) } catch (_: Exception) {}
        }
    }

    override suspend fun detach(roomId: String) {
        flushDraft(roomId)
    }

    // ---------------------------------------------------------------- 工具

    private fun DomainChatMessage.toItem(roomId: String): ChatMessageItem = ChatMessageItem(
        id = id,
        clientId = clientId,
        roomId = roomId.ifBlank { this.roomId },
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
            DeliveryState.SYNCED -> ChatDeliveryStatus.SYNCED
            DeliveryState.PENDING -> ChatDeliveryStatus.PENDING
            DeliveryState.UPLOADING -> ChatDeliveryStatus.UPLOADING
            DeliveryState.SENDING -> ChatDeliveryStatus.SENDING
            DeliveryState.FAILED -> ChatDeliveryStatus.FAILED
        },
        localError = localError,
    )

    private fun ConnectionState.toChatConnection(): ChatConnectionState = when (this) {
        ConnectionState.Idle -> ChatConnectionState.Idle
        ConnectionState.Connecting -> ChatConnectionState.Connecting
        ConnectionState.Connected -> ChatConnectionState.Connected
        is ConnectionState.Reconnecting -> ChatConnectionState.Reconnecting(attempt, nextDelayMs, reason)
        is ConnectionState.WaitingForNetwork -> ChatConnectionState.WaitingForNetwork(reason)
        is ConnectionState.AccessDenied -> ChatConnectionState.AccessDenied(roomId, message)
        ConnectionState.AuthExpired -> ChatConnectionState.AuthExpired
    }

    private fun mapRepoError(e: Throwable): String {
        if (e is ApiException) {
            return ChatRuntimeRules.mapError(
                ChatBackendException(
                    status = e.status,
                    message = e.message,
                    retryable = e.retryable,
                    authExpired = e.isSessionExpired,
                    authRequired = e.isRoomAuthExpired,
                    retryAfterMs = e.retryAfterMs,
                ),
            )
        }
        return ChatRuntimeRules.mapError(ChatBackendException(0, e.message ?: ""))
    }

    private fun isCurrent(roomId: String, gen: Long): Boolean = synchronized(lock) { isCurrentLocked(roomId, gen) }

    private fun isCurrentLocked(roomId: String, gen: Long): Boolean =
        gen == generation && activeRoomId == roomId && _state.value.roomId == roomId

    private fun updateIfCurrent(
        roomId: String,
        gen: Long,
        transform: (ChatRuntimeState) -> ChatRuntimeState,
    ): Boolean {
        synchronized(lock) {
            if (!isCurrentLocked(roomId, gen)) return false
            _state.value = transform(_state.value)
            return true
        }
    }

    /** 释放适配器作用域（测试/进程退出）。 */
    fun shutdown() {
        synchronized(lock) {
            generation = generationCounter.incrementAndGet()
            activeRoomId = null
            roomJobs.forEach { it.cancel() }
            roomJobs = emptyList()
            draftDebounceJob?.cancel(); draftDebounceJob = null
            typingClearJob?.cancel(); typingClearJob = null
            _state.value = ChatRuntimeState()
        }
    }
}

/**
 * T4 ChatRepository 版运行时装配入口（T7/T8 注入用）：
 * ```
 * val factory = RepositoryChatRuntime.factory(container.chatRepository, roomId, container.appScope)
 * val vm: ChatViewModel = viewModel(key = "chat:$roomId", factory = factory)
 * // 离开页面时：vm.release()（内部 closeRoom + 落盘草稿）
 * ```
 */
object RepositoryChatRuntime {
    fun createController(
        repository: ChatRepository,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    ): ChatController = RepositoryChatController(repository, scope)

    fun factory(
        repository: ChatRepository,
        roomId: String,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    ): ViewModelProvider.Factory = ChatViewModel.factory(createController(repository, scope), roomId)

    fun createViewModel(
        repository: ChatRepository,
        roomId: String,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    ): ChatViewModel = ChatViewModel(createController(repository, scope), roomId)
}
