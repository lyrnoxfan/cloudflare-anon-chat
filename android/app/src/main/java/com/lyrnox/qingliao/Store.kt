package com.lyrnox.qingliao

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/** 本地会话 / 好友通讯录（SharedPreferences JSON），兼容 0.5 的数据键名。 */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    companion object {
        const val LOBBY_ID = "lobby"
        const val LOBBY_NAME = "公共大厅"
        const val LOBBY_PREVIEW = "公开大厅 · 所有在线的人"
        const val MAX_UNREAD = 9999
        private const val PREFS = "qingliao_conversations"
        private const val KEY_STATE = "state"
        private const val FRIEND_ROOM_SUFFIX = "的好友房"

        private val CHAT_ORDER: Comparator<Conversation> =
            compareBy<Conversation> { if (it.kind == "lobby") 0 else 1 }
                .thenBy { if (it.pinned) 0 else 1 }
                .thenByDescending { it.time }
                .thenBy { it.name }
                .thenBy { it.roomId }
    }

    private fun read(): JSONObject {
        val raw = try { prefs.getString(KEY_STATE, "") } catch (_: Exception) { "" }
        val state = try { if (raw.isNullOrEmpty()) JSONObject() else JSONObject(raw) } catch (_: Exception) { JSONObject() }
        if (state.opt("profile") !is JSONObject) put(state, "profile", JSONObject())
        if (state.opt("friends") !is JSONArray) put(state, "friends", JSONArray())
        if (state.opt("rooms") !is JSONArray) put(state, "rooms", JSONArray())
        return state
    }

    private fun write(state: JSONObject) {
        try { prefs.edit().putString(KEY_STATE, state.toString()).apply() } catch (_: Exception) {}
    }

    /** 只接受真正的字符串；显式 null / 数字不会被 optString 变成 "null" 或数字文本。 */
    private fun str(o: JSONObject?, key: String): String {
        val v = o?.opt(key) ?: return ""
        return if (v is String) v else ""
    }

    /** 数值字段容错：支持数字与数字字符串，NaN/Infinity/非法值回落为 0。 */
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

    /** 未读统一钳制在 0..MAX_UNREAD，避免负数或 Int 溢出。 */
    private fun unreadOf(o: JSONObject?): Int {
        val v = num(o, "unread")
        if (v <= 0L) return 0
        return if (v >= MAX_UNREAD) MAX_UNREAD else v.toInt()
    }

    private fun toConversation(o: JSONObject, id: String, kind: String): Conversation {
        val rawName = str(o, "name")
        val name = if (kind == "friend") str(o, "note").ifBlank { rawName } else rawName
        return Conversation(
            roomId = id,
            name = name,
            kind = kind,
            preview = str(o, "lastText"),
            time = num(o, "lastAt"),
            unread = unreadOf(o),
            password = str(o, "password"),
            pinned = bool(o, "pinned"),
            muted = bool(o, "muted"),
            archived = bool(o, "archived"),
            lastMessageId = str(o, "lastMessageId")
        )
    }

    @Synchronized fun nickname(): String = (read().optJSONObject("profile") ?: JSONObject()).let { str(it, "nickname") }
    @Synchronized fun themeMode(): Int = num(read(), "themeMode").toInt().coerceIn(0, 2)

    @Synchronized fun setThemeMode(v: Int) {
        val s = read(); put(s, "themeMode", v.coerceIn(0, 2)); write(s)
    }

    @Synchronized fun identity(): String = (read().optJSONObject("profile") ?: JSONObject()).let { str(it, "identity") }
    @Synchronized fun setNickname(v: String) {
        val s = read(); val p = s.optJSONObject("profile") ?: JSONObject().also { put(s, "profile", it) }
        put(p, "nickname", v); write(s)
    }
    @Synchronized fun setIdentity(v: String) {
        val s = read(); val p = s.optJSONObject("profile") ?: JSONObject().also { put(s, "profile", it) }
        put(p, "identity", v); write(s)
    }

    @Synchronized fun chats(archived: Boolean = false): List<Conversation> {
        val s = read()
        val out = ArrayList<Conversation>()
        if (!archived) {
            out.add(Conversation(
                roomId = LOBBY_ID, name = LOBBY_NAME, kind = "lobby",
                preview = str(s, "lobbyPreview").ifEmpty { LOBBY_PREVIEW },
                time = num(s, "lobbyAt"), unread = 0,
                lastMessageId = str(s, "lobbyLastMessageId")
            ))
        }
        val seen = HashSet<String>()
        val friends = s.optJSONArray("friends") ?: JSONArray()
        for (i in 0 until friends.length()) {
            val o = friends.optJSONObject(i) ?: continue
            val id = str(o, "roomId")
            if (id.isEmpty() || id == LOBBY_ID || !seen.add(id)) continue
            if (bool(o, "archived") != archived) continue
            out.add(toConversation(o, id, "friend"))
        }
        val rooms = s.optJSONArray("rooms") ?: JSONArray()
        for (i in 0 until rooms.length()) {
            val o = rooms.optJSONObject(i) ?: continue
            val id = str(o, "roomId")
            if (id.isEmpty() || id == LOBBY_ID || !seen.add(id)) continue
            if (bool(o, "archived") != archived) continue
            out.add(toConversation(o, id, "room"))
        }
        out.sortWith(CHAT_ORDER)
        return out
    }

    /** 联系人列表：包含已归档好友（归档只影响会话列表），按去重后的好友记录排序。 */
    @Synchronized fun friends(): List<Conversation> {
        val s = read()
        val out = ArrayList<Conversation>()
        val seen = HashSet<String>()
        val arr = s.optJSONArray("friends") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = str(o, "roomId")
            if (id.isEmpty() || id == LOBBY_ID || !seen.add(id)) continue
            out.add(toConversation(o, id, "friend"))
        }
        out.sortWith(CHAT_ORDER)
        return out
    }

    @Synchronized fun friendCount(): Int {
        val arr = read().optJSONArray("friends") ?: return 0
        val seen = HashSet<String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = str(o, "roomId")
            if (id.isEmpty() || id == LOBBY_ID) continue
            seen.add(id)
        }
        return seen.size
    }

    @Synchronized fun archived(): List<Conversation> = chats(true)
    @Synchronized fun archivedChats(): List<Conversation> = chats(true)
    @Synchronized fun archivedCount(): Int = chats(true).size

    @Synchronized fun addFriend(roomId: String, name: String, password: String) {
        if (roomId.isEmpty() || roomId == LOBBY_ID) return
        val s = read(); val arr = s.optJSONArray("friends") ?: JSONArray()
        var found = false
        for (i in 0 until arr.length()) {
            val f = arr.optJSONObject(i) ?: continue
            if (str(f, "roomId") != roomId) continue
            put(f, "name", name); put(f, "password", password); found = true
        }
        if (!found) {
            val f = JSONObject()
            val now = System.currentTimeMillis()
            put(f, "roomId", roomId); put(f, "name", name); put(f, "note", "")
            put(f, "password", password); put(f, "addedAt", now)
            put(f, "lastAt", now); put(f, "lastText", "")
            put(f, "unread", 0); put(f, "pinned", false); put(f, "muted", false)
            put(f, "archived", false); put(f, "lastMessageId", "")
            arr.put(f)
        }
        put(s, "friends", arr); write(s)
    }

    @Synchronized fun friendNote(roomId: String): String {
        if (roomId.isEmpty() || roomId == LOBBY_ID) return ""
        val f = find(read().optJSONArray("friends") ?: JSONArray(), roomId) ?: return ""
        return str(f, "note")
    }

    @Synchronized fun setFriendNote(roomId: String, note: String) {
        if (roomId.isEmpty() || roomId == LOBBY_ID) return
        val s = read(); val arr = s.optJSONArray("friends") ?: return
        var changed = false
        for (i in 0 until arr.length()) {
            val f = arr.optJSONObject(i) ?: continue
            if (str(f, "roomId") != roomId) continue
            if (f.opt("note") != note) { put(f, "note", note); changed = true }
        }
        if (changed) write(s)
    }

    @Synchronized fun removeFriend(roomId: String) {
        if (roomId.isEmpty() || roomId == LOBBY_ID) return
        val s = read(); val arr = s.optJSONArray("friends") ?: return
        var changed = false
        for (i in arr.length() - 1 downTo 0) {
            val o = arr.optJSONObject(i) ?: continue
            if (str(o, "roomId") == roomId) { arr.remove(i); changed = true }
        }
        if (changed) write(s)
    }

    @Synchronized fun touchRoom(roomId: String, name: String, password: String) {
        if (roomId.isEmpty() || roomId == LOBBY_ID) return
        val s = read()
        val friends = s.optJSONArray("friends") ?: JSONArray()
        if (find(friends, roomId) != null) {
            var changed = false
            for (i in 0 until friends.length()) {
                val f = friends.optJSONObject(i) ?: continue
                if (str(f, "roomId") != roomId) continue
                if (str(f, "name") != name) { put(f, "name", name); changed = true }
                if (str(f, "password") != password) { put(f, "password", password); changed = true }
            }
            if (changed) write(s)
            return
        }
        val rooms = s.optJSONArray("rooms") ?: JSONArray()
        var found = false
        var changed = false
        for (i in 0 until rooms.length()) {
            val r = rooms.optJSONObject(i) ?: continue
            if (str(r, "roomId") != roomId) continue
            found = true
            if (str(r, "name") != name) { put(r, "name", name); changed = true }
            if (str(r, "password") != password) { put(r, "password", password); changed = true }
        }
        if (!found) {
            val r = JSONObject()
            put(r, "roomId", roomId); put(r, "name", name); put(r, "password", password)
            put(r, "lastText", ""); put(r, "lastAt", 0L); put(r, "unread", 0)
            put(r, "pinned", false); put(r, "muted", false); put(r, "archived", false); put(r, "lastMessageId", "")
            rooms.put(r)
            put(s, "rooms", rooms)
            write(s)
        } else if (changed) {
            write(s)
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
        val s = read()
        if (roomId == LOBBY_ID) {
            val oldId = str(s, "lobbyLastMessageId")
            if (messageId.isNotEmpty() && messageId == oldId) return
            if (at < num(s, "lobbyAt")) return
            put(s, "lobbyPreview", preview); put(s, "lobbyAt", at)
            if (messageId.isNotEmpty()) put(s, "lobbyLastMessageId", messageId)
            write(s); return
        }
        var rec = find(s.optJSONArray("friends") ?: JSONArray(), roomId)
        if (rec == null) rec = find(s.optJSONArray("rooms") ?: JSONArray(), roomId)
        if (rec == null) {
            val rooms = s.optJSONArray("rooms") ?: JSONArray()
            rec = JSONObject()
            put(rec, "roomId", roomId); put(rec, "name", roomId); put(rec, "password", "")
            put(rec, "lastText", ""); put(rec, "lastAt", 0L); put(rec, "unread", 0)
            put(rec, "pinned", false); put(rec, "muted", false); put(rec, "archived", false); put(rec, "lastMessageId", "")
            rooms.put(rec); put(s, "rooms", rooms)
        }
        val oldId = str(rec, "lastMessageId")
        if (messageId.isNotEmpty() && messageId == oldId) return
        if (at < num(rec, "lastAt")) return
        put(rec, "lastText", preview); put(rec, "lastAt", at)
        if (messageId.isNotEmpty()) put(rec, "lastMessageId", messageId)
        if (incoming) {
            val cur = unreadOf(rec)
            put(rec, "unread", if (cur >= MAX_UNREAD) MAX_UNREAD else cur + 1)
        }
        write(s)
    }

    @Synchronized fun markRead(roomId: String) {
        if (roomId.isEmpty() || roomId == LOBBY_ID) return
        val s = read()
        var changed = false
        for (key in arrayOf("friends", "rooms")) {
            val arr = s.optJSONArray(key) ?: continue
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (str(o, "roomId") != roomId) continue
                if (num(o, "unread") != 0L) { put(o, "unread", 0); changed = true }
            }
        }
        if (changed) write(s)
    }

    @Synchronized fun markUnread(roomId: String) {
        if (roomId.isEmpty() || roomId == LOBBY_ID) return
        val s = read()
        var changed = false
        for (key in arrayOf("friends", "rooms")) {
            val arr = s.optJSONArray(key) ?: continue
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (str(o, "roomId") != roomId) continue
                if (num(o, "unread") < 1L) { put(o, "unread", 1); changed = true }
            }
        }
        if (changed) write(s)
    }

    @Synchronized fun totalUnread(): Int {
        val s = read()
        val seen = HashSet<String>()
        var total = 0L
        for (key in arrayOf("friends", "rooms")) {
            val arr = s.optJSONArray(key) ?: continue
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = str(o, "roomId")
                if (id.isEmpty() || id == LOBBY_ID || !seen.add(id)) continue
                total += unreadOf(o)
                if (total >= Int.MAX_VALUE.toLong()) return Int.MAX_VALUE
            }
        }
        return total.toInt()
    }

    @Synchronized fun markAllRead() {
        val s = read()
        var changed = false
        for (key in arrayOf("friends", "rooms")) {
            val arr = s.optJSONArray(key) ?: continue
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (str(o, "roomId") == LOBBY_ID) continue
                if (num(o, "unread") != 0L) { put(o, "unread", 0); changed = true }
            }
        }
        if (changed) write(s)
    }

    @Synchronized fun setPinned(roomId: String, v: Boolean) = setFlag(roomId, "pinned", v)
    @Synchronized fun setMuted(roomId: String, v: Boolean) = setFlag(roomId, "muted", v)
    @Synchronized fun setArchived(roomId: String, v: Boolean) = setFlag(roomId, "archived", v)

    private fun setFlag(roomId: String, key: String, v: Boolean) {
        if (roomId.isEmpty() || roomId == LOBBY_ID) return
        val s = read()
        var changed = false
        for (arrKey in arrayOf("friends", "rooms")) {
            val arr = s.optJSONArray(arrKey) ?: continue
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (str(o, "roomId") != roomId) continue
                if (bool(o, key) != v || o.opt(key) !is Boolean) { put(o, key, v); changed = true }
            }
        }
        if (changed) write(s)
    }

    @Synchronized fun removeConversation(roomId: String) {
        if (roomId.isEmpty() || roomId == LOBBY_ID) return
        val s = read()
        var changed = false
        for (key in arrayOf("friends", "rooms")) {
            val arr = s.optJSONArray(key) ?: continue
            for (i in arr.length() - 1 downTo 0) {
                val o = arr.optJSONObject(i) ?: continue
                if (str(o, "roomId") == roomId) { arr.remove(i); changed = true }
            }
        }
        if (changed) write(s)
    }

    @Synchronized fun ownFriendCode(): String = str(read(), "ownFriendCode")
    @Synchronized fun ownFriendRoomId(): String = str(read(), "ownFriendRoomId")
    @Synchronized fun ownFriendPassword(): String = str(read(), "ownFriendPassword")

    @Synchronized fun setOwnFriendCode(roomId: String, name: String, password: String) {
        val s = read()
        put(s, "ownFriendRoomId", roomId); put(s, "ownFriendName", name)
        put(s, "ownFriendPassword", password); put(s, "ownFriendCode", FriendCode.encode(roomId, name, password))
        write(s)
    }

    /** 0.5 以前每次点「我的好友码」都新建一个同名房：只清同名「…的好友房」重复项，不动其他正常房间。 */
    @Synchronized fun repairLegacyFriendRooms() {
        val s = read(); val rooms = s.optJSONArray("rooms") ?: return
        if (rooms.length() == 0) return
        val own = str(s, "ownFriendRoomId")
        var chosen = if (own.isNotEmpty()) find(rooms, own) else null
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
                        if (c >= bestCount) { bestCount = c; chosen = o }
                    }
                } else {
                    chosen = candidates.last()
                }
            }
        }
        val selected = chosen ?: return
        val id = str(selected, "roomId")
        if (id.isEmpty()) return
        val chosenName = str(selected, "name")
        val chosenPwd = str(selected, "password")
        var changed = false
        if (str(s, "ownFriendCode").isEmpty()) {
            put(s, "ownFriendRoomId", id); put(s, "ownFriendName", chosenName)
            put(s, "ownFriendPassword", chosenPwd)
            put(s, "ownFriendCode", FriendCode.encode(id, chosenName, chosenPwd))
            changed = true
        }
        val isFriendRoomName = chosenName.endsWith(FRIEND_ROOM_SUFFIX) && chosenName.length > FRIEND_ROOM_SUFFIX.length
        for (i in rooms.length() - 1 downTo 0) {
            val o = rooms.optJSONObject(i) ?: continue
            if (o === selected) continue
            val sameId = str(o, "roomId") == id
            val sameFriendRoomName = isFriendRoomName && str(o, "name") == chosenName
            if (sameId || sameFriendRoomName) { rooms.remove(i); changed = true }
        }
        if (changed) write(s)
    }

    private fun find(arr: JSONArray?, roomId: String): JSONObject? {
        if (arr == null || roomId.isEmpty()) return null
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (str(o, "roomId") == roomId) return o
        }
        return null
    }

    private fun put(o: JSONObject, key: String, v: Any?) {
        try { o.put(key, v) } catch (_: Exception) {}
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
