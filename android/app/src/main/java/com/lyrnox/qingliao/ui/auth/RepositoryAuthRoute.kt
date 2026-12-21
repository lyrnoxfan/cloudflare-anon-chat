package com.lyrnox.qingliao.ui.auth

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
    AuthRoute(viewModel = authViewModel, onAuthenticated = onAuthenticated)
}
