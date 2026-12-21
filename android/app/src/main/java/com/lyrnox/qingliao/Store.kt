package com.lyrnox.qingliao

import android.content.Context
import android.util.Base64
import androidx.room.withTransaction
import com.lyrnox.qingliao.core.storage.AppDatabase
import com.lyrnox.qingliao.core.storage.AppPreferences
import com.lyrnox.qingliao.core.storage.entity.ConversationEntity
import com.lyrnox.qingliao.core.storage.entity.FriendEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject

/**
 * 兼容 1.x 的同步门面：数据实际落在 Room v1（`qingliao.db`）与 `qingliao_app`。
 *
 * - 旧方法签名与语义保留；所有 Room/Keystore 访问都切到 IO 线程执行，避免主线程查询异常。
 * - 迁移由 `AppContainer.start()` / `LegacyPrefsMigrator` / `StorageGate` 负责；
 *   本门面不自行触发迁移、不做旧 JSON 双源回退（FAILED 时由 StorageGate 阻断入口并可 retry）。
 * - 口令经 `CredentialCipher` 加密存储；读取时解密失败按空口令处理。
 * - 删除会话只删会话行，不删好友；删除好友才同时删除好友行与会话行。
 */
class Store(context: Context) {
    private val appContext = context.applicationContext
    private val db = AppDatabase.getInstance(appContext)
    private val prefs = AppPreferences(appContext)
    private val conversations = db.conversationDao()
    private val friendsDao = db.friendDao()

    companion object {
        const val LOBBY_ID = "lobby"
        const val LOBBY_NAME = "公共大厅"
        const val LOBBY_PREVIEW = "公开大厅 · 所有在线的人"
        const val MAX_UNREAD = 9999
        private const val FRIEND_ROOM_SUFFIX = "的好友房"

        private val CHAT_ORDER: Comparator<Conversation> =
            compareBy<Conversation> { if (it.kind == "lobby") 0 else 1 }
                .thenBy { if (it.pinned) 0 else 1 }
                .thenByDescending { it.time }
                .thenBy { it.name }
                .thenBy { it.roomId }
    }

    private fun <T> io(block: () -> T): T = runBlocking(Dispatchers.IO) { block() }

    private fun <T> tx(block: suspend () -> T): T = runBlocking(Dispatchers.IO) {
        db.withTransaction { block() }
    }

    private fun toLegacy(e: ConversationEntity): Conversation = Conversation(
        roomId = e.roomId,
        name = e.name,
        kind = e.kind,
        preview = e.preview,
        time = e.lastMessageAt,
        unread = e.unreadCount.coerceIn(0, MAX_UNREAD),
        password = decryptPassword(e.passwordCipher),
        pinned = e.pinned,
        muted = e.muted,
        archived = e.archived,
        lastMessageId = e.lastMessageId,
    )

    private fun encryptPassword(plain: String): String {
        if (plain.isEmpty()) return ""
        return try {
            prefs.cipher.encrypt(plain)
        } catch (_: Exception) {
            ""
        }
    }

    private fun decryptPassword(cipherText: String): String {
        if (cipherText.isEmpty()) return ""
        return try {
            prefs.cipher.decrypt(cipherText) ?: ""
        } catch (_: Exception) {
            ""
        }
    }

    private fun friendDisplayName(f: FriendEntity): String =
        f.note.ifBlank { f.name }.ifBlank { f.roomId }

    @Synchronized fun nickname(): String = prefs.nickname()

    @Synchronized fun themeMode(): Int = prefs.themeMode()

    @Synchronized fun setThemeMode(v: Int) {
        io { prefs.setThemeMode(v) }
    }

    @Synchronized fun identity(): String = prefs.identity()

    @Synchronized fun setNickname(v: String) {
        io { prefs.setNickname(v) }
    }

    /** 兼容旧调用：清空 identity 即视为主动退出，同时置 explicit_sign_out=true。 */
    @Synchronized fun setIdentity(v: String) {
        io {
            if (v.isEmpty()) {
                prefs.signOut()
            } else {
                prefs.setIdentity(v)
                prefs.markSignedIn()
            }
        }
    }

    @Synchronized fun chats(archived: Boolean = false): List<Conversation> = io {
        val rows = if (archived) conversations.getArchivedBlocking() else conversations.getActiveBlocking()
        rows.map(::toLegacy)
    }

    /** 联系人列表：包含已归档好友（归档只影响会话列表）。 */
    @Synchronized fun friends(): List<Conversation> = io {
        val out = ArrayList<Conversation>()
        for (f in friendsDao.getAllBlocking()) {
            val c = conversations.getByIdBlocking(f.roomId)
            val display = friendDisplayName(f)
            if (c != null) {
                out.add(toLegacy(c).copy(kind = "friend", name = display))
            } else {
                out.add(
                    Conversation(
                        roomId = f.roomId,
                        name = display,
                        kind = "friend",
                        preview = "",
                        time = 0L,
                        unread = 0,
                        password = decryptPassword(f.passwordCipher),
                        pinned = false,
                        muted = false,
                        archived = false,
                        lastMessageId = "",
                    ),
                )
            }
        }
        out.sortWith(CHAT_ORDER)
        out
    }

    @Synchronized fun friendCount(): Int = io { friendsDao.getAllBlocking().size }

    @Synchronized fun archived(): List<Conversation> = chats(true)
    @Synchronized fun archivedChats(): List<Conversation> = chats(true)
    @Synchronized fun archivedCount(): Int = chats(true).size

    @Synchronized fun addFriend(roomId: String, name: String, password: String) {
        if (roomId.isEmpty() || roomId == LOBBY_ID) return
        tx {
            val now = System.currentTimeMillis()
            val passwordCipher = encryptPassword(password)
            val existingFriend = friendsDao.getById(roomId)
            val friend = existingFriend?.copy(name = name, passwordCipher = passwordCipher)
                ?: FriendEntity(roomId, name, "", now, passwordCipher)
            friendsDao.upsert(friend)
            val existingConv = conversations.getById(roomId)
            val display = friendDisplayName(friend)
            val base = existingConv ?: ConversationEntity(
                roomId = roomId,
                name = display,
                kind = "friend",
                preview = "",
                lastMessageAt = now,
                lastMessageId = "",
                unreadCount = 0,
                passwordCipher = passwordCipher,
                pinned = false,
                muted = false,
                archived = false,
                updatedAt = now,
            )
            conversations.upsert(base.copy(name = display, kind = "friend", passwordCipher = passwordCipher, updatedAt = now))
        }
    }

    @Synchronized fun friendNote(roomId: String): String {
        if (roomId.isEmpty() || roomId == LOBBY_ID) return ""
        return io { friendsDao.getByIdBlocking(roomId)?.note ?: "" }
    }

    @Synchronized fun setFriendNote(roomId: String, note: String) {
        if (roomId.isEmpty() || roomId == LOBBY_ID) return
        tx {
            val f = friendsDao.getById(roomId) ?: return@tx
            if (f.note != note) friendsDao.upsert(f.copy(note = note))
            val display = friendDisplayName(f.copy(note = note))
            val now = System.currentTimeMillis()
            val c = conversations.getById(roomId)
            if (c != null) {
                if (c.name != display || c.kind != "friend") {
                    conversations.upsert(c.copy(name = display, kind = "friend", updatedAt = now))
                }
            } else {
                conversations.upsert(
                    ConversationEntity(
                        roomId = roomId,
                        name = display,
                        kind = "friend",
                        preview = "",
                        lastMessageAt = f.addedAt,
                        lastMessageId = "",
                        unreadCount = 0,
                        passwordCipher = f.passwordCipher,
                        pinned = false,
                        muted = false,
                        archived = false,
                        updatedAt = now,
                    ),
                )
            }
        }
    }

    /** 删除好友：同时删除好友行与对应会话行（不调用服务端）。 */
    @Synchronized fun removeFriend(roomId: String) {
        if (roomId.isEmpty() || roomId == LOBBY_ID) return
        tx {
            friendsDao.delete(roomId)
            conversations.delete(roomId)
        }
    }

    @Synchronized fun touchRoom(roomId: String, name: String, password: String) {
        if (roomId.isEmpty() || roomId == LOBBY_ID) return
        tx {
            val now = System.currentTimeMillis()
            val passwordCipher = encryptPassword(password)
            val f = friendsDao.getById(roomId)
            if (f != null) {
                if (f.name != name || f.passwordCipher != passwordCipher) {
                    friendsDao.upsert(f.copy(name = name, passwordCipher = passwordCipher))
                }
                val display = friendDisplayName(f.copy(name = name))
                val c = conversations.getById(roomId)
                val base = c ?: ConversationEntity(
                    roomId = roomId,
                    name = display,
                    kind = "friend",
                    preview = "",
                    lastMessageAt = 0L,
                    lastMessageId = "",
                    unreadCount = 0,
                    passwordCipher = passwordCipher,
                    pinned = false,
                    muted = false,
                    archived = false,
                    updatedAt = now,
                )
                if (base.name != display || base.kind != "friend" || base.passwordCipher != passwordCipher) {
                    conversations.upsert(base.copy(name = display, kind = "friend", passwordCipher = passwordCipher, updatedAt = now))
                }
            } else {
                val c = conversations.getById(roomId)
                if (c != null) {
                    if (c.name != name || c.passwordCipher != passwordCipher) {
                        conversations.upsert(c.copy(name = name, passwordCipher = passwordCipher, updatedAt = now))
                    }
                } else {
                    conversations.upsert(
                        ConversationEntity(
                            roomId = roomId,
                            name = name,
                            kind = "room",
                            preview = "",
                            lastMessageAt = 0L,
                            lastMessageId = "",
                            unreadCount = 0,
                            passwordCipher = passwordCipher,
                            pinned = false,
                            muted = false,
                            archived = false,
                            updatedAt = now,
                        ),
                    )
                }
            }
        }
    }

    /** 实时消息：按 messageId 去重，旧消息不覆盖。 */
    @Synchronized fun noteMessage(roomId: String, preview: String, at: Long, incoming: Boolean, messageId: String) {
        applyMessage(roomId, preview, at, incoming, messageId)
    }

    /** 历史消息：只回填预览/时间，不加未读。 */
    @Synchronized fun updatePreview(roomId: String, preview: String, at: Long, messageId: String) {
        applyMessage(roomId, preview, at, false, messageId)
    }

    private fun applyMessage(roomId: String, preview: String, at: Long, incoming: Boolean, messageId: String) {
        if (roomId.isEmpty()) return
        tx {
            val now = System.currentTimeMillis()
            if (roomId == LOBBY_ID) {
                val c = conversations.getById(LOBBY_ID) ?: ConversationEntity(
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
                if (messageId.isNotEmpty() && messageId == c.lastMessageId) return@tx
                if (at < c.lastMessageAt) return@tx
                conversations.upsert(
                    c.copy(
                        preview = preview,
                        lastMessageAt = at,
                        lastMessageId = if (messageId.isNotEmpty()) messageId else c.lastMessageId,
                        unreadCount = 0,
                        updatedAt = now,
                    ),
                )
                return@tx
            }
            val c = conversations.getById(roomId)
            if (c == null) {
                conversations.upsert(
                    ConversationEntity(
                        roomId = roomId,
                        name = roomId,
                        kind = "room",
                        preview = preview,
                        lastMessageAt = at,
                        lastMessageId = if (messageId.isNotEmpty()) messageId else "",
                        unreadCount = if (incoming) 1 else 0,
                        passwordCipher = "",
                        pinned = false,
                        muted = false,
                        archived = false,
                        updatedAt = now,
                    ),
                )
                return@tx
            }
            if (messageId.isNotEmpty() && messageId == c.lastMessageId) return@tx
            if (at < c.lastMessageAt) return@tx
            val cur = c.unreadCount.coerceIn(0, MAX_UNREAD)
            val unread = if (incoming) (if (cur >= MAX_UNREAD) MAX_UNREAD else cur + 1) else cur
            conversations.upsert(
                c.copy(
                    preview = preview,
                    lastMessageAt = at,
                    lastMessageId = if (messageId.isNotEmpty()) messageId else c.lastMessageId,
                    unreadCount = unread,
                    updatedAt = now,
                ),
            )
        }
    }

    @Synchronized fun markRead(roomId: String) {
        if (roomId.isEmpty() || roomId == LOBBY_ID) return
        io { conversations.markReadBlocking(roomId, System.currentTimeMillis()) }
    }

    @Synchronized fun markUnread(roomId: String) {
        if (roomId.isEmpty() || roomId == LOBBY_ID) return
        io { conversations.markUnreadBlocking(roomId, System.currentTimeMillis()) }
    }

    @Synchronized fun totalUnread(): Int = io {
        val total = conversations.totalUnreadBlocking()
        when {
            total <= 0L -> 0
            total >= Int.MAX_VALUE.toLong() -> Int.MAX_VALUE
            else -> total.toInt()
        }
    }

    @Synchronized fun markAllRead() {
        io { conversations.markAllReadBlocking(System.currentTimeMillis()) }
    }

    @Synchronized fun setPinned(roomId: String, v: Boolean) = setFlag(roomId, "pinned", v)
    @Synchronized fun setMuted(roomId: String, v: Boolean) = setFlag(roomId, "muted", v)
    @Synchronized fun setArchived(roomId: String, v: Boolean) = setFlag(roomId, "archived", v)

    private fun setFlag(roomId: String, key: String, v: Boolean) {
        if (roomId.isEmpty() || roomId == LOBBY_ID) return
        val now = System.currentTimeMillis()
        io {
            when (key) {
                "pinned" -> conversations.setPinnedBlocking(roomId, v, now)
                "muted" -> conversations.setMutedBlocking(roomId, v, now)
                "archived" -> conversations.setArchivedBlocking(roomId, v, now)
            }
        }
    }

    /** 删除会话只删会话行，保留好友通讯录记录。 */
    @Synchronized fun removeConversation(roomId: String) {
        if (roomId.isEmpty() || roomId == LOBBY_ID) return
        io { conversations.deleteBlocking(roomId) }
    }

    @Synchronized fun ownFriendCode(): String = io { prefs.ownFriendCode() ?: "" }

    @Synchronized fun ownFriendRoomId(): String = prefs.ownFriendRoomId()

    @Synchronized fun ownFriendPassword(): String = io { prefs.ownFriendPassword() ?: "" }

    @Synchronized fun setOwnFriendCode(roomId: String, name: String, password: String) {
        io {
            try {
                prefs.setOwnFriend(roomId, name, password, FriendCode.encode(roomId, name, password))
            } catch (_: Exception) {
            }
        }
    }

    /** 与 1.3.3 等价的好友房重复修复；只处理 kind=room，不碰好友记录。 */
    @Synchronized fun repairLegacyFriendRooms() {
        var updateOwn: Pair<String, String>? = null
        var selectedId: String? = null
        tx {
            val rooms = conversations.getByKindBlocking("room")
            if (rooms.isEmpty()) return@tx
            val own = prefs.ownFriendRoomId()
            var chosen: ConversationEntity? = if (own.isNotEmpty()) rooms.firstOrNull { it.roomId == own } else null
            if (chosen == null) {
                val candidates = rooms.filter {
                    it.roomId.isNotEmpty() && it.name.endsWith(FRIEND_ROOM_SUFFIX) &&
                        decryptPassword(it.passwordCipher).isNotEmpty()
                }
                if (candidates.isNotEmpty()) {
                    val counts = candidates.groupingBy { it.name }.eachCount()
                    val hasDuplicate = candidates.any { (counts[it.name] ?: 0) > 1 }
                    if (hasDuplicate) {
                        var bestCount = 0
                        for (c in candidates) {
                            val cnt = counts[c.name] ?: 0
                            if (cnt >= bestCount) {
                                bestCount = cnt
                                chosen = c
                            }
                        }
                    } else {
                        chosen = candidates.last()
                    }
                }
            }
            val selected = chosen ?: return@tx
            val id = selected.roomId
            if (id.isEmpty()) return@tx
            selectedId = id
            val chosenName = selected.name
            val chosenPwd = decryptPassword(selected.passwordCipher)
            if (prefs.ownFriendCode().isNullOrEmpty()) {
                updateOwn = chosenName to chosenPwd
            }
            val isFriendRoomName = chosenName.endsWith(FRIEND_ROOM_SUFFIX) &&
                chosenName.length > FRIEND_ROOM_SUFFIX.length
            for (r in rooms) {
                if (r.roomId == id) continue
                val sameFriendRoomName = isFriendRoomName && r.name == chosenName
                if (sameFriendRoomName) conversations.delete(r.roomId)
            }
        }
        val id = selectedId
        val own = updateOwn
        if (id != null && own != null) {
            io {
                try {
                    prefs.setOwnFriend(id, own.first, own.second, FriendCode.encode(id, own.first, own.second))
                } catch (_: Exception) {
                }
            }
        }
    }
}

/** QLF1. 好友码：QLF1. + Base64URL(JSON {v,r,n,p})。 */
object FriendCode {
    private const val PREFIX = "QLF1."
    private val ROOM_ID = Regex("[A-Za-z0-9-]{1,80}")
    data class Parsed(val roomId: String, val name: String, val password: String)

    fun encode(roomId: String, name: String, password: String): String {
        val json = JSONObject().put("v", 1).put("r", roomId).put("n", name).put("p", password).toString()
        return PREFIX + Base64.encodeToString(json.toByteArray(Charsets.UTF_8), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    fun parse(text: String): Parsed {
        var from = 0
        while (true) {
            val start = text.indexOf(PREFIX, from)
            if (start < 0) break
            var end = start + PREFIX.length
            while (end < text.length) {
                val c = text[end]
                if (c.isLetterOrDigit() || c == '-' || c == '_') end++ else break
            }
            if (end > start + PREFIX.length) {
                try {
                    val raw = Base64.decode(text.substring(start + PREFIX.length, end), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
                    val p = JSONObject(String(raw, Charsets.UTF_8))
                    val v = p.opt("v")
                    val versionOk = (v is Number && v.toDouble() == 1.0) || (v is String && v.trim() == "1")
                    if (versionOk) {
                        val r = p.opt("r") as? String ?: ""
                        val n = p.opt("n") as? String ?: ""
                        val pw = p.opt("p") as? String ?: ""
                        if (ROOM_ID.matches(r) && n.isNotEmpty() && n.length <= 80 && pw.isNotEmpty() && pw.length <= 128) {
                            return Parsed(r, n, pw)
                        }
                    }
                } catch (_: Exception) {}
            }
            from = start + PREFIX.length
        }
        throw IllegalArgumentException("好友码无效")
    }
}
