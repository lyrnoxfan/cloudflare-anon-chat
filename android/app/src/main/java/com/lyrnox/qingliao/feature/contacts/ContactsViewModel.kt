package com.lyrnox.qingliao.feature.contacts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.lyrnox.qingliao.data.ChatRepository
import com.lyrnox.qingliao.data.model.Friend
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 我的好友码（QLF1）展示状态。 */
sealed interface FriendCodeUiState {
    data object Idle : FriendCodeUiState
    data object Loading : FriendCodeUiState
    data class Ready(val code: String) : FriendCodeUiState
    data class Failed(val message: String) : FriendCodeUiState
}

/** 好友备注编辑框状态。 */
data class NoteEditorState(
    val roomId: String,
    val displayName: String,
    val initialNote: String,
)

/** 一次性提示（Toast），不塞进 UiState，避免旋转重复消费。 */
sealed interface ContactsEffect {
    data class Toast(val text: String) : ContactsEffect
}

/** 联系人页面的全部用户意图。 */
sealed interface ContactsIntent {
    data class QueryChange(val value: String) : ContactsIntent
    data object ClearQuery : ContactsIntent
    data object RetryLoad : ContactsIntent

    data object OpenMyCode : ContactsIntent
    data object RetryMyCode : ContactsIntent
    data object DismissMyCode : ContactsIntent

    data object OpenAddFriend : ContactsIntent
    data object DismissAddFriend : ContactsIntent
    data class AddFriend(val rawCode: String) : ContactsIntent

    data class RequestNote(val roomId: String) : ContactsIntent
    data object DismissNote : ContactsIntent
    data class SaveNote(val roomId: String, val note: String) : ContactsIntent

    data class OpenActions(val roomId: String) : ContactsIntent
    data object DismissActions : ContactsIntent
    data class TogglePinned(val roomId: String) : ContactsIntent
    data class ToggleMuted(val roomId: String) : ContactsIntent

    data class RequestDelete(val roomId: String) : ContactsIntent
    data object DismissDelete : ContactsIntent
    data class ConfirmDelete(val roomId: String) : ContactsIntent
}

data class ContactsUiState(
    val loading: Boolean = true,
    /** 搜索过滤并按「置顶优先 → 展示名 → 房号」排序后的好友。 */
    val friends: List<Friend> = emptyList(),
    val totalCount: Int = 0,
    val query: String = "",
    val error: String? = null,
    val showMyCode: Boolean = false,
    val friendCode: FriendCodeUiState = FriendCodeUiState.Idle,
    val showAddFriend: Boolean = false,
    val addFriendBusy: Boolean = false,
    val addFriendError: String? = null,
    val noteEditor: NoteEditorState? = null,
    val noteSaving: Boolean = false,
    val actionFriend: Friend? = null,
    val pendingDelete: Friend? = null,
) {
    val isEmpty: Boolean get() = !loading && error == null && totalCount == 0
    val noSearchResults: Boolean get() = !loading && error == null && totalCount > 0 && friends.isEmpty()
}

@OptIn(ExperimentalCoroutinesApi::class)
class ContactsViewModel(private val chatRepository: ChatRepository) : ViewModel() {

    private data class RepoSnapshot(
        val loading: Boolean = true,
        val friends: List<Friend> = emptyList(),
        val error: String? = null,
    )

    private data class LocalState(
        val query: String = "",
        val showMyCode: Boolean = false,
        val friendCode: FriendCodeUiState = FriendCodeUiState.Idle,
        val showAddFriend: Boolean = false,
        val addFriendBusy: Boolean = false,
        val addFriendError: String? = null,
        val noteEditor: NoteEditorState? = null,
        val noteSaving: Boolean = false,
        val actionRoomId: String? = null,
        val pendingDeleteRoomId: String? = null,
    )

    private val reloadTick = MutableStateFlow(0)
    private val local = MutableStateFlow(LocalState())
    private val _effects = Channel<ContactsEffect>(Channel.BUFFERED)
    val effects: Flow<ContactsEffect> = _effects.receiveAsFlow()

    private val repoSnapshot: StateFlow<RepoSnapshot> = reloadTick
        .flatMapLatest {
            chatRepository.observeFriends()
                .map<List<Friend>, RepoSnapshot> { RepoSnapshot(loading = false, friends = it) }
                .catch { e -> emit(RepoSnapshot(loading = false, friends = emptyList(), error = e.toUserMessage())) }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RepoSnapshot())

    val uiState: StateFlow<ContactsUiState> = combine(repoSnapshot, local) { repo, l ->
        ContactsUiState(
            loading = repo.loading,
            friends = filterFriends(repo.friends, l.query),
            totalCount = repo.friends.size,
            query = l.query,
            error = repo.error,
            showMyCode = l.showMyCode,
            friendCode = l.friendCode,
            showAddFriend = l.showAddFriend,
            addFriendBusy = l.addFriendBusy,
            addFriendError = l.addFriendError,
            noteEditor = l.noteEditor,
            noteSaving = l.noteSaving,
            actionFriend = l.actionRoomId?.let { id -> repo.friends.firstOrNull { it.roomId == id } },
            pendingDelete = l.pendingDeleteRoomId?.let { id -> repo.friends.firstOrNull { it.roomId == id } },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ContactsUiState())

    fun onIntent(intent: ContactsIntent) {
        when (intent) {
            is ContactsIntent.QueryChange -> local.update { it.copy(query = intent.value.take(80)) }
            ContactsIntent.ClearQuery -> local.update { it.copy(query = "") }
            ContactsIntent.RetryLoad -> reloadTick.update { it + 1 }

            ContactsIntent.OpenMyCode -> openMyCode()
            ContactsIntent.RetryMyCode -> loadFriendCode(force = true)
            ContactsIntent.DismissMyCode -> local.update { it.copy(showMyCode = false) }

            ContactsIntent.OpenAddFriend -> local.update { it.copy(showAddFriend = true, addFriendError = null) }
            ContactsIntent.DismissAddFriend -> {
                if (!local.value.addFriendBusy) local.update { it.copy(showAddFriend = false, addFriendError = null) }
            }
            is ContactsIntent.AddFriend -> submitAddFriend(intent.rawCode)

            is ContactsIntent.RequestNote -> requestNote(intent.roomId)
            ContactsIntent.DismissNote -> if (!local.value.noteSaving) local.update { it.copy(noteEditor = null) }
            is ContactsIntent.SaveNote -> saveNote(intent.roomId, intent.note)

            is ContactsIntent.OpenActions -> local.update { it.copy(actionRoomId = intent.roomId) }
            ContactsIntent.DismissActions -> local.update { it.copy(actionRoomId = null) }
            is ContactsIntent.TogglePinned -> togglePinned(intent.roomId)
            is ContactsIntent.ToggleMuted -> toggleMuted(intent.roomId)

            is ContactsIntent.RequestDelete -> local.update {
                it.copy(pendingDeleteRoomId = intent.roomId, actionRoomId = null)
            }
            ContactsIntent.DismissDelete -> local.update { it.copy(pendingDeleteRoomId = null) }
            is ContactsIntent.ConfirmDelete -> confirmDelete(intent.roomId)
        }
    }

    private fun currentFriend(roomId: String): Friend? =
        repoSnapshot.value.friends.firstOrNull { it.roomId == roomId }

    private fun toast(text: String) {
        _effects.trySend(ContactsEffect.Toast(text))
    }

    private fun openMyCode() {
        local.update { it.copy(showMyCode = true) }
        if (local.value.friendCode !is FriendCodeUiState.Ready) loadFriendCode()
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

    private fun submitAddFriend(rawCode: String) {
        if (local.value.addFriendBusy) return
        val text = rawCode.trim()
        val validation = when {
            text.isEmpty() -> "请粘贴好友码"
            !text.contains("QLF1.") -> "好友码无效"
            else -> null
        }
        if (validation != null) {
            local.update { it.copy(addFriendError = validation) }
            return
        }
        local.update { it.copy(addFriendBusy = true, addFriendError = null) }
        viewModelScope.launch {
            try {
                chatRepository.addFriend(text).fold(
                    onSuccess = {
                        local.update { it.copy(addFriendBusy = false, addFriendError = null, showAddFriend = false) }
                        toast("已添加好友")
                    },
                    onFailure = { e ->
                        local.update { it.copy(addFriendBusy = false, addFriendError = e.toUserMessage()) }
                    },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                local.update { it.copy(addFriendBusy = false, addFriendError = e.toUserMessage()) }
            }
        }
    }

    private fun requestNote(roomId: String) {
        val friend = currentFriend(roomId) ?: return
        local.update {
            it.copy(
                noteEditor = NoteEditorState(roomId, friend.displayName, friend.note),
                actionRoomId = null,
            )
        }
    }

    private fun saveNote(roomId: String, note: String) {
        if (local.value.noteSaving) return
        val trimmed = note.trim()
        if (trimmed.length > 64) {
            toast("备注最多 64 个字符")
            return
        }
        local.update { it.copy(noteSaving = true) }
        viewModelScope.launch {
            try {
                chatRepository.setFriendNote(roomId, trimmed)
                local.update { it.copy(noteSaving = false, noteEditor = null, actionRoomId = null) }
                toast("已保存备注")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                local.update { it.copy(noteSaving = false) }
                toast(e.toUserMessage())
            }
        }
    }

    private fun togglePinned(roomId: String) {
        val friend = currentFriend(roomId) ?: return
        val target = !(friend.conversation?.pinned ?: false)
        local.update { it.copy(actionRoomId = null) }
        viewModelScope.launch {
            try {
                chatRepository.setPinned(roomId, target)
                toast(if (target) "已置顶" else "已取消置顶")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                toast(e.toUserMessage())
            }
        }
    }

    private fun toggleMuted(roomId: String) {
        val friend = currentFriend(roomId) ?: return
        val target = !(friend.conversation?.muted ?: false)
        local.update { it.copy(actionRoomId = null) }
        viewModelScope.launch {
            try {
                chatRepository.setMuted(roomId, target)
                toast(if (target) "已开启免打扰" else "已关闭免打扰")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                toast(e.toUserMessage())
            }
        }
    }

    private fun confirmDelete(roomId: String) {
        local.update { it.copy(pendingDeleteRoomId = null, actionRoomId = null) }
        viewModelScope.launch {
            try {
                chatRepository.removeFriend(roomId)
                toast("已删除好友")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                toast(e.toUserMessage())
            }
        }
    }

    companion object {
        fun factory(chatRepository: ChatRepository): ViewModelProvider.Factory = viewModelFactory {
            initializer { ContactsViewModel(chatRepository) }
        }
    }
}

/** 通讯录搜索与排序：置顶优先，其次展示名（备注优先）与房号。 */
internal fun filterFriends(friends: List<Friend>, query: String): List<Friend> {
    val q = query.trim().lowercase()
    val sorted = friends.sortedWith(
        compareByDescending<Friend> { it.conversation?.pinned == true }
            .thenBy { it.displayName.lowercase() }
            .thenBy { it.roomId },
    )
    if (q.isEmpty()) return sorted
    return sorted.filter { f ->
        f.displayName.lowercase().contains(q) ||
            f.name.lowercase().contains(q) ||
            f.note.lowercase().contains(q) ||
            f.roomId.lowercase().contains(q)
    }
}
