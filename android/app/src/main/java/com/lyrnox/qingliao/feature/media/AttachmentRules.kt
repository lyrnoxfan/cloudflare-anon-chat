package com.lyrnox.qingliao.feature.media

import java.util.Locale

/**
 * 媒体类型常量与后端 `mediaKind(mime, requestedKind)` 完全一致的判定规则。
 * 纯 JVM 代码，不依赖 Android API，便于单元测试。
 */
object MediaKinds {
    const val TEXT = "text"
    const val IMAGE = "image"
    const val AUDIO = "audio"
    const val VIDEO = "video"
    const val FILE = "file"
}

object AttachmentLimits {
    const val IMAGE_BYTES: Long = 10L * 1024 * 1024
    const val AUDIO_BYTES: Long = 10L * 1024 * 1024
    const val VIDEO_BYTES: Long = 100L * 1024 * 1024
    const val FILE_BYTES: Long = 50L * 1024 * 1024

    /** 流式复制的绝对硬上限，防止未知类型/未知大小文件无限写入。 */
    const val HARD_MAX_BYTES: Long = VIDEO_BYTES

    const val RECORDING_MAX_SECONDS: Double = 60.0
    const val FILENAME_MAX: Int = 180
    const val SAVE_FILENAME_MAX: Int = 80
    const val MIME_MAX: Int = 100
    const val CLIENT_ID_MAX: Int = 80
    const val MIN_RECORDING_BYTES: Long = 500L

    const val SIZE_LIMIT_MESSAGE = "文件超过大小限制（图片/语音 10 MB、视频 100 MB、文件 50 MB）"
    const val UNSUPPORTED_MEDIA_MESSAGE = "不支持的文件类型"
    const val EMPTY_FILE_MESSAGE = "文件为空"
    const val RECORDING_TOO_SHORT_MESSAGE = "录音时间太短"
    const val RECORDING_TOO_LONG_MESSAGE = "录音时间不能超过 60 秒"
    const val DEFAULT_MIME = "application/octet-stream"

    val AUDIO_MIMES: Set<String> = setOf(
        "audio/webm", "audio/ogg", "audio/mp4", "audio/mpeg", "audio/wav",
    )
    val IMAGE_MIMES: Set<String> = setOf(
        "image/png", "image/jpeg", "image/gif", "image/webp",
    )
    val VIDEO_MIMES: Set<String> = setOf(
        "video/mp4", "video/webm", "video/ogg", "video/quicktime",
    )
}

/** 与 `src/shared.ts` 的 mediaKind 规则一一对应。 */
object AttachmentRules {

    /** 规范化 MIME：去参数、去空白、小写，缺省 octet-stream，最长 100。 */
    fun normalizeMime(raw: String?): String {
        val base = raw.orEmpty().substringBefore(';').trim().lowercase(Locale.ROOT)
        if (base.isEmpty()) return AttachmentLimits.DEFAULT_MIME
        return base.take(AttachmentLimits.MIME_MAX)
    }

    /** 拒绝空名、`.`、`..` 与纯点号文件名，避免写入/分享到目录自身或上级。 */
    private fun isUnsafeName(name: String): Boolean {
        return name.isBlank() || name == "." || name == ".." || name.all { it == '.' }
    }

    /** 规范化文件名：去路径分隔符与控制字符、trim、最长 180。 */
    fun normalizeFilename(raw: String?, fallback: String = "file"): String {
        val cleaned = raw.orEmpty()
            .replace('\\', '/')
            .substringAfterLast('/')
            .filter { it >= ' ' && it != '\u007f' }
            .trim()
            .take(AttachmentLimits.FILENAME_MAX)
        return if (isUnsafeName(cleaned)) fallback else cleaned
    }

    /** 保存到本地时的文件名：去路径分隔符，过滤 `.`/`..`/纯点号名，截断 80。 */
    fun safeSaveName(raw: String?, fallback: String): String {
        val cleaned = raw.orEmpty()
            .replace('/', '_')
            .replace('\\', '_')
            .replace(Regex("[\\x00-\\x1f\\x7f]"), "")
            .trim()
            .take(AttachmentLimits.SAVE_FILENAME_MAX)
        return if (isUnsafeName(cleaned)) fallback else cleaned
    }

    /**
     * 返回后端会接受的 kind；`requestedKind == "audio"` 但 MIME 不在音频白名单时返回 null（对应 415）。
     * 注意：非 audio 请求下，音频 MIME 按后端规则落入 `file`。
     */
    fun resolveKind(mime: String?, requestedKind: String? = null): String? {
        val base = normalizeMime(mime)
        if (requestedKind == MediaKinds.AUDIO) {
            return if (base in AttachmentLimits.AUDIO_MIMES) MediaKinds.AUDIO else null
        }
        return when (base) {
            in AttachmentLimits.IMAGE_MIMES -> MediaKinds.IMAGE
            in AttachmentLimits.VIDEO_MIMES -> MediaKinds.VIDEO
            else -> MediaKinds.FILE
        }
    }

    fun limitFor(kind: String): Long = when (kind) {
        MediaKinds.IMAGE -> AttachmentLimits.IMAGE_BYTES
        MediaKinds.AUDIO -> AttachmentLimits.AUDIO_BYTES
        MediaKinds.VIDEO -> AttachmentLimits.VIDEO_BYTES
        else -> AttachmentLimits.FILE_BYTES
    }

    /** 是否可按图片渲染（不支持的图片格式如 HEIC 按文件处理）。 */
    fun isRenderableImage(mime: String?): Boolean = normalizeMime(mime) in AttachmentLimits.IMAGE_MIMES

    /** 是否可按视频播放。 */
    fun isPlayableVideo(mime: String?): Boolean = normalizeMime(mime) in AttachmentLimits.VIDEO_MIMES

    /** 是否可按语音播放。 */
    fun isPlayableAudio(mime: String?): Boolean = normalizeMime(mime) in AttachmentLimits.AUDIO_MIMES
}

enum class AttachmentErrorKind {
    EMPTY,
    TOO_LARGE,
    UNSUPPORTED_MEDIA_TYPE,
    DURATION_TOO_LONG,
    UNREADABLE,
}

data class ValidatedAttachment(
    val kind: String,
    val filename: String,
    val mime: String,
    val size: Long,
)

sealed interface AttachmentCheck {
    data class Valid(val attachment: ValidatedAttachment) : AttachmentCheck
    data class Invalid(val kind: AttachmentErrorKind, val message: String) : AttachmentCheck
}

/** 提交前的本地校验；与后端限制保持一致，不发起网络请求。 */
object AttachmentValidator {

    fun validate(
        filename: String?,
        mime: String?,
        size: Long,
        requestedKind: String? = null,
        durationSeconds: Double = 0.0,
        isRecording: Boolean = false,
    ): AttachmentCheck {
        val normalizedMime = AttachmentRules.normalizeMime(mime)
        val normalizedName = AttachmentRules.normalizeFilename(filename)
        val kind = AttachmentRules.resolveKind(normalizedMime, requestedKind)
            ?: return AttachmentCheck.Invalid(
                AttachmentErrorKind.UNSUPPORTED_MEDIA_TYPE,
                AttachmentLimits.UNSUPPORTED_MEDIA_MESSAGE,
            )
        if (size <= 0L) {
            return AttachmentCheck.Invalid(AttachmentErrorKind.EMPTY, AttachmentLimits.EMPTY_FILE_MESSAGE)
        }
        if (size > AttachmentRules.limitFor(kind)) {
            return AttachmentCheck.Invalid(AttachmentErrorKind.TOO_LARGE, AttachmentLimits.SIZE_LIMIT_MESSAGE)
        }
        if (isRecording) {
            if (size < AttachmentLimits.MIN_RECORDING_BYTES) {
                return AttachmentCheck.Invalid(
                    AttachmentErrorKind.EMPTY,
                    AttachmentLimits.RECORDING_TOO_SHORT_MESSAGE,
                )
            }
            if (durationSeconds > AttachmentLimits.RECORDING_MAX_SECONDS) {
                return AttachmentCheck.Invalid(
                    AttachmentErrorKind.DURATION_TOO_LONG,
                    AttachmentLimits.RECORDING_TOO_LONG_MESSAGE,
                )
            }
        }
        return AttachmentCheck.Valid(ValidatedAttachment(kind, normalizedName, normalizedMime, size))
    }
}
