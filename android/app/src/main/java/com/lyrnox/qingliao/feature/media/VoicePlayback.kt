package com.lyrnox.qingliao.feature.media

import android.media.MediaPlayer
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.lang.ref.WeakReference

enum class VoiceStatus { IDLE, LOADING, PLAYING, PAUSED, ERROR }

data class VoicePlaybackState(
    val messageId: String? = null,
    val status: VoiceStatus = VoiceStatus.IDLE,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val error: String? = null,
) {
    val isActive: Boolean get() = messageId != null
    val progress: Float?
        get() = if (durationMs > 0L) {
            (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        } else {
            null
        }
}

/** 音频播放引擎抽象；默认实现使用平台 MediaPlayer（损坏文件/IO 异常由控制器捕获）。 */
interface AudioPlaybackEngine {
    /** 在 IO 线程准备数据源；失败抛异常。 */
    suspend fun prepare(file: File)
    fun start()
    fun pause()
    fun stop()
    fun release()
    fun positionMs(): Long
    fun durationMs(): Long
    var onCompletion: (() -> Unit)?
    var onError: ((String?) -> Unit)?
}

class MediaPlayerAudioEngine : AudioPlaybackEngine {
    private var player: MediaPlayer? = null
    private var prepared = false

    override var onCompletion: (() -> Unit)? = null
    override var onError: ((String?) -> Unit)? = null

    /**
     * 在 IO 线程（调用方 withContext(Dispatchers.IO)）内构造并 prepare MediaPlayer，
     * 保证构造与 prepare 在同一线程；损坏文件/IO 异常在此清理并抛出。
     */
    override suspend fun prepare(file: File) {
        if (!file.isFile || file.length() <= 0L) throw IllegalStateException("语音文件不存在")
        release()
        val mp = MediaPlayer()
        try {
            mp.setDataSource(file.absolutePath)
            mp.setOnCompletionListener { onCompletion?.invoke() }
            mp.setOnErrorListener { _, _, _ ->
                onError?.invoke(null)
                true
            }
            mp.prepare()
            player = mp
            prepared = true
        } catch (t: Throwable) {
            clearListeners(mp)
            try {
                mp.release()
            } catch (_: Exception) {
            }
            player = null
            prepared = false
            throw t
        }
    }

    override fun start() {
        val mp = player ?: return
        if (prepared) mp.start()
    }

    override fun pause() {
        val mp = player ?: return
        try {
            if (prepared && mp.isPlaying) mp.pause()
        } catch (_: Exception) {
        }
    }

    override fun stop() {
        val mp = player
        val wasPrepared = prepared
        player = null
        prepared = false
        if (mp == null) return
        clearListeners(mp)
        try {
            if (wasPrepared) mp.stop()
        } catch (_: Exception) {
        }
        try {
            mp.reset()
        } catch (_: Exception) {
        }
        try {
            mp.release()
        } catch (_: Exception) {
        }
    }

    override fun release() {
        val mp = player
        val wasPrepared = prepared
        player = null
        prepared = false
        if (mp == null) return
        clearListeners(mp)
        try {
            if (wasPrepared) mp.stop()
        } catch (_: Exception) {
        }
        try {
            mp.reset()
        } catch (_: Exception) {
        }
        try {
            mp.release()
        } catch (_: Exception) {
        }
    }

    private fun clearListeners(mp: MediaPlayer) {
        try {
            mp.setOnCompletionListener(null)
        } catch (_: Exception) {
        }
        try {
            mp.setOnErrorListener(null)
        } catch (_: Exception) {
        }
    }

    override fun positionMs(): Long = try {
        if (prepared) player?.currentPosition?.toLong()?.coerceAtLeast(0L) ?: 0L else 0L
    } catch (_: Exception) {
        0L
    }

    override fun durationMs(): Long = try {
        if (prepared) player?.duration?.toLong()?.coerceAtLeast(0L) ?: 0L else 0L
    } catch (_: Exception) {
        0L
    }
}

/**
 * 全局单播放仲裁：任何 [VoicePlaybackController] 开始新播放前停止其它控制器，
 * 保证“同一时刻只播放一条语音”。
 */
private object VoicePlaybackArbiter {
    private val refs = mutableListOf<WeakReference<VoicePlaybackController>>()

    @Synchronized
    private fun prune(): List<VoicePlaybackController> {
        val alive = mutableListOf<VoicePlaybackController>()
        val iterator = refs.iterator()
        while (iterator.hasNext()) {
            val c = iterator.next().get()
            if (c == null) iterator.remove() else alive.add(c)
        }
        return alive
    }

    @Synchronized
    fun register(controller: VoicePlaybackController) {
        val alive = prune()
        if (alive.none { it === controller }) refs.add(WeakReference(controller))
    }

    @Synchronized
    fun unregister(controller: VoicePlaybackController) {
        val iterator = refs.iterator()
        while (iterator.hasNext()) {
            val c = iterator.next().get()
            if (c == null || c === controller) iterator.remove()
        }
    }

    fun acquire(controller: VoicePlaybackController) {
        val others = synchronized(this) { prune().filter { it !== controller } }
        for (other in others) {
            try {
                other.stop()
            } catch (_: Exception) {
            }
        }
    }
}

/**
 * 语音播放控制器：单条播放、暂停/继续、进度轮询、停止、错误恢复。
 * 离开页面/切换会话时调用 [release] 释放 MediaPlayer。
 */
class VoicePlaybackController(
    private val scope: CoroutineScope,
    private val resolveFile: suspend (roomId: String, messageId: String) -> File?,
    private val engineFactory: () -> AudioPlaybackEngine = { MediaPlayerAudioEngine() },
    private val tickerMs: Long = 80L,
) {
    private val _state = MutableStateFlow(VoicePlaybackState())
    val state: StateFlow<VoicePlaybackState> = _state.asStateFlow()

    private var engine: AudioPlaybackEngine? = null
    private var loadJob: Job? = null
    private var tickerJob: Job? = null
    private var generation = 0L
    private var currentRoomId: String? = null
    private var currentMessageId: String? = null

    init {
        VoicePlaybackArbiter.register(this)
    }

    /** 点击语音气泡：同一条切换播放/暂停；其它条先停再加载新语音。 */
    fun toggle(roomId: String, messageId: String, durationMsHint: Long = 0L) {
        val same = currentRoomId == roomId && currentMessageId == messageId
        val current = _state.value
        if (same && engine != null) {
            when (current.status) {
                VoiceStatus.PLAYING -> {
                    pauseInternal()
                    return
                }
                VoiceStatus.PAUSED -> {
                    resumeInternal()
                    return
                }
                VoiceStatus.LOADING -> return
                VoiceStatus.IDLE, VoiceStatus.ERROR -> Unit
            }
        }
        startLoad(roomId, messageId, durationMsHint)
    }

    /** 停止并释放当前播放，状态回到 Idle。 */
    fun stop() {
        generation++
        loadJob?.cancel()
        loadJob = null
        stopEngineOnly()
        currentRoomId = null
        currentMessageId = null
        _state.value = VoicePlaybackState()
    }

    fun release() {
        stop()
        VoicePlaybackArbiter.unregister(this)
    }

    private fun pauseInternal() {
        val mp = engine ?: return
        try {
            mp.pause()
        } catch (_: Exception) {
        }
        tickerJob?.cancel()
        tickerJob = null
        val position = mp.positionMs()
        val duration = mp.durationMs().takeIf { it > 0L } ?: _state.value.durationMs
        _state.value = _state.value.copy(
            status = VoiceStatus.PAUSED,
            positionMs = position.coerceIn(0L, maxOf(duration, 0L)),
            durationMs = duration,
        )
    }

    private fun resumeInternal() {
        val mp = engine ?: return
        try {
            mp.start()
        } catch (_: Exception) {
            failPlayback("语音播放失败")
            return
        }
        _state.value = _state.value.copy(status = VoiceStatus.PLAYING, error = null)
        startTicker(generation)
    }

    private fun startLoad(roomId: String, messageId: String, durationHintMs: Long) {
        // 停止后仍保持注册；每次开始加载时再登记一次，避免被 prune 后失去全局单播放约束。
        VoicePlaybackArbiter.register(this)
        generation++
        val gen = generation
        loadJob?.cancel()
        tickerJob?.cancel()
        tickerJob = null
        stopEngineOnly()
        currentRoomId = roomId
        currentMessageId = messageId
        val hint = durationHintMs.coerceAtLeast(0L)
        _state.value = VoicePlaybackState(
            messageId = messageId,
            status = VoiceStatus.LOADING,
            positionMs = 0L,
            durationMs = hint,
            error = null,
        )
        loadJob = scope.launch {
            val file = try {
                resolveFile(roomId, messageId)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                null
            }
            if (gen != generation) return@launch
            if (file == null || !file.isFile) {
                _state.value = VoicePlaybackState(
                    messageId = messageId,
                    status = VoiceStatus.ERROR,
                    positionMs = 0L,
                    durationMs = hint,
                    error = "语音加载失败",
                )
                return@launch
            }
            val newEngine = engineFactory()
            try {
                withContext(Dispatchers.IO) { newEngine.prepare(file) }
            } catch (ce: CancellationException) {
                newEngine.release()
                throw ce
            } catch (_: Throwable) {
                newEngine.release()
                if (gen == generation) {
                    _state.value = VoicePlaybackState(
                        messageId = messageId,
                        status = VoiceStatus.ERROR,
                        positionMs = 0L,
                        durationMs = hint,
                        error = "语音播放失败",
                    )
                }
                return@launch
            }
            if (gen != generation) {
                newEngine.release()
                return@launch
            }
            VoicePlaybackArbiter.acquire(this@VoicePlaybackController)
            engine = newEngine
            newEngine.onCompletion = {
                scope.launch { onCompleted(gen) }
            }
            newEngine.onError = {
                scope.launch { onEngineError(gen) }
            }
            try {
                newEngine.start()
            } catch (_: Throwable) {
                newEngine.release()
                engine = null
                if (gen == generation) failPlayback("语音播放失败")
                return@launch
            }
            val duration = newEngine.durationMs().takeIf { it > 0L } ?: hint
            _state.value = VoicePlaybackState(
                messageId = messageId,
                status = VoiceStatus.PLAYING,
                positionMs = 0L,
                durationMs = duration,
                error = null,
            )
            startTicker(gen)
        }
    }

    private fun startTicker(gen: Long) {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (isActive && gen == generation) {
                val current = _state.value
                if (current.status != VoiceStatus.PLAYING) break
                val mp = engine
                if (mp == null) break
                val position = mp.positionMs()
                val duration = mp.durationMs().takeIf { it > 0L } ?: current.durationMs
                _state.value = current.copy(
                    positionMs = if (duration > 0L) position.coerceIn(0L, duration) else position.coerceAtLeast(0L),
                    durationMs = duration,
                )
                delay(tickerMs)
            }
        }
    }

    private fun onCompleted(gen: Long) {
        if (gen != generation) return
        generation++
        loadJob?.cancel()
        loadJob = null
        stopEngineOnly()
        currentRoomId = null
        currentMessageId = null
        _state.value = VoicePlaybackState()
    }

    private fun onEngineError(gen: Long) {
        if (gen != generation) return
        failPlayback("语音播放失败")
    }

    private fun failPlayback(message: String) {
        val messageId = currentMessageId
        val duration = _state.value.durationMs
        generation++
        loadJob?.cancel()
        loadJob = null
        stopEngineOnly()
        _state.value = VoicePlaybackState(
            messageId = messageId,
            status = VoiceStatus.ERROR,
            positionMs = 0L,
            durationMs = duration,
            error = message,
        )
    }

    private fun stopEngineOnly() {
        tickerJob?.cancel()
        tickerJob = null
        val mp = engine
        engine = null
        if (mp != null) {
            try {
                mp.stop()
            } catch (_: Exception) {
            }
            try {
                mp.release()
            } catch (_: Exception) {
            }
        }
    }
}

/** 语音气泡内的播放按钮 + 进度 + 停止。 */
@Composable
fun VoiceMessageButton(
    controller: VoicePlaybackController,
    roomId: String,
    messageId: String,
    durationSeconds: Double,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
) {
    val state by controller.state.collectAsState()
    val active = state.messageId == messageId
    val playing = active && state.status == VoiceStatus.PLAYING
    val loading = active && state.status == VoiceStatus.LOADING
    val failed = active && state.status == VoiceStatus.ERROR
    val hintMs = (durationSeconds * 1000.0).toLong().coerceAtLeast(0L)
    val durationMs = if (active && state.durationMs > 0L) state.durationMs else hintMs
    val positionMs = if (active) state.positionMs else 0L
    val fraction = if (durationMs > 0L) {
        (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val playLabel = when {
        loading -> "语音加载中"
        playing -> "暂停语音"
        else -> "播放语音"
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = !loading) {
                controller.toggle(roomId, messageId, hintMs)
            }
            .padding(horizontal = 4.dp, vertical = 2.dp)
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .semantics { contentDescription = playLabel },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = when {
                    loading -> "…"
                    playing -> "⏸"
                    else -> "▶"
                },
                fontSize = 18.sp,
                color = tint,
            )
        }
        Column(Modifier.width(160.dp)) {
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth(),
                color = tint,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (failed) {
                    state.error ?: "语音加载失败"
                } else {
                    "${formatPlaybackTime(positionMs)} / ${formatPlaybackTime(durationMs)}"
                },
                fontSize = 12.sp,
                color = if (failed) MaterialTheme.colorScheme.error else tint,
            )
        }
        if (active) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .semantics { contentDescription = "停止语音" }
                    .clickable { controller.stop() },
                contentAlignment = Alignment.Center,
            ) {
                Text("■", fontSize = 14.sp, color = tint)
            }
        }
    }
}

fun formatPlaybackTime(ms: Long): String {
    val totalSeconds = (ms.coerceAtLeast(0L) / 1000L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return "%d:%02d".format(minutes, seconds)
}
