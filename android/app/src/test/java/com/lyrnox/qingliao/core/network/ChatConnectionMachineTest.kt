package com.lyrnox.qingliao.core.network

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

/**
 * ChatConnectionMachine 状态机测试（假 API / 假 Socket / 假网络 / 虚拟时钟）。
 * 覆盖：连接就绪、退避重置、4003 rejoin 后退避、401/403、404、跨房间 generation 隔离、网络恢复。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatConnectionMachineTest {

    private class FakeSocket : ChatSocket {
        var pingCount = 0
        var typingCount = 0
        val closes = mutableListOf<Pair<Int, String>>()
        override fun sendPing(): Boolean { pingCount++; return true }
        override fun sendTyping(): Boolean { typingCount++; return true }
        override fun close(code: Int, reason: String) { closes.add(code to reason) }
    }

    private class FakeApi : QingliaoApi {
        override val events: SharedFlow<ApiEvent> = MutableSharedFlow()
        val sockets = mutableListOf<Triple<String, ChatSocketListener, FakeSocket>>()
        override fun openSocket(roomId: String, listener: ChatSocketListener): ChatSocket {
            val s = FakeSocket()
            sockets.add(Triple(roomId, listener, s))
            return s
        }
        override fun clearAuth() = Unit
        override suspend fun getSession(): ApiSession? = error("unused")
        override suspend fun createSession(nickname: String): ApiSession = error("unused")
        override suspend fun createRoom(name: String, password: String): ApiRoom = error("unused")
        override suspend fun joinRoom(roomId: String, password: String): ApiRoom = error("unused")
        override suspend fun roomState(roomId: String): ApiRoom = error("unused")
        override suspend fun history(roomId: String, before: String?): ApiHistoryPage = error("unused")
        override suspend fun sendMessage(roomId: String, text: String, clientId: String): ApiMessage = error("unused")
        override suspend fun deleteMessage(roomId: String, messageId: String) = error("unused")
        override suspend fun search(roomId: String, query: String): List<ApiSearchHit> = error("unused")
        override suspend fun createUpload(roomId: String, request: UploadRequest): UploadTicket = error("unused")
        override suspend fun putUpload(url: String, file: File, mime: String, size: Long, onProgress: (Long) -> Unit) = error("unused")
        override suspend fun confirmUpload(roomId: String, uploadId: String): ApiMessage = error("unused")
        override suspend fun cancelUpload(roomId: String, uploadId: String) = error("unused")
        override suspend fun resolveDownloadUrl(roomId: String, messageId: String): String = error("unused")
        override suspend fun download(url: String, dest: File, range: LongRange?, onProgress: (Long) -> Unit): File = error("unused")
    }

    private class FakeNetwork(initial: Boolean = true) : NetworkMonitor {
        val flow = MutableStateFlow(initial)
        override val isOnline: StateFlow<Boolean> = flow
        fun set(online: Boolean) { flow.value = online }
    }

    private class FakeHost : ChatConnectionHost {
        val resyncCalls = mutableListOf<Pair<String, Long>>()
        val readyCalls = mutableListOf<String>()
        val errors = mutableListOf<String>()
        val events = mutableListOf<ChatSocketEvent>()
        var resyncBehavior: suspend (String, Long) -> Unit = { _, _ -> }
        var authOutcome: SocketAuthOutcome = SocketAuthOutcome.Retry
        var authCalls = 0
        override suspend fun onResync(roomId: String, generation: Long) {
            resyncCalls.add(roomId to generation)
            resyncBehavior(roomId, generation)
        }
        override suspend fun onSocketEvent(roomId: String, generation: Long, event: ChatSocketEvent) {
            events.add(event)
        }
        override suspend fun onSocketAuthFailure(
            roomId: String, generation: Long, httpStatus: Int?, closeCode: Int?
        ): SocketAuthOutcome {
            authCalls++
            return authOutcome
        }
        override fun onConnectionReady(roomId: String, generation: Long) { readyCalls.add(roomId) }
        override fun onConnectionError(roomId: String, message: String) { errors.add(message) }
    }

    private fun machine(
        api: FakeApi, net: FakeNetwork, host: FakeHost, scope: kotlinx.coroutines.CoroutineScope
    ): ChatConnectionMachine = ChatConnectionMachine(
        api = api,
        networkMonitor = net,
        scope = scope,
        host = host,
        random = Random(0),
        pingIntervalMs = 60_000L,
        heartbeatTimeoutMs = 120_000L,
        readyTimeoutMs = 60_000L,
        stableConnectionMs = 60_000L,
    )

    private fun assertReconnecting(state: ConnectionState, attempt: Int, minDelay: Long, maxDelay: Long) {
        assertTrue("expected Reconnecting but was $state", state is ConnectionState.Reconnecting)
        state as ConnectionState.Reconnecting
        assertEquals(attempt, state.attempt)
        assertTrue("delay=${state.nextDelayMs}", state.nextDelayMs in minDelay..maxDelay)
    }

    @Test
    fun open_ready_resync_thenConnected() = runTest {
        val api = FakeApi(); val net = FakeNetwork(); val host = FakeHost()
        val m = machine(api, net, host, backgroundScope)
        runCurrent()

        m.open("r1")
        runCurrent()
        assertEquals(ConnectionState.Connecting, m.state.value)
        assertEquals("r1", m.activeRoomId.value)
        assertEquals(1, api.sockets.size)
        val (room, listener, socket) = api.sockets[0]
        assertEquals("r1", room)

        listener.onOpen(socket)
        listener.onEvent(socket, ChatSocketEvent.Ready)
        runCurrent()

        assertEquals(1, host.resyncCalls.size)
        assertEquals("r1", host.resyncCalls[0].first)
        assertEquals(m.currentGeneration(), host.resyncCalls[0].second)
        assertEquals(ConnectionState.Connected, m.state.value)
        assertEquals(listOf("r1"), host.readyCalls)
    }

    @Test
    fun failure_reconnectsWithBackoff_andReadyResetsAttempt() = runTest {
        val api = FakeApi(); val net = FakeNetwork(); val host = FakeHost()
        val m = machine(api, net, host, backgroundScope)
        runCurrent()
        m.open("r1"); runCurrent()
        val (_, l1, s1) = api.sockets[0]

        l1.onFailure(s1, ApiException(0, "网络不可用", ApiErrorKind.NETWORK), null)
        runCurrent()
        val st = m.state.value
        assertReconnecting(st, 1, 1000, 1200)
        assertEquals(1, api.sockets.size)
        assertTrue(s1.closes.any { it.first == 1000 })

        advanceTimeBy(1300); runCurrent()
        assertEquals(2, api.sockets.size)
        assertEquals(ConnectionState.Connecting, m.state.value)

        val (_, l2, s2) = api.sockets[1]
        l2.onOpen(s2)
        l2.onEvent(s2, ChatSocketEvent.Ready)
        runCurrent()
        assertEquals(ConnectionState.Connected, m.state.value)

        // ready 后 attempt 重置：再次失败仍从 1s 退避开始
        l2.onFailure(s2, ApiException(0, "网络不可用", ApiErrorKind.NETWORK), null)
        runCurrent()
        assertReconnecting(m.state.value, 1, 1000, 1200)
    }

    @Test
    fun close4003_rejoinRetry_waitsBackoff_thenReconnects_andOnlyOncePerConnection() = runTest {
        val api = FakeApi(); val net = FakeNetwork(); val host = FakeHost()
        host.authOutcome = SocketAuthOutcome.Retry
        val m = machine(api, net, host, backgroundScope)
        runCurrent()
        m.open("r1"); runCurrent()
        val (_, l1, s1) = api.sockets[0]

        l1.onClosed(s1, 4003, "授权过期")
        runCurrent()
        assertEquals(1, host.authCalls)
        // rejoin 成功后仍先退避，不紧循环重连
        assertReconnecting(m.state.value, 1, 1000, 1200)
        assertEquals(1, api.sockets.size)

        advanceTimeBy(500); runCurrent()
        assertEquals(1, api.sockets.size)
        advanceTimeBy(800); runCurrent()
        assertEquals(2, api.sockets.size)
        assertEquals(ConnectionState.Connecting, m.state.value)

        // 同一连接周期内再次 4003：不再调用 host，直接 AccessDenied
        val (_, l2, s2) = api.sockets[1]
        l2.onClosed(s2, 4003, "授权过期")
        runCurrent()
        assertEquals(1, host.authCalls)
        assertTrue(m.state.value is ConnectionState.AccessDenied)
        assertEquals(2, api.sockets.size)
        advanceTimeBy(5000); runCurrent()
        assertEquals(2, api.sockets.size)
    }

    @Test
    fun close4003_sessionExpired_goesAuthExpiredWithoutReconnect() = runTest {
        val api = FakeApi(); val net = FakeNetwork(); val host = FakeHost()
        host.authOutcome = SocketAuthOutcome.SessionExpired
        val m = machine(api, net, host, backgroundScope)
        runCurrent()
        m.open("r1"); runCurrent()
        val (_, l1, s1) = api.sockets[0]
        l1.onClosed(s1, 4003, "会话过期")
        runCurrent()
        assertEquals(ConnectionState.AuthExpired, m.state.value)
        assertEquals(null, m.activeRoomId.value)
        advanceTimeBy(5000); runCurrent()
        assertEquals(1, api.sockets.size)
        assertEquals(1, host.authCalls)
    }

    @Test
    fun http401And403_useAuthHandler_outcomes() = runTest {
        val api = FakeApi(); val net = FakeNetwork(); val host = FakeHost()
        val m = machine(api, net, host, backgroundScope)
        runCurrent()

        host.authOutcome = SocketAuthOutcome.AccessDenied("r1", "房间口令已失效，请重新输入口令")
        m.open("r1"); runCurrent()
        val (_, l1, s1) = api.sockets[0]
        l1.onFailure(s1, ApiException(403, "房间授权已过期", ApiErrorKind.FORBIDDEN), 403)
        runCurrent()
        assertEquals(ConnectionState.AccessDenied("r1", "房间口令已失效，请重新输入口令"), m.state.value)
        assertEquals(1, host.authCalls)

        // 401 → SessionExpired
        host.authOutcome = SocketAuthOutcome.SessionExpired
        m.open("r2"); runCurrent()
        val (_, l2, s2) = api.sockets[1]
        l2.onFailure(s2, ApiException(401, "未登录", ApiErrorKind.UNAUTHORIZED), 401)
        runCurrent()
        assertEquals(ConnectionState.AuthExpired, m.state.value)
        assertEquals(2, host.authCalls)
    }

    @Test
    fun http404_isTerminal_noReconnect() = runTest {
        val api = FakeApi(); val net = FakeNetwork(); val host = FakeHost()
        val m = machine(api, net, host, backgroundScope)
        runCurrent()
        m.open("gone"); runCurrent()
        val (_, l1, s1) = api.sockets[0]
        l1.onFailure(s1, ApiException(404, "房间不存在", ApiErrorKind.NOT_FOUND), 404)
        runCurrent()
        assertEquals(ConnectionState.Idle, m.state.value)
        assertEquals(1, host.errors.size)
        assertTrue(host.errors[0].contains("房间不存在"))
        advanceTimeBy(5000); runCurrent()
        assertEquals(1, api.sockets.size)
    }

    @Test
    fun http429_usesRetryAfterCappedAt60s() = runTest {
        val api = FakeApi(); val net = FakeNetwork(); val host = FakeHost()
        val m = machine(api, net, host, backgroundScope)
        runCurrent()
        m.open("r1"); runCurrent()
        val (_, l1, s1) = api.sockets[0]
        l1.onFailure(s1, ApiException(429, "频繁", ApiErrorKind.RATE_LIMITED, retryAfterMs = 120_000L), 429)
        runCurrent()
        assertReconnecting(m.state.value, 1, 60_000, 60_000)
    }

    @Test
    fun crossRoom_asyncResyncResultIsIsolatedByGeneration() = runTest {
        val api = FakeApi(); val net = FakeNetwork(); val host = FakeHost()
        val gate = CompletableDeferred<Unit>()
        host.resyncBehavior = { room, _ -> if (room == "r1") gate.await() }
        val m = machine(api, net, host, backgroundScope)
        runCurrent()

        m.open("r1"); runCurrent()
        val (_, l1, s1) = api.sockets[0]
        l1.onOpen(s1)
        l1.onEvent(s1, ChatSocketEvent.Ready)
        runCurrent()
        assertEquals(ConnectionState.Connecting, m.state.value) // r1 的 resync 仍挂起

        // 未等 r1 resync 返回，直接切到 r2
        m.open("r2"); runCurrent()
        assertEquals("r2", m.activeRoomId.value)
        assertEquals(2, api.sockets.size)
        assertTrue(s1.closes.any { it.first == 1000 })
        val (_, l2, s2) = api.sockets[1]
        l2.onOpen(s2)
        l2.onEvent(s2, ChatSocketEvent.Ready)
        runCurrent()
        assertEquals(ConnectionState.Connected, m.state.value)
        assertEquals("r2", m.currentRoomId())

        // r1 的旧 resync 迟到完成：不得覆盖 r2 的 Connected / activeRoom
        gate.complete(Unit)
        runCurrent()
        assertEquals(ConnectionState.Connected, m.state.value)
        assertEquals("r2", m.activeRoomId.value)
        assertEquals("r2", m.currentRoomId())
        // 旧 socket 回调也被忽略
        l1.onEvent(s1, ChatSocketEvent.Presence(emptyList(), 1))
        runCurrent()
        assertTrue(host.events.isEmpty())
        assertEquals(listOf("r2"), host.readyCalls)
    }

    @Test
    fun sameRoomQuickReopen_oldSocketAndCallbacksIgnored() = runTest {
        val api = FakeApi(); val net = FakeNetwork(); val host = FakeHost()
        val m = machine(api, net, host, backgroundScope)
        runCurrent()
        m.open("r1"); runCurrent()
        val (_, l1, s1) = api.sockets[0]
        val gen1 = m.currentGeneration()

        m.close("r1"); runCurrent()
        assertEquals(ConnectionState.Idle, m.state.value)
        assertTrue(s1.closes.any { it.first == 1000 })

        m.open("r1"); runCurrent()
        val gen2 = m.currentGeneration()
        assertTrue(gen2 > gen1)
        assertEquals(2, api.sockets.size)
        val (_, l2, s2) = api.sockets[1]

        // 旧连接的 ready / message / failure 全部丢弃
        l1.onEvent(s1, ChatSocketEvent.Ready)
        l1.onEvent(s1, ChatSocketEvent.Message(ApiMessage(id = "stale")))
        l1.onClosed(s1, 1006, "旧连接断开")
        runCurrent()
        assertEquals(ConnectionState.Connecting, m.state.value)
        assertTrue(host.resyncCalls.isEmpty())
        assertTrue(host.events.isEmpty())
        assertEquals(2, api.sockets.size)

        l2.onEvent(s2, ChatSocketEvent.Ready)
        runCurrent()
        assertEquals(ConnectionState.Connected, m.state.value)
        assertEquals(1, host.resyncCalls.size)
    }

    @Test
    fun offline_switchesToWaitingForNetwork_andOnlineReconnectsImmediately() = runTest {
        val api = FakeApi(); val net = FakeNetwork(); val host = FakeHost()
        val m = machine(api, net, host, backgroundScope)
        runCurrent()
        m.open("r1"); runCurrent()
        val (_, l1, s1) = api.sockets[0]
        l1.onOpen(s1)
        l1.onEvent(s1, ChatSocketEvent.Ready)
        runCurrent()
        assertEquals(ConnectionState.Connected, m.state.value)

        net.set(false); runCurrent()
        assertTrue(m.state.value is ConnectionState.WaitingForNetwork)
        assertTrue(s1.closes.any { it.first == 1000 })
        advanceTimeBy(10_000); runCurrent()
        assertEquals(1, api.sockets.size)

        net.set(true); runCurrent()
        assertEquals(ConnectionState.Connecting, m.state.value)
        assertEquals(2, api.sockets.size)
    }

    @Test
    fun close_cancelsReconnect_andLateFailureIgnored() = runTest {
        val api = FakeApi(); val net = FakeNetwork(); val host = FakeHost()
        val m = machine(api, net, host, backgroundScope)
        runCurrent()
        m.open("r1"); runCurrent()
        val (_, l1, s1) = api.sockets[0]
        l1.onFailure(s1, ApiException(0, "net", ApiErrorKind.NETWORK), null)
        runCurrent()
        assertTrue(m.state.value is ConnectionState.Reconnecting)

        m.close("r1"); runCurrent()
        assertEquals(ConnectionState.Idle, m.state.value)
        l1.onEvent(s1, ChatSocketEvent.Ready)
        advanceTimeBy(5000); runCurrent()
        assertEquals(1, api.sockets.size)
        assertTrue(host.resyncCalls.isEmpty())
    }

    @Test
    fun resyncFailure_goesReconnectingWithBackoff() = runTest {
        val api = FakeApi(); val net = FakeNetwork(); val host = FakeHost()
        host.resyncBehavior = { _, _ -> throw ApiException(500, "服务器错误", ApiErrorKind.SERVER) }
        val m = machine(api, net, host, backgroundScope)
        runCurrent()
        m.open("r1"); runCurrent()
        val (_, l1, s1) = api.sockets[0]
        l1.onOpen(s1)
        l1.onEvent(s1, ChatSocketEvent.Ready)
        runCurrent()
        assertReconnecting(m.state.value, 1, 1000, 1200)
        assertTrue(host.readyCalls.isEmpty())
    }

    @Test
    fun duplicateReady_doesNotRestartResyncOrNotifyTwice() = runTest {
        val api = FakeApi(); val host = FakeHost()
        val gate = CompletableDeferred<Unit>()
        host.resyncBehavior = { _, _ -> gate.await() }
        val m = machine(api, FakeNetwork(), host, backgroundScope)
        m.open("r1"); runCurrent()
        val (_, listener, socket) = api.sockets.single()
        repeat(2) {
            listener.onEvent(socket, ChatSocketEvent.Ready)
            runCurrent()
        }
        assertEquals(1, host.resyncCalls.size)
        assertTrue(host.readyCalls.isEmpty())
        gate.complete(Unit); runCurrent()
        listener.onEvent(socket, ChatSocketEvent.Ready); runCurrent()
        assertEquals(1, host.resyncCalls.size)
        assertEquals(listOf("r1"), host.readyCalls)
        assertEquals(ConnectionState.Connected, m.state.value)
    }

    @Test
    fun readyQueuedBeforeTimeoutAtDeadline_keepsConnection() = runTest {
        val api = FakeApi(); val host = FakeHost()
        val m = machine(api, FakeNetwork(), host, backgroundScope)
        m.open("r1"); runCurrent()
        val (_, listener, socket) = api.sockets.single()
        // advanceTimeBy 不执行恰好在截止时刻的任务；先入队 ready，再让计时器和 actor 运行。
        advanceTimeBy(60_000)
        listener.onEvent(socket, ChatSocketEvent.Ready)
        runCurrent()
        assertEquals(ConnectionState.Connected, m.state.value)
        assertEquals(listOf("r1"), host.readyCalls)
        assertTrue(socket.closes.isEmpty())
    }

    @Test
    fun queuedResyncSuccess_afterFailure_doesNotReviveDisconnectedSocket() = runTest {
        val api = FakeApi(); val host = FakeHost()
        val m = machine(api, FakeNetwork(), host, backgroundScope)
        m.open("r1"); runCurrent()
        val (_, listener, socket) = api.sockets.single()
        host.resyncBehavior = { _, _ ->
            // 先将断线入队，随后同一轮补拉成功入队；两者拥有相同的 generation。
            listener.onFailure(socket, ApiException(0, "net", ApiErrorKind.NETWORK), null)
        }
        listener.onEvent(socket, ChatSocketEvent.Ready); runCurrent()
        assertReconnecting(m.state.value, 1, 1000, 1200)
        assertTrue(host.readyCalls.isEmpty())
        advanceTimeBy(1300); runCurrent()
        assertEquals(2, api.sockets.size)
    }

    @Test
    fun repeatedResyncFailures_increaseBackoffUntilSyncSucceeds() = runTest {
        val api = FakeApi(); val host = FakeHost()
        host.resyncBehavior = { _, _ -> throw ApiException(500, "服务器错误", ApiErrorKind.SERVER) }
        val m = machine(api, FakeNetwork(), host, backgroundScope)
        m.open("r1"); runCurrent()
        repeat(3) { i ->
            val (_, listener, socket) = api.sockets[i]
            listener.onEvent(socket, ChatSocketEvent.Ready); runCurrent()
            val base = 1000L shl i
            assertReconnecting(m.state.value, i + 1, base, base * 12 / 10)
            advanceTimeBy(base * 12 / 10); runCurrent()
        }
        host.resyncBehavior = { _, _ -> }
        val (_, listener, socket) = api.sockets.last()
        listener.onEvent(socket, ChatSocketEvent.Ready); runCurrent()
        assertEquals(ConnectionState.Connected, m.state.value)
        listener.onClosed(socket, 1006, "断线"); runCurrent()
        assertReconnecting(m.state.value, 1, 1000, 1200)
    }

    @Test
    fun resyncRateLimited_honorsRetryAfter() = runTest {
        val api = FakeApi(); val host = FakeHost()
        host.resyncBehavior = { _, _ ->
            throw ApiException(429, "频繁", ApiErrorKind.RATE_LIMITED, retryAfterMs = 15_000L)
        }
        val m = machine(api, FakeNetwork(), host, backgroundScope)
        m.open("r1"); runCurrent()
        val (_, listener, socket) = api.sockets.single()
        listener.onEvent(socket, ChatSocketEvent.Ready); runCurrent()
        assertReconnecting(m.state.value, 1, 15_000, 15_000)
        advanceTimeBy(14_999); runCurrent()
        assertEquals(1, api.sockets.size)
        advanceTimeBy(1); runCurrent()
        assertEquals(2, api.sockets.size)
    }

    @Test
    fun initialOffline_openWaitsForNetwork_withoutSocket() = runTest {
        val api = FakeApi(); val net = FakeNetwork(initial = false); val host = FakeHost()
        val m = machine(api, net, host, backgroundScope)
        runCurrent()
        m.open("r1"); runCurrent()
        assertTrue(m.state.value is ConnectionState.WaitingForNetwork)
        assertEquals(0, api.sockets.size)
        net.set(true); runCurrent()
        assertEquals(ConnectionState.Connecting, m.state.value)
        assertEquals(1, api.sockets.size)
        assertFalse(m.state.value is ConnectionState.Idle)
    }
}
