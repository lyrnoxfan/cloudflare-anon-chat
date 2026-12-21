package com.lyrnox.qingliao.feature.media

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Collections

/**
 * 上传状态模型。
 * - `RequestingTicket` / `Confirming` 表示不确定进度（fraction = null）。
 * - `Uploading.fraction` 在 totalBytes > 0 时确定，否则为 null（不确定进度）。
 * - `Failed.retryable` 为 true 时可调用 `retry()`；`Failed.uploadId != null` 表示 PUT 已成功、仅 confirm 未完成。
 */
sealed interface UploadState {
    data object Idle : UploadState
    data class Rejected(val message: String) : UploadState
    data class RequestingTicket(val filename: String, val totalBytes: Long) : UploadState
    data class Uploading(
        val uploadId: String,
        val filename: String,
        val bytesSent: Long,
        val totalBytes: Long,
    ) : UploadState {
        val fraction: Float?
            get() = if (totalBytes > 0L) {
                (bytesSent.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            } else {
                null
            }
    }

    data class Confirming(
        val uploadId: String,
        val filename: String,
        val totalBytes: Long,
    ) : UploadState
    data class Uploaded(
        val uploadId: String,
        val messageId: String,
        val clientId: String,
    ) : UploadState
    data class Failed(
        val message: String,
        val retryable: Boolean,
        val kind: UploadErrorKind,
        val uploadId: String? = null,
    ) : UploadState
    data class Cancelled(val filename: String) : UploadState
}

/**
 * 单任务附件上传控制器：校验 → POST upload → PUT（进度/可取消）→ POST confirm-upload。
 *
 * - 同时只允许一个上传任务；`upload()` 在忙时返回 false。
 * - 取消：取消协程（传输层需 cancel OkHttp Call）并尽力 `cancelUpload`，状态立即为 `Cancelled`。
 * - 失败：PUT 阶段失败尽力 `cancelUpload`；confirm 阶段失败保留 uploadId，`retry()` 直接重试 confirm。
 * - 不修改本地文件；上传成功/取消后的缓存清理由 Repository/Outbox 负责。
 */
class AttachmentUploadController(
    private val transport: AttachmentUploadTransport,
    private val scope: CoroutineScope,
    /** 独立于页面/ViewModel 生命周期的清理作用域：页面销毁后仍能完成 cancel-upload。 */
    private val applicationScope: CoroutineScope = sharedApplicationScope,
) {
    private val _state = MutableStateFlow<UploadState>(UploadState.Idle)
    val state: StateFlow<UploadState> = _state.asStateFlow()

    private var job: Job? = null
    private var lastRoomId: String? = null
    private var lastCandidate: UploadCandidate? = null
    private var confirmOnlyUploadId: String? = null
    private var activeUploadId: String? = null
    private var activeRoomId: String? = null
    private val cancelledUploadIds: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    val isBusy: Boolean
        get() = job?.isActive == true

    /** 开始上传；已有任务进行中时返回 false。 */
    fun upload(roomId: String, candidate: UploadCandidate): Boolean {
        if (isBusy) return false
        lastRoomId = roomId
        lastCandidate = candidate
        confirmOnlyUploadId = null
        job = scope.launch { runUpload(roomId, candidate, confirmUploadId = null) }
        return true
    }

    /**
     * 重试上一次失败任务。
     * 若失败发生在 confirm 阶段（PUT 已完成），直接重试 confirm-upload（同一 uploadId）；
     * 否则重走 upload → PUT → confirm；`newClientId` 用于 410/409 后按契约重建任务。
     */
    fun retry(newClientId: String? = null): Boolean {
        if (isBusy) return false
        val roomId = lastRoomId ?: return false
        val candidate = lastCandidate ?: return false
        val effective = if (newClientId != null) candidate.copy(clientId = newClientId) else candidate
        lastCandidate = effective
        val confirmId = if (newClientId == null) confirmOnlyUploadId else null
        if (confirmId == null) confirmOnlyUploadId = null
        job = scope.launch { runUpload(roomId, effective, confirmUploadId = confirmId) }
        return true
    }

    /** 取消当前任务；状态立即变为 Cancelled，并尽力通知服务端 cancel-upload。 */
    fun cancel() {
        val running = job
        if (running == null || !running.isActive) return
        running.cancel()
        job = null
        val uploadId = activeUploadId
        val roomId = activeRoomId
        activeUploadId = null
        activeRoomId = null
        confirmOnlyUploadId = null
        val filename = lastCandidate?.filename.orEmpty()
        _state.value = UploadState.Cancelled(filename)
        if (uploadId != null && roomId != null) {
            launchBestEffortCancel(roomId, uploadId)
        }
    }

    /** 释放：取消任务（不改变外部已观察到的最终态）。 */
    fun close() {
        val running = job
        job = null
        if (running != null && running.isActive) {
            running.cancel()
            val uploadId = activeUploadId
            val roomId = activeRoomId
            activeUploadId = null
            activeRoomId = null
            if (uploadId != null && roomId != null) {
                // 页面 scope 可能随 close() 一起被取消，清理必须落在独立 applicationScope。
                launchBestEffortCancel(roomId, uploadId)
            }
        }
    }

    fun reset() {
        if (isBusy) return
        _state.value = UploadState.Idle
        confirmOnlyUploadId = null
    }

    private suspend fun runUpload(
        roomId: String,
        candidate: UploadCandidate,
        confirmUploadId: String?,
    ) {
        val file = candidate.file
        val actualSize = if (file.isFile) file.length() else 0L
        val requestedKind = if (candidate.kind == MediaKinds.AUDIO) MediaKinds.AUDIO else null
        val check = if (!file.isFile || !file.canRead() || actualSize <= 0L) {
            AttachmentCheck.Invalid(AttachmentErrorKind.UNREADABLE, "无法读取文件")
        } else {
            AttachmentValidator.validate(
                filename = candidate.filename,
                mime = candidate.mime,
                size = actualSize,
                requestedKind = requestedKind,
                durationSeconds = candidate.duration,
            )
        }
        if (check is AttachmentCheck.Invalid) {
            _state.value = UploadState.Rejected(check.message)
            return
        }
        val validated = (check as AttachmentCheck.Valid).attachment
        val filename = validated.filename
        val size = validated.size
        val mime = validated.mime
        val kind = validated.kind

        var ticketId: String? = confirmUploadId
        var putCompleted = confirmUploadId != null
        var cancelOnFailure = false
        try {
            if (confirmUploadId == null) {
                _state.value = UploadState.RequestingTicket(filename, size)
                val ticket = transport.createUpload(
                    roomId = roomId,
                    clientId = candidate.clientId,
                    size = size,
                    mime = mime,
                    filename = filename,
                    kind = kind,
                    duration = candidate.duration.takeIf { it > 0.0 },
                )
                if (ticket.id.isBlank() || ticket.url.isBlank()) {
                    throw UploadTransportException(
                        UploadErrorKind.SERVER,
                        retryable = true,
                        userMessage = "上传授权失败，请重试",
                    )
                }
                ticketId = ticket.id
                activeUploadId = ticket.id
                activeRoomId = roomId
                cancelOnFailure = true
                _state.value = UploadState.Uploading(ticket.id, filename, 0L, size)
                transport.putUpload(ticket.url, file, mime, size) { bytesSent ->
                    val clamped = bytesSent.coerceIn(0L, size)
                    val current = _state.value
                    if (current is UploadState.Uploading && current.uploadId == ticket.id) {
                        _state.value = current.copy(bytesSent = clamped)
                    }
                }
                putCompleted = true
                cancelOnFailure = false
                _state.value = UploadState.Confirming(ticket.id, filename, size)
            } else {
                _state.value = UploadState.Confirming(confirmUploadId, filename, size)
            }

            val result = transport.confirmUpload(roomId, ticketId ?: error("missing upload id"))
            activeUploadId = null
            activeRoomId = null
            confirmOnlyUploadId = null
            _state.value = UploadState.Uploaded(
                uploadId = ticketId ?: "",
                messageId = result.messageId,
                clientId = candidate.clientId,
            )
        } catch (ce: CancellationException) {
            // cancel()/close() 已在调用方尽力发起 cancel-upload；此处仅在非用户取消（如 scope 被取消）时补发一次。
            if (ticketId != null && !putCompleted && _state.value !is UploadState.Cancelled) {
                launchBestEffortCancel(roomId, ticketId)
            }
            activeUploadId = null
            activeRoomId = null
            if (_state.value !is UploadState.Cancelled) {
                _state.value = UploadState.Cancelled(filename)
            }
            throw ce
        } catch (t: Throwable) {
            activeUploadId = null
            activeRoomId = null
            val error = mapUploadError(t)
            if (cancelOnFailure && ticketId != null && !putCompleted) {
                bestEffortCancel(roomId, ticketId)
            }
            if (putCompleted && ticketId != null && error.kind !in TERMINAL_ERRORS) {
                confirmOnlyUploadId = ticketId
                _state.value = UploadState.Failed(
                    message = error.userMessage,
                    retryable = true,
                    kind = error.kind,
                    uploadId = ticketId,
                )
            } else {
                confirmOnlyUploadId = null
                _state.value = UploadState.Failed(
                    message = error.userMessage,
                    retryable = error.retryable,
                    kind = error.kind,
                    uploadId = null,
                )
            }
        }
    }

    /** 同一 uploadId 的 cancel-upload 最多发送一次（成功/失败/取消路径去重）。 */
    private fun claimCancel(uploadId: String): Boolean = cancelledUploadIds.add(uploadId)

    private fun launchBestEffortCancel(roomId: String, uploadId: String) {
        if (!claimCancel(uploadId)) return
        applicationScope.launch {
            withContext(NonCancellable) {
                try {
                    transport.cancelUpload(roomId, uploadId)
                } catch (_: Exception) {
                }
            }
        }
    }

    private suspend fun bestEffortCancel(roomId: String, uploadId: String) {
        if (!claimCancel(uploadId)) return
        try {
            transport.cancelUpload(roomId, uploadId)
        } catch (_: Exception) {
        }
    }

    private fun mapUploadError(t: Throwable): UploadTransportException = when (t) {
        is UploadTransportException -> t
        else -> UploadTransportException(
            kind = UploadErrorKind.NETWORK,
            retryable = true,
            userMessage = "网络不可用，请检查连接后重试",
            cause = t,
        )
    }

    private companion object {
        val sharedApplicationScope: CoroutineScope =
            CoroutineScope(SupervisorJob() + Dispatchers.IO)

        val TERMINAL_ERRORS = setOf(
            UploadErrorKind.PAYLOAD_TOO_LARGE,
            UploadErrorKind.UNSUPPORTED_MEDIA_TYPE,
            UploadErrorKind.EXPIRED,
            UploadErrorKind.CONFLICT,
            UploadErrorKind.UNAUTHORIZED,
            UploadErrorKind.FORBIDDEN,
            UploadErrorKind.NOT_FOUND,
            UploadErrorKind.BAD_REQUEST,
        )
    }
}
