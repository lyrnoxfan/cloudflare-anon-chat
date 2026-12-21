package com.lyrnox.qingliao.core.network

/** Wire 模型与错误模型（对应 docs/2.0/DATA-CONTRACT.md §1.5 / §2）。 */

data class ApiSession(
    val id: String,
    val nickname: String,
    val expires: Long = 0L,
    val account: String? = null,
)

data class ApiRoom(
    val id: String,
    val name: String,
    val kind: String = "private",
)

data class ApiFriendCode(
    val roomId: String,
    val name: String,
    val code: String,
)

data class ApiMessage(
    val id: String,
    val clientId: String = "",
    val nickname: String = "",
    val authorId: String = "",
    val kind: String = "text",
    val text: String = "",
    val mine: Boolean = false,
    val created: Long = 0L,
    val deleted: Boolean = false,
    val filename: String = "",
    val mime: String = "",
    val size: Long = 0L,
    val duration: Double = 0.0,
)

data class ApiHistoryPage(
    val messages: List<ApiMessage>,
    val next: String?,
)

data class ApiSearchHit(
    val id: String,
    val nickname: String,
    val authorId: String,
    val mine: Boolean,
    val kind: String,
    val snippet: String,
    val filename: String,
    val created: Long,
)

data class UploadRequest(
    val clientId: String,
    val size: Long,
    val mime: String,
    val filename: String,
    val kind: String? = null,
    val duration: Double? = null,
)

data class UploadTicket(
    val id: String,
    val url: String,
    val mime: String,
    val expires: Long,
)

enum class ApiErrorKind {
    UNAUTHORIZED,
    FORBIDDEN,
    NOT_FOUND,
    CONFLICT,
    GONE,
    PAYLOAD_TOO_LARGE,
    UNSUPPORTED_MEDIA_TYPE,
    RATE_LIMITED,
    BAD_REQUEST,
    SERVER,
    NETWORK,
    TIMEOUT,
    PARSE,
    CANCELLED,
}

class ApiException(
    val status: Int,
    override val message: String,
    val kind: ApiErrorKind,
    val retryAfterMs: Long? = null,
) : Exception(message) {
    val retryable: Boolean
        get() = kind == ApiErrorKind.NETWORK ||
            kind == ApiErrorKind.TIMEOUT ||
            kind == ApiErrorKind.SERVER ||
            kind == ApiErrorKind.RATE_LIMITED

    val isSessionExpired: Boolean
        get() = status == 401 || kind == ApiErrorKind.UNAUTHORIZED

    /** 仅用于房间授权过期（403 且 error 文案含“授权”）。其他 403 不触发续期。 */
    val isRoomAuthExpired: Boolean
        get() = status == 403 && message.contains("授权")
}

sealed interface ApiEvent {
    data object SessionExpired : ApiEvent
}

data class PresenceMember(
    val id: String,
    val nickname: String,
)

sealed interface ChatSocketEvent {
    data object Ready : ChatSocketEvent
    data class Presence(val members: List<PresenceMember>, val count: Int) : ChatSocketEvent
    data class Message(val message: ApiMessage) : ChatSocketEvent
    data class Deleted(val id: String) : ChatSocketEvent
    data class Typing(val id: String, val nickname: String) : ChatSocketEvent
    data object Pong : ChatSocketEvent
}

/** 发送失败统一错误模型：UI 只读 message/retryable/terminal，不解析裸异常。 */
data class SendFailure(
    val message: String,
    val kind: ApiErrorKind,
    val status: Int = 0,
    val retryable: Boolean,
    val terminal: Boolean,
)

/** 房间授权续期失败（口令错误/缺失/续期后仍 403），用于终止重连并提示输入口令。 */
class RoomAccessDeniedException(
    val roomId: String,
    override val message: String,
) : Exception(message)
