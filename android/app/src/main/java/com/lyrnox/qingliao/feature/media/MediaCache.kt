package com.lyrnox.qingliao.feature.media

import com.lyrnox.qingliao.core.network.ApiErrorKind
import com.lyrnox.qingliao.core.network.ApiException
import com.lyrnox.qingliao.core.network.QingliaoApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * 流式媒体磁盘缓存加载器（供 MediaViewer 使用，也可由 Repository/AppContainer 注入）：
 * - 缓存路径 `{mediaRoot}/{roomId}/{messageId}`，默认 mediaRoot = `cacheDir/media`；
 * - 先 resolveDownloadUrl 再 download 到 `.part`，成功后原子 rename；
 * - 票据 403/过期时重新 resolve 一次；失败清理临时文件；
 * - 按字节预算 LRU 淘汰（默认 256 MiB），不把大文件读入内存；
 * - 同 key 单飞（Mutex），不缓存失败响应。
 */
class CachedMediaFileLoader(
    private val api: QingliaoApi,
    private val mediaRoot: File,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
) : MediaFileLoader {

    private class KeyLock {
        val mutex = Mutex()
        var refs = 0
    }

    private val locks = mutableMapOf<String, KeyLock>()
    private val evictionMutex = Mutex()

    override suspend fun ensureCached(
        roomId: String,
        messageId: String,
        kind: String,
    ): Result<File> = withContext(Dispatchers.IO) {
        val safeRoom = sanitizeSegment(roomId)
        val safeMessage = sanitizeSegment(messageId)
        if (safeRoom.isEmpty() || safeMessage.isEmpty()) {
            return@withContext Result.failure(IOException("媒体加载失败"))
        }
        val dir = File(mediaRoot, safeRoom)
        val target = File(dir, safeMessage)
        if (target.isFile && target.length() > 0L) {
            touch(target)
            return@withContext Result.success(target)
        }
        val key = "$safeRoom/$safeMessage"
        val lock = synchronized(locks) {
            val existing = locks[key]
            if (existing != null) {
                existing.refs += 1
                existing
            } else {
                KeyLock().also {
                    it.refs = 1
                    locks[key] = it
                }
            }
        }
        try {
            return@withContext lock.mutex.withLock {
                if (target.isFile && target.length() > 0L) {
                    touch(target)
                    return@withLock Result.success(target)
                }
                val tmp = File(dir, "$safeMessage.part")
                try {
                    if (!dir.exists() && !dir.mkdirs() && !dir.exists()) {
                        throw IOException("无法创建缓存目录")
                    }
                    var attempt = 0
                    while (true) {
                        attempt++
                        try {
                            val url = api.resolveDownloadUrl(roomId, messageId)
                            api.download(url, tmp)
                            break
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: ApiException) {
                            val retryable403 = (e.kind == ApiErrorKind.FORBIDDEN || e.status == 403)
                            if (retryable403 && attempt == 1) continue
                            throw e
                        }
                    }
                    if (!tmp.isFile || tmp.length() <= 0L) throw IOException("媒体下载失败")
                    if (target.exists()) target.delete()
                    if (!tmp.renameTo(target)) {
                        tmp.copyTo(target, overwrite = true)
                        tmp.delete()
                    }
                    touch(target)
                    evictLru(keep = target)
                    Result.success(target)
                } catch (ce: CancellationException) {
                    try {
                        tmp.delete()
                    } catch (_: Exception) {
                    }
                    throw ce
                } catch (t: Throwable) {
                    try {
                        tmp.delete()
                    } catch (_: Exception) {
                    }
                    Result.failure(
                        IOException(t.message?.takeIf { it.isNotBlank() } ?: "媒体加载失败", t),
                    )
                }
                }
        } finally {
            synchronized(locks) {
                lock.refs -= 1
                if (lock.refs <= 0 && locks[key] === lock) locks.remove(key)
            }
        }
    }

    /** 清理 `cacheDir/media` 全部缓存。 */
    suspend fun clearCache() {
        evictionMutex.withLock {
            try {
                mediaRoot.deleteRecursively()
            } catch (_: Exception) {
            }
        }
    }

    /** 当前缓存字节数。 */
    suspend fun cacheBytes(): Long = evictionMutex.withLock { calculateBytes() }

    private suspend fun evictLru(keep: File) {
        evictionMutex.withLock {
            val files = mutableListOf<File>()
            collectFiles(mediaRoot, files)
            var total = 0L
            for (f in files) total += f.length()
            if (total <= maxBytes) return
            val keepPath = try {
                keep.canonicalPath
            } catch (_: Exception) {
                keep.absolutePath
            }
            files.sortBy { it.lastModified() }
            for (f in files) {
                if (total <= maxBytes) break
                val path = try {
                    f.canonicalPath
                } catch (_: Exception) {
                    f.absolutePath
                }
                if (path == keepPath) continue
                val length = f.length()
                if (f.delete()) total -= length
            }
        }
    }

    private fun calculateBytes(): Long {
        val files = mutableListOf<File>()
        collectFiles(mediaRoot, files)
        var total = 0L
        for (f in files) total += f.length()
        return total
    }

    private fun collectFiles(dir: File, out: MutableList<File>) {
        val list = try {
            dir.listFiles()
        } catch (_: Exception) {
            null
        } ?: return
        for (f in list) {
            if (f.isDirectory) {
                collectFiles(f, out)
            } else if (!f.name.endsWith(".part")) {
                out.add(f)
            }
        }
    }

    private fun touch(file: File) {
        try {
            file.setLastModified(System.currentTimeMillis())
        } catch (_: Exception) {
        }
    }

    private fun sanitizeSegment(value: String): String {
        return value.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(80)
    }

    companion object {
        const val DEFAULT_MAX_BYTES: Long = 256L * 1024 * 1024
    }
}
