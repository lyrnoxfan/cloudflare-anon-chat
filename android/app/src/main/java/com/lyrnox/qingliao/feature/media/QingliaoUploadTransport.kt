package com.lyrnox.qingliao.feature.media

import com.lyrnox.qingliao.core.network.ApiErrorKind
import com.lyrnox.qingliao.core.network.ApiException
import com.lyrnox.qingliao.core.network.QingliaoApi
import com.lyrnox.qingliao.core.network.UploadRequest
import kotlinx.coroutines.CancellationException
import java.io.File

/**
 * 把 T4 的 `QingliaoApi` 适配为 [AttachmentUploadTransport]：
 * POST /api/r/{roomId}/upload → PUT 票据 URL（流式+可取消）→ POST /confirm-upload/{uploadId}，
 * 失败时尽力 POST /cancel-upload/{uploadId}。错误统一映射为用户文案，不泄露 URL/状态码/异常串。
 */
class QingliaoUploadTransport(
    private val api: QingliaoApi,
) : AttachmentUploadTransport {

    override suspend fun createUpload(
        roomId: String,
        clientId: String,
        size: Long,
        mime: String,
        filename: String,
        kind: String?,
        duration: Double?,
    ): UploadTicketInfo {
        try {
            val ticket = api.createUpload(
                roomId,
                UploadRequest(
                    clientId = clientId,
                    size = size,
                    mime = mime,
                    filename = filename,
                    kind = kind,
                    duration = duration,
                ),
            )
            return UploadTicketInfo(
                id = ticket.id,
                url = ticket.url,
                mime = ticket.mime,
                expires = ticket.expires,
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            throw mapApiError(t)
        }
    }

    override suspend fun putUpload(
        url: String,
        file: File,
        mime: String,
        size: Long,
        onProgress: (bytesSent: Long) -> Unit,
    ) {
        try {
            api.putUpload(url, file, mime, size) { bytesSent -> onProgress(bytesSent) }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            throw mapApiError(t)
        }
    }

    override suspend fun confirmUpload(roomId: String, uploadId: String): UploadedAttachmentInfo {
        try {
            val message = api.confirmUpload(roomId, uploadId)
            return UploadedAttachmentInfo(
                messageId = message.id,
                clientId = message.clientId,
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            throw mapApiError(t)
        }
    }

    override suspend fun cancelUpload(roomId: String, uploadId: String) {
        try {
            api.cancelUpload(roomId, uploadId)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            // 取消失败可忽略，服务端 sweeper 兜底。
        }
    }

    companion object {
        /** 将 ApiException 映射为可重试标记与用户可见文案（与 ARCHITECTURE §5.3 一致）。 */
        fun mapApiError(t: Throwable): UploadTransportException {
            if (t is UploadTransportException) return t
            if (t is ApiException) {
                val kind = when (t.kind) {
                    ApiErrorKind.UNAUTHORIZED -> UploadErrorKind.UNAUTHORIZED
                    ApiErrorKind.FORBIDDEN -> UploadErrorKind.FORBIDDEN
                    ApiErrorKind.NOT_FOUND -> UploadErrorKind.NOT_FOUND
                    ApiErrorKind.CONFLICT -> UploadErrorKind.CONFLICT
                    ApiErrorKind.GONE -> UploadErrorKind.EXPIRED
                    ApiErrorKind.PAYLOAD_TOO_LARGE -> UploadErrorKind.PAYLOAD_TOO_LARGE
                    ApiErrorKind.UNSUPPORTED_MEDIA_TYPE -> UploadErrorKind.UNSUPPORTED_MEDIA_TYPE
                    ApiErrorKind.RATE_LIMITED -> UploadErrorKind.RATE_LIMITED
                    ApiErrorKind.BAD_REQUEST -> UploadErrorKind.BAD_REQUEST
                    ApiErrorKind.SERVER -> UploadErrorKind.SERVER
                    ApiErrorKind.NETWORK -> UploadErrorKind.NETWORK
                    ApiErrorKind.TIMEOUT -> UploadErrorKind.TIMEOUT
                    ApiErrorKind.PARSE -> UploadErrorKind.PARSE
                    ApiErrorKind.CANCELLED -> throw CancellationException("upload cancelled")
                }
                val message = when (kind) {
                    UploadErrorKind.UNAUTHORIZED -> "会话已过期，请重新输入昵称"
                    UploadErrorKind.FORBIDDEN -> "房间口令已失效，请重新输入口令"
                    UploadErrorKind.NOT_FOUND -> "房间不存在或已删除"
                    UploadErrorKind.CONFLICT -> "消息状态已变化，已重新同步"
                    UploadErrorKind.EXPIRED -> "上传已过期，请重新选择文件"
                    UploadErrorKind.PAYLOAD_TOO_LARGE -> AttachmentLimits.SIZE_LIMIT_MESSAGE
                    UploadErrorKind.UNSUPPORTED_MEDIA_TYPE -> AttachmentLimits.UNSUPPORTED_MEDIA_MESSAGE
                    UploadErrorKind.RATE_LIMITED -> "操作过于频繁，请稍后再试"
                    UploadErrorKind.BAD_REQUEST -> "上传失败，请重新选择文件"
                    UploadErrorKind.SERVER -> "服务暂时不可用，请稍后重试"
                    UploadErrorKind.NETWORK, UploadErrorKind.TIMEOUT -> "网络不可用，请检查连接后重试"
                    UploadErrorKind.PARSE -> "数据解析失败，请重试"
                    UploadErrorKind.UNKNOWN -> "上传失败，请重试"
                }
                val retryable = kind in setOf(
                    UploadErrorKind.NETWORK,
                    UploadErrorKind.TIMEOUT,
                    UploadErrorKind.SERVER,
                    UploadErrorKind.RATE_LIMITED,
                    UploadErrorKind.PARSE,
                    UploadErrorKind.UNKNOWN,
                )
                return UploadTransportException(kind, retryable, message, t)
            }
            return UploadTransportException(
                UploadErrorKind.NETWORK,
                retryable = true,
                userMessage = "网络不可用，请检查连接后重试",
                cause = t,
            )
        }
    }
}
