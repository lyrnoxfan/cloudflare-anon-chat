package com.lyrnox.qingliao.feature.media

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp

/** 上传进度条取值：null 表示不确定进度。 */
fun uploadProgressFraction(state: UploadState): Float? = when (state) {
    is UploadState.Uploading -> state.fraction
    else -> null
}

/** 是否处于可取消的进行中状态。 */
fun UploadState.isInProgress(): Boolean = when (this) {
    is UploadState.RequestingTicket,
    is UploadState.Uploading,
    is UploadState.Confirming,
    -> true
    else -> false
}

/**
 * 附件上传进度/取消/重试可复用组件（供输入区或气泡使用）。
 * 进行中显示进度与“取消”；可重试失败显示“重试”；拒绝/取消/成功只显示状态。
 */
@Composable
fun AttachmentUploadProgress(
    state: UploadState,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (state) {
        UploadState.Idle -> Unit
        is UploadState.Rejected -> {
            Text(
                text = state.message,
                color = MaterialTheme.colorScheme.error,
                fontSize = 13.sp,
                modifier = modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }

        is UploadState.RequestingTicket -> UploadProgressRow(
            label = "正在准备上传…",
            fraction = null,
            filename = state.filename,
            onCancel = onCancel,
            modifier = modifier,
        )

        is UploadState.Uploading -> {
            val fraction = state.fraction
            val label = if (fraction != null) {
                "上传中 ${(fraction * 100f).toInt()}%"
            } else {
                "上传中…"
            }
            UploadProgressRow(
                label = label,
                fraction = fraction,
                filename = state.filename,
                onCancel = onCancel,
                modifier = modifier,
            )
        }

        is UploadState.Confirming -> UploadProgressRow(
            label = "正在确认上传…",
            fraction = null,
            filename = state.filename,
            onCancel = onCancel,
            modifier = modifier,
        )

        is UploadState.Uploaded -> {
            Text(
                text = "已发送",
                color = MaterialTheme.colorScheme.primary,
                fontSize = 13.sp,
                modifier = modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }

        is UploadState.Cancelled -> {
            Text(
                text = "已取消上传",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.sp,
                modifier = modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }

        is UploadState.Failed -> {
            Row(
                modifier = modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = state.message,
                    color = MaterialTheme.colorScheme.error,
                    fontSize = 13.sp,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (state.retryable) {
                    TextButton(onClick = onRetry) {
                        Text("重试")
                    }
                }
            }
        }
    }
}

@Composable
private fun UploadProgressRow(
    label: String,
    fraction: Float?,
    filename: String,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = if (filename.isNotBlank()) "$label · $filename" else label,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.sp,
                modifier = Modifier.weight(1f),
                maxLines = 1,
            )
            TextButton(onClick = onCancel) {
                Text("取消")
            }
        }
        if (fraction != null) {
            LinearProgressIndicator(
                progress = { fraction.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
    }
}
