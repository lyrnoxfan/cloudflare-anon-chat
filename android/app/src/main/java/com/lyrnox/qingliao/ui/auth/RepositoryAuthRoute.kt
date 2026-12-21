package com.lyrnox.qingliao.ui.auth

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lyrnox.qingliao.core.AppContainer
import com.lyrnox.qingliao.core.network.ApiErrorMessages
import com.lyrnox.qingliao.data.model.AuthState
import com.lyrnox.qingliao.feature.auth.AuthGateway
import com.lyrnox.qingliao.feature.auth.AuthRoute
import com.lyrnox.qingliao.feature.auth.AuthViewModel

/**
 * 2.0 欢迎/登录入口：把 feature/auth 的 [AuthViewModel] 直接接到
 * [AppContainer.authRepository]，不创建旧 MainViewModel / 旧 Store / 第二个 OkHttpClient。
 *
 * - 保存昵称来自当前 `AuthState.SignedOut.prefillNickname`；
 * - 登录走 `AuthRepository.signIn()`，成功后 authState 变为 SignedIn，由 AppShell 切到首页；
 * - 错误统一映射为用户可见文案（不暴露异常 toString / URL / 状态码）。
 */
@Composable
fun RepositoryAuthRoute(
    container: AppContainer,
    authEpoch: Int,
    onAuthenticated: () -> Unit,
) {
    val factory = remember(container, authEpoch) {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                val gateway = object : AuthGateway {
                    override fun savedNickname(): String =
                        (container.authRepository.authState.value as? AuthState.SignedOut)
                            ?.prefillNickname
                            .orEmpty()

                    override suspend fun signIn(nickname: String): Result<String> {
                        val result = container.authRepository.signIn(nickname)
                        return result.fold(
                            onSuccess = { profile -> Result.success(profile.nickname) },
                            onFailure = { error ->
                                val message = if (error is IllegalArgumentException) {
                                    error.message?.takeIf { it.isNotBlank() } ?: "请填写昵称"
                                } else {
                                    ApiErrorMessages.userMessage(error)
                                }
                                Result.failure(IllegalStateException(message))
                            },
                        )
                    }
                }
                return AuthViewModel(gateway) as T
            }
        }
    }
    val authViewModel: AuthViewModel = viewModel(key = "auth:$authEpoch", factory = factory)
    var showAccountLogin by remember { mutableStateOf(false) }
    AuthRoute(
        viewModel = authViewModel,
        onAuthenticated = onAuthenticated,
        onOpenAccountLogin = { showAccountLogin = true },
    )
    if (showAccountLogin) {
        AccountLoginDialog(
            container = container,
            onDismiss = { showAccountLogin = false },
        )
    }
}

@Composable
private fun AccountLoginDialog(
    container: AppContainer,
    onDismiss: () -> Unit,
) {
    val account = container.accountRepository
    val scope = rememberCoroutineScope()
    val remembered = remember { account.username() }
    var registerMode by remember { mutableStateOf(remembered.isBlank()) }
    var username by remember { mutableStateOf(remembered) }
    var password by remember { mutableStateOf("") }
    var nickname by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(if (registerMode) "注册轻聊账号" else "账号密码登录") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Text(
                    if (registerMode) "账号保存在服务端，换设备也能登录；密码只保存加盐哈希。"
                    else "使用轻聊账号与密码登录，聊天记录与房间权限会保留。",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                if (registerMode) {
                    OutlinedTextField(
                        value = nickname,
                        onValueChange = { nickname = it; error = null },
                        label = { Text("昵称（显示给聊天对象）") },
                        singleLine = true,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                }
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it; error = null },
                    label = { Text("账号（3–24 位字母/数字/_.-）") },
                    singleLine = true,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it; error = null },
                    label = { Text("密码") },
                    singleLine = true,
                    enabled = !busy,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                }
                Spacer(Modifier.height(4.dp))
                TextButton(
                    enabled = !busy,
                    onClick = { registerMode = !registerMode; error = null },
                    contentPadding = PaddingValues(0.dp),
                ) { Text(if (registerMode) "已有账号？去登录" else "没有账号？注册一个") }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    val validation = if (registerMode) {
                        account.validate(username, password) ?: if (nickname.trim().isEmpty()) "请填写昵称" else null
                    } else {
                        if (username.trim().isEmpty()) "请填写账号" else if (password.isEmpty()) "请填写密码" else null
                    }
                    if (validation != null) {
                        error = validation
                    } else {
                        busy = true
                        scope.launch {
                            val result = if (registerMode) {
                                account.register(username, password, nickname)
                            } else {
                                account.login(username, password)
                            }
                            result.fold(
                                onSuccess = { busy = false; onDismiss() },
                                onFailure = { e ->
                                    busy = false
                                    error = if (e is IllegalArgumentException) e.message ?: "操作失败" else ApiErrorMessages.userMessage(e)
                                },
                            )
                        }
                    }
                },
            ) { Text(if (busy) "请稍候…" else if (registerMode) "注册并进入" else "登录") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("取消") } },
    )
}
