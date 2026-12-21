package com.lyrnox.qingliao

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 纯 JVM 基线模型测试：不依赖 Android / Robolectric。 */
class ModelsBaselineTest {

    @Test
    fun preview_deletedAlwaysPlaceholder() {
        val m = ChatMessage(id = "1", kind = "image", text = "hi", deleted = true)
        assertEquals("消息已删除", m.preview())
        assertEquals("消息已删除", m.copy(kind = "text", text = "x").preview())
    }

    @Test
    fun preview_textNormalizesNewlinesAndTrims() {
        val m = ChatMessage(id = "1", kind = "text", text = "  hello\r\nworld\t  ")
        assertEquals("hello  world", m.preview())
    }

    @Test
    fun preview_systemTreatedAsText() {
        val m = ChatMessage(id = "1", kind = "system", text = "小明 加入了房间")
        assertEquals("小明 加入了房间", m.preview())
    }

    @Test
    fun preview_textTruncatesAt60CharsWithEllipsis() {
        val exactly60 = "a".repeat(60)
        assertEquals(exactly60, ChatMessage(id = "1", text = exactly60).preview())
        val over60 = "b".repeat(61)
        assertEquals("b".repeat(60) + "…", ChatMessage(id = "1", text = over60).preview())
    }

    @Test
    fun preview_mediaKinds() {
        assertEquals("[图片]", ChatMessage(id = "1", kind = "image").preview())
        assertEquals("[语音]", ChatMessage(id = "1", kind = "audio").preview())
        assertEquals("[视频]", ChatMessage(id = "1", kind = "video").preview())
        assertEquals("[文件]", ChatMessage(id = "1", kind = "file").preview())
        assertEquals("[文件] a.pdf", ChatMessage(id = "1", kind = "file", filename = "a.pdf").preview())
        assertEquals("[文件]", ChatMessage(id = "1", kind = "file", filename = "   ").preview())
    }

    @Test
    fun preview_unknownKindFallback() {
        assertEquals("[消息]", ChatMessage(id = "1", kind = "sticker", text = "x").preview())
    }

    @Test
    fun defaultsAreStable() {
        val m = ChatMessage(id = "m1")
        assertEquals("", m.nickname)
        assertEquals("", m.authorId)
        assertEquals("text", m.kind)
        assertEquals("", m.text)
        assertFalse(m.mine)
        assertEquals(0L, m.created)
        assertFalse(m.deleted)
        assertEquals("", m.filename)
        assertEquals("", m.mime)
        assertEquals(0L, m.size)
        assertEquals(0.0, m.duration, 0.0)
    }

    @Test
    fun conversationAndHistoryDefaults() {
        val c = Conversation(roomId = "lobby", name = "公共大厅", kind = "lobby")
        assertEquals("", c.preview)
        assertEquals(0L, c.time)
        assertEquals(0, c.unread)
        assertEquals("", c.password)
        assertFalse(c.pinned)
        assertFalse(c.muted)
        assertFalse(c.archived)
        assertEquals("", c.lastMessageId)

        val page = HistoryPage(emptyList(), null)
        assertTrue(page.messages.isEmpty())
        assertEquals(null, page.next)

        val ex = ApiException(403, "口令错误")
        assertEquals(403, ex.code)
        assertEquals("口令错误", ex.message)
    }
}
