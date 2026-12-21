package com.lyrnox.qingliao.feature.media

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/** 媒体查看器请求（由 ChatUiMessage/MediaRef 一行映射）。 */
data class MediaViewerRequest(
    val roomId: String,
    val messageId: String,
    val kind: String,
    val filename: String = "",
    val mime: String = "",
    val size: Long = 0L,
    val durationSeconds: Double = 0.0,
)

/** 媒体文件加载抽象：默认实现见 [CachedMediaFileLoader]；测试可注入 fake。 */
fun interface MediaFileLoader {
    suspend fun ensureCached(roomId: String, messageId: String, kind: String): Result<File>
}

fun interface MediaSaveAction {
    suspend fun save(file: File, filename: String, mime: String): Result<String>
}

fun interface MediaShareAction {
    suspend fun share(file: File, filename: String, mime: String): Result<Unit>
}

sealed interface MediaLoadState {
    data object Loading : MediaLoadState
    data class Ready(val file: File) : MediaLoadState
    data class Failed(val message: String) : MediaLoadState
}

data class MediaViewerState(
    val load: MediaLoadState = MediaLoadState.Loading,
    val saving: Boolean = false,
    val sharing: Boolean = false,
    val notice: String? = null,
    val actionError: String? = null,
)

/**
 * 媒体查看器控制器：加载（缓存/下载）、图片采样解码、保存到本地、分享、重试。
 * 所有写盘/解码都在 IO 线程；失败不抛给 UI，转为可展示错误。
 */
class MediaViewerController(
    private val scope: CoroutineScope,
    val request: MediaViewerRequest,
    private val loader: MediaFileLoader,
    private val saver: MediaSaveAction,
    private val sharer: MediaShareAction,
    private val imageLoader: ImageLoader = ImageLoader(),
) {
    private val _state = MutableStateFlow(MediaViewerState())
    val state: StateFlow<MediaViewerState> = _state.asStateFlow()

    private val _image = MutableStateFlow<ImageLoadResult?>(null)
    val image: StateFlow<ImageLoadResult?> = _image.asStateFlow()

    private var loadJob: Job? = null
    private var saveJob: Job? = null
    private var shareJob: Job? = null

    val displayKind: String
        get() {
            val requested = if (request.kind == MediaKinds.AUDIO) MediaKinds.AUDIO else null
            if (request.mime.isNotBlank()) {
                return AttachmentRules.resolveKind(request.mime, requested) ?: MediaKinds.FILE
            }
            return when (request.kind) {
                MediaKinds.IMAGE, MediaKinds.VIDEO, MediaKinds.AUDIO -> request.kind
                else -> MediaKinds.FILE
            }
        }

    fun effectiveMime(): String {
        if (request.mime.isNotBlank()) return AttachmentRules.normalizeMime(request.mime)
        return when (displayKind) {
            MediaKinds.IMAGE -> "image/jpeg"
            MediaKinds.VIDEO -> "video/mp4"
            MediaKinds.AUDIO -> "audio/mp4"
            else -> AttachmentLimits.DEFAULT_MIME
        }
    }

    fun effectiveFilename(): String {
        if (request.filename.isNotBlank()) return AttachmentRules.normalizeFilename(request.filename)
        val ext = when (effectiveMime()) {
            "image/png" -> "png"
            "image/jpeg" -> "jpg"
            "image/gif" -> "gif"
            "image/webp" -> "webp"
            "video/mp4" -> "mp4"
            "video/webm" -> "webm"
            "video/ogg" -> "ogv"
            "video/quicktime" -> "mov"
            "audio/mp4" -> "m4a"
            "audio/mpeg" -> "mp3"
            "audio/ogg" -> "ogg"
            "audio/wav" -> "wav"
            else -> "bin"
        }
        return "qingliao-${request.messageId.take(40)}.$ext"
    }

    fun failureTitle(): String = when (displayKind) {
        MediaKinds.IMAGE -> "图片加载失败"
        MediaKinds.VIDEO -> "视频加载失败"
        MediaKinds.AUDIO -> "语音加载失败"
        else -> "文件加载失败"
    }

    fun load() {
        if (loadJob?.isActive == true) return
        _image.value = null
        _state.update { it.copy(load = MediaLoadState.Loading, actionError = null) }
        loadJob = scope.launch {
            val result = try {
                loader.ensureCached(request.roomId, request.messageId, displayKind)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Result.failure(t)
            }
            result.fold(
                onSuccess = { file ->
                    _state.update { it.copy(load = MediaLoadState.Ready(file)) }
                    if (displayKind == MediaKinds.IMAGE) {
                        val key = "${request.roomId}/${request.messageId}"
                        val decoded = imageLoader.load(key, file, ImageMemoryCache.VIEWER_MAX_DIMENSION)
                        _image.value = decoded
                    }
                },
                onFailure = {
                    _state.update { it.copy(load = MediaLoadState.Failed(failureTitle())) }
                },
            )
        }
    }

    fun retry() = load()

    fun save() {
        val ready = _state.value.load as? MediaLoadState.Ready ?: return
        if (saveJob?.isActive == true) return
        _state.update { it.copy(saving = true, actionError = null) }
        val filename = effectiveFilename()
        val mime = effectiveMime()
        saveJob = scope.launch {
            val result = try {
                saver.save(ready.file, filename, mime)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Result.failure(t)
            }
            result.fold(
                onSuccess = { path ->
                    _state.update { it.copy(saving = false, notice = "已保存到 $path") }
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(
                            saving = false,
                            actionError = error.message ?: "保存失败，请重试",
                        )
                    }
                },
            )
        }
    }

    fun share() {
        val ready = _state.value.load as? MediaLoadState.Ready ?: return
        if (shareJob?.isActive == true) return
        _state.update { it.copy(sharing = true, actionError = null) }
        val filename = effectiveFilename()
        val mime = effectiveMime()
        shareJob = scope.launch {
            val result = try {
                sharer.share(ready.file, filename, mime)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Result.failure(t)
            }
            result.fold(
                onSuccess = {
                    _state.update { it.copy(sharing = false, notice = "已打开分享") }
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(
                            sharing = false,
                            actionError = error.message ?: "分享失败，请重试",
                        )
                    }
                },
            )
        }
    }

    fun consumeNotice() {
        _state.update { it.copy(notice = null) }
    }

    fun consumeError() {
        _state.update { it.copy(actionError = null) }
    }

    fun release() {
        loadJob?.cancel()
        loadJob = null
        saveJob?.cancel()
        saveJob = null
        shareJob?.cancel()
        shareJob = null
    }
}
