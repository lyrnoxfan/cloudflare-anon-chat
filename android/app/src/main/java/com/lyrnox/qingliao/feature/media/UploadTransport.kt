package com.lyrnox.qingliao.feature.media

import java.io.File

/** 上传失败分类，与后端 HTTP 状态 / ApiErrorKind 对应。 */
enum class UploadErrorKind {
    NETWORK,
    TIMEOUT,
    SERVER,
    RATE_LIMITED,
    PAYLOAD_TOO_LARGE,
    UNSUPPORTED_MEDIA_TYPE,
    EXPIRED,
    CONFLICT,
    UNAUTHORIZED,
    FORBIDDEN,
    NOT_FOUND,
    BAD_REQUEST,
    PARSE,
    UNKNOWN,
}

/** 面向用户的上传错误：不携带 URL、cookie、口令或异常堆栈。 */
class UploadTransportException(
    val kind: UploadErrorKind,
    val retryable: Boolean,
    val userMessage: String,
    cause: Throwable? = null,
) : Exception(userMessage, cause)

data class UploadTicketInfo(
    val id: String,
    val url: String,
    val mime: String,
    val expires: Long,
)

data class UploadedAttachmentInfo(
    val messageId: String,
    val clientId: String = "",
)

/**
 * upload → PUT → confirm-upload 三步适配接口。
 * 由 `QingliaoUploadTransport`（core.network.QingliaoApi 适配）或测试 fake 实现。
 *
 * 约定：
 * - `putUpload` 必须支持协程取消（取消时 cancel 底层 OkHttp Call 并抛 CancellationException）。
 * - 票据 URL 不落盘、不写日志。
 * - `cancelUpload` 失败可忽略，服务端 sweeper 兜底。
 */
interface AttachmentUploadTransport {
    suspend fun createUpload(
        roomId: String,
        clientId: String,
        size: Long,
        mime: String,
        filename: String,
        kind: String?,
        duration: Double?,
    ): UploadTicketInfo

    suspend fun putUpload(
        url: String,
        file: File,
        mime: String,
        size: Long,
        onProgress: (bytesSent: Long) -> Unit,
    )

    suspend fun confirmUpload(roomId: String, uploadId: String): UploadedAttachmentInfo

    suspend fun cancelUpload(roomId: String, uploadId: String)
}

/** 待上传附件（由 PreparedAttachment 映射；file 已位于 cacheDir/outbox）。 */
data class UploadCandidate(
    val clientId: String,
    val file: File,
    val kind: String,
    val filename: String,
    val mime: String,
    val size: Long = 0L,
    val duration: Double = 0.0,
)
