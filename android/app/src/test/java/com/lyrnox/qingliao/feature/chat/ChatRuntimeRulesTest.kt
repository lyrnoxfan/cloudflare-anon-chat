package com.lyrnox.qingliao.feature.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 聊天运行时纯规则测试（无 Android 依赖，纯 JVM）。 */
class ChatRuntimeRulesTest {

    private fun item(
        id: String,
        createdAt: Long = 0L,
        text: String = "t-$id",
        author: String = "me",
        clientId: String = "",
        deleted: Boolean = false,
        kind: String = "text",
        roomId: String = "r1",
        delivery: ChatDeliveryStatus = ChatDeliveryStatus.SYNCED,
    ) = ChatMessageItem(
        id = id, clientId = clientId, roomId = roomId, nickname = author, authorId = author,
        kind = kind, text = text, mine = author == "me", createdAt = createdAt,
        deleted = deleted, delivery = delivery,
    )

    @Test
    fun validateOutgoingText_boundaries() {
        assertEquals(ChatRuntimeRules.ERROR_EMPTY_TEXT, ChatRuntimeRules.validateOutgoingText(""))
        assertEquals(ChatRuntimeRules.ERROR_EMPTY_TEXT, ChatRuntimeRules.validateOutgoingText("   \n\t "))
        assertNull(ChatRuntimeRules.validateOutgoingText("a".repeat(4000)))
        assertEquals(ChatRuntimeRules.ERROR_TEXT_TOO_LONG, ChatRuntimeRules.validateOutgoingText("a".repeat(4001)))
        assertNull(ChatRuntimeRules.validateOutgoingText("  hi  "))
        assertEquals("hi", ChatRuntimeRules.normalizeOutgoingText("  hi  "))
        assertEquals(ChatRuntimeRules.ERROR_TEXT_TOO_LONG, ChatRuntimeRules.validateOutgoingText(" " + "a".repeat(4001) + " "))
    }

    @Test
    fun validateSearchQuery_boundaries() {
        assertEquals(ChatRuntimeRules.ERROR_EMPTY_SEARCH, ChatRuntimeRules.validateSearchQuery("  "))
        assertNull(ChatRuntimeRules.validateSearchQuery("a".repeat(80)))
        assertEquals(ChatRuntimeRules.ERROR_SEARCH_TOO_LONG, ChatRuntimeRules.validateSearchQuery("a".repeat(81)))
    }

    @Test
    fun mergeMessages_dedupesSortsAndReconcilesOutbox() {
        val existing = listOf(
            item("a", 1000),
            item("b", 2000, text = "old-b"),
            item("c", 3000),
            item("", 5000, clientId = "cid-1", text = "optimistic", delivery = ChatDeliveryStatus.SENDING),
        )
        val incoming = listOf(
            item("b", 2000, text = "new-b"),
            item("d", 4000),
            item("a", 1000, text = "gone", deleted = true),
            item("e", 5000, clientId = "cid-1", text = "confirmed", author = "me"), // 已确认替换乐观气泡
            item("", 6000, clientId = "cid-2", text = "pending-2", delivery = ChatDeliveryStatus.PENDING),
        )
        val merged = ChatRuntimeRules.mergeMessages(existing, incoming, "me")
        assertEquals(listOf("a", "b", "c", "d", "e"), merged.filter { it.id.isNotBlank() }.map { it.id })
        val a = merged.first { it.id == "a" }
        assertTrue(a.deleted)
        assertEquals("", a.text)
        assertEquals("new-b", merged.first { it.id == "b" }.text)
        // 乐观消息：cid-1 已被确认对账移除，cid-2 保留并排在已确认之后
        val optimistic = merged.filter { it.id.isBlank() }
        assertEquals(listOf("cid-2"), optimistic.map { it.clientId })
        assertEquals(merged.take(5).map { it.id }, listOf("a", "b", "c", "d", "e"))
        // 同时间戳按 id
        val ties = ChatRuntimeRules.mergeMessages(emptyList(), listOf(item("b", 10), item("a", 10)), null)
        assertEquals(listOf("a", "b"), ties.map { it.id })
        // 多个乐观消息按 (createdAt, clientId)
        val outbox = ChatRuntimeRules.mergeMessages(
            emptyList(),
            listOf(
                item("", 20, clientId = "z"),
                item("", 10, clientId = "b"),
                item("", 10, clientId = "a"),
            ),
            null,
        )
        assertEquals(listOf("a", "b", "z"), outbox.map { it.clientId })
    }

    @Test
    fun deletedIsMonotonic_andLateHistoryCannotRevive() {
        val tomb = item("x", 100, deleted = true)
        val late = item("x", 100, text = "late history", deleted = false)
        val merged = ChatRuntimeRules.mergeMessages(listOf(tomb), listOf(late), "me")
        assertTrue(merged.single().deleted)
        assertEquals("", merged.single().text)
        assertEquals("", merged.single().filename)
        assertEquals("", merged.single().mime)
    }

    @Test
    fun mergeConfirmed_fillsBlankFieldsAndKeepsDeleted() {
        val prev = item("m", 10, author = "alice", text = "prev").copy(filename = "a.png", mime = "image/png")
        val next = ChatMessageItem(id = "m", roomId = "r1", text = "next", createdAt = 10)
        val merged = ChatRuntimeRules.mergeConfirmed(prev, next)
        assertEquals("alice", merged.authorId)
        assertEquals("alice", merged.nickname)
        assertEquals("next", merged.text)
        assertEquals("a.png", merged.filename)

        val deleted = ChatRuntimeRules.mergeConfirmed(prev.copy(deleted = true), next.copy(text = "should-clear"))
        assertTrue(deleted.deleted)
        assertEquals("", deleted.text)
        assertEquals("", deleted.filename)
        assertEquals("", deleted.mime)
    }

    @Test
    fun normalizeMessage_computesMineAndUnknownKind() {
        val n = ChatRuntimeRules.normalizeMessage(item("m", author = "s1", kind = "weird"), "s1")
        assertEquals("text", n.kind)
        assertTrue(n.mine)
        val other = ChatRuntimeRules.normalizeMessage(item("m", author = "s2"), "s1")
        assertFalse(other.mine)
        // 乐观消息保留 mine
        val optimistic = ChatRuntimeRules.normalizeMessage(item("", author = "", clientId = "c").copy(mine = true), "s1")
        assertTrue(optimistic.mine)
        // 已确认消息忽略上传进度
        assertNull(item("m").copy(uploadProgress = 0.5f).let { ChatRuntimeRules.normalizeMessage(it, "me") }.uploadProgress)
    }

    @Test
    fun markDeleted_updateOutbox_removeOutbox() {
        val list = listOf(item("m1"), item("", clientId = "c1", delivery = ChatDeliveryStatus.SENDING))
        val marked = ChatRuntimeRules.markDeleted(list, "m1")
        assertTrue(marked[0].deleted)
        assertEquals("", marked[0].text)
        assertEquals(list, ChatRuntimeRules.markDeleted(list, "missing"))
        assertEquals(list, ChatRuntimeRules.markDeleted(list, ""))

        val updated = ChatRuntimeRules.updateOutbox(list, "c1") {
            it.copy(delivery = ChatDeliveryStatus.FAILED, localError = "失败")
        }
        assertEquals(ChatDeliveryStatus.FAILED, updated[1].delivery)
        assertEquals("失败", updated[1].localError)
        // 不修改已确认消息
        val unchanged = ChatRuntimeRules.updateOutbox(list, "m1") { it.copy(text = "x") }
        assertEquals("t-m1", unchanged[0].text)
        assertEquals(listOf("m1"), ChatRuntimeRules.removeOutbox(list, "c1").map { it.id })
    }

    @Test
    fun unreadAnchorId() {
        val msgs = listOf(item("a"), item("b"), item("c"), item("", clientId = "c1"))
        assertEquals("c", ChatRuntimeRules.unreadAnchorId(msgs, 1))
        assertEquals("b", ChatRuntimeRules.unreadAnchorId(msgs, 2))
        assertEquals("a", ChatRuntimeRules.unreadAnchorId(msgs, 3))
        assertEquals("a", ChatRuntimeRules.unreadAnchorId(msgs, 99))
        assertNull(ChatRuntimeRules.unreadAnchorId(msgs, 0))
        assertNull(ChatRuntimeRules.unreadAnchorId(emptyList(), 2))
    }

    @Test
    fun backoffAndAutoRetryDelays() {
        assertEquals(1000L, ChatRuntimeRules.backoffDelayMs(1, 0.0))
        assertEquals(2000L, ChatRuntimeRules.backoffDelayMs(2, 0.0))
        assertEquals(4000L, ChatRuntimeRules.backoffDelayMs(3, 0.0))
        assertEquals(8000L, ChatRuntimeRules.backoffDelayMs(4, 0.0))
        assertEquals(15000L, ChatRuntimeRules.backoffDelayMs(5, 0.0))
        assertEquals(15000L, ChatRuntimeRules.backoffDelayMs(9, 0.0))
        assertEquals(1200L, ChatRuntimeRules.backoffDelayMs(1, 0.2))
        assertEquals(18000L, ChatRuntimeRules.backoffDelayMs(9, 0.2))
        // 抖动越界钳制
        assertEquals(1000L, ChatRuntimeRules.backoffDelayMs(1, -1.0))
        assertEquals(18000L, ChatRuntimeRules.backoffDelayMs(9, 5.0))

        assertEquals(1000L, ChatRuntimeRules.autoRetryDelayMs(1, 0.0))
        assertEquals(2000L, ChatRuntimeRules.autoRetryDelayMs(2, 0.0))
        assertEquals(4000L, ChatRuntimeRules.autoRetryDelayMs(3, 0.0))
        assertEquals(4000L, ChatRuntimeRules.autoRetryDelayMs(4, 0.0))
        assertEquals(4800L, ChatRuntimeRules.autoRetryDelayMs(3, 0.5))
    }

    @Test
    fun membersAndTyping() {
        val merged = ChatRuntimeRules.mergeMembers(
            listOf(ChatMember("a", "A"), ChatMember("b", "B")),
            listOf(ChatMember("a", "A2"), ChatMember("", "C"), ChatMember("", ""), ChatMember("b", ""))
        )
        assertEquals(listOf(ChatMember("a", "A2"), ChatMember("b", "B"), ChatMember("", "C")), merged)

        val users = listOf(
            ChatTypingUser("a", "小明", expiresAt = 2000),
            ChatTypingUser("a", "小明", expiresAt = 2000),
            ChatTypingUser("b", "小红", expiresAt = 1000),
            ChatTypingUser("c", "", expiresAt = 1500),
        )
        assertEquals(listOf("a", "c"), ChatRuntimeRules.activeTypingUsers(users, 1000).map { it.id })
        assertEquals("小明、有人 正在输入…", ChatRuntimeRules.typingText(users, 1000))
        assertEquals("小明 正在输入…", ChatRuntimeRules.typingText(listOf(users[0]), 1000))
        assertNull(ChatRuntimeRules.typingText(users, 5000))
    }

    @Test
    fun errorMappingAndConnectionState() {
        assertEquals(ChatRuntimeRules.ERROR_SESSION_EXPIRED, ChatRuntimeRules.mapError(ChatBackendException(401, "x")))
        assertEquals(ChatRuntimeRules.ERROR_NOT_FOUND, ChatRuntimeRules.mapError(ChatBackendException(404, "x")))
        assertEquals(
            ChatRuntimeRules.ERROR_ROOM_PASSWORD,
            ChatRuntimeRules.mapError(ChatBackendException(403, "房间授权已过期", authRequired = true))
        )
        assertEquals(
            ChatRuntimeRules.ERROR_DELETE_NOT_MINE,
            ChatRuntimeRules.mapError(ChatBackendException(403, "只能删除自己发送的消息"))
        )
        assertEquals(ChatRuntimeRules.ERROR_CONFLICT, ChatRuntimeRules.mapError(ChatBackendException(409, "x")))
        assertEquals(ChatRuntimeRules.ERROR_UPLOAD_EXPIRED, ChatRuntimeRules.mapError(ChatBackendException(410, "x")))
        assertEquals(ChatRuntimeRules.ERROR_TOO_LARGE, ChatRuntimeRules.mapError(ChatBackendException(413, "x")))
        assertEquals(ChatRuntimeRules.ERROR_UNSUPPORTED, ChatRuntimeRules.mapError(ChatBackendException(415, "x")))
        assertEquals(ChatRuntimeRules.ERROR_RATE_LIMITED, ChatRuntimeRules.mapError(ChatBackendException(429, "x")))
        assertEquals(ChatRuntimeRules.ERROR_SERVER, ChatRuntimeRules.mapError(ChatBackendException(503, "x")))
        assertEquals(ChatRuntimeRules.ERROR_BAD_REQUEST, ChatRuntimeRules.mapError(ChatBackendException(400, "x")))
        assertEquals(ChatRuntimeRules.ERROR_NETWORK, ChatRuntimeRules.mapError(ChatBackendException(0, "x")))
        assertEquals(ChatRuntimeRules.ERROR_NETWORK, ChatRuntimeRules.mapError(RuntimeException("raw detail")))

        assertEquals(ChatConnectionState.AuthExpired, ChatRuntimeRules.connectionForError(ChatBackendException(401, "x"), "r1"))
        assertTrue(ChatRuntimeRules.connectionForError(ChatBackendException(404, "x"), "r1") is ChatConnectionState.NotFound)
        assertTrue(
            ChatRuntimeRules.connectionForError(ChatBackendException(403, "x", authRequired = true), "r1")
                is ChatConnectionState.AccessDenied
        )
        assertNull(ChatRuntimeRules.connectionForError(ChatBackendException(500, "x"), "r1"))

        assertEquals("正在连接…", ChatConnectionState.Connecting.label)
        assertEquals("已连接", ChatConnectionState.Connected.label)
        assertTrue(ChatConnectionState.Reconnecting(1, 1000, "x").canReconnect)
        assertTrue(ChatConnectionState.WaitingForNetwork("x").canReconnect)
        assertTrue(ChatConnectionState.AccessDenied("r1", "x").needsPassword)
        assertTrue(ChatConnectionState.AuthExpired.isTerminal)
        assertTrue(ChatConnectionState.NotFound("x").isTerminal)
        assertFalse(ChatConnectionState.Connected.isError)
        assertTrue(ChatConnectionState.Failed("x").isError)
    }

    @Test
    fun messageItemHelpers() {
        val confirmed = item("m1", author = "me").copy(filename = "a.pdf", kind = "file")
        assertEquals("id:m1", confirmed.stableKey)
        assertFalse(confirmed.isOptimistic)
        assertTrue(confirmed.canDelete)
        assertEquals("[文件] a.pdf", confirmed.preview)
        val failed = item("", clientId = "c1", delivery = ChatDeliveryStatus.FAILED)
        assertEquals("client:c1", failed.stableKey)
        assertTrue(failed.isOptimistic)
        assertTrue(failed.canRetry)
        assertFalse(failed.canCancel)
        assertTrue(item("", clientId = "c2", delivery = ChatDeliveryStatus.UPLOADING).canCancel)
        assertFalse(item("m2", author = "other").canDelete)
        assertTrue(item("m3", deleted = true).isDeletedPlaceholder)
        assertEquals("消息已删除", item("m3", deleted = true).preview)
    }
}
