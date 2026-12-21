package com.lyrnox.qingliao.feature.chat.ui

/**
 * 聊天界面层的只读状态模型（T7）。
 *
 * 设计原则：
 * 1. 纯数据、不可变，Composable 只读它并渲染，不直接触达 Repository / DAO / 网络。
 * 2. 与运行时解耦：T6 的 ChatViewModel 只需把 [ChatUiState] 映射到本文件模型，
 *    并把用户动作转发到 [ChatUiCallbacks]；本包不反向依赖 feature.chat 下的 ViewModel。
 * 3. 字段命名与 DATA-CONTRACT.md §3 的领域模型对齐，便于直接映射。
 */

/** 连接状态在 UI 层的展示阶段，映射自 ConnectionState。 */
enum class ChatConnectionPhase {
    /** 尚未开始连接（不在聊天页）。 */
    IDLE,
    /** 正在连接 / 首次建连。 */
    CONNECTING,
    /** 已收到 ready 并完成同步。 */
    CONNECTED,
    /** 断开后按退避重连中。 */
    RECONNECTING,
    /** 无网络，等待网络恢复。 */
    WAITING_FOR_NETWORK,
    /** 房间口令失效，需要重新输入口令。 */
    ACCESS_DENIED,
    /** 会话过期，将跳转登录。 */
    AUTH_EXPIRED,
    /** 房间不存在或已删除（404 终态）。 */
    NOT_FOUND,
    /** 其他连接失败（可重试或终态）。 */
    FAILED,
}

/** 消息投递状态（映射自 DeliveryState）。 */
enum class ChatDeliveryState {
    SYNCED,
    PENDING,
    UPLOADING,
    SENDING,
    FAILED,
    CANCELLED,
}

/**
 * 聊天消息的 UI 模型。
 *
 * @property id 已确认消息的服务端 id；仅 Outbox 的乐观消息为空串。
 * @property clientId 发送幂等键，乐观气泡/重试/取消用它定位。
 * @property roomId 所属房间，媒体回调据此构造 MediaRef。
 */
data class ChatUiMessage(
    val id: String,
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
    val delivery: ChatDeliveryState = ChatDeliveryState.SYNCED,
    val localError: String? = null,
    val uploadProgress: Float? = null,
) {
    /** 列表稳定 key：优先服务端 id，其次 clientId。 */
    val stableKey: String
        get() = when {
            id.isNotBlank() -> "m:$id"
            clientId.isNotBlank() -> "c:$clientId"
            else -> "x:$createdAt:${authorId.ifBlank { nickname }}"
        }

    /** 是否为本地待发/失败中的 Outbox 气泡。 */
    val isOutbox: Boolean get() = delivery != ChatDeliveryState.SYNCED

    /** 仅自己的已确认且未删除消息可删除（他人消息不提供删除入口）。 */
    val canDelete: Boolean
        get() = mine && delivery == ChatDeliveryState.SYNCED && id.isNotBlank() && !deleted

    /** 是否可重试发送。 */
    val canRetry: Boolean
        get() = mine && delivery == ChatDeliveryState.FAILED && clientId.isNotBlank()

    /** 是否可取消发送/移除本地待发。 */
    val canCancelOutbox: Boolean
        get() = mine && isOutbox && clientId.isNotBlank()

    /** 是否附件类消息。 */
    val isAttachment: Boolean
        get() = !deleted && kind != "text" && kind != "system"

    /** 消息可复制文字（正文或附件说明）。 */
    val copyableText: String?
        get() = if (!deleted && kind != "system" && text.isNotBlank()) text else null
}

/** 搜索命中项（UI 层）。 */
data class ChatSearchHitUi(
    val id: String,
    val nickname: String = "",
    val kind: String = "text",
    val snippet: String = "",
    val filename: String = "",
    val createdAt: Long = 0L,
    val mine: Boolean = false,
)

/** 成员项。 */
data class ChatUiMember(
    val id: String,
    val nickname: String,
)

/** 可展示的用户错误（禁止放异常 toString / HTTP 裸状态码）。 */
data class ChatUiError(
    val message: String,
    val retryable: Boolean = true,
)

/** 外部请求定位到某条消息（例如从会话搜索跳转），token 变化即触发一次。 */
data class ChatJumpTarget(
    val messageId: String,
    val token: Long = 0L,
)

/**
 * 聊天页完整只读状态。所有字段均有安全默认值，便于预览与渐进接入。
 */
data class ChatUiState(
    val roomId: String = "",
    val roomName: String = "",
    /** lobby / room / friend；大厅不展示复制房号等仅私人房间有意义的操作。 */
    val roomKind: String = "room",
    val connection: ChatConnectionPhase = ChatConnectionPhase.CONNECTING,
    /** 可选的连接补充说明（例如重连原因，已脱敏）。 */
    val connectionDetail: String = "",
    val onlineCount: Int = 0,
    val members: List<ChatUiMember> = emptyList(),
    val messages: List<ChatUiMessage> = emptyList(),
    /** 首屏加载中（尚无任何可显示消息时展示骨架）。 */
    val initialLoading: Boolean = true,
    /** 有缓存时的后台刷新，顶部显示细进度条，不清空内容。 */
    val refreshing: Boolean = false,
    /** 整页错误（仅当无任何缓存消息可显示时使用）。 */
    val pageError: ChatUiError? = null,
    /** 非阻塞错误横幅（有内容时显示在顶部）。 */
    val bannerError: ChatUiError? = null,
    /** 当前无网络（显示轻量横幅，保留本地内容与草稿）。 */
    val offline: Boolean = false,
    val hasMore: Boolean = false,
    val loadingMore: Boolean = false,
    val loadMoreError: String? = null,
    /** 未读分隔线：第一条未读消息的 id；为空则不显示。 */
    val unreadDividerMessageId: String? = null,
    val unreadDividerCount: Int = 0,
    val draft: String = "",
    /** 输入中提示，例如“小明 正在输入…”，空串不显示。 */
    val typingLabel: String = "",
    val sending: Boolean = false,
    /** 附件上传进度 0f..1f；无上传任务为 null。 */
    val uploadProgress: Float? = null,
    val recording: Boolean = false,
    val recordSeconds: Int = 0,
    val searching: Boolean = false,
    val searchResults: List<ChatSearchHitUi> = emptyList(),
    val searchError: String? = null,
    val searchHasMore: Boolean = false,
    val searchLoadingMore: Boolean = false,
    /** 当前登录身份 id，用于判断 mine（如运行时未预先计算）。 */
    val currentUserId: String = "",
    /** 搜索是否已返回（false 且无错误/结果时显示“搜索中…”而不是“没有找到”）。 */
    val searchSearched: Boolean = true,
    /** 草稿校验错误（例如超过 4000 字），就地显示在输入框上方。 */
    val draftError: String? = null,
    /** 需要输入房间口令（403 续期失败）。 */
    val passwordDialogVisible: Boolean = false,
    val passwordError: String? = null,
    /** 重连补偿达到上限仍未衔接：顶部提示“有更早消息尚未同步，点击加载更早消息”，点击触发 onLoadOlder。 */
    val syncGap: Boolean = false,
    val syncGapText: String? = null,
) {
    val isLobby: Boolean get() = roomKind == "lobby"
    val isEmpty: Boolean get() = messages.isEmpty()
}

/**
 * 聊天页向运行时/宿主上抛的全部动作。
 *
 * - 剪贴板复制、打开链接由 ChatPane 自身完成（需要 Compose 的 ClipboardManager / UriHandler），
 *   [onCopyText]、[onOpenLink] 仅作为通知钩子，宿主不要重复执行复制/打开。
 * - [onOpenMedia] 在点击图片/视频/语音/文件卡片时触发，参数含完整消息。
 * - [onShareRoom] 需要 Context/Intent，由宿主实现。
 */
data class ChatUiCallbacks(
    val onDraftChange: (String) -> Unit = {},
    val onSend: () -> Unit = {},
    val onRetrySend: (ChatUiMessage) -> Unit = {},
    val onCancelOutbox: (ChatUiMessage) -> Unit = {},
    val onDeleteMessage: (ChatUiMessage) -> Unit = {},
    val onLoadOlder: () -> Unit = {},
    val onRetryConnect: () -> Unit = {},
    val onRetryInitial: () -> Unit = {},
    val onDismissBannerError: () -> Unit = {},
    val onRetryBannerError: () -> Unit = {},
    val onOpenMedia: (ChatUiMessage) -> Unit = {},
    val onSaveMedia: (ChatUiMessage) -> Unit = {},
    val onCopyText: (String) -> Unit = {},
    val onOpenLink: (String) -> Unit = {},
    val onSearch: (String) -> Unit = {},
    val onClearSearch: () -> Unit = {},
    val onLoadMoreSearch: () -> Unit = {},
    val onJumpToSearchResult: (ChatSearchHitUi) -> Unit = {},
    val onAttachClick: () -> Unit = {},
    val onMicClick: () -> Unit = {},
    val onStopRecording: () -> Unit = {},
    val onCancelRecording: () -> Unit = {},
    val onOpenMembers: () -> Unit = {},
    val onCopyRoomLink: () -> Unit = {},
    val onCopyRoomId: () -> Unit = {},
    val onShareRoom: () -> Unit = {},
    val onVoiceCall: () -> Unit = {},
    val onVideoCall: () -> Unit = {},
    val onSubmitPassword: (String) -> Unit = {},
    val onDismissPasswordDialog: () -> Unit = {},
)
