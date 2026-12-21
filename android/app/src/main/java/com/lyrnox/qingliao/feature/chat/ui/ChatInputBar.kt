package com.lyrnox.qingliao.feature.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** 文字消息上限，与 DATA-CONTRACT / ARCHITECTURE §1.4 保持一致。 */
const val CHAT_MAX_TEXT_LENGTH: Int = 4000

/**
 * 底部输入区（Telegram 式胶囊输入框）。
 *
 * - 空白时显示麦克风按钮，输入文字后切换为圆形发送按钮；发送中按钮内显示进度。
 * - 录音中切换为录音条（计时 + 取消 + 停止并发送）。
 * - 附件上传中显示进度条并禁用重复选择。
 * - 通过 `WindowInsets.safeDrawing` 处理导航栏与输入法（IME）遮挡。
 */
@Composable
fun ChatInputBar(
    draft: String,
    sending: Boolean,
    draftError: String? = null,
    uploadProgress: Float?,
    recording: Boolean,
    recordSeconds: Int,
    palette: ChatPalette,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    onAttachClick: () -> Unit,
    onMicClick: () -> Unit,
    onStopRecording: () -> Unit,
    onCancelRecording: () -> Unit,
    modifier: Modifier = Modifier,
    maxLength: Int = CHAT_MAX_TEXT_LENGTH,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = palette.composer,
        contentColor = palette.composerText,
        tonalElevation = 3.dp,
        shadowElevation = 2.dp,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = CHAT_CONTENT_MAX_WIDTH)
                    .fillMaxWidth(),
            ) {
                if (uploadProgress != null) {
                    ChatUploadProgressRow(uploadProgress, palette)
                }
                if (recording) {
                    ChatRecordingRow(
                        recordSeconds = recordSeconds,
                        palette = palette,
                        onCancelRecording = onCancelRecording,
                        onStopRecording = onStopRecording,
                    )
                } else {
                    ChatComposerRow(
                        draft = draft,
                        sending = sending,
                        draftError = draftError,
                        uploading = uploadProgress != null,
                        palette = palette,
                        maxLength = maxLength,
                        onDraftChange = onDraftChange,
                        onSend = onSend,
                        onAttachClick = onAttachClick,
                        onMicClick = onMicClick,
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatUploadProgressRow(progress: Float, palette: ChatPalette) {
    val clamped = progress.coerceIn(0f, 1f)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 14.dp, top = 8.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                ChatIcons.Attach,
                contentDescription = null,
                tint = palette.topBarMuted,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "正在上传附件 ${(clamped * 100).toInt()}%",
                style = MaterialTheme.typography.labelSmall,
                color = palette.topBarMuted,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(4.dp))
        LinearProgressIndicator(
            progress = { clamped },
            modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
            color = MaterialTheme.colorScheme.primary,
            trackColor = palette.divider,
        )
    }
}

@Composable
private fun ChatRecordingRow(
    recordSeconds: Int,
    palette: ChatPalette,
    onCancelRecording: () -> Unit,
    onStopRecording: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 8.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.width(8.dp))
        Box(Modifier.size(10.dp).clip(CircleShape).background(palette.recordDot))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = "正在录音 ${formatDuration(recordSeconds.toDouble())}",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = palette.topBarContent,
                maxLines = 1,
            )
            Text(
                text = "最长 60 秒，停止后自动发送",
                style = MaterialTheme.typography.labelSmall,
                color = palette.topBarMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        TextButton(onClick = onCancelRecording) {
            Text("取消", color = palette.topBarMuted)
        }
        Spacer(Modifier.width(4.dp))
        FilledIconButton(
            onClick = onStopRecording,
            modifier = Modifier.size(44.dp),
            shape = CircleShape,
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ),
        ) {
            Icon(
                ChatIcons.Stop,
                contentDescription = "停止录音并发送",
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.width(4.dp))
    }
}

@Composable
private fun ChatComposerRow(
    draft: String,
    sending: Boolean,
    draftError: String? = null,
    uploading: Boolean,
    palette: ChatPalette,
    maxLength: Int,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    onAttachClick: () -> Unit,
    onMicClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val showCounter = draft.length >= maxLength - 400
    val atLimit = draft.length >= maxLength
    val canSend = draft.isNotBlank() && draftError == null && !sending

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        IconButton(
            onClick = onAttachClick,
            enabled = !uploading,
        ) {
            if (uploading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
            } else {
                Icon(
                    ChatIcons.Attach,
                    contentDescription = "添加附件",
                    tint = palette.topBarMuted,
                )
            }
        }

        Column(modifier = Modifier.weight(1f)) {
            if (draftError != null) {
                Text(
                    text = draftError,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    modifier = Modifier
                        .padding(start = 12.dp, end = 12.dp, bottom = 3.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            if (showCounter) {
                Text(
                    text = "${draft.length}/$maxLength",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (atLimit) MaterialTheme.colorScheme.error else palette.topBarMuted,
                    maxLines = 1,
                    modifier = Modifier.padding(end = 10.dp, bottom = 2.dp).align(Alignment.End),
                )
            }
            BasicTextField(
                value = draft,
                onValueChange = { next ->
                    val clipped = if (next.length > maxLength) next.take(maxLength) else next
                    onDraftChange(clipped)
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = palette.composerText),
                maxLines = 5,
                interactionSource = interactionSource,
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    keyboardType = KeyboardType.Text,
                    imeAction = if (draft.isNotBlank()) ImeAction.Send else ImeAction.Default,
                ),
                keyboardActions = KeyboardActions(
                    onSend = { if (canSend) onSend() },
                ),
                decorationBox = { innerTextField ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 44.dp)
                            .background(palette.composerField, RoundedCornerShape(22.dp))
                            .border(
                                width = if (focused) 1.5.dp else 1.dp,
                                color = if (focused) palette.composerBorderFocused else palette.composerBorder,
                                shape = RoundedCornerShape(22.dp),
                            )
                            .padding(horizontal = 14.dp, vertical = 11.dp)
                            .semantics { contentDescription = "消息输入框" },
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (draft.isEmpty()) {
                            Text(
                                text = "发消息…",
                                style = MaterialTheme.typography.bodyLarge,
                                color = palette.placeholder,
                                maxLines = 1,
                            )
                        }
                        innerTextField()
                    }
                },
            )
        }

        Spacer(Modifier.width(4.dp))

        if (draft.isNotBlank()) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                FilledIconButton(
                    onClick = onSend,
                    enabled = canSend,
                    modifier = Modifier.size(42.dp),
                    shape = CircleShape,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        disabledContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.42f),
                        disabledContentColor = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.8f),
                    ),
                ) {
                    if (sending) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Icon(
                            ChatIcons.Send,
                            contentDescription = "发送",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        } else {
            IconButton(
                onClick = onMicClick,
                enabled = !uploading,
            ) {
                Icon(
                    ChatIcons.Mic,
                    contentDescription = "录制语音",
                    tint = palette.topBarMuted,
                )
            }
        }
    }
}
