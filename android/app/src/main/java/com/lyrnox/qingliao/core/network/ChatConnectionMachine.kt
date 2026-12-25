package com.lyrnox.qingliao.core.network

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.random.Random

/** 鉴权失败（WS 401/403/4003 或 resync 401/403）后由上层给出的处理结果。 */
sealed interface SocketAuthOutcome {
    /** 已用本地口令 rejoin 成功；由状态机退避后重连（不紧循环）。 */
    data object Retry : SocketAuthOutcome
    data object SessionExpired : SocketAuthOutcome
    data class AccessDenied(val roomId: String, val message: String) : SocketAuthOutcome
    data class Terminal(val message: String) : SocketAuthOutcome
    data class RetryLater(val retryAfterMs: Long? = null) : SocketAuthOutcome
}

interface ChatConnectionHost {
    /** WS ready 后补拉最新历史（需自行校验 roomId + generation）。 */
    suspend fun onResync(roomId: String, generation: Long)

    suspend fun onSocketEvent(roomId: String, generation: Long, event: ChatSocketEvent)

    suspend fun onSocketAuthFailure(
        roomId: String,
        generation: Long,
        httpStatus: Int?,
        closeCode: Int?,
    ): SocketAuthOutcome

    fun onConnectionReady(roomId: String, generation: Long) {}

    fun onConnectionError(roomId: String, message: String) {}
}

private sealed interface MachineCmd {
    data class Open(val roomId: String, val done: CompletableDeferred<Unit>) : MachineCmd
    data class Close(val roomId: String?, val done: CompletableDeferred<Unit>) : MachineCmd
    data class Reconnect(val roomId: String, val done: CompletableDeferred<Unit>) : MachineCmd
    data class Stop(val roomId: String?, val state: ConnectionState, val done: CompletableDeferred<Unit>) : MachineCmd
    data class Opened(val gen: Long, val roomId: String, val socket: ChatSocket) : MachineCmd
    data class Event(val gen: Long, val roomId: String, val socket: ChatSocket, val event: ChatSocketEvent) : MachineCmd
    data class Failed(
        val gen: Long,
        val roomId: String,
        val socket: ChatSocket,
        val error: ApiException,
        val status: Int?,
    ) : MachineCmd
    data class Closed(val gen: Long, val roomId: String, val socket: ChatSocket, val code: Int, val reason: String) : MachineCmd
    data class Network(val online: Boolean) : MachineCmd
    data class RetryTick(val gen: Long, val roomId: String) : MachineCmd
    data class HeartbeatTimeout(val gen: Long, val roomId: String, val waitingForReady: Boolean = false) : MachineCmd
    data class StableTick(val gen: Long, val roomId: String) : MachineCmd
    data class ResyncDone(
        val gen: Long,
        val roomId: String,
        val error: ApiException?,
        val denied: RoomAccessDeniedException?,
    ) : MachineCmd
}

/**
 * 单房间 WebSocket 状态机：
 * - 每连接单调 generation + socket 身份校验，旧回调/旧异步结果全部丢弃；
 * - 退避 1/2/4/8/15s + 0–20% 抖动，上限 18s；ready 且补拉成功后重置 attempt；
 * - ready 后触发 resync，成功后进入 Connected；25s ping，60s 无入站帧判死重连；
 * - 401/403/4003 交给 host 单飞处理；rejoin 成功也先退避再重连，且每连接周期只恢复一次；
 * - 404 终态停止重连；离线转 WaitingForNetwork，网络恢复立即重连（重置 attempt）。
 */
class ChatConnectionMachine(
    private val api: QingliaoApi,
    private val networkMonitor: NetworkMonitor,
    private val scope: CoroutineScope,
    private val host: ChatConnectionHost,
    private val random: Random = Random.Default,
    private val pingIntervalMs: Long = ApiConstants.PING_INTERVAL_MS,
    private val heartbeatTimeoutMs: Long = ApiConstants.HEARTBEAT_TIMEOUT_MS,
    private val readyTimeoutMs: Long = ApiConstants.CONNECT_READY_TIMEOUT_MS,
    private val stableConnectionMs: Long = ApiConstants.STABLE_CONNECTION_MS,
) {
    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Idle)
    val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _activeRoomId = MutableStateFlow<String?>(null)
    val activeRoomId: StateFlow<String?> = _activeRoomId.asStateFlow()

    private val commands = Channel<MachineCmd>(Channel.UNLIMITED)
    @Volatile private var generationCounter = 0L
    @Volatile private var activeGen = 0L
    @Volatile private var activeRoom: String? = null
    @Volatile private var socket: ChatSocket? = null
    @Volatile private var lastInboundAt = 0L
    @Volatile private var closedByUser = false

    private var attempt = 0
    private var authRecoveryUsed = false
    private var authRecoveryCount = 0
    private val authRecoveryWindow = ArrayDeque<Long>()
    private var heartbeatJob: Job? = null
    private var readyTimeoutJob: Job? = null
    private var resyncJob: Job? = null
    private var reconnectJob: Job? = null
    private var stableJob: Job? = null

    fun currentGeneration(): Long = activeGen
    fun currentRoomId(): String? = activeRoom

    private val actorJob = scope.launch {
        for (cmd in commands) {
            try {
                handle(cmd)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // 单条命令异常不终止状态机；未完成的调用方用超时/取消兜底。
                when (cmd) {
                    is MachineCmd.Open -> cmd.done.complete(Unit)
                    is MachineCmd.Close -> cmd.done.complete(Unit)
                    is MachineCmd.Reconnect -> cmd.done.complete(Unit)
                    is MachineCmd.Stop -> cmd.done.complete(Unit)
                    else -> Unit
                }
            }
        }
    }

    private val networkJob = scope.launch {
        networkMonitor.isOnline.collect { online ->
            commands.trySend(MachineCmd.Network(online))
        }
    }

    suspend fun open(roomId: String) {
        val done = CompletableDeferred<Unit>()
        commands.send(MachineCmd.Open(roomId, done))
        done.await()
    }

    suspend fun close(roomId: String) {
        val done = CompletableDeferred<Unit>()
        commands.send(MachineCmd.Close(roomId, done))
        done.await()
    }

    suspend fun reconnect(roomId: String) {
        val done = CompletableDeferred<Unit>()
        commands.send(MachineCmd.Reconnect(roomId, done))
        done.await()
    }

    suspend fun stop(roomId: String? = null, state: ConnectionState = ConnectionState.Idle) {
        val done = CompletableDeferred<Unit>()
        commands.send(MachineCmd.Stop(roomId, state, done))
        done.await()
    }

    fun shutdown() {
        commands.close()
        actorJob.cancel()
        networkJob.cancel()
        cancelAllJobs()
        val old = socket
        socket = null
        try {
            old?.close(ApiConstants.CLOSE_NORMAL, "关闭")
        } catch (_: Throwable) {
            // 忽略。
        }
    }

    private suspend fun handle(cmd: MachineCmd) {
        when (cmd) {
            is MachineCmd.Open -> {
                handleOpen(cmd.roomId)
                cmd.done.complete(Unit)
            }
            is MachineCmd.Close -> {
                handleClose(cmd.roomId)
                cmd.done.complete(Unit)
            }
            is MachineCmd.Reconnect -> {
                handleReconnect(cmd.roomId)
                cmd.done.complete(Unit)
            }
            is MachineCmd.Stop -> {
                handleStop(cmd.roomId, cmd.state)
                cmd.done.complete(Unit)
            }
            is MachineCmd.Opened -> handleOpened(cmd)
            is MachineCmd.Event -> handleEvent(cmd)
            is MachineCmd.Failed -> handleFailed(cmd)
            is MachineCmd.Closed -> handleClosed(cmd)
            is MachineCmd.Network -> handleNetwork(cmd.online)
            is MachineCmd.RetryTick -> handleRetryTick(cmd)
            is MachineCmd.HeartbeatTimeout -> handleHeartbeatTimeout(cmd)
            is MachineCmd.StableTick -> handleStableTick(cmd)
            is MachineCmd.ResyncDone -> handleResyncDone(cmd)
        }
    }

    private fun isCurrent(gen: Long, roomId: String): Boolean =
        gen == activeGen && roomId == activeRoom && !closedByUser

    private fun isCurrentSocket(gen: Long, roomId: String, s: ChatSocket): Boolean =
        isCurrent(gen, roomId) && socket === s

    private fun cancelSocketJobs() {
        heartbeatJob?.cancel(); heartbeatJob = null
        readyTimeoutJob?.cancel(); readyTimeoutJob = null
        resyncJob?.cancel(); resyncJob = null
        stableJob?.cancel(); stableJob = null
    }

    private fun cancelReconnect() {
        reconnectJob?.cancel(); reconnectJob = null
    }

    private fun cancelAllJobs() {
        cancelSocketJobs()
        cancelReconnect()
    }

    private fun teardownConnection(
        clearRoom: Boolean,
        closeCode: Int = ApiConstants.CLOSE_NORMAL,
        reason: String = "",
    ) {
        cancelAllJobs()
        val old = socket
        socket = null
        try {
            old?.close(closeCode, reason)
        } catch (_: Throwable) {
            // 忽略关闭异常。
        }
        activeGen = ++generationCounter
        if (clearRoom) {
            activeRoom = null
            _activeRoomId.value = null
        }
    }

    private fun handleOpen(roomId: String) {
        if (roomId.isBlank()) return
        if (activeRoom == roomId) {
            val st = _state.value
            if (st is ConnectionState.Connecting ||
                st is ConnectionState.Connected ||
                st is ConnectionState.Reconnecting ||
                st is ConnectionState.WaitingForNetwork
            ) {
                return
            }
        }
        teardownConnection(clearRoom = true)
        activeRoom = roomId
        _activeRoomId.value = roomId
        closedByUser = false
        authRecoveryUsed = false
        authRecoveryCount = 0
        authRecoveryWindow.clear()
        attempt = 0
        if (networkMonitor.isOnline.value) {
            _state.value = ConnectionState.Connecting
            startConnect(roomId)
        } else {
            _state.value = ConnectionState.WaitingForNetwork("网络不可用，等待恢复")
        }
    }

    private fun handleClose(roomId: String?) {
        if (roomId != null && activeRoom != null && activeRoom != roomId) return
        closedByUser = true
        teardownConnection(clearRoom = true)
        attempt = 0
        authRecoveryUsed = false
        authRecoveryCount = 0
        authRecoveryWindow.clear()
        _state.value = ConnectionState.Idle
    }

    private fun handleReconnect(roomId: String) {
        if (roomId.isBlank()) return
        if (activeRoom != roomId) {
            if (activeRoom != null) teardownConnection(clearRoom = true)
            activeRoom = roomId
            _activeRoomId.value = roomId
        }
        closedByUser = false
        authRecoveryUsed = false
        authRecoveryCount = 0
        authRecoveryWindow.clear()
        attempt = 0
        cancelAllJobs()
        val old = socket
        socket = null
        try {
            old?.close(ApiConstants.CLOSE_NORMAL, "手动重连")
        } catch (_: Throwable) {
            // 忽略。
        }
        if (networkMonitor.isOnline.value) {
            _state.value = ConnectionState.Connecting
            startConnect(roomId)
        } else {
            _state.value = ConnectionState.WaitingForNetwork("网络不可用，等待恢复")
        }
    }

    private fun handleStop(roomId: String?, state: ConnectionState) {
        if (roomId != null && activeRoom != null && activeRoom != roomId) return
        val clear = roomId == null || activeRoom == roomId
        closedByUser = true
        teardownConnection(clearRoom = clear)
        attempt = 0
        authRecoveryUsed = false
        authRecoveryCount = 0
        _state.value = state
    }

    private fun startConnect(roomId: String) {
        cancelAllJobs()
        val old = socket
        socket = null
        try {
            old?.close(ApiConstants.CLOSE_NORMAL, "重连")
        } catch (_: Throwable) {
            // 忽略。
        }
        val gen = ++generationCounter
        activeGen = gen
        lastInboundAt = System.currentTimeMillis()
        val listener = object : ChatSocketListener {
            override fun onOpen(socket: ChatSocket) {
                commands.trySend(MachineCmd.Opened(gen, roomId, socket))
            }

            override fun onEvent(socket: ChatSocket, event: ChatSocketEvent) {
                commands.trySend(MachineCmd.Event(gen, roomId, socket, event))
            }

            override fun onFailure(socket: ChatSocket, error: ApiException, httpStatus: Int?) {
                commands.trySend(MachineCmd.Failed(gen, roomId, socket, error, httpStatus))
            }

            override fun onClosed(socket: ChatSocket, code: Int, reason: String) {
                commands.trySend(MachineCmd.Closed(gen, roomId, socket, code, reason))
            }
        }
        try {
            val created = api.openSocket(roomId, listener)
            socket = created
            readyTimeoutJob?.cancel()
            readyTimeoutJob = scope.launch {
                delay(readyTimeoutMs)
                commands.trySend(MachineCmd.HeartbeatTimeout(gen, roomId, waitingForReady = true))
            }
        } catch (_: Throwable) {
            scheduleReconnect(roomId, gen, "连接失败")
        }
    }

    private fun handleOpened(cmd: MachineCmd.Opened) {
        if (!isCurrentSocket(cmd.gen, cmd.roomId, cmd.socket)) {
            try {
                cmd.socket.close(ApiConstants.CLOSE_NORMAL, "过期连接")
            } catch (_: Throwable) {
                // 忽略。
            }
            return
        }
        lastInboundAt = System.currentTimeMillis()
    }

    private suspend fun handleEvent(cmd: MachineCmd.Event) {
        if (!isCurrentSocket(cmd.gen, cmd.roomId, cmd.socket)) return
        lastInboundAt = System.currentTimeMillis()
        when (val event = cmd.event) {
            ChatSocketEvent.Ready -> {
                // 每条连接只接受一次 ready，重复帧不能取消正在进行的历史补拉。
                val timeout = readyTimeoutJob ?: return
                timeout.cancel(); readyTimeoutJob = null
                authRecoveryUsed = false
                startHeartbeat(cmd.gen, cmd.roomId)
                resyncJob = scope.launch {
                    var error: ApiException? = null
                    var denied: RoomAccessDeniedException? = null
                    try {
                        host.onResync(cmd.roomId, cmd.gen)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: RoomAccessDeniedException) {
                        denied = e
                    } catch (e: ApiException) {
                        error = e
                    } catch (_: Throwable) {
                        error = ApiException(0, ApiErrorMessages.NETWORK_MESSAGE, ApiErrorKind.NETWORK)
                    }
                    commands.trySend(MachineCmd.ResyncDone(cmd.gen, cmd.roomId, error, denied))
                }
            }
            ChatSocketEvent.Pong -> Unit
            else -> {
                try {
                    host.onSocketEvent(cmd.roomId, cmd.gen, event)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // 事件处理异常不影响连接。
                }
            }
        }
    }

    private fun startHeartbeat(gen: Long, roomId: String) {
        heartbeatJob?.cancel()
        lastInboundAt = System.currentTimeMillis()
        heartbeatJob = scope.launch {
            var lastPing = System.currentTimeMillis()
            val tickMs = (pingIntervalMs / 2).coerceIn(50L, 5_000L)
            while (isActive) {
                delay(tickMs)
                val now = System.currentTimeMillis()
                if (now - lastInboundAt >= heartbeatTimeoutMs) {
                    commands.trySend(MachineCmd.HeartbeatTimeout(gen, roomId))
                    break
                }
                if (now - lastPing >= pingIntervalMs) {
                    lastPing = now
                    try {
                        socket?.sendPing()
                    } catch (_: Throwable) {
                        // 下次心跳超时/失败回调会重连。
                    }
                }
            }
        }
    }

    private fun handleHeartbeatTimeout(cmd: MachineCmd.HeartbeatTimeout) {
        if (!isCurrent(cmd.gen, cmd.roomId) || socket == null) return
        // ready 和超时事件都可能已经入队，取消计时器不会移除队列中的事件。
        if (cmd.waitingForReady && readyTimeoutJob == null) return
        scheduleReconnect(cmd.roomId, cmd.gen, "连接超时")
    }

    private fun handleStableTick(cmd: MachineCmd.StableTick) {
        if (!isCurrent(cmd.gen, cmd.roomId)) return
        if (_state.value is ConnectionState.Connected) {
            authRecoveryCount = 0
            attempt = 0
        }
    }

    private suspend fun handleFailed(cmd: MachineCmd.Failed) {
        if (!isCurrentSocket(cmd.gen, cmd.roomId, cmd.socket)) return
        socket = null
        cancelSocketJobs()
        try {
            cmd.socket.close(ApiConstants.CLOSE_NORMAL, "重连")
        } catch (_: Throwable) {
            // 忽略关闭异常。
        }
        val status = cmd.status
        val error = cmd.error
        when {
            status == 401 || error.isSessionExpired -> handleAuthFailure(cmd.roomId, cmd.gen, 401, null)
            status == 403 || error.kind == ApiErrorKind.FORBIDDEN -> handleAuthFailure(cmd.roomId, cmd.gen, 403, null)
            status == 404 || error.kind == ApiErrorKind.NOT_FOUND -> {
                teardownConnection(clearRoom = true)
                _state.value = ConnectionState.Idle
                host.onConnectionError(cmd.roomId, ApiErrorMessages.ROOM_NOT_FOUND_MESSAGE)
            }
            status == 429 || error.kind == ApiErrorKind.RATE_LIMITED ->
                scheduleReconnect(cmd.roomId, cmd.gen, "请求过于频繁", error.retryAfterMs)
            !networkMonitor.isOnline.value -> {
                cancelReconnect()
                _state.value = ConnectionState.WaitingForNetwork("网络不可用，等待恢复")
            }
            else -> scheduleReconnect(cmd.roomId, cmd.gen, "连接已断开")
        }
    }

    private suspend fun handleClosed(cmd: MachineCmd.Closed) {
        if (!isCurrentSocket(cmd.gen, cmd.roomId, cmd.socket)) return
        socket = null
        cancelSocketJobs()
        when {
            cmd.code == ApiConstants.CLOSE_NORMAL -> {
                teardownConnection(clearRoom = false)
                _state.value = ConnectionState.Idle
            }
            cmd.code == ApiConstants.CLOSE_AUTH -> handleAuthFailure(cmd.roomId, cmd.gen, null, ApiConstants.CLOSE_AUTH)
            !networkMonitor.isOnline.value -> {
                cancelReconnect()
                _state.value = ConnectionState.WaitingForNetwork("网络不可用，等待恢复")
            }
            else -> scheduleReconnect(cmd.roomId, cmd.gen, "连接已断开")
        }
    }

    private suspend fun handleAuthFailure(
        roomId: String,
        gen: Long,
        httpStatus: Int?,
        closeCode: Int?,
    ) {
        if (!isCurrent(gen, roomId)) return
        cancelReconnect()
        val now = System.currentTimeMillis()
        while (authRecoveryWindow.isNotEmpty() && now - authRecoveryWindow.first() > AUTH_RECOVERY_WINDOW_MS) {
            authRecoveryWindow.removeFirst()
        }
        if (authRecoveryUsed || authRecoveryWindow.size >= MAX_AUTH_RECOVERIES_PER_WINDOW) {
            teardownConnection(clearRoom = false)
            _state.value = ConnectionState.AccessDenied(roomId, ApiErrorMessages.ROOM_AUTH_EXPIRED_MESSAGE)
            return
        }
        val outcome = try {
            host.onSocketAuthFailure(roomId, gen, httpStatus, closeCode)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            SocketAuthOutcome.RetryLater(null)
        }
        if (!isCurrent(gen, roomId)) return
        when (outcome) {
            SocketAuthOutcome.Retry -> {
                authRecoveryUsed = true
                authRecoveryWindow.addLast(now)
                authRecoveryCount += 1
                attempt = maxOf(attempt, authRecoveryCount - 1)
                scheduleReconnect(roomId, gen, "授权恢复")
            }
            SocketAuthOutcome.SessionExpired -> {
                teardownConnection(clearRoom = true)
                _state.value = ConnectionState.AuthExpired
            }
            is SocketAuthOutcome.AccessDenied -> {
                teardownConnection(clearRoom = false)
                _state.value = ConnectionState.AccessDenied(outcome.roomId, outcome.message)
            }
            is SocketAuthOutcome.Terminal -> {
                teardownConnection(clearRoom = true)
                _state.value = ConnectionState.Idle
                host.onConnectionError(roomId, outcome.message)
            }
            is SocketAuthOutcome.RetryLater -> {
                scheduleReconnect(roomId, gen, "鉴权失败", outcome.retryAfterMs)
            }
        }
    }

    private suspend fun handleResyncDone(cmd: MachineCmd.ResyncDone) {
        // 断线后到下次连接开始前 generation 仍相同，忽略已入队的旧同步结果。
        if (!isCurrent(cmd.gen, cmd.roomId) || socket == null) return
        val denied = cmd.denied
        if (denied != null) {
            teardownConnection(clearRoom = false)
            _state.value = ConnectionState.AccessDenied(cmd.roomId, denied.message)
            return
        }
        val error = cmd.error
        if (error != null) {
            when {
                error.isSessionExpired -> handleAuthFailure(cmd.roomId, cmd.gen, 401, null)
                error.status == 403 || error.kind == ApiErrorKind.FORBIDDEN ->
                    handleAuthFailure(cmd.roomId, cmd.gen, 403, null)
                error.status == 404 || error.kind == ApiErrorKind.NOT_FOUND -> {
                    teardownConnection(clearRoom = true)
                    _state.value = ConnectionState.Idle
                    host.onConnectionError(cmd.roomId, ApiErrorMessages.ROOM_NOT_FOUND_MESSAGE)
                }
                !networkMonitor.isOnline.value -> {
                    cancelReconnect()
                    val old = socket
                    socket = null
                    cancelSocketJobs()
                    try {
                        old?.close(ApiConstants.CLOSE_NORMAL, "离线")
                    } catch (_: Throwable) {
                        // 忽略。
                    }
                    _state.value = ConnectionState.WaitingForNetwork("网络不可用，等待恢复")
                }
                error.status == 429 || error.kind == ApiErrorKind.RATE_LIMITED ->
                    scheduleReconnect(cmd.roomId, cmd.gen, "请求过于频繁", error.retryAfterMs)
                else -> scheduleReconnect(cmd.roomId, cmd.gen, "同步失败")
            }
            return
        }
        attempt = 0
        _state.value = ConnectionState.Connected
        try {
            host.onConnectionReady(cmd.roomId, cmd.gen)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // 回调异常不影响连接状态。
        }
        stableJob?.cancel()
        stableJob = scope.launch {
            delay(stableConnectionMs)
            commands.trySend(MachineCmd.StableTick(cmd.gen, cmd.roomId))
        }
    }

    private fun scheduleReconnect(
        roomId: String,
        gen: Long,
        reason: String,
        overrideDelayMs: Long? = null,
    ) {
        if (!isCurrent(gen, roomId)) return
        cancelReconnect()
        val old = socket
        socket = null
        cancelSocketJobs()
        try {
            old?.close(ApiConstants.CLOSE_NORMAL, "重连")
        } catch (_: Throwable) {
            // 忽略。
        }
        attempt += 1
        val delayMs = overrideDelayMs
            ?.coerceIn(0L, ApiConstants.MAX_RETRY_AFTER_MS)
            ?: ReconnectBackoff.delayForAttempt(attempt, random)
        _state.value = ConnectionState.Reconnecting(attempt, delayMs, reason)
        reconnectJob = scope.launch {
            delay(delayMs)
            commands.trySend(MachineCmd.RetryTick(gen, roomId))
        }
    }

    private fun handleRetryTick(cmd: MachineCmd.RetryTick) {
        if (!isCurrent(cmd.gen, cmd.roomId)) return
        reconnectJob = null
        if (!networkMonitor.isOnline.value) {
            _state.value = ConnectionState.WaitingForNetwork("网络不可用，等待恢复")
            return
        }
        _state.value = ConnectionState.Connecting
        startConnect(cmd.roomId)
    }

    private fun handleNetwork(online: Boolean) {
        if (!online) {
            if (activeRoom == null || closedByUser) return
            val st = _state.value
            if (st is ConnectionState.AccessDenied || st is ConnectionState.AuthExpired) return
            cancelReconnect()
            val old = socket
            socket = null
            cancelSocketJobs()
            try {
                old?.close(ApiConstants.CLOSE_NORMAL, "离线")
            } catch (_: Throwable) {
                // 忽略。
            }
            _state.value = ConnectionState.WaitingForNetwork("网络不可用，等待恢复")
            return
        }
        val roomId = activeRoom ?: return
        if (closedByUser) return
        val st = _state.value
        if (socket != null) return
        if (st is ConnectionState.WaitingForNetwork || st is ConnectionState.Reconnecting) {
            cancelReconnect()
            attempt = 0
            _state.value = ConnectionState.Connecting
            startConnect(roomId)
        }
    }

    companion object {
        private const val MAX_AUTH_RECOVERIES_PER_WINDOW = 3
        private const val AUTH_RECOVERY_WINDOW_MS = 60_000L
    }
}
