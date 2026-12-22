package com.lyrnox.qingliao

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.lyrnox.qingliao.core.network.ApiClient
import com.lyrnox.qingliao.core.network.ApiConstants
import com.lyrnox.qingliao.core.network.ApiException as NetApiException
import com.lyrnox.qingliao.core.network.ApiMessage
import com.lyrnox.qingliao.core.network.QingliaoApi as CoreQingliaoApi
import com.lyrnox.qingliao.core.network.UploadRequest
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject

/**
 * 1.x 兼容门面：旧方法签名/返回类型保持不变（MainViewModel 与基线测试继续可用），
 * 内部委托 `core.network.ApiClient`。新代码直接使用 core.network.QingliaoApi。
 */
class QingliaoApi(context: Context) {
    companion object {
        const val BASE = ApiConstants.BASE
    }

    private val appContext = context.applicationContext
    private val coreApi = ApiClient(appContext)
    private val mediaCache = object : LinkedHashMap<String, ByteArray>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?): Boolean = size > 24
    }

    /** 共享 OkHttpClient（旧代码用于直接发请求/WS）。 */
    val client: OkHttpClient = coreApi.okHttpClient

    private suspend fun <T> legacy(block: suspend () -> T): T = try {
        block()
    } catch (e: NetApiException) {
        throw ApiException(e.status, e.message)
    }

    fun clearMediaCache() {
        synchronized(mediaCache) { mediaCache.clear() }
    }

    /** 清除本地会话 cookie（切换身份）。 */
    fun clearAuth() {
        coreApi.clearAuth()
    }

    suspend fun getSession(): SessionInfo? = legacy {
        coreApi.getSession()?.let { SessionInfo(it.id, it.nickname) }
    }

    suspend fun createSession(nickname: String): SessionInfo = legacy {
        val s = coreApi.createSession(nickname)
        SessionInfo(s.id, s.nickname)
    }

    suspend fun createRoom(name: String, password: String, customRoomId: String? = null): RoomInfo = legacy {
        val r = if (customRoomId.isNullOrBlank()) coreApi.createRoom(name, password)
        else coreApi.createRoomWithId(name, password, customRoomId.trim())
        RoomInfo(r.id, r.name, r.kind)
    }

    suspend fun joinRoom(roomId: String, password: String): RoomInfo = legacy {
        val r = coreApi.joinRoom(roomId, password)
        RoomInfo(r.id, r.name, r.kind)
    }

    suspend fun roomState(roomId: String): RoomInfo = legacy {
        val r = coreApi.roomState(roomId)
        RoomInfo(r.id, r.name, r.kind)
    }

    suspend fun history(roomId: String, before: String? = null): HistoryPage = legacy {
        val page = coreApi.history(roomId, before)
        HistoryPage(page.messages.map { toLegacyMessage(it) }, page.next)
    }

    suspend fun sendMessage(roomId: String, text: String): ChatMessage = legacy {
        val msg = coreApi.sendMessage(roomId, text, UUID.randomUUID().toString())
        toLegacyMessage(msg)
    }

    suspend fun deleteMessage(roomId: String, messageId: String) = legacy {
        coreApi.deleteMessage(roomId, messageId)
    }

    suspend fun search(roomId: String, q: String): List<ChatMessage> = legacy {
        coreApi.search(roomId, q).map { hit ->
            ChatMessage(
                id = hit.id,
                nickname = hit.nickname,
                kind = hit.kind,
                text = hit.snippet,
                created = hit.created,
                mine = hit.mine,
            )
        }
    }

    /** 附件上传：POST upload -> PUT bytes -> POST confirm-upload（与现有后端接口一致）。 */
    suspend fun uploadMessage(
        roomId: String,
        uri: Uri,
        kind: String? = null,
        displayName: String? = null,
        mimeOverride: String? = null,
        duration: Double? = null,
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
        } catch (_: Exception) {
            // 查询失败时使用默认名。
        }
        if (localFile != null && size <= 0) size = localFile.length()
        val mime = (mimeOverride ?: cr.getType(uri) ?: "application/octet-stream").take(100)
        if (name.length > 180) name = name.substring(0, 180)

        var tempFile: File? = null
        try {
            val file: File = if (localFile != null) {
                localFile
            } else {
                val dir = File(appContext.cacheDir, "legacy_upload")
                if (!dir.exists()) dir.mkdirs()
                val tmp = File(dir, UUID.randomUUID().toString())
                val input = cr.openInputStream(uri) ?: throw Exception("无法读取文件")
                input.use { src ->
                    tmp.outputStream().use { dst -> src.copyTo(dst) }
                }
                tempFile = tmp
                tmp
            }
            val actualSize = if (size > 0) size else file.length()
            if (!file.isFile || actualSize <= 0L) throw Exception("文件为空")
            val clientId = UUID.randomUUID().toString()
            val ticket = legacy {
                coreApi.createUpload(
                    roomId,
                    UploadRequest(
                        clientId = clientId,
                        size = actualSize,
                        mime = mime,
                        filename = name,
                        kind = kind,
                        duration = duration,
                    ),
                )
            }
            var confirmed = false
            try {
                legacy { coreApi.putUpload(ticket.url, file, mime, actualSize) }
                val msg = legacy { coreApi.confirmUpload(roomId, ticket.id) }
                confirmed = true
                toLegacyMessage(msg)
            } finally {
                if (!confirmed) {
                    try {
                        coreApi.cancelUpload(roomId, ticket.id)
                    } catch (_: Exception) {
                        // 取消失败由服务端 sweeper 兜底。
                    }
                }
            }
        } finally {
            tempFile?.delete()
        }
    }

    /** 下载消息媒体（图片显示用）；返回 null 表示失败。 */
    suspend fun loadMedia(roomId: String, messageId: String): ByteArray? = withContext(Dispatchers.IO) {
        val key = "$roomId/$messageId"
        synchronized(mediaCache) { mediaCache[key]?.let { return@withContext it } }
        var tmp: File? = null
        try {
            val url = legacy { coreApi.resolveDownloadUrl(roomId, messageId) }
            val dir = File(appContext.cacheDir, "legacy_media")
            if (!dir.exists()) dir.mkdirs()
            val dest = File(dir, UUID.randomUUID().toString())
            tmp = dest
            legacy { coreApi.download(url, dest) }
            val data = dest.readBytes()
            synchronized(mediaCache) { mediaCache[key] = data }
            data
        } catch (_: Exception) {
            null
        } finally {
            try {
                tmp?.delete()
            } catch (_: Exception) {
                // 忽略。
            }
        }
    }

    fun openSocket(roomId: String, listener: WebSocketListener): WebSocket {
        val ws = BASE.replaceFirst("https://", "wss://") + "/api/r/$roomId/ws"
        val req = Request.Builder().url(ws).header("Origin", BASE).build()
        return client.newWebSocket(req, listener)
    }

    /** 保留 1.3.3 解析行为（含 null→"null" 兼容怪癖），供基线测试与旧调用方使用。 */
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
        duration = o.optDouble("duration", 0.0),
    )

    private fun toLegacyMessage(m: ApiMessage): ChatMessage = ChatMessage(
        id = m.id,
        nickname = m.nickname,
        authorId = m.authorId,
        kind = m.kind,
        text = m.text,
        mine = m.mine,
        created = m.created,
        deleted = m.deleted,
        filename = m.filename,
        mime = m.mime,
        size = m.size,
        duration = m.duration,
    )
}
