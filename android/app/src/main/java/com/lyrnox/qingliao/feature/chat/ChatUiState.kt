package com.lyrnox.qingliao.feature.chat

/**
 * 聊天运行时 UI 模型（T6）。
 *
 * 所有字段均为不可变值；由 [ChatViewModel] 从 [ChatController] 的运行时状态映射得到，
 * UI 层（feature/chat/ui）只读 [ChatUiState] 并通过 [ChatEvent] 触发动作。
 */

/** 消息投递状态：已确认消息固定为 [SYNCED]；仅本地 Outbox 的乐观消息使用其余状态。 */
enum class ChatDeliveryStatus {
    SYNCED,
    PENDING,
    UPLOADING,
    SENDING,
    FAILED,
    CANCELLED,
}

/** 聊天消息展示模型（已确认消息与本地乐观消息共用）。 */
data class ChatMessageItem(
    /** 服务端消息 id；仅本地 Outbox 的乐观消息为空串。 */
    val id: String = "",
    /** 发送幂等键；重试期间保持不变。 */
    val clientId: String = "",
    val roomId: String = "",
    val nickname: String = "",
    val authorId: String = "",
    val kind: String = "text",
    val text: String = "",
    val mine: Boolean = false,
    val createdAt: Long = 0L,
    val deleted: Boolean = false,
    val filename: String = "",
    val mime: String = "",
    val size: Long = 0L,
    val duration: Double = 0.0,
    val delivery: ChatDeliveryStatus = ChatDeliveryStatus.SYNCED,
    val localError: String? = null,
    /** 0f..1f；仅附件上传中有值。 */
    val uploadProgress: Float? = null,
) {
    /** 列表 key：已确认按 id，乐观消息按 clientId。 */
    val stableKey: String
        get() = if (id.isNotBlank()) "id:$id" else "client:$clientId"

    /** 是否仅存在于本地 Outbox（尚未被服务端确认）。 */
    val isOptimistic: Boolean
        get() = id.isBlank()

    val canRetry: Boolean
        get() = delivery == ChatDeliveryStatus.FAILED && clientId.isNotBlank()

    val canCancel: Boolean
        get() = delivery == ChatDeliveryStatus.PENDING ||
            delivery == ChatDeliveryStatus.UPLOADING ||
            delivery == ChatDeliveryStatus.SENDING

    val canDelete: Boolean
        get() = mine && id.isNotBlank() && !deleted

    val isDeletedPlaceholder: Boolean
        get() = deleted

    /** 单行摘要（会话列表 / 引用 / 搜索兜底）。 */
    val preview: String
        get() {
            if (deleted) return "消息已删除"
            return when (kind) {
                "text", "system" -> {
                    val v = text.replace('\n', ' ').replace('\r', ' ').trim()
                    if (v.length > 60) v.substring(0, 60) + "…" else v
                }
                "image" -> "[图片]"
                "audio" -> "[语音]"
                "video" -> "[视频]"
                "file" -> if (filename.isBlank()) "[文件]" else "[文件] $filename"
                else -> "[消息]"
            }
        }
}

/**
 * 聊天连接状态（与 docs/2.0/ARCHITECTURE.md §4.1 对齐）。
 * 额外补充 [NotFound]（404 终态）与 [Failed]（首屏/手动操作的可重试失败）。
 */
sealed interface ChatConnectionState {
    /** 不在聊天页 / 后台宽限期结束主动关闭后。 */
    data object Idle : ChatConnectionState

    /** 正在连接（首次加载 / 手动重连）。 */
    data object Connecting : ChatConnectionState

    /** 已连接。 */
    data object Connected : ChatConnectionState

    /** 已断开，退避重连中。 */
    data class Reconnecting(
        val attempt: Int,
        val nextDelayMs: Long,
        val reason: String,
    ) : ChatConnectionState

    /** 无网络，等待网络恢复后立即重连。 */
    data class WaitingForNetwork(val reason: String) : ChatConnectionState

    /** 需要房间口令（403 续期失败 / 无本地口令）。 */
    data class AccessDenied(val roomId: String, val message: String) : ChatConnectionState

    /** 会话已过期（401），需重新登录；保留本地数据与草稿。 */
    data object AuthExpired : ChatConnectionState

    /** 房间不存在（404 终态）。 */
    data class NotFound(val message: String) : ChatConnectionState

    /** 其他失败（可重试或终态）。 */
    data class Failed(val message: String, val retryable: Boolean = true) : ChatConnectionState
}

/** 顶栏状态文案（状态点必须配文字，不能只靠颜色）。 */
val ChatConnectionState.label: String
    get() = when (this) {
        ChatConnectionState.Idle -> ""
        ChatConnectionState.Connecting -> "正在连接…"
        ChatConnectionState.Connected -> "已连接"
        is ChatConnectionState.Reconnecting -> "已断开，正在重连…"
        is ChatConnectionState.WaitingForNetwork -> "网络不可用，等待恢复"
        is ChatConnectionState.AccessDenied -> "需要房间口令"
        ChatConnectionState.AuthExpired -> "会话已过期"
        is ChatConnectionState.NotFound -> "房间不存在或已删除"
        is ChatConnectionState.Failed -> message
    }

/** 是否展示“重连”按钮。 */
val ChatConnectionState.canReconnect: Boolean
    get() = this is ChatConnectionState.Reconnecting ||
        this is ChatConnectionState.WaitingForNetwork ||
        (this is ChatConnectionState.Failed && retryable)

/** 是否展示“输入口令”按钮/对话框。 */
val ChatConnectionState.needsPassword: Boolean
    get() = this is ChatConnectionState.AccessDenied

/** 是否为终态（不再自动重连）。 */
val ChatConnectionState.isTerminal: Boolean
    get() = this is ChatConnectionState.AuthExpired || this is ChatConnectionState.NotFound

/** 是否处于错误态（用于错误色横幅/状态点）。 */
val ChatConnectionState.isError: Boolean
    get() = this is ChatConnectionState.Reconnecting ||
        this is ChatConnectionState.WaitingForNetwork ||
        this is ChatConnectionState.AccessDenied ||
        this is ChatConnectionState.AuthExpired ||
        this is ChatConnectionState.NotFound ||
        this is ChatConnectionState.Failed

/** 在线成员（presence 帧，去重后按 id 稳定排序）。 */
data class ChatMember(
    val id: String,
    val nickname: String = "",
)

/** 正在输入的用户；[expiresAt] 为本地毫秒时间，3 秒后自动消失。 */
data class ChatTypingUser(
    val id: String,
    val nickname: String = "",
    val expiresAt: Long = 0L,
)

/** 聊天内搜索的单条结果。 */
data class ChatSearchHit(
    val id: String,
    val nickname: String = "",
    val kind: String = "text",
    val snippet: String = "",
    val filename: String = "",
    val createdAt: Long = 0L,
    val mine: Boolean = false,
)

/** 聊天内搜索状态。 */
data class ChatSearchState(
    val active: Boolean = false,
    val query: String = "",
    val loading: Boolean = false,
    val results: List<ChatSearchHit> = emptyList(),
    val error: String? = null,
    val searched: Boolean = false,
) {
    val empty: Boolean
        get() = active && searched && !loading && error == null && results.isEmpty()
}

/**
 * 聊天页唯一 UI 状态。
 * 同时表达 Loading / Content / Empty / Error / Offline，见 docs/2.0/ARCHITECTURE.md §5.1。
 */
data class ChatUiState(
    val roomId: String = "",
    val roomName: String = "",
    /** 已确认消息按 (createdAt ASC, id ASC)，乐观消息在后按 (createdAt ASC, clientId ASC)。 */
    val messages: List<ChatMessageItem> = emptyList(),
    val draft: String = "",
    val draftError: String? = null,
    val canSend: Boolean = false,
    /** 首次加载（无内容时）。 */
    val loading: Boolean = false,
    /** 有内容时的后台刷新（不清空列表）。 */
    val refreshing: Boolean = false,
    /** 真的没有消息（且不在加载/错误态）。 */
    val empty: Boolean = true,
    /** 整页错误（无缓存可显示时）。 */
    val error: String? = null,
    /** 有缓存时的非阻塞错误横幅。 */
    val bannerError: String? = null,
    val offline: Boolean = false,
    val connection: ChatConnectionState = ChatConnectionState.Idle,
    val hasMore: Boolean = true,
    val loadingOlder: Boolean = false,
    val loadOlderError: String? = null,
    /** 首次进入时未读分隔线之后的第一条消息 id；null 表示不显示分隔线。 */
    val firstUnreadMessageId: String? = null,
    /** [firstUnreadMessageId] 在当前 [messages] 中的下标；-1 表示不显示。 */
    val firstUnreadIndex: Int = -1,
    val members: List<ChatMember> = emptyList(),
    val onlineCount: Int = 0,
    val typingUsers: List<ChatTypingUser> = emptyList(),
    val typingText: String? = null,
    val search: ChatSearchState = ChatSearchState(),
    /** 从搜索结果跳转后需要高亮的消息 id。 */
    val focusedMessageId: String? = null,
    val sendingCount: Int = 0,
    val failedCount: Int = 0,
    val passwordDialogVisible: Boolean = false,
    val passwordError: String? = null,
    val authExpired: Boolean = false,
    /** 重连补偿达到上限仍未与锚点衔接：顶部提示“有更早消息尚未同步，点击加载更早消息”。 */
    val syncGap: Boolean = false,
    /** 正在执行重连多页补偿（顶部细进度）。 */
    val resyncing: Boolean = false,
    /** 当前 ViewModel 绑定的房间打开代次（roomId + openGeneration 隔离）。 */
    val openGeneration: Long = 0L,
) {
    val connectionLabel: String
        get() = connection.label

    /** 同步缺口提示文案（syncGap 为 true 时展示，点击触发 LoadOlder）。 */
    val syncGapText: String?
        get() = if (syncGap) "有更早消息尚未同步，点击加载更早消息" else null

    /** 是否显示局部同步进度（分页或重连补偿）。 */
    val syncing: Boolean
        get() = resyncing || loadingOlder

    val hasUnreadDivider: Boolean
        get() = firstUnreadIndex in messages.indices && firstUnreadMessageId != null

    val isContent: Boolean
        get() = messages.isNotEmpty()

    val isDisconnected: Boolean
        get() = offline ||
            connection is ChatConnectionState.WaitingForNetwork ||
            connection is ChatConnectionState.Reconnecting ||
            connection is ChatConnectionState.Failed
}

/** UI → ViewModel 动作（单一入口 [ChatViewModel.onEvent]）。 */
sealed interface ChatEvent {
    data class DraftChanged(val text: String) : ChatEvent
    data object Send : ChatEvent
    data object LoadOlder : ChatEvent
    data object RetryLoadOlder : ChatEvent
    data class RetrySend(val clientId: String) : ChatEvent
    data class CancelSend(val clientId: String) : ChatEvent
    data class DeleteMessage(val messageId: String) : ChatEvent
    data object Refresh : ChatEvent
    data object Reconnect : ChatEvent
    data class SubmitPassword(val password: String) : ChatEvent
    data object DismissPasswordDialog : ChatEvent
    data object DismissBannerError : ChatEvent
    data object DismissError : ChatEvent
    data class SearchQueryChanged(val query: String) : ChatEvent
    data object SearchSubmit : ChatEvent
    data object SearchRetry : ChatEvent
    data object SearchClose : ChatEvent
    data class OpenSearchResult(val messageId: String) : ChatEvent
    data object MarkRead : ChatEvent
    data object ClearUnreadDivider : ChatEvent
    data object Typing : ChatEvent
}

/** ViewModel → UI 一次性事件（SharedFlow，不放进 UiState 以免旋转重复消费）。 */
sealed interface ChatUiEvent {
    data class Toast(val message: String) : ChatUiEvent
    data class ScrollToMessage(val messageId: String, val foundInLoaded: Boolean) : ChatUiEvent
    data object ScrollToBottom : ChatUiEvent
}
