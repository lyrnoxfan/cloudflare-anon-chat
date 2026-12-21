package com.lyrnox.qingliao.feature.media

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import java.io.File

/** 语音录制（AAC/M4A，最长 60 秒由 UI 计时控制）。只负责采集与临时文件，不直接发送。 */
class VoiceRecorder(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var startedAt = 0L

    val isRecording: Boolean get() = recorder != null

    @Suppress("DEPRECATION")
    fun start(): Result<File> {
        if (recorder != null) return Result.success(file!!)
        val target = File(context.cacheDir, "voice-${System.currentTimeMillis()}.m4a")
        val app = context.applicationContext
        return try {
            val r = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(app) else MediaRecorder()
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioEncodingBitRate(64_000)
            r.setAudioSamplingRate(44_100)
            r.setOutputFile(target.absolutePath)
            r.prepare()
            r.start()
            recorder = r
            file = target
            startedAt = SystemClock.elapsedRealtime()
            Result.success(target)
        } catch (e: Throwable) {
            runCatching { recorder?.release() }
            recorder = null
            file = null
            target.delete()
            Result.failure(IllegalStateException("无法开始录音：${e.message ?: "请检查麦克风权限"}"))
        }
    }

    /** 停止录音；返回 (文件, 秒数)，过短或失败返回 null 并清理。 */
    fun stop(): Pair<File, Double>? {
        val r = recorder ?: return null
        recorder = null
        val target = file
        file = null
        val seconds = ((SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L) / 1000.0)
        try {
            r.stop()
        } catch (_: Throwable) {
            runCatching { r.release() }
            target?.delete()
            return null
        }
        runCatching { r.release() }
        if (target == null || !target.isFile || target.length() < 500L) {
            target?.delete()
            return null
        }
        return target to seconds.coerceAtLeast(1.0)
    }

    fun cancel() {
        val r = recorder
        recorder = null
        val target = file
        file = null
        if (r != null) {
            runCatching { r.stop() }
            runCatching { r.release() }
        }
        target?.delete()
    }
}
