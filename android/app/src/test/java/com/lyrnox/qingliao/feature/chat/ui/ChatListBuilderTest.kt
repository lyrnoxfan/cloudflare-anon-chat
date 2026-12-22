package com.lyrnox.qingliao.feature.chat.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** 聊天列表构建纯 JVM 测试：日期分隔、分组、未读分隔与 key 唯一性。 */
class ChatListBuilderTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val now = ZonedDateTime.of(2026, 12, 21, 12, 0, 0, 0, zone).toInstant().toEpochMilli()
    private fun ts(y: Int, m: Int, d: Int, h: Int, min: Int): Long =
        ZonedDateTime.of(y, m, d, h, min, 0, 0, zone).toInstant().toEpochMilli()

    private fun ui(
        id: String,
        createdAt: Long,
        authorId: String = "me",
        mine: Boolean = true,
        kind: String = "text",
        text: String = "t-$id",
        deleted: Boolean = false,
        clientId: String = "",
        delivery: ChatDeliveryState = ChatDeliveryState.SYNCED,
        duration: Double = 0.0,
        filename: String = "",
    ) = ChatUiMessage(
        id = id, clientId = clientId, roomId = "r1", nickname = authorId, authorId = authorId,
        kind = kind, text = text, mine = mine, createdAt = createdAt, deleted = deleted,
        delivery = delivery, duration = duration, filename = filename,
    )

    @Test
    fun emptyList_returnsEmpty() {
        assertTrue(buildChatListEntries(emptyList(), zone = zone, nowMs = now).isEmpty())
    }

    @Test
    fun dateSeparators_andLabels() {
        val msgs = listOf(
            ui("a", ts(2026, 12, 20, 9, 0)),
            ui("b", ts(2026, 12, 21, 9, 0)),
            ui("c", ts(2026, 12, 21, 9, 1)),
            ui("d", ts(2026, 12, 19, 9, 0)),
            ui("e", ts(2025, 12, 31, 9, 0)),
        )
        val entries = buildChatListEntries(msgs, zone = zone, nowMs = now)
        val dates = entries.filterIsInstance<ChatListEntry.Date>().map { it.label }
        assertEquals(listOf("昨天", "今天", "12月19日", "2025年12月31日"), dates)
        assertEquals(4, dates.size)
        assertEquals(9, entries.size)
        // key 唯一
        val keys = entries.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
    }

    @Test
    fun grouping_sameAuthorWithinFiveMinutes() {
        val t = ts(2026, 12, 21, 9, 0)
        val msgs = listOf(
            ui("a", t, authorId = "me", mine = true),
            ui("b", t + 60_000, authorId = "me", mine = true),
            ui("c", t + 120_000, authorId = "me", mine = true),
            ui("d", t + 5 * 60_000 + 1, authorId = "me", mine = true),
            ui("e", t + 5 * 60_000 + 2, authorId = "u1", mine = false),
            ui("f", t + 5 * 60_000 + 3, authorId = "u1", mine = false),
        )
        val entries = buildChatListEntries(msgs, zone = zone, nowMs = now).filterIsInstance<ChatListEntry.Message>()
        assertEquals(
            listOf(BubblePosition.FIRST, BubblePosition.MIDDLE, BubblePosition.LAST, BubblePosition.SINGLE, BubblePosition.FIRST, BubblePosition.LAST),
            entries.map { it.position }
        )
        // 自己的消息不显示作者/头像；对方组首条显示作者，组末条显示头像
        assertFalse(entries[0].showAuthor)
        assertFalse(entries[0].showAvatar)
        assertTrue(entries[4].showAuthor)
        assertFalse(entries[4].showAvatar)
        assertFalse(entries[5].showAuthor)
        assertTrue(entries[5].showAvatar)
    }

    @Test
    fun grouping_breaksOnDateBoundary_system_andDeleted() {
        val beforeMidnight = ts(2026, 12, 20, 23, 59)
        val afterMidnight = ts(2026, 12, 21, 0, 0)
        val msgs = listOf(
            ui("a", beforeMidnight, authorId = "u1", mine = false),
            ui("b", afterMidnight, authorId = "u1", mine = false),
            ui("s", afterMidnight + 1000, authorId = "u1", mine = false, kind = "system"),
            ui("x", afterMidnight + 2000, authorId = "u1", mine = false, deleted = true),
        )
        val entries = buildChatListEntries(msgs, zone = zone, nowMs = now).filterIsInstance<ChatListEntry.Message>()
        assertEquals(BubblePosition.SINGLE, entries[0].position)
        assertEquals(BubblePosition.SINGLE, entries[1].position)
        assertEquals(BubblePosition.SINGLE, entries[2].position)
        assertFalse(entries[2].showAuthor)
        assertFalse(entries[2].showAvatar)
        assertEquals(BubblePosition.SINGLE, entries[3].position)
        assertFalse(entries[3].showAuthor)
        assertFalse(entries[3].showAvatar)
    }

    @Test
    fun unreadDivider_insertedBeforeTargetExceptFirst_andOnlyOnce() {
        val t = ts(2026, 12, 21, 9, 0)
        val msgs = listOf(ui("a", t), ui("b", t + 1000), ui("c", t + 2000))
        val entries = buildChatListEntries(msgs, unreadDividerMessageId = "c", unreadDividerCount = 2, zone = zone, nowMs = now)
        val idx = entries.indexOfFirst { it is ChatListEntry.Unread }
        assertTrue(idx > 0)
        assertEquals(ChatListEntry.Unread(2), entries[idx])
        assertEquals("msg:m:c", entries[idx + 1].key)

        // 目标为第一条时不插入
        val first = buildChatListEntries(msgs, unreadDividerMessageId = "a", unreadDividerCount = 1, zone = zone, nowMs = now)
        assertTrue(first.none { it is ChatListEntry.Unread })

        // 目标不存在时不插入
        val missing = buildChatListEntries(msgs, unreadDividerMessageId = "zz", unreadDividerCount = 1, zone = zone, nowMs = now)
        assertTrue(missing.none { it is ChatListEntry.Unread })
    }

    @Test
    fun keys_uniqueForConfirmedAndOptimisticMessages() {
        val t = ts(2026, 12, 21, 9, 0)
        val msgs = listOf(
            ui("m1", t),
            ui("m2", t),
            ui("", t + 1000, clientId = "c1", delivery = ChatDeliveryState.SENDING),
            ui("", t + 2000, clientId = "c2", delivery = ChatDeliveryState.FAILED),
        )
        val entries = buildChatListEntries(msgs, zone = zone, nowMs = now)
        val keys = entries.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
        assertTrue(keys.contains("msg:m:m1"))
        assertTrue(keys.contains("msg:c:c1"))
        assertEquals("msg:c:c2", entries.last().key)
    }

    @Test
    fun formatters() {
        assertEquals("09:05", formatClock(ts(2026, 12, 21, 9, 5), zone))
        assertEquals("", formatClock(0L, zone))
        assertEquals("今天 09:05", formatSearchTime(ts(2026, 12, 21, 9, 5), zone, now))
        assertEquals("昨天 09:05", formatSearchTime(ts(2026, 12, 20, 9, 5), zone, now))
        assertEquals("2025年12月31日 09:05", formatSearchTime(ts(2025, 12, 31, 9, 5), zone, now))
        assertEquals("0:00", formatDuration(0.0))
        assertEquals("0:05", formatDuration(5.4))
        assertEquals("1:01:01", formatDuration(3661.0))
        assertEquals("1:00:00", formatDuration(3600.0))
        assertEquals("", formatFileSize(0))
        assertEquals("512 B", formatFileSize(512))
        assertEquals("1 KB", formatFileSize(1024))
        assertEquals("1.5 KB", formatFileSize(1536))
        assertEquals("1 MB", formatFileSize(1024 * 1024))
        assertEquals("1 GB", formatFileSize(1024L * 1024 * 1024))
    }

    @Test
    fun linksAndPreview() {
        assertEquals("https://example.com/a", findFirstUrl("看 https://example.com/a。"))
        assertNull(findFirstUrl("no url"))
        assertNull(findFirstUrl("https://"))
        val parts = splitTextLinks("a https://x.com/1 b")
        assertEquals(3, parts.size)
        assertEquals(ChatTextSegment.Plain("a "), parts[0])
        assertEquals(ChatTextSegment.Link("https://x.com/1"), parts[1])
        assertEquals(ChatTextSegment.Plain(" b"), parts[2])
        assertTrue(splitTextLinks("").isEmpty())
        assertEquals("消息已删除", chatMessagePreview(ui("a", 0, deleted = true)))
        assertEquals("[图片] 说明", chatMessagePreview(ui("a", 0, kind = "image", text = "说明")))
        assertEquals("[语音] 0:05", chatMessagePreview(ui("a", 0, kind = "audio", duration = 5.0)))
        assertEquals("[文件] a.pdf", chatMessagePreview(ui("a", 0, kind = "file", filename = "a.pdf")))
        assertEquals("[文件] 文件", chatMessagePreview(ui("a", 0, kind = "file")))
    }
}
