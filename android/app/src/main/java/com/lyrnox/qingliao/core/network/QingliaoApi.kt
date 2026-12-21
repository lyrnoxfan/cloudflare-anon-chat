package com.lyrnox.qingliao.core.network

import kotlinx.coroutines.flow.SharedFlow
import org.json.JSONObject
import java.io.File

/** 轻聊 HTTP / WebSocket 客户端接口（只做传输/解析/错误分类，不做重连与业务状态）。 */
interface QingliaoApi {
    /** 仅 SessionExpired；HTTP 401 时发出（getSession 的 401 除外）。 */
    val events: SharedFlow<ApiEvent>

    suspend fun getSession(): ApiSession?
    suspend fun createSession(nickname: String): ApiSession
    suspend fun createRoom(name: String, password: String): ApiRoom
    suspend fun createRoomWithId(name: String, password: String, roomId: String): ApiRoom = createRoom(name, password)
    suspend fun registerAccount(username: String, password: String, nickname: String): ApiSession =
        throw ApiException(0, "当前环境不支持账号注册", ApiErrorKind.BAD_REQUEST)
    suspend fun loginAccount(username: String, password: String): ApiSession =
        throw ApiException(0, "当前环境不支持账号登录", ApiErrorKind.BAD_REQUEST)
    suspend fun changePassword(current: String, next: String): Unit =
        throw ApiException(0, "当前环境不支持修改密码", ApiErrorKind.BAD_REQUEST)
    suspend fun friendCode(): ApiFriendCode =
        throw ApiException(0, "当前环境不支持好友码", ApiErrorKind.BAD_REQUEST)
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

    /** 通话信令：op 为 call-state / call-start / call-join / call-publish 等；body 为 null 时 GET。 */
    suspend fun callApi(roomId: String, op: String, body: JSONObject? = null, cap: String? = null): JSONObject =
        throw ApiException(0, "当前环境不支持通话", ApiErrorKind.BAD_REQUEST)

    fun openSocket(roomId: String, listener: ChatSocketListener): ChatSocket
    fun exportSessionCookie(): String? = null
    fun restoreSessionCookie(raw: String?): Boolean = false
    fun clearAuth()
}
