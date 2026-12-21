package com.lyrnox.qingliao

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.lyrnox.qingliao.core.storage.AppDatabase
import com.lyrnox.qingliao.core.storage.entity.ConversationEntity
import com.lyrnox.qingliao.core.storage.entity.MessageEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 真机/模拟器 Room v1 冒烟测试（L2）：真实 SQLite 建库、主键/索引、墓碑与分页查询。 */
@RunWith(AndroidJUnit4::class)
class RoomInstrumentedTest {

    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        db = AppDatabase.buildInMemory(ApplicationProvider.getApplicationContext())
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun conversations_messages_roundTrip() = runBlocking {
        val c = ConversationEntity(
            roomId = "lobby", name = "公共大厅", kind = "lobby", preview = "公开大厅 · 所有在线的人",
            lastMessageAt = 0L, lastMessageId = "", unreadCount = 0, passwordCipher = "",
            pinned = false, muted = false, archived = false, updatedAt = 1L,
        )
        db.conversationDao().upsert(c)
        assertEquals("公共大厅", db.conversationDao().getById("lobby")!!.name)

        val m = MessageEntity(
            roomId = "r1", id = "m1", clientId = "c1", nickname = "小明", authorId = "s1",
            kind = "text", text = "hi", createdAt = 100L, deleted = false,
            filename = "", mime = "", size = 0L, duration = 0.0,
        )
        db.messageDao().upsertAllPreservingDeleted(listOf(m))
        db.messageDao().markDeleted("r1", "m1")
        db.messageDao().upsertAllPreservingDeleted(listOf(m.copy(text = "late")))
        val stored = db.messageDao().getById("r1", "m1")!!
        assertTrue(stored.deleted)
        assertEquals("", stored.text)
        assertTrue(db.messageDao().getOlder("r1", 200L, "m9", 10).any { it.id == "m1" })
    }
}
