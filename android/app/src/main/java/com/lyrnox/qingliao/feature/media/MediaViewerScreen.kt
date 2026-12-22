package com.lyrnox.qingliao.feature.media

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** 查看器 UI 展示模型（与控制器/数据层解耦，便于预览与测试）。 */
data class MediaViewerUiModel(
    val roomId: String,
    val messageId: String,
    val kind: String,
    val filename: String,
    val mime: String,
    val size: Long = 0L,
    val durationSeconds: Double = 0.0,
    val failureTitle: String = "媒体加载失败",
)

/**
 * 全屏媒体查看器 UI：黑底、图片双指缩放/双击放大、视频内嵌播放、语音播放/停止、文件保存。
 * 顶部固定 48dp 关闭/保存/分享按钮；加载失败显示“重试”。
 */
@Composable
fun MediaViewerScreen(
    model: MediaViewerUiModel,
    state: MediaViewerState,
    image: ImageLoadResult?,
    audioController: VoicePlaybackController?,
    onClose: () -> Unit,
    onRetry: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
    onConsumeNotice: () -> Unit,
    onConsumeError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current

    LaunchedEffect(state.notice) {
        val notice = state.notice ?: return@LaunchedEffect
        Toast.makeText(context, notice, Toast.LENGTH_SHORT).show()
        onConsumeNotice()
    }
    LaunchedEffect(state.actionError) {
        val error = state.actionError ?: return@LaunchedEffect
        Toast.makeText(context, error, Toast.LENGTH_SHORT).show()
        onConsumeError()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .safeDrawingPadding(),
    ) {
        when (val load = state.load) {
            MediaLoadState.Loading -> {
                CircularProgressIndicator(
                    color = Color.White,
                    modifier = Modifier.align(Alignment.Center),
                )
            }

            is MediaLoadState.Failed -> {
                ErrorPane(
                    title = load.message,
                    onRetry = onRetry,
                    onSave = null,
                    modifier = Modifier.align(Alignment.Center),
                )
            }

            is MediaLoadState.Ready -> {
                when (model.kind) {
                    MediaKinds.IMAGE -> when (image) {
                        null -> CircularProgressIndicator(
                            color = Color.White,
                            modifier = Modifier.align(Alignment.Center),
                        )

                        is ImageLoadResult.Success -> ImageViewerPane(
                            bitmap = image.bitmap.asImageBitmap(),
                            modifier = Modifier.fillMaxSize(),
                        )

                        is ImageLoadResult.Failure -> ErrorPane(
                            title = "图片加载失败",
                            onRetry = onRetry,
                            onSave = onSave,
                            modifier = Modifier.align(Alignment.Center),
                        )
                    }

                    MediaKinds.VIDEO -> VideoPlayer(
                        file = load.file,
                        modifier = Modifier.fillMaxSize(),
                    )

                    MediaKinds.AUDIO -> AudioPane(
                        controller = audioController,
                        roomId = model.roomId,
                        messageId = model.messageId,
                        durationSeconds = model.durationSeconds,
                        modifier = Modifier.align(Alignment.Center),
                    )

                    else -> FilePane(
                        model = model,
                        onSave = onSave,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.35f))
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ViewerActionButton(label = "✕", description = "关闭媒体", onClick = onClose)
            Text(
                text = model.filename,
                color = Color.White,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 4.dp),
            )
            if (state.load is MediaLoadState.Ready) {
                ViewerActionButton(
                    label = if (state.saving) "…" else "保存",
                    description = if (state.saving) "正在保存" else "保存到本地",
                    enabled = !state.saving,
                    onClick = onSave,
                )
                ViewerActionButton(
                    label = if (state.sharing) "…" else "分享",
                    description = if (state.sharing) "正在分享" else "分享",
                    enabled = !state.sharing,
                    onClick = onShare,
                )
            }
        }
    }
}

@Composable
private fun ViewerActionButton(
    label: String,
    description: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .semantics { contentDescription = description }
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (enabled) Color.White else Color.White.copy(alpha = 0.5f),
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun ErrorPane(
    title: String,
    onRetry: () -> Unit,
    onSave: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = title,
            color = Color.White,
            fontSize = 16.sp,
        )
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onRetry) {
                Text("重试", color = Color.White)
            }
            if (onSave != null) {
                TextButton(onClick = onSave) {
                    Text("保存到本地", color = Color.White)
                }
            }
        }
    }
}

@Composable
private fun AudioPane(
    controller: VoicePlaybackController?,
    roomId: String,
    messageId: String,
    durationSeconds: Double,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "语音",
            color = Color.White,
            fontSize = 16.sp,
        )
        Spacer(Modifier.height(12.dp))
        if (controller != null) {
            VoiceMessageButton(
                controller = controller,
                roomId = roomId,
                messageId = messageId,
                durationSeconds = durationSeconds,
                tint = Color.White,
            )
        }
    }
}

@Composable
private fun FilePane(
    model: MediaViewerUiModel,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = model.filename,
            color = Color.White,
            fontSize = 16.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (model.size > 0L) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = formatByteSize(model.size),
                color = Color.White.copy(alpha = 0.75f),
                fontSize = 13.sp,
            )
        }
        Spacer(Modifier.height(12.dp))
        TextButton(onClick = onSave) {
            Text("保存到本地", color = Color.White)
        }
    }
}

fun formatByteSize(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "%.1f KB".format(kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return "%.1f MB".format(mb)
    return "%.2f GB".format(mb / 1024.0)
}
