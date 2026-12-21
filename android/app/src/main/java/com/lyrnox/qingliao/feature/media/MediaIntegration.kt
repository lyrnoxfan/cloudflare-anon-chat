package com.lyrnox.qingliao.feature.media

import androidx.compose.runtime.Composable
import com.lyrnox.qingliao.data.model.MediaRef
import com.lyrnox.qingliao.data.model.PreparedAttachment

/** 把 T4 的领域模型映射为 feature/media 的请求/上传模型，保持跨层 API 清晰。 */
fun MediaRef.toViewerRequest(
    filename: String = "",
    mime: String = "",
    size: Long = 0L,
    durationSeconds: Double = 0.0,
): MediaViewerRequest = MediaViewerRequest(
    roomId = roomId,
    messageId = messageId,
    kind = kind,
    filename = filename,
    mime = mime,
    size = size,
    durationSeconds = durationSeconds,
)

fun PreparedAttachment.toUploadCandidate(): UploadCandidate = UploadCandidate(
    clientId = clientId,
    file = file,
    kind = kind,
    filename = filename,
    mime = mime,
    size = size,
    duration = duration,
)

/**
 * 与 ARCHITECTURE §3.6 对齐的 `MediaViewer(ref: MediaRef, onClose: () -> Unit)` 入口；
 * 可选携带文件名/MIME/大小/时长用于保存与分享命名。
 */
@Composable
fun MediaViewer(
    ref: MediaRef,
    onClose: () -> Unit,
    filename: String = "",
    mime: String = "",
    size: Long = 0L,
    durationSeconds: Double = 0.0,
    fileLoader: MediaFileLoader? = null,
) {
    MediaViewer(
        request = ref.toViewerRequest(filename, mime, size, durationSeconds),
        onClose = onClose,
        fileLoader = fileLoader,
    )
}
