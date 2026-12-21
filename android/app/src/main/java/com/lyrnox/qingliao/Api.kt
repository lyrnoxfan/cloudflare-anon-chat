package com.lyrnox.qingliao

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import okio.source
import java.io.File
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** 轻聊 HTTP / WebSocket 客户端（与现有 Cloudflare 后端接口一致，不改后端）。 */
class QingliaoApi(context: Context) {
    companion object {
        const val BASE = "https://chat.lyrnox.com"
        private val JSON = "application/json; charset=utf-8".toMediaType()
    }

    private val appContext = context.applicationContext
    private val prefs = context.getSharedPreferences("qingliao_auth", Context.MODE_PRIVATE)
    private val mediaCache = object : LinkedHashMap<String, ByteArray>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?): Boolean = size > 24
    }
    private val cookies = ArrayList<Cookie>()

    init {
        val saved = prefs.getString("cookie", "")
        if (!saved.isNullOrEmpty()) {
            Cookie.parse(BASE.toHttpUrl(), saved)?.let { cookies.add(it) }
        }
    }

    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .cookieJar(object : CookieJar {
            override fun saveFromResponse(url: HttpUrl, list: List<Cookie>) {
                for (c in list) {
                    if (c.name == "chat") {
                        cookies.clear()
                        cookies.add(c)
                        prefs.edit().putString("cookie", c.toString()).apply()
                    }
                }
            }
            override fun loadForRequest(url: HttpUrl): List<Cookie> = cookies.filter { it.matches(url) }
        })
        .build()

    fun clearMediaCache() {
        synchronized(mediaCache) { mediaCache.clear() }
    }

    /** 清除本地会话 cookie（切换身份）。 */
    fun clearAuth() {
        cookies.clear()
        prefs.edit().remove("cookie").apply()
    }

    private fun api(method: String, path: String, body: JSONObject? = null): JSONObject {
        val b = Request.Builder().url(BASE + path).header("Origin", BASE)
        if (body != null) b.post(body.toString().toRequestBody(JSON))
        else if (method == "GET") b.get()
        else b.post("{}".toRequestBody(JSON))
        client.newCall(b.build()).execute().use { resp ->
            val text = resp.body?.string() ?: ""
            val json = try { if (text.isBlank()) JSONObject() else JSONObject(text) } catch (_: Exception) { null }
            if (!resp.isSuccessful) throw ApiException(resp.code, json?.optString("error")?.ifBlank { "请求失败" } ?: "请求失败")
            return json ?: JSONObject()
        }
    }

    suspend fun getSession(): SessionInfo? = withContext(Dispatchers.IO) {
        try {
            val j = api("GET", "/api/session")
            SessionInfo(j.optString("id"), j.optString("nickname"))
        } catch (e: ApiException) {
            if (e.code == 401) null else throw e
        }
    }

    suspend fun createSession(nickname: String): SessionInfo = withContext(Dispatchers.IO) {
        val j = api("POST", "/api/session", JSONObject().put("nickname", nickname))
        SessionInfo(j.optString("id"), j.optString("nickname"))
    }

    suspend fun createRoom(name: String, password: String): RoomInfo = withContext(Dispatchers.IO) {
        val j = api("POST", "/api/rooms", JSONObject().put("name", name).put("password", password))
        RoomInfo(j.optString("id"), j.optString("name", name), j.optString("kind", "private"))
    }

    suspend fun joinRoom(roomId: String, password: String): RoomInfo = withContext(Dispatchers.IO) {
        val j = api("POST", "/api/r/$roomId/join", JSONObject().put("password", password))
        RoomInfo(j.optString("id", roomId), j.optString("name", "私密房间"), j.optString("kind", "private"))
    }

    suspend fun roomState(roomId: String): RoomInfo = withContext(Dispatchers.IO) {
        val j = api("GET", "/api/r/$roomId/state")
        val r = j.optJSONObject("room") ?: JSONObject()
        RoomInfo(r.optString("id", roomId), r.optString("name", ""), r.optString("kind", "private"))
    }

    suspend fun history(roomId: String, before: String? = null): HistoryPage = withContext(Dispatchers.IO) {
        val path = "/api/r/$roomId/history" + (if (before.isNullOrEmpty()) "" else "?before=" + java.net.URLEncoder.encode(before, "UTF-8"))
        val j = api("GET", path)
        val arr = j.optJSONArray("messages") ?: org.json.JSONArray()
        val list = ArrayList<ChatMessage>()
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { list.add(toMessage(it)) }
        HistoryPage(list, if (j.isNull("next")) null else j.optString("next", ""))
    }

    suspend fun sendMessage(roomId: String, text: String): ChatMessage = withContext(Dispatchers.IO) {
        val j = api("POST", "/api/r/$roomId/send", JSONObject().put("text", text).put("clientId", java.util.UUID.randomUUID().toString()))
        toMessage(j.optJSONObject("message") ?: JSONObject())
    }

    suspend fun deleteMessage(roomId: String, messageId: String) = withContext(Dispatchers.IO) {
        api("POST", "/api/r/$roomId/delete/$messageId")
    }

    suspend fun search(roomId: String, q: String): List<ChatMessage> = withContext(Dispatchers.IO) {
        val j = api("GET", "/api/r/$roomId/search?q=" + java.net.URLEncoder.encode(q, "UTF-8"))
        val arr = j.optJSONArray("results") ?: org.json.JSONArray()
        val out = ArrayList<ChatMessage>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(ChatMessage(id = o.optString("id"), nickname = o.optString("nickname"), kind = o.optString("kind"), text = o.optString("snippet", o.optString("text")), created = o.optLong("created"), mine = o.optBoolean("mine")))
        }
        out
    }


    /** 附件上传：POST upload -> PUT bytes -> POST confirm-upload（与现有后端接口一致）。 */
    suspend fun uploadMessage(
        roomId: String, uri: Uri, kind: String? = null,
        displayName: String? = null, mimeOverride: String? = null, duration: Double? = null
    ): ChatMessage = withContext(Dispatchers.IO) {
        val cr = appContext.contentResolver
        val localFile = if (uri.scheme == "file") uri.path?.let { File(it) } else null
        var name = if (!displayName.isNullOrBlank()) displayName else "file"
        var size = -1L
        try {
            cr.query(uri, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val si = c.getColumnIndex(OpenableColumns.SIZE)
                    if (ni >= 0 && displayName.isNullOrBlank()) c.getString(ni)?.let { if (it.isNotBlank()) name = it }
                    if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
                }
            }
        } catch (_: Exception) {}
        if (localFile != null && size <= 0) size = localFile.length()
        val mime = (mimeOverride ?: cr.getType(uri) ?: "application/octet-stream").take(100)
        if (name.length > 180) name = name.substring(0, 180)
        var bytes: ByteArray? = null
        if (size <= 0) {
            bytes = (if (localFile != null) localFile.inputStream().use { it.readBytes() }
                     else cr.openInputStream(uri)?.use { it.readBytes() }) ?: throw Exception("无法读取文件")
            size = bytes.size.toLong()
        }
        if (size <= 0) throw Exception("文件为空")
        val clientId = java.util.UUID.randomUUID().toString()
        val uploadReq = JSONObject()
            .put("clientId", clientId).put("size", size).put("mime", mime).put("filename", name)
        if (kind != null) uploadReq.put("kind", kind)
        if (duration != null) uploadReq.put("duration", duration)
        val up = api("POST", "/api/r/$roomId/upload", uploadReq)
        val uploadId = up.optString("id")
        val rawUrl = up.optString("url")
        if (uploadId.isEmpty() || rawUrl.isEmpty()) throw Exception("上传授权失败")
        val url = if (rawUrl.startsWith("http")) rawUrl else BASE + rawUrl
        val data = bytes
        val body = object : RequestBody() {
            override fun contentType() = mime.toMediaType()
            override fun contentLength(): Long = size
            override fun writeTo(sink: BufferedSink) {
                if (data != null) sink.write(data)
                else if (localFile != null) localFile.inputStream().source().use { sink.writeAll(it) }
                else {
                    val input = cr.openInputStream(uri) ?: throw java.io.IOException("无法读取文件")
                    input.source().use { sink.writeAll(it) }
                }
            }
        }
        var confirmed = false
        try {
            val put = Request.Builder().url(url).header("Origin", BASE).put(body).build()
            client.newCall(put).execute().use { resp ->
                if (!resp.isSuccessful) throw ApiException(resp.code, "上传失败（${resp.code}）")
            }
            val res = api("POST", "/api/r/$roomId/confirm-upload/$uploadId")
            confirmed = true
            toMessage(res.optJSONObject("message") ?: JSONObject())
        } finally {
            if (!confirmed) { try { api("POST", "/api/r/$roomId/cancel-upload/$uploadId") } catch (_: Exception) {} }
        }
    }

    /** 下载消息媒体（图片显示用）；返回 null 表示失败。 */
    suspend fun loadMedia(roomId: String, messageId: String): ByteArray? = withContext(Dispatchers.IO) {
        val key = "$roomId/$messageId"
        synchronized(mediaCache) { mediaCache[key]?.let { return@withContext it } }
        try {
            val j = api("GET", "/api/r/$roomId/download/$messageId")
            val u = j.optString("url", "")
            if (u.isEmpty()) return@withContext null
            val target = if (u.startsWith("http")) u else BASE + u
            client.newCall(Request.Builder().url(target).build()).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                val data = resp.body?.bytes() ?: return@withContext null
                synchronized(mediaCache) { mediaCache[key] = data }
                data
            }
        } catch (_: Exception) { null }
    }

    fun openSocket(roomId: String, listener: WebSocketListener): WebSocket {
        val ws = BASE.replaceFirst("https://", "wss://") + "/api/r/$roomId/ws"
        val req = Request.Builder().url(ws).header("Origin", BASE).build()
        return client.newWebSocket(req, listener)
    }

    private fun toMessage(o: JSONObject): ChatMessage = ChatMessage(
        id = o.optString("id"),
        nickname = o.optString("nickname"),
        authorId = o.optString("authorId", o.optString("author")),
        kind = o.optString("kind", "text"),
        text = o.optString("text", ""),
        mine = o.optBoolean("mine", false),
        created = o.optLong("created", 0L),
        deleted = o.optInt("deleted", 0) != 0 || o.optBoolean("deleted", false),
        filename = o.optString("filename", ""),
        mime = o.optString("mime", ""),
        size = o.optLong("size", 0L),
        duration = o.optDouble("duration", 0.0)
    )
}
