package com.lyrnox.qingliao.feature.media

import android.content.Context
import android.net.Uri
import android.util.Log
import android.view.ViewGroup
import com.lyrnox.qingliao.R
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

enum class VideoStatus { IDLE, BUFFERING, READY, PLAYING, PAUSED, ENDED, ERROR }

data class VideoPlaybackState(
    val status: VideoStatus = VideoStatus.IDLE,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val error: String? = null,
) {
    val isPlaying: Boolean get() = status == VideoStatus.PLAYING
    val progress: Float
        get() = if (durationMs > 0L) {
            (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
}

/**
 * 视频基础播放控制器：自动播放、播放/暂停、进度/seek、错误提示、退出释放。
 */
class VideoPlaybackController(
    context: Context,
    private val scope: CoroutineScope,
) {
    private val appContext = context.applicationContext
    private val _state = MutableStateFlow(VideoPlaybackState())
    val state: StateFlow<VideoPlaybackState> = _state.asStateFlow()

    // AndroidView 必须观察播放器引用本身；仅观察播放状态不会使其 update 重跑。
    private var exo: ExoPlayer? by mutableStateOf(null)
    private var ticker: Job? = null
    private var currentFile: File? = null

    val player: ExoPlayer? get() = exo

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            val p = exo ?: return
            val current = _state.value
            val duration = p.duration.takeIf { it > 0L } ?: current.durationMs
            val position = p.currentPosition.coerceAtLeast(0L)
            when (playbackState) {
                Player.STATE_BUFFERING -> _state.value = current.copy(
                    status = VideoStatus.BUFFERING,
                    durationMs = duration,
                    positionMs = if (duration > 0L) position.coerceIn(0L, duration) else position,
                )
                Player.STATE_READY -> {
                    _state.value = current.copy(
                        status = if (p.isPlaying) VideoStatus.PLAYING else VideoStatus.PAUSED,
                        durationMs = duration,
                        positionMs = if (duration > 0L) position.coerceIn(0L, duration) else position,
                        error = null,
                    )
                    if (p.isPlaying) startTicker() else stopTicker()
                }
                Player.STATE_ENDED -> {
                    stopTicker()
                    _state.value = current.copy(
                        status = VideoStatus.ENDED,
                        durationMs = duration,
                        positionMs = duration,
                    )
                }
                Player.STATE_IDLE -> stopTicker()
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val current = _state.value
            if (current.status == VideoStatus.ERROR || current.status == VideoStatus.ENDED) {
                stopTicker()
                return
            }
            _state.value = current.copy(
                status = if (isPlaying) VideoStatus.PLAYING else VideoStatus.PAUSED,
            )
            if (isPlaying) startTicker() else stopTicker()
        }

        override fun onPlayerError(error: PlaybackException) {
            stopTicker()
            Log.e(VIDEO_TAG, "player error ${error.errorCodeName}: ${error.message}", error)
            _state.value = _state.value.copy(
                status = VideoStatus.ERROR,
                error = "无法播放此视频，可保存到本地",
            )
        }

        override fun onRenderedFirstFrame() {
            Log.i(VIDEO_TAG, "first video frame rendered")
        }
    }

    fun load(file: File) {
        releasePlayer()
        currentFile = file
        _state.value = VideoPlaybackState(status = VideoStatus.BUFFERING)
        val player = ExoPlayer.Builder(appContext).build()
        exo = player
        player.addListener(listener)
        player.playWhenReady = true
        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
        player.prepare()
    }

    fun playPause() {
        val p = exo ?: return
        val current = _state.value
        if (current.status == VideoStatus.ERROR) return
        if (current.status == VideoStatus.ENDED) {
            stopTicker()
            p.seekTo(0L)
            _state.value = current.copy(status = VideoStatus.PLAYING, positionMs = 0L, error = null)
            p.playWhenReady = true
            p.play()
            return
        }
        if (p.isPlaying || p.playWhenReady) {
            p.playWhenReady = false
            p.pause()
            stopTicker()
            _state.value = _state.value.copy(status = VideoStatus.PAUSED)
        } else {
            p.playWhenReady = true
            p.play()
        }
    }

    fun seekTo(positionMs: Long) {
        val p = exo ?: return
        val target = positionMs.coerceIn(0L, _state.value.durationMs.coerceAtLeast(0L))
        p.seekTo(target)
        _state.value = _state.value.copy(positionMs = target)
    }

    fun retry() {
        val file = currentFile ?: return
        load(file)
    }

    fun pause() {
        val p = exo ?: return
        p.playWhenReady = false
        p.pause()
        stopTicker()
        val current = _state.value
        if (current.status == VideoStatus.PLAYING || current.status == VideoStatus.BUFFERING) {
            _state.value = current.copy(status = VideoStatus.PAUSED)
        }
    }

    fun release() {
        releasePlayer()
        _state.value = VideoPlaybackState()
    }

    private fun releasePlayer() {
        stopTicker()
        val p = exo
        exo = null
        if (p != null) {
            try {
                p.removeListener(listener)
            } catch (_: Exception) {
            }
            try {
                p.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun stopTicker() {
        ticker?.cancel()
        ticker = null
    }

    /** 仅在播放中轮询进度；暂停/结束/错误/释放时由 [stopTicker] 停止。 */
    private fun startTicker() {
        if (ticker?.isActive == true) return
        ticker = scope.launch {
            while (isActive) {
                val p = exo ?: break
                val current = _state.value
                if (current.status != VideoStatus.PLAYING) break
                val duration = p.duration.takeIf { it > 0L } ?: current.durationMs
                val position = p.currentPosition.coerceAtLeast(0L)
                _state.value = current.copy(
                    durationMs = duration,
                    positionMs = if (duration > 0L) position.coerceIn(0L, duration) else position,
                )
                delay(200L)
            }
        }
    }
}

/**
 * 内嵌视频播放器：黑底居中、播放/暂停、进度条、错误提示 + 重试；退出组合时释放播放器。
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun VideoPlayer(
    file: File,
    modifier: Modifier = Modifier,
    onError: ((String) -> Unit)? = null,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val controller = remember(file) { VideoPlaybackController(context, scope) }
    val state by controller.state.collectAsState()
    val player = controller.player
    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(file) { controller.load(file) }
    DisposableEffect(file, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) controller.pause()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            controller.release()
        }
    }
    LaunchedEffect(state.status) {
        if (state.status == VideoStatus.ERROR) onError?.invoke(state.error ?: "无法播放此视频，可保存到本地")
    }

    Box(modifier = modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                // 使用可随 Compose 覆盖层合成的 TextureView。
                (android.view.LayoutInflater.from(ctx)
                    .inflate(R.layout.view_qingliao_video_player, null) as PlayerView).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                }
            },
            update = { view ->
                if (view.player !== player) {
                    view.player = player
                    Log.i(VIDEO_TAG, "video view bound: player=${player != null}, surface=${view.videoSurfaceView?.javaClass?.simpleName}")
                }
            },
            onRelease = { view -> view.player = null },
        )

        if (state.status == VideoStatus.ERROR) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.6f)),
                contentAlignment = Alignment.Center,
            ) {
                androidx.compose.foundation.layout.Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = state.error ?: "无法播放此视频，可保存到本地",
                        color = Color.White,
                        fontSize = 15.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = { controller.retry() }) {
                        Text("重试", color = Color.White)
                    }
                }
            }
        }

        VideoControls(
            state = state,
            onPlayPause = { controller.playPause() },
            onSeek = { controller.seekTo(it) },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.45f)),
        )
    }
}

@Composable
internal fun VideoControls(
    state: VideoPlaybackState,
    onPlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    var dragging by remember { mutableStateOf(false) }
    var dragMs by remember { mutableLongStateOf(0L) }
    val duration = state.durationMs.coerceAtLeast(0L)
    val displayMs = if (dragging) dragMs else state.positionMs
    val fraction = if (duration > 0L) {
        (displayMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val playLabel = when {
        state.status == VideoStatus.BUFFERING -> "视频缓冲中"
        state.isPlaying -> "暂停视频"
        else -> "播放视频"
    }
    Row(
        modifier = modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .semantics { contentDescription = playLabel }
                .clickable(enabled = state.status != VideoStatus.ERROR) { onPlayPause() },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = when {
                    state.status == VideoStatus.BUFFERING -> "…"
                    state.isPlaying -> "⏸"
                    else -> "▶"
                },
                color = Color.White,
                fontSize = 18.sp,
            )
        }
        Slider(
            value = fraction,
            onValueChange = { value ->
                if (duration > 0L) {
                    dragging = true
                    dragMs = (value * duration).toLong()
                }
            },
            onValueChangeFinished = {
                if (dragging) {
                    dragging = false
                    onSeek(dragMs)
                }
            },
            modifier = Modifier.weight(1f).height(48.dp)
                .semantics { contentDescription = "视频进度" },
            enabled = duration > 0L && state.status != VideoStatus.ERROR,
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = Color.White,
                inactiveTrackColor = Color.White.copy(alpha = 0.3f),
            ),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = "${formatPlaybackTime(displayMs)} / ${formatPlaybackTime(duration)}",
            color = Color.White,
            fontSize = 12.sp,
        )
    }
}

private const val VIDEO_TAG = "QingliaoVideo"
