package com.lyrnox.qingliao.feature.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lyrnox.qingliao.QingliaoTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 反向 LazyColumn 的行：输入中提示固定在视觉最底部（索引 0），其余为条目倒序。 */
private sealed interface ChatRow {
    val key: String

    object Typing : ChatRow {
        override val key: String get() = "typing"
    }

    data class Entry(val entry: ChatListEntry, override val key: String) : ChatRow
}

/**
 * Telegram 式聊天主界面（纯状态驱动，不直接访问 ViewModel / Repository / Context）。
 *
 * 能力：
 * - 气泡分组（同作者 5 分钟内连续消息合并、非对称圆角、组内首条显示昵称、末条显示头像）。
 * - 日期分隔（今天 / 昨天 / M月d日 / yyyy年M月d日）与未读分隔线。
 * - 反向列表：默认贴底；上滑后新消息只累计“N 条新消息”悬浮按钮，不强制跳底；自己发送必定回底。
 * - 长按消息弹出操作面板（复制/链接/媒体/重试/取消/删除，他人消息无删除入口）。
 * - 搜索：顶栏搜索态 + 结果面板；点击结果按消息 id 计算真实列表索引并跳转高亮；
 *   不在已加载范围时提示“该消息不在当前已加载记录中”，并通知宿主。
 * - 首屏骨架 / 空态 / 整页错误 / 顶部刷新细条 / 加载更早消息 / 离线与重连横幅。
 * - 手机单栏与宽屏适配：宽屏内容区居中限宽 860dp、气泡最大宽 560dp；另提供 [ChatAdaptiveLayout] 双栏骨架。
 *
 * 所有列表定位都通过 `indexByMessageId`（由最终倒序列表构建）计算，
 * 不使用会因日期分隔/未读分隔/输入中/加载更多行而偏移的裸下标。
 *
 * @param state 只读 UI 状态（见 [ChatUiState]）。
 * @param actions 用户动作回调；剪贴板复制与打开链接由本组件完成，对应回调仅为通知钩子。
 * @param showBack 窄屏显示返回按钮；宽屏右栏传 false。
 * @param onBack 返回/退出聊天。
 * @param jumpTarget 外部（会话搜索等）请求定位的消息；token 变化触发一次定位。
 * @param mediaContent 可选媒体插槽（T8 富媒体组件）；不传则用内置占位卡片。
 */
@Composable
fun ChatPane(
    state: ChatUiState,
    actions: ChatUiCallbacks = ChatUiCallbacks(),
    showBack: Boolean = true,
    onBack: () -> Unit = {},
    modifier: Modifier = Modifier,
    jumpTarget: ChatJumpTarget? = null,
    mediaContent: (@Composable (ChatUiMessage) -> Unit)? = null,
) {
    val palette = rememberChatPalette()
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val uriHandler = LocalUriHandler.current
    val snackbarHostState = remember { SnackbarHostState() }

    var searchActive by rememberSaveable(state.roomId) { mutableStateOf(false) }
    var searchQuery by rememberSaveable(state.roomId) { mutableStateOf("") }
    var selectedMessageKey by remember(state.roomId) { mutableStateOf<String?>(null) }
    var showMembers by remember { mutableStateOf(false) }
    var highlightKey by remember(state.roomId) { mutableStateOf<String?>(null) }
    var pendingJump by remember(state.roomId) { mutableStateOf<ChatJumpTarget?>(null) }
    var newMessagesWhileAway by remember(state.roomId) { mutableIntStateOf(0) }
    var lastSeenKey by remember(state.roomId) { mutableStateOf<String?>(null) }
    var lastSeenCreatedAt by remember(state.roomId) { mutableStateOf(0L) }
    var initialScrollDone by remember(state.roomId) { mutableStateOf(false) }
    var loadRequestSize by remember(state.roomId) { mutableIntStateOf(-1) }
    var lastSubmittedQuery by remember(state.roomId) { mutableStateOf("") }

    // 1) 组装条目：日期分隔 + 未读分隔 + 气泡分组；再倒序用于 reverseLayout。
    val entries = remember(state.messages, state.unreadDividerMessageId, state.unreadDividerCount) {
        buildChatListEntries(
            messages = state.messages,
            unreadDividerMessageId = state.unreadDividerMessageId,
            unreadDividerCount = state.unreadDividerCount,
        )
    }
    val rows: List<ChatRow> = remember(entries, state.typingLabel.isNotBlank()) {
        // 保证 LazyColumn key 绝对唯一：即使运行时给出重复 id/clientId 也追加序号后缀。
        val seenKeys = HashMap<String, Int>()
        buildList {
            if (state.typingLabel.isNotBlank()) add(ChatRow.Typing)
            for (i in entries.indices.reversed()) {
                val entry = entries[i]
                val base = "entry:${entry.key}"
                val occurrence = seenKeys.getOrDefault(base, 0)
                seenKeys[base] = occurrence + 1
                add(ChatRow.Entry(entry, if (occurrence == 0) base else "$base#$occurrence"))
            }
        }
    }
    // 真实索引映射：消息 id / clientId -> 最终 LazyColumn item 下标（含所有分隔/提示/加载行）。
    val indexByMessageId: Map<String, Int> = remember(rows) {
        buildMap {
            rows.forEachIndexed { index, row ->
                if (row is ChatRow.Entry && row.entry is ChatListEntry.Message) {
                    val m = row.entry.message
                    if (m.id.isNotBlank() && !containsKey(m.id)) put(m.id, index)
                    if (m.clientId.isNotBlank() && !containsKey("c:${m.clientId}")) {
                        put("c:${m.clientId}", index)
                    }
                }
            }
        }
    }

    val nearBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            info.totalItemsCount == 0 || listState.firstVisibleItemIndex <= 1
        }
    }

    // 2) 进入/切换房间：复位滚动与本地提示状态。
    LaunchedEffect(state.roomId) {
        listState.scrollToItem(0)
        newMessagesWhileAway = 0
        initialScrollDone = false
        lastSeenKey = null
        lastSeenCreatedAt = 0L
        highlightKey = null
        pendingJump = null
        loadRequestSize = -1
        lastSubmittedQuery = ""
    }

    // 3) 新消息：贴底或自己发送时滚到底；否则累计“N 条新消息”。
    val lastMessage = state.messages.lastOrNull()
    val lastKey = lastMessage?.stableKey
    LaunchedEffect(lastKey) {
        val current = state.messages.lastOrNull() ?: return@LaunchedEffect
        val currentKey = lastKey ?: return@LaunchedEffect
        val previous = lastSeenKey
        val previousAt = lastSeenCreatedAt
        lastSeenKey = currentKey
        lastSeenCreatedAt = current.createdAt
        if (!initialScrollDone) {
            initialScrollDone = true
            listState.scrollToItem(0)
            newMessagesWhileAway = 0
            return@LaunchedEffect
        }
        if (previous == null) return@LaunchedEffect
        // 末条因删除/回退而变化时不当作新消息。
        if (!current.mine && current.createdAt in 1 until previousAt) return@LaunchedEffect
        if (nearBottom || current.mine) {
            listState.animateScrollToItem(0)
            newMessagesWhileAway = 0
        } else if (!current.mine) {
            newMessagesWhileAway += 1
        }
    }

    LaunchedEffect(nearBottom) {
        if (nearBottom) newMessagesWhileAway = 0
    }

    // 4) 搜索/跳转高亮 1.8 秒后自动消退。
    LaunchedEffect(highlightKey) {
        if (highlightKey != null) {
            delay(1800)
            highlightKey = null
        }
    }

    // 5) 外部定位请求（按消息 id 计算真实下标）。
    LaunchedEffect(jumpTarget) {
        if (jumpTarget != null) pendingJump = jumpTarget
    }
    LaunchedEffect(pendingJump, indexByMessageId) {
        val target = pendingJump ?: return@LaunchedEffect
        val index = indexByMessageId[target.messageId]
        if (index != null) {
            pendingJump = null
            highlightKey = "m:${target.messageId}"
            listState.animateScrollToItem(index)
        }
    }

    // 6) 搜索输入防抖（320ms）；空白不发请求。
    LaunchedEffect(searchActive, searchQuery) {
        if (!searchActive) return@LaunchedEffect
        val query = searchQuery.trim()
        if (query.isEmpty()) {
            lastSubmittedQuery = ""
            actions.onClearSearch()
            return@LaunchedEffect
        }
        delay(320)
        lastSubmittedQuery = query
        actions.onSearch(query)
    }

    // 7) 滚到顶部自动加载更早消息（每批消息只触发一次；失败后停下等手动重试）。
    LaunchedEffect(listState, state.hasMore, state.loadingMore, state.loadMoreError, state.messages.size) {
        if (!state.hasMore || state.loadingMore || state.loadMoreError != null) return@LaunchedEffect
        snapshotFlow {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            lastVisible to info.totalItemsCount
        }.collect { (lastVisible, total) ->
            if (total > 0 && lastVisible >= total - 2 && loadRequestSize != state.messages.size) {
                loadRequestSize = state.messages.size
                actions.onLoadOlder()
            }
        }
    }

    // 剪贴板与链接由本组件执行；对应回调仅通知宿主，宿主不要重复复制/打开。
    val copyText: (String) -> Unit = { text ->
        clipboard.setText(AnnotatedString(text))
        actions.onCopyText(text)
        scope.launch { snackbarHostState.showSnackbar("已复制") }
    }
    val copyLink: (String) -> Unit = { url ->
        clipboard.setText(AnnotatedString(url))
        actions.onCopyText(url)
        scope.launch { snackbarHostState.showSnackbar("链接已复制") }
    }
    val openLink: (String) -> Unit = { url ->
        actions.onOpenLink(url)
        runCatching { uriHandler.openUri(url) }.onFailure {
            scope.launch { snackbarHostState.showSnackbar("没有可打开链接的应用") }
        }
    }
    val roomLink = if (state.isLobby) {
        "https://chat.lyrnox.com/"
    } else {
        "https://chat.lyrnox.com/?room=${state.roomId}"
    }
    val copyRoomLink: () -> Unit = {
        clipboard.setText(AnnotatedString(roomLink))
        actions.onCopyRoomLink()
        scope.launch {
            snackbarHostState.showSnackbar(if (state.isLobby) "大厅链接已复制" else "房间链接已复制")
        }
    }
    val copyRoomId: () -> Unit = {
        clipboard.setText(AnnotatedString(state.roomId))
        actions.onCopyRoomId()
        scope.launch { snackbarHostState.showSnackbar("房号已复制") }
    }

    val jumpToMessage: (String) -> Unit = { id ->
        val index = indexByMessageId[id]
        if (index != null) {
            highlightKey = "m:$id"
            scope.launch { listState.animateScrollToItem(index) }
        } else {
            pendingJump = ChatJumpTarget(id, System.nanoTime())
            scope.launch { snackbarHostState.showSnackbar("该消息不在当前已加载记录中，可先加载更早消息") }
        }
    }
    val loadOlder: () -> Unit = {
        if (!state.loadingMore) {
            loadRequestSize = state.messages.size
            actions.onLoadOlder()
        }
    }
    val selectedMessage = selectedMessageKey?.let { key ->
        state.messages.firstOrNull { it.stableKey == key }
    }
    val trimmedQuery = searchQuery.trim()
    val queryPending = searchActive && trimmedQuery.isNotEmpty() && lastSubmittedQuery != trimmedQuery
    val searchBusy = state.searching || queryPending
    val searchHits = if (queryPending) emptyList() else state.searchResults
    val searchError = if (queryPending) null else state.searchError

    BoxWithConstraints(modifier.fillMaxSize().background(palette.background)) {
        val paneWidth = maxWidth
        val wide = paneWidth >= CHAT_WIDE_LAYOUT_MIN_WIDTH
        // 手机约 80% 宽；平板封顶 560dp（lead T0 要求：平板气泡必须有最大宽度）。
        val maxBubbleWidth = minOf(paneWidth * 0.8f, CHAT_BUBBLE_MAX_WIDTH).coerceAtLeast(180.dp)

        Column(Modifier.fillMaxSize()) {
            ChatTopBar(
                state = state,
                palette = palette,
                showBack = showBack,
                searchActive = searchActive,
                searchQuery = searchQuery,
                onBack = onBack,
                onSearchClick = { searchActive = true },
                onQueryChange = { next ->
                    val clipped = if (next.length > 80) next.take(80) else next
                    searchQuery = clipped
                    if (clipped.isBlank()) {
                        lastSubmittedQuery = ""
                        actions.onClearSearch()
                    }
                },
                onCloseSearch = {
                    searchActive = false
                    searchQuery = ""
                    lastSubmittedQuery = ""
                    actions.onClearSearch()
                },
                onOpenMembers = {
                    showMembers = true
                    actions.onOpenMembers()
                },
                onCopyRoomLink = copyRoomLink,
                onCopyRoomId = copyRoomId,
                onShareRoom = { actions.onShareRoom() },
                onVoiceCall = { actions.onVoiceCall() },
                onVideoCall = { actions.onVideoCall() },
            )
            if (state.offline) {
                ChatOfflineBanner(palette)
            }
            ChatConnectionBanner(
                state = state,
                palette = palette,
                onRetryConnect = actions.onRetryConnect,
            )
            state.bannerError?.let { error ->
                ChatErrorBanner(
                    error = error,
                    palette = palette,
                    onRetry = actions.onRetryBannerError,
                    onDismiss = actions.onDismissBannerError,
                )
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                ChatWallpaper(palette, Modifier.matchParentSize())
                when {
                    searchActive -> {
                        ChatSearchPanel(
                            query = searchQuery,
                            results = searchHits,
                            searching = searchBusy,
                            error = searchError,
                            searched = !queryPending && state.searchSearched,
                            hasMore = state.searchHasMore,
                            loadingMore = state.searchLoadingMore,
                            palette = palette,
                            onRetry = {
                                val retryQuery = searchQuery.trim()
                                lastSubmittedQuery = retryQuery
                                actions.onSearch(retryQuery)
                            },
                            onLoadMore = actions.onLoadMoreSearch,
                            onOpen = { hit ->
                                searchActive = false
                                searchQuery = ""
                                lastSubmittedQuery = ""
                                actions.onClearSearch()
                                actions.onJumpToSearchResult(hit)
                                jumpToMessage(hit.id)
                            },
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .widthIn(max = CHAT_CONTENT_MAX_WIDTH)
                                .fillMaxSize(),
                        )
                    }
                    state.messages.isEmpty() && state.initialLoading -> {
                        ChatLoadingSkeleton(
                            palette = palette,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .widthIn(max = CHAT_CONTENT_MAX_WIDTH)
                                .fillMaxSize(),
                        )
                    }
                    state.messages.isEmpty() && state.pageError != null -> {
                        ChatPageError(
                            error = state.pageError,
                            palette = palette,
                            onRetry = actions.onRetryInitial,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .widthIn(max = CHAT_CONTENT_MAX_WIDTH)
                                .fillMaxSize(),
                        )
                    }
                    state.messages.isEmpty() -> {
                        ChatEmptyState(
                            palette = palette,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .widthIn(max = CHAT_CONTENT_MAX_WIDTH)
                                .fillMaxSize(),
                        )
                    }
                    else -> {
                        Column(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .widthIn(max = CHAT_CONTENT_MAX_WIDTH)
                                .fillMaxSize(),
                        ) {
                            if (state.refreshing) {
                                LinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth().height(2.dp),
                                    color = MaterialTheme.colorScheme.primary,
                                    trackColor = palette.divider,
                                )
                            }
                            if (state.syncGap) {
                                Surface(
                                    onClick = loadOlder,
                                    color = palette.unreadPillBg,
                                    contentColor = palette.unreadPillText,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 8.dp)
                                            .semantics { liveRegion = LiveRegionMode.Polite },
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            ChatIcons.Clock,
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp),
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = state.syncGapText ?: "有更早消息尚未同步，点击加载更早消息",
                                            style = MaterialTheme.typography.bodySmall,
                                            modifier = Modifier.weight(1f),
                                        )
                                        if (state.loadingMore) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(14.dp),
                                                strokeWidth = 2.dp,
                                                color = palette.unreadPillText,
                                            )
                                        } else {
                                            Icon(
                                                ChatIcons.Retry,
                                                contentDescription = "加载更早消息",
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                    }
                                }
                            }
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                LazyColumn(
                                    state = listState,
                                    reverseLayout = true,
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                ) {
                                    itemsIndexed(
                                        items = rows,
                                        key = { _, row -> row.key },
                                    ) { _, row ->
                                        when (row) {
                                            ChatRow.Typing -> ChatTypingIndicator(
                                                label = state.typingLabel,
                                                palette = palette,
                                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 3.dp),
                                            )
                                            is ChatRow.Entry -> when (val entry = row.entry) {
                                                is ChatListEntry.Date -> ChatDateSeparator(entry.label, palette)
                                                is ChatListEntry.Unread -> ChatUnreadDivider(entry.count, palette)
                                                is ChatListEntry.Message -> {
                                                    val message = entry.message
                                                    if (message.kind == "system" && !message.deleted) {
                                                        ChatSystemMessage(
                                                            message = message,
                                                            palette = palette,
                                                            onLongPress = { selectedMessageKey = it.stableKey },
                                                        )
                                                    } else {
                                                        ChatMessageBubble(
                                                            message = message,
                                                            position = entry.position,
                                                            showAuthor = entry.showAuthor,
                                                            showAvatar = entry.showAvatar,
                                                            palette = palette,
                                                            maxBubbleWidth = maxBubbleWidth,
                                                            highlighted = highlightKey == message.stableKey,
                                                            onLongPress = { selectedMessageKey = it.stableKey },
                                                            onOpenMedia = actions.onOpenMedia,
                                                            onRetrySend = actions.onRetrySend,
                                                            onOpenLink = openLink,
                                                            mediaContent = mediaContent,
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    item(key = "load-older") {
                                        ChatLoadOlderRow(
                                            hasMore = state.hasMore,
                                            loading = state.loadingMore,
                                            error = state.loadMoreError,
                                            palette = palette,
                                            onLoadOlder = loadOlder,
                                        )
                                    }
                                }
                                ChatScrollToBottomButton(
                                    visible = !nearBottom,
                                    newCount = newMessagesWhileAway,
                                    palette = palette,
                                    onClick = {
                                        newMessagesWhileAway = 0
                                        scope.launch { listState.animateScrollToItem(0) }
                                    },
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(end = 12.dp, bottom = 10.dp),
                                )
                            }
                        }
                    }
                }
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }

            if (!searchActive) {
                ChatInputBar(
                    draft = state.draft,
                    sending = state.sending,
                    draftError = state.draftError,
                    uploadProgress = state.uploadProgress,
                    recording = state.recording,
                    recordSeconds = state.recordSeconds,
                    palette = palette,
                    onDraftChange = actions.onDraftChange,
                    onSend = actions.onSend,
                    onAttachClick = actions.onAttachClick,
                    onMicClick = actions.onMicClick,
                    onStopRecording = actions.onStopRecording,
                    onCancelRecording = actions.onCancelRecording,
                )
            }
        }

        if (selectedMessage != null) {
            ChatMessageActionSheet(
                message = selectedMessage,
                palette = palette,
                onDismiss = { selectedMessageKey = null },
                onCopyText = copyText,
                onCopyLink = copyLink,
                onOpenLink = openLink,
                onOpenMedia = actions.onOpenMedia,
                onSaveMedia = actions.onSaveMedia,
                onRetrySend = actions.onRetrySend,
                onCancelOutbox = actions.onCancelOutbox,
                onDeleteMessage = actions.onDeleteMessage,
            )
        }
        if (showMembers) {
            ChatMembersSheet(
                roomName = state.roomName,
                members = state.members,
                onlineCount = state.onlineCount,
                palette = palette,
                onDismiss = { showMembers = false },
                currentUserId = state.currentUserId,
            )
        }
        if (state.passwordDialogVisible) {
            ChatPasswordDialog(
                visible = true,
                error = state.passwordError,
                palette = palette,
                onSubmit = actions.onSubmitPassword,
                onDismiss = actions.onDismissPasswordDialog,
            )
        }
    }
}

/**
 * 手机单栏 / 宽屏双栏自适应骨架（可选供 T5 AppShell 使用）。
 *
 * - 宽度 ≥ 840dp：左侧列表栏（320–380dp，默认 348dp）+ 右侧聊天栏；
 *   右栏为 null 时显示“选择一个会话开始聊天”占位，切换左栏 Tab 不影响右栏。
 * - 窄屏：有聊天时显示聊天单栏，否则显示列表。
 */
@Composable
fun ChatAdaptiveLayout(
    listPane: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    listWidth: Dp = CHAT_LIST_PANE_WIDTH,
    chatPane: (@Composable () -> Unit)? = null,
) {
    val palette = rememberChatPalette()
    BoxWithConstraints(modifier.fillMaxSize().background(palette.background)) {
        val wide = maxWidth >= CHAT_WIDE_LAYOUT_MIN_WIDTH
        if (wide) {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.width(listWidth.coerceIn(320.dp, 380.dp)).fillMaxHeight()) {
                    listPane()
                }
                Box(Modifier.width(1.dp).fillMaxHeight().background(palette.divider))
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    if (chatPane != null) chatPane() else ChatWidePlaceholder(palette)
                }
            }
        } else {
            if (chatPane != null) chatPane() else listPane()
        }
    }
}

/** 宽屏双栏右栏未选择会话时的占位空态。 */
@Composable
fun ChatWidePlaceholder(palette: ChatPalette, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier.size(80.dp).clip(CircleShape).background(palette.unreadPillBg),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                ChatIcons.ChatBubble,
                contentDescription = null,
                tint = palette.unreadPillText,
                modifier = Modifier.size(38.dp),
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = "选择一个会话开始聊天",
            style = MaterialTheme.typography.titleMedium,
            color = palette.topBarContent,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "从左侧列表选择好友或房间",
            style = MaterialTheme.typography.bodyMedium,
            color = palette.topBarMuted,
            textAlign = TextAlign.Center,
        )
    }
}

// ---------------------------------------------------------------------------
// 预览数据（仅用于 @Preview 与本地视觉走查，不参与运行时状态）
// ---------------------------------------------------------------------------

private fun previewChatState(): ChatUiState {
    val now = System.currentTimeMillis()
    return ChatUiState(
        roomId = "room-demo",
        roomName = "周末爬山小队",
        roomKind = "room",
        connection = ChatConnectionPhase.CONNECTED,
        onlineCount = 4,
        initialLoading = false,
        hasMore = true,
        draft = "",
        unreadDividerMessageId = "m3",
        unreadDividerCount = 2,
        members = listOf(
            ChatUiMember("me", "我"),
            ChatUiMember("u1", "阿澈"),
            ChatUiMember("u2", "小满"),
            ChatUiMember("u3", "林间风"),
        ),
        messages = listOf(
            ChatUiMessage(
                id = "m1", roomId = "room-demo", nickname = "阿澈", authorId = "u1",
                kind = "text", text = "周六早上七点山脚集合，大家别迟到～",
                createdAt = now - 9 * 60_000L,
            ),
            ChatUiMessage(
                id = "m2", roomId = "room-demo", nickname = "阿澈", authorId = "u1",
                kind = "text", text = "路线我发在群公告里了：https://chat.lyrnox.com/",
                createdAt = now - 8 * 60_000L,
            ),
            ChatUiMessage(
                id = "m3", roomId = "room-demo", nickname = "小满", authorId = "u2",
                kind = "text", text = "收到！我带两瓶水和创可贴。",
                createdAt = now - 5 * 60_000L,
            ),
            ChatUiMessage(
                id = "m4", roomId = "room-demo", nickname = "我", authorId = "me", mine = true,
                kind = "text", text = "好，那我负责带相机，山顶见 📷",
                createdAt = now - 3 * 60_000L,
                delivery = ChatDeliveryState.SYNCED,
            ),
            ChatUiMessage(
                id = "m5", roomId = "room-demo", nickname = "我", authorId = "me", mine = true,
                kind = "text", text = "顺便看看天气，记得穿防滑的鞋。",
                createdAt = now - 2 * 60_000L,
                delivery = ChatDeliveryState.SYNCED,
            ),
            ChatUiMessage(
                id = "m6", roomId = "room-demo", nickname = "林间风", authorId = "u3",
                kind = "image", filename = "山顶日出.jpg", mime = "image/jpeg", size = 2_400_000L,
                text = "上次的日出，先馋一下大家",
                createdAt = now - 60_000L,
            ),
            ChatUiMessage(
                id = "m7", clientId = "preview-client", roomId = "room-demo", nickname = "我", authorId = "me", mine = true,
                kind = "text", text = "这条还在等待网络，稍后自动发送。",
                createdAt = now,
                delivery = ChatDeliveryState.PENDING,
            ),
        ),
    )
}

@Preview(name = "聊天-手机-浅色", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun ChatPanePhoneLightPreview() {
    QingliaoTheme(darkTheme = false) {
        ChatPane(state = previewChatState(), showBack = true)
    }
}

@Preview(name = "聊天-手机-深色", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun ChatPanePhoneDarkPreview() {
    QingliaoTheme(darkTheme = true) {
        ChatPane(state = previewChatState(), showBack = true)
    }
}

@Preview(name = "聊天-平板-双栏", showBackground = true, widthDp = 1180, heightDp = 760)
@Composable
private fun ChatPaneTabletPreview() {
    QingliaoTheme(darkTheme = false) {
        ChatAdaptiveLayout(
            listPane = {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLow))
            },
            chatPane = {
                ChatPane(state = previewChatState(), showBack = false)
            },
        )
    }
}
