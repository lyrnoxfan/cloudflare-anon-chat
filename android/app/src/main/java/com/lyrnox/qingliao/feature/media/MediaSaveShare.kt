package com.lyrnox.qingliao.feature.media

import android.app.Activity
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * 把已缓存媒体保存到 Downloads/Qingliao（Android 10+ MediaStore；Android 8–9 应用外部下载目录）。
 * 全程 IO 线程流式写入，不把大文件读入内存。
 */
object MediaSaver {

    suspend fun saveToDownloads(
        context: Context,
        source: File,
        filename: String,
        mime: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        try {
            if (!source.isFile || source.length() <= 0L) throw IOException("媒体文件不存在")
            val name = AttachmentRules.safeSaveName(
                filename,
                "qingliao-${System.currentTimeMillis()}",
            )
            val type = AttachmentRules.normalizeMime(mime)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                saveViaMediaStore(app, source, name, type)
            } else {
                saveToAppDownloads(app, source, name)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: TooLargeError) {
            Result.failure(IOException(AttachmentLimits.SIZE_LIMIT_MESSAGE))
        } catch (_: Exception) {
            Result.failure(IOException("保存失败，请重试"))
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun saveViaMediaStore(app: Context, source: File, name: String, type: String): Result<String> {
        val resolver = app.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, type)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Qingliao")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: return Result.failure(IOException("保存失败，请重试"))
        var completed = false
        try {
            val out = resolver.openOutputStream(uri) ?: throw IOException("保存失败，请重试")
            out.use { output ->
                source.inputStream().use { input -> copyStream(input, output, AttachmentLimits.HARD_MAX_BYTES) }
            }
            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
            completed = true
            return Result.success("下载/Qingliao/$name")
        } finally {
            if (!completed) {
                try {
                    resolver.delete(uri, null, null)
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun saveToAppDownloads(app: Context, source: File, name: String): Result<String> {
        val dir = app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: app.filesDir
        if (!dir.exists() && !dir.mkdirs() && !dir.exists()) {
            return Result.failure(IOException("保存失败，请重试"))
        }
        val dest = File(dir, name)
        val tmp = File(dir, "$name.part")
        try {
            source.inputStream().use { input ->
                tmp.outputStream().use { output -> copyStream(input, output, AttachmentLimits.HARD_MAX_BYTES) }
            }
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            return Result.success(dest.absolutePath)
        } catch (e: Exception) {
            try {
                tmp.delete()
            } catch (_: Exception) {
            }
            throw e
        }
    }

    private fun copyStream(input: java.io.InputStream, output: java.io.OutputStream, maxBytes: Long): Long {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read == 0) continue
            total += read
            if (total > maxBytes) throw TooLargeError()
            output.write(buffer, 0, read)
        }
        output.flush()
        return total
    }

    private class TooLargeError : Exception()
}

/**
 * 分享已缓存媒体：优先 FileProvider（若宿主声明了 `${applicationId}.fileprovider`），
 * 否则在 Android 10+ 复制到 MediaStore Downloads 获取 content Uri；低版本无 provider 时返回失败提示。
 */
object MediaSharer {

    suspend fun share(
        context: Context,
        source: File,
        filename: String,
        mime: String,
    ): Result<Unit> {
        val app = context.applicationContext
        val type = AttachmentRules.normalizeMime(mime)
        val name = AttachmentRules.safeSaveName(filename, "qingliao-${System.currentTimeMillis()}")
        val uri = withContext(Dispatchers.IO) {
            try {
                resolveShareUri(app, source, name, type)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                null
            }
        } ?: return Result.failure(IOException("分享暂不可用，可先保存到本地"))

        return try {
            val send = Intent(Intent.ACTION_SEND).apply {
                this.type = type
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newUri(app.contentResolver, name, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(send, "分享").apply {
                if (app !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            withContext(Dispatchers.Main) { app.startActivity(chooser) }
            Result.success(Unit)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            Result.failure(IOException("分享失败，请重试"))
        }
    }

    private fun resolveShareUri(app: Context, source: File, name: String, type: String): android.net.Uri? {
        if (!source.isFile || source.length() <= 0L) return null
        val authority = "${app.packageName}.fileprovider"
        val providerAvailable = try {
            app.packageManager.resolveContentProvider(authority, 0) != null
        } catch (_: Exception) {
            false
        }
        if (providerAvailable) {
            try {
                val dir = File(app.cacheDir, "share")
                if (!dir.exists()) dir.mkdirs()
                val dest = File(dir, name)
                source.inputStream().use { input ->
                    dest.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                        }
                    }
                }
                return FileProvider.getUriForFile(app, authority, dest)
            } catch (_: Exception) {
                // 继续尝试 MediaStore 兜底
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = app.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, type)
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Qingliao")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
            var ok = false
            try {
                val out = resolver.openOutputStream(uri) ?: throw IOException("无法写入分享缓存")
                out.use { output ->
                    source.inputStream().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                        }
                    }
                }
                val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
                ok = true
                return uri
            } finally {
                if (!ok) {
                    try {
                        resolver.delete(uri, null, null)
                    } catch (_: Exception) {
                    }
                }
            }
        }
        return null
    }
}
