package com.lyrnox.qingliao.core.network

import kotlinx.coroutines.flow.SharedFlow
import java.io.File

/** 轻聊 HTTP / WebSocket 客户端接口（只做传输/解析/错误分类，不做重连与业务状态）。 */
interface QingliaoApi {
    /** 仅 SessionExpired；HTTP 401 时发出（getSession 的 401 除外）。 */
    val events: SharedFlow<ApiEvent>

    suspend fun getSession(): ApiSession?
    suspend fun createSession(nickname: String): ApiSession
    suspend fun createRoom(name: String, password: String): ApiRoom
    suspend fun joinRoom(roomId: String, password: String): ApiRoom
    suspend fun roomState(roomId: String): ApiRoom
    suspend fun history(roomId: String, before: String? = null): ApiHistoryPage
    suspend fun sendMessage(roomId: String, text: String, clientId: String): ApiMessage
    suspend fun deleteMessage(roomId: String, messageId: String)
    suspend fun search(roomId: String, query: String): List<ApiSearchHit>

    suspend fun createUpload(roomId: String, request: UploadRequest): UploadTicket
    suspend fun putUpload(
        url: String,
        file: File,
        mime: String,
        size: Long,
        onProgress: (bytesSent: Long) -> Unit = {},
    )

    suspend fun confirmUpload(roomId: String, uploadId: String): ApiMessage
    suspend fun cancelUpload(roomId: String, uploadId: String)

    suspend fun resolveDownloadUrl(roomId: String, messageId: String): String
    suspend fun download(
        url: String,
        dest: File,
        range: LongRange? = null,
        onProgress: (bytesRead: Long) -> Unit = {},
    ): File

    fun openSocket(roomId: String, listener: ChatSocketListener): ChatSocket
    fun clearAuth()
}
