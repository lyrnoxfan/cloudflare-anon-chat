package com.lyrnox.qingliao

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.lyrnox.qingliao.core.security.FakeCredentialCipher
import com.lyrnox.qingliao.core.storage.AppDatabase
import com.lyrnox.qingliao.core.storage.AppPreferences
import com.lyrnox.qingliao.core.storage.entity.ConversationEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/**
 * Store 兼容门面测试（2.0 实现已改为 Room + AppPreferences）。
 * Room/SQLite 在 Linux aarch64 的 Robolectric 上不可用：本机自动跳过，
 * 请在 x86_64 CI 运行 `./gradlew testDebugUnitTest`，或使用真机 androidTest。
 */
@ConscryptMode(ConscryptMode.Mode.OFF)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class StoreFacadeTest {

    private lateinit var context: Context
    private lateinit var store: Store
    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        Assume.assumeFalse(
            "Robolectric SQLite native runtime 不支持 Linux aarch64；请在 x86_64 CI 或真机 androidTest 运行",
            System.getProperty("os.arch") == "aarch64",
        )
        context = ApplicationProvider.getApplicationContext()
        AppDatabase.resetInstanceForTests()
        context.deleteDatabase(AppDatabase.NAME)
        context.getSharedPreferences("qingliao_app", Context.MODE_PRIVATE).edit().clear().commit()
        db = AppDatabase.getInstance(context)
        store = Store(context)
    }

    @After
    fun tearDown() {
        if (::context.isInitialized) {
            AppDatabase.resetInstanceForTests()
            context.deleteDatabase(AppDatabase.NAME)
        }
    }

    @Test
    fun profileAndTheme_roundTripAndClamp() {
        store.setNickname("小明")
        store.setIdentity("sid-1")
        assertEquals("小明", store.nickname())
        assertEquals("sid-1", store.identity())
        store.setThemeMode(-3)
        assertEquals(0, store.themeMode())
        store.setThemeMode(9)
        assertEquals(2, store.themeMode())
        store.setThemeMode(1)
        assertEquals(1, store.themeMode())

        // 清空 identity 视为主动退出，置 explicit_sign_out=true 并保留昵称
        store.setIdentity("")
        assertEquals("", store.identity())
        assertTrue(AppPreferences(context, FakeCredentialCipher()).explicitSignOut())
        assertEquals("小明", store.nickname())
    }

    @Test
    fun addFriend_isIdempotent_andNoteDisplay() {
        store.addFriend("f1", "小红", "pw")
        store.addFriend("f1", "小红2", "pw2")
        store.addFriend("lobby", "假大厅", "x")
        store.addFriend("", "空", "x")
        assertEquals(1, store.friendCount())
        assertEquals(1, store.friends().size)
        assertEquals("小红2", store.friends().single().name)
        store.setFriendNote("f1", "闺蜜")
        assertEquals("闺蜜", store.friendNote("f1"))
        assertEquals("闺蜜", store.friends().single().name)
        store.setFriendNote("f1", "")
        assertEquals("小红2", store.friends().single().name)
    }

    @Test
    fun chats_sortLobbyThenPinnedThenTimeDesc() = runBlocking {
        db.conversationDao().upsert(
            ConversationEntity(
                roomId = "lobby", name = "公共大厅", kind = "lobby", preview = "大厅",
                lastMessageAt = 1L, lastMessageId = "", unreadCount = 0, passwordCipher = "",
                pinned = false, muted = false, archived = false, updatedAt = 0L,
            )
        )
        store.addFriend("f1", "Old", "pw")
        store.touchRoom("r1", "New", "pw")
        store.setPinned("f1", true)
        store.noteMessage("f1", "旧消息", 100L, incoming = false, messageId = "m1")
        store.noteMessage("r1", "新消息", 200L, incoming = false, messageId = "m2")
        assertEquals(listOf("lobby", "f1", "r1"), store.chats().map { it.roomId })
    }

    @Test
    fun removeConversation_keepsFriendRecord_removeFriendDeletesBoth() = runBlocking {
        store.addFriend("f1", "小红", "pw")
        assertEquals(1, store.chats().count { it.roomId == "f1" })
        store.removeConversation("f1")
        assertEquals(0, store.chats().count { it.roomId == "f1" })
        assertEquals("删除会话不应删除好友", 1, store.friendCount())
        assertNotNull(db.friendDao().getById("f1"))

        store.removeFriend("f1")
        assertEquals(0, store.friendCount())
        assertNull(db.friendDao().getById("f1"))
        assertNull(db.conversationDao().getById("f1"))
    }

    @Test
    fun noteMessage_dedupesAndTracksUnread() {
        store.addFriend("f1", "小红", "pw")
        val base = System.currentTimeMillis() + 1_000L
        store.noteMessage("f1", "hi", base + 100L, incoming = true, messageId = "m1")
        assertEquals(1, store.friends().single().unread)
        assertEquals("hi", store.friends().single().preview)
        // 重复 messageId 不重复计数
        store.noteMessage("f1", "hi-dup", base + 200L, incoming = true, messageId = "m1")
        assertEquals(1, store.friends().single().unread)
        // 旧消息忽略
        store.noteMessage("f1", "old", base + 50L, incoming = true, messageId = "m0")
        assertEquals("hi", store.friends().single().preview)
        // 历史回填不加未读
        store.updatePreview("f1", "history", base + 300L, "m2")
        assertEquals("history", store.friends().single().preview)
        assertEquals(1, store.friends().single().unread)
        // 新实时消息累加
        store.noteMessage("f1", "new", base + 400L, incoming = true, messageId = "m3")
        assertEquals(2, store.friends().single().unread)

        store.markRead("f1")
        assertEquals(0, store.friends().single().unread)
        store.markUnread("f1")
        assertEquals(1, store.friends().single().unread)
        store.markUnread("f1")
        assertEquals(1, store.friends().single().unread)
        store.markAllRead()
        assertEquals(0, store.friends().single().unread)
    }

    @Test
    fun lobbyMessage_neverIncrementsUnread() = runBlocking {
        db.conversationDao().upsert(
            ConversationEntity(
                roomId = "lobby", name = "公共大厅", kind = "lobby", preview = "公开大厅 · 所有在线的人",
                lastMessageAt = 0L, lastMessageId = "", unreadCount = 0, passwordCipher = "",
                pinned = false, muted = false, archived = false, updatedAt = 0L,
            )
        )
        store.noteMessage("lobby", "大厅消息", 100L, incoming = true, messageId = "lm1")
        val lobby = store.chats().first { it.roomId == "lobby" }
        assertEquals("大厅消息", lobby.preview)
        assertEquals(100L, lobby.time)
        assertEquals(0, lobby.unread)
    }

    @Test
    fun flagsAndArchived() {
        store.addFriend("f1", "小红", "pw")
        store.touchRoom("r1", "房间", "pw")
        store.setPinned("f1", true)
        store.setMuted("f1", true)
        store.setArchived("f1", true)
        val f = store.friends().single()
        assertTrue(f.pinned)
        assertTrue(f.muted)
        assertTrue(f.archived)
        assertTrue(store.friends().single().archived) // 联系人包含已归档
        assertFalse(store.chats().any { it.roomId == "f1" })
        assertEquals(listOf("f1"), store.archived().map { it.roomId })
        assertEquals(1, store.archivedCount())

        store.setArchived("f1", false)
        assertTrue(store.chats().any { it.roomId == "f1" })
        assertTrue(store.archived().isEmpty())
    }

    @Test
    fun touchRoom_updatesOrCreatesRoom() {
        store.touchRoom("r1", "房间一", "pw")
        store.touchRoom("r1", "房间二", "pw2")
        assertEquals(1, store.chats().count { it.roomId == "r1" })
        val r = store.chats().first { it.roomId == "r1" }
        assertEquals("room", r.kind)
        assertEquals("房间二", r.name)
    }
}
