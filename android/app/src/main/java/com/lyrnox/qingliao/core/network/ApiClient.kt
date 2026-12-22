package com.lyrnox.qingliao.core.network

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.BufferedSink
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** OkHttp 实现：共享单一 client，只做 HTTP/WS/解析/错误分类。 */
class ApiClient(
    context: Context,
    private val baseUrl: String = ApiConstants.BASE,
    private val cookieStore: SessionCookieStore = SessionCookieStore(context),
) : QingliaoApi {
    private val jsonMedia: MediaType = "application/json; charset=utf-8".toMediaTypeOrNull()!!
    private val _events = MutableSharedFlow<ApiEvent>(extraBufferCapacity = 8)
    override val events: SharedFlow<ApiEvent> = _events.asSharedFlow()

    /** 旧兼容门面/WS 共用同一个 OkHttpClient。 */
    val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .cookieJar(cookieStore)
        .build()

    private fun url(path: String): String = baseUrl.trimEnd('/') + path

    private fun absoluteUrl(raw: String): String {
        if (raw.startsWith("http://") || raw.startsWith("https://")) return raw
        return baseUrl.trimEnd('/') + if (raw.startsWith("/")) raw else "/$raw"
    }

    private fun defaultMessage(status: Int): String = when (status) {
        401 -> ApiErrorMessages.SESSION_EXPIRED_MESSAGE
        403 -> "没有权限执行此操作"
        404 -> ApiErrorMessages.ROOM_NOT_FOUND_MESSAGE
        409 -> "消息状态已变化，已重新同步"
        410 -> "上传已过期，请重新选择文件"
        413 -> "文件超过该类型的大小限制"
        415 -> "不支持的文件类型"
        429 -> ApiErrorMessages.RATE_LIMITED_MESSAGE
        in 500..599 -> ApiErrorMessages.SERVER_MESSAGE
        else -> "请求失败"
    }

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation {
            try {
                cancel()
            } catch (_: Throwable) {
                // 已结束的调用忽略取消。
            }
        }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!cont.isCancelled) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                if (cont.isCancelled) {
                    response.close()
                } else {
                    cont.resume(response)
                }
            }
        })
    }

    private fun mapIo(e: Throwable): ApiException = when (e) {
        is SocketTimeoutException -> ApiException(0, ApiErrorMessages.NETWORK_MESSAGE, ApiErrorKind.TIMEOUT)
        is IOException -> ApiException(0, ApiErrorMessages.NETWORK_MESSAGE, ApiErrorKind.NETWORK)
        else -> ApiException(0, ApiErrorMessages.NETWORK_MESSAGE, ApiErrorKind.NETWORK)
    }

    private suspend fun executeJson(
        method: String,
        path: String,
        body: JSONObject? = null,
        emitSessionExpired: Boolean = true,
        headers: Map<String, String> = emptyMap(),
    ): JSONObject {
        val builder = Request.Builder()
            .url(url(path))
            .header("Origin", ApiConstants.ORIGIN)
        for ((k, v) in headers) builder.header(k, v)
        when {
            method == "GET" -> builder.get()
            else -> builder.method(method, (body ?: JSONObject()).toString().toRequestBody(jsonMedia))
        }
        val request = builder.build()
        return try {
            val response = okHttpClient.newCall(request).await()
            response.use { resp ->
                val text = resp.body?.string() ?: ""
                val json = if (text.isBlank()) null else try {
                    JSONObject(text)
                } catch (_: Exception) {
                    null
                }
                if (!resp.isSuccessful) {
                    val message = ApiParser.optErrorMessage(json).ifBlank { defaultMessage(resp.code) }
                    val ex = classify(resp.code, message, resp.header("Retry-After"))
                    if (resp.code == 401 && emitSessionExpired) _events.tryEmit(ApiEvent.SessionExpired)
                    throw ex
                }
                json ?: throw ApiException(0, ApiErrorMessages.PARSE_MESSAGE, ApiErrorKind.PARSE)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            throw e
        } catch (e: SocketTimeoutException) {
            throw mapIo(e)
        } catch (e: IOException) {
            throw mapIo(e)
        }
    }

    override suspend fun getSession(): ApiSession? {
        return try {
            val j = executeJson("GET", "/api/session", emitSessionExpired = false)
            ApiParser.parseSession(j)
        } catch (e: ApiException) {
            if (e.status == 401) null else throw e
        }
    }

    override suspend fun createSession(nickname: String): ApiSession {
        val j = executeJson("POST", "/api/session", JSONObject().put("nickname", nickname))
        return ApiParser.parseSession(j)
    }

    override suspend fun createRoom(name: String, password: String): ApiRoom {
        val j = executeJson(
            "POST",
            "/api/rooms",
            JSONObject().put("name", name).put("password", password),
        )
        return ApiParser.parseRoom(j)
    }

    override suspend fun createRoomWithId(name: String, password: String, roomId: String): ApiRoom {
        val j = executeJson(
            "POST",
            "/api/rooms",
            JSONObject().put("name", name).put("password", password).put("roomId", roomId),
        )
        return ApiParser.parseRoom(j)
    }

    override suspend fun registerAccount(username: String, password: String, nickname: String): ApiSession {
        val j = executeJson(
            "POST",
            "/api/auth/register",
            JSONObject().put("username", username).put("password", password).put("nickname", nickname),
            emitSessionExpired = false,
        )
        return ApiParser.parseSession(j)
    }

    override suspend fun loginAccount(username: String, password: String): ApiSession {
        val j = executeJson(
            "POST",
            "/api/auth/login",
            JSONObject().put("username", username).put("password", password),
            emitSessionExpired = false,
        )
        return ApiParser.parseSession(j)
    }

    override suspend fun changePassword(current: String, next: String) {
        executeJson(
            "POST",
            "/api/auth/password",
            JSONObject().put("current", current).put("next", next),
        )
    }

    override suspend fun friendCode(): ApiFriendCode {
        val j = executeJson("POST", "/api/friend-code", JSONObject())
        val roomId = j.optString("roomId", "")
        val code = j.optString("code", "")
        if (roomId.isBlank() || code.isBlank()) {
            throw ApiException(0, ApiErrorMessages.PARSE_MESSAGE, ApiErrorKind.PARSE)
        }
        return ApiFriendCode(roomId = roomId, name = j.optString("name", ""), code = code)
    }

    override suspend fun joinRoom(roomId: String, password: String): ApiRoom {
        val j = executeJson(
            "POST",
            ApiConstants.roomPath(roomId, "join"),
            JSONObject().put("password", password),
        )
        return ApiParser.parseRoom(j, fallbackId = roomId)
    }

    override suspend fun roomState(roomId: String): ApiRoom {
        val j = executeJson("GET", ApiConstants.roomPath(roomId, "state"))
        val room = j.optJSONObject("room")
            ?: throw ApiException(0, ApiErrorMessages.PARSE_MESSAGE, ApiErrorKind.PARSE)
        return ApiParser.parseRoom(room, fallbackId = roomId)
    }

    override suspend fun history(roomId: String, before: String?): ApiHistoryPage {
        val query = if (before.isNullOrEmpty()) "" else "?before=" + ApiConstants.encodeQuery(before)
        val j = executeJson("GET", ApiConstants.roomPath(roomId, "history") + query)
        return ApiParser.parseHistoryPage(j)
    }

    override suspend fun sendMessage(roomId: String, text: String, clientId: String): ApiMessage {
        val j = executeJson(
            "POST",
            ApiConstants.roomPath(roomId, "send"),
            JSONObject().put("text", text).put("clientId", clientId),
        )
        val msg = j.optJSONObject("message")
            ?: throw ApiException(0, ApiErrorMessages.PARSE_MESSAGE, ApiErrorKind.PARSE)
        return ApiParser.parseMessage(msg)
    }

    override suspend fun deleteMessage(roomId: String, messageId: String) {
        executeJson(
            "POST",
            ApiConstants.roomPath(roomId, "delete/${ApiConstants.encodePath(messageId)}"),
        )
    }

    override suspend fun search(roomId: String, query: String): List<ApiSearchHit> {
        val j = executeJson(
            "GET",
            ApiConstants.roomPath(roomId, "search") + "?q=" + ApiConstants.encodeQuery(query),
        )
        return ApiParser.parseSearchHits(j)
    }

    override suspend fun createUpload(roomId: String, request: UploadRequest): UploadTicket {
        val body = JSONObject()
            .put("clientId", request.clientId)
            .put("size", request.size)
            .put("mime", request.mime)
            .put("filename", request.filename)
        if (request.kind != null) body.put("kind", request.kind)
        if (request.duration != null) body.put("duration", request.duration)
        val j = executeJson("POST", ApiConstants.roomPath(roomId, "upload"), body)
        val ticket = ApiParser.parseUploadTicket(j)
        return ticket.copy(url = absoluteUrl(ticket.url))
    }

    override suspend fun putUpload(
        url: String,
        file: File,
        mime: String,
        size: Long,
        onProgress: (bytesSent: Long) -> Unit,
    ) {
        val total = if (size > 0) size else file.length()
        if (!file.exists() || total <= 0) {
            throw ApiException(0, "文件不存在或为空", ApiErrorKind.BAD_REQUEST)
        }
        val media = mime.toMediaTypeOrNull() ?: "application/octet-stream".toMediaTypeOrNull()!!
        val requestBody = object : RequestBody() {
            override fun contentType(): MediaType = media
            override fun contentLength(): Long = total
            override fun writeTo(sink: BufferedSink) {
                var sent = 0L
                file.inputStream().use { input ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        sink.write(buf, 0, n)
                        sent += n
                        onProgress(sent)
                    }
                }
            }
        }
        val target = absoluteUrl(url)
        val request = Request.Builder()
            .url(target)
            .header("Origin", ApiConstants.ORIGIN)
            .put(requestBody)
            .build()
        try {
            val response = okHttpClient.newCall(request).await()
            response.use { resp ->
                if (!resp.isSuccessful) {
                    val text = try {
                        resp.body?.string() ?: ""
                    } catch (_: Exception) {
                        ""
                    }
                    val json = try {
                        JSONObject(text)
                    } catch (_: Exception) {
                        null
                    }
                    val msg = ApiParser.optErrorMessage(json).ifBlank { defaultMessage(resp.code) }
                    val ex = classify(resp.code, msg, resp.header("Retry-After"))
                    if (resp.code == 401 && target.startsWith(baseUrl)) {
                        _events.tryEmit(ApiEvent.SessionExpired)
                    }
                    throw ex
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            throw e
        } catch (e: IOException) {
            throw mapIo(e)
        }
    }

    override suspend fun confirmUpload(roomId: String, uploadId: String): ApiMessage {
        val j = executeJson(
            "POST",
            ApiConstants.roomPath(roomId, "confirm-upload/${ApiConstants.encodePath(uploadId)}"),
        )
        val msg = j.optJSONObject("message")
            ?: throw ApiException(0, ApiErrorMessages.PARSE_MESSAGE, ApiErrorKind.PARSE)
        return ApiParser.parseMessage(msg)
    }

    override suspend fun cancelUpload(roomId: String, uploadId: String) {
        executeJson(
            "POST",
            ApiConstants.roomPath(roomId, "cancel-upload/${ApiConstants.encodePath(uploadId)}"),
        )
    }

    override suspend fun callApi(roomId: String, op: String, body: JSONObject?, cap: String?): JSONObject {
        if (!op.startsWith("call-")) throw ApiException(0, "通话操作无效", ApiErrorKind.BAD_REQUEST)
        val headers = if (cap.isNullOrBlank()) emptyMap() else mapOf("x-call-cap" to cap)
        return if (body == null) {
            executeJson("GET", ApiConstants.roomPath(roomId, op), headers = headers)
        } else {
            executeJson("POST", ApiConstants.roomPath(roomId, op), body, headers = headers)
        }
    }

    override suspend fun resolveDownloadUrl(roomId: String, messageId: String): String {
        val j = executeJson(
            "GET",
            ApiConstants.roomPath(roomId, "download/${ApiConstants.encodePath(messageId)}"),
        )
        val raw = j.optString("url", "")
        if (raw.isBlank()) throw ApiException(0, ApiErrorMessages.PARSE_MESSAGE, ApiErrorKind.PARSE)
        return absoluteUrl(raw)
    }

    override suspend fun download(
        url: String,
        dest: File,
        range: LongRange?,
        onProgress: (bytesRead: Long) -> Unit,
    ): File {
        val target = absoluteUrl(url)
        val builder = Request.Builder().url(target).get()
        if (range != null) {
            val end = if (range.last == Long.MAX_VALUE) "" else range.last.toString()
            builder.header("Range", "bytes=${range.first}-$end")
        }
        val parent = dest.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        val tmp = File(parent, dest.name + ".part")
        try {
            val response = okHttpClient.newCall(builder.build()).await()
            response.use { resp ->
                if (!resp.isSuccessful) {
                    val text = try {
                        resp.body?.string() ?: ""
                    } catch (_: Exception) {
                        ""
                    }
                    val json = try {
                        JSONObject(text)
                    } catch (_: Exception) {
                        null
                    }
                    val msg = ApiParser.optErrorMessage(json).ifBlank { defaultMessage(resp.code) }
                    throw classify(resp.code, msg, resp.header("Retry-After"))
                }
                val body = resp.body
                    ?: throw ApiException(0, ApiErrorMessages.PARSE_MESSAGE, ApiErrorKind.PARSE)
                var read = 0L
                body.byteStream().use { input ->
                    FileOutputStream(tmp).use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            output.write(buf, 0, n)
                            read += n
                            onProgress(read)
                        }
                        output.flush()
                    }
                }
            }
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            return dest
        } catch (e: CancellationException) {
            tmp.delete()
            throw e
        } catch (e: ApiException) {
            tmp.delete()
            throw e
        } catch (e: IOException) {
            tmp.delete()
            throw mapIo(e)
        } catch (e: Throwable) {
            tmp.delete()
            throw e
        }
    }

    override fun openSocket(roomId: String, listener: ChatSocketListener): ChatSocket {
        val request = Request.Builder()
            .url(ApiConstants.wsUrl(roomId))
            .header("Origin", ApiConstants.ORIGIN)
            .build()
        val socketRef = AtomicReference<ChatSocket?>()
        val wsListener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                socketRef.get()?.let { listener.onOpen(it) }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val socket = socketRef.get() ?: return
                val event = ApiParser.socketEvent(text) ?: return
                listener.onEvent(socket, event)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                try {
                    webSocket.close(ApiConstants.CLOSE_NORMAL, null)
                } catch (_: Throwable) {
                    // 关闭握手异常由 onFailure/onClosed 处理。
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                socketRef.get()?.let { listener.onClosed(it, code, reason) }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val socket = socketRef.get() ?: return
                val status = response?.code
                val error = when {
                    status != null -> classify(status, defaultMessage(status), response.header("Retry-After"))
                    t is SocketTimeoutException -> ApiException(0, ApiErrorMessages.NETWORK_MESSAGE, ApiErrorKind.TIMEOUT)
                    t is IOException -> ApiException(0, ApiErrorMessages.NETWORK_MESSAGE, ApiErrorKind.NETWORK)
                    else -> ApiException(0, ApiErrorMessages.NETWORK_MESSAGE, ApiErrorKind.NETWORK)
                }
                if (status == 401) _events.tryEmit(ApiEvent.SessionExpired)
                listener.onFailure(socket, error, status)
            }
        }
        val webSocket = okHttpClient.newWebSocket(request, wsListener)
        val wrapped = OkHttpChatSocket(webSocket)
        socketRef.set(wrapped)
        return wrapped
    }

    override fun exportSessionCookie(): String? = cookieStore.exportRaw()

    override fun restoreSessionCookie(raw: String?): Boolean = cookieStore.importRaw(raw)

    override fun clearAuth() {
        cookieStore.clear()
    }

    private class OkHttpChatSocket(private val ws: WebSocket) : ChatSocket {
        private val typingLock = Any()
        private var lastTypingAt = 0L

        override fun sendPing(): Boolean = try {
            ws.send("ping")
        } catch (_: Throwable) {
            false
        }

        override fun sendTyping(): Boolean {
            val now = System.currentTimeMillis()
            synchronized(typingLock) {
                if (now - lastTypingAt < ApiConstants.TYPING_MIN_INTERVAL_MS) return true
                lastTypingAt = now
            }
            return try {
                ws.send("{\"type\":\"typing\"}")
            } catch (_: Throwable) {
                false
            }
        }

        override fun close(code: Int, reason: String) {
            try {
                ws.close(code, reason)
            } catch (_: Throwable) {
                // 已关闭忽略。
            }
        }
    }

    companion object {
        fun classify(status: Int, message: String, retryAfterHeader: String? = null): ApiException {
            val kind = when (status) {
                401 -> ApiErrorKind.UNAUTHORIZED
                403 -> ApiErrorKind.FORBIDDEN
                404 -> ApiErrorKind.NOT_FOUND
                409 -> ApiErrorKind.CONFLICT
                410 -> ApiErrorKind.GONE
                413 -> ApiErrorKind.PAYLOAD_TOO_LARGE
                415 -> ApiErrorKind.UNSUPPORTED_MEDIA_TYPE
                429 -> ApiErrorKind.RATE_LIMITED
                400 -> ApiErrorKind.BAD_REQUEST
                in 500..599 -> ApiErrorKind.SERVER
                else -> ApiErrorKind.BAD_REQUEST
            }
            val retryAfterMs = retryAfterHeader
                ?.trim()
                ?.toLongOrNull()
                ?.let { (it * 1000L).coerceIn(0L, ApiConstants.MAX_RETRY_AFTER_MS) }
            val fallback = when (status) {
                401 -> ApiErrorMessages.SESSION_EXPIRED_MESSAGE
                403 -> "没有权限执行此操作"
                404 -> ApiErrorMessages.ROOM_NOT_FOUND_MESSAGE
                409 -> "消息状态已变化，已重新同步"
                410 -> "上传已过期，请重新选择文件"
                413 -> "文件超过该类型的大小限制"
                415 -> "不支持的文件类型"
                429 -> ApiErrorMessages.RATE_LIMITED_MESSAGE
                in 500..599 -> ApiErrorMessages.SERVER_MESSAGE
                else -> "请求失败"
            }
            return ApiException(status, message.ifBlank { fallback }, kind, retryAfterMs)
        }
    }
}
