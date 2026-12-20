package com.lyrnox.qingliao

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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

    private val prefs = context.getSharedPreferences("qingliao_auth", Context.MODE_PRIVATE)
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
