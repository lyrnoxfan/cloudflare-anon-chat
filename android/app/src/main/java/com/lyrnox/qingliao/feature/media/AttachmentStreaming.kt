package com.lyrnox.qingliao.feature.media

import android.content.ContentResolver
import android.net.Uri
import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * 流式复制附件到应用缓存，边读边计数并在超限时立即中止。
 * 绝不把整个文件读入内存；失败/超限时删除半成品文件。
 */
object AttachmentStreaming {

    class TooLargeException(val limitBytes: Long) :
        IOException(AttachmentLimits.SIZE_LIMIT_MESSAGE)

    class EmptyFileException : IOException(AttachmentLimits.EMPTY_FILE_MESSAGE)

    private const val BUFFER_SIZE = 64 * 1024

    /**
     * 从 [input] 流式写入 [dest]。
     * @param maxBytes 允许的最大字节数；超过立即抛 [TooLargeException] 且不留下 [dest]。
     * @return 实际写入字节数。
     */
    fun copy(
        input: InputStream,
        dest: File,
        maxBytes: Long,
        onProgress: (bytesWritten: Long) -> Unit = {},
    ): Long {
        val limit = maxBytes.coerceAtMost(AttachmentLimits.HARD_MAX_BYTES)
        val parent = dest.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.exists()) {
            throw IOException("无法创建缓存目录")
        }
        var total = 0L
        var success = false
        try {
            dest.outputStream().buffered(BUFFER_SIZE).use { out ->
                val buffer = ByteArray(BUFFER_SIZE)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (read == 0) continue
                    total += read
                    if (total > limit) throw TooLargeException(limit)
                    out.write(buffer, 0, read)
                }
                out.flush()
            }
            if (total <= 0L) throw EmptyFileException()
            onProgress(total)
            success = true
            return total
        } finally {
            if (!success) {
                try {
                    dest.delete()
                } catch (_: Exception) {
                }
            }
        }
    }

    /** 从 ContentResolver Uri 流式复制；大小未知时同样受 [maxBytes] 约束。 */
    fun copyUri(
        resolver: ContentResolver,
        uri: Uri,
        dest: File,
        maxBytes: Long,
        onProgress: (bytesWritten: Long) -> Unit = {},
    ): Long {
        val input = try {
            resolver.openInputStream(uri)
        } catch (e: Exception) {
            throw IOException("无法读取文件", e)
        } ?: throw IOException("无法读取文件")
        return input.use { copy(it, dest, maxBytes, onProgress) }
    }

    /** 本地文件流式复制（用于录音临时文件移入 outbox 缓存）。 */
    fun copyFile(
        source: File,
        dest: File,
        maxBytes: Long,
        onProgress: (bytesWritten: Long) -> Unit = {},
    ): Long {
        if (!source.isFile) throw IOException("无法读取文件")
        if (source.canonicalPath == dest.canonicalPath) {
            val length = source.length()
            if (length <= 0L) throw EmptyFileException()
            if (length > maxBytes.coerceAtMost(AttachmentLimits.HARD_MAX_BYTES)) {
                throw TooLargeException(maxBytes)
            }
            onProgress(length)
            return length
        }
        val input = try {
            source.inputStream()
        } catch (e: Exception) {
            throw IOException("无法读取文件", e)
        }
        return input.use { copy(it, dest, maxBytes, onProgress) }
    }
}
