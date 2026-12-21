package com.lyrnox.qingliao.feature.home

import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.lyrnox.qingliao.Conversation
import com.lyrnox.qingliao.MainViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 会话列表筛选：全部 / 未读 / 房间。 */
enum class HomeFilter(val label: String) {
    ALL("全部"),
    UNREAD("未读"),
    ROOMS("房间"),
}

/** 首页三 Tab 共享的不可变状态。 */
data class HomeUiState(
    val nickname: String = "",
    val identity: String = "",
    val conversations: List<Conversation> = emptyList(),
    val visibleConversations: List<Conversation> = emptyList(),
    val friends: List<Conversation> = emptyList(),
    val query: String = "",
    val filter: HomeFilter = HomeFilter.ALL,
    val archivedCount: Int = 0,
    val unreadTotal: Int = 0,
    val themeMode: Int = 0,
    val signedIn: Boolean = false,
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val offline: Boolean = false,
    val error: String? = null,
) {
    val hasActiveFilter: Boolean get() = query.isNotBlank() || filter != HomeFilter.ALL
}

sealed interface HomeEvent {
    data class QueryChanged(val query: String) : HomeEvent
    data class FilterChanged(val filter: HomeFilter) : HomeEvent
    data object ClearFilters : HomeEvent
    data object Refresh : HomeEvent
    data class SetPinned(val roomId: String, val pinned: Boolean) : HomeEvent
    data class SetMuted(val roomId: String, val muted: Boolean) : HomeEvent
    data class SetArchived(val roomId: String, val archived: Boolean) : HomeEvent
    data class MarkRead(val roomId: String) : HomeEvent
    data class MarkUnread(val roomId: String) : HomeEvent
    data class RemoveConversation(val roomId: String) : HomeEvent
    data class RemoveFriend(val roomId: String) : HomeEvent
    data class SetFriendNote(val roomId: String, val note: String) : HomeEvent
    data object MarkAllRead : HomeEvent
    data object ClearLocalRooms : HomeEvent
    data object ClearMediaCache : HomeEvent
    data class ChangeTheme(val mode: Int) : HomeEvent
}

/** 首页数据源快照；旧 MainViewModel 与未来 ChatRepository 适配器都产出该结构。 */
data class HomeSnapshot(
    val nickname: String = "",
    val identity: String = "",
    val conversations: List<Conversation> = emptyList(),
    val friends: List<Conversation> = emptyList(),
    val archivedCount: Int = 0,
    val themeMode: Int = 0,
    val signedIn: Boolean = false,
)

/**
 * 首页数据源接口：UI/ViewModel 只依赖它。
 * 过渡期由 [MainViewModelHomeDataSource] 适配；T4 落地后可换成 ChatRepository 适配器。
 */
interface HomeDataSource {
    fun snapshot(): HomeSnapshot
    fun refresh()
    fun setPinned(roomId: String, pinned: Boolean)
    fun setMuted(roomId: String, muted: Boolean)
    fun setArchived(roomId: String, archived: Boolean)
    fun markRead(roomId: String)
    fun markUnread(roomId: String)
    fun removeConversation(roomId: String)
    fun removeFriend(roomId: String)
    fun setFriendNote(roomId: String, note: String)
    fun markAllRead()
    fun clearLocalRooms()
    fun clearMediaCache()
    fun changeThemeMode(mode: Int)
    fun createRoom(name: String, password: String, customRoomId: String, onDone: (roomId: String?, error: String?) -> Unit)
    fun joinRoom(roomId: String, password: String, onDone: (roomId: String?, error: String?) -> Unit)
    fun addFriend(rawCode: String, onDone: (String?) -> Unit)
    fun myFriendCode(onDone: (String?, String?) -> Unit)
    fun saveNickname(name: String, onDone: (String?) -> Unit)
}

/** 过渡适配：把旧 MainViewModel / Store 包装成 HomeDataSource。 */
class MainViewModelHomeDataSource(private val vm: MainViewModel) : HomeDataSource {
    override fun snapshot(): HomeSnapshot = HomeSnapshot(
        nickname = vm.nickname,
        identity = vm.identity,
        conversations = vm.conversations,
        friends = vm.friends,
        archivedCount = vm.archivedCount,
        themeMode = vm.themeMode,
        signedIn = vm.signedIn,
    )

    override fun refresh() = vm.refresh()
    override fun setPinned(roomId: String, pinned: Boolean) {
        val c = findConversation(roomId) ?: return
        vm.setPinned(c, pinned)
    }

    override fun setMuted(roomId: String, muted: Boolean) {
        val c = findConversation(roomId) ?: return
        vm.setMuted(c, muted)
    }

    override fun setArchived(roomId: String, archived: Boolean) {
        val c = findConversation(roomId) ?: return
        vm.setArchived(c, archived)
    }

    override fun markRead(roomId: String) {
        val c = findConversation(roomId) ?: return
        vm.markRead(c)
    }

    override fun markUnread(roomId: String) {
        val c = findConversation(roomId) ?: return
        vm.markUnread(c)
    }

    override fun removeConversation(roomId: String) {
        val c = findConversation(roomId) ?: return
        vm.removeConversation(c)
    }

    override fun removeFriend(roomId: String) = vm.removeFriend(roomId)
    override fun setFriendNote(roomId: String, note: String) = vm.setFriendNote(roomId, note)
    override fun markAllRead() = vm.markAllRead()
    override fun clearLocalRooms() = vm.clearLocalRooms()
    override fun clearMediaCache() = vm.clearMediaCache()
    override fun changeThemeMode(mode: Int) = vm.changeThemeMode(mode)
    override fun createRoom(name: String, password: String, customRoomId: String, onDone: (String?, String?) -> Unit) {
        vm.createRoom(name, password, customRoomId.ifBlank { null }) { error ->
            if (error != null) {
                onDone(null, error)
            } else {
                val roomId = vm.chat?.roomId
                    ?: vm.conversations.firstOrNull { it.kind == "room" && it.name == name }?.roomId
                onDone(roomId, null)
            }
        }
    }

    override fun joinRoom(roomId: String, password: String, onDone: (String?, String?) -> Unit) {
        vm.joinRoom(roomId, password) { error ->
            if (error != null) onDone(null, error) else onDone(vm.chat?.roomId ?: roomId, null)
        }
    }

    override fun addFriend(rawCode: String, onDone: (String?) -> Unit) = vm.addFriend(rawCode, onDone)
    override fun myFriendCode(onDone: (String?, String?) -> Unit) = vm.myFriendCode(onDone)
    override fun saveNickname(name: String, onDone: (String?) -> Unit) = vm.saveNickname(name, onDone)

    private fun findConversation(roomId: String): Conversation? =
        vm.conversations.firstOrNull { it.roomId == roomId }
            ?: vm.friends.firstOrNull { it.roomId == roomId }
}

internal fun filterConversations(
    conversations: List<Conversation>,
    query: String,
    filter: HomeFilter,
): List<Conversation> {
    val q = query.trim().lowercase()
    return conversations.filter { c ->
        val matchesFilter = when (filter) {
            HomeFilter.ALL -> true
            HomeFilter.UNREAD -> c.unread > 0
            HomeFilter.ROOMS -> c.kind == "room"
        }
        matchesFilter && (q.isEmpty() || c.name.lowercase().contains(q) || c.preview.lowercase().contains(q))
    }
}

internal fun buildHomeUiState(snapshot: HomeSnapshot, query: String, filter: HomeFilter): HomeUiState {
    val active = snapshot.conversations.filter { !it.archived }
    return HomeUiState(
        nickname = snapshot.nickname,
        identity = snapshot.identity,
        conversations = active,
        visibleConversations = filterConversations(active, query, filter),
        friends = snapshot.friends,
        query = query,
        filter = filter,
        archivedCount = snapshot.archivedCount,
        unreadTotal = active.sumOf { it.unread },
        themeMode = snapshot.themeMode,
        signedIn = snapshot.signedIn,
    )
}

class HomeViewModel(private val source: HomeDataSource) : ViewModel() {

    private var query: String = ""
    private var filter: HomeFilter = HomeFilter.ALL

    private val _state = MutableStateFlow(buildHomeUiState(source.snapshot(), query, filter))
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            snapshotFlow { source.snapshot() }.collect { snapshot ->
                _state.value = buildHomeUiState(snapshot, query, filter)
            }
        }
    }

    fun onEvent(event: HomeEvent) {
        when (event) {
            is HomeEvent.QueryChanged -> query = event.query.take(80)
            is HomeEvent.FilterChanged -> filter = event.filter
            HomeEvent.ClearFilters -> {
                query = ""
                filter = HomeFilter.ALL
            }
            HomeEvent.Refresh -> source.refresh()
            is HomeEvent.SetPinned -> source.setPinned(event.roomId, event.pinned)
            is HomeEvent.SetMuted -> source.setMuted(event.roomId, event.muted)
            is HomeEvent.SetArchived -> source.setArchived(event.roomId, event.archived)
            is HomeEvent.MarkRead -> source.markRead(event.roomId)
            is HomeEvent.MarkUnread -> source.markUnread(event.roomId)
            is HomeEvent.RemoveConversation -> source.removeConversation(event.roomId)
            is HomeEvent.RemoveFriend -> source.removeFriend(event.roomId)
            is HomeEvent.SetFriendNote -> source.setFriendNote(event.roomId, event.note)
            HomeEvent.MarkAllRead -> source.markAllRead()
            HomeEvent.ClearLocalRooms -> source.clearLocalRooms()
            HomeEvent.ClearMediaCache -> source.clearMediaCache()
            is HomeEvent.ChangeTheme -> source.changeThemeMode(event.mode)
        }
        sync()
    }

    fun createRoom(name: String, password: String, customRoomId: String, onDone: (String?, String?) -> Unit) =
        source.createRoom(name, password, customRoomId) { roomId, error ->
            sync()
            onDone(roomId, error)
        }

    fun joinRoom(roomId: String, password: String, onDone: (String?, String?) -> Unit) =
        source.joinRoom(roomId, password) { joinedRoomId, error ->
            sync()
            onDone(joinedRoomId, error)
        }

    fun addFriend(rawCode: String, onDone: (String?) -> Unit) = source.addFriend(rawCode, onDone)
    fun myFriendCode(onDone: (String?, String?) -> Unit) = source.myFriendCode(onDone)
    fun saveNickname(name: String, onDone: (String?) -> Unit) = source.saveNickname(name, onDone)

    fun saveFriendNote(roomId: String, note: String, onDone: (String?) -> Unit) {
        source.setFriendNote(roomId, note)
        sync()
        onDone(null)
    }

    fun refresh() {
        source.refresh()
        sync()
    }

    private fun sync() {
        _state.value = buildHomeUiState(source.snapshot(), query, filter)
    }
}

/** 在 Activity 级 ViewModelStore 中共享同一个首页 ViewModel（key = "home"）。 */
@Composable
fun rememberHomeViewModel(mainViewModel: MainViewModel): HomeViewModel {
    val factory = remember(mainViewModel) {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                HomeViewModel(MainViewModelHomeDataSource(mainViewModel)) as T
        }
    }
    return viewModel(key = "home", factory = factory)
}
