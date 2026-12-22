package com.lyrnox.qingliao.feature.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lyrnox.qingliao.MainViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.text.Normalizer
import kotlin.coroutines.resume

/** 欢迎 / 登录页的单一不可变状态。 */
data class AuthUiState(
    val nickname: String = "",
    val busy: Boolean = false,
    val error: String? = null,
    /** 冷启动恢复会话期间展示启动态（T4 AuthRepository 接入后使用）。 */
    val restoring: Boolean = false,
) {
    val canSubmit: Boolean get() = !busy && !restoring
}

sealed interface AuthEvent {
    data class NicknameChanged(val value: String) : AuthEvent
    data object Submit : AuthEvent
    data object ErrorDismissed : AuthEvent
}

/** 一次性登录结果事件：不放入持久 UiState，退出后重新进入欢迎页不会重复触发。 */
sealed interface AuthEffect {
    data class Authenticated(val nickname: String) : AuthEffect
}

/**
 * 欢迎页与数据层之间的最小网关。
 * 过渡期由 [MainViewModelAuthGateway] 适配旧 MainViewModel；
 * T4 落地后可换成基于 AuthRepository 的实现，UI 与 ViewModel 不变。
 */
interface AuthGateway {
    fun savedNickname(): String
    suspend fun signIn(nickname: String): Result<String>
}

class MainViewModelAuthGateway(private val vm: MainViewModel) : AuthGateway {
    override fun savedNickname(): String = vm.store.nickname()

    override suspend fun signIn(nickname: String): Result<String> = suspendCancellableCoroutine { cont ->
        vm.signIn(nickname) { error ->
            if (cont.isActive) {
                if (error == null) {
                    cont.resume(Result.success(nickname))
                } else {
                    cont.resume(Result.failure(IllegalStateException(error)))
                }
            }
        }
    }
}

/** 昵称规范化：NFKC、去零宽 / 软连字符、trim（契约 §5.4）。 */
internal fun normalizeNickname(raw: String): String {
    val nfkc = try {
        Normalizer.normalize(raw, Normalizer.Form.NFKC)
    } catch (_: Exception) {
        raw
    }
    val sb = StringBuilder(nfkc.length)
    for (ch in nfkc) {
        if (ch == '\u200B' || ch == '\u200C' || ch == '\u200D' || ch == '\uFEFF' || ch == '\u00AD') continue
        sb.append(ch)
    }
    return sb.toString().trim()
}

internal fun nicknameLength(raw: String): Int {
    val normalized = normalizeNickname(raw)
    return normalized.codePointCount(0, normalized.length)
}

/** 返回用户可见错误；null 表示通过。 */
internal fun validateNickname(raw: String): String? {
    val normalized = normalizeNickname(raw)
    return when {
        normalized.isEmpty() -> "请填写昵称"
        normalized.codePointCount(0, normalized.length) > MAX_NICKNAME_LENGTH -> "昵称最多 32 个字符"
        else -> null
    }
}

internal fun friendlyAuthError(message: String?): String {
    val text = message?.trim().orEmpty()
    return when {
        text.isEmpty() -> "登录失败，请稍后重试"
        text.startsWith("java.") || text.startsWith("okhttp3.") || text.contains("http://") || text.contains("https://") ->
            "登录失败，请检查网络后重试"
        else -> text
    }
}

const val MAX_NICKNAME_LENGTH = 32

class AuthViewModel(
    private val gateway: AuthGateway,
    initialNickname: String = gateway.savedNickname(),
) : ViewModel() {

    private val _state = MutableStateFlow(
        AuthUiState(nickname = normalizeNickname(initialNickname).take(MAX_NICKNAME_LENGTH * 2))
    )
    val state: StateFlow<AuthUiState> = _state.asStateFlow()

    private val _effects = Channel<AuthEffect>(Channel.BUFFERED)
    val effects: Flow<AuthEffect> = _effects.receiveAsFlow()

    fun onEvent(event: AuthEvent) {
        when (event) {
            is AuthEvent.NicknameChanged -> {
                val current = _state.value
                if (current.busy) return
                _state.value = current.copy(nickname = event.value.take(MAX_NICKNAME_LENGTH * 2), error = null)
            }
            AuthEvent.Submit -> submit()
            AuthEvent.ErrorDismissed -> _state.value = _state.value.copy(error = null)
        }
    }

    /** 每次进入欢迎页（含退出登录后重新进入）重置瞬时状态，确保可以重新登录。 */
    fun onAuthScreenEntered() {
        val current = _state.value
        val prefill = if (current.nickname.isBlank()) {
            normalizeNickname(gateway.savedNickname()).take(MAX_NICKNAME_LENGTH * 2)
        } else {
            current.nickname
        }
        _state.value = current.copy(
            nickname = prefill,
            busy = false,
            error = null,
            restoring = false,
        )
    }

    fun setRestoring(restoring: Boolean) {
        _state.value = _state.value.copy(restoring = restoring)
    }

    private fun submit() {
        val current = _state.value
        if (current.busy || current.restoring) return
        val error = validateNickname(current.nickname)
        if (error != null) {
            _state.value = current.copy(error = error)
            return
        }
        val normalized = normalizeNickname(current.nickname)
        _state.value = current.copy(nickname = normalized, busy = true, error = null)
        viewModelScope.launch {
            val result = try {
                gateway.signIn(normalized)
            } catch (e: Exception) {
                Result.failure(e)
            }
            if (result.isSuccess) {
                _state.value = _state.value.copy(busy = false, error = null)
                _effects.trySend(AuthEffect.Authenticated(normalized))
            } else {
                _state.value = _state.value.copy(
                    busy = false,
                    error = friendlyAuthError(result.exceptionOrNull()?.message),
                )
            }
        }
    }
}
