package com.lyrnox.qingliao.feature.chat

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.Collections
import kotlin.system.exitProcess

/**
 * T6 聊天运行时自测（纯 JVM，不依赖 Android/Compose/网络）。
 *
 * 覆盖：消息去重排序/墓碑、分页游标、发送中/失败/重试（稳定 clientId）、离线入队、
 * 未读分隔线、草稿去抖与落盘/清除、roomId+openGeneration 跨房间隔离、
 * 重连退避、4003 rejoin 退避与 3 次/60s 上限、多页 resync 与 syncGap。
 *
 * 运行：编译 feature/chat 后执行 `com.lyrnox.qingliao.feature.chat.ChatRuntimeSelfTestKt`。
 */
object ChatRuntimeSelfTest {
    private var passed = 0
    private var failed = 0

    @JvmStatic
    fun main(args: Array<String>) {
        runBlocking {
            runTest("rules.mergeDedupeSortTombstone") { testRulesMerge() }
            runTest("rules.validationBackoffErrors") { testRulesValidation() }
            runTest("controller.pagination") { testPagination() }
            runTest("controller.sendFailureRetryStableClientId") { testSendRetry() }
            runTest("controller.offlineSendResumesOnNetwork") { testOfflineSend() }
            runTest("controller.unreadDividerAndMarkRead") { testUnreadDivider() }
            runTest("controller.draftDebounceFlushClear") { testDraft() }
            runTest("controller.crossRoomGenerationIsolation") { testGenerationIsolation() }
            runTest("controller.reconnectBackoffAndRejoin") { testReconnectAndRejoin() }
            runTest("controller.multiPageResyncGapAndTombstone") { testResyncGap() }
            runTest("controller.presenceReplaceAndResyncMarkRead") { testPresenceAndResyncMarkRead() }
            runTest("controller.http403RejoinRetryOnce") { testHttp403Rejoin() }
            runTest("controller.closeRoomAsyncReleasesRoom") { testCloseRoomAsync() }
        }
        println("SELF-TEST RESULT: passed=$passed failed=$failed")
        if (failed > 0) exitProcess(1)
    }

    private suspend fun runTest(name: String, block: suspend () -> Unit) {
        try {
            block()
            passed += 1
            println("PASS $name")
        } catch (e: Throwable) {
            failed += 1
            println("FAIL $name: ${e.message ?: e::class.simpleName}")
        }
    }

    private fun check(condition: Boolean, message: String) {
        if (!condition) throw AssertionError(message)
    }

    private fun <T> checkEq(actual: T, expected: T, message: String) {
        if (actual != expected) throw AssertionError("$message: expected=<$expected> actual=<$actual>")
    }

    private fun msg(
        id: String,
        created: Long,
        text: String = "text-$id",
        author: String = "me",
        room: String = "r1",
        clientId: String = "",
        deleted: Boolean = false,
    ) = ChatMessageItem(
        id = id,
        clientId = clientId,
        roomId = room,
        nickname = author,
        authorId = author,
        kind = "text",
        text = text,
        mine = author == "me",
        createdAt = created,
        deleted = deleted,
    )

    // ---------------------------------------------------------------- rules

    private fun testRulesMerge() {
        val existing = listOf(
            msg("a", 1000),
            msg("b", 2000, text = "old-b"),
            msg("c", 3000),
        )
        val incoming = listOf(
            msg("b", 2000, text = "new-b"),
            msg("d", 4000),
            msg("a", 1000, text = "gone", deleted = true),
            msg("b", 2000, text = "dup", deleted = true),
        )
        val merged = ChatRuntimeRules.mergeMessages(existing, incoming, "me")
        checkEq(merged.map { it.id }, listOf("a", "b", "c", "d"), "ids")
        checkEq(merged[0].deleted, true, "deleted monotonic")
        checkEq(merged[0].text, "", "deleted clears text")
        checkEq(merged[1].deleted, true, "deleted flag applied")
        checkEq(merged[1].text, "", "deleted clears updated text")
        checkEq(merged[3].text, "text-d", "new message text")

        val notReverted = ChatRuntimeRules.mergeMessages(
            listOf(msg("x", 1000, deleted = true)),
            listOf(msg("x", 1000, text = "late history", deleted = false)),
            "me",
        )
        checkEq(notReverted[0].deleted, true, "deleted cannot be reverted by late history")
        checkEq(notReverted[0].text, "", "late history keeps tombstone text empty")

        val optimistic = ChatMessageItem(
            id = "", clientId = "cid-1", roomId = "r1", text = "optimistic",
            mine = true, createdAt = 5000, delivery = ChatDeliveryStatus.SENDING,
        )
        val confirmed = ChatMessageItem(
            id = "s-1", clientId = "cid-1", roomId = "r1", authorId = "me",
            text = "optimistic", mine = true, createdAt = 5000,
        )
        val reconciled = ChatRuntimeRules.mergeMessages(listOf(optimistic), listOf(confirmed), "me")
        checkEq(reconciled.size, 1, "outbox reconciled by clientId")
        checkEq(reconciled[0].id, "s-1", "confirmed replaces optimistic")
        checkEq(reconciled[0].delivery, ChatDeliveryStatus.SYNCED, "delivery synced")

        val withOutbox = ChatRuntimeRules.mergeMessages(
            listOf(msg("s1", 1000)),
            listOf(
                ChatMessageItem(id = "", clientId = "z", createdAt = 500, delivery = ChatDeliveryStatus.PENDING),
                ChatMessageItem(id = "", clientId = "a", createdAt = 500, delivery = ChatDeliveryStatus.FAILED),
            ),
            "me",
        )
        checkEq(withOutbox.map { it.stableKey }, listOf("id:s1", "client:a", "client:z"), "outbox sorted after confirmed")

        val updated = ChatRuntimeRules.updateOutbox(withOutbox, "a") { it.copy(delivery = ChatDeliveryStatus.SENDING) }
        checkEq(updated.first { it.clientId == "a" }.delivery, ChatDeliveryStatus.SENDING, "update outbox")
        checkEq(ChatRuntimeRules.removeOutbox(updated, "a").size, 2, "remove outbox")

        // 同一 clientId 的不同服务端 id 只保留一条（按 clientId 去重）
        val sameClient = ChatRuntimeRules.mergeMessages(
            listOf(ChatMessageItem(id = "s-old", clientId = "cid-x", roomId = "r1", text = "old", createdAt = 100)),
            listOf(ChatMessageItem(id = "s-new", clientId = "cid-x", roomId = "r1", text = "new", createdAt = 100)),
            "me",
        )
        checkEq(sameClient.size, 1, "confirmed dedupe by clientId")
        checkEq(sameClient[0].id, "s-new", "latest server id kept for clientId")
        val outboxSuppressed = ChatRuntimeRules.mergeMessages(
            listOf(ChatMessageItem(id = "s-1", clientId = "cid-y", roomId = "r1", text = "hi", createdAt = 100)),
            listOf(ChatMessageItem(id = "", clientId = "cid-y", roomId = "r1", text = "hi", createdAt = 100, delivery = ChatDeliveryStatus.SENDING)),
            "me",
        )
        checkEq(outboxSuppressed.size, 1, "optimistic suppressed when confirmed clientId exists")
        check(outboxSuppressed[0].id == "s-1", "confirmed kept over optimistic")

        // 空字段不覆盖已有非空值
        val mergedEmpty = ChatRuntimeRules.mergeConfirmed(
            ChatMessageItem(
                id = "m1", clientId = "c1", roomId = "r1", nickname = "Alice", authorId = "u1",
                kind = "image", text = "caption", createdAt = 500, filename = "a.png", mime = "image/png", size = 123, duration = 3.5,
            ),
            ChatMessageItem(id = "m1", roomId = "r1", kind = "", text = "", createdAt = 0, filename = "", mime = "", size = 0, duration = 0.0),
        )
        checkEq(mergedEmpty.nickname, "Alice", "empty nickname kept")
        checkEq(mergedEmpty.authorId, "u1", "empty authorId kept")
        checkEq(mergedEmpty.kind, "image", "empty kind kept")
        checkEq(mergedEmpty.text, "caption", "empty text kept")
        checkEq(mergedEmpty.createdAt, 500L, "zero createdAt kept")
        checkEq(mergedEmpty.filename, "a.png", "empty filename kept")
        checkEq(mergedEmpty.mime, "image/png", "empty mime kept")
        checkEq(mergedEmpty.size, 123L, "zero size kept")
        checkEq(mergedEmpty.duration, 3.5, "zero duration kept")
        checkEq(mergedEmpty.clientId, "c1", "empty clientId kept")

        val dedupedMembers = ChatRuntimeRules.dedupeMembers(
            listOf(ChatMember("1", "A"), ChatMember("2", "B"), ChatMember("1", "A2")),
        )
        checkEq(dedupedMembers.map { it.id }, listOf("1", "2"), "dedupeMembers")
        checkEq(dedupedMembers[0].nickname, "A2", "dedupeMembers latest nickname")

        val anchor = ChatRuntimeRules.unreadAnchorId(listOf(msg("x1", 1), msg("x2", 2), msg("x3", 3), msg("x4", 4)), 2)
        checkEq(anchor, "x3", "unread anchor")
        checkEq(ChatRuntimeRules.unreadAnchorId(emptyList(), 2), null, "unread anchor empty")
        checkEq(ChatRuntimeRules.markDeleted(listOf(msg("x1", 1, text = "hi")), "x1").first().text, "", "markDeleted clears text")
    }

    private fun testRulesValidation() {
        checkEq(ChatRuntimeRules.validateOutgoingText("   "), ChatRuntimeRules.ERROR_EMPTY_TEXT, "blank text")
        checkEq(ChatRuntimeRules.validateOutgoingText("a".repeat(4000)), null, "4000 ok")
        checkEq(ChatRuntimeRules.validateOutgoingText("a".repeat(4001)), ChatRuntimeRules.ERROR_TEXT_TOO_LONG, "4001 rejected")
        checkEq(ChatRuntimeRules.validateSearchQuery(""), ChatRuntimeRules.ERROR_EMPTY_SEARCH, "blank search")
        checkEq(ChatRuntimeRules.validateSearchQuery("q".repeat(81)), ChatRuntimeRules.ERROR_SEARCH_TOO_LONG, "search too long")

        val expectedBases = longArrayOf(1000, 2000, 4000, 8000, 15000, 15000)
        for (attempt in 1..6) {
            val d = ChatRuntimeRules.backoffDelayMs(attempt, 0.0)
            checkEq(d, expectedBases[attempt - 1], "backoff base attempt=$attempt")
            val jittered = ChatRuntimeRules.backoffDelayMs(attempt, 0.2)
            check(jittered in expectedBases[attempt - 1]..(expectedBases[attempt - 1] * 12 / 10), "jitter attempt=$attempt")
            check(jittered <= ChatRuntimeRules.BACKOFF_CAP_MS, "backoff cap attempt=$attempt")
        }

        checkEq(ChatRuntimeRules.mapError(ChatBackendException(401, "x")), ChatRuntimeRules.ERROR_SESSION_EXPIRED, "401 map")
        checkEq(ChatRuntimeRules.mapError(ChatBackendException(403, "授权过期", authRequired = true)), ChatRuntimeRules.ERROR_ROOM_PASSWORD, "403 auth map")
        checkEq(ChatRuntimeRules.mapError(ChatBackendException(403, "只能删除自己的消息")), ChatRuntimeRules.ERROR_DELETE_NOT_MINE, "403 delete map")
        checkEq(ChatRuntimeRules.mapError(ChatBackendException(404, "x")), ChatRuntimeRules.ERROR_NOT_FOUND, "404 map")
        checkEq(ChatRuntimeRules.mapError(ChatBackendException(409, "x")), ChatRuntimeRules.ERROR_CONFLICT, "409 map")
        checkEq(ChatRuntimeRules.mapError(ChatBackendException(429, "x")), ChatRuntimeRules.ERROR_RATE_LIMITED, "429 map")
        checkEq(ChatRuntimeRules.mapError(ChatBackendException(500, "x")), ChatRuntimeRules.ERROR_SERVER, "500 map")
        checkEq(ChatRuntimeRules.mapError(ChatBackendException(0, "x")), ChatRuntimeRules.ERROR_NETWORK, "network map")
        checkEq(ChatRuntimeRules.mapError(RuntimeException("secret-token")), ChatRuntimeRules.ERROR_NETWORK, "raw exception hidden")

        val members = ChatRuntimeRules.mergeMembers(
            listOf(ChatMember("1", "A"), ChatMember("2", "B")),
            listOf(ChatMember("2", "B2"), ChatMember("3", "C")),
        )
        checkEq(members.map { it.id }, listOf("1", "2", "3"), "member dedupe")
        checkEq(members[1].nickname, "B2", "member nickname update")
        val typing = listOf(ChatTypingUser("1", "A", 1000), ChatTypingUser("2", "B", 5000))
        checkEq(ChatRuntimeRules.typingText(typing, 2000), "B 正在输入…", "typing expiry")
        checkEq(ChatRuntimeRules.typingText(typing, 6000), null, "typing all expired")
    }

    // ---------------------------------------------------------------- controller tests

    private fun newController(
        backend: FakeBackend,
        draftStore: ChatDraftStore = InMemoryChatDraftStore(),
        autoRetryLimit: Int = ChatRuntimeRules.AUTO_RETRY_LIMIT,
        draftDebounceMs: Long = 30L,
        backgroundGraceMs: Long = 150L,
    ) = ChatRuntimeController(
        backend = backend,
        draftStore = draftStore,
        clock = { System.currentTimeMillis() },
        jitter = { 0.0 },
        draftDebounceMs = draftDebounceMs,
        pingIntervalMs = 60_000L,
        heartbeatTimeoutMs = 120_000L,
        typingTtlMs = 120L,
        backgroundGraceMs = backgroundGraceMs,
        autoRetryLimit = autoRetryLimit,
    )

    private suspend fun awaitState(
        controller: ChatController,
        timeoutMs: Long = 5_000L,
        predicate: (ChatRuntimeState) -> Boolean,
    ): ChatRuntimeState = withTimeout(timeoutMs) {
        controller.state.first { predicate(it) }
    }

    private suspend fun openAndReady(controller: ChatRuntimeController, backend: FakeBackend, room: String) {
        controller.openRoom(room)
        awaitState(controller) { it.roomId == room && !it.loading && it.messages.isNotEmpty() }
        withTimeout(3_000L) {
            while (backend.sockets.isEmpty()) delay(10)
        }
        backend.sockets.last().listener.onReady()
        awaitState(controller) { it.connection is ChatConnectionState.Connected }
        // 等待 ready 触发的 resync 完成（fake backend 立即返回）
        awaitState(controller, timeoutMs = 3_000L) { !it.resyncing }
    }

    private fun pagedHistory(
        all: List<ChatMessageItem>,
        pageSize: Int = 50,
    ): suspend (String, String?) -> ChatHistoryPage = { _, before ->
        val end = if (before == null) all.size else before.toIntOrNull() ?: 0
        val start = (end - pageSize).coerceAtLeast(0)
        val slice = if (end <= 0) emptyList() else all.subList(start.coerceAtMost(all.size), end.coerceAtMost(all.size))
        val next = if (start > 0) start.toString() else null
        ChatHistoryPage(slice, next)
    }

    private suspend fun testPagination() {
        val backend = FakeBackend()
        val all = (0 until 120).map { i -> msg("m$i", 1_000_000L + i * 1000L, room = "r1") }
        backend.historyProvider = pagedHistory(all, 50)
        val controller = newController(backend)
        openAndReady(controller, backend, "r1")
        checkEq(controller.state.value.messages.size, 50, "first page size")
        checkEq(controller.state.value.hasMore, true, "hasMore after first page")

        val gen = controller.currentGeneration()
        val first = controller.loadOlder("r1", gen)
        check(first is ChatLoadOlderResult.Success && first.loaded == 50 && first.hasMore, "loadOlder #1: $first")
        checkEq(controller.state.value.messages.size, 100, "after page 2")
        checkEq(controller.state.value.messages.map { it.id }.distinct().size, 100, "no duplicate after page 2")
        checkEq(controller.state.value.messages.first().id, "m20", "page 2 prepends older")

        val second = controller.loadOlder("r1", gen)
        check(second is ChatLoadOlderResult.Success && second.loaded == 20 && !second.hasMore, "loadOlder #2: $second")
        checkEq(controller.state.value.messages.size, 120, "all messages")
        checkEq(controller.state.value.messages.map { it.id }, all.map { it.id }, "sorted full list")
        check(controller.loadOlder("r1", gen) is ChatLoadOlderResult.NoMore, "no more")

        // 离线 loadOlder 返回错误，不伪造游标
        backend.historyProvider = pagedHistory(all, 50)
        val backend2 = FakeBackend()
        backend2.historyProvider = pagedHistory(all, 50)
        val controller2 = newController(backend2)
        openAndReady(controller2, backend2, "r1")
        backend2.online.value = false
        val offlineResult = controller2.loadOlder("r1", controller2.currentGeneration())
        check(offlineResult is ChatLoadOlderResult.Error && offlineResult.message == ChatRuntimeRules.ERROR_NETWORK, "offline loadOlder: $offlineResult")
        checkEq(controller2.state.value.loadOlderError, ChatRuntimeRules.ERROR_NETWORK, "loadOlderError shown")
        checkEq(controller2.state.value.messages.size, 50, "offline keeps loaded messages")

        controller.shutdown()
        controller2.shutdown()
    }

    private suspend fun testSendRetry() {
        val backend = FakeBackend()
        val all = (0 until 5).map { i -> msg("m$i", 1000L + i, author = "other", room = "r1") }
        backend.historyProvider = pagedHistory(all)
        val draftStore = InMemoryChatDraftStore()
        draftStore.save("r1", "initial draft")
        var failSend = true
        backend.sendHandler = { room, text, cid ->
            if (failSend) throw ChatBackendException(500, "server down")
            ChatMessageItem(
                id = "srv-1", clientId = cid, roomId = room, authorId = "me", nickname = "me",
                text = text, mine = true, createdAt = 9999L,
            )
        }
        val controller = newController(backend, draftStore, autoRetryLimit = 0)
        openAndReady(controller, backend, "r1")
        checkEq(controller.state.value.draft, "initial draft", "draft restored on open")

        val gen = controller.currentGeneration()
        controller.onDraftChanged("r1", "hello world", gen)
        val enqueued = controller.sendText("r1", "  hello world  ", gen)
        checkEq(enqueued, ChatSendResult.Enqueued, "enqueue")
        val failedState = awaitState(controller) { st ->
            st.messages.any { it.id.isBlank() && it.delivery == ChatDeliveryStatus.FAILED }
        }
        val failed = failedState.messages.first { it.id.isBlank() }
        checkEq(failed.text, "hello world", "text trimmed")
        checkEq(failed.localError, ChatRuntimeRules.ERROR_SERVER, "error mapped")
        checkEq(failedState.draft, "", "draft cleared on enqueue")
        checkEq(failedState.sendingCountOrZero(), 0, "no stuck SENDING after failure")
        checkEq(backend.sentClientIds.size, 1, "first attempt")
        val stableId = failed.clientId
        check(stableId.isNotBlank(), "clientId generated")
        delay(50)
        checkEq(draftStore.load("r1"), "", "persisted draft cleared")

        failSend = false
        controller.retryOutbox("r1", stableId, gen)
        val confirmed = awaitState(controller) { st ->
            st.messages.any { it.id == "srv-1" } && st.messages.none { it.id.isBlank() }
        }
        checkEq(backend.sentClientIds.size, 2, "retry attempt count")
        checkEq(backend.sentClientIds[0], backend.sentClientIds[1], "retry reuses stable clientId")
        checkEq(confirmed.messages.last().id, "srv-1", "confirmed replaces optimistic")
        checkEq(confirmed.messages.last().delivery, ChatDeliveryStatus.SYNCED, "confirmed synced")

        // 空白 / 超长本地拦截
        check(controller.sendText("r1", "   ", gen) is ChatSendResult.Rejected, "blank rejected")
        val tooLong = controller.sendText("r1", "a".repeat(4001), gen)
        check(tooLong is ChatSendResult.Rejected && tooLong.message == ChatRuntimeRules.ERROR_TEXT_TOO_LONG, "4001 rejected")
        checkEq(backend.sentClientIds.size, 2, "rejected sends not dispatched")

        // 取消发送：移除乐观消息
        failSend = true
        controller.sendText("r1", "cancel me", gen)
        val pendingCancel = awaitState(controller) { st -> st.messages.any { it.id.isBlank() && it.text == "cancel me" && it.delivery == ChatDeliveryStatus.FAILED } }
        val cancelId = pendingCancel.messages.first { it.text == "cancel me" }.clientId
        controller.cancelOutbox("r1", cancelId)
        awaitState(controller) { st -> st.messages.none { it.clientId == cancelId } }

        controller.shutdown()
    }

    private fun ChatRuntimeState.sendingCountOrZero(): Int = messages.count {
        it.delivery == ChatDeliveryStatus.PENDING ||
            it.delivery == ChatDeliveryStatus.UPLOADING ||
            it.delivery == ChatDeliveryStatus.SENDING
    }

    private suspend fun testOfflineSend() {
        val backend = FakeBackend()
        backend.historyProvider = pagedHistory(listOf(msg("m0", 1000L, author = "other", room = "r1")))
        backend.online.value = false
        var calls = 0
        backend.sendHandler = { room, text, cid ->
            calls += 1
            ChatMessageItem(id = "srv-off", clientId = cid, roomId = room, authorId = "me", text = text, mine = true, createdAt = 2000L)
        }
        val controller = newController(backend)
        controller.openRoom("r1")
        awaitState(controller) { it.roomId == "r1" && !it.loading }
        check(controller.state.value.connection is ChatConnectionState.WaitingForNetwork, "offline open → WaitingForNetwork")
        checkEq(controller.state.value.offline, true, "offline flag")

        val gen = controller.currentGeneration()
        checkEq(controller.sendText("r1", "offline hi", gen), ChatSendResult.Enqueued, "offline enqueue")
        awaitState(controller) { st -> st.messages.any { it.id.isBlank() && it.delivery == ChatDeliveryStatus.PENDING } }
        checkEq(calls, 0, "no send while offline")

        backend.online.value = true
        val done = awaitState(controller, timeoutMs = 6_000L) { st -> st.messages.any { it.id == "srv-off" } }
        checkEq(calls, 1, "sent once after network recovery")
        check(done.messages.none { it.id.isBlank() }, "no optimistic left")
        controller.shutdown()
    }

    private suspend fun testUnreadDivider() {
        val backend = FakeBackend()
        val all = (0 until 10).map { i -> msg("u$i", 1000L + i, author = "other", room = "r1") }
        backend.historyProvider = pagedHistory(all)
        backend.unread["r1"] = 2
        val controller = newController(backend)
        openAndReady(controller, backend, "r1")
        val st = controller.state.value
        checkEq(st.showUnreadDivider, true, "divider shown")
        checkEq(st.firstUnreadMessageId, "u8", "divider before first unread")
        check(backend.markReadCalls.any { it.first == "r1" && it.second == "u9" }, "markRead called with latest")
        controller.clearUnreadDivider("r1")
        checkEq(controller.state.value.showUnreadDivider, false, "divider cleared")
        checkEq(controller.state.value.firstUnreadMessageId, null, "divider id cleared")
        controller.shutdown()
    }

    private suspend fun testDraft() {
        val backend = FakeBackend()
        backend.historyProvider = pagedHistory(listOf(msg("m0", 1000L, author = "other", room = "r1")))
        backend.sendHandler = { room, text, cid ->
            ChatMessageItem(id = "srv-d", clientId = cid, roomId = room, authorId = "me", text = text, mine = true, createdAt = 2000L)
        }
        val draftStore = InMemoryChatDraftStore()
        val controller = newController(backend, draftStore, draftDebounceMs = 40L)
        openAndReady(controller, backend, "r1")
        val gen = controller.currentGeneration()
        controller.onDraftChanged("r1", "abc", gen)
        checkEq(controller.state.value.draft, "abc", "draft immediate in state")
        checkEq(draftStore.load("r1"), "", "not saved before debounce")
        delay(120)
        checkEq(draftStore.load("r1"), "abc", "debounced save")

        controller.onDraftChanged("r1", "abcdef", gen)
        controller.flushDraft("r1")
        checkEq(draftStore.load("r1"), "abcdef", "flushDraft immediate")
        controller.onDraftChanged("r1", "abcdefg", gen)
        controller.flushDraftAsync("r1")
        delay(60)
        checkEq(draftStore.load("r1"), "abcdefg", "flushDraftAsync")

        // 发送后清除草稿
        controller.sendText("r1", "abcdefg", gen)
        delay(80)
        checkEq(draftStore.load("r1"), "", "draft cleared after send")
        controller.shutdown()
    }

    private suspend fun testGenerationIsolation(): Unit = coroutineScope {
        val backend = FakeBackend()
        val allA = (0 until 80).map { i -> msg("a$i", 1000L + i, author = "other", room = "roomA") }
        val allB = listOf(msg("b0", 5000L, author = "other", room = "roomB"))
        val gate = CompletableDeferred<Unit>()
        backend.historyProvider = { room, before ->
            if (room == "roomA" && before != null) {
                gate.await()
                val end = before.toInt()
                val start = (end - 50).coerceAtLeast(0)
                ChatHistoryPage(allA.subList(start, end), if (start > 0) start.toString() else null)
            } else if (room == "roomA") {
                ChatHistoryPage(allA.takeLast(50), "30")
            } else {
                ChatHistoryPage(allB, null)
            }
        }
        val controller = newController(backend)
        openAndReady(controller, backend, "roomA")
        val genA = controller.currentGeneration()
        val olderJob = async(Dispatchers.Default) { controller.loadOlder("roomA", genA) }
        awaitState(controller) { it.loadingOlder }

        // 切房：旧 loadOlder 结果不得写入 roomB
        controller.openRoom("roomB")
        awaitState(controller) { it.roomId == "roomB" && !it.loading && it.messages.isNotEmpty() }
        gate.complete(Unit)
        val olderResult = olderJob.await()
        check(olderResult is ChatLoadOlderResult.Stale, "old loadOlder must be Stale, got $olderResult")
        checkEq(controller.state.value.roomId, "roomB", "still roomB")
        checkEq(controller.state.value.messages.map { it.id }, listOf("b0"), "roomB messages uncontaminated")

        // 旧 generation 的 send / delete / search 全部拒绝
        checkEq(controller.sendText("roomA", "stale", genA), ChatSendResult.Stale, "old gen send stale")
        check(controller.deleteMessage("roomA", "a0", genA).isFailure, "old gen delete rejected")
        check(controller.search("roomA", "q", genA).isFailure, "old gen search rejected")
        checkEq(backend.sentClientIds.size, 0, "stale send not dispatched")

        // 同房间快速重开也会递增 generation
        val genB = controller.currentGeneration()
        controller.openRoom("roomB")
        awaitState(controller) { it.roomId == "roomB" && !it.loading }
        check(controller.currentGeneration() > genB, "same-room reopen increments generation")
        checkEq(controller.sendText("roomB", "stale2", genB), ChatSendResult.Stale, "pre-reopen gen stale")
        controller.shutdown()
    }

    private suspend fun testReconnectAndRejoin() {
        val backend = FakeBackend()
        val all = listOf(msg("m0", 1000L, author = "other", room = "r1"), msg("m1", 2000L, author = "other", room = "r1"))
        backend.historyProvider = pagedHistory(all)
        backend.passwords["r1"] = "secret-pass"
        val controller = newController(backend)
        openAndReady(controller, backend, "r1")

        // 普通断开 → 退避 1s → 新 Socket
        backend.sockets.last().listener.onFailure("network down", true, null)
        val reconnecting = awaitState(controller) { it.connection is ChatConnectionState.Reconnecting }
        val rc = reconnecting.connection as ChatConnectionState.Reconnecting
        checkEq(rc.attempt, 1, "first reconnect attempt")
        checkEq(rc.nextDelayMs, 1000L, "first backoff 1s")
        val socketsBefore = backend.sockets.size
        delay(1200)
        check(backend.sockets.size == socketsBefore + 1, "new socket opened after backoff")
        backend.sockets.last().listener.onReady()
        awaitState(controller) { it.connection is ChatConnectionState.Connected }

        // 4003 → 先 rejoin，再按退避重连（不立即重开）
        val socketsBefore4003 = backend.sockets.size
        backend.sockets.last().listener.onClosed(4003, "auth expired")
        awaitState(controller) { it.connection is ChatConnectionState.Reconnecting }
        delay(150)
        checkEq(backend.sockets.size, socketsBefore4003, "must not reopen socket immediately after rejoin")
        checkEq(backend.joinCalls.size, 1, "rejoin called once")
        delay(1200)
        checkEq(backend.sockets.size, socketsBefore4003 + 1, "socket reopened after rejoin backoff")
        backend.sockets.last().listener.onReady()
        awaitState(controller) { it.connection is ChatConnectionState.Connected }

        // 连续自动 rejoin 上限 3 次 / 60 秒 → AccessDenied
        repeat(2) {
            backend.sockets.last().listener.onClosed(4003, "auth expired")
            awaitState(controller) { it.connection is ChatConnectionState.Reconnecting }
            delay(1200)
            backend.sockets.last().listener.onReady()
            awaitState(controller) { it.connection is ChatConnectionState.Connected }
            awaitState(controller, timeoutMs = 3_000L) { !it.resyncing }
        }
        checkEq(backend.joinCalls.size, 3, "three rejoin attempts")
        backend.sockets.last().listener.onClosed(4003, "auth expired")
        val denied = awaitState(controller) {
            it.connection is ChatConnectionState.AccessDenied &&
                (it.connection as ChatConnectionState.AccessDenied).message == ChatRuntimeRules.ERROR_REJOIN_LIMIT
        }
        checkEq(backend.joinCalls.size, 3, "no fourth automatic rejoin")
        checkEq(controller.state.value.bannerError, ChatRuntimeRules.ERROR_REJOIN_LIMIT, "banner shows rejoin limit")
        check(denied.connection is ChatConnectionState.AccessDenied, "AccessDenied after limit")

        // 口令提交错误 → passwordError
        backend.joinHandler = { _, _ -> throw ChatBackendException(403, "口令错误") }
        controller.submitPassword("r1", "wrong", controller.currentGeneration())
        awaitState(controller) { it.passwordError == ChatRuntimeRules.ERROR_WRONG_PASSWORD }

        controller.shutdown()
    }

    private suspend fun testResyncGap() {
        val backend = FakeBackend()
        val initial = (0 until 60).map { i -> msg("m$i", 10_000L + i * 1000L, author = "other", room = "r1") }
        var mode = "initial"
        var gapCounter = 0
        backend.historyProvider = { _, before ->
            when (mode) {
                "initial" -> {
                    val end = if (before == null) initial.size else before.toIntOrNull() ?: 0
                    val start = (end - 50).coerceAtLeast(0)
                    val slice = if (end <= 0) emptyList() else initial.subList(start, end)
                    ChatHistoryPage(slice, if (start > 0) start.toString() else null)
                }
                "gap" -> {
                    gapCounter += 1
                    val page = (0 until 50).map { i -> msg("g${gapCounter}_$i", 500_000L + gapCounter * 100_000L + i, author = "other", room = "r1") }
                    ChatHistoryPage(page, "gap-${gapCounter + 1}")
                }
                "tombstone" -> {
                    ChatHistoryPage(
                        listOf(
                            msg("m59", 10_000L + 59 * 1000L, author = "other", room = "r1", deleted = true, text = ""),
                            msg("m60", 10_000L + 60 * 1000L, author = "other", room = "r1"),
                        ),
                        null,
                    )
                }
                "loadOlderHitsAnchor" -> {
                    ChatHistoryPage(
                        listOf(msg("m59", 10_000L + 59 * 1000L, author = "other", room = "r1", deleted = true, text = "")),
                        null,
                    )
                }
                else -> ChatHistoryPage(emptyList(), null)
            }
        }
        val controller = newController(backend)
        openAndReady(controller, backend, "r1")
        checkEq(controller.state.value.messages.last().id, "m59", "initial latest")

        // 重连补偿超过 20 页仍未命中锚点 → syncGap=true，不丢已有消息
        mode = "gap"
        gapCounter = 0
        controller.refresh("r1")
        val gapState = awaitState(controller, timeoutMs = 8_000L) { it.syncGap }
        checkEq(gapState.resyncing, false, "resyncing false after gap")
        check(gapState.messages.any { it.id == "m59" }, "anchor message kept on gap")
        checkEq(gapState.messages.map { it.id }.distinct().size, gapState.messages.size, "no duplicates after multi-page resync")
        check(gapState.messages.size > 50, "multi-page resync fetched more than one page")
        checkEq(gapState.hasMore, true, "hasMore preserved on gap")

        // 继续 loadOlder 命中锚点 → 清 gap 并应用墓碑
        mode = "loadOlderHitsAnchor"
        val res = controller.loadOlder("r1", controller.currentGeneration())
        check(res is ChatLoadOlderResult.Success, "loadOlder after gap: $res")
        val cleared = awaitState(controller) { !it.syncGap }
        val anchor = cleared.messages.first { it.id == "m59" }
        checkEq(anchor.deleted, true, "tombstone applied on loadOlder")
        checkEq(anchor.text, "", "tombstone cleared text")

        // 重连 resync 应用墓碑且不丢失更早分页
        mode = "tombstone"
        controller.refresh("r1")
        val tomb = awaitState(controller) { st -> st.messages.any { it.id == "m60" } && !st.resyncing }
        checkEq(tomb.messages.first { it.id == "m59" }.deleted, true, "tombstone applied on resync")
        check(tomb.messages.any { it.id == "m10" }, "older loaded page kept after resync")

        controller.shutdown()
    }

    private suspend fun testPresenceAndResyncMarkRead() {
        val backend = FakeBackend()
        val all = listOf(msg("m0", 1000L, author = "other", room = "r1"), msg("m1", 2000L, author = "other", room = "r1"))
        backend.historyProvider = pagedHistory(all)
        val controller = newController(backend)
        openAndReady(controller, backend, "r1")
        val socket = backend.sockets.last()
        val gen = controller.currentGeneration()

        socket.listener.onPresence(listOf(ChatMember("1", "A"), ChatMember("2", "B")), 2)
        awaitState(controller) { it.members.size == 2 }
        checkEq(controller.state.value.onlineCount, 2, "presence count 1")
        // 最新 presence 列表整体替换（A 已离线，不得残留）
        socket.listener.onPresence(listOf(ChatMember("2", "B"), ChatMember("3", "C")), 2)
        val replaced = awaitState(controller) { it.members.any { m -> m.id == "3" } }
        checkEq(replaced.members.map { it.id }, listOf("2", "3"), "presence replaces list, no stale union")
        checkEq(replaced.onlineCount, 2, "presence count 2")

        // 输入中 3 秒（测试注入 120ms）后自动消失
        socket.listener.onTyping("9", "Carol")
        awaitState(controller) { it.typingUsers.any { u -> u.id == "9" } }
        awaitState(controller, timeoutMs = 2_000L) { it.typingUsers.isEmpty() }

        // resync 完成后调用 markRead
        backend.markReadCalls.clear()
        controller.refresh("r1")
        awaitState(controller, timeoutMs = 3_000L) { st -> !st.resyncing && backend.markReadCalls.isNotEmpty() }
        check(backend.markReadCalls.any { it.first == "r1" && it.second == "m1" }, "resync calls markRead with latest")
        checkEq(controller.currentGeneration(), gen, "refresh keeps generation")
        controller.shutdown()
    }

    private suspend fun testHttp403Rejoin() {
        val backend = FakeBackend()
        backend.historyProvider = pagedHistory(listOf(msg("m0", 1000L, author = "other", room = "r1")))
        backend.passwords["r1"] = "pw"
        var first = true
        backend.sendHandler = { room, text, cid ->
            if (first) {
                first = false
                throw ChatBackendException(403, "房间授权已过期", authRequired = true)
            }
            ChatMessageItem(id = "srv-403", clientId = cid, roomId = room, authorId = "me", text = text, mine = true, createdAt = 3000L)
        }
        val controller = newController(backend)
        openAndReady(controller, backend, "r1")
        val gen = controller.currentGeneration()
        checkEq(controller.sendText("r1", "retry me", gen), ChatSendResult.Enqueued, "enqueue")
        val confirmed = awaitState(controller, timeoutMs = 4_000L) { st -> st.messages.any { it.id == "srv-403" } }
        checkEq(backend.joinCalls.size, 1, "403 triggers single rejoin")
        checkEq(backend.sentClientIds.size, 2, "original send retried once after rejoin")
        checkEq(backend.sentClientIds[0], backend.sentClientIds[1], "403 retry reuses stable clientId")
        checkEq(confirmed.messages.last().id, "srv-403", "confirmed after 403 retry")
        controller.shutdown()
    }

    private suspend fun testCloseRoomAsync() {
        val backend = FakeBackend()
        backend.historyProvider = pagedHistory(listOf(msg("m0", 1000L, author = "other", room = "r1")))
        val controller = newController(backend)
        openAndReady(controller, backend, "r1")
        val socket = backend.sockets.last()
        controller.closeRoomAsync("r1")
        val closed = awaitState(controller) { it.roomId.isBlank() && it.connection is ChatConnectionState.Idle }
        checkEq(closed.messages.isEmpty(), true, "state cleared after close")
        check(socket.closed && socket.closeCode == 1000, "socket closed with 1000 (no reconnect)")
        checkEq(controller.sendText("r1", "after close", controller.currentGeneration()), ChatSendResult.Stale, "old generation stale after close")
        controller.shutdown()
    }
}



/** 自测用内存 Backend（不触网、不碰 Android）。 */
private class FakeBackend : ChatBackend {
    val online = MutableStateFlow(true)
    var sid: String? = "me"
    val roomNames = HashMap<String, String>()
    val passwords = HashMap<String, String>()
    val unread = HashMap<String, Int>()
    var historyProvider: suspend (String, String?) -> ChatHistoryPage = { _, _ -> ChatHistoryPage(emptyList(), null) }
    var sendHandler: suspend (String, String, String) -> ChatMessageItem = { room, text, cid ->
        ChatMessageItem(
            id = "srv-$cid", clientId = cid, roomId = room, authorId = "me", nickname = "me",
            text = text, mine = true, createdAt = System.currentTimeMillis(),
        )
    }
    var deleteHandler: suspend (String, String) -> Unit = { _, _ -> }
    var searchHandler: suspend (String, String) -> List<ChatSearchHit> = { _, _ -> emptyList() }
    var joinHandler: suspend (String, String) -> Unit = { _, _ -> }
    var verifyResult: Boolean? = true

    val sentClientIds: MutableList<String> = Collections.synchronizedList(ArrayList())
    val joinCalls: MutableList<String> = Collections.synchronizedList(ArrayList())
    val markReadCalls: MutableList<Pair<String, String?>> = Collections.synchronizedList(ArrayList())
    val sockets: MutableList<FakeSocket> = Collections.synchronizedList(ArrayList())

    override suspend fun sessionId(): String? = sid
    override suspend fun verifySession(): Boolean? = verifyResult
    override suspend fun roomName(roomId: String): String = roomNames[roomId] ?: ""
    override suspend fun savedPassword(roomId: String): String = passwords[roomId] ?: ""
    override suspend fun unreadCount(roomId: String): Int = unread[roomId] ?: 0
    override suspend fun loadHistory(roomId: String, before: String?): ChatHistoryPage = historyProvider(roomId, before)
    override suspend fun sendText(roomId: String, text: String, clientId: String): ChatMessageItem {
        sentClientIds.add(clientId)
        return sendHandler(roomId, text, clientId)
    }
    override suspend fun deleteMessage(roomId: String, messageId: String) = deleteHandler(roomId, messageId)
    override suspend fun search(roomId: String, query: String): List<ChatSearchHit> = searchHandler(roomId, query)
    override suspend fun joinRoom(roomId: String, password: String) {
        joinCalls.add(password)
        joinHandler(roomId, password)
    }
    override suspend fun markRead(roomId: String, messageId: String?) {
        markReadCalls.add(roomId to messageId)
    }
    override fun openSocket(roomId: String, listener: ChatSocketListener): ChatSocketHandle {
        val socket = FakeSocket(roomId, listener)
        sockets.add(socket)
        return socket
    }
    override fun isOnline(): Boolean = online.value
    override fun observeNetwork(): Flow<Boolean> = online
}

private class FakeSocket(
    val roomId: String,
    val listener: ChatSocketListener,
) : ChatSocketHandle {
    @Volatile var closed = false
    @Volatile var closeCode: Int? = null
    @Volatile var pings = 0
    @Volatile var typing = 0

    override fun sendPing() { pings += 1 }
    override fun sendTyping() { typing += 1 }
    override fun close(code: Int, reason: String) {
        closed = true
        closeCode = code
    }
}
