package com.lyrnox.qingliao.core.storage

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.room.withTransaction
import com.lyrnox.qingliao.FriendCode
import com.lyrnox.qingliao.core.storage.entity.ConversationEntity
import com.lyrnox.qingliao.core.storage.entity.FriendEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * 1.3.3 `qingliao_conversations.state` → Room v1 + `qingliao_app`。
 *
 * 保证：
 * - 先完成 Room 事务，再写 `legacy_migration_state=DONE`；
 * - 旧 JSON 键保留不删；解析失败写 `legacy_backup_raw` 并置 DEGRADED；
 * - 重试只做幂等 upsert 合并，不清空 DEGRADED/FAILED 之后产生的新数据；
 * - 日志只记录异常类型，不打印昵称、房号、口令、好友码、消息或 cookie。
 */
class LegacyPrefsMigrator(
    private val db: AppDatabase,
    private val prefs: AppPreferences,
    private val legacyPrefs: SharedPreferences,
) {
    constructor(context: Context, db: AppDatabase, prefs: AppPreferences) : this(
        db,
        prefs,
        context.applicationContext.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE),
    )

    companion object {
        const val LEGACY_PREFS = "qingliao_conversations"
        const val KEY_STATE = "state"
        const val LOBBY_ID = "lobby"
        const val LOBBY_NAME = "公共大厅"
        const val LOBBY_PREVIEW = "公开大厅 · 所有在线的人"
        const val MAX_UNREAD = 9999
        private const val FRIEND_ROOM_SUFFIX = "的好友房"
        private const val TAG = "LegacyMigration"

        /** 进程级单飞，Store 兼容门面与 AppContainer 共用同一把锁。 */
        private val MIGRATION_MUTEX = Mutex()

        fun create(context: Context, db: AppDatabase, prefs: AppPreferences): LegacyPrefsMigrator {
            val legacy = context.applicationContext
                .getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
            return LegacyPrefsMigrator(db, prefs, legacy)
        }
    }

    private data class LegacyPlan(
        val lobby: ConversationEntity,
        val conversations: List<ConversationEntity>,
        val friends: List<FriendEntity>,
        val nickname: String,
        val identity: String,
        val themeMode: Int,
        val ownRoomId: String,
        val ownName: String,
        val ownPassword: String,
        val ownCode: String,
        val skipped: Int,
    )

    suspend fun migrate(): LegacyMigrationResult =
        MIGRATION_MUTEX.withLock { withContext(Dispatchers.IO) { runMigration(force = false) } }

    /** 启动错误页“重试迁移”：仅对非 DONE 状态有效，幂等合并，不删除已有新数据。 */
    suspend fun retry(): LegacyMigrationResult =
        MIGRATION_MUTEX.withLock { withContext(Dispatchers.IO) { runMigration(force = true) } }

    private suspend fun runMigration(force: Boolean): LegacyMigrationResult {
        val current = prefs.migrationState()
        if (current == LegacyMigrationState.DONE) {
            return LegacyMigrationResult(LegacyMigrationState.DONE)
        }
        if (!force) {
            if (current == LegacyMigrationState.DEGRADED) {
                return LegacyMigrationResult(LegacyMigrationState.DEGRADED)
            }
        }

        val legacyRaw = try {
            legacyPrefs.getString(KEY_STATE, "") ?: ""
        } catch (_: Exception) {
            ""
        }
        // DEGRADED/FAILED 重试优先从加密备份重新解析；备份缺失或解密失败时回退旧键。
        val backupRaw = if (current == LegacyMigrationState.DEGRADED || current == LegacyMigrationState.FAILED) {
            try {
                prefs.legacyBackupRaw()
            } catch (_: Exception) {
                null
            }
        } else {
            null
        }
        val raw = if (!backupRaw.isNullOrEmpty()) backupRaw else legacyRaw

        if (raw.isEmpty()) {
            return try {
                val now = System.currentTimeMillis()
                db.withTransaction {
                    if (db.conversationDao().getById(LOBBY_ID) == null) {
                        db.conversationDao().upsert(defaultLobby(now))
                    }
                }
                prefs.setLegacyMigrationState(LegacyMigrationState.DONE)
                prefs.clearLegacyBackupRaw()
                LegacyMigrationResult(LegacyMigrationState.DONE)
            } catch (e: Exception) {
                markFailed(e)
                LegacyMigrationResult(LegacyMigrationState.FAILED, errorType = e.javaClass.simpleName)
            }
        }

        val plan = try {
            parseLegacy(raw, System.currentTimeMillis())
        } catch (e: JSONException) {
            null
        } catch (e: Exception) {
            markFailed(e)
            return LegacyMigrationResult(LegacyMigrationState.FAILED, errorType = e.javaClass.simpleName)
        }

        if (plan == null) {
            return try {
                prefs.setLegacyBackupRaw(raw)
                val now = System.currentTimeMillis()
                db.withTransaction {
                    if (db.conversationDao().getById(LOBBY_ID) == null) {
                        db.conversationDao().upsert(defaultLobby(now))
                    }
                }
                prefs.setLegacyMigrationState(LegacyMigrationState.DEGRADED)
                LegacyMigrationResult(LegacyMigrationState.DEGRADED, errorType = "parse")
            } catch (e: Exception) {
                markFailed(e)
                LegacyMigrationResult(LegacyMigrationState.FAILED, errorType = e.javaClass.simpleName)
            }
        }

        return try {
            // 先完成 Room 事务（幂等合并），再写 AppPreferences，最后才写 DONE。
            db.withTransaction {
                val cDao = db.conversationDao()
                val fDao = db.friendDao()
                // 仅 INSERT OR IGNORE：lobby 与旧记录已存在时一律保留现有行。
                if (cDao.getById(LOBBY_ID) == null) cDao.upsert(plan.lobby)
                for (c in plan.conversations) {
                    // 已存在（例如 DEGRADED 后用户新产生）时保留现有行，不覆盖、不清空。
                    if (cDao.getById(c.roomId) == null) cDao.upsert(c)
                }
                for (f in plan.friends) {
                    if (fDao.getById(f.roomId) == null) fDao.upsert(f)
                }
            }
            prefs.mergeLegacyIfAbsent(
                nickname = plan.nickname,
                identity = plan.identity,
                themeMode = plan.themeMode,
                ownRoomId = plan.ownRoomId,
                ownName = plan.ownName,
                ownPassword = plan.ownPassword,
                ownCode = plan.ownCode,
            )
            prefs.setLegacyMigrationState(LegacyMigrationState.DONE)
            prefs.clearLegacyBackupRaw()
            LegacyMigrationResult(LegacyMigrationState.DONE, skippedRecords = plan.skipped)
        } catch (e: Exception) {
            markFailed(e)
            LegacyMigrationResult(LegacyMigrationState.FAILED, errorType = e.javaClass.simpleName)
        }
    }

    private fun markFailed(e: Exception) {
        try {
            prefs.setLegacyMigrationState(LegacyMigrationState.FAILED)
        } catch (_: Exception) {
        }
        Log.w(TAG, "legacy migration failed: ${e.javaClass.simpleName}")
    }

    private fun defaultLobby(now: Long) = ConversationEntity(
        roomId = LOBBY_ID,
        name = LOBBY_NAME,
        kind = "lobby",
        preview = LOBBY_PREVIEW,
        lastMessageAt = 0L,
        lastMessageId = "",
        unreadCount = 0,
        passwordCipher = "",
        pinned = false,
        muted = false,
        archived = false,
        updatedAt = now,
    )

    private fun parseLegacy(raw: String, now: Long): LegacyPlan {
        val root = JSONObject(raw)
        val profile = root.optJSONObject("profile") ?: JSONObject()
        var skipped = 0

        val friends = JSONArray()
        val rawFriends = root.optJSONArray("friends")
        if (rawFriends != null) {
            for (i in 0 until rawFriends.length()) {
                val o = rawFriends.optJSONObject(i)
                if (o == null) skipped++ else friends.put(o)
            }
        }
        val rooms = JSONArray()
        val rawRooms = root.optJSONArray("rooms")
        if (rawRooms != null) {
            for (i in 0 until rawRooms.length()) {
                val o = rawRooms.optJSONObject(i)
                if (o == null) skipped++ else rooms.put(o)
            }
        }

        // ---- 旧好友房修复（与 1.3.3 Store.repairLegacyFriendRooms 等价，仅作用于内存副本） ----
        var ownRoomId = str(root, "ownFriendRoomId")
        var ownName = str(root, "ownFriendName")
        var ownPassword = str(root, "ownFriendPassword")
        var ownCode = str(root, "ownFriendCode")
        if (rooms.length() > 0) {
            var chosen: JSONObject? = if (ownRoomId.isNotEmpty()) find(rooms, ownRoomId) else null
            if (chosen == null) {
                val candidates = ArrayList<JSONObject>()
                val nameCounts = HashMap<String, Int>()
                for (i in 0 until rooms.length()) {
                    val o = rooms.optJSONObject(i) ?: continue
                    if (str(o, "roomId").isEmpty()) continue
                    val roomName = str(o, "name")
                    if (!roomName.endsWith(FRIEND_ROOM_SUFFIX) || str(o, "password").isEmpty()) continue
                    candidates.add(o)
                    nameCounts[roomName] = (nameCounts[roomName] ?: 0) + 1
                }
                if (candidates.isNotEmpty()) {
                    val hasDuplicate = candidates.any { (nameCounts[str(it, "name")] ?: 0) > 1 }
                    if (hasDuplicate) {
                        var bestCount = 0
                        for (o in candidates) {
                            val c = nameCounts[str(o, "name")] ?: 0
                            if (c >= bestCount) {
                                bestCount = c
                                chosen = o
                            }
                        }
                    } else {
                        chosen = candidates.last()
                    }
                }
            }
            val selected = chosen
            if (selected != null) {
                val id = str(selected, "roomId")
                if (id.isNotEmpty()) {
                    val chosenName = str(selected, "name")
                    val chosenPwd = str(selected, "password")
                    if (ownCode.isEmpty()) {
                        ownRoomId = id
                        ownName = chosenName
                        ownPassword = chosenPwd
                        ownCode = FriendCode.encode(id, chosenName, chosenPwd)
                    }
                    val isFriendRoomName = chosenName.endsWith(FRIEND_ROOM_SUFFIX) &&
                        chosenName.length > FRIEND_ROOM_SUFFIX.length
                    for (i in rooms.length() - 1 downTo 0) {
                        val o = rooms.optJSONObject(i) ?: continue
                        if (o === selected) continue
                        val sameId = str(o, "roomId") == id
                        val sameFriendRoomName = isFriendRoomName && str(o, "name") == chosenName
                        if (sameId || sameFriendRoomName) rooms.remove(i)
                    }
                }
            }
        }

        // ---- 构建 Room 实体 ----
        val conversations = ArrayList<ConversationEntity>()
        val friendEntities = ArrayList<FriendEntity>()
        val seen = HashSet<String>()

        for (i in 0 until friends.length()) {
            val o = friends.optJSONObject(i) ?: continue
            val id = str(o, "roomId")
            if (id.isEmpty() || id == LOBBY_ID || !seen.add(id)) {
                skipped++
                continue
            }
            val name = str(o, "name")
            val note = str(o, "note")
            val display = note.ifBlank { name }.ifBlank { id }
            val addedAt = numOrNull(o, "addedAt") ?: now
            val passwordCipher = encryptPassword(str(o, "password"))
            friendEntities.add(
                FriendEntity(
                    roomId = id,
                    name = name,
                    note = note,
                    addedAt = addedAt,
                    passwordCipher = passwordCipher,
                ),
            )
            conversations.add(
                ConversationEntity(
                    roomId = id,
                    name = display,
                    kind = "friend",
                    preview = str(o, "lastText"),
                    lastMessageAt = num(o, "lastAt"),
                    lastMessageId = str(o, "lastMessageId"),
                    unreadCount = unreadOf(o),
                    passwordCipher = passwordCipher,
                    pinned = bool(o, "pinned"),
                    muted = bool(o, "muted"),
                    archived = bool(o, "archived"),
                    updatedAt = now,
                ),
            )
        }

        for (i in 0 until rooms.length()) {
            val o = rooms.optJSONObject(i) ?: continue
            val id = str(o, "roomId")
            if (id.isEmpty() || id == LOBBY_ID || !seen.add(id)) {
                skipped++
                continue
            }
            conversations.add(
                ConversationEntity(
                    roomId = id,
                    name = str(o, "name").ifBlank { id },
                    kind = "room",
                    preview = str(o, "lastText"),
                    lastMessageAt = num(o, "lastAt"),
                    lastMessageId = str(o, "lastMessageId"),
                    unreadCount = unreadOf(o),
                    passwordCipher = encryptPassword(str(o, "password")),
                    pinned = bool(o, "pinned"),
                    muted = bool(o, "muted"),
                    archived = bool(o, "archived"),
                    updatedAt = now,
                ),
            )
        }

        val lobbyAtRaw = num(root, "lobbyAt")
        val lobbyAt = if (lobbyAtRaw < 0L) 0L else lobbyAtRaw
        val lobby = ConversationEntity(
            roomId = LOBBY_ID,
            name = LOBBY_NAME,
            kind = "lobby",
            preview = str(root, "lobbyPreview").ifEmpty { LOBBY_PREVIEW },
            lastMessageAt = lobbyAt,
            lastMessageId = str(root, "lobbyLastMessageId"),
            unreadCount = 0,
            passwordCipher = "",
            pinned = false,
            muted = false,
            archived = false,
            updatedAt = now,
        )

        return LegacyPlan(
            lobby = lobby,
            conversations = conversations,
            friends = friendEntities,
            nickname = str(profile, "nickname"),
            identity = str(profile, "identity"),
            themeMode = num(root, "themeMode").coerceIn(0L, 2L).toInt(),
            ownRoomId = ownRoomId,
            ownName = ownName,
            ownPassword = ownPassword,
            ownCode = ownCode,
            skipped = skipped,
        )
    }

    /** 空口令存空串；非空口令必须由 CredentialCipher 加密，失败则向上抛出使迁移 FAILED。 */
    private fun encryptPassword(plain: String): String {
        if (plain.isEmpty()) return ""
        return prefs.cipher.encrypt(plain)
    }

    private fun find(arr: JSONArray, roomId: String): JSONObject? {
        if (roomId.isEmpty()) return null
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (str(o, "roomId") == roomId) return o
        }
        return null
    }

    private fun str(o: JSONObject?, key: String): String {
        val v = o?.opt(key) ?: return ""
        return if (v is String) v else ""
    }

    private fun num(o: JSONObject?, key: String): Long {
        val v = o?.opt(key) ?: return 0L
        return when (v) {
            is Number -> {
                val d = v.toDouble()
                if (d.isNaN() || d.isInfinite()) 0L else v.toLong()
            }
            is String -> v.trim().toLongOrNull() ?: 0L
            else -> 0L
        }
    }

    private fun numOrNull(o: JSONObject?, key: String): Long? {
        val v = o?.opt(key) ?: return null
        return when (v) {
            is Number -> {
                val d = v.toDouble()
                if (d.isNaN() || d.isInfinite()) null else v.toLong()
            }
            is String -> v.trim().toLongOrNull()
            else -> null
        }
    }

    private fun bool(o: JSONObject?, key: String): Boolean {
        val v = o?.opt(key) ?: return false
        return when (v) {
            is Boolean -> v
            is Number -> {
                val d = v.toDouble()
                !d.isNaN() && d != 0.0
            }
            is String -> v.trim().equals("true", true) || v.trim() == "1"
            else -> false
        }
    }

    private fun unreadOf(o: JSONObject?): Int {
        val v = num(o, "unread")
        if (v <= 0L) return 0
        return if (v >= MAX_UNREAD) MAX_UNREAD else v.toInt()
    }
}
