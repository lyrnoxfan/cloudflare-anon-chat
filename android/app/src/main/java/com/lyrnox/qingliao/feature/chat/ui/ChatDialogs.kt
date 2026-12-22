package com.lyrnox.qingliao.feature.chat.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

/**
 * 房间口令输入对话框（403 授权过期且续期失败时由 ChatPane 弹出）。
 * 保留草稿与本地消息；提交失败的错误就地显示在输入框下方。
 */
@Composable
fun ChatPasswordDialog(
    visible: Boolean,
    error: String?,
    palette: ChatPalette,
    onSubmit: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    if (!visible) return
    var password by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    val shownError = localError ?: error

    fun submit() {
        when {
            password.isBlank() -> localError = "请输入房间口令"
            password.length > 128 -> localError = "口令最多 128 个字符"
            else -> {
                localError = null
                onSubmit(password)
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.sheet,
        titleContentColor = palette.sheetContent,
        textContentColor = palette.sheetContent,
        shape = RoundedCornerShape(22.dp),
        title = { Text("输入房间口令", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Text(
                    text = "房间授权已过期，输入正确口令后会自动重新连接，草稿和未发送消息都会保留。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.sheetMuted,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = {
                        password = if (it.length > 128) it.take(128) else it
                        localError = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("房间口令") },
                    placeholder = { Text("输入创建房间时设置的口令") },
                    isError = shownError != null,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = palette.sheetContent,
                        unfocusedTextColor = palette.sheetContent,
                        focusedContainerColor = palette.composerField,
                        unfocusedContainerColor = palette.composerField,
                    ),
                )
                if (shownError != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = shownError,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { submit() }) { Text("进入房间") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}
