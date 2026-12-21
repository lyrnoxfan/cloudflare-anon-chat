package com.lyrnox.qingliao.core.network

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/** 容错 JSON 解析器；纯函数，便于 JVM 单测。解析失败统一抛 ApiException(PARSE)。 */
object ApiParser {
    private val KNOWN_KINDS = setOf("text", "system", "image", "audio", "video", "file")

    fun optErrorMessage(o: JSONObject?): String {
        if (o == null) return ""
        val raw = o.opt("error")
        return if (raw is String) raw else ""
    }

    private fun parseError(): ApiException =
        ApiException(0, "数据解析失败，请重试", ApiErrorKind.PARSE)

    private fun rawString(o: JSONObject, key: String, default: String = ""): String {
        if (!o.has(key) || o.isNull(key)) return default
        val v = o.opt(key)
        return when (v) {
            is String -> v
            else -> throw parseError()
        }
    }

    private fun nullableString(o: JSONObject, key: String): String? {
        if (!o.has(key) || o.isNull(key)) return null
        val v = o.opt(key)
        return when (v) {
            is String -> v
            else -> throw parseError()
        }
    }

    private fun rawLong(o: JSONObject, key: String, default: Long = 0L): Long {
        if (!o.has(key) || o.isNull(key)) return default
        return when (val v = o.opt(key)) {
            is Number -> {
                val d = v.toDouble()
                if (d.isNaN() || d.isInfinite()) default else v.toLong()
            }
            is String -> v.toLongOrNull() ?: default
            else -> throw parseError()
        }
    }

    private fun rawDouble(o: JSONObject, key: String, default: Double = 0.0): Double {
        if (!o.has(key) || o.isNull(key)) return default
        return when (val v = o.opt(key)) {
            is Number -> {
                val d = v.toDouble()
                if (d.isNaN() || d.isInfinite()) default else d
            }
            is String -> v.toDoubleOrNull()?.takeIf { it.isFinite() } ?: default
            else -> throw parseError()
        }
    }

    private fun rawBool(o: JSONObject, key: String, default: Boolean = false): Boolean {
        if (!o.has(key) || o.isNull(key)) return default
        return when (val v = o.opt(key)) {
            is Boolean -> v
            is Number -> {
                val d = v.toDouble()
                !d.isNaN() && d != 0.0
            }
            is String -> when (v.trim().lowercase()) {
                "true", "1" -> true
                "false", "0" -> false
                else -> default
            }
            else -> default
        }
    }

    private fun rawInt(o: JSONObject, key: String, default: Int = 0): Int {
        if (!o.has(key) || o.isNull(key)) return default
        return when (val v = o.opt(key)) {
            is Number -> v.toInt()
            is String -> v.toIntOrNull() ?: default
            else -> default
        }
    }

    fun parseSession(o: JSONObject): ApiSession {
        val id = rawString(o, "id")
        if (id.isBlank()) throw parseError()
        val account = o.optJSONObject("account")?.optString("username")?.takeIf { it.isNotBlank() }
        return ApiSession(
            id = id,
            nickname = rawString(o, "nickname"),
            expires = rawLong(o, "expires"),
            account = account,
        )
    }

    fun parseRoom(o: JSONObject, fallbackId: String? = null): ApiRoom {
        val id = rawString(o, "id").ifBlank { fallbackId ?: "" }
        if (id.isBlank()) throw parseError()
        return ApiRoom(
            id = id,
            name = rawString(o, "name"),
            kind = rawString(o, "kind", "private").ifBlank { "private" },
        )
    }

    fun parseMessage(o: JSONObject): ApiMessage {
        val id = rawString(o, "id")
        if (id.isBlank()) throw parseError()
        val kind = rawString(o, "kind", "text").let { if (it in KNOWN_KINDS) it else "text" }
        val clientId = nullableString(o, "client_id") ?: nullableString(o, "clientId") ?: ""
        val authorId = nullableString(o, "authorId") ?: nullableString(o, "author") ?: ""
        val duration = rawDouble(o, "duration").let { if (it.isFinite() && abs(it) != Double.MAX_VALUE) it else 0.0 }
        return ApiMessage(
            id = id,
            clientId = clientId,
            nickname = rawString(o, "nickname"),
            authorId = authorId,
            kind = kind,
            text = rawString(o, "text"),
            mine = rawBool(o, "mine"),
            created = rawLong(o, "created"),
            deleted = rawBool(o, "deleted"),
            filename = rawString(o, "filename"),
            mime = rawString(o, "mime"),
            size = rawLong(o, "size"),
            duration = duration,
        )
    }

    fun parseHistoryPage(o: JSONObject): ApiHistoryPage {
        val rawMessages = if (!o.has("messages") || o.isNull("messages")) null else o.opt("messages")
        if (rawMessages != null && rawMessages !is JSONArray) throw parseError()
        val arr = rawMessages as? JSONArray
        val list = ArrayList<ApiMessage>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: throw parseError()
                list.add(parseMessage(item))
            }
        }
        val next = if (!o.has("next") || o.isNull("next")) {
            null
        } else {
            val raw = o.opt("next")
            if (raw is String) raw.ifBlank { null } else throw parseError()
        }
        return ApiHistoryPage(list, next)
    }

    fun parseSearchHits(o: JSONObject): List<ApiSearchHit> {
        val arr = o.optJSONArray("results") ?: return emptyList()
        val out = ArrayList<ApiSearchHit>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: throw parseError()
            val id = rawString(item, "id")
            if (id.isBlank()) throw parseError()
            val authorId = nullableString(item, "authorId") ?: nullableString(item, "author") ?: ""
            val snippet = nullableString(item, "snippet") ?: nullableString(item, "text") ?: ""
            out.add(
                ApiSearchHit(
                    id = id,
                    nickname = rawString(item, "nickname"),
                    authorId = authorId,
                    mine = rawBool(item, "mine"),
                    kind = rawString(item, "kind", "text").let { if (it in KNOWN_KINDS) it else "text" },
                    snippet = snippet,
                    filename = rawString(item, "filename"),
                    created = rawLong(item, "created"),
                )
            )
        }
        return out
    }

    fun parseUploadTicket(o: JSONObject): UploadTicket {
        val id = rawString(o, "id")
        val url = rawString(o, "url")
        if (id.isBlank() || url.isBlank()) throw parseError()
        return UploadTicket(
            id = id,
            url = url,
            mime = rawString(o, "mime"),
            expires = rawLong(o, "expires"),
        )
    }

    fun parsePresence(o: JSONObject): ChatSocketEvent.Presence {
        val rawMembers = if (!o.has("members") || o.isNull("members")) null else o.opt("members")
        if (rawMembers != null && rawMembers !is JSONArray) throw parseError()
        val arr = rawMembers as? JSONArray
        val members = ArrayList<PresenceMember>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val id = rawString(item, "id")
                val nick = rawString(item, "nickname")
                if (id.isNotBlank() || nick.isNotBlank()) members.add(PresenceMember(id, nick))
            }
        }
        val count = rawInt(o, "count", members.size).coerceAtLeast(members.size)
        return ChatSocketEvent.Presence(members, count)
    }

    /** 解析入站 WebSocket 文本；未知 type 或畸形帧返回 null（调用方忽略，不崩溃）。 */
    fun socketEvent(text: String): ChatSocketEvent? {
        val o = try {
            JSONObject(text)
        } catch (_: Exception) {
            return null
        }
        return when (val type = nullableString(o, "type") ?: return null) {
            "ready" -> ChatSocketEvent.Ready
            "presence" -> try { parsePresence(o) } catch (_: Exception) { null }
            "message" -> {
                val msgObj = o.optJSONObject("message") ?: return null
                try { ChatSocketEvent.Message(parseMessage(msgObj)) } catch (_: Exception) { null }
            }
            "deleted" -> {
                val id = nullableString(o, "id") ?: return null
                if (id.isBlank()) null else ChatSocketEvent.Deleted(id)
            }
            "typing" -> ChatSocketEvent.Typing(
                id = nullableString(o, "id") ?: "",
                nickname = nullableString(o, "nickname") ?: "",
            )
            "pong" -> ChatSocketEvent.Pong
            else -> {
                // 未知事件类型忽略（包括 live 信令）
                if (type.isBlank()) null else null
            }
        }
    }
}
