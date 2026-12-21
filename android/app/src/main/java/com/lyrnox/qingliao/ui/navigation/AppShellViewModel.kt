package com.lyrnox.qingliao.ui.navigation

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.lyrnox.qingliao.core.AppContainer
import com.lyrnox.qingliao.core.network.ApiErrorMessages
import com.lyrnox.qingliao.core.storage.LegacyMigrationResult
import com.lyrnox.qingliao.core.storage.LegacyMigrationState
import com.lyrnox.qingliao.data.AuthRepository
import com.lyrnox.qingliao.data.ChatRepository
import com.lyrnox.qingliao.data.SettingsRepository
import com.lyrnox.qingliao.data.model.AuthState
import com.lyrnox.qingliao.data.model.MediaRef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

/** 2.0 轻量路由模型（不引入 Navigation Compose）。 */
sealed interface AppRoute {
    data object Auth : AppRoute
    data object Home : AppRoute
    data class Chat(val roomId: String) : AppRoute
    data class Media(val ref: MediaRef) : AppRoute
}

enum class HomeTab { CHATS, CONTACTS, SETTINGS }

/** 启动迁移阶段（供 AppShell 展示启动页/阻断页）。 */
enum class BootState { LOADING, READY, DEGRADED, FAILED }

/**
 * App 壳状态（ARCHITECTURE §2.1）。
 *
 * 前 6 个字段是契约字段；后续字段只做追加，均有安全默认值。
 * - [route] 只在单栏模式表示 Auth / Home / Chat / Media；
 * - [activeRoomId] 是“当前聊天”的唯一事实源；
 * - [mediaViewer] 是覆盖层，不销毁聊天状态；
 * - [pendingJoinRoom] 为深链待消费房号；
 * - [storageReady] 由 StorageGate / AppContainer.storageReady 驱动。
 */
data class AppShellState(
    val route: AppRoute = AppRoute.Auth,
    val tab: HomeTab = HomeTab.CHATS,
    val activeRoomId: String? = null,
    val mediaViewer: MediaRef? = null,
    val pendingJoinRoom: String? = null,
    val storageReady: Boolean = false,
    val bootState: BootState = BootState.LOADING,
    val authRestoring: Boolean = true,
    val signedIn: Boolean = false,
    val nickname: String = "",
    val authNotice: String? = null,
    val themeMode: Int = 0,
    val unreadTotal: Int = 0,
    val migrationNotice: String? = null,
    val canRetryMigration: Boolean = false,
    val authEpoch: Int = 0,
    /** 每次进入聊天递增，用于为 RepositoryChatRuntime 创建独立的 ViewModel/Controller。 */
    val chatEpoch: Int = 0,
)

/**
 * App 壳 ViewModel（T6）：只负责路由 / Tab / 当前会话 / 媒体覆盖 / 深链 / 迁移等待 /
 * 登录态驱动路由切换；不持有消息列表、输入框与上传状态。
 *
 * - 登录态以 [AuthRepository.authState] 为唯一判据（仅 `AuthState.SignedIn` 进入 Home）；
 * - 启动先等待 `AppContainer.storageReady`，成功/降级后调用一次 `AuthRepository.restore()`；
 * - 迁移 FAILED 时阻断在启动错误页；
 * - `SavedStateHandle` 恢复 Tab / activeRoomId / 媒体覆盖 / pendingJoinRoom。
 */
class AppShellViewModel(
    private val savedStateHandle: SavedStateHandle,
    private val authRepository: AuthRepository,
    private val settingsRepository: SettingsRepository,
    private val storageReady: Deferred<LegacyMigrationResult>,
    private val chatRepository: ChatRepository? = null,
    private val retryStorage: (suspend () -> LegacyMigrationResult)? = null,
    /**
     * 由 AppShellViewModel 控制 ChatRepository.openRoom/closeRoom（ARCHITECTURE §3.5.5）。
     * AppShell 使用 RepositoryChatController 时保持 true；测试可关闭以免触发网络。
     */
    private val shellOwnsChatConnection: Boolean = false,
) : ViewModel() {

    /**
     * 聊天运行时共享协程作用域（Activity 级，随 AppShellViewModel 销毁而取消），
     * 传给 RepositoryChatRuntime.factory(repository, roomId, scope)。
     */
    val chatScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var wideMode: Boolean = false
    private var authRestoreStarted: Boolean = false
    private var backgroundJob: Job? = null

    private val _state = kotlinx.coroutines.flow.MutableStateFlow(restoreState())
    val state: kotlinx.coroutines.flow.StateFlow<AppShellState> = _state

    init {
        viewModelScope.launch {
            authRepository.authState.collect { auth -> onAuthStateChanged(auth) }
        }
        viewModelScope.launch {
            settingsRepository.themeMode.collect { mode ->
                val current = _state.value
                if (current.themeMode != mode) {
                    _state.value = current.copy(themeMode = mode.coerceIn(0, 2))
                }
            }
        }
        viewModelScope.launch { observeUnread() }
        viewModelScope.launch { awaitStorageAndRestore() }
    }

    // ------------------------------------------------------------------ 状态恢复

    private fun restoreState(): AppShellState {
        val tab = HomeTab.entries.firstOrNull { it.name == savedStateHandle.get<String>(KEY_TAB) }
            ?: HomeTab.CHATS
        val activeRoom = savedStateHandle.get<String>(KEY_ACTIVE_ROOM)
            ?.takeIf { ROOM_ID_REGEX.matches(it) }
        val pending = savedStateHandle.get<String>(KEY_PENDING_JOIN)
            ?.takeIf { ROOM_ID_REGEX.matches(it) }
        val mediaRoom = savedStateHandle.get<String>(KEY_MEDIA_ROOM)
        val mediaMessage = savedStateHandle.get<String>(KEY_MEDIA_MSG)
        val media = if (!mediaRoom.isNullOrBlank() && !mediaMessage.isNullOrBlank()) {
            MediaRef(
                roomId = mediaRoom,
                messageId = mediaMessage,
                kind = savedStateHandle.get<String>(KEY_MEDIA_KIND) ?: "image",
            )
        } else {
            null
        }
        return AppShellState(
            route = AppRoute.Auth,
            tab = tab,
            activeRoomId = activeRoom,
            mediaViewer = media,
            pendingJoinRoom = pending,
            storageReady = false,
            bootState = BootState.LOADING,
            authRestoring = true,
            signedIn = false,
            canRetryMigration = retryStorage != null,
        )
    }

    private fun update(next: AppShellState) {
        _state.value = next
        savedStateHandle[KEY_TAB] = next.tab.name
        savedStateHandle[KEY_ACTIVE_ROOM] = next.activeRoomId
        savedStateHandle[KEY_PENDING_JOIN] = next.pendingJoinRoom
        savedStateHandle[KEY_MEDIA_ROOM] = next.mediaViewer?.roomId
        savedStateHandle[KEY_MEDIA_MSG] = next.mediaViewer?.messageId
        savedStateHandle[KEY_MEDIA_KIND] = next.mediaViewer?.kind
    }

    // ------------------------------------------------------------------ 启动迁移 / 会话恢复

    private suspend fun awaitStorageAndRestore() {
        val result = try {
            storageReady.await()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            update(_state.value.copy(storageReady = false, bootState = BootState.FAILED))
            return
        }
        applyMigrationResult(result)
        if (result.ready) restoreAuthOnce()
    }

    private fun applyMigrationResult(result: LegacyMigrationResult) {
        val current = _state.value
        val boot = when (result.state) {
            LegacyMigrationState.DONE -> BootState.READY
            LegacyMigrationState.DEGRADED -> BootState.DEGRADED
            LegacyMigrationState.FAILED -> BootState.FAILED
            LegacyMigrationState.NOT_STARTED -> BootState.LOADING
        }
        update(
            current.copy(
                storageReady = result.ready,
                bootState = boot,
                migrationNotice = when (result.state) {
                    LegacyMigrationState.DEGRADED -> MIGRATION_DEGRADED_NOTICE
                    LegacyMigrationState.DONE -> null
                    else -> current.migrationNotice
                },
            )
        )
    }

    private fun restoreAuthOnce() {
        if (authRestoreStarted) return
        authRestoreStarted = true
        viewModelScope.launch {
            try {
                authRepository.restore()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                val current = _state.value
                update(
                    current.copy(
                        authRestoring = false,
                        signedIn = false,
                        route = AppRoute.Auth,
                    )
                )
            }
        }
    }

    /** 启动错误页“重试迁移”；容器未暴露重试入口时重新等待当前 Deferred。 */
    fun retryMigration() {
        if (_state.value.bootState != BootState.FAILED) return
        val retry = retryStorage
        if (retry == null) {
            viewModelScope.launch { awaitStorageAndRestore() }
            return
        }
        viewModelScope.launch {
            update(_state.value.copy(bootState = BootState.LOADING))
            val result = try {
                retry()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
            if (result == null) {
                update(_state.value.copy(bootState = BootState.FAILED))
                return@launch
            }
            applyMigrationResult(result)
            if (result.ready) restoreAuthOnce()
        }
    }

    fun dismissMigrationNotice() {
        if (_state.value.migrationNotice != null) {
            update(_state.value.copy(migrationNotice = null))
        }
    }

    // ------------------------------------------------------------------ 登录态驱动路由

    private fun onAuthStateChanged(auth: AuthState) {
        val current = _state.value
        when (auth) {
            AuthState.Restoring -> {
                update(current.copy(authRestoring = true))
            }
            AuthState.SigningIn -> {
                update(current.copy(authRestoring = false, signedIn = false))
            }
            is AuthState.SignedIn -> {
                val active = current.activeRoomId
                val route = when {
                    active != null -> if (wideMode) AppRoute.Home else AppRoute.Chat(active)
                    else -> AppRoute.Home
                }
                update(
                    current.copy(
                        signedIn = true,
                        authRestoring = false,
                        nickname = auth.profile.nickname,
                        authNotice = null,
                        route = route,
                    )
                )
            }
            is AuthState.SignedOut -> {
                val roomToClose = current.activeRoomId
                if (shellOwnsChatConnection && roomToClose != null) {
                    viewModelScope.launch { closeRoomQuietly(roomToClose) }
                }
                val wasSignedOut = current.route is AppRoute.Auth && !current.authRestoring
                update(
                    current.copy(
                        signedIn = false,
                        authRestoring = false,
                        nickname = auth.prefillNickname,
                        authNotice = auth.notice,
                        route = AppRoute.Auth,
                        activeRoomId = null,
                        mediaViewer = null,
                        authEpoch = if (wasSignedOut) current.authEpoch else current.authEpoch + 1,
                    )
                )
            }
        }
    }

    /** 欢迎页登录成功回调：若 AuthRepository 已进入 SignedIn 则立即切到 Home。 */
    fun onAuthenticated() {
        val auth = authRepository.authState.value
        if (auth is AuthState.SignedIn) onAuthStateChanged(auth)
    }

    // ------------------------------------------------------------------ Tab / 会话 / 媒体

    fun selectTab(tab: HomeTab) {
        val current = _state.value
        if (current.tab != tab) update(current.copy(tab = tab))
    }

    fun openConversation(roomId: String) {
        val id = roomId.trim()
        if (id.isEmpty()) return
        val next = _state.value.copy(
            activeRoomId = id,
            route = if (wideMode) AppRoute.Home else AppRoute.Chat(id),
            mediaViewer = null,
            chatEpoch = _state.value.chatEpoch + 1,
        )
        update(next)
        if (shellOwnsChatConnection && chatRepository != null) {
            viewModelScope.launch {
                try {
                    chatRepository.openRoom(id)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // Repository 内部已把错误写入连接状态，壳不额外打断导航。
                }
            }
        }
    }

    fun closeConversation() {
        val current = _state.value
        val room = current.activeRoomId
        update(current.copy(route = AppRoute.Home, activeRoomId = null, mediaViewer = null))
        if (shellOwnsChatConnection && room != null) {
            viewModelScope.launch { closeRoomQuietly(room) }
        }
    }

    private suspend fun closeRoomQuietly(roomId: String) {
        val repo = chatRepository ?: return
        try {
            repo.closeRoom(roomId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
        }
    }

    fun openMedia(ref: MediaRef) {
        update(_state.value.copy(mediaViewer = ref))
    }

    fun closeMedia() {
        if (_state.value.mediaViewer != null) {
            update(_state.value.copy(mediaViewer = null))
        }
    }

    /** 宽度跨越 840dp 断点时同步 route：宽屏始终 Home 双栏，窄屏有聊天则落 Chat。 */
    fun onWideChanged(wide: Boolean) {
        val changed = wideMode != wide
        wideMode = wide
        val current = _state.value
        val nextRoute = when {
            wide -> if (current.route is AppRoute.Chat) AppRoute.Home else current.route
            else -> {
                val active = current.activeRoomId
                when {
                    active != null -> AppRoute.Chat(active)
                    current.route is AppRoute.Chat -> AppRoute.Home
                    else -> current.route
                }
            }
        }
        if (changed || nextRoute != current.route) {
            update(current.copy(route = nextRoute))
        }
    }

    // ------------------------------------------------------------------ 深链加入房间

    fun requestJoinRoom(roomId: String) {
        val id = roomId.trim()
        if (!ROOM_ID_REGEX.matches(id)) return
        update(_state.value.copy(pendingJoinRoom = id))
    }

    fun consumePendingJoin() {
        if (_state.value.pendingJoinRoom != null) {
            update(_state.value.copy(pendingJoinRoom = null))
        }
    }

    /** 深链/加入房间对话框提交：走 ChatRepository.joinRoom，失败返回用户可见文案。 */
    fun joinRoom(
        roomId: String,
        password: String,
        onDone: (joinedRoomId: String?, error: String?) -> Unit,
    ) {
        val repo = chatRepository
        if (repo == null) {
            onDone(null, "加入房间失败，请稍后重试")
            return
        }
        viewModelScope.launch {
            val result = try {
                repo.joinRoom(roomId.trim(), password)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Result.failure(e)
            }
            result.fold(
                onSuccess = { id -> onDone(id.ifBlank { roomId.trim() }, null) },
                onFailure = { error ->
                    val message = when (error) {
                        is IllegalArgumentException ->
                            error.message?.takeIf { it.isNotBlank() } ?: "加入房间失败"
                        else -> ApiErrorMessages.userMessage(error)
                    }
                    onDone(null, message)
                },
            )
        }
    }

    // ------------------------------------------------------------------ 未读汇总

    private suspend fun observeUnread() {
        val repo = chatRepository ?: return
        try {
            repo.observeConversations(false)
                .catch { }
                .collect { conversations ->
                    val total = conversations
                        .asSequence()
                        .filter { it.roomId != "lobby" }
                        .sumOf { it.unreadCount.coerceAtLeast(0) }
                        .coerceAtMost(9999)
                    val current = _state.value
                    if (current.unreadTotal != total) {
                        _state.value = current.copy(unreadTotal = total)
                    }
                }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
        }
    }

    /**
     * App 进入后台：保留连接最多 30 秒，超时主动关闭当前房间 Socket（不弹错）；
     * 回到前台由 ChatRoute 的 onStart → ChatController.resume 触发缓存优先 + 重连。
     */
    fun onAppBackground() {
        val roomId = _state.value.activeRoomId ?: return
        backgroundJob?.cancel()
        backgroundJob = viewModelScope.launch {
            delay(BACKGROUND_CHAT_GRACE_MS)
            if (_state.value.activeRoomId == roomId) {
                closeRoomQuietly(roomId)
            }
        }
    }

    /** App 回到前台：取消后台关闭计时；聊天页自身的 onStart 负责恢复连接。 */
    fun onAppForeground() {
        backgroundJob?.cancel()
        backgroundJob = null
    }

    override fun onCleared() {
        super.onCleared()
        backgroundJob?.cancel()
        chatScope.cancel()
    }

    companion object {
        const val WIDE_BREAKPOINT_DP = 840
        const val DEEP_LINK_HOST = "chat.lyrnox.com"
        const val MIGRATION_DEGRADED_NOTICE = "本地历史升级失败，旧数据已保留"
        const val BACKGROUND_CHAT_GRACE_MS = 30_000L
        private val ROOM_ID_REGEX = Regex("[A-Za-z0-9-]{1,80}")

        private const val KEY_TAB = "shell_tab"
        private const val KEY_ACTIVE_ROOM = "shell_active_room"
        private const val KEY_PENDING_JOIN = "shell_pending_join"
        private const val KEY_MEDIA_ROOM = "shell_media_room"
        private const val KEY_MEDIA_MSG = "shell_media_message"
        private const val KEY_MEDIA_KIND = "shell_media_kind"

        fun factory(container: AppContainer): ViewModelProvider.Factory = factory(
            authRepository = container.authRepository,
            settingsRepository = container.settingsRepository,
            storageReady = container.storageReady,
            chatRepository = container.chatRepository,
            retryStorage = container::retryMigration,
            shellOwnsChatConnection = false,
        )

        fun factory(
            authRepository: AuthRepository,
            settingsRepository: SettingsRepository,
            storageReady: Deferred<LegacyMigrationResult>,
            chatRepository: ChatRepository? = null,
            retryStorage: (suspend () -> LegacyMigrationResult)? = null,
            shellOwnsChatConnection: Boolean = false,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                AppShellViewModel(
                    savedStateHandle = createSavedStateHandle(),
                    authRepository = authRepository,
                    settingsRepository = settingsRepository,
                    storageReady = storageReady,
                    chatRepository = chatRepository,
                    retryStorage = retryStorage,
                    shellOwnsChatConnection = shellOwnsChatConnection,
                )
            }
        }
    }
}

/**
 * 解析深链 `https://chat.lyrnox.com/?room=<id>`（ARCHITECTURE §2.4）。
 * 仅接受 https + 指定 host + 根路径 + 合法房号；其他 host/路径/参数忽略。
 */
fun parseRoomDeepLink(uri: Uri?): String? {
    if (uri == null) return null
    return try {
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        if (!uri.host.equals(AppShellViewModel.DEEP_LINK_HOST, ignoreCase = true)) return null
        val path = uri.path
        if (!path.isNullOrEmpty() && path != "/") return null
        val room = uri.getQueryParameter("room")?.trim().orEmpty()
        if (!Regex("[A-Za-z0-9-]{1,80}").matches(room)) return null
        room
    } catch (_: Throwable) {
        null
    }
}
