package com.lyrnox.qingliao.core.storage

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.lyrnox.qingliao.core.security.FakeCredentialCipher
import com.lyrnox.qingliao.core.storage.entity.ConversationEntity
import com.lyrnox.qingliao.core.storage.entity.FriendEntity
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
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

/**
 * 1.3.3 SharedPreferences JSON → Room v1 迁移契约测试（DATA-CONTRACT §5）。
 * 使用 in-memory Room + FakeCredentialCipher；不依赖真实 Keystore。
 */
@ConscryptMode(ConscryptMode.Mode.OFF)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class LegacyPrefsMigratorTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var cipher: FakeCredentialCipher
    private lateinit var prefs: AppPreferences
    private lateinit var legacy: android.content.SharedPreferences

    @Before
    fun setUp() {
        Assume.assumeFalse(
            "Robolectric SQLite native runtime 不支持 Linux aarch64；请在 x86_64 CI 或真机 androidTest 运行",
            System.getProperty("os.arch") == "aarch64",
        )
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("qingliao_conversations", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("qingliao_app", Context.MODE_PRIVATE).edit().clear().commit()
        cipher = FakeCredentialCipher()
        prefs = AppPreferences(context, cipher)
        legacy = context.getSharedPreferences("qingliao_conversations", Context.MODE_PRIVATE)
        db = AppDatabase.buildInMemory(context)
    }

    @After
    fun tearDown() {
        if (::db.isInitialized) db.close()
        AppDatabase.resetInstanceForTests()
    }

    private fun migrator() = LegacyPrefsMigrator(db, prefs, legacy)

    private fun seedLegacy(raw: String) {
        legacy.edit().putString("state", raw).commit()
    }

    private fun conv(roomId: String): ConversationEntity? =
        runBlocking { db.conversationDao().getById(roomId) }

    private fun friend(roomId: String): FriendEntity? =
        runBlocking { db.friendDao().getById(roomId) }

    private fun appPrefs() = context.getSharedPreferences("qingliao_app", Context.MODE_PRIVATE)

    private fun fullState(): JSONObject = JSONObject()
        .put("profile", JSONObject().put("nickname", "小明").put("identity", "sid-1"))
        .put("themeMode", "2")
        .put("lobbyPreview", "大厅预览")
        .put("lobbyAt", "123")
        .put("lobbyLastMessageId", "lm")
        .put("ownFriendRoomId", "own1")
        .put("ownFriendName", "小明 的好友房")
        .put("ownFriendPassword", "ownpw")
        .put("ownFriendCode", "QLF1.CUSTOM")
        .put(
            "friends",
            JSONArray()
                .put(
                    JSONObject()
                        .put("roomId", "f1").put("name", "小红").put("note", "好友备注")
                        .put("password", "fpw").put("addedAt", "100")
                        .put("lastAt", 200L).put("lastText", "你好").put("unread", 3)
                        .put("pinned", "true").put("muted", 1).put("archived", 0)
                        .put("lastMessageId", "fm1")
                )
                .put(
                    JSONObject()
                        .put("roomId", "f2").put("name", "").put("note", JSONObject.NULL)
                        .put("password", "").put("addedAt", "bad").put("lastAt", "NaN")
                        .put("lastText", JSONObject.NULL).put("unread", -5)
                        .put("pinned", false).put("muted", false).put("archived", false)
                )
        )
        .put(
            "rooms",
            JSONArray()
                .put(
                    JSONObject()
                        .put("roomId", "r1").put("name", "房间一").put("password", "rpw")
                        .put("lastAt", 300L).put("lastText", "hi").put("unread", 100000)
                        .put("pinned", true).put("muted", false).put("archived", false)
                        .put("lastMessageId", "rm1")
                )
                .put(JSONObject().put("roomId", "r2").put("name", "").put("password", ""))
        )

    @Test
    fun emptyState_createsLobbyAndMarksDone() = runBlocking {
        val result = migrator().migrate()
        assertEquals(LegacyMigrationState.DONE, result.state)
        assertEquals(0, result.skippedRecords)
        assertEquals(LegacyMigrationState.DONE, prefs.migrationState())
        val lobby = conv("lobby")
        assertNotNull(lobby)
        assertEquals("公共大厅", lobby!!.name)
        assertEquals("lobby", lobby.kind)
        assertEquals("公开大厅 · 所有在线的人", lobby.preview)
        assertEquals(0, lobby.unreadCount)
        assertTrue(lobby.passwordCipher.isEmpty())
        assertFalse(lobby.archived)
        assertNull(conv("other"))
        assertNull(friend("other"))
    }

    @Test
    fun fullState_mapsAllFieldsAndEncryptsSecrets() = runBlocking {
        val raw = fullState().toString()
        seedLegacy(raw)
        val before = System.currentTimeMillis()
        val result = migrator().migrate()
        assertEquals(LegacyMigrationState.DONE, result.state)
        assertEquals(0, result.skippedRecords)

        val lobby = conv("lobby")!!
        assertEquals("大厅预览", lobby.preview)
        assertEquals(123L, lobby.lastMessageAt)
        assertEquals("lm", lobby.lastMessageId)
        assertEquals(0, lobby.unreadCount)

        val f1 = conv("f1")!!
        assertEquals("friend", f1.kind)
        assertEquals("好友备注", f1.name)
        assertEquals("你好", f1.preview)
        assertEquals(200L, f1.lastMessageAt)
        assertEquals(3, f1.unreadCount)
        assertTrue(f1.pinned)
        assertTrue(f1.muted)
        assertFalse(f1.archived)
        assertEquals("fm1", f1.lastMessageId)
        assertEquals("fpw", cipher.decrypt(f1.passwordCipher))
        assertFalse(f1.passwordCipher.contains("fpw"))

        val f1Entity = friend("f1")!!
        assertEquals("小红", f1Entity.name)
        assertEquals("好友备注", f1Entity.note)
        assertEquals(100L, f1Entity.addedAt)
        assertEquals("fpw", cipher.decrypt(f1Entity.passwordCipher))

        val f2 = conv("f2")!!
        assertEquals("f2", f2.name)
        assertEquals("", f2.preview)
        assertEquals(0L, f2.lastMessageAt)
        assertEquals(0, f2.unreadCount)
        assertTrue(f2.addedAt() >= before)
        assertTrue(f2.passwordCipher.isEmpty())

        val r1 = conv("r1")!!
        assertEquals("room", r1.kind)
        assertEquals("房间一", r1.name)
        assertEquals(9999, r1.unreadCount)
        assertTrue(r1.pinned)
        assertEquals("rpw", cipher.decrypt(r1.passwordCipher))
        assertEquals("rm1", r1.lastMessageId)

        val r2 = conv("r2")!!
        assertEquals("room", r2.kind)
        assertEquals("r2", r2.name)

        assertEquals("小明", prefs.nickname())
        assertEquals("sid-1", prefs.identity())
        assertEquals(2, prefs.themeMode())
        assertEquals("own1", prefs.ownFriendRoomId())
        assertEquals("小明 的好友房", prefs.ownFriendName())
        assertEquals("ownpw", prefs.ownFriendPassword())
        assertEquals("QLF1.CUSTOM", prefs.ownFriendCode())

        // 新三表初始为空
        assertTrue(runBlocking { db.messageDao().getLatest("f1", 10) }.isEmpty())
        assertTrue(runBlocking { db.outboxDao().getByRoom("f1") }.isEmpty())
        assertNull(runBlocking { db.draftDao().get("f1") })
        assertNull(runBlocking { db.readMarkerDao().get("f1") })

        // 旧键保留不删
        assertEquals(raw, legacy.getString("state", null))
        // 旧明文敏感键不留在 qingliao_app
        val all = appPrefs().all
        for ((k, v) in all) {
            if (v is String) {
                assertFalse("key $k leaked plaintext secret", v == "fpw" || v == "rpw" || v == "ownpw" || v == "QLF1.CUSTOM")
            }
        }
        assertEquals("v1:", appPrefs().getString(AppPreferences.KEY_OWN_FRIEND_PASSWORD_ENC, "")!!.take(3))
        assertEquals("v1:", appPrefs().getString(AppPreferences.KEY_OWN_FRIEND_CODE_ENC, "")!!.take(3))
    }

    private fun ConversationEntity.addedAt(): Long = runBlocking {
        db.friendDao().getById(roomId)?.addedAt ?: -1L
    }

    @Test
    fun dedupe_friendWinsOverRoom_andSkipsLobbyAndInvalid() = runBlocking {
        val state = JSONObject()
            .put(
                "friends",
                JSONArray()
                    .put(JSONObject().put("roomId", "dup").put("name", "F1").put("note", "first"))
                    .put(JSONObject().put("roomId", "dup").put("name", "F2").put("note", "second"))
                    .put(JSONObject().put("roomId", "lobby").put("name", "FakeLobby"))
                    .put(JSONObject().put("roomId", "").put("name", "Empty"))
            )
            .put(
                "rooms",
                JSONArray()
                    .put(JSONObject().put("roomId", "dup").put("name", "RoomDup"))
                    .put(JSONObject().put("roomId", "r1").put("name", "R1"))
                    .put(JSONObject().put("roomId", "r1").put("name", "R1-dup"))
                    .put(JSONObject().put("roomId", "lobby").put("name", "RoomLobby"))
                    .put(JSONObject().put("roomId", "").put("name", "Empty"))
            )
        seedLegacy(state.toString())
        val result = migrator().migrate()
        assertEquals(LegacyMigrationState.DONE, result.state)
        assertEquals(7, result.skippedRecords)

        val all = runBlocking { db.conversationDao().getActiveBlocking() }
        assertEquals(setOf("lobby", "dup", "r1"), all.map { it.roomId }.toSet())
        val dup = conv("dup")!!
        assertEquals("friend", dup.kind)
        assertEquals("first", dup.name)
        val friends = runBlocking { db.friendDao().getAllBlocking() }
        assertEquals(listOf("dup"), friends.map { it.roomId })
        assertEquals("F1", friends[0].name)
    }

    @Test
    fun typeTolerance_defaultsAndClamps() = runBlocking {
        val weird = JSONObject()
            .put("roomId", "weird")
            .put("name", 123).put("note", JSONObject.NULL).put("password", 456)
            .put("lastAt", " 42 ").put("lastText", 789).put("unread", "7")
            .put("pinned", "TRUE").put("muted", 1).put("archived", "0")
            .put("addedAt", "not-a-number")
        val state = JSONObject()
            .put("profile", JSONObject().put("nickname", 123).put("identity", JSONObject.NULL))
            .put("themeMode", 99)
            .put("lobbyAt", -50)
            .put("friends", JSONArray().put(weird))
            .put("rooms", JSONArray().put(JSONObject().put("roomId", "badnum").put("name", "Bad").put("unread", "x").put("lastAt", "NaN")))
        seedLegacy(state.toString())
        val before = System.currentTimeMillis()
        val result = migrator().migrate()
        assertEquals(LegacyMigrationState.DONE, result.state)

        assertEquals("", prefs.nickname())
        assertEquals("", prefs.identity())
        assertEquals(2, prefs.themeMode())
        assertEquals(0L, conv("lobby")!!.lastMessageAt)

        val w = conv("weird")!!
        assertEquals("weird", w.name)
        assertEquals(42L, w.lastMessageAt)
        assertEquals("", w.preview)
        assertEquals(7, w.unreadCount)
        assertTrue(w.pinned)
        assertTrue(w.muted)
        assertFalse(w.archived)
        assertTrue(friend("weird")!!.addedAt >= before)
        assertTrue(w.passwordCipher.isEmpty())

        val b = conv("badnum")!!
        assertEquals(0, b.unreadCount)
        assertEquals(0L, b.lastMessageAt)
    }

    @Test
    fun repairFriendRooms_choosesMostFrequentDuplicateAndRewritesOwnCode() = runBlocking {
        val state = JSONObject()
            .put(
                "rooms",
                JSONArray()
                    .put(JSONObject().put("roomId", "a").put("name", "Me 的好友房").put("password", "p1"))
                    .put(JSONObject().put("roomId", "b").put("name", "Other 的好友房").put("password", "p2"))
                    .put(JSONObject().put("roomId", "c").put("name", "Me 的好友房").put("password", "p3"))
            )
        val raw = state.toString()
        seedLegacy(raw)
        val result = migrator().migrate()
        assertEquals(LegacyMigrationState.DONE, result.state)

        assertEquals("c", prefs.ownFriendRoomId())
        assertEquals("Me 的好友房", prefs.ownFriendName())
        assertEquals("p3", prefs.ownFriendPassword())
        assertEquals(com.lyrnox.qingliao.FriendCode.encode("c", "Me 的好友房", "p3"), prefs.ownFriendCode())
        assertNull(conv("a"))
        assertNotNull(conv("c"))
        assertNotNull(conv("b"))
        assertEquals(raw, legacy.getString("state", null))
    }

    @Test
    fun corruptJson_goesDegraded_storesEncryptedBackup_andKeepsOldKey() = runBlocking {
        val raw = "{not valid json"
        seedLegacy(raw)
        val result = migrator().migrate()
        assertEquals(LegacyMigrationState.DEGRADED, result.state)
        assertEquals("parse", result.errorType)
        assertTrue(result.ready)
        assertEquals(LegacyMigrationState.DEGRADED, prefs.migrationState())
        assertEquals(raw, prefs.legacyBackupRaw())
        val stored = appPrefs().getString(AppPreferences.KEY_LEGACY_BACKUP_RAW_ENC, "")!!
        assertTrue(stored.startsWith("v1:"))
        assertFalse(stored.contains("not valid json"))
        assertNotNull(conv("lobby"))
        assertEquals(1, runBlocking { db.conversationDao().getAllNonLobbyBlocking() }.size + 1)
        assertEquals(raw, legacy.getString("state", null))

        // 再次 migrate() 不自动重试
        val second = migrator().migrate()
        assertEquals(LegacyMigrationState.DEGRADED, second.state)
        assertEquals(LegacyMigrationState.DEGRADED, prefs.migrationState())
    }

    @Test
    fun failedMigration_thenRetry_isIdempotentAndPreservesNewData() = runBlocking {
        val state = JSONObject()
            .put("profile", JSONObject().put("nickname", "旧昵称").put("identity", "sid-old"))
            .put("themeMode", 2)
            .put(
                "friends",
                JSONArray().put(JSONObject().put("roomId", "f1").put("name", "旧好友").put("password", "pw"))
            )
        seedLegacy(state.toString())
        cipher.failEncrypt = true
        val failed = migrator().migrate()
        assertEquals(LegacyMigrationState.FAILED, failed.state)
        assertEquals(LegacyMigrationState.FAILED, prefs.migrationState())
        assertNull(conv("f1"))
        assertNotNull(legacy.getString("state", null))

        // 模拟用户在失败后产生了新数据
        db.conversationDao().upsert(
            ConversationEntity(
                roomId = "newroom", name = "新房间", kind = "room", preview = "", lastMessageAt = 0L,
                lastMessageId = "", unreadCount = 0, passwordCipher = "", pinned = false, muted = false,
                archived = false, updatedAt = 1L,
            )
        )
        db.friendDao().upsert(
            FriendEntity(roomId = "newfriend", name = "新好友", note = "", addedAt = 1L, passwordCipher = "")
        )
        prefs.setNickname("新昵称")
        prefs.setThemeMode(1)

        cipher.reset()
        val retried = migrator().retry()
        assertEquals(LegacyMigrationState.DONE, retried.state)
        assertEquals(LegacyMigrationState.DONE, prefs.migrationState())
        // 新数据保留
        assertNotNull(conv("newroom"))
        assertNotNull(friend("newfriend"))
        // 旧数据补齐
        assertNotNull(conv("f1"))
        assertEquals("新昵称", prefs.nickname())
        assertEquals(1, prefs.themeMode())
        assertEquals("sid-old", prefs.identity())

        // DONE 后再次 migrate() 幂等：不覆盖后来修改的数据
        db.conversationDao().upsert(conv("f1")!!.copy(name = "已改名"))
        db.conversationDao().upsert(conv("newroom")!!.copy(name = "新房间2"))
        val again = migrator().migrate()
        assertEquals(LegacyMigrationState.DONE, again.state)
        assertEquals("已改名", conv("f1")!!.name)
        assertEquals("新房间2", conv("newroom")!!.name)
        assertEquals("新昵称", prefs.nickname())
    }

    @Test
    fun retry_afterDegraded_mergesAndKeepsNewData() = runBlocking {
        seedLegacy("{bad")
        assertEquals(LegacyMigrationState.DEGRADED, migrator().migrate().state)
        // 用户 DEGRADED 后产生新数据
        db.conversationDao().upsert(
            ConversationEntity(
                roomId = "newroom", name = "新房间", kind = "room", preview = "", lastMessageAt = 0L,
                lastMessageId = "", unreadCount = 0, passwordCipher = "", pinned = false, muted = false,
                archived = false, updatedAt = 1L,
            )
        )
        prefs.setNickname("用户新昵称")
        // 用旧键中修复后的 JSON 重试（备份仍是坏串时 migrator 会优先用备份；这里清掉备份模拟用户重试场景）
        prefs.clearLegacyBackupRaw()
        seedLegacy(JSONObject().put("profile", JSONObject().put("nickname", "迁移昵称"))
            .put("friends", JSONArray().put(JSONObject().put("roomId", "f9").put("name", "F9"))).toString())
        val retried = migrator().retry()
        assertEquals(LegacyMigrationState.DONE, retried.state)
        assertNotNull(conv("newroom"))
        assertNotNull(conv("f9"))
        assertEquals("用户新昵称", prefs.nickname())
        assertNull(prefs.legacyBackupRaw())
    }
}
