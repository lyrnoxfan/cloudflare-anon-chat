package com.lyrnox.qingliao.feature.chat

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.lifecycle.ViewModelProvider
import com.lyrnox.qingliao.ApiException as LegacyApiException
import com.lyrnox.qingliao.ChatMessage as LegacyMessage
import com.lyrnox.qingliao.Conversation as LegacyConversation
import com.lyrnox.qingliao.QingliaoApi
import com.lyrnox.qingliao.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/**
 * 2.0 基线兼容传输适配器（T6）。
 *
 * 复用现有 [QingliaoApi] 与 [Store]，不修改 Api.kt / Store.kt / MainViewModel.kt：
 * - 历史、搜索、删除、Socket 走现有 Api；
 * - 文本发送直接经 `api.client` 发 `POST /api/r/{roomId}/send`，显式带稳定 `clientId`
 *   （旧 Api.sendMessage 每次随机 clientId，无法满足重试幂等）；
 * - 房间名/口令/未读数/身份从 Store 读取。
 *
 * T4 的 ChatRepository 落地后，用实现 [ChatBackend] 的 Repository 适配器替换本类即可，
 * Controller/ViewModel 无需改动。
 */
class LegacyChatBackend(context: Context) : ChatBackend {
    private val appContext = context.applicationContext
    private val api = QingliaoApi(appContext)
    private val store = Store(appContext)
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private fun allConversations(): List<LegacyConversation> = try {
        store.chats(false) + store.chats(true)
    } catch (_: Exception) {
        emptyList()
    }

    private fun sessionIdSync(): String = try {
        store.identity()
    } catch (_: Exception) {
        ""
    }

    override suspend fun sessionId(): String? {
        val cached = sessionIdSync()
        if (cached.isNotBlank()) return cached
        return try {
            val session = api.getSession()
            if (session != null) {
                try { store.setIdentity(session.id) } catch (_: Exception) {}
                session.id
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun verifySession(): Boolean? = try {
        api.getSession() != null
    } catch (_: Exception) {
        null
    }

    override suspend fun roomName(roomId: String): String =
        allConversations().firstOrNull { it.roomId == roomId }?.name.orEmpty()

    override suspend fun savedPassword(roomId: String): String =
        allConversations().firstOrNull { it.roomId == roomId }?.password.orEmpty()

    override suspend fun unreadCount(roomId: String): Int =
        if (roomId == Store.LOBBY_ID) 0 else allConversations().firstOrNull { it.roomId == roomId }?.unread ?: 0

    override suspend fun loadHistory(roomId: String, before: String?): ChatHistoryPage {
        return try {
            val page = api.history(roomId, before)
            val sid = sessionIdSync()
            ChatHistoryPage(
                messages = page.messages.map { toItem(it, roomId, sid) },
                next = page.next?.takeIf { it.isNotBlank() },
            )
        } catch (e: Exception) {
            throw mapException(e)
        }
    }

    override suspend fun sendText(roomId: String, text: String, clientId: String): ChatMessageItem =
        withContext(Dispatchers.IO) {
            val body = JSONObject().put("text", text).put("clientId", clientId)
            val request = Request.Builder()
                .url(QingliaoApi.BASE + "/api/r/" + roomId + "/send")
                .header("Origin", QingliaoApi.BASE)
                .post(body.toString().toRequestBody(jsonMedia))
                .build()
            try {
                api.client.newCall(request).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    val json = try {
                        if (raw.isBlank()) JSONObject() else JSONObject(raw)
                    } catch (_: Exception) {
                        null
                    }
                    if (!resp.isSuccessful) {
                        val errMsg = str(json, "error").ifBlank { "请求失败" }
                        throw ChatBackendException(
                            status = resp.code,
                            message = errMsg,
                            retryable = resp.code == 408 || resp.code == 429 || resp.code >= 500,
                            authExpired = resp.code == 401,
                            authRequired = resp.code == 403 && errMsg.contains("授权"),
                        )
                    }
                    val messageObj = json?.optJSONObject("message")
                        ?: throw ChatBackendException(0, ChatRuntimeRules.ERROR_PARSE, retryable = true)
                    val item = toItemFromJson(messageObj, roomId, sessionIdSync())
                    item.copy(clientId = item.clientId.ifBlank { clientId })
                }
            } catch (e: ChatBackendException) {
                throw e
            } catch (e: IOException) {
                throw ChatBackendException(0, ChatRuntimeRules.ERROR_NETWORK, retryable = true)
            } catch (e: Exception) {
                throw ChatBackendException(0, ChatRuntimeRules.ERROR_PARSE, retryable = true)
            }
        }

    override suspend fun deleteMessage(roomId: String, messageId: String) {
        try {
            api.deleteMessage(roomId, messageId)
        } catch (e: Exception) {
            throw mapException(e)
        }
    }

    override suspend fun search(roomId: String, query: String): List<ChatSearchHit> {
        return try {
            api.search(roomId, query).map { m ->
                ChatSearchHit(
                    id = m.id,
                    nickname = m.nickname,
                    kind = m.kind,
                    snippet = m.text,
                    filename = m.filename,
                    createdAt = m.created,
                    mine = m.mine,
                )
            }
        } catch (e: Exception) {
            throw mapException(e)
        }
    }

    override suspend fun joinRoom(roomId: String, password: String) {
        try {
            val room = api.joinRoom(roomId, password)
            try {
                val name = room.name.ifBlank { roomName(roomId) }
                store.touchRoom(roomId, name, password)
            } catch (_: Exception) {
            }
        } catch (e: Exception) {
            throw mapException(e)
        }
    }

    override suspend fun markRead(roomId: String, messageId: String?) {
        try {
            store.markRead(roomId)
        } catch (_: Exception) {
        }
    }

    override fun openSocket(roomId: String, listener: ChatSocketListener): ChatSocketHandle {
        val ws = api.openSocket(roomId, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                listener.onOpen()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val obj = try { JSONObject(text) } catch (_: Exception) { return }
                when (str(obj, "type")) {
                    "ready" -> listener.onReady()
                    "message" -> obj.optJSONObject("message")?.let { m ->
                        listener.onMessage(toItemFromJson(m, roomId, sessionIdSync()))
                    }
                    "deleted" -> str(obj, "id").takeIf { it.isNotBlank() }?.let { listener.onDeleted(it) }
                    "presence" -> {
                        val arr = obj.optJSONArray("members") ?: JSONArray()
                        val members = ArrayList<ChatMember>()
                        for (i in 0 until arr.length()) {
                            val m = arr.optJSONObject(i) ?: continue
                            val id = str(m, "id")
                            val nickname = str(m, "nickname")
                            if (id.isNotBlank() || nickname.isNotBlank()) {
                                members.add(ChatMember(id = id, nickname = nickname))
                            }
                        }
                        val count = obj.optInt("count", members.size).coerceAtLeast(0)
                        listener.onPresence(members, count)
                    }
                    "typing" -> listener.onTyping(str(obj, "id"), str(obj, "nickname"))
                    "pong" -> listener.onPong()
                    else -> Unit
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                try { webSocket.close(code, reason) } catch (_: Exception) {}
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                listener.onClosed(code, reason)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                listener.onFailure(
                    message = ChatRuntimeRules.ERROR_NETWORK,
                    retryable = true,
                    httpStatus = response?.code,
                )
            }
        })
        return object : ChatSocketHandle {
            override fun sendPing() {
                try { ws.send("ping") } catch (_: Exception) {}
            }

            override fun sendTyping() {
                try { ws.send("{\"type\":\"typing\"}") } catch (_: Exception) {}
            }

            override fun close(code: Int, reason: String) {
                try { ws.close(code, reason) } catch (_: Exception) {}
            }
        }
    }

    override fun isOnline(): Boolean = currentOnline(appContext)

    override fun observeNetwork(): Flow<Boolean> = callbackFlow {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm == null) {
            trySend(true)
            awaitClose { }
            return@callbackFlow
        }
        trySend(currentOnline(appContext))
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                trySend(currentOnline(appContext))
            }

            override fun onLost(network: Network) {
                trySend(currentOnline(appContext))
            }

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                trySend(currentOnline(appContext))
            }
        }
        try { cm.registerDefaultNetworkCallback(callback) } catch (_: Exception) {}
        awaitClose {
            try { cm.unregisterNetworkCallback(callback) } catch (_: Exception) {}
        }
    }.distinctUntilChanged()

    // ---------------------------------------------------------------- 解析/映射工具

    private fun mapException(e: Exception): ChatBackendException = when (e) {
        is ChatBackendException -> e
        is LegacyApiException -> {
            val msg = e.message.orEmpty()
            val status = e.code
            ChatBackendException(
                status = status,
                message = msg.ifBlank { ChatRuntimeRules.ERROR_GENERIC },
                retryable = status == 408 || status == 429 || status >= 500,
                authExpired = status == 401,
                authRequired = status == 403 && msg.contains("授权"),
            )
        }
        is IOException -> ChatBackendException(0, ChatRuntimeRules.ERROR_NETWORK, retryable = true)
        else -> ChatBackendException(0, ChatRuntimeRules.ERROR_PARSE, retryable = true)
    }

    private fun toItem(m: LegacyMessage, roomId: String, sid: String): ChatMessageItem {
        val deleted = m.deleted
        val mine = if (m.authorId.isNotBlank() && sid.isNotBlank()) m.authorId == sid else m.mine
        return ChatMessageItem(
            id = m.id,
            clientId = "",
            roomId = roomId,
            nickname = m.nickname,
            authorId = m.authorId,
            kind = m.kind,
            text = if (deleted) "" else m.text,
            mine = mine,
            createdAt = m.created,
            deleted = deleted,
            filename = if (deleted) "" else m.filename,
            mime = if (deleted) "" else m.mime,
            size = m.size,
            duration = m.duration,
            delivery = ChatDeliveryStatus.SYNCED,
        )
    }

    private fun toItemFromJson(o: JSONObject, roomId: String, sid: String): ChatMessageItem {
        val authorId = str(o, "authorId").ifBlank { str(o, "author") }
        val clientId = str(o, "clientId").ifBlank { str(o, "client_id") }
        val rawKind = str(o, "kind").ifBlank { "text" }
        val kind = if (rawKind in KNOWN_KINDS) rawKind else "text"
        val deleted = boolOf(o, "deleted")
        val mine = if (authorId.isNotBlank() && sid.isNotBlank()) authorId == sid else boolOf(o, "mine")
        return ChatMessageItem(
            id = str(o, "id"),
            clientId = clientId,
            roomId = roomId,
            nickname = str(o, "nickname"),
            authorId = authorId,
            kind = kind,
            text = if (deleted) "" else str(o, "text"),
            mine = mine,
            createdAt = longOf(o, "created"),
            deleted = deleted,
            filename = if (deleted) "" else str(o, "filename"),
            mime = if (deleted) "" else str(o, "mime"),
            size = longOf(o, "size"),
            duration = doubleOf(o, "duration"),
            delivery = ChatDeliveryStatus.SYNCED,
        )
    }

    private fun str(o: JSONObject?, key: String): String {
        val v = o?.opt(key) ?: return ""
        return if (v is String) v else ""
    }

    private fun longOf(o: JSONObject?, key: String): Long {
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

    private fun doubleOf(o: JSONObject?, key: String): Double {
        val v = o?.opt(key) ?: return 0.0
        return when (v) {
            is Number -> v.toDouble().let { if (it.isNaN() || it.isInfinite()) 0.0 else it }
            is String -> v.trim().toDoubleOrNull()?.let { if (it.isNaN() || it.isInfinite()) 0.0 else it } ?: 0.0
            else -> 0.0
        }
    }

    private fun boolOf(o: JSONObject?, key: String): Boolean {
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

    companion object {
        private val KNOWN_KINDS = setOf("text", "system", "image", "audio", "video", "file")

        private fun currentOnline(context: Context): Boolean {
            return try {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
                val network = cm.activeNetwork ?: return false
                val caps = cm.getNetworkCapabilities(network) ?: return false
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            } catch (_: Exception) {
                true
            }
        }
    }
}

/**
 * 兼容期装配入口（T7 可直接用）：
 * ```
 * val vm: ChatViewModel = viewModel(factory = LegacyChatRuntime.factory(context, roomId))
 * ```
 * 2.0 AppContainer/Repository 就绪后改用 T4 的 ChatBackend 适配器。
 */
@Deprecated("2.0 正式运行时请使用 RepositoryChatRuntime（绑定 T4 ChatRepository）；本入口仅用于旧 Api 基线兼容/回滚对照")
object LegacyChatRuntime {
    fun createController(context: Context): ChatController {
        val app = context.applicationContext
        return ChatRuntimeController(
            backend = LegacyChatBackend(app),
            draftStore = PrefsChatDraftStore(app),
        )
    }

    fun factory(context: Context, roomId: String): ViewModelProvider.Factory =
        ChatViewModel.factory(createController(context), roomId)

    fun createViewModel(context: Context, roomId: String): ChatViewModel =
        ChatViewModel(createController(context), roomId)
}
