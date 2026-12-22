package com.lyrnox.qingliao.feature.chat

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf

/**
 * 聊天运行时端口（T6）。
 *
 * [ChatViewModel] 只依赖 [ChatController]；默认实现为 [ChatRuntimeController]。
 * 传输层通过 [ChatBackend] 注入：2.0 由 T4 的 ChatRepository 适配，当前基线由
 * [LegacyChatBackend]（现有 QingliaoApi + Store）兼容适配，不改 Api/Store/MainViewModel。
 */

/** 草稿持久化端口：输入去抖 300ms 写入；发送入队成功后清除；onStop 立即落盘。 */
interface ChatDraftStore {
    suspend fun load(roomId: String): String
    suspend fun save(roomId: String, text: String)
    suspend fun clear(roomId: String)
}

/** 内存草稿存储（测试 / 降级用）。 */
class InMemoryChatDraftStore : ChatDraftStore {
    private val drafts = HashMap<String, String>()

    override suspend fun load(roomId: String): String = synchronized(drafts) { drafts[roomId].orEmpty() }

    override suspend fun save(roomId: String, text: String) {
        synchronized(drafts) {
            if (text.isEmpty()) drafts.remove(roomId) else drafts[roomId] = text
        }
    }

    override suspend fun clear(roomId: String) {
        synchronized(drafts) { drafts.remove(roomId) }
    }
}

data class ChatHistoryPage(
    val messages: List<ChatMessageItem>,
    val next: String?,
)

/** 可取消的 WebSocket 句柄。 */
interface ChatSocketHandle {
    fun sendPing()
    fun sendTyping()
    fun close(code: Int, reason: String = "")
}

/** 后端 WebSocket 事件回调（非挂起，回调线程由实现决定）。 */
interface ChatSocketListener {
    fun onOpen()
    fun onReady()
    fun onMessage(message: ChatMessageItem)
    fun onDeleted(messageId: String)
    fun onPresence(members: List<ChatMember>, count: Int)
    fun onTyping(id: String, nickname: String)
    fun onPong() {}
    fun onClosed(code: Int, reason: String)
    fun onFailure(message: String, retryable: Boolean = true, httpStatus: Int? = null)
}

/** 后端错误（已分类；业务层不解析裸字符串）。 */
class ChatBackendException(
    val status: Int = 0,
    override val message: String,
    val retryable: Boolean = status == 0 || status == 408 || status == 429 || status >= 500,
    val authExpired: Boolean = status == 401,
    val authRequired: Boolean = false,
    val retryAfterMs: Long? = null,
) : Exception(message)

/** 聊天传输端口：由 T4 ChatRepository 或 [LegacyChatBackend] 实现。 */
interface ChatBackend {
    suspend fun sessionId(): String?
    suspend fun verifySession(): Boolean?
    suspend fun roomName(roomId: String): String
    suspend fun savedPassword(roomId: String): String
    suspend fun unreadCount(roomId: String): Int
    suspend fun loadHistory(roomId: String, before: String?): ChatHistoryPage
    suspend fun sendText(roomId: String, text: String, clientId: String): ChatMessageItem
    suspend fun deleteMessage(roomId: String, messageId: String)
    suspend fun search(roomId: String, query: String): List<ChatSearchHit>
    suspend fun joinRoom(roomId: String, password: String)
    suspend fun markRead(roomId: String, messageId: String?)
    fun openSocket(roomId: String, listener: ChatSocketListener): ChatSocketHandle
    fun isOnline(): Boolean = true
    fun observeNetwork(): Flow<Boolean> = flowOf(isOnline())
    /** 进程内缓存（Room 已确认消息）；基线实现可返回空列表。 */
    suspend fun cachedMessages(roomId: String): List<ChatMessageItem> = emptyList()
}

sealed interface ChatLoadOlderResult {
    data class Success(val loaded: Int, val hasMore: Boolean) : ChatLoadOlderResult
    data object NoMore : ChatLoadOlderResult
    data object Busy : ChatLoadOlderResult
    data class Error(val message: String, val retryable: Boolean) : ChatLoadOlderResult
    /** 房间已切换或重新打开，结果被丢弃。 */
    data object Stale : ChatLoadOlderResult
}

sealed interface ChatSendResult {
    /** 已入队（离线也会入队，后续失败通过消息 delivery=FAILED + localError 呈现）。 */
    data object Enqueued : ChatSendResult
    data class Rejected(val message: String) : ChatSendResult
    /** 房间已切换或重新打开，未入队。 */
    data object Stale : ChatSendResult
}

/** 聊天运行时状态（由 Controller 持有；ViewModel 映射为 [ChatUiState]）。 */
data class ChatRuntimeState(
    val roomId: String = "",
    val generation: Long = 0L,
    val roomName: String = "",
    val messages: List<ChatMessageItem> = emptyList(),
    val draft: String = "",
    val connection: ChatConnectionState = ChatConnectionState.Idle,
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val error: String? = null,
    val bannerError: String? = null,
    val offline: Boolean = false,
    val hasMore: Boolean = true,
    val loadingOlder: Boolean = false,
    val loadOlderError: String? = null,
    val firstUnreadMessageId: String? = null,
    val showUnreadDivider: Boolean = false,
    val members: List<ChatMember> = emptyList(),
    val onlineCount: Int = 0,
    val typingUsers: List<ChatTypingUser> = emptyList(),
    val passwordError: String? = null,
    val authExpired: Boolean = false,
    /** 重连补偿达到页数/条数上限仍未与锚点衔接（SyncState.gap）。 */
    val syncGap: Boolean = false,
    /** 正在执行多页重连补偿。 */
    val resyncing: Boolean = false,
) {
    /** 与 T4 ChatRepository.openGeneration 对齐的别名。 */
    val openGeneration: Long get() = generation
}

/**
 * 聊天控制器：负责分页、去重排序、发送/失败/重试、未读位置、持久草稿、断线重连、
 * 前后台同步、搜索与成员/输入中状态。所有 await 之后都用 roomId + generation 双校验，
 * 旧房间/旧连接的结果一律丢弃，不写入当前房间。
 */
interface ChatController {
    val state: StateFlow<ChatRuntimeState>

    /** 当前打开代次；每次打开/关闭房间递增。 */
    fun currentGeneration(): Long

    /** 与 T4 ChatRepository.openGeneration 对齐的别名。 */
    val openGeneration: Long get() = currentGeneration()

    suspend fun openRoom(roomId: String)
    suspend fun closeRoom(roomId: String)

    /** 在 Controller 作用域内异步关闭房间（ViewModel onCleared / 离开聊天页时使用，避免挂起泄漏）。 */
    fun closeRoomAsync(roomId: String) {
        // 默认实现留给测试 fake；正式实现见 ChatRuntimeController
    }
    suspend fun refresh(roomId: String)
    suspend fun loadOlder(roomId: String, generation: Long): ChatLoadOlderResult
    suspend fun sendText(roomId: String, text: String, generation: Long): ChatSendResult
    suspend fun retryOutbox(roomId: String, clientId: String, generation: Long)
    suspend fun cancelOutbox(roomId: String, clientId: String)
    suspend fun deleteMessage(roomId: String, messageId: String, generation: Long): Result<Unit>
    suspend fun search(roomId: String, query: String, generation: Long): Result<List<ChatSearchHit>>
    suspend fun submitPassword(roomId: String, password: String, generation: Long)
    suspend fun reconnect(roomId: String)
    suspend fun markRead(roomId: String, messageId: String? = null)

    /** 输入变化：立即更新内存草稿并重置 300ms 去抖写入。 */
    fun onDraftChanged(roomId: String, text: String, generation: Long)

    /** 立即落盘草稿（onStop / 切换房间 / 关闭页面）。 */
    suspend fun flushDraft(roomId: String)

    /** 在 Controller 作用域内异步落盘草稿（onCleared / onStop 不可挂起时使用）。 */
    fun flushDraftAsync(roomId: String)

    fun clearUnreadDivider(roomId: String)
    fun dismissBannerError(roomId: String)
    fun dismissError(roomId: String)

    /** 本地节流 1.5s 发送 typing 帧。 */
    fun notifyTyping(roomId: String, generation: Long)

    /** 进入后台：立即落盘草稿；超过宽限期关闭 Socket 并转 Idle（不弹错）。 */
    suspend fun pause(roomId: String)

    /** 回到前台：取消宽限期；若已关闭则先显示缓存再重连 resync。 */
    suspend fun resume(roomId: String)

    /** 页面销毁：落盘草稿并停止该房间的去抖/心跳等待；不主动关闭由 AppShell 管理的 Socket。 */
    suspend fun detach(roomId: String)
}
