package com.lyrnox.qingliao.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.lyrnox.qingliao.data.AuthRepository
import com.lyrnox.qingliao.data.ChatRepository
import com.lyrnox.qingliao.data.MediaRepository
import com.lyrnox.qingliao.data.SettingsRepository
import com.lyrnox.qingliao.data.model.AuthState
import com.lyrnox.qingliao.data.model.Conversation
import com.lyrnox.qingliao.data.model.ConversationKind
import com.lyrnox.qingliao.data.model.Friend
import com.lyrnox.qingliao.feature.contacts.FriendCodeUiState
import com.lyrnox.qingliao.feature.contacts.toUserMessage
import java.text.Normalizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 「我的」Tab 内可打开的对话框（均为覆盖层，不新增路由）。 */
enum class SettingsDialog {
    None,
    Nickname,
    Theme,
    Archived,
    ClearCache,
    ClearRooms,
    SignOut,
    Privacy,
    About,
    MyCode,
}

/** 一次性提示（Toast）。 */
sealed interface SettingsEffect {
    data class Toast(val text: String) : SettingsEffect
}

/** 设置页全部用户意图。 */
sealed interface SettingsIntent {
    data class OpenDialog(val dialog: SettingsDialog) : SettingsIntent
    data object DismissDialog : SettingsIntent
    data object CopyId : SettingsIntent

    data class NicknameInput(val value: String) : SettingsIntent
    data object SubmitNickname : SettingsIntent

    data class SelectTheme(val mode: Int) : SettingsIntent
    data class RestoreArchived(val roomId: String) : SettingsIntent
    data class OpenArchived(val roomId: String) : SettingsIntent
    data object ClearCache : SettingsIntent
    data object ClearLocalRooms : SettingsIntent
    data object MarkAllRead : SettingsIntent
    data object SignOut : SettingsIntent

    data object RetryFriendCode : SettingsIntent
}

data class SettingsUiState(
    val loading: Boolean = true,
    val nickname: String = "",
    val sessionId: String = "",
    val themeMode: Int = 0,
    val friendCount: Int = 0,
    val unreadCount: Int = 0,
    val archived: List<Conversation> = emptyList(),
    val localRoomCount: Int = 0,
    val cacheBytes: Long = 0L,
    val error: String? = null,
    val dialog: SettingsDialog = SettingsDialog.None,
    val nicknameInput: String = "",
    val nicknameError: String? = null,
    val nicknameSaving: Boolean = false,
    val cacheClearing: Boolean = false,
    val clearingRooms: Boolean = false,
    val friendCode: FriendCodeUiState = FriendCodeUiState.Idle,
) {
    /** 展示用短 ID（前 8 位）。 */
    val shortId: String get() = if (sessionId.isBlank()) "--------" else sessionId.take(8)
    val displayNickname: String get() = nickname.ifBlank { "未设置昵称" }
}

class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val authRepository: AuthRepository,
    private val mediaRepository: MediaRepository,
    private val chatRepository: ChatRepository,
) : ViewModel() {

    private data class RepoSnapshot(
        val loading: Boolean = true,
        val nickname: String = "",
        val sessionId: String = "",
        val themeMode: Int = 0,
        val active: List<Conversation> = emptyList(),
        val archived: List<Conversation> = emptyList(),
        val friends: List<Friend> = emptyList(),
        val cacheBytes: Long = 0L,
        val error: String? = null,
    )

    private data class LocalState(
        val dialog: SettingsDialog = SettingsDialog.None,
        val nicknameInput: String = "",
        val nicknameError: String? = null,
        val nicknameSaving: Boolean = false,
        val cacheClearing: Boolean = false,
        val clearingRooms: Boolean = false,
        val friendCode: FriendCodeUiState = FriendCodeUiState.Idle,
    )

    private val local = MutableStateFlow(LocalState())
    private val _effects = Channel<SettingsEffect>(Channel.BUFFERED)
    val effects: Flow<SettingsEffect> = _effects.receiveAsFlow()

    private val coreFlow = combine(
        authRepository.authState,
        settingsRepository.themeMode,
        chatRepository.observeConversations(false),
    ) { auth, theme, active -> Triple(auth, theme, active) }

    private val extraFlow = combine(
        chatRepository.observeConversations(true),
        chatRepository.observeFriends(),
        mediaRepository.observeCacheBytes(),
    ) { archived, friends, cache -> Triple(archived, friends, cache) }

    private val repoSnapshot: StateFlow<RepoSnapshot> = combine(coreFlow, extraFlow) { core, extra ->
        val (auth, theme, active) = core
        val (archived, friends, cache) = extra
        val profile = (auth as? AuthState.SignedIn)?.profile
        RepoSnapshot(
            loading = auth is AuthState.Restoring,
            nickname = profile?.nickname.orEmpty(),
            sessionId = profile?.id.orEmpty(),
            themeMode = theme.coerceIn(0, 2),
            active = active,
            // 大厅不支持归档/恢复等操作，这里防御性过滤，避免展示不支持的项。
            archived = archived.filter { it.kind != ConversationKind.LOBBY },
            friends = friends,
            cacheBytes = cache.coerceAtLeast(0L),
        )
    }.catch { e ->
        emit(RepoSnapshot(loading = false, error = e.toUserMessage()))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RepoSnapshot())

    val uiState: StateFlow<SettingsUiState> = combine(repoSnapshot, local) { repo, l ->
        val nonLobby = repo.active.filter { it.kind != ConversationKind.LOBBY }
        SettingsUiState(
            loading = repo.loading,
            nickname = repo.nickname,
            sessionId = repo.sessionId,
            themeMode = repo.themeMode,
            friendCount = repo.friends.size,
            unreadCount = nonLobby.sumOf { it.unreadCount.coerceAtLeast(0) },
            archived = repo.archived,
            localRoomCount = repo.active.count { it.kind == ConversationKind.ROOM },
            cacheBytes = repo.cacheBytes,
            error = repo.error,
            dialog = l.dialog,
            nicknameInput = l.nicknameInput,
            nicknameError = l.nicknameError,
            nicknameSaving = l.nicknameSaving,
            cacheClearing = l.cacheClearing,
            clearingRooms = l.clearingRooms,
            friendCode = l.friendCode,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    fun onIntent(intent: SettingsIntent) {
        when (intent) {
            is SettingsIntent.OpenDialog -> openDialog(intent.dialog)
            SettingsIntent.DismissDialog -> dismissDialog()
            SettingsIntent.CopyId -> toast("已复制 ID")

            is SettingsIntent.NicknameInput -> local.update {
                it.copy(nicknameInput = intent.value.take(64), nicknameError = null)
            }
            SettingsIntent.SubmitNickname -> submitNickname()

            is SettingsIntent.SelectTheme -> selectTheme(intent.mode)
            is SettingsIntent.RestoreArchived -> restoreArchived(intent.roomId)
            is SettingsIntent.OpenArchived -> local.update { it.copy(dialog = SettingsDialog.None) }
            SettingsIntent.ClearCache -> clearCache()
            SettingsIntent.ClearLocalRooms -> clearLocalRooms()
            SettingsIntent.MarkAllRead -> markAllRead()
            SettingsIntent.SignOut -> signOut()

            SettingsIntent.RetryFriendCode -> loadFriendCode(force = true)
        }
    }

    private fun toast(text: String) {
        _effects.trySend(SettingsEffect.Toast(text))
    }

    private fun openDialog(dialog: SettingsDialog) {
        if (dialog == SettingsDialog.None) {
            dismissDialog()
            return
        }
        local.update { current ->
            when (dialog) {
                SettingsDialog.Nickname -> current.copy(
                    dialog = dialog,
                    nicknameInput = repoSnapshot.value.nickname,
                    nicknameError = null,
                )
                else -> current.copy(dialog = dialog)
            }
        }
        if (dialog == SettingsDialog.MyCode && local.value.friendCode !is FriendCodeUiState.Ready) {
            loadFriendCode()
        }
    }

    private fun dismissDialog() {
        if (local.value.nicknameSaving || local.value.cacheClearing || local.value.clearingRooms) return
        local.update { it.copy(dialog = SettingsDialog.None, nicknameError = null) }
    }

    private fun submitNickname() {
        if (local.value.nicknameSaving) return
        val raw = local.value.nicknameInput
        val error = validateNickname(raw)
        if (error != null) {
            local.update { it.copy(nicknameError = error) }
            return
        }
        local.update { it.copy(nicknameSaving = true, nicknameError = null) }
        viewModelScope.launch {
            try {
                authRepository.changeNickname(normalizeNickname(raw)).fold(
                    onSuccess = {
                        local.update {
                            it.copy(nicknameSaving = false, dialog = SettingsDialog.None, nicknameInput = "")
                        }
                        toast("昵称已更新")
                    },
                    onFailure = { e ->
                        local.update { it.copy(nicknameSaving = false, nicknameError = e.toUserMessage()) }
                    },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                local.update { it.copy(nicknameSaving = false, nicknameError = e.toUserMessage()) }
            }
        }
    }

    private fun selectTheme(mode: Int) {
        val clamped = mode.coerceIn(0, 2)
        local.update { it.copy(dialog = SettingsDialog.None) }
        viewModelScope.launch {
            try {
                settingsRepository.setThemeMode(clamped)
                toast("外观已更新")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                toast(e.toUserMessage())
            }
        }
    }

    private fun restoreArchived(roomId: String) {
        viewModelScope.launch {
            try {
                chatRepository.setArchived(roomId, false)
                toast("已恢复到会话列表")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                toast(e.toUserMessage())
            }
        }
    }

    private fun clearCache() {
        if (local.value.cacheClearing) return
        local.update { it.copy(cacheClearing = true) }
        viewModelScope.launch {
            try {
                mediaRepository.clearCache()
                local.update { it.copy(cacheClearing = false, dialog = SettingsDialog.None) }
                toast("已清除缓存")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                local.update { it.copy(cacheClearing = false) }
                toast(e.toUserMessage())
            }
        }
    }

    private fun clearLocalRooms() {
        if (local.value.clearingRooms) return
        local.update { it.copy(clearingRooms = true) }
        viewModelScope.launch {
            try {
                chatRepository.clearLocalRooms()
                local.update { it.copy(clearingRooms = false, dialog = SettingsDialog.None) }
                toast("已清理本地房间")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                local.update { it.copy(clearingRooms = false) }
                toast(e.toUserMessage())
            }
        }
    }

    private fun markAllRead() {
        viewModelScope.launch {
            try {
                chatRepository.markAllRead()
                toast("已全部标为已读")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                toast(e.toUserMessage())
            }
        }
    }

    private fun signOut() {
        local.update {
            it.copy(
                dialog = SettingsDialog.None,
                nicknameInput = "",
                nicknameError = null,
                friendCode = FriendCodeUiState.Idle,
            )
        }
        viewModelScope.launch {
            try {
                // AuthRepository.signOut() 清理 cookie/identity（重启后不会自动登录），
                // 并处理敏感缓存；本地会话、好友与草稿保留。
                authRepository.signOut()
                toast("已退出当前身份")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                toast(e.toUserMessage())
            }
        }
    }

    private fun loadFriendCode(force: Boolean = false) {
        if (!force && local.value.friendCode is FriendCodeUiState.Loading) return
        local.update { it.copy(friendCode = FriendCodeUiState.Loading) }
        viewModelScope.launch {
            try {
                val code = chatRepository.myFriendCode().getOrThrow()
                local.update { it.copy(friendCode = FriendCodeUiState.Ready(code)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                local.update { it.copy(friendCode = FriendCodeUiState.Failed(e.toUserMessage())) }
            }
        }
    }

    companion object {
        fun factory(
            settingsRepository: SettingsRepository,
            authRepository: AuthRepository,
            mediaRepository: MediaRepository,
            chatRepository: ChatRepository,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                SettingsViewModel(settingsRepository, authRepository, mediaRepository, chatRepository)
            }
        }
    }
}

/** 昵称规范化：NFKC、去零宽/软连字符、trim（与契约 §5.4 一致）。 */
internal fun normalizeNickname(raw: String): String =
    Normalizer.normalize(raw, Normalizer.Form.NFKC)
        .replace(Regex("[\\u200B-\\u200D\\uFEFF\\u00AD]"), "")
        .trim()

/** 返回 null 表示通过；否则返回就地错误文案。 */
internal fun validateNickname(raw: String): String? {
    val v = normalizeNickname(raw)
    return when {
        v.isEmpty() -> "请填写昵称"
        v.length > 32 -> "昵称最多 32 个字符"
        else -> null
    }
}
