package com.lyrnox.qingliao

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/** 本地会话 / 好友通讯录（SharedPreferences JSON），兼容 0.5 的数据键名。 */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("qingliao_conversations", Context.MODE_PRIVATE)

    private fun read(): JSONObject {
        val raw = try { prefs.getString("state", "") } catch (_: Exception) { "" }
        val state = try { if (raw.isNullOrEmpty()) JSONObject() else JSONObject(raw) } catch (_: Exception) { JSONObject() }
        if (state.opt("profile") !is JSONObject) put(state, "profile", JSONObject())
        if (state.opt("friends") !is JSONArray) put(state, "friends", JSONArray())
        if (state.opt("rooms") !is JSONArray) put(state, "rooms", JSONArray())
        return state
    }

    private fun write(state: JSONObject) {
        try { prefs.edit().putString("state", state.toString()).apply() } catch (_: Exception) {}
    }

    @Synchronized fun nickname(): String = (read().optJSONObject("profile") ?: JSONObject()).optString("nickname", "")
    @Synchronized fun identity(): String = (read().optJSONObject("profile") ?: JSONObject()).optString("identity", "")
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
                roomId = "lobby", name = "公共大厅", kind = "lobby",
                preview = s.optString("lobbyPreview", "").ifEmpty { "公开大厅 · 所有在线的人" },
                time = s.optLong("lobbyAt", 0L), unread = 0,
                lastMessageId = s.optString("lobbyLastMessageId", "")
            ))
        }
        val seen = HashSet<String>()
        val arr = s.optJSONArray("friends") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("roomId", "")
            if (id.isEmpty() || id == "lobby" || !seen.add(id)) continue
            if (o.optBoolean("archived", false) != archived) continue
            val note = o.optString("note", "")
            out.add(Conversation(
                roomId = id,
                name = note.ifBlank { o.optString("name", "") },
                kind = "friend",
                preview = o.optString("lastText", ""),
                time = o.optLong("lastAt", 0L),
                unread = o.optInt("unread", 0),
                password = o.optString("password", ""),
                pinned = o.optBoolean("pinned", false),
                muted = o.optBoolean("muted", false),
                archived = o.optBoolean("archived", false),
                lastMessageId = o.optString("lastMessageId", "")
            ))
        }
        val rooms = s.optJSONArray("rooms") ?: JSONArray()
        for (i in 0 until rooms.length()) {
            val o = rooms.optJSONObject(i) ?: continue
            val id = o.optString("roomId", "")
            if (id.isEmpty() || id == "lobby" || seen.contains(id)) continue
            if (o.optBoolean("archived", false) != archived) continue
            out.add(Conversation(
                roomId = id,
                name = o.optString("name", ""),
                kind = "room",
                preview = o.optString("lastText", ""),
                time = o.optLong("lastAt", 0L),
                unread = o.optInt("unread", 0),
                password = o.optString("password", ""),
                pinned = o.optBoolean("pinned", false),
                muted = o.optBoolean("muted", false),
                archived = o.optBoolean("archived", false),
                lastMessageId = o.optString("lastMessageId", "")
            ))
        }
        out.sortWith(compareBy<Conversation>({ if (it.kind == "lobby") 0 else 1 }, { if (it.pinned) 0 else 1 }, { -it.time }, { it.name }))
        return out
    }

    @Synchronized fun friends(): List<Conversation> = chats(false).filter { it.kind == "friend" }
    @Synchronized fun friendCount(): Int = (read().optJSONArray("friends") ?: JSONArray()).length()
    @Synchronized fun archivedCount(): Int = chats(true).size

    @Synchronized fun addFriend(roomId: String, name: String, password: String) {
        val s = read(); val arr = s.optJSONArray("friends") ?: JSONArray()
        var f = find(arr, roomId)
        if (f == null) {
            f = JSONObject()
            put(f, "roomId", roomId); put(f, "name", name); put(f, "note", "")
            put(f, "password", password); put(f, "addedAt", System.currentTimeMillis())
            put(f, "lastAt", System.currentTimeMillis()); put(f, "lastText", "")
            put(f, "unread", 0); put(f, "pinned", false); put(f, "muted", false)
            put(f, "archived", false); put(f, "lastMessageId", "")
            arr.put(f)
        } else {
            put(f, "name", name); put(f, "password", password)
        }
        put(s, "friends", arr); write(s)
    }

    @Synchronized fun friendNote(roomId: String): String {
        val f = find(read().optJSONArray("friends") ?: JSONArray(), roomId) ?: return ""
        return f.optString("note", "")
    }

    @Synchronized fun setFriendNote(roomId: String, note: String) {
        val s = read(); val f = find(s.optJSONArray("friends") ?: JSONArray(), roomId) ?: return
        put(f, "note", note); write(s)
    }

    @Synchronized fun removeFriend(roomId: String) {
        val s = read(); val arr = s.optJSONArray("friends") ?: return
        val out = JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("roomId", "") != roomId) out.put(o)
        }
        put(s, "friends", out); write(s)
    }

    @Synchronized fun touchRoom(roomId: String, name: String, password: String) {
        if (roomId.isEmpty() || roomId == "lobby") return
        val s = read()
        val f = find(s.optJSONArray("friends") ?: JSONArray(), roomId)
        if (f != null) { put(f, "name", name); put(f, "password", password); write(s); return }
        var rooms = s.optJSONArray("rooms") ?: JSONArray()
        var r = find(rooms, roomId)
        if (r == null) {
            r = JSONObject()
            put(r, "roomId", roomId); put(r, "name", name); put(r, "password", password)
            put(r, "lastText", ""); put(r, "lastAt", 0L); put(r, "unread", 0)
            put(r, "pinned", false); put(r, "muted", false); put(r, "archived", false); put(r, "lastMessageId", "")
            rooms.put(r)
        } else { put(r, "name", name); put(r, "password", password) }
        put(s, "rooms", rooms); write(s)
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
        if (roomId == "lobby") {
            val oldId = s.optString("lobbyLastMessageId", "")
            if (messageId.isNotEmpty() && messageId == oldId) return
            if (at < s.optLong("lobbyAt", 0L)) return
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
        val oldId = rec.optString("lastMessageId", "")
        if (messageId.isNotEmpty() && messageId == oldId) return
        if (at < rec.optLong("lastAt", 0L)) return
        put(rec, "lastText", preview); put(rec, "lastAt", at)
        if (messageId.isNotEmpty()) put(rec, "lastMessageId", messageId)
        if (incoming) put(rec, "unread", rec.optInt("unread", 0) + 1)
        write(s)
    }

    @Synchronized fun markRead(roomId: String) {
        if (roomId == "lobby") return
        val s = read()
        val f = find(s.optJSONArray("friends") ?: JSONArray(), roomId)
        val r = find(s.optJSONArray("rooms") ?: JSONArray(), roomId)
        var changed = false
        if (f != null && f.optInt("unread", 0) != 0) { put(f, "unread", 0); changed = true }
        if (r != null && r.optInt("unread", 0) != 0) { put(r, "unread", 0); changed = true }
        if (changed) write(s)
    }

    @Synchronized fun totalUnread(): Int {
        var n = 0
        for (c in chats(false)) if (c.kind != "lobby") n += c.unread
        return n
    }

    @Synchronized fun markAllRead() { for (c in chats(false)) markRead(c.roomId) }

    @Synchronized fun setPinned(roomId: String, v: Boolean) = setFlag(roomId, "pinned", v)
    @Synchronized fun setMuted(roomId: String, v: Boolean) = setFlag(roomId, "muted", v)
    @Synchronized fun setArchived(roomId: String, v: Boolean) = setFlag(roomId, "archived", v)

    private fun setFlag(roomId: String, key: String, v: Boolean) {
        val s = read()
        val rec = find(s.optJSONArray("friends") ?: JSONArray(), roomId) ?: find(s.optJSONArray("rooms") ?: JSONArray(), roomId) ?: return
        put(rec, key, v); write(s)
    }

    @Synchronized fun removeConversation(roomId: String) {
        if (roomId == "lobby") return
        val s = read()
        for (key in arrayOf("friends", "rooms")) {
            val arr = s.optJSONArray(key) ?: continue
            val out = JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optString("roomId", "") != roomId) out.put(o)
            }
            put(s, key, out)
        }
        write(s)
    }

    @Synchronized fun ownFriendCode(): String = read().optString("ownFriendCode", "")
    @Synchronized fun ownFriendRoomId(): String = read().optString("ownFriendRoomId", "")
    @Synchronized fun ownFriendPassword(): String = read().optString("ownFriendPassword", "")

    @Synchronized fun setOwnFriendCode(roomId: String, name: String, password: String) {
        val s = read()
        put(s, "ownFriendRoomId", roomId); put(s, "ownFriendName", name)
        put(s, "ownFriendPassword", password); put(s, "ownFriendCode", FriendCode.encode(roomId, name, password))
        write(s)
    }

    /** 0.5 以前每次点「我的好友码」都新建一个同名房：同一房名只留一个，并认领为 ownFriendCode。 */
    @Synchronized fun repairLegacyFriendRooms() {
        val s = read(); val rooms = s.optJSONArray("rooms") ?: return
        if (rooms.length() == 0) return
        val own = s.optString("ownFriendRoomId", "")
        var chosen = if (own.isNotEmpty()) find(rooms, own) else null
        if (chosen == null) {
            for (i in rooms.length() - 1 downTo 0) {
                val o = rooms.optJSONObject(i) ?: continue
                if (o.optString("name", "").endsWith("的好友房") && o.optString("password", "").isNotEmpty()) { chosen = o; break }
            }
        }
        if (chosen == null) return
        val id = chosen.optString("roomId", "")
        if (s.optString("ownFriendCode", "").isEmpty() && id.isNotEmpty()) {
            put(s, "ownFriendRoomId", id); put(s, "ownFriendName", chosen.optString("name", ""))
            put(s, "ownFriendPassword", chosen.optString("password", ""))
            put(s, "ownFriendCode", FriendCode.encode(id, chosen.optString("name", ""), chosen.optString("password", "")))
        }
        val keep = JSONArray()
        for (i in 0 until rooms.length()) {
            val o = rooms.optJSONObject(i) ?: continue
            val same = o.optString("roomId", "") == id
            val isName = o.optString("name", "").endsWith("的好友房")
            if (same || !isName) keep.put(o)
        }
        put(s, "rooms", keep); write(s)
    }

    private fun find(arr: JSONArray, roomId: String): JSONObject? {
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("roomId", "") == roomId) return o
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
                    if (p.optInt("v", -1) == 1) {
                        val r = p.optString("r", ""); val n = p.optString("n", ""); val pw = p.optString("p", "")
                        if (r.matches(Regex("[A-Za-z0-9-]{1,80}")) && n.isNotEmpty() && n.length <= 80 && pw.isNotEmpty() && pw.length <= 128) {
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
