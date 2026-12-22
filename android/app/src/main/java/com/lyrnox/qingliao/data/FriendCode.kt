package com.lyrnox.qingliao.data

import org.json.JSONObject
import java.util.Base64

/** QLF1. 好友码（纯 JVM Base64URL，与 1.3.3 输出逐字节一致）。 */
object FriendCode {
    const val PREFIX = "QLF1."
    private val ROOM_ID = Regex("[A-Za-z0-9-]{1,80}")

    data class Parsed(val roomId: String, val name: String, val password: String)

    fun encode(roomId: String, name: String, password: String): String {
        val json = JSONObject()
            .put("v", 1)
            .put("r", roomId)
            .put("n", name)
            .put("p", password)
            .toString()
        val encoded = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(json.toByteArray(Charsets.UTF_8))
        return PREFIX + encoded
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
                    val raw = Base64.getUrlDecoder().decode(text.substring(start + PREFIX.length, end))
                    val p = JSONObject(String(raw, Charsets.UTF_8))
                    val v = p.opt("v")
                    val versionOk = (v is Number && v.toDouble() == 1.0) ||
                        (v is String && v.trim() == "1")
                    if (versionOk) {
                        val r = p.opt("r") as? String ?: ""
                        val n = p.opt("n") as? String ?: ""
                        val pw = p.opt("p") as? String ?: ""
                        if (ROOM_ID.matches(r) &&
                            n.isNotEmpty() && n.length <= 80 &&
                            pw.isNotEmpty() && pw.length <= 128
                        ) {
                            return Parsed(r, n, pw)
                        }
                    }
                } catch (_: Exception) {
                    // 尝试下一个 QLF1. 片段。
                }
            }
            from = start + PREFIX.length
        }
        throw IllegalArgumentException("好友码无效")
    }
}
