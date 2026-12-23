package com.lyrnox.qingliao.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.lyrnox.qingliao.core.network.ApiErrorKind
import com.lyrnox.qingliao.core.network.ApiEvent
import com.lyrnox.qingliao.core.network.ApiException
import com.lyrnox.qingliao.core.network.ApiHistoryPage
import com.lyrnox.qingliao.core.network.ApiMessage
import com.lyrnox.qingliao.core.network.ApiRoom
import com.lyrnox.qingliao.core.network.ApiSearchHit
import com.lyrnox.qingliao.core.network.ApiSession
import com.lyrnox.qingliao.core.network.ChatSocket
import com.lyrnox.qingliao.core.network.ChatSocketListener
import com.lyrnox.qingliao.core.network.NetworkMonitor
import com.lyrnox.qingliao.core.network.QingliaoApi
import com.lyrnox.qingliao.core.network.UploadRequest
import com.lyrnox.qingliao.core.network.UploadTicket
import com.lyrnox.qingliao.core.security.FakeCredentialCipher
import com.lyrnox.qingliao.core.storage.AppDatabase
import com.lyrnox.qingliao.core.storage.AppPreferences
import com.lyrnox.qingliao.core.storage.entity.ConversationEntity
import com.lyrnox.qingliao.core.storage.entity.FriendEntity
import com.lyrnox.qingliao.core.storage.entity.OutboxEntity
import com.lyrnox.qingliao.data.model.AuthState
import com.lyrnox.qingliao.data.model.SessionProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
import java.io.File
import kotlin.random.Random

/** ChatRepository 核心契约测试（Room in-memory + fake API + fake cipher）。 */
@ConscryptMode(ConscryptMode.Mode.OFF)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ChatRepositoryTest {

    private class FakeApi : QingliaoApi {
        override val events = MutableSharedFlow<ApiEvent>(extraBufferCapacity = 8)
        var sendMessageResult: suspend (String, String, String) -> ApiMessage = { _, text, clientId ->
            ApiMessage(id = "srv-$clientId", clientId = clientId, text = text, authorId = "sid-1", created = 100L)
        }
        var sendCalls = 0
        var joinRoomResult: suspend (String, String) -> ApiRoom = { roomId, _ -> ApiRoom(roomId, "好友房", "private") }
        var joinCalls = 0
        var cancelUploadCalls = mutableListOf<String>()
        var createUploadResult: suspend (UploadRequest) -> UploadTicket = { req ->
            UploadTicket("up-1", "https://example.com/put", req.mime, 999L)
        }
        var putUploadBehavior: suspend () -> Unit = {}

        override suspend fun getSession(): ApiSession? = null
        override suspend fun createSession(nickname: String): ApiSession = ApiSession("sid-1", nickname)
        override suspend fun createRoom(name: String, password: String): ApiRoom = ApiRoom("room-1", name)
        override suspend fun joinRoom(roomId: String, password: String): ApiRoom {
            joinCalls++
            return joinRoomResult(roomId, password)
        }
        override suspend fun roomState(roomId: String): ApiRoom = ApiRoom(roomId, roomId)
        override suspend fun history(roomId: String, before: String?): ApiHistoryPage = ApiHistoryPage(emptyList(), null)
        override suspend fun sendMessage(roomId: String, text: String, clientId: String): ApiMessage {
            sendCalls++
            return sendMessageResult(roomId, text, clientId)
        }
        override suspend fun deleteMessage(roomId: String, messageId: String) = Unit
        override suspend fun search(roomId: String, query: String): List<ApiSearchHit> = emptyList()
        override suspend fun createUpload(roomId: String, request: UploadRequest): UploadTicket = createUploadResult(request)
        override suspend fun putUpload(url: String, file: File, mime: String, size: Long, onProgress: (Long) -> Unit) = putUploadBehavior()
        override suspend fun confirmUpload(roomId: String, uploadId: String): ApiMessage = error("unused")
        override suspend fun cancelUpload(roomId: String, uploadId: String) { cancelUploadCalls.add(uploadId) }
        override suspend fun resolveDownloadUrl(roomId: String, messageId: String): String = error("unused")
        override suspend fun download(url: String, dest: File, range: LongRange?, onProgress: (Long) -> Unit): File = error("unused")
        override fun openSocket(roomId: String, listener: ChatSocketListener): ChatSocket = object : ChatSocket {
            override fun sendPing(): Boolean = true
            override fun sendTyping(): Boolean = true
            override fun close(code: Int, reason: String) {}
        }
        override fun clearAuth() = Unit
    }

    private class FakeNetwork : NetworkMonitor {
        override val isOnline: StateFlow<Boolean> = MutableStateFlow(true)
    }

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var prefs: AppPreferences
    private lateinit var cipher: FakeCredentialCipher
    private lateinit var api: FakeApi
    private lateinit var scope: CoroutineScope
    private lateinit var authState: MutableStateFlow<AuthState>
    private var expiredCallbacks = 0

    @Before
    fun setUp() {
        Assume.assumeFalse(
            "Robolectric SQLite native runtime 不支持 Linux aarch64；请在 x86_64 CI 或真机 androidTest 运行",
            System.getProperty("os.arch") == "aarch64",
        )
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("qingliao_app", Context.MODE_PRIVATE).edit().clear().commit()
        cipher = FakeCredentialCipher()
        prefs = AppPreferences(context, cipher)
        db = AppDatabase.buildInMemory(context)
        api = FakeApi()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        authState = MutableStateFlow(AuthState.SignedIn(SessionProfile("sid-1", "小明")))
        expiredCallbacks = 0
    }

    @After
    fun tearDown() {
        if (::scope.isInitialized) scope.cancel()
        if (::db.isInitialized) db.close()
        AppDatabase.resetInstanceForTests()
    }

    private fun repo(): ChatRepository = ChatRepository(
        api = api,
        db = db,
        prefs = prefs,
        networkMonitor = FakeNetwork(),
        scope = scope,
        authState = authState,
        onSessionExpired = { expiredCallbacks++ },
        random = Random(0),
    )

    private fun seedFriend(roomId: String = "f1", name: String = "小红", note: String = "", password: String = "pw") = runBlocking {
        val enc = cipher.encrypt(password)
        db.friendDao().upsert(FriendEntity(roomId, name, note, 10L, enc))
        db.conversationDao().upsert(
            ConversationEntity(
                roomId = roomId, name = note.ifBlank { name }, kind = "friend", preview = "", lastMessageAt = 0L,
                lastMessageId = "", unreadCount = 2, passwordCipher = enc, pinned = true, muted = false,
                archived = false, updatedAt = 10L,
            )
        )
    }

    private suspend fun awaitUntil(timeoutMs: Long = 4000L, condition: suspend () -> Boolean) {
        withTimeout(timeoutMs) {
            while (!condition()) delay(20)
        }
    }

    @Test
    fun deleteConversation_keepsFriendRecord_andRemoveFriendDeletesBoth() = runBlocking {
        val r = repo()
        seedFriend("f1")
        r.deleteConversation("f1")
        assertNull(db.conversationDao().getById("f1"))
        assertNotNull("删除会话不应删除好友通讯录", db.friendDao().getById("f1"))
        assertTrue(db.friendDao().getById("f1")!!.note.isEmpty())

        r.removeFriend("f1")
        assertNull(db.friendDao().getById("f1"))
        assertNull(db.conversationDao().getById("f1"))
    }

    @Test
    fun addFriend_isIdempotent_preservesNoteFlagsAndEncryptsPassword() = runBlocking {
        val r = repo()
        val code = FriendCode.encode("f9", "小红", "secret-pw")
        assertTrue(r.addFriend(code).isSuccess)
        assertTrue(r.addFriend(code).isSuccess)
        assertEquals(2, api.joinCalls)
        assertEquals(1, db.friendDao().getAllBlocking().size)
        assertEquals(1, db.conversationDao().getActiveBlocking().count { it.roomId == "f9" })

        r.setFriendNote("f9", "闺蜜")
        r.setPinned("f9", true)
        r.setArchived("f9", true)
        assertTrue(r.addFriend("前缀 $code 后缀").isSuccess)
        val f = db.friendDao().getById("f9")!!
        assertEquals("闺蜜", f.note)
        assertEquals("secret-pw", cipher.decrypt(f.passwordCipher))
        val c = db.conversationDao().getById("f9")!!
        assertEquals("闺蜜", c.name)
        assertEquals("friend", c.kind)
        assertTrue(c.pinned)
        assertTrue(c.archived)
        assertTrue(c.passwordCipher.startsWith("v1:"))
        assertFalse(c.passwordCipher.contains("secret-pw"))
    }

    @Test
    fun sendText_rejectsBlankAndTooLong_withoutOutbox() = runBlocking {
        val r = repo()
        assertTrue(r.sendText("r1", "   ").isFailure)
        assertTrue(r.sendText("r1", "a".repeat(4001)).isFailure)
        assertTrue(db.outboxDao().getByRoom("r1").isEmpty())
    }

    @Test
    fun sendText_401_resetsOutboxFromSendingToFailed_andNotifiesExpiryOnce() = runBlocking {
        api.sendMessageResult = { _, _, _ -> throw ApiException(401, "未登录", ApiErrorKind.UNAUTHORIZED) }
        val r = repo()
        r.saveDraft("r1", "草稿内容")
        assertEquals("草稿内容", db.draftDao().get("r1")!!.text)

        val result = r.sendText("r1", " 你好 ")
        assertTrue(result.isSuccess) // 入队成功，失败通过 Outbox 呈现
        awaitUntil { db.outboxDao().getByRoom("r1").any { it.state == OutboxEntity.STATE_FAILED } }
        val row = db.outboxDao().getByRoom("r1").single()
        assertEquals(OutboxEntity.STATE_FAILED, row.state)
        assertEquals("会话已过期，请重新发送", row.lastError)
        assertEquals("你好", row.text)
        assertTrue(row.sessionId == "sid-1")
        assertNull(db.draftDao().get("r1"))
        awaitUntil { expiredCallbacks == 1 }
        delay(100)
        assertEquals(1, expiredCallbacks)
        assertEquals(1, api.sendCalls)
    }

    @Test
    fun sendText_success_removesOutboxAndInsertsConfirmedMessage() = runBlocking {
        api.sendMessageResult = { _, text, clientId ->
            ApiMessage(id = "m1", clientId = clientId, text = text, authorId = "sid-1", nickname = "小明", created = 123L)
        }
        val r = repo()
        assertTrue(r.sendText("r1", " 你好 ").isSuccess)
        awaitUntil { db.messageDao().getById("r1", "m1") != null && db.outboxDao().getByRoom("r1").isEmpty() }
        val m = db.messageDao().getById("r1", "m1")!!
        assertEquals("你好", m.text)
        assertEquals("sid-1", m.authorId)
        assertEquals(1, api.sendCalls)
    }

    @Test
    fun markReadAndUnread_andLobbyAlwaysZero() = runBlocking {
        val r = repo()
        seedFriend("f1")
        r.markRead("f1")
        assertEquals(0, db.conversationDao().getById("f1")!!.unreadCount)
        r.markUnread("f1")
        assertEquals(1, db.conversationDao().getById("f1")!!.unreadCount)
        r.markUnread("f1")
        assertEquals(1, db.conversationDao().getById("f1")!!.unreadCount)
        r.markUnread("lobby")
        assertNull(db.conversationDao().getById("lobby"))
    }

    @Test
    fun clearLocalRooms_keepsFriendsAndLobby() = runBlocking {
        val r = repo()
        seedFriend("f1")
        db.conversationDao().upsert(
            ConversationEntity(
                roomId = "lobby", name = "公共大厅", kind = "lobby", preview = "", lastMessageAt = 0L,
                lastMessageId = "", unreadCount = 0, passwordCipher = "", pinned = false, muted = false,
                archived = false, updatedAt = 0L,
            )
        )
        db.conversationDao().upsert(
            ConversationEntity(
                roomId = "r1", name = "普通房", kind = "room", preview = "", lastMessageAt = 0L,
                lastMessageId = "", unreadCount = 0, passwordCipher = "", pinned = false, muted = false,
                archived = false, updatedAt = 0L,
            )
        )
        r.clearLocalRooms()
        assertNotNull(db.conversationDao().getById("lobby"))
        assertNotNull(db.conversationDao().getById("f1"))
        assertNull(db.conversationDao().getById("r1"))
    }
}
