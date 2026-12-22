package com.lyrnox.qingliao.data

import com.lyrnox.qingliao.core.network.ApiErrorKind
import com.lyrnox.qingliao.core.network.ApiErrorMessages
import com.lyrnox.qingliao.core.network.ApiEvent
import com.lyrnox.qingliao.core.network.ApiException
import com.lyrnox.qingliao.core.network.QingliaoApi
import com.lyrnox.qingliao.core.storage.AppPreferences
import com.lyrnox.qingliao.core.storage.StorageGate
import com.lyrnox.qingliao.data.model.AuthState
import com.lyrnox.qingliao.data.model.SessionProfile
import java.text.Normalizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 认证与匿名会话生命周期（DATA-CONTRACT §6.2）。
 * - 显式登录态：仅 AuthState.SignedIn 视为已登录；显式退出/会话过期写 explicit_sign_out。
 * - 401 由 api.events 触发 expireSession()，幂等只生效一次。
 */
class AuthRepository(
    private val api: QingliaoApi,
    private val prefs: AppPreferences,
    private val scope: CoroutineScope,
    private val storageGate: StorageGate? = null,
) {
    private val _authState = MutableStateFlow<AuthState>(AuthState.Restoring)
    val authState: StateFlow<AuthState> = _authState.asStateFlow()

    private val mutex = Mutex()

    init {
        scope.launch {
            api.events.collect { event ->
                if (event is ApiEvent.SessionExpired) expireSession()
            }
        }
    }

    fun currentSessionId(): String? {
        val signedIn = _authState.value as? AuthState.SignedIn ?: return null
        return signedIn.profile.id
    }

    suspend fun restore() {
        storageGate?.awaitReady()
        mutex.withLock {
            val savedNickname = prefs.nickname()
            if (prefs.explicitSignOut()) {
                _authState.value = AuthState.SignedOut(prefillNickname = savedNickname)
                return
            }
            if (savedNickname.isBlank()) {
                _authState.value = AuthState.SignedOut(prefillNickname = "")
                return
            }
            _authState.value = AuthState.Restoring
            val session = try {
                api.getSession()
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiException) {
                if (e.isSessionExpired) {
                    null
                } else if (e.retryable) {
                    offlineSignedIn(savedNickname)
                    return
                } else {
                    _authState.value = AuthState.SignedOut(
                        notice = ApiErrorMessages.userMessage(e),
                        prefillNickname = savedNickname,
                    )
                    return
                }
            } catch (_: Throwable) {
                offlineSignedIn(savedNickname)
                return
            }

            if (session != null) {
                val nickname = session.nickname.ifBlank { savedNickname }
                prefs.setNickname(nickname)
                prefs.setIdentity(session.id)
                prefs.setAccountUsername(session.account.orEmpty())
                prefs.markSignedIn()
                _authState.value = AuthState.SignedIn(SessionProfile(session.id, nickname))
                return
            }

            // 401：用保存昵称自动续期一次。
            try {
                val renewed = api.createSession(savedNickname)
                val nickname = renewed.nickname.ifBlank { savedNickname }
                prefs.setNickname(nickname)
                prefs.setIdentity(renewed.id)
                prefs.setAccountUsername(renewed.account.orEmpty())
                prefs.markSignedIn()
                _authState.value = AuthState.SignedIn(SessionProfile(renewed.id, nickname))
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiException) {
                if (e.retryable) {
                    offlineSignedIn(savedNickname)
                } else {
                    _authState.value = AuthState.SignedOut(
                        notice = ApiErrorMessages.userMessage(e),
                        prefillNickname = savedNickname,
                    )
                }
            } catch (_: Throwable) {
                offlineSignedIn(savedNickname)
            }
        }
    }

    suspend fun signIn(nickname: String): Result<SessionProfile> {
        val normalized = normalizeNickname(nickname)
        val validation = validateNickname(normalized)
        if (validation != null) return Result.failure(IllegalArgumentException(validation))
        return mutex.withLock {
            val previous = _authState.value
            _authState.value = AuthState.SigningIn
            try {
                val session = api.createSession(normalized)
                val profile = saveSignedIn(session.id, session.nickname.ifBlank { normalized }, session.account)
                _authState.value = AuthState.SignedIn(profile)
                Result.success(profile)
            } catch (e: CancellationException) {
                _authState.value = previous
                throw e
            } catch (e: Throwable) {
                _authState.value = when {
                    previous is AuthState.SignedIn -> previous
                    else -> AuthState.SignedOut(prefillNickname = normalized)
                }
                Result.failure(e)
            }
        }
    }

    suspend fun changeNickname(nickname: String): Result<SessionProfile> {
        val normalized = normalizeNickname(nickname)
        val validation = validateNickname(normalized)
        if (validation != null) return Result.failure(IllegalArgumentException(validation))
        return mutex.withLock {
            val previous = _authState.value
            try {
                val session = api.createSession(normalized)
                val profile = saveSignedIn(session.id, session.nickname.ifBlank { normalized }, session.account)
                _authState.value = AuthState.SignedIn(profile)
                Result.success(profile)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _authState.value = previous
                Result.failure(e)
            }
        }
    }

    suspend fun registerAccount(username: String, password: String, nickname: String): Result<SessionProfile> {
        val normalized = normalizeNickname(nickname)
        validateNickname(normalized)?.let { return Result.failure(IllegalArgumentException(it)) }
        return mutex.withLock {
            val previous = _authState.value
            _authState.value = AuthState.SigningIn
            try {
                val session = api.registerAccount(username.trim().lowercase(), password, normalized)
                val profile = saveSignedIn(session.id, session.nickname.ifBlank { normalized }, session.account)
                _authState.value = AuthState.SignedIn(profile)
                Result.success(profile)
            } catch (e: CancellationException) {
                _authState.value = previous
                throw e
            } catch (e: Throwable) {
                _authState.value = previous
                Result.failure(e)
            }
        }
    }

    suspend fun loginAccount(username: String, password: String): Result<SessionProfile> {
        return mutex.withLock {
            val previous = _authState.value
            _authState.value = AuthState.SigningIn
            try {
                val session = api.loginAccount(username.trim().lowercase(), password)
                val profile = saveSignedIn(session.id, session.nickname, session.account)
                _authState.value = AuthState.SignedIn(profile)
                Result.success(profile)
            } catch (e: CancellationException) {
                _authState.value = previous
                throw e
            } catch (e: Throwable) {
                _authState.value = previous
                Result.failure(e)
            }
        }
    }

    suspend fun changePassword(current: String, next: String): Result<Unit> {
        return try {
            api.changePassword(current, next)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        }
    }

    suspend fun signOut() {
        mutex.withLock {
            api.clearAuth()
            prefs.signOut()
            _authState.value = AuthState.SignedOut(prefillNickname = prefs.nickname())
        }
    }

    suspend fun expireSession() {
        mutex.withLock {
            if (_authState.value is AuthState.SignedOut) return
            api.clearAuth()
            prefs.setIdentity("")
            prefs.setExplicitSignOut(true)
            _authState.value = AuthState.SignedOut(
                notice = ApiErrorMessages.SESSION_EXPIRED_MESSAGE,
                prefillNickname = prefs.nickname(),
            )
        }
    }

    private fun saveSignedIn(id: String, nickname: String, account: String? = null): SessionProfile {
        prefs.setNickname(nickname)
        prefs.setIdentity(id)
        prefs.setAccountUsername(account.orEmpty())
        prefs.markSignedIn()
        return SessionProfile(id, nickname)
    }

    private fun offlineSignedIn(savedNickname: String) {
        val id = prefs.identity()
        _authState.value = AuthState.SignedIn(SessionProfile(id, savedNickname))
    }

    companion object {
        fun normalizeNickname(raw: String): String = try {
            Normalizer.normalize(raw, Normalizer.Form.NFKC)
        } catch (_: Exception) {
            raw
        }.replace(Regex("[\\u200B-\\u200D\\uFEFF\\u00AD]"), "").trim()

        fun validateNickname(normalized: String): String? = when {
            normalized.isEmpty() -> "请填写昵称"
            normalized.codePointCount(0, normalized.length) > 32 -> "昵称最多 32 个字符"
            else -> null
        }
    }
}
