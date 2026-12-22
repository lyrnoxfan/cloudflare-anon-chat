package com.lyrnox.qingliao.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.lyrnox.qingliao.core.network.ApiException
import com.lyrnox.qingliao.core.network.QingliaoApi
import com.lyrnox.qingliao.data.model.ChatMessage
import com.lyrnox.qingliao.data.model.PreparedAttachment
import com.lyrnox.qingliao.feature.media.AttachmentLimits
import com.lyrnox.qingliao.feature.media.AttachmentRules
import com.lyrnox.qingliao.feature.media.AttachmentStreaming
import com.lyrnox.qingliao.feature.media.CachedMediaFileLoader
import com.lyrnox.qingliao.feature.media.MediaFileLoader
import com.lyrnox.qingliao.feature.media.MediaSaver
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** 媒体预处理、磁盘缓存、保存到下载目录（DATA-CONTRACT §6.4）。 */
class MediaRepository(
    private val context: Context,
    private val api: QingliaoApi,
    mediaRoot: File = File(context.applicationContext.cacheDir, "media"),
    private val outboxRoot: File = File(context.applicationContext.cacheDir, "outbox"),
) {
    private val appContext = context.applicationContext
    private val loader = CachedMediaFileLoader(api, mediaRoot)
    private val _cacheBytes = MutableStateFlow(calculateCacheBytes(mediaRoot))
    val cacheBytes: StateFlow<Long> = _cacheBytes.asStateFlow()

    /** 供 MediaViewer / AppContainer 注入。 */
    val fileLoader: MediaFileLoader = MediaFileLoader { roomId, messageId, kind ->
        ensureCached(roomId, messageId, kind)
    }

    suspend fun prepareFromUri(uri: Uri): Result<PreparedAttachment> = withContext(Dispatchers.IO) {
        try {
            val resolver = appContext.contentResolver
            var name = "file"
            var knownSize = -1L
            try {
                resolver.query(uri, null, null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val si = c.getColumnIndex(OpenableColumns.SIZE)
                        if (ni >= 0 && !c.isNull(ni)) {
                            c.getString(ni)?.let { if (it.isNotBlank()) name = it }
                        }
                        if (si >= 0 && !c.isNull(si)) knownSize = c.getLong(si)
                    }
                }
            } catch (_: Exception) {
                // 查询失败时使用默认名并流式计数。
            }
            val filename = AttachmentRules.normalizeFilename(name, "file")
            val mime = AttachmentRules.normalizeMime(
                try {
                    resolver.getType(uri)
                } catch (_: Exception) {
                    null
                },
            )
            val kind = AttachmentRules.resolveKind(mime, null) ?: "file"
            val limit = AttachmentRules.limitFor(kind)
            if (knownSize > limit) {
                return@withContext Result.failure(IOException(AttachmentLimits.SIZE_LIMIT_MESSAGE))
            }
            val remainingBudget = OUTBOX_BUDGET_BYTES - calculateDirBytes(outboxRoot)
            if (remainingBudget <= 0L) {
                return@withContext Result.failure(IOException(STORAGE_FULL_MESSAGE))
            }
            if (knownSize > remainingBudget) {
                return@withContext Result.failure(IOException(STORAGE_FULL_MESSAGE))
            }
            val clientId = UUID.randomUUID().toString()
            val dest = File(outboxRoot, clientId)
            if (outboxRoot.exists() && outboxRoot.usableSpace in 1 until minOf(limit, remainingBudget)) {
                return@withContext Result.failure(IOException(STORAGE_FULL_MESSAGE))
            }
            val maxBytes = minOf(limit, remainingBudget)
            val actual = try {
                AttachmentStreaming.copyUri(resolver, uri, dest, maxBytes)
            } catch (e: AttachmentStreaming.TooLargeException) {
                val msg = if (maxBytes < limit) STORAGE_FULL_MESSAGE else AttachmentLimits.SIZE_LIMIT_MESSAGE
                return@withContext Result.failure(IOException(msg))
            } catch (e: AttachmentStreaming.EmptyFileException) {
                return@withContext Result.failure(IOException(AttachmentLimits.EMPTY_FILE_MESSAGE))
            }
            Result.success(
                PreparedAttachment(
                    clientId = clientId,
                    file = dest,
                    kind = kind,
                    filename = filename,
                    mime = mime,
                    size = actual,
                    duration = 0.0,
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            Result.failure(IOException("无法读取文件"))
        }
    }

    suspend fun prepareRecording(file: File, durationSeconds: Double): Result<PreparedAttachment> =
        withContext(Dispatchers.IO) {
            try {
                if (!file.isFile) return@withContext Result.failure(IOException("无法读取文件"))
                if (!durationSeconds.isFinite() || durationSeconds < 0.0 || durationSeconds > 60.0) {
                    return@withContext Result.failure(IOException("录音时间不能超过 60 秒"))
                }
                val limit = AttachmentLimits.AUDIO_BYTES
                val length = file.length()
                if (length <= 0L) return@withContext Result.failure(IOException(AttachmentLimits.EMPTY_FILE_MESSAGE))
                if (length > limit) {
                    return@withContext Result.failure(IOException(AttachmentLimits.SIZE_LIMIT_MESSAGE))
                }
                val remainingBudget = OUTBOX_BUDGET_BYTES - calculateDirBytes(outboxRoot)
                if (remainingBudget <= 0L || length > remainingBudget) {
                    return@withContext Result.failure(IOException(STORAGE_FULL_MESSAGE))
                }
                val clientId = UUID.randomUUID().toString()
                val dest = File(outboxRoot, clientId)
                val maxBytes = minOf(limit, remainingBudget)
                val actual = try {
                    AttachmentStreaming.copyFile(file, dest, maxBytes)
                } catch (e: AttachmentStreaming.TooLargeException) {
                    val msg = if (maxBytes < limit) STORAGE_FULL_MESSAGE else AttachmentLimits.SIZE_LIMIT_MESSAGE
                    return@withContext Result.failure(IOException(msg))
                } catch (e: AttachmentStreaming.EmptyFileException) {
                    return@withContext Result.failure(IOException(AttachmentLimits.EMPTY_FILE_MESSAGE))
                }
                if (file.absolutePath != dest.absolutePath) {
                    try {
                        file.delete()
                    } catch (_: Exception) {
                        // 原录音文件清理失败不影响已复制缓存。
                    }
                }
                val seconds = durationSeconds.toInt().coerceAtLeast(0)
                Result.success(
                    PreparedAttachment(
                        clientId = clientId,
                        file = dest,
                        kind = "audio",
                        filename = "语音 ${seconds}s.m4a",
                        mime = "audio/mp4",
                        size = actual,
                        duration = durationSeconds,
                    )
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                Result.failure(IOException("无法读取文件"))
            }
        }

    suspend fun ensureCached(roomId: String, messageId: String, kind: String): Result<File> =
        withContext(Dispatchers.IO) {
            val result = loader.ensureCached(roomId, messageId, kind)
            if (result.isSuccess) refreshCacheBytes()
            result
        }

    suspend fun saveToDownloads(roomId: String, message: ChatMessage): Result<String> {
        val cached = ensureCached(roomId, message.id, message.kind)
        val file = cached.getOrElse { return Result.failure(it) }
        val filename = message.filename.ifBlank {
            if (message.kind == "image") "${message.id}.png" else message.id
        }
        return MediaSaver.saveToDownloads(
            appContext,
            file,
            filename,
            message.mime.ifBlank { "application/octet-stream" },
        )
    }

    fun observeCacheBytes(): StateFlow<Long> = _cacheBytes

    suspend fun clearCache() {
        loader.clearCache()
        _cacheBytes.value = 0L
    }

    private suspend fun refreshCacheBytes() {
        _cacheBytes.value = try {
            loader.cacheBytes()
        } catch (_: Exception) {
            0L
        }
    }

    private fun calculateCacheBytes(dir: File): Long = calculateDirBytes(dir)

    private fun calculateDirBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        var total = 0L
        dir.walkTopDown().forEach { f ->
            if (f.isFile) total += f.length()
        }
        return total
    }

    companion object {
        const val OUTBOX_BUDGET_BYTES = 512L * 1024 * 1024
        const val STORAGE_FULL_MESSAGE = "本地存储空间不足，请清理后重试"
    }
}
