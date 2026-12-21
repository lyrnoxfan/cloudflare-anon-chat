package com.lyrnox.qingliao.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.lyrnox.qingliao.QingliaoApplication
import com.lyrnox.qingliao.core.AppContainer
import com.lyrnox.qingliao.core.network.ApiErrorMessages
import com.lyrnox.qingliao.core.network.NetworkMonitor
import com.lyrnox.qingliao.data.AuthRepository
import com.lyrnox.qingliao.data.ChatRepository
import com.lyrnox.qingliao.data.MediaRepository
import com.lyrnox.qingliao.data.SettingsRepository
import com.lyrnox.qingliao.data.model.AuthState
import com.lyrnox.qingliao.data.model.Conversation as DomainConversation
import com.lyrnox.qingliao.data.model.ConversationKind
import com.lyrnox.qingliao.data.model.Friend
import com.lyrnox.qingliao.feature.home.ChatsPaneContent
import com.lyrnox.qingliao.feature.home.HomeDialog
import com.lyrnox.qingliao.feature.home.HomeDialogHost
import com.lyrnox.qingliao.feature.home.HomeEvent
import com.lyrnox.qingliao.feature.home.HomeFilter
import com.lyrnox.qingliao.feature.home.HomeUiState
import com.lyrnox.qingliao.Conversation as LegacyConversation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * 2.0 会话列表数据源：完全由 [ChatRepository] / [AuthRepository] / [SettingsRepository]
 * 驱动，不创建旧 MainViewModel / 旧 Store / 第二个 OkHttpClient。
 *
 * 输出与 T7 [ChatsPaneContent] 对齐的 [HomeUiState]（旧领域模型仅作 UI 适配）。
 */
class RepositoryChatsViewModel(
    private val chatRepository: ChatRepository,
    private val authRepository: AuthRepository,
    private val settingsRepository: SettingsRepository,
    private val mediaRepository: MediaRepository,
    private val networkMonitor: NetworkMonitor,
) : ViewModel() {

    private data class Extra(
        val error: String? = null,
        val refreshing: Boolean = false,
    )

    private val query = MutableStateFlow("")
    private val filter = MutableStateFlow(HomeFilter.ALL)
    private val extra = MutableStateFlow(Extra())

    private val _state = MutableStateFlow(HomeUiState(loading = true))
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            combine(
                query,
                filter,
                chatRepository.observeConversations(false),
                chatRepository.observeConversations(true),
                chatRepository.observeFriends(),
            ) { q, f, active, archived, friends ->
                Raw(q, f, active, archived, friends)
            }.combine(authRepository.authState) { raw, auth -> raw.copy(auth = auth) }
                .combine(settingsRepository.themeMode) { raw, theme -> raw.copy(theme = theme) }
                .combine(networkMonitor.isOnline) { raw, online -> raw.copy(online = online) }
                .combine(extra) { raw, ex -> raw.copy(extra = ex) }
                .collect { raw ->
                    _state.value = buildState(raw)
                }
        }
    }

    private data class Raw(
        val query: String,
        val filter: HomeFilter,
        val active: List<DomainConversation>,
        val archived: List<DomainConversation>,
        val friends: List<Friend>,
        val auth: AuthState = AuthState.Restoring,
        val theme: Int = 0,
        val online: Boolean = true,
        val extra: Extra = Extra(),
    )

    private fun buildState(raw: Raw): HomeUiState {
        val active = raw.active.map { it.toLegacy() }
        val archived = raw.archived.map { it.toLegacy() }
        val friends = raw.friends.map { friend ->
            (friend.conversation ?: DomainConversation(
                roomId = friend.roomId,
                name = friend.displayName,
                kind = ConversationKind.FRIEND,
            )).toLegacy()
        }
        val signedIn = raw.auth is AuthState.SignedIn
        val profile = (raw.auth as? AuthState.SignedIn)?.profile
        val q = raw.query.trim().lowercase()
        val visible = active.filter { c ->
            val matchesFilter = when (raw.filter) {
                HomeFilter.ALL -> true
                HomeFilter.UNREAD -> c.unread > 0
                HomeFilter.ROOMS -> c.kind == "room"
            }
            matchesFilter && (q.isEmpty() || c.name.lowercase().contains(q) || c.preview.lowercase().contains(q))
        }
        return HomeUiState(
            nickname = profile?.nickname.orEmpty(),
            identity = profile?.id.orEmpty(),
            conversations = active,
            visibleConversations = visible,
            friends = friends,
            query = raw.query,
            filter = raw.filter,
            archivedCount = archived.size,
            unreadTotal = active.filter { it.roomId != "lobby" }.sumOf { it.unread.coerceAtLeast(0) },
            themeMode = raw.theme.coerceIn(0, 2),
            signedIn = signedIn,
            loading = false,
            refreshing = raw.extra.refreshing,
            offline = !raw.online,
            error = raw.extra.error,
        )
    }

    private fun Throwable.friendly(): String = when (this) {
        is IllegalArgumentException ->
            message?.takeIf { it.isNotBlank() } ?: "操作失败，请稍后重试"
        is IllegalStateException ->
            message?.takeIf { it.isNotBlank() && it.length <= 120 } ?: "操作失败，请稍后重试"
        else -> ApiErrorMessages.userMessage(this)
    }

    private fun DomainConversation.toLegacy(): LegacyConversation = LegacyConversation(
        roomId = roomId,
        name = name,
        kind = kind.value,
        preview = preview,
        time = lastMessageAt,
        unread = unreadCount,
        password = "",
        pinned = pinned,
        muted = muted,
        archived = archived,
        lastMessageId = lastMessageId,
    )

    fun onEvent(event: HomeEvent) {
        when (event) {
            is HomeEvent.QueryChanged -> query.value = event.query.take(80)
            is HomeEvent.FilterChanged -> filter.value = event.filter
            HomeEvent.ClearFilters -> {
                query.value = ""
                filter.value = HomeFilter.ALL
            }
            HomeEvent.Refresh -> {
                extra.value = extra.value.copy(error = null, refreshing = true)
                viewModelScope.launch {
                    delay(250)
                    extra.value = extra.value.copy(refreshing = false)
                }
            }
            is HomeEvent.SetPinned -> runAction { chatRepository.setPinned(event.roomId, event.pinned) }
            is HomeEvent.SetMuted -> runAction { chatRepository.setMuted(event.roomId, event.muted) }
            is HomeEvent.SetArchived -> runAction { chatRepository.setArchived(event.roomId, event.archived) }
            is HomeEvent.MarkRead -> runAction { chatRepository.markRead(event.roomId) }
            is HomeEvent.MarkUnread -> runAction { chatRepository.markUnread(event.roomId) }
            is HomeEvent.RemoveConversation -> runAction { chatRepository.deleteConversation(event.roomId) }
            is HomeEvent.RemoveFriend -> runAction { chatRepository.removeFriend(event.roomId) }
            is HomeEvent.SetFriendNote -> runAction { chatRepository.setFriendNote(event.roomId, event.note) }
            HomeEvent.MarkAllRead -> runAction { chatRepository.markAllRead() }
            HomeEvent.ClearLocalRooms -> runAction { chatRepository.clearLocalRooms() }
            HomeEvent.ClearMediaCache -> runAction { mediaRepository.clearCache() }
            is HomeEvent.ChangeTheme -> runAction { settingsRepository.setThemeMode(event.mode) }
        }
    }

    private fun runAction(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                extra.value = extra.value.copy(error = e.friendly())
            }
        }
    }

    fun createRoom(name: String, password: String, customRoomId: String, onDone: (String?, String?) -> Unit) {
        viewModelScope.launch {
            chatRepository.createRoom(name, password, customRoomId.ifBlank { null }).fold(
                onSuccess = { roomId -> onDone(roomId, null) },
                onFailure = { error -> onDone(null, error.friendly()) },
            )
        }
    }

    fun joinRoom(roomId: String, password: String, onDone: (String?, String?) -> Unit) {
        viewModelScope.launch {
            chatRepository.joinRoom(roomId, password).fold(
                onSuccess = { id -> onDone(id, null) },
                onFailure = { error -> onDone(null, error.friendly()) },
            )
        }
    }

    fun addFriend(rawCode: String, onDone: (String?) -> Unit) {
        viewModelScope.launch {
            chatRepository.addFriend(rawCode).fold(
                onSuccess = { onDone(null) },
                onFailure = { error -> onDone(error.friendly()) },
            )
        }
    }

    fun myFriendCode(onDone: (String?, String?) -> Unit) {
        viewModelScope.launch {
            chatRepository.myFriendCode().fold(
                onSuccess = { code -> onDone(code, null) },
                onFailure = { error -> onDone(null, error.friendly()) },
            )
        }
    }

    fun saveFriendNote(roomId: String, note: String, onDone: (String?) -> Unit) {
        viewModelScope.launch {
            try {
                chatRepository.setFriendNote(roomId, note)
                onDone(null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                onDone(e.friendly())
            }
        }
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                RepositoryChatsViewModel(
                    chatRepository = container.chatRepository,
                    authRepository = container.authRepository,
                    settingsRepository = container.settingsRepository,
                    mediaRepository = container.mediaRepository,
                    networkMonitor = container.networkMonitor,
                )
            }
        }
    }
}

/**
 * 契约入口 `ChatsPane(onOpenConversation)` 的 2.0 实现：
 * 复用 T7 的 [ChatsPaneContent] 与 [HomeDialogHost]，数据全部来自 [ChatRepository]。
 */
@Composable
fun RepositoryChatsPane(onOpenConversation: (String) -> Unit) {
    val context = LocalContext.current
    val container = remember(context) {
        (context.applicationContext as QingliaoApplication).container
    }
    val vm: RepositoryChatsViewModel = viewModel(factory = RepositoryChatsViewModel.factory(container))
    val state by vm.state.collectAsState()
    var dialog by remember { mutableStateOf<HomeDialog?>(null) }

    ChatsPaneContent(
        state = state,
        onEvent = vm::onEvent,
        onOpenConversation = onOpenConversation,
        onCreateRoom = { dialog = HomeDialog.CreateRoom },
        onJoinRoom = { dialog = HomeDialog.JoinRoom },
    )
    HomeDialogHost(
        dialog = dialog,
        onDismiss = { dialog = null },
        onOpenConversation = onOpenConversation,
        submitCreateRoom = vm::createRoom,
        submitJoinRoom = vm::joinRoom,
        submitAddFriend = vm::addFriend,
        loadMyFriendCode = vm::myFriendCode,
        saveFriendNote = vm::saveFriendNote,
    )
}
