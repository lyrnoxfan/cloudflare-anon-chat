package com.lyrnox.qingliao.feature.chat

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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

/**
 * 聊天运行时默认实现（T6）。
 *
 * 负责：
 * - 分页（首页/更早消息/重连 resync），按 id 去重、按 (createdAt,id) 排序；
 * - 发送（稳定 clientId 的乐观气泡）、发送中/失败/重试/取消；
 * - 未读分隔线位置（打开时快照，随后 markRead 清零未读）；
 * - 持久草稿（输入去抖 300ms + onStop/切房/发送时落盘或清除）；
 * - 断线重连状态机（退避 1/2/4/8/15s + 0–20% 抖动、上限 18s、网络恢复立即重连）；
 * - 前后台同步（后台宽限期 30s 后关闭 Socket 转 Idle，回前台缓存优先 + resync）；
 * - 搜索、成员/在线人数、输入中（3 秒过期）。
 *
 * 并发约束：所有挂起操作在 await 之后都用 roomId + generation 双校验，
 * 旧房间/旧连接的迟到结果一律丢弃，不写入当前房间。
 */
class ChatRuntimeController(
    private val backend: ChatBackend,
    private val draftStore: ChatDraftStore,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val jitter: () -> Double = { kotlin.random.Random.nextDouble(0.0, 0.2) },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val backgroundGraceMs: Long = ChatRuntimeRules.BACKGROUND_GRACE_MS,
    private val draftDebounceMs: Long = ChatRuntimeRules.DRAFT_DEBOUNCE_MS,
    private val pingIntervalMs: Long = ChatRuntimeRules.HEARTBEAT_INTERVAL_MS,
    private val heartbeatTimeoutMs: Long = ChatRuntimeRules.HEARTBEAT_TIMEOUT_MS,
    private val typingTtlMs: Long = ChatRuntimeRules.TYPING_TTL_MS,
    private val autoRetryLimit: Int = ChatRuntimeRules.AUTO_RETRY_LIMIT,
) : ChatController {

    private val lock = Any()
    private val _state = MutableStateFlow(ChatRuntimeState())
    override val state: StateFlow<ChatRuntimeState> = _state.asStateFlow()

    private var generation: Long = 0L
    private var activeRoomId: String? = null
    private var paused: Boolean = false
    private var socket: ChatSocketHandle? = null
    private var socketToken: Long = 0L
    private var roomJob: Job? = null
    private var reconnectJob: Job? = null
    private var heartbeatJob: Job? = null
    private var pauseJob: Job? = null
    private var draftDebounceJob: Job? = null
    private var networkJob: Job? = null
    private val sendJobs = HashMap<String, Job>()

    private var nextCursor: String? = null
    private var olderLoaded: Boolean = false
    private var pendingReconnectAttempt: Int = 0
    private var lastInboundAt: Long = 0L
    private var lastTypingSentAt: Long = 0L
    private var unreadPending: Int = 0
    private var sessionIdCache: String? = null
    private val generationCounter = AtomicLong(0L)
    private val rejoinTimes = ArrayDeque<Long>()
    private var readyStableJob: Job? = null
    private var resyncAnchorId: String? = null
    private val rejoinMutex = Mutex()
    private var rejoinEpoch: Long = 0L

    override fun currentGeneration(): Long = synchronized(lock) { generation }

    // ---------------------------------------------------------------- 房间生命周期

    override suspend fun openRoom(roomId: String) {
        val room = roomId.trim()
        if (room.isEmpty()) return

        var sameRoom = false
        var oldRoom: String? = null
        var oldDraft = ""
        var switching = false
        synchronized(lock) {
            if (activeRoomId == room && _state.value.roomId == room) {
                sameRoom = true
            } else {
                switching = true
                oldRoom = activeRoomId
                oldDraft = _state.value.draft
                generation = generationCounter.incrementAndGet()
                activeRoomId = room
                paused = false
                nextCursor = null
                olderLoaded = false
                pendingReconnectAttempt = 0
                unreadPending = 0
                resyncAnchorId = null
                cancelRoomScopedLocked()
                _state.value = ChatRuntimeState(
                    roomId = room,
                    generation = generation,
                    loading = true,
                    connection = ChatConnectionState.Connecting,
                    offline = !backend.isOnline(),
                )
            }
        }

        if (sameRoom) {
            // 同房间快速重开也必须递增 openGeneration 并取消旧协程/旧 Socket，
            // 旧结果按 generation 丢弃；保留已显示消息与草稿，避免闪屏。
            flushDraft(room)
            var gen = 0L
            synchronized(lock) {
                if (activeRoomId != room) return
                generation = generationCounter.incrementAndGet()
                gen = generation
                paused = false
                nextCursor = null
                olderLoaded = false
                pendingReconnectAttempt = 0
                unreadPending = 0
                resyncAnchorId = null
                cancelRoomScopedLocked()
                _state.value = _state.value.copy(
                    generation = gen,
                    loading = _state.value.messages.isEmpty(),
                    refreshing = _state.value.messages.isNotEmpty(),
                    error = null,
                    bannerError = null,
                    connection = ChatConnectionState.Connecting,
                    syncGap = false,
                    resyncing = false,
                    loadingOlder = false,
                    loadOlderError = null,
                    passwordError = null,
                    offline = !backend.isOnline(),
                )
            }
            ensureNetworkJob(room, gen)
            synchronized(lock) {
                if (!isCurrentLocked(room, gen)) return
                roomJob?.cancel()
                roomJob = scope.launch { loadInitialAndConnect(room, gen) }
            }
            return
        }
        if (!switching) return

        if (oldRoom != null && oldDraft.isNotEmpty()) {
            persistDraft(oldRoom, oldDraft)
        }

        val gen = synchronized(lock) { generation }
        val online = backend.isOnline()
        ensureNetworkJob(room, gen)

        val initialDraft = try { draftStore.load(room) } catch (_: Exception) { "" }
        val cached = try { backend.cachedMessages(room) } catch (_: Exception) { emptyList() }
        val unread = try { backend.unreadCount(room) } catch (_: Exception) { 0 }
        val roomName = try { backend.roomName(room) } catch (_: Exception) { "" }
        val sid = try { backend.sessionId() } catch (_: Exception) { null }
        sessionIdCache = sid

        synchronized(lock) {
            if (gen == generation && activeRoomId == room) unreadPending = unread
        }
        updateIfCurrent(room, gen) { st ->
            st.copy(
                draft = initialDraft,
                roomName = roomName,
                messages = ChatRuntimeRules.mergeMessages(cached, emptyList(), sid),
                loading = true,
                offline = !online,
            )
        }
        synchronized(lock) {
            if (gen == generation && activeRoomId == room) {
                roomJob?.cancel()
                roomJob = scope.launch { loadInitialAndConnect(room, gen) }
            }
        }
    }

    override suspend fun closeRoom(roomId: String) {
        val room = roomId
        var draft = ""
        synchronized(lock) {
            if (activeRoomId != room) return
            draft = _state.value.draft
            generation = generationCounter.incrementAndGet()
            activeRoomId = null
            paused = false
            nextCursor = null
            olderLoaded = false
            pendingReconnectAttempt = 0
            unreadPending = 0
            cancelRoomScopedLocked()
            _state.value = ChatRuntimeState()
        }
        if (draft.isNotEmpty()) persistDraft(room, draft)
    }

    override fun closeRoomAsync(roomId: String) {
        scope.launch { closeRoom(roomId) }
    }

    /** 必须在持有 [lock] 时调用。 */
    private fun cancelRoomScopedLocked() {
        roomJob?.cancel(); roomJob = null
        reconnectJob?.cancel(); reconnectJob = null
        heartbeatJob?.cancel(); heartbeatJob = null
        pauseJob?.cancel(); pauseJob = null
        draftDebounceJob?.cancel(); draftDebounceJob = null
        networkJob?.cancel(); networkJob = null
        sendJobs.values.forEach { it.cancel() }
        sendJobs.clear()
        readyStableJob?.cancel(); readyStableJob = null
        rejoinTimes.clear()
        resyncAnchorId = null
        socketToken += 1
        val s = socket
        socket = null
        try { s?.close(1000, "") } catch (_: Exception) {}
    }

    // ---------------------------------------------------------------- 首屏 / 重连 / 心跳

    /**
     * HTTP 403（房间授权过期）单飞续期：用本地口令 rejoin 一次，成功后原请求重试一次；
     * 并发请求共用同一 rejoin 结果（通过 rejoinEpoch 判断是否已被其他协程续期）。
     */
    private suspend fun rejoinForRoom(room: String, gen: Long, seenEpoch: Long): Boolean {
        return rejoinMutex.withLock {
            if (!isCurrent(room, gen)) return@withLock false
            if (rejoinEpoch != seenEpoch) return@withLock true
            val password = try { backend.savedPassword(room) } catch (_: Exception) { "" }
            if (password.isBlank()) return@withLock false
            try {
                backend.joinRoom(room, password)
                rejoinEpoch += 1
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
        }
    }

    private suspend fun loadHistoryWithRejoin(room: String, gen: Long, before: String?): ChatHistoryPage {
        val epoch = synchronized(lock) { rejoinEpoch }
        return try {
            backend.loadHistory(room, before)
        } catch (e: ChatBackendException) {
            if (e.status == 403 && e.authRequired) {
                if (rejoinForRoom(room, gen, epoch)) backend.loadHistory(room, before) else throw e
            } else {
                throw e
            }
        }
    }

    private suspend fun loadInitialAndConnect(room: String, gen: Long) {
        if (!isCurrent(room, gen)) return
        val online = backend.isOnline()
        updateIfCurrent(room, gen) { st ->
            st.copy(
                loading = st.messages.isEmpty(),
                refreshing = st.messages.isNotEmpty(),
                error = null,
                bannerError = null,
                offline = !online,
                connection = ChatConnectionState.Connecting,
            )
        }
        if (!online) {
            updateIfCurrent(room, gen) { st ->
                val msg = ChatRuntimeRules.ERROR_NETWORK
                if (st.messages.isEmpty()) {
                    st.copy(loading = false, refreshing = false, error = msg, connection = ChatConnectionState.WaitingForNetwork(msg))
                } else {
                    st.copy(loading = false, refreshing = false, bannerError = msg, connection = ChatConnectionState.WaitingForNetwork(msg))
                }
            }
            return
        }
        try {
            val page = loadHistoryWithRejoin(room, gen, null)
            if (!isCurrent(room, gen)) return
            val sid = sessionIdCache ?: try { backend.sessionId() } catch (_: Exception) { null }.also { sessionIdCache = it }
            synchronized(lock) {
                if (!isCurrentLocked(room, gen)) return
                val st = _state.value
                val unreadSnapshot = unreadPending
                val hadNoCursor = nextCursor == null
                val merged = ChatRuntimeRules.mergeMessages(st.messages, page.messages, sid)
                val anchorId = when {
                    st.firstUnreadMessageId != null && st.showUnreadDivider -> st.firstUnreadMessageId
                    unreadSnapshot > 0 -> ChatRuntimeRules.unreadAnchorId(merged, unreadSnapshot)
                    else -> null
                }
                val canSetCursor = !olderLoaded || hadNoCursor
                if (canSetCursor) {
                    nextCursor = page.next
                    if (page.next == null) olderLoaded = false
                }
                unreadPending = 0
                _state.value = st.copy(
                    messages = merged,
                    loading = false,
                    refreshing = false,
                    error = null,
                    bannerError = null,
                    offline = false,
                    hasMore = if (canSetCursor) page.next != null else st.hasMore,
                    firstUnreadMessageId = anchorId,
                    showUnreadDivider = anchorId != null,
                )
            }
            val latest = _state.value.messages.lastOrNull { it.id.isNotBlank() }?.id
            if (latest != null) {
                try { backend.markRead(room, latest) } catch (_: Exception) {}
            }
            if (!isCurrent(room, gen)) return
            connectSocket(room, gen)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isCurrent(room, gen)) return
            val msg = ChatRuntimeRules.mapError(e)
            val conn = ChatRuntimeRules.connectionForError(e, room)
            updateIfCurrent(room, gen) { st ->
                val hasContent = st.messages.isNotEmpty()
                when {
                    conn != null -> st.copy(
                        loading = false,
                        refreshing = false,
                        error = if (hasContent) null else msg,
                        bannerError = if (hasContent) msg else null,
                        connection = conn,
                        authExpired = conn is ChatConnectionState.AuthExpired,
                    )
                    !backend.isOnline() -> st.copy(
                        loading = false,
                        refreshing = false,
                        offline = true,
                        error = if (hasContent) null else msg,
                        bannerError = if (hasContent) msg else null,
                        connection = ChatConnectionState.WaitingForNetwork(msg),
                    )
                    else -> st.copy(
                        loading = false,
                        refreshing = false,
                        error = if (hasContent) null else msg,
                        bannerError = if (hasContent) msg else null,
                        connection = ChatConnectionState.Failed(msg, (e as? ChatBackendException)?.retryable ?: true),
                    )
                }
            }
        }
    }

    private fun ensureNetworkJob(room: String, gen: Long) {
        synchronized(lock) {
            if (!isCurrentLocked(room, gen)) return
            networkJob?.cancel()
            networkJob = scope.launch {
                try {
                    backend.observeNetwork().collect { online ->
                        if (!isCurrent(room, gen)) return@collect
                        updateIfCurrent(room, gen) { it.copy(offline = !online) }
                        if (!online) return@collect
                        val conn = _state.value.connection
                        when {
                            conn is ChatConnectionState.WaitingForNetwork -> reconnectAfterNetwork(room, gen)
                            conn is ChatConnectionState.Reconnecting -> reconnectImmediately(room, gen)
                            conn is ChatConnectionState.Failed && conn.retryable -> reconnectAfterNetwork(room, gen)
                        }
                    }
                } catch (_: CancellationException) {
                } catch (_: Exception) {
                }
            }
        }
    }

    private suspend fun reconnectAfterNetwork(room: String, gen: Long) {
        if (!isCurrent(room, gen)) return
        if (_state.value.messages.isEmpty()) {
            synchronized(lock) {
                if (!isCurrentLocked(room, gen)) return
                roomJob?.cancel()
                roomJob = scope.launch { loadInitialAndConnect(room, gen) }
            }
        } else {
            reconnectImmediately(room, gen)
        }
    }

    private fun connectSocket(room: String, gen: Long) {
        var token = 0L
        synchronized(lock) {
            if (!isCurrentLocked(room, gen)) return
            socketToken += 1
            token = socketToken
            val old = socket
            socket = null
            try { old?.close(1000, "") } catch (_: Exception) {}
        }
        val listener = object : ChatSocketListener {
            private fun valid(): Boolean = synchronized(lock) {
                isCurrentLocked(room, gen) && token == socketToken
            }

            override fun onOpen() {
                synchronized(lock) {
                    if (isCurrentLocked(room, gen) && token == socketToken) lastInboundAt = clock()
                }
            }

            override fun onReady() {
                if (!valid()) return
                scope.launch {
                    synchronized(lock) {
                        if (!isCurrentLocked(room, gen) || token != socketToken) return@launch
                        lastInboundAt = clock()
                        pendingReconnectAttempt = 0
                    }
                    updateIfCurrent(room, gen) {
                        it.copy(connection = ChatConnectionState.Connected, offline = false, error = null, bannerError = null)
                    }
                    synchronized(lock) {
                        if (isCurrentLocked(room, gen) && token == socketToken) {
                            readyStableJob?.cancel()
                            readyStableJob = scope.launch {
                                try {
                                    delay(ChatRuntimeRules.READY_STABLE_RESET_MS)
                                } catch (_: CancellationException) {
                                    return@launch
                                }
                                synchronized(lock) {
                                    if (isCurrentLocked(room, gen) &&
                                        token == socketToken &&
                                        _state.value.connection is ChatConnectionState.Connected
                                    ) {
                                        rejoinTimes.clear()
                                    }
                                }
                            }
                        }
                    }
                    startHeartbeat(room, gen, token)
                    resyncLatest(room, gen)
                }
            }

            override fun onMessage(message: ChatMessageItem) {
                if (!valid()) return
                scope.launch {
                    synchronized(lock) {
                        if (!isCurrentLocked(room, gen) || token != socketToken) return@launch
                        lastInboundAt = clock()
                    }
                    val sid = sessionIdCache ?: try { backend.sessionId() } catch (_: Exception) { null }.also { sessionIdCache = it }
                    var matchedClientId: String? = null
                    updateIfCurrent(room, gen) { st ->
                        if (message.clientId.isNotBlank() && st.messages.any { it.id.isBlank() && it.clientId == message.clientId }) {
                            matchedClientId = message.clientId
                        }
                        st.copy(messages = ChatRuntimeRules.mergeMessages(st.messages, listOf(message), sid))
                    }
                    matchedClientId?.let { cid ->
                        synchronized(lock) { sendJobs.remove(cid) }
                    }
                    val latest = _state.value.messages.lastOrNull { it.id.isNotBlank() }?.id
                    if (latest != null) {
                        try { backend.markRead(room, latest) } catch (_: Exception) {}
                    }
                }
            }

            override fun onDeleted(messageId: String) {
                if (!valid()) return
                scope.launch {
                    synchronized(lock) {
                        if (!isCurrentLocked(room, gen) || token != socketToken) return@launch
                        lastInboundAt = clock()
                    }
                    updateIfCurrent(room, gen) { st ->
                        st.copy(messages = ChatRuntimeRules.markDeleted(st.messages, messageId))
                    }
                }
            }

            override fun onPresence(members: List<ChatMember>, count: Int) {
                if (!valid()) return
                scope.launch {
                    synchronized(lock) {
                        if (!isCurrentLocked(room, gen) || token != socketToken) return@launch
                        lastInboundAt = clock()
                    }
                    updateIfCurrent(room, gen) { st ->
                        // presence 是完整快照：用最新列表整体替换（不能与旧列表求并集，否则离线成员残留）
                        val latest = ChatRuntimeRules.dedupeMembers(members)
                        st.copy(members = latest, onlineCount = if (count > 0) count else latest.size)
                    }
                }
            }

            override fun onTyping(id: String, nickname: String) {
                if (!valid()) return
                scope.launch {
                    synchronized(lock) {
                        if (!isCurrentLocked(room, gen) || token != socketToken) return@launch
                        lastInboundAt = clock()
                    }
                    val expires = clock() + typingTtlMs
                    updateIfCurrent(room, gen) { st ->
                        val others = st.typingUsers.filterNot { it.id == id }
                        st.copy(typingUsers = others + ChatTypingUser(id = id, nickname = nickname, expiresAt = expires))
                    }
                    scope.launch {
                        delay(typingTtlMs + 50)
                        if (!isCurrent(room, gen)) return@launch
                        val now = clock()
                        updateIfCurrent(room, gen) { st ->
                            st.copy(typingUsers = st.typingUsers.filter { it.expiresAt > now })
                        }
                    }
                }
            }

            override fun onPong() {
                synchronized(lock) {
                    if (isCurrentLocked(room, gen) && token == socketToken) lastInboundAt = clock()
                }
            }

            override fun onClosed(code: Int, reason: String) {
                synchronized(lock) {
                    if (!isCurrentLocked(room, gen) || token != socketToken) return
                    socketToken += 1
                    socket = null
                    heartbeatJob?.cancel(); heartbeatJob = null
                    readyStableJob?.cancel(); readyStableJob = null
                }
                if (code == 1000) {
                    updateIfCurrent(room, gen) { st ->
                        if (st.connection is ChatConnectionState.Idle) st else st.copy(connection = ChatConnectionState.Idle)
                    }
                    return
                }
                scope.launch {
                    if (!isCurrent(room, gen)) return@launch
                    if (code == 4003) handleAuthClose(room, gen)
                    else handleDisconnect(room, gen, reason.ifBlank { "连接已断开" })
                }
            }

            override fun onFailure(message: String, retryable: Boolean, httpStatus: Int?) {
                synchronized(lock) {
                    if (!isCurrentLocked(room, gen) || token != socketToken) return
                    socketToken += 1
                    socket = null
                    heartbeatJob?.cancel(); heartbeatJob = null
                    readyStableJob?.cancel(); readyStableJob = null
                }
                scope.launch {
                    if (!isCurrent(room, gen)) return@launch
                    when {
                        httpStatus == 401 -> handleAuthExpired(room, gen)
                        httpStatus == 403 -> handleAuthClose(room, gen)
                        !backend.isOnline() -> updateIfCurrent(room, gen) {
                            it.copy(offline = true, connection = ChatConnectionState.WaitingForNetwork(ChatRuntimeRules.ERROR_NETWORK))
                        }
                        else -> scheduleReconnect(room, gen, message.ifBlank { ChatRuntimeRules.ERROR_NETWORK })
                    }
                }
            }
        }
        val handle = try {
            backend.openSocket(room, listener)
        } catch (e: Exception) {
            synchronized(lock) {
                if (isCurrentLocked(room, gen) && token == socketToken) {
                    socketToken += 1
                    socket = null
                }
            }
            scope.launch {
                if (!isCurrent(room, gen)) return@launch
                if (!backend.isOnline()) {
                    updateIfCurrent(room, gen) {
                        it.copy(offline = true, connection = ChatConnectionState.WaitingForNetwork(ChatRuntimeRules.ERROR_NETWORK))
                    }
                } else {
                    scheduleReconnect(room, gen, ChatRuntimeRules.ERROR_NETWORK)
                }
            }
            return
        }
        synchronized(lock) {
            if (isCurrentLocked(room, gen) && token == socketToken) {
                socket = handle
            } else {
                try { handle.close(1000, "") } catch (_: Exception) {}
            }
        }
    }

    private fun startHeartbeat(room: String, gen: Long, token: Long) {
        synchronized(lock) {
            if (!isCurrentLocked(room, gen) || token != socketToken) return
            heartbeatJob?.cancel()
            heartbeatJob = scope.launch {
                try {
                    while (isActive) {
                        delay(pingIntervalMs)
                        val alive = synchronized(lock) { isCurrentLocked(room, gen) && token == socketToken }
                        if (!alive) break
                        val last = synchronized(lock) { lastInboundAt }
                        if (clock() - last > heartbeatTimeoutMs) {
                            forceReconnect(room, gen, "连接超时")
                            break
                        }
                        val s = synchronized(lock) {
                            if (isCurrentLocked(room, gen) && token == socketToken) socket else null
                        }
                        try { s?.sendPing() } catch (_: Exception) {}
                    }
                } catch (_: CancellationException) {
                }
            }
        }
    }

    private fun forceReconnect(room: String, gen: Long, reason: String) {
        if (!isCurrent(room, gen)) return
        synchronized(lock) {
            if (!isCurrentLocked(room, gen)) return
            socketToken += 1
            val s = socket
            socket = null
            heartbeatJob?.cancel(); heartbeatJob = null
            reconnectJob?.cancel(); reconnectJob = null
            try { s?.close(1000, "") } catch (_: Exception) {}
        }
        scope.launch {
            if (!isCurrent(room, gen)) return@launch
            scheduleReconnect(room, gen, reason)
        }
    }

    private fun scheduleReconnect(room: String, gen: Long, reason: String) {
        if (!isCurrent(room, gen)) return
        if (!backend.isOnline()) {
            updateIfCurrent(room, gen) {
                it.copy(offline = true, connection = ChatConnectionState.WaitingForNetwork(ChatRuntimeRules.ERROR_NETWORK))
            }
            return
        }
        var attempt = 0
        var delayMs = 0L
        synchronized(lock) {
            if (!isCurrentLocked(room, gen)) return
            if (reconnectJob?.isActive == true) return
            pendingReconnectAttempt += 1
            attempt = pendingReconnectAttempt
            delayMs = ChatRuntimeRules.backoffDelayMs(attempt, jitter())
            heartbeatJob?.cancel(); heartbeatJob = null
        }
        updateIfCurrent(room, gen) {
            it.copy(connection = ChatConnectionState.Reconnecting(attempt, delayMs, reason))
        }
        synchronized(lock) {
            if (!isCurrentLocked(room, gen)) return
            reconnectJob = scope.launch {
                try {
                    delay(delayMs)
                } catch (_: CancellationException) {
                    return@launch
                }
                synchronized(lock) {
                    if (!isCurrentLocked(room, gen)) return@launch
                    reconnectJob = null
                }
                if (!backend.isOnline()) {
                    updateIfCurrent(room, gen) {
                        it.copy(offline = true, connection = ChatConnectionState.WaitingForNetwork(ChatRuntimeRules.ERROR_NETWORK))
                    }
                    return@launch
                }
                updateIfCurrent(room, gen) { it.copy(connection = ChatConnectionState.Connecting) }
                connectSocket(room, gen)
            }
        }
    }

    private suspend fun handleDisconnect(room: String, gen: Long, reason: String) {
        if (!isCurrent(room, gen)) return
        if (!backend.isOnline()) {
            updateIfCurrent(room, gen) {
                it.copy(offline = true, connection = ChatConnectionState.WaitingForNetwork(ChatRuntimeRules.ERROR_NETWORK))
            }
            return
        }
        scheduleReconnect(room, gen, reason)
    }

    private suspend fun handleAuthClose(room: String, gen: Long) {
        if (!isCurrent(room, gen)) return
        val valid = try { backend.verifySession() } catch (_: Exception) { null }
        if (!isCurrent(room, gen)) return
        if (valid == false) {
            handleAuthExpired(room, gen)
            return
        }
        val now = clock()
        var overLimit = false
        synchronized(lock) {
            if (!isCurrentLocked(room, gen)) return
            while (rejoinTimes.isNotEmpty() && now - rejoinTimes.first() > ChatRuntimeRules.REJOIN_WINDOW_MS) {
                rejoinTimes.removeFirst()
            }
            if (rejoinTimes.size >= ChatRuntimeRules.MAX_AUTO_REJOIN) overLimit = true
        }
        if (overLimit) {
            updateIfCurrent(room, gen) {
                it.copy(
                    connection = ChatConnectionState.AccessDenied(room, ChatRuntimeRules.ERROR_REJOIN_LIMIT),
                    bannerError = ChatRuntimeRules.ERROR_REJOIN_LIMIT,
                )
            }
            return
        }
        val password = try { backend.savedPassword(room) } catch (_: Exception) { "" }
        if (password.isBlank()) {
            updateIfCurrent(room, gen) {
                it.copy(
                    connection = ChatConnectionState.AccessDenied(room, ChatRuntimeRules.ERROR_ROOM_PASSWORD),
                    bannerError = ChatRuntimeRules.ERROR_ROOM_PASSWORD,
                )
            }
            return
        }
        try {
            backend.joinRoom(room, password)
            if (!isCurrent(room, gen)) return
            synchronized(lock) {
                if (isCurrentLocked(room, gen)) rejoinTimes.addLast(clock())
            }
            // rejoin 成功后仍按退避序列重连（至少 1s），不在同一回调内立即重开 WebSocket
            scheduleReconnect(room, gen, "房间授权已恢复，正在重连")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isCurrent(room, gen)) return
            val be = e as? ChatBackendException
            when {
                be?.status == 403 -> updateIfCurrent(room, gen) {
                    it.copy(
                        connection = ChatConnectionState.AccessDenied(room, ChatRuntimeRules.ERROR_ROOM_PASSWORD),
                        bannerError = ChatRuntimeRules.ERROR_ROOM_PASSWORD,
                    )
                }
                be?.status == 404 -> updateIfCurrent(room, gen) {
                    it.copy(connection = ChatConnectionState.NotFound(ChatRuntimeRules.ERROR_NOT_FOUND))
                }
                be?.status == 401 -> handleAuthExpired(room, gen)
                else -> handleDisconnect(room, gen, ChatRuntimeRules.mapError(e))
            }
        }
    }

    private fun handleAuthExpired(room: String, gen: Long) {
        synchronized(lock) {
            if (!isCurrentLocked(room, gen)) return
            reconnectJob?.cancel(); reconnectJob = null
            heartbeatJob?.cancel(); heartbeatJob = null
            readyStableJob?.cancel(); readyStableJob = null
            pauseJob?.cancel(); pauseJob = null
            socketToken += 1
            val s = socket
            socket = null
            sendJobs.values.forEach { it.cancel() }
            sendJobs.clear()
            try { s?.close(1000, "") } catch (_: Exception) {}
        }
        updateIfCurrent(room, gen) { st ->
            st.copy(
                connection = ChatConnectionState.AuthExpired,
                authExpired = true,
                offline = false,
                error = if (st.messages.isEmpty()) ChatRuntimeRules.ERROR_SESSION_EXPIRED else null,
                bannerError = if (st.messages.isEmpty()) null else ChatRuntimeRules.ERROR_SESSION_EXPIRED,
                messages = st.messages.map { m ->
                    if (m.id.isBlank() && m.delivery != ChatDeliveryStatus.FAILED && m.delivery != ChatDeliveryStatus.CANCELLED) {
                        m.copy(delivery = ChatDeliveryStatus.FAILED, localError = ChatRuntimeRules.ERROR_OUTBOX_SESSION_EXPIRED)
                    } else {
                        m
                    }
                },
            )
        }
    }

    override suspend fun reconnect(roomId: String) {
        val room = roomId
        val gen = synchronized(lock) {
            if (activeRoomId != room) return
            generation
        }
        if (!isCurrent(room, gen)) return
        if (!backend.isOnline()) {
            updateIfCurrent(room, gen) {
                it.copy(offline = true, connection = ChatConnectionState.WaitingForNetwork(ChatRuntimeRules.ERROR_NETWORK))
            }
            return
        }
        synchronized(lock) {
            if (!isCurrentLocked(room, gen)) return
            rejoinTimes.clear()
            readyStableJob?.cancel(); readyStableJob = null
            pendingReconnectAttempt = 0
            reconnectJob?.cancel(); reconnectJob = null
            heartbeatJob?.cancel(); heartbeatJob = null
            socketToken += 1
            val s = socket
            socket = null
            try { s?.close(1000, "") } catch (_: Exception) {}
        }
        updateIfCurrent(room, gen) {
            it.copy(connection = ChatConnectionState.Connecting, bannerError = null, passwordError = null)
        }
        if (_state.value.messages.isEmpty()) {
            synchronized(lock) {
                if (!isCurrentLocked(room, gen)) return
                roomJob?.cancel()
                roomJob = scope.launch {
                    // 手动重连同样至少延迟 1s，避免与旧回调/限流碰撞
                    try { delay(1_000L) } catch (_: CancellationException) { return@launch }
                    if (!isCurrent(room, gen)) return@launch
                    loadInitialAndConnect(room, gen)
                }
            }
        } else {
            // 手动重连重置退避计数，但仍至少等待 1s（attempt=1 → 1s + 抖动）
            scheduleReconnect(room, gen, "手动重连")
        }
    }

    /** 网络恢复/回前台：立即重连（attempt 归零，不延迟）。 */
    private fun reconnectImmediately(room: String, gen: Long) {
        if (!isCurrent(room, gen)) return
        if (!backend.isOnline()) {
            updateIfCurrent(room, gen) {
                it.copy(offline = true, connection = ChatConnectionState.WaitingForNetwork(ChatRuntimeRules.ERROR_NETWORK))
            }
            return
        }
        synchronized(lock) {
            if (!isCurrentLocked(room, gen)) return
            pendingReconnectAttempt = 0
            reconnectJob?.cancel(); reconnectJob = null
            heartbeatJob?.cancel(); heartbeatJob = null
            readyStableJob?.cancel(); readyStableJob = null
            socketToken += 1
            val s = socket
            socket = null
            try { s?.close(1000, "") } catch (_: Exception) {}
        }
        updateIfCurrent(room, gen) {
            it.copy(connection = ChatConnectionState.Connecting, bannerError = null, passwordError = null)
        }
        if (_state.value.messages.isEmpty()) {
            synchronized(lock) {
                if (!isCurrentLocked(room, gen)) return
                roomJob?.cancel()
                roomJob = scope.launch { loadInitialAndConnect(room, gen) }
            }
        } else {
            connectSocket(room, gen)
        }
    }

    override suspend fun refresh(roomId: String) {
        val gen = currentGeneration()
        if (!isCurrent(roomId, gen)) return
        if (!backend.isOnline()) {
            val msg = ChatRuntimeRules.ERROR_NETWORK
            updateIfCurrent(roomId, gen) { st ->
                st.copy(
                    offline = true,
                    loading = false,
                    refreshing = false,
                    connection = ChatConnectionState.WaitingForNetwork(msg),
                    error = if (st.messages.isEmpty()) msg else st.error,
                    bannerError = if (st.messages.isNotEmpty()) msg else st.bannerError,
                )
            }
            return
        }
        if (_state.value.messages.isEmpty()) {
            synchronized(lock) {
                if (!isCurrentLocked(roomId, gen)) return
                roomJob?.cancel()
                roomJob = scope.launch { loadInitialAndConnect(roomId, gen) }
            }
            return
        }
        resyncLatest(roomId, gen)
        if (!isCurrent(roomId, gen)) return
        val conn = _state.value.connection
        if (conn is ChatConnectionState.Failed ||
            conn is ChatConnectionState.Reconnecting ||
            conn is ChatConnectionState.WaitingForNetwork ||
            conn is ChatConnectionState.Idle
        ) {
            reconnect(roomId)
        }
    }

    /**
     * 重连/手动刷新补偿（T1 最终契约）：
     * 以断开前最新已确认消息为锚点，从最新页连续向前翻页，直到命中锚点 / 无 next / 达到 20 页或 1000 条上限；
     * 每页按 id 去重、按 clientId 对账 Outbox、应用 deleted=true 墓碑；不清空已加载的更早分页与游标。
     * 达到上限仍未衔接时置 syncGap=true，用户可继续 loadOlder 补拉。
     */
    private suspend fun resyncLatest(room: String, gen: Long): Boolean {
        if (!isCurrent(room, gen)) return false
        val existingConfirmed = _state.value.messages.filter { it.id.isNotBlank() }
        val anchorId = existingConfirmed.lastOrNull()?.id
        val hadNoCursor = synchronized(lock) { nextCursor == null }
        val cursorBefore = synchronized(lock) { nextCursor }
        updateIfCurrent(room, gen) {
            it.copy(
                resyncing = true,
                refreshing = it.messages.isNotEmpty(),
                loading = it.messages.isEmpty() && it.loading,
            )
        }
        return try {
            val incoming = ArrayList<ChatMessageItem>()
            var cursor: String? = null
            var oldestNext: String? = null
            var reachedAnchor = anchorId == null
            var pages = 0
            var total = 0
            while (true) {
                val page = loadHistoryWithRejoin(room, gen, cursor)
                if (!isCurrent(room, gen)) return false
                pages += 1
                total += page.messages.size
                incoming.addAll(page.messages)
                oldestNext = page.next
                if (anchorId != null && page.messages.any { it.id == anchorId }) {
                    reachedAnchor = true
                    break
                }
                val next = page.next
                if (next == null) {
                    reachedAnchor = true
                    break
                }
                if (pages >= ChatRuntimeRules.MAX_RESYNC_PAGES || total >= ChatRuntimeRules.MAX_RESYNC_MESSAGES) break
                cursor = next
            }
            if (!isCurrent(room, gen)) return false
            val sid = sessionIdCache ?: try { backend.sessionId() } catch (_: Exception) { null }.also { sessionIdCache = it }
            val gap = !reachedAnchor
            synchronized(lock) {
                if (!isCurrentLocked(room, gen)) return false
                val st = _state.value
                // 与 loadOlder 并发时以“游标未被别人改动”为条件，避免把已前移的游标覆盖回旧值
                val cursorUnchanged = nextCursor == cursorBefore
                val setCursor = (!olderLoaded || hadNoCursor) && cursorUnchanged
                if (setCursor) nextCursor = oldestNext
                resyncAnchorId = if (gap) anchorId else null
                val merged = ChatRuntimeRules.mergeMessages(st.messages, incoming, sid)
                val terminal = st.connection is ChatConnectionState.AccessDenied ||
                    st.connection is ChatConnectionState.AuthExpired ||
                    st.connection is ChatConnectionState.NotFound
                _state.value = st.copy(
                    messages = merged,
                    loading = false,
                    refreshing = false,
                    resyncing = false,
                    syncGap = gap,
                    error = if (terminal) st.error else null,
                    bannerError = if (terminal) st.bannerError else null,
                    offline = false,
                    hasMore = if (setCursor) oldestNext != null else st.hasMore,
                )
            }
            // 重连/刷新补偿完成后同步已读位置（聊天页当前可见）
            val latest = _state.value.messages.lastOrNull { it.id.isNotBlank() }?.id
            if (latest != null) {
                try { backend.markRead(room, latest) } catch (_: Exception) {}
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isCurrent(room, gen)) return false
            val msg = ChatRuntimeRules.mapError(e)
            val conn = ChatRuntimeRules.connectionForError(e, room)
            updateIfCurrent(room, gen) { st ->
                val hasContent = st.messages.isNotEmpty()
                when {
                    conn != null -> st.copy(
                        loading = false,
                        refreshing = false,
                        resyncing = false,
                        error = if (hasContent) null else msg,
                        bannerError = if (hasContent) msg else null,
                        connection = conn,
                        authExpired = conn is ChatConnectionState.AuthExpired,
                    )
                    else -> st.copy(
                        loading = false,
                        refreshing = false,
                        resyncing = false,
                        offline = !backend.isOnline(),
                        error = if (hasContent) null else msg,
                        bannerError = if (hasContent) msg else null,
                    )
                }
            }
            false
        }
    }

    // ---------------------------------------------------------------- 分页

    override suspend fun loadOlder(roomId: String, generation: Long): ChatLoadOlderResult {
        if (!isCurrent(roomId, generation)) return ChatLoadOlderResult.Stale
        val cursor: String?
        val hasMoreNow: Boolean
        synchronized(lock) {
            if (!isCurrentLocked(roomId, generation)) return ChatLoadOlderResult.Stale
            if (_state.value.loadingOlder) return ChatLoadOlderResult.Busy
            cursor = nextCursor
            hasMoreNow = _state.value.hasMore && cursor != null
        }
        if (!hasMoreNow) return ChatLoadOlderResult.NoMore
        if (!backend.isOnline()) {
            updateIfCurrent(roomId, generation) {
                it.copy(loadOlderError = ChatRuntimeRules.ERROR_NETWORK, offline = true)
            }
            return ChatLoadOlderResult.Error(ChatRuntimeRules.ERROR_NETWORK, true)
        }
        updateIfCurrent(roomId, generation) { it.copy(loadingOlder = true, loadOlderError = null) }
        return try {
            val page = loadHistoryWithRejoin(roomId, generation, cursor)
            if (!isCurrent(roomId, generation)) return ChatLoadOlderResult.Stale
            val sid = sessionIdCache ?: try { backend.sessionId() } catch (_: Exception) { null }.also { sessionIdCache = it }
            var loaded = 0
            synchronized(lock) {
                if (!isCurrentLocked(roomId, generation)) return ChatLoadOlderResult.Stale
                val st = _state.value
                val anchorId = resyncAnchorId
                val hitAnchor = anchorId != null && page.messages.any { it.id == anchorId }
                val clearGap = hitAnchor || page.next == null
                val beforeIds = st.messages.mapNotNull { m -> m.id.takeIf { it.isNotBlank() } }.toHashSet()
                loaded = page.messages.count { it.id.isNotBlank() && !beforeIds.contains(it.id) }
                val merged = ChatRuntimeRules.mergeMessages(st.messages, page.messages, sid)
                nextCursor = page.next
                olderLoaded = true
                if (clearGap) resyncAnchorId = null
                _state.value = st.copy(
                    messages = merged,
                    loadingOlder = false,
                    loadOlderError = null,
                    hasMore = page.next != null,
                    offline = false,
                    syncGap = if (clearGap) false else st.syncGap,
                )
            }
            ChatLoadOlderResult.Success(loaded, page.next != null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isCurrent(roomId, generation)) return ChatLoadOlderResult.Stale
            val be = e as? ChatBackendException
            if (be?.status == 400) {
                // 游标失效：丢弃本地 next，重新拉第一页按 id 合并，不删除已加载旧消息
                synchronized(lock) {
                    if (isCurrentLocked(roomId, generation)) nextCursor = null
                }
                updateIfCurrent(roomId, generation) { it.copy(loadingOlder = false, loadOlderError = null) }
                val ok = resyncLatest(roomId, generation)
                if (!isCurrent(roomId, generation)) return ChatLoadOlderResult.Stale
                return if (ok) ChatLoadOlderResult.Error("分页已重新同步，请重试加载更早消息", true)
                else ChatLoadOlderResult.Error(ChatRuntimeRules.mapError(e), true)
            }
            val msg = ChatRuntimeRules.mapError(e)
            updateIfCurrent(roomId, generation) {
                it.copy(loadingOlder = false, loadOlderError = msg, offline = !backend.isOnline())
            }
            ChatLoadOlderResult.Error(msg, be?.retryable ?: true)
        }
    }

    // ---------------------------------------------------------------- 发送 / Outbox 重试 / 删除

    override suspend fun sendText(roomId: String, text: String, generation: Long): ChatSendResult {
        if (!isCurrent(roomId, generation)) return ChatSendResult.Stale
        val error = ChatRuntimeRules.validateOutgoingText(text)
        if (error != null) return ChatSendResult.Rejected(error)
        val normalized = ChatRuntimeRules.normalizeOutgoingText(text)
        val clientId = ChatRuntimeRules.newClientId()
        val sid = sessionIdCache ?: try { backend.sessionId() } catch (_: Exception) { null }.also { sessionIdCache = it }
        val optimistic = ChatMessageItem(
            id = "",
            clientId = clientId,
            roomId = roomId,
            nickname = "",
            authorId = sid.orEmpty(),
            kind = "text",
            text = normalized,
            mine = true,
            createdAt = clock(),
            delivery = if (backend.isOnline()) ChatDeliveryStatus.SENDING else ChatDeliveryStatus.PENDING,
            localError = null,
        )
        var applied = false
        updateIfCurrent(roomId, generation) { st ->
            applied = true
            st.copy(
                messages = ChatRuntimeRules.mergeMessages(st.messages, listOf(optimistic), sid),
                draft = "",
                bannerError = null,
            )
        }
        if (!applied) return ChatSendResult.Stale
        synchronized(lock) {
            draftDebounceJob?.cancel(); draftDebounceJob = null
        }
        try { draftStore.clear(roomId) } catch (_: Exception) {}
        launchSend(roomId, generation, clientId, normalized, attempt = 0)
        return ChatSendResult.Enqueued
    }

    private fun launchSend(room: String, gen: Long, clientId: String, text: String, attempt: Int) {
        synchronized(lock) {
            if (!isCurrentLocked(room, gen)) return
            sendJobs[clientId]?.cancel()
            val job = scope.launch {
                try {
                    performSend(room, gen, clientId, text, attempt)
                } finally {
                    val me = coroutineContext[Job]
                    synchronized(lock) {
                        if (sendJobs[clientId] === me) sendJobs.remove(clientId)
                    }
                }
            }
            sendJobs[clientId] = job
        }
    }

    private suspend fun performSend(
        room: String,
        gen: Long,
        clientId: String,
        text: String,
        attempt: Int,
        rejoinTried: Boolean = false,
    ) {
        if (!isCurrent(room, gen)) return
        if (!backend.isOnline()) {
            updateOutboxState(room, gen, clientId) {
                it.copy(delivery = ChatDeliveryStatus.PENDING, localError = null)
            }
            val online = try {
                backend.observeNetwork().first { it }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (!online || !isCurrent(room, gen)) return
            updateOutboxState(room, gen, clientId) {
                it.copy(delivery = ChatDeliveryStatus.SENDING, localError = null)
            }
            performSend(room, gen, clientId, text, attempt, rejoinTried)
            return
        }
        updateOutboxState(room, gen, clientId) {
            it.copy(delivery = ChatDeliveryStatus.SENDING, localError = null)
        }
        try {
            val confirmed = backend.sendText(room, text, clientId)
            if (!isCurrent(room, gen)) return
            val sid = sessionIdCache ?: try { backend.sessionId() } catch (_: Exception) { null }.also { sessionIdCache = it }
            val withClientId = confirmed.copy(clientId = confirmed.clientId.ifBlank { clientId })
            updateIfCurrent(room, gen) { st ->
                val withoutOptimistic = ChatRuntimeRules.removeOutbox(st.messages, clientId)
                st.copy(messages = ChatRuntimeRules.mergeMessages(withoutOptimistic, listOf(withClientId), sid))
            }
            if (confirmed.id.isNotBlank()) {
                try { backend.markRead(room, confirmed.id) } catch (_: Exception) {}
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isCurrent(room, gen)) return
            val be = e as? ChatBackendException
            when {
                be != null && (be.authExpired || be.status == 401) -> {
                    updateOutboxState(room, gen, clientId) {
                        it.copy(delivery = ChatDeliveryStatus.FAILED, localError = ChatRuntimeRules.ERROR_OUTBOX_SESSION_EXPIRED)
                    }
                    handleAuthExpired(room, gen)
                }
                be != null && be.status == 403 && be.authRequired -> {
                    if (rejoinTried) {
                        updateOutboxState(room, gen, clientId) {
                            it.copy(delivery = ChatDeliveryStatus.FAILED, localError = ChatRuntimeRules.ERROR_ROOM_PASSWORD)
                        }
                        updateIfCurrent(room, gen) {
                            it.copy(connection = ChatConnectionState.AccessDenied(room, ChatRuntimeRules.ERROR_ROOM_PASSWORD))
                        }
                    } else {
                        val password = try { backend.savedPassword(room) } catch (_: Exception) { "" }
                        if (password.isBlank()) {
                            updateOutboxState(room, gen, clientId) {
                                it.copy(delivery = ChatDeliveryStatus.FAILED, localError = ChatRuntimeRules.ERROR_ROOM_PASSWORD)
                            }
                            updateIfCurrent(room, gen) {
                                it.copy(connection = ChatConnectionState.AccessDenied(room, ChatRuntimeRules.ERROR_ROOM_PASSWORD))
                            }
                        } else {
                            try {
                                rejoinMutex.withLock { backend.joinRoom(room, password) }
                                if (!isCurrent(room, gen)) return
                                performSend(room, gen, clientId, text, attempt, rejoinTried = true)
                            } catch (re: CancellationException) {
                                throw re
                            } catch (re: Exception) {
                                if (!isCurrent(room, gen)) return
                                val rbe = re as? ChatBackendException
                                when {
                                    rbe?.status == 403 -> {
                                        updateOutboxState(room, gen, clientId) {
                                            it.copy(delivery = ChatDeliveryStatus.FAILED, localError = ChatRuntimeRules.ERROR_ROOM_PASSWORD)
                                        }
                                        updateIfCurrent(room, gen) {
                                            it.copy(connection = ChatConnectionState.AccessDenied(room, ChatRuntimeRules.ERROR_ROOM_PASSWORD))
                                        }
                                    }
                                    rbe?.status == 404 -> {
                                        updateOutboxState(room, gen, clientId) {
                                            it.copy(delivery = ChatDeliveryStatus.FAILED, localError = ChatRuntimeRules.ERROR_NOT_FOUND)
                                        }
                                        updateIfCurrent(room, gen) {
                                            it.copy(connection = ChatConnectionState.NotFound(ChatRuntimeRules.ERROR_NOT_FOUND))
                                        }
                                    }
                                    else -> retryOrFail(room, gen, clientId, text, attempt, re, rejoinTried = true)
                                }
                            }
                        }
                    }
                }
                be != null && be.status == 409 -> {
                    resyncLatest(room, gen)
                    if (!isCurrent(room, gen)) return
                    val reconciled = _state.value.messages.any { it.id.isNotBlank() && it.clientId == clientId }
                    if (reconciled) {
                        updateIfCurrent(room, gen) { st ->
                            st.copy(messages = ChatRuntimeRules.removeOutbox(st.messages, clientId))
                        }
                    } else {
                        updateOutboxState(room, gen, clientId) {
                            it.copy(delivery = ChatDeliveryStatus.FAILED, localError = ChatRuntimeRules.ERROR_CONFLICT)
                        }
                    }
                }
                be != null && (be.status == 400 || be.status == 413 || be.status == 415 || be.status == 404) -> {
                    val msg = ChatRuntimeRules.mapError(be)
                    updateOutboxState(room, gen, clientId) {
                        it.copy(delivery = ChatDeliveryStatus.FAILED, localError = msg)
                    }
                    if (be.status == 404) {
                        updateIfCurrent(room, gen) {
                            it.copy(connection = ChatConnectionState.NotFound(ChatRuntimeRules.ERROR_NOT_FOUND))
                        }
                    }
                }
                else -> retryOrFail(room, gen, clientId, text, attempt, e, rejoinTried)
            }
        }
    }

    private suspend fun retryOrFail(
        room: String,
        gen: Long,
        clientId: String,
        text: String,
        attempt: Int,
        error: Exception,
        rejoinTried: Boolean,
    ) {
        if (!isCurrent(room, gen)) return
        val retryable = (error as? ChatBackendException)?.retryable ?: true
        if (!retryable) {
            updateOutboxState(room, gen, clientId) {
                it.copy(delivery = ChatDeliveryStatus.FAILED, localError = ChatRuntimeRules.mapError(error))
            }
            return
        }
        if (!backend.isOnline()) {
            updateOutboxState(room, gen, clientId) {
                it.copy(delivery = ChatDeliveryStatus.PENDING, localError = null)
            }
            val online = try {
                backend.observeNetwork().first { it }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (!online || !isCurrent(room, gen)) return
            updateOutboxState(room, gen, clientId) {
                it.copy(delivery = ChatDeliveryStatus.SENDING, localError = null)
            }
            performSend(room, gen, clientId, text, attempt, rejoinTried)
            return
        }
        if (attempt >= autoRetryLimit) {
            updateOutboxState(room, gen, clientId) {
                it.copy(delivery = ChatDeliveryStatus.FAILED, localError = ChatRuntimeRules.mapError(error))
            }
            return
        }
        val delayMs = ChatRuntimeRules.autoRetryDelayMs(attempt + 1, jitter())
        updateOutboxState(room, gen, clientId) {
            it.copy(delivery = ChatDeliveryStatus.SENDING, localError = null)
        }
        delay(delayMs)
        if (!isCurrent(room, gen)) return
        performSend(room, gen, clientId, text, attempt + 1, rejoinTried)
    }

    override suspend fun retryOutbox(roomId: String, clientId: String, generation: Long) {
        if (!isCurrent(roomId, generation)) return
        val msg = _state.value.messages.firstOrNull { it.id.isBlank() && it.clientId == clientId } ?: return
        if (msg.delivery != ChatDeliveryStatus.FAILED) return
        updateOutboxState(roomId, generation, clientId) {
            it.copy(delivery = ChatDeliveryStatus.SENDING, localError = null)
        }
        launchSend(roomId, generation, clientId, msg.text, attempt = 0)
    }

    override suspend fun cancelOutbox(roomId: String, clientId: String) {
        val gen = currentGeneration()
        if (!isCurrent(roomId, gen)) return
        synchronized(lock) { sendJobs.remove(clientId)?.cancel() }
        updateIfCurrent(roomId, gen) { st ->
            st.copy(messages = ChatRuntimeRules.removeOutbox(st.messages, clientId))
        }
    }

    override suspend fun deleteMessage(roomId: String, messageId: String, generation: Long): Result<Unit> {
        if (!isCurrent(roomId, generation)) {
            return Result.failure(IllegalStateException(ChatRuntimeRules.ERROR_GENERIC))
        }
        return try {
            backend.deleteMessage(roomId, messageId)
            if (!isCurrent(roomId, generation)) {
                return Result.failure(IllegalStateException(ChatRuntimeRules.ERROR_GENERIC))
            }
            updateIfCurrent(roomId, generation) { st ->
                st.copy(messages = ChatRuntimeRules.markDeleted(st.messages, messageId))
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isCurrent(roomId, generation)) {
                return Result.failure(IllegalStateException(ChatRuntimeRules.ERROR_GENERIC))
            }
            Result.failure(IllegalStateException(ChatRuntimeRules.mapError(e)))
        }
    }

    // ---------------------------------------------------------------- 搜索 / 口令

    override suspend fun search(roomId: String, query: String, generation: Long): Result<List<ChatSearchHit>> {
        val error = ChatRuntimeRules.validateSearchQuery(query)
        if (error != null) return Result.failure(IllegalArgumentException(error))
        if (!isCurrent(roomId, generation)) {
            return Result.failure(IllegalStateException(ChatRuntimeRules.ERROR_GENERIC))
        }
        return try {
            val results = backend.search(roomId, query.trim())
            if (!isCurrent(roomId, generation)) {
                return Result.failure(IllegalStateException(ChatRuntimeRules.ERROR_GENERIC))
            }
            Result.success(results)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isCurrent(roomId, generation)) {
                return Result.failure(IllegalStateException(ChatRuntimeRules.ERROR_GENERIC))
            }
            Result.failure(IllegalStateException(ChatRuntimeRules.mapError(e)))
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
        try {
            backend.joinRoom(roomId, pwd)
            if (!isCurrent(roomId, generation)) return
            synchronized(lock) { if (isCurrentLocked(roomId, generation)) pendingReconnectAttempt = 0 }
            updateIfCurrent(roomId, generation) {
                it.copy(connection = ChatConnectionState.Connecting, passwordError = null, bannerError = null)
            }
            synchronized(lock) {
                if (!isCurrentLocked(roomId, generation)) return
                roomJob?.cancel()
                roomJob = scope.launch { loadInitialAndConnect(roomId, generation) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isCurrent(roomId, generation)) return
            val be = e as? ChatBackendException
            when {
                be?.status == 403 -> updateIfCurrent(roomId, generation) {
                    it.copy(passwordError = ChatRuntimeRules.ERROR_WRONG_PASSWORD)
                }
                be?.status == 404 -> updateIfCurrent(roomId, generation) {
                    it.copy(connection = ChatConnectionState.NotFound(ChatRuntimeRules.ERROR_NOT_FOUND), passwordError = null)
                }
                be?.status == 429 -> updateIfCurrent(roomId, generation) {
                    it.copy(passwordError = ChatRuntimeRules.ERROR_RATE_LIMITED)
                }
                else -> updateIfCurrent(roomId, generation) {
                    it.copy(passwordError = ChatRuntimeRules.mapError(e))
                }
            }
        }
    }

    // ---------------------------------------------------------------- 草稿 / 已读 / 输入中 / 提示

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
                persistDraft(roomId, text)
            }
        }
    }

    override suspend fun flushDraft(roomId: String) {
        synchronized(lock) {
            draftDebounceJob?.cancel(); draftDebounceJob = null
        }
        val text = _state.value.let { if (it.roomId == roomId) it.draft else null } ?: return
        persistDraft(roomId, text)
    }

    override fun flushDraftAsync(roomId: String) {
        synchronized(lock) {
            draftDebounceJob?.cancel(); draftDebounceJob = null
        }
        val text = _state.value.let { if (it.roomId == roomId) it.draft else null } ?: return
        scope.launch { persistDraft(roomId, text) }
    }

    private suspend fun persistDraft(roomId: String, text: String) {
        try {
            if (text.isEmpty()) draftStore.clear(roomId) else draftStore.save(roomId, text)
        } catch (_: Exception) {
        }
    }

    override suspend fun markRead(roomId: String, messageId: String?) {
        val gen = currentGeneration()
        if (!isCurrent(roomId, gen)) return
        val latest = messageId ?: _state.value.messages.lastOrNull { it.id.isNotBlank() }?.id
        try { backend.markRead(roomId, latest) } catch (_: Exception) {}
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
        synchronized(lock) {
            if (!isCurrentLocked(roomId, generation)) return
            val now = clock()
            if (now - lastTypingSentAt < ChatRuntimeRules.TYPING_THROTTLE_MS) return
            val s = socket ?: return
            lastTypingSentAt = now
            try { s.sendTyping() } catch (_: Exception) {}
        }
    }

    // ---------------------------------------------------------------- 前后台同步

    override suspend fun pause(roomId: String) {
        val room = roomId
        flushDraft(room)
        synchronized(lock) {
            if (activeRoomId != room) return
            val gen = generation
            pauseJob?.cancel()
            pauseJob = scope.launch {
                try {
                    delay(backgroundGraceMs)
                } catch (_: CancellationException) {
                    return@launch
                }
                var closed = false
                synchronized(lock) {
                    if (isCurrentLocked(room, gen)) {
                        paused = true
                        closed = true
                        reconnectJob?.cancel(); reconnectJob = null
                        heartbeatJob?.cancel(); heartbeatJob = null
                        socketToken += 1
                        val s = socket
                        socket = null
                        try { s?.close(1000, "") } catch (_: Exception) {}
                    }
                }
                if (closed) {
                    updateIfCurrent(room, gen) { it.copy(connection = ChatConnectionState.Idle) }
                }
            }
        }
    }

    override suspend fun resume(roomId: String) {
        val room = roomId
        var needsReopen = false
        var immediateReconnect = false
        var gen = 0L
        synchronized(lock) {
            if (activeRoomId != room) return
            gen = generation
            pauseJob?.cancel(); pauseJob = null
            val conn = _state.value.connection
            when {
                paused || conn is ChatConnectionState.Idle -> {
                    paused = false
                    needsReopen = true
                }
                conn is ChatConnectionState.WaitingForNetwork ||
                    conn is ChatConnectionState.Reconnecting ||
                    (conn is ChatConnectionState.Failed && conn.retryable) -> {
                    immediateReconnect = true
                }
            }
        }
        when {
            needsReopen -> {
                updateIfCurrent(room, gen) {
                    it.copy(
                        connection = ChatConnectionState.Connecting,
                        loading = it.messages.isEmpty(),
                        refreshing = it.messages.isNotEmpty(),
                        bannerError = null,
                        error = null,
                    )
                }
                synchronized(lock) {
                    if (!isCurrentLocked(room, gen)) return
                    roomJob?.cancel()
                    roomJob = scope.launch { loadInitialAndConnect(room, gen) }
                }
            }
            immediateReconnect -> reconnectImmediately(room, gen)
            else -> Unit
        }
    }

    override suspend fun detach(roomId: String) {
        flushDraft(roomId)
    }

    // ---------------------------------------------------------------- 工具

    private fun updateOutboxState(
        room: String,
        gen: Long,
        clientId: String,
        transform: (ChatMessageItem) -> ChatMessageItem,
    ): Boolean = updateIfCurrent(room, gen) { st ->
        st.copy(messages = ChatRuntimeRules.updateOutbox(st.messages, clientId, transform))
    }

    private fun isCurrent(roomId: String, gen: Long): Boolean = synchronized(lock) {
        isCurrentLocked(roomId, gen)
    }

    /** 必须在持有 [lock] 时调用。 */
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

    /** 取消 Controller 作用域（测试/进程退出用；正常页面销毁用 [detach]/[closeRoom]）。 */
    fun shutdown() {
        synchronized(lock) {
            generation = generationCounter.incrementAndGet()
            activeRoomId = null
            cancelRoomScopedLocked()
            _state.value = ChatRuntimeState()
        }
    }
}
