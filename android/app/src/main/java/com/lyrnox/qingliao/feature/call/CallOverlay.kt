package com.lyrnox.qingliao.feature.call

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.lyrnox.qingliao.core.ui.Avatar
import org.webrtc.EglBase
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack

/** 全屏通话覆盖层：远端视频/头像 + 本地小窗 + 静音/摄像头/挂断。 */
@Composable
fun CallOverlay(
    state: CallUiState,
    peerName: String,
    localTrack: VideoTrack?,
    localEgl: EglBase.Context?,
    remoteVideo: RemoteCallVideo?,
    onToggleMic: () -> Unit,
    onToggleCamera: () -> Unit,
    onEnd: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxSize().background(Color(0xFF0B1211)),
        contentAlignment = Alignment.Center,
    ) {
        val remote = remoteVideo
        if (remote != null && remote.eglContext != null) {
            CallVideoView(
                track = remote.track,
                eglContext = remote.eglContext,
                mirror = false,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier.size(104.dp).clip(CircleShape)
                        .background(Brush.linearGradient(listOf(colors.primary, colors.tertiary))),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        peerName.trim().take(1).uppercase().ifEmpty { "?" },
                        color = Color.White,
                        fontSize = 40.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.height(18.dp))
                Text(peerName, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                Spacer(Modifier.height(6.dp))
                Text(
                    if (state.kind == "video") "视频通话" else "语音通话",
                    color = Color.White.copy(alpha = 0.7f),
                    fontSize = 13.sp,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    state.error ?: state.status.ifBlank { "正在连接…" },
                    color = if (state.error != null) Color(0xFFFFB4AB) else Color.White.copy(alpha = 0.82f),
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                )
            }
        }

        // 本地视频小窗
        if (localTrack != null && localEgl != null) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(top = 54.dp, end = 14.dp)
                    .size(width = 108.dp, height = 148.dp)
                    .clip(RoundedCornerShape(14.dp)),
            ) {
                CallVideoView(
                    track = localTrack,
                    eglContext = localEgl,
                    mirror = true,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        // 顶部状态
        if (remoteVideo != null) {
            Text(
                text = "$peerName · " + (state.error ?: state.status.ifBlank { "通话中" }),
                color = Color.White,
                fontSize = 14.sp,
                modifier = Modifier.align(Alignment.TopStart).padding(top = 24.dp, start = 18.dp),
            )
        }

        // 底部控制
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000))))
                .padding(top = 24.dp, bottom = 34.dp, start = 20.dp, end = 20.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CallControlButton(
                glyph = if (state.micEnabled) "🎙" else "🔇",
                label = if (state.micEnabled) "静音" else "取消静音",
                active = state.micEnabled,
                onClick = onToggleMic,
            )
            if (state.kind == "video") {
                CallControlButton(
                    glyph = if (state.cameraEnabled) "📷" else "🚫",
                    label = if (state.cameraEnabled) "关摄像头" else "开摄像头",
                    active = state.cameraEnabled,
                    onClick = onToggleCamera,
                )
            }
            CallControlButton(
                glyph = "📞",
                label = "挂断",
                active = false,
                danger = true,
                onClick = onEnd,
            )
        }
    }
}

@Composable
private fun CallControlButton(
    glyph: String,
    label: String,
    active: Boolean,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(58.dp).clip(CircleShape)
                .background(
                    when {
                        danger -> Color(0xFFD93A3A)
                        active -> Color.White.copy(alpha = 0.18f)
                        else -> Color(0xFF4A5552)
                    }
                )
                .clickable(onClick = onClick)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) { Text(glyph, fontSize = 22.sp, color = Color.White) }
        Spacer(Modifier.height(6.dp))
        Text(label, color = Color.White.copy(alpha = 0.86f), fontSize = 12.sp)
    }
}

@Composable
private fun CallVideoView(
    track: VideoTrack?,
    eglContext: EglBase.Context,
    mirror: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val renderer = remember(eglContext) {
        SurfaceViewRenderer(context).apply {
            init(eglContext, null)
            setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
            setEnableHardwareScaler(true)
            setMirror(mirror)
        }
    }
    DisposableEffect(renderer) {
        onDispose {
            runCatching { renderer.release() }
        }
    }
    DisposableEffect(track, renderer) {
        if (track != null) {
            runCatching { track.addSink(renderer) }
        }
        onDispose {
            if (track != null) runCatching { track.removeSink(renderer) }
        }
    }
    AndroidView(factory = { renderer }, modifier = modifier)
}
