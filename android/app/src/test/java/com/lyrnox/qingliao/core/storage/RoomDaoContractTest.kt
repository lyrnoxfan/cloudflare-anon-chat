package com.lyrnox.qingliao.core.storage

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.lyrnox.qingliao.core.storage.entity.ConversationEntity
import com.lyrnox.qingliao.core.storage.entity.DraftEntity
import com.lyrnox.qingliao.core.storage.entity.FriendEntity
import com.lyrnox.qingliao.core.storage.entity.MessageEntity
import com.lyrnox.qingliao.core.storage.entity.OutboxEntity
import com.lyrnox.qingliao.core.storage.entity.ReadMarkerEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.Config

/** Room v1 DAO 契约测试（DATA-CONTRACT §4.7）。in-memory DB，Robolectric。 */
@ConscryptMode(ConscryptMode.Mode.OFF)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class RoomDaoContractTest {

    private lateinit var db: AppDatabase
    private lateinit var context: Context

    @Before
    fun setUp() {
        Assume.assumeFalse(
            "Robolectric SQLite native runtime 不支持 Linux aarch64；请在 x86_64 CI 或真机 androidTest 运行",
            System.getProperty("os.arch") == "aarch64",
        )
        context = ApplicationProvider.getApplicationContext()
        db = AppDatabase.buildInMemory(context)
    }

    @After
    fun tearDown() {
        if (::db.isInitialized) db.close()
        AppDatabase.resetInstanceForTests()
    }

    private fun conv(
        roomId: String,
        kind: String = "room",
        name: String = roomId,
        lastMessageAt: Long = 0L,
        unread: Int = 0,
        pinned: Boolean = false,
        archived: Boolean = false,
        passwordCipher: String = "",
    ) = ConversationEntity(
        roomId = roomId, name = name, kind = kind, preview = "", lastMessageAt = lastMessageAt,
        lastMessageId = "", unreadCount = unread, passwordCipher = passwordCipher,
        pinned = pinned, muted = false, archived = archived, updatedAt = 0L,
    )

    private fun msg(
        id: String,
        createdAt: Long = 0L,
        roomId: String = "r1",
        clientId: String = "",
        deleted: Boolean = false,
        text: String = "text-$id",
        filename: String = "f-$id",
        mime: String = "text/plain",
    ) = MessageEntity(
        roomId = roomId, id = id, clientId = clientId, nickname = "n", authorId = "a",
        kind = "text", text = text, createdAt = createdAt, deleted = deleted,
        filename = filename, mime = mime, size = 0L, duration = 0.0,
    )

    private fun outbox(
        clientId: String,
        roomId: String = "r1",
        sessionId: String = "s1",
        createdAt: Long = 0L,
        state: String = OutboxEntity.STATE_PENDING,
    ) = OutboxEntity(
        clientId = clientId, roomId = roomId, sessionId = sessionId, kind = "text", text = "t",
        localPath = "", filename = "", mime = "", size = 0L, duration = 0.0,
        createdAt = createdAt, state = state, attemptCount = 0, lastAttemptAt = 0L,
        nextRetryAt = 0L, lastError = "", uploadId = "",
    )

    @Test
    fun conversation_orderingAndArchivedFilter() = runBlocking {
        val dao = db.conversationDao()
        dao.upsertAll(
            listOf(
                conv("lobby", kind = "lobby", name = "公共大厅", lastMessageAt = 999, pinned = true),
                conv("f_pin", kind = "friend", name = "Pin", lastMessageAt = 5, pinned = true),
                conv("f_old", kind = "friend", name = "Old", lastMessageAt = 10),
                conv("r_z", name = "Zed", lastMessageAt = 100),
                conv("r_a", name = "Alpha", lastMessageAt = 100),
                conv("arch", name = "Arch", lastMessageAt = 500, archived = true),
            )
        )
        val active = dao.getActiveBlocking().map { it.roomId }
        assertEquals(listOf("lobby", "f_pin", "r_a", "r_z", "f_old"), active)
        assertEquals(listOf("arch"), dao.getArchivedBlocking().map { it.roomId })
        assertEquals(active, dao.observeActive().first().map { it.roomId })
        assertEquals(listOf("arch"), dao.observeArchived().first().map { it.roomId })
        assertEquals("Arch", dao.observeById("arch").first()?.name)
    }

    @Test
    fun conversation_unreadAndFlagsAndClearRooms() = runBlocking {
        val dao = db.conversationDao()
        dao.upsertAll(
            listOf(
                conv("lobby", kind = "lobby", name = "公共大厅", unread = 7),
                conv("f1", kind = "friend", name = "F1", unread = 4),
                conv("r1", name = "R1", unread = 2),
                conv("r2", name = "R2", unread = 0),
            )
        )
        assertEquals(6L, dao.totalUnreadBlocking())
        dao.markUnreadBlocking("r2", 10L)
        assertEquals(1, dao.getByIdBlocking("r2")!!.unreadCount)
        dao.markUnreadBlocking("r2", 11L)
        assertEquals(1, dao.getByIdBlocking("r2")!!.unreadCount)
        dao.markReadBlocking("f1", 12L)
        assertEquals(0, dao.getByIdBlocking("f1")!!.unreadCount)
        dao.markAllReadBlocking(13L)
        assertEquals(0L, dao.totalUnreadBlocking())
        // 批量已读刻意不修改大厅；这里验证不合法夹具中的值也未被改变。
        assertEquals(7, dao.getByIdBlocking("lobby")!!.unreadCount)

        dao.setPinnedBlocking("r1", true, 14L)
        dao.setMutedBlocking("r1", true, 15L)
        dao.setArchivedBlocking("r1", true, 16L)
        val r1 = dao.getByIdBlocking("r1")!!
        assertTrue(r1.pinned && r1.muted && r1.archived)

        assertEquals(2, dao.clearRooms())
        assertNotNull(dao.getByIdBlocking("lobby"))
        assertNotNull(dao.getByIdBlocking("f1"))
        assertNull(dao.getByIdBlocking("r1"))
        assertNull(dao.getByIdBlocking("r2"))
        assertEquals(1, dao.deleteBlocking("f1"))
        assertNull(dao.getByIdBlocking("f1"))
        assertEquals(0, dao.deleteBlocking("lobby"))
    }

    @Test
    fun message_latestOlderPaginationAndClientIdLookup() = runBlocking {
        val dao = db.messageDao()
        dao.upsertAll(
            listOf(
                msg("b", createdAt = 100, clientId = "c-b"),
                msg("a", createdAt = 100, clientId = ""),
                msg("c", createdAt = 200, clientId = "c-c"),
                msg("d", createdAt = 300, roomId = "r2"),
            )
        )
        // 房间隔离
        assertEquals(listOf("c", "b", "a"), dao.getLatestBlocking("r1", 10).map { it.id })
        assertEquals(listOf("c"), dao.getLatestBlocking("r1", 1).map { it.id })
        // 同时间戳按 id 倒序游标
        assertEquals(listOf("b", "a"), dao.getOlderBlocking("r1", 200, "c", 10).map { it.id })
        assertEquals(listOf("a"), dao.getOlderBlocking("r1", 100, "b", 10).map { it.id })
        assertTrue(dao.getOlderBlocking("r1", 100, "a", 10).isEmpty())
        assertEquals(listOf("d"), dao.getLatestBlocking("r2", 10).map { it.id })

        assertEquals("b", dao.findByClientId("r1", "c-b")?.id)
        assertNull(dao.findByClientId("r1", ""))
        assertNull(dao.findByClientId("r2", "c-b"))
        assertEquals(listOf("a", "b", "c"), dao.observeByRoom("r1").first().map { it.id })
    }

    @Test
    fun message_deletedIsMonotonic_andClearsDisplayFields() = runBlocking {
        val dao = db.messageDao()
        dao.upsert(msg("x", text = "original", filename = "a.txt", mime = "text/plain"))
        dao.markDeleted("r1", "x")
        val deleted = dao.getById("r1", "x")!!
        assertTrue(deleted.deleted)
        assertEquals("", deleted.text)
        assertEquals("", deleted.filename)
        assertEquals("", deleted.mime)

        // 晚到的未删除历史不能复活墓碑
        dao.upsertAllPreservingDeleted(listOf(msg("x", text = "late history", deleted = false, filename = "b.txt", mime = "text/plain")))
        val stillDeleted = dao.getById("r1", "x")!!
        assertTrue(stillDeleted.deleted)
        assertEquals("", stillDeleted.text)
        assertEquals("", stillDeleted.filename)
        assertEquals("", stillDeleted.mime)

        // 新消息带 deleted=true 写入时即清空展示字段
        dao.upsertAllPreservingDeleted(listOf(msg("y", deleted = true, text = "secret", filename = "f", mime = "m")))
        val y = dao.getById("r1", "y")!!
        assertTrue(y.deleted)
        assertEquals("", y.text)
        assertEquals("", y.filename)
        assertEquals("", y.mime)

        // 未删除记录可正常更新
        dao.upsertAllPreservingDeleted(listOf(msg("x", deleted = false, text = "still tombstone")))
        dao.upsertAllPreservingDeleted(listOf(msg("z", text = "v1")))
        dao.upsertAllPreservingDeleted(listOf(msg("z", text = "v2")))
        assertEquals("v2", dao.getById("r1", "z")!!.text)

        assertEquals(3, dao.deleteByRoom("r1"))
        assertTrue(dao.getLatestBlocking("r1", 10).isEmpty())
    }

    @Test
    fun outbox_orderingUpdateStateAndSessionFail() = runBlocking {
        val dao = db.outboxDao()
        dao.upsert(outbox("c2", createdAt = 10, sessionId = "s1"))
        dao.upsert(outbox("c1", createdAt = 10, sessionId = "s1"))
        dao.upsert(outbox("c3", createdAt = 5, sessionId = "s2", state = OutboxEntity.STATE_SENDING))
        dao.upsert(outbox("c4", createdAt = 1, sessionId = "s1", state = OutboxEntity.STATE_FAILED))
        dao.upsert(outbox("c5", createdAt = 2, sessionId = "s1", state = OutboxEntity.STATE_CANCELLED))
        assertEquals(listOf("c4", "c5", "c3", "c1", "c2"), dao.getByRoomBlocking("r1").map { it.clientId })
        assertEquals(listOf("c3"), dao.listForSession("s2").map { it.clientId })

        val updated = dao.updateState(
            clientId = "c1", state = OutboxEntity.STATE_SENDING, attemptCount = 2,
            lastAttemptAt = 100L, nextRetryAt = 200L, lastError = "err", uploadId = "u1",
        )
        assertEquals(1, updated)
        val c1 = dao.getByIdBlocking("c1")!!
        assertEquals(OutboxEntity.STATE_SENDING, c1.state)
        assertEquals(2, c1.attemptCount)
        assertEquals("u1", c1.uploadId)
        assertEquals("err", c1.lastError)

        val failed = dao.failActiveForSession("s1", "会话已过期，请重新发送")
        assertEquals(2, failed) // c1 与 c2 均 active；c4 FAILED/c5 CANCELLED 不变
        assertEquals(OutboxEntity.STATE_FAILED, dao.getByIdBlocking("c2")!!.state)
        assertEquals(OutboxEntity.STATE_FAILED, dao.getByIdBlocking("c1")!!.state)
        assertEquals("会话已过期，请重新发送", dao.getByIdBlocking("c1")!!.lastError)
        assertEquals(0L, dao.getByIdBlocking("c1")!!.nextRetryAt)
        assertEquals(OutboxEntity.STATE_SENDING, dao.getByIdBlocking("c3")!!.state)

        dao.delete("c1")
        assertNull(dao.getById("c1"))
        assertEquals(4, dao.deleteByRoomBlocking("r1"))
    }

    @Test
    fun draftFriendReadMarker_basicCrudAndFlows() = runBlocking {
        val draftDao = db.draftDao()
        assertNull(draftDao.get("r1"))
        draftDao.upsert(DraftEntity("r1", "草稿", 10L))
        assertEquals("草稿", draftDao.get("r1")!!.text)
        assertEquals("草稿", draftDao.observe("r1").first()!!.text)
        draftDao.upsert(DraftEntity("r1", "草稿2", 20L))
        assertEquals("草稿2", draftDao.getBlocking("r1")!!.text)
        assertEquals(1, draftDao.deleteBlocking("r1"))
        assertNull(draftDao.get("r1"))

        val friendDao = db.friendDao()
        friendDao.upsert(FriendEntity("f1", "小红", "备注", 20L, "enc"))
        friendDao.upsert(FriendEntity("f2", "小明", "", 10L, ""))
        assertEquals(listOf("f2", "f1"), friendDao.getAllBlocking().map { it.roomId })
        assertEquals("备注", friendDao.observeAll().first().first { it.roomId == "f1" }.note)
        friendDao.delete("f1")
        assertNull(friendDao.getById("f1"))

        val rmDao = db.readMarkerDao()
        assertNull(rmDao.get("r1"))
        rmDao.upsert(ReadMarkerEntity("r1", "m1", 100L, 200L))
        assertEquals("m1", rmDao.get("r1")!!.lastReadMessageId)
        assertEquals("m1", rmDao.observe("r1").first()!!.lastReadMessageId)
        rmDao.delete("r1")
        assertNull(rmDao.getBlocking("r1"))
        assertFalse(rmDao.observe("r1").first() != null)
    }
}
