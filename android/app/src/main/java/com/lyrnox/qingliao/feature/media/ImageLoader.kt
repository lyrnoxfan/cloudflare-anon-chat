package com.lyrnox.qingliao.feature.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream

/**
 * 按字节预算的图片内存 LRU 缓存。
 * 预算默认取堆上限的 1/8；淘汰时只丢弃引用，不 recycle（Compose 可能仍持有旧 Bitmap）。
 */
class ImageMemoryCache(
    private val maxBytes: Int = defaultMaxBytes(),
) {
    private val entries = object : LinkedHashMap<String, Bitmap>(16, 0.75f, true) {}

    @Synchronized
    fun get(key: String): Bitmap? = entries[key]

    @Synchronized
    fun put(key: String, bitmap: Bitmap): Bitmap {
        entries.remove(key)
        entries[key] = bitmap
        trimToBudget()
        return bitmap
    }

    @Synchronized
    fun remove(key: String) {
        entries.remove(key)
    }

    @Synchronized
    fun clear() {
        entries.clear()
    }

    @Synchronized
    fun sizeBytes(): Long {
        var total = 0L
        for (bitmap in entries.values) total += byteSizeOf(bitmap)
        return total
    }

    private fun trimToBudget() {
        var total = sizeBytes()
        val iterator = entries.entries.iterator()
        while (total > maxBytes && iterator.hasNext()) {
            val entry = iterator.next()
            total -= byteSizeOf(entry.value)
            iterator.remove()
        }
    }

    companion object {
        const val VIEWER_MAX_DIMENSION = 2048
        const val THUMBNAIL_MAX_DIMENSION = 1080

        fun defaultMaxBytes(): Int {
            val budget = Runtime.getRuntime().maxMemory() / 8
            return budget.coerceIn(4L * 1024 * 1024, Int.MAX_VALUE.toLong()).toInt()
        }

        fun byteSizeOf(bitmap: Bitmap): Long {
            val allocation = if (bitmap.isRecycled) 0 else bitmap.allocationByteCount
            return if (allocation > 0) allocation.toLong() else {
                (bitmap.width.toLong() * bitmap.height.toLong() * 4L)
            }
        }
    }
}

sealed interface ImageLoadResult {
    data class Success(val bitmap: Bitmap) : ImageLoadResult
    data class Failure(val message: String = "图片加载失败") : ImageLoadResult
}

/** 采样解码 + 内存 LRU；解码在 IO 线程，避免大图整块读入与 OOM。 */
class ImageLoader(
    private val cache: ImageMemoryCache = ImageMemoryCache(),
) {
    suspend fun load(
        key: String,
        file: File,
        maxDimension: Int = ImageMemoryCache.VIEWER_MAX_DIMENSION,
    ): ImageLoadResult = withContext(Dispatchers.IO) {
        val cacheKey = cacheKey(key, maxDimension)
        cache.get(cacheKey)?.let { return@withContext ImageLoadResult.Success(it) }
        val bitmap = decodeSampled(file, maxDimension)
            ?: return@withContext ImageLoadResult.Failure()
        cache.put(cacheKey, bitmap)
        ImageLoadResult.Success(bitmap)
    }

    /** 同一媒体不同采样尺寸互不复用，避免查看器拿到缩略图尺寸。 */
    fun cacheKey(key: String, maxDimension: Int): String = "$key@${maxDimension.coerceAtLeast(64)}"

    fun peek(
        key: String,
        maxDimension: Int = ImageMemoryCache.VIEWER_MAX_DIMENSION,
    ): Bitmap? = cache.get(cacheKey(key, maxDimension))

    fun clearMemory() = cache.clear()

    companion object {
        /** 两段式采样解码：先读边界再按 inSampleSize 解码。损坏图片/OOM 返回 null。 */
        fun decodeSampled(file: File, maxDimension: Int): Bitmap? {
            if (!file.isFile || file.length() <= 0L) return null
            val target = maxDimension.coerceAtLeast(64)
            return try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                FileInputStream(file).use { BitmapFactory.decodeStream(it, null, bounds) }
                val width = bounds.outWidth
                val height = bounds.outHeight
                if (width <= 0 || height <= 0) return null
                var sample = 1
                val maxSide = maxOf(width, height)
                while (maxSide / sample > target) sample *= 2
                val options = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                FileInputStream(file).use { BitmapFactory.decodeStream(it, null, options) }
            } catch (_: OutOfMemoryError) {
                null
            } catch (_: Exception) {
                null
            }
        }
    }
}
