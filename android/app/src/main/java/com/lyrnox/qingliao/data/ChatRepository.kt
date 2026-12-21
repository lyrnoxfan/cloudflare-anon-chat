package com.lyrnox.qingliao.data

import androidx.room.withTransaction
import com.lyrnox.qingliao.core.network.ApiErrorKind
import com.lyrnox.qingliao.core.network.ApiErrorMessages
import com.lyrnox.qingliao.core.network.ApiEvent
import com.lyrnox.qingliao.core.network.ApiException
import com.lyrnox.qingliao.core.network.ApiMessage
import com.lyrnox.qingliao.core.network.ChatConnectionHost
import com.lyrnox.qingliao.core.network.ChatConnectionMachine
import com.lyrnox.qingliao.core.network.ChatSocketEvent
import com.lyrnox.qingliao.core.network.ConnectionState
import com.lyrnox.qingliao.core.network.NetworkMonitor
import com.lyrnox.qingliao.core.network.QingliaoApi
import com.lyrnox.qingliao.core.network.ReconnectBackoff
import com.lyrnox.qingliao.core.network.RoomAccessDeniedException
import com.lyrnox.qingliao.core.network.SendFailure
import com.lyrnox.qingliao.core.network.SocketAuthOutcome
import com.lyrnox.qingliao.core.network.UploadRequest
import com.lyrnox.qingliao.core.storage.AppDatabase
import com.lyrnox.qingliao.core.storage.AppPreferences
import com.lyrnox.qingliao.core.storage.StorageGate
import com.lyrnox.qingliao.core.storage.entity.ConversationEntity
import com.lyrnox.qingliao.core.storage.entity.DraftEntity
import com.lyrnox.qingliao.core.storage.entity.FriendEntity
import com.lyrnox.qingliao.core.storage.entity.MessageEntity
import com.lyrnox.qingliao.core.storage.entity.OutboxEntity
import com.lyrnox.qingliao.core.storage.entity.ReadMarkerEntity
import com.lyrnox.qingliao.data.model.AuthState
import com.lyrnox.qingliao.data.model.ChatMessage
import com.lyrnox.qingliao.data.model.Conversation
import com.lyrnox.qingliao.data.model.ConversationKind
import com.lyrnox.qingliao.data.model.DeliveryState
import com.lyrnox.qingliao.data.model.Friend
import com.lyrnox.qingliao.data.model.LoadMoreResult
import com.lyrnox.qingliao.data.model.PreparedAttachment
import com.lyrnox.qingliao.data.model.PresenceMember
import com.lyrnox.qingliao.data.model.PresenceState
import com.lyrnox.qingliao.data.model.SearchResult
import com.lyrnox.qingliao.data.model.SyncState
import java.io.File
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

sealed interface ChatRepositoryEvent {
    data class RoomUnavailable(val roomId: String, val message: String) : ChatRepositoryEvent
    data class Error(val roomId: String, val message: String) : ChatRepositoryEvent
}

/**
 * 2.0 消息/会话/好友 Repository（Room 单一事实源 + 可靠网络状态机）。
 *
 * 关键约束：
 * - 所有需要会话的操作检查 AuthState.SignedIn；
 * - 每个网络 await 返回后校验 (roomId, openGeneration) 或 (roomId, socketGeneration)，过期结果不写 Room；
 * - 消息按服务端 id 去重、deleted 单调、按 clientId 对账 Outbox；
 * - WS ready 后多页补洞（最多 20 页/1000 条），回放 deleted 墓碑；
 * - 401/403/4003 由状态机与单飞 rejoin 处理，连续自动 rejoin 超过上限进入 AccessDenied；
 * - deleteConversation/hideConversation 只删会话与本地缓存，绝不删 FriendEntity。
 */
private const val FALLBACK_PREFIX = "p1:"

class ChatRepository(
    private val api: QingliaoApi,
    private val db: AppDatabase,
    private val prefs: AppPreferences,
    private val networkMonitor: NetworkMonitor,
    private val scope: CoroutineScope,
    private val authState: StateFlow<AuthState>? = null,
    private val storageGate: StorageGate? = null,
    private val onSessionExpired: suspend () -> Unit = { api.clearAuth() },
    private val random: Random = Random.Default,
) {
    private val conversationDao = db.conversationDao()
    private val friendDao = db.friendDao()
    private val messageDao = db.messageDao()
    private val outboxDao = db.outboxDao()
    private val draftDao = db.draftDao()
    private val readMarkerDao = db.readMarkerDao()

    private val openGenerationCounter = AtomicLong(0L)
    @Volatile private var activeOpenGeneration = 0L
    private val expiredFlag = AtomicBoolean(false)

    private val _activeRoomId = MutableStateFlow<String?>(null)
    val activeRoomId: StateFlow<String?> = _activeRoomId.asStateFlow()

    private val _sessionId = MutableStateFlow<String?>(initialSessionId())
    val sessionId: StateFlow<String?> = _sessionId.asStateFlow()

    private val _events = MutableSharedFlow<ChatRepositoryEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<ChatRepositoryEvent> = _events.asSharedFlow()

    private val _syncStates = MutableStateFlow<Map<String, SyncState>>(emptyMap())
    private val _presence = MutableStateFlow<Map<String, PresenceState>>(emptyMap())
    private val _typing = MutableStateFlow<Map<String, String?>>(emptyMap())
    private val typingJobs = ConcurrentHashMap<String, Job>()

    private val nextCursor = ConcurrentHashMap<String, String>()
    private val loadOlderJobs = ConcurrentHashMap<String, CompletableDeferred<LoadMoreResult>>()
    private val outboxJobs = ConcurrentHashMap<String, Job>()
    private val rejoinJobs = ConcurrentHashMap<String, CompletableDeferred<RejoinResult>>()
    private val friendCodeMutex = Mutex()
    private val secureRandom = SecureRandom()

    private val machine = ChatConnectionMachine(
        api = api,
        networkMonitor = networkMonitor,
        scope = scope,
        host = object : ChatConnectionHost {
            override suspend fun onResync(roomId: String, generation: Long) {
                if (!isCurrentConnection(roomId, generation)) return
                updateSync(roomId) { it.copy(resyncing = true) }
                try {
                    syncLatest(roomId, generation = generation, openGen = null, updateCursor = false)
                } finally {
                    if (isCurrentConnection(roomId, generation)) {
                        updateSync(roomId) {
                            it.copy(resyncing = false, hasMore = nextCursor.containsKey(roomId))
                        }
                    }
                }
            }

            override suspend fun onSocketEvent(roomId: String, generation: Long, event: ChatSocketEvent) {
                if (!isCurrentConnection(roomId, generation)) return
                handleSocketEvent(roomId, generation, event)
            }

            override suspend fun onSocketAuthFailure(
                roomId: String,
                generation: Long,
                httpStatus: Int?,
                closeCode: Int?,
            ): SocketAuthOutcome {
                if (!isCurrentConnection(roomId, generation)) {
                    return SocketAuthOutcome.Terminal("连接已切换")
                }
                return handleSocketAuthFailure(roomId, generation, httpStatus, closeCode)
            }

            override fun onConnectionReady(roomId: String, generation: Long) {
                if (isCurrentConnection(roomId, generation)) resumeOutbox(roomId)
            }

            override fun onConnectionError(roomId: String, message: String) {
                _events.tryEmit(ChatRepositoryEvent.RoomUnavailable(roomId, message))
            }
        },
        random = random,
    )

    val connectionState: StateFlow<ConnectionState> = machine.state

    init {
        if (authState != null) {
            scope.launch {
                authState.collect { state ->
                    val id = (state as? AuthState.SignedIn)?.profile?.id
                    applySessionId(id)
                    if (state is AuthState.SignedOut) {
                        openGenerationCounter.incrementAndGet()
                        activeOpenGeneration = 0L
                        _activeRoomId.value = null
                    }
                }
            }
        }
        scope.launch {
            api.events.collect { event ->
                if (event is ApiEvent.SessionExpired) handleSessionExpired(notifyMachine = true)
            }
        }
    }

    // ---------------------------------------------------------------- Flows

    fun observeConversations(archived: Boolean = false): Flow<List<Conversation>> {
        val source = if (archived) conversationDao.observeArchived() else conversationDao.observeActive()
        return source.map { list ->
            withContext(Dispatchers.IO) { list.map { it.toDomain() } }
        }.distinctUntilChanged()
    }

    fun observeFriends(): Flow<List<Friend>> = combine(
        conversationDao.observeActive(),
        conversationDao.observeArchived(),
        friendDao.observeAll(),
    ) { active, archived, friends ->
        withContext(Dispatchers.IO) {
            val conversations = (active + archived).associateBy { it.roomId }
            friends.map { f ->
                Friend(
                    roomId = f.roomId,
                    name = f.name,
                    note = f.note,
                    addedAt = f.addedAt,
                    conversation = conversations[f.roomId]?.toDomain(),
                )
            }
        }
    }.distinctUntilChanged()

    fun observeConversation(roomId: String): Flow<Conversation?> =
        conversationDao.observeById(roomId).map { entity ->
            withContext(Dispatchers.IO) { entity?.toDomain() }
        }.distinctUntilChanged()

    fun observeMessages(roomId: String): Flow<List<ChatMessage>> = combine(
        messageDao.observeByRoom(roomId),
        outboxDao.observeByRoom(roomId),
        _sessionId,
    ) { messages, outbox, sid ->
        val confirmed = messages.map { it.toDomain(sid) }
        val pending = outbox
            .filter { it.state != OutboxEntity.STATE_CANCELLED }
            .map { it.toDomain(sid) }
            .sortedWith(compareBy<ChatMessage> { it.createdAt }.thenBy { it.clientId })
        confirmed + pending
    }.distinctUntilChanged()

    fun observeDraft(roomId: String): Flow<String> =
        draftDao.observe(roomId).map { it?.text ?: "" }.distinctUntilChanged()

    fun observeSyncState(roomId: String): Flow<SyncState> = _syncStates.map { map ->
        map[roomId] ?: SyncState(hasMore = nextCursor.containsKey(roomId))
    }.distinctUntilChanged()

    fun observePresence(roomId: String): Flow<PresenceState> =
        _presence.map { it[roomId] ?: PresenceState() }.distinctUntilChanged()

    fun observeTyping(roomId: String): Flow<String?> =
        _typing.map { it[roomId] }.distinctUntilChanged()

    // ---------------------------------------------------------------- Room lifecycle

    suspend fun openRoom(roomId: String) {
        if (roomId.isBlank()) return
        ready()
        if (!isSignedIn()) return
        val openGen = openGenerationCounter.incrementAndGet()
        activeOpenGeneration = openGen
        val previous = _activeRoomId.value
        if (previous != null && previous != roomId) {
            machine.close(previous)
            cancelOutboxJobsForRoom(previous)
        }
        _activeRoomId.value = roomId
        ensureConversationRow(roomId)
        if (!stillCurrent(roomId, null, openGen)) return

        if (!networkMonitor.isOnline.value) {
            machine.open(roomId)
            updateSync(roomId) { it.copy(hasMore = nextCursor.containsKey(roomId)) }
            return
        }

        try {
            val room = withRoomAuth(roomId) { api.roomState(roomId) }
            if (!stillCurrent(roomId, null, openGen)) return
            val existing = conversationDao.getById(roomId)
            if (!stillCurrent(roomId, null, openGen)) return
            if (existing != null) {
                val friend = friendDao.getById(roomId)
                if (!stillCurrent(roomId, null, openGen)) return
                val isFriend = friend != null
                val name = if (isFriend) {
                    friend?.note?.ifBlank { friend.name }?.ifBlank { existing.name } ?: existing.name
                } else {
                    room.name.ifBlank { existing.name }
                }
                if (name != existing.name || (!isFriend && existing.kind != ConversationKind.ROOM.value)) {
                    if (!stillCurrent(roomId, null, openGen)) return
                    conversationDao.upsert(
                        existing.copy(
                            name = name,
                            kind = if (isFriend) ConversationKind.FRIEND.value else existing.kind,
                            updatedAt = System.currentTimeMillis(),
                        )
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RoomAccessDeniedException) {
            if (stillCurrent(roomId, null, openGen)) {
                machine.stop(roomId, ConnectionState.AccessDenied(roomId, e.message))
            }
            return
        } catch (e: ApiException) {
            if (!stillCurrent(roomId, null, openGen)) return
            if (e.isSessionExpired) {
                handleSessionExpired(notifyMachine = true)
                return
            }
            if (e.status == 404) {
                _events.tryEmit(ChatRepositoryEvent.RoomUnavailable(roomId, ApiErrorMessages.ROOM_NOT_FOUND_MESSAGE))
                machine.stop(roomId, ConnectionState.Idle)
                return
            }
            // 其他错误继续尝试 history/WS；缓存仍可见。
        }

        if (!stillCurrent(roomId, null, openGen)) return
        try {
            syncLatest(
                roomId,
                generation = null,
                openGen = openGen,
                updateCursor = !nextCursor.containsKey(roomId),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: RoomAccessDeniedException) {
            if (stillCurrent(roomId, null, openGen)) {
                machine.stop(roomId, ConnectionState.AccessDenied(roomId, e.message))
            }
            return
        } catch (e: ApiException) {
            if (!stillCurrent(roomId, null, openGen)) return
            if (e.isSessionExpired) {
                handleSessionExpired(notifyMachine = true)
                return
            }
            if (e.status == 404) {
                _events.tryEmit(ChatRepositoryEvent.RoomUnavailable(roomId, ApiErrorMessages.ROOM_NOT_FOUND_MESSAGE))
                machine.stop(roomId, ConnectionState.Idle)
                return
            }
            // 首屏失败保留缓存，继续建立 WS（由状态机重连/补偿）。
        }

        if (!stillCurrent(roomId, null, openGen)) return
        machine.open(roomId)
        resumeOutbox(roomId)
        updateSync(roomId) { it.copy(hasMore = nextCursor.containsKey(roomId)) }
    }

    suspend fun closeRoom(roomId: String) {
        if (_activeRoomId.value != roomId) return
        openGenerationCounter.incrementAndGet()
        activeOpenGeneration = 0L
        _activeRoomId.value = null
        cancelOutboxJobsForRoom(roomId)
        machine.close(roomId)
        _presence.update { it - roomId }
        _typing.update { it - roomId }
        typingJobs.remove(roomId)?.cancel()
    }

    suspend fun reconnect(roomId: String) {
        ready()
        if (roomId.isBlank()) return
        if (_activeRoomId.value != roomId) {
            _activeRoomId.value = roomId
            activeOpenGeneration = openGenerationCounter.incrementAndGet()
            ensureConversationRow(roomId)
        }
        machine.reconnect(roomId)
    }

    suspend fun loadOlder(roomId: String): LoadMoreResult {
        ready()
        if (!isSignedIn()) {
            return LoadMoreResult.Error(ApiErrorMessages.SESSION_EXPIRED_MESSAGE, retryable = false)
        }
        val cursor = nextCursor[roomId] ?: return LoadMoreResult.NoMore
        if (!networkMonitor.isOnline.value) {
            return LoadMoreResult.Error(ApiErrorMessages.NETWORK_MESSAGE, retryable = true)
        }
        val existing = loadOlderJobs[roomId]
        if (existing != null) return existing.await()
        val deferred = CompletableDeferred<LoadMoreResult>()
        if (loadOlderJobs.putIfAbsent(roomId, deferred) != null) {
            return loadOlderJobs[roomId]?.await() ?: LoadMoreResult.NoMore
        }
        val openGen = activeOpenGeneration
        try {
            val result = doLoadOlder(roomId, cursor, openGen)
            deferred.complete(result)
            return result
        } catch (e: CancellationException) {
            deferred.complete(LoadMoreResult.Error("操作已取消", retryable = false))
            throw e
        } catch (e: Throwable) {
            val result = LoadMoreResult.Error(
                ApiErrorMessages.userMessage(e),
                retryable = e is ApiException && e.retryable,
            )
            deferred.complete(result)
            return result
        } finally {
            loadOlderJobs.remove(roomId, deferred)
        }
    }

    private suspend fun doLoadOlder(roomId: String, cursor: String, openGen: Long): LoadMoreResult {
        return try {
            if (!stillCurrent(roomId, null, openGen)) {
                return LoadMoreResult.Error("房间已切换", retryable = false)
            }
            val page = withRoomAuth(roomId) { api.history(roomId, cursor) }
            if (!stillCurrent(roomId, null, openGen)) {
                return LoadMoreResult.Error("房间已切换", retryable = false)
            }
            val loaded = mergeMessages(roomId, page.messages, live = false) {
                stillCurrent(roomId, null, openGen)
            }
            if (!stillCurrent(roomId, null, openGen)) {
                return LoadMoreResult.Error("房间已切换", retryable = false)
            }
            if (page.next.isNullOrBlank()) nextCursor.remove(roomId) else nextCursor[roomId] = page.next!!
            updateSync(roomId) { it.copy(hasMore = page.next != null) }
            LoadMoreResult.Success(loaded, page.next != null)
        } catch (_: StaleOperationException) {
            LoadMoreResult.Error("房间已切换", retryable = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RoomAccessDeniedException) {
            LoadMoreResult.Error(e.message, retryable = false)
        } catch (e: ApiException) {
            if (e.isSessionExpired) {
                handleSessionExpired(notifyMachine = true)
                return LoadMoreResult.Error(ApiErrorMessages.SESSION_EXPIRED_MESSAGE, retryable = false)
            }
            if (e.status == 400) {
                nextCursor.remove(roomId)
                try {
                    if (!stillCurrent(roomId, null, openGen)) {
                        return LoadMoreResult.Error("房间已切换", retryable = false)
                    }
                    val page = withRoomAuth(roomId) { api.history(roomId, null) }
                    if (!stillCurrent(roomId, null, openGen)) {
                        return LoadMoreResult.Error("房间已切换", retryable = false)
                    }
                    val loaded = mergeMessages(roomId, page.messages, live = false) {
                        stillCurrent(roomId, null, openGen)
                    }
                    if (!stillCurrent(roomId, null, openGen)) {
                        return LoadMoreResult.Error("房间已切换", retryable = false)
                    }
                    if (page.next.isNullOrBlank()) nextCursor.remove(roomId) else nextCursor[roomId] = page.next!!
                    updateSync(roomId) { it.copy(hasMore = page.next != null) }
                    LoadMoreResult.Success(loaded, page.next != null)
                } catch (_: StaleOperationException) {
                    LoadMoreResult.Error("房间已切换", retryable = false)
                } catch (e2: CancellationException) {
                    throw e2
                } catch (e2: Throwable) {
                    LoadMoreResult.Error(ApiErrorMessages.userMessage(e2), retryable = e2 is ApiException && e2.retryable)
                }
            } else {
                LoadMoreResult.Error(ApiErrorMessages.userMessage(e), retryable = e.retryable)
            }
        }
    }

    suspend fun saveDraft(roomId: String, text: String) {
        ready()
        if (!isSignedIn()) return
        if (text.isEmpty()) draftDao.delete(roomId) else draftDao.upsert(DraftEntity(roomId, text, System.currentTimeMillis()))
    }

    // ---------------------------------------------------------------- Send / Outbox

    suspend fun sendText(roomId: String, text: String): Result<Unit> {
        ready()
        if (!isSignedIn()) return Result.failure(IllegalStateException(ApiErrorMessages.SESSION_EXPIRED_MESSAGE))
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return Result.failure(IllegalArgumentException("请输入消息内容"))
        if (trimmed.length > 4000) return Result.failure(IllegalArgumentException("消息最多 4000 个字符"))
        val sid = currentSessionId().orEmpty()
        val clientId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val entity = OutboxEntity(
            clientId = clientId,
            roomId = roomId,
            sessionId = sid,
            kind = "text",
            text = trimmed,
            localPath = "",
            filename = "",
            mime = "",
            size = 0L,
            duration = 0.0,
            createdAt = now,
            state = OutboxEntity.STATE_PENDING,
            attemptCount = 0,
            lastAttemptAt = 0L,
            nextRetryAt = 0L,
            lastError = "",
            uploadId = "",
        )
        db.withTransaction {
            ensureConversationRowInTx(roomId)
            outboxDao.upsert(entity)
            draftDao.delete(roomId)
        }
        startOutboxWorker(roomId, clientId, 0L, force = false)
        return Result.success(Unit)
    }

    suspend fun sendAttachment(roomId: String, attachment: PreparedAttachment): Result<Unit> {
        ready()
        if (!isSignedIn()) return Result.failure(IllegalStateException(ApiErrorMessages.SESSION_EXPIRED_MESSAGE))
        val file = attachment.file
        if (!file.isFile || file.length() <= 0L) {
            return Result.failure(IllegalArgumentException("文件不存在或为空"))
        }
        val kind = when (attachment.kind) {
            "image", "audio", "video", "file" -> attachment.kind
            else -> "file"
        }
        val limit = when (kind) {
            "image" -> 10L * 1024 * 1024
            "audio" -> 10L * 1024 * 1024
            "video" -> 100L * 1024 * 1024
            else -> 50L * 1024 * 1024
        }
        val size = if (attachment.size > 0) attachment.size else file.length()
        if (size > limit) {
            return Result.failure(IllegalArgumentException("文件超过大小限制（图片/语音 10 MB、视频 100 MB、文件 50 MB）"))
        }
        if (attachment.filename.length > 180 || attachment.mime.length > 100) {
            return Result.failure(IllegalArgumentException("文件信息过长"))
        }
        val clientId = attachment.clientId.ifBlank { UUID.randomUUID().toString() }
        if (clientId.length > 80) return Result.failure(IllegalArgumentException("消息标识无效"))
        val sid = currentSessionId().orEmpty()
        val now = System.currentTimeMillis()
        val entity = OutboxEntity(
            clientId = clientId,
            roomId = roomId,
            sessionId = sid,
            kind = kind,
            text = "",
            localPath = file.absolutePath,
            filename = attachment.filename,
            mime = attachment.mime,
            size = size,
            duration = attachment.duration,
            createdAt = now,
            state = OutboxEntity.STATE_PENDING,
            attemptCount = 0,
            lastAttemptAt = 0L,
            nextRetryAt = 0L,
            lastError = "",
            uploadId = "",
        )
        db.withTransaction {
            ensureConversationRowInTx(roomId)
            outboxDao.upsert(entity)
            draftDao.delete(roomId)
        }
        startOutboxWorker(roomId, clientId, 0L, force = false)
        return Result.success(Unit)
    }

    suspend fun retryOutbox(roomId: String, clientId: String) {
        ready()
        if (!isSignedIn()) return
        val entity = outboxDao.getById(clientId) ?: return
        if (entity.roomId != roomId) return
        outboxDao.upsert(
            entity.copy(
                state = OutboxEntity.STATE_PENDING,
                attemptCount = 0,
                lastError = "",
                nextRetryAt = 0L,
            )
        )
        startOutboxWorker(roomId, clientId, 0L, force = true)
    }

    suspend fun cancelOutbox(roomId: String, clientId: String) {
        ready()
        val entity = outboxDao.getById(clientId)
        if (entity != null && entity.roomId != roomId) return
        outboxDao.delete(clientId)
        outboxJobs.remove("$roomId:$clientId")?.cancel()
        if (entity != null) {
            if (entity.uploadId.isNotBlank()) {
                scope.launch {
                    try {
                        api.cancelUpload(roomId, entity.uploadId)
                    } catch (_: Throwable) {
                        // 取消失败由服务端 sweeper 兜底。
                    }
                }
            }
            if (entity.localPath.isNotBlank()) {
                try {
                    File(entity.localPath).delete()
                } catch (_: Exception) {
                    // 忽略临时文件清理失败。
                }
            }
        }
    }

    private fun startOutboxWorker(
        roomId: String,
        clientId: String,
        delayMs: Long,
        force: Boolean,
        openGen: Long = activeOpenGeneration,
    ) {
        val key = "$roomId:$clientId"
        if (!force && outboxJobs[key]?.isActive == true) return
        if (force) outboxJobs[key]?.cancel()
        val job = scope.launch {
            val self = coroutineContext[Job]
            try {
                if (delayMs > 0L) delay(delayMs)
                processOutbox(roomId, clientId, openGen)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // 单次 worker 异常不崩溃；状态由 processOutbox 处理。
            } finally {
                if (outboxJobs[key] === self) outboxJobs.remove(key)
            }
        }
        outboxJobs[key] = job
    }

    private fun scheduleOutboxRetry(roomId: String, clientId: String, delayMs: Long, openGen: Long) {
        val key = "$roomId:$clientId"
        outboxJobs.remove(key)
        val job = scope.launch {
            val self = coroutineContext[Job]
            try {
                delay(delayMs)
                processOutbox(roomId, clientId, openGen)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // 忽略。
            } finally {
                if (outboxJobs[key] === self) outboxJobs.remove(key)
            }
        }
        outboxJobs[key] = job
    }

    private suspend fun processOutbox(roomId: String, clientId: String, openGen: Long) {
        if (!isOutboxCurrent(roomId, openGen)) return
        val sid = currentSessionId() ?: return
        val entity = outboxDao.getById(clientId) ?: return
        if (!isOutboxCurrent(roomId, openGen)) return
        if (entity.roomId != roomId) return
        if (entity.state == OutboxEntity.STATE_CANCELLED) return
        if (entity.sessionId.isNotEmpty() && entity.sessionId != sid) return
        if (!networkMonitor.isOnline.value) return
        val now = System.currentTimeMillis()
        val sendingState = if (entity.kind == "text") OutboxEntity.STATE_SENDING else OutboxEntity.STATE_UPLOADING
        outboxDao.upsert(entity.copy(state = sendingState, lastAttemptAt = now, nextRetryAt = 0L))
        if (!isOutboxCurrent(roomId, openGen)) return
        try {
            if (entity.kind == "text") {
                val message = withRoomAuth(roomId) { api.sendMessage(roomId, entity.text, clientId) }
                if (!isOutboxCurrent(roomId, openGen)) return
                val stillQueued = outboxDao.getById(clientId)
                if (!isOutboxCurrent(roomId, openGen)) return
                if (stillQueued != null) {
                    db.withTransaction { outboxDao.delete(clientId) }
                    if (!isOutboxCurrent(roomId, openGen)) return
                    if (entity.localPath.isNotBlank()) runCatching { File(entity.localPath).delete() }
                }
                mergeMessages(roomId, listOf(message), live = false) { isOutboxCurrent(roomId, openGen) }
            } else {
                sendAttachmentOutbox(entity, openGen)
            }
        } catch (_: StaleOperationException) {
            return
        } catch (e: CancellationException) {
            if (!isOutboxCurrent(roomId, openGen)) throw e
            val cur = runCatching { outboxDao.getById(clientId) }.getOrNull()
            if (cur != null && cur.state != OutboxEntity.STATE_CANCELLED && cur.state != OutboxEntity.STATE_FAILED) {
                runCatching { outboxDao.upsert(cur.copy(state = OutboxEntity.STATE_PENDING, nextRetryAt = 0L)) }
            }
            throw e
        } catch (e: RoomAccessDeniedException) {
            if (!isOutboxCurrent(roomId, openGen)) return
            markOutboxFailed(
                entity,
                SendFailure(e.message, ApiErrorKind.FORBIDDEN, 403, retryable = false, terminal = false),
            )
        } catch (e: ApiException) {
            if (!isOutboxCurrent(roomId, openGen)) return
            if (e.kind == ApiErrorKind.CONFLICT || e.kind == ApiErrorKind.GONE) {
                reconcileUploadConflict(entity, e, openGen)
            } else {
                handleOutboxError(entity, e, openGen)
            }
        } catch (e: Throwable) {
            if (!isOutboxCurrent(roomId, openGen)) return
            handleOutboxError(entity, ApiException(0, ApiErrorMessages.NETWORK_MESSAGE, ApiErrorKind.NETWORK), openGen)
        }
    }

    private suspend fun sendAttachmentOutbox(entity: OutboxEntity, openGen: Long) {
        if (!isOutboxCurrent(entity.roomId, openGen)) throw StaleOperationException()
        val file = File(entity.localPath)
        if (!file.isFile || file.length() <= 0L) {
            throw ApiException(0, "文件不存在，请重新选择文件", ApiErrorKind.BAD_REQUEST)
        }
        val ticket = withRoomAuth(entity.roomId) {
            api.createUpload(
                entity.roomId,
                UploadRequest(
                    clientId = entity.clientId,
                    size = entity.size,
                    mime = entity.mime,
                    filename = entity.filename,
                    kind = entity.kind,
                    duration = entity.duration,
                ),
            )
        }
        if (!isOutboxCurrent(entity.roomId, openGen)) throw StaleOperationException()
        val current = outboxDao.getById(entity.clientId) ?: return
        if (!isOutboxCurrent(entity.roomId, openGen)) throw StaleOperationException()
        outboxDao.upsert(current.copy(uploadId = ticket.id))
        if (!isOutboxCurrent(entity.roomId, openGen)) throw StaleOperationException()
        try {
            api.putUpload(ticket.url, file, entity.mime, entity.size)
        } catch (e: Throwable) {
            runCatching { api.cancelUpload(entity.roomId, ticket.id) }
            throw e
        }
        if (!isOutboxCurrent(entity.roomId, openGen)) throw StaleOperationException()
        val message = withRoomAuth(entity.roomId) { api.confirmUpload(entity.roomId, ticket.id) }
        if (!isOutboxCurrent(entity.roomId, openGen)) throw StaleOperationException()
        if (outboxDao.getById(entity.clientId) != null) {
            if (!isOutboxCurrent(entity.roomId, openGen)) throw StaleOperationException()
            db.withTransaction { outboxDao.delete(entity.clientId) }
            if (!isOutboxCurrent(entity.roomId, openGen)) throw StaleOperationException()
            runCatching { file.delete() }
        }
        mergeMessages(entity.roomId, listOf(message), live = false) { isOutboxCurrent(entity.roomId, openGen) }
    }

    private suspend fun reconcileUploadConflict(entity: OutboxEntity, original: ApiException, openGen: Long) {
        if (!isOutboxCurrent(entity.roomId, openGen)) return
        val stillExists = try {
            syncLatest(entity.roomId, generation = null, openGen = openGen, updateCursor = false)
            if (!isOutboxCurrent(entity.roomId, openGen)) return
            val row = outboxDao.getById(entity.clientId)
            if (!isOutboxCurrent(entity.roomId, openGen)) return
            row != null
        } catch (e: CancellationException) {
            throw e
        } catch (e: RoomAccessDeniedException) {
            if (isOutboxCurrent(entity.roomId, openGen)) {
                handleOutboxError(entity, ApiException(403, e.message, ApiErrorKind.FORBIDDEN), openGen)
            }
            return
        } catch (e: ApiException) {
            if (isOutboxCurrent(entity.roomId, openGen)) handleOutboxError(entity, e, openGen)
            return
        }
        if (!stillExists) return
        if (entity.kind == "text") {
            markOutboxFailed(
                entity,
                SendFailure("消息状态已变化，已重新同步", ApiErrorKind.CONFLICT, 409, retryable = false, terminal = true),
            )
            return
        }
        val newClientId = UUID.randomUUID().toString()
        db.withTransaction {
            if (!isOutboxCurrent(entity.roomId, openGen)) throw StaleOperationException()
            val cur = outboxDao.getById(entity.clientId) ?: return@withTransaction
            if (!isOutboxCurrent(entity.roomId, openGen)) throw StaleOperationException()
            outboxDao.delete(entity.clientId)
            outboxDao.upsert(
                cur.copy(
                    clientId = newClientId,
                    state = OutboxEntity.STATE_PENDING,
                    attemptCount = 0,
                    lastAttemptAt = 0L,
                    nextRetryAt = 0L,
                    lastError = "",
                    uploadId = "",
                )
            )
        }
        if (!isOutboxCurrent(entity.roomId, openGen)) return
        startOutboxWorker(entity.roomId, newClientId, 0L, force = true, openGen = openGen)
    }

    private suspend fun handleOutboxError(entity: OutboxEntity, e: ApiException, openGen: Long) {
        if (!isOutboxCurrent(entity.roomId, openGen)) return
        val current = outboxDao.getById(entity.clientId) ?: return
        if (!isOutboxCurrent(entity.roomId, openGen)) return
        if (e.isSessionExpired) {
            handleSessionExpired(notifyMachine = true)
            return
        }
        if (e.status == 404) {
            if (!isOutboxCurrent(entity.roomId, openGen)) return
            markOutboxFailed(
                current,
                SendFailure(ApiErrorMessages.ROOM_NOT_FOUND_MESSAGE, ApiErrorKind.NOT_FOUND, 404, retryable = false, terminal = true),
            )
            _events.tryEmit(ChatRepositoryEvent.RoomUnavailable(entity.roomId, ApiErrorMessages.ROOM_NOT_FOUND_MESSAGE))
            return
        }
        if (e.retryable) {
            val attempts = current.attemptCount + 1
            val delayMs = e.retryAfterMs ?: ReconnectBackoff.outboxDelay(attempts, random)
            if (attempts >= 3) {
                markOutboxFailed(
                    current.copy(attemptCount = attempts),
                    SendFailure(ApiErrorMessages.SEND_FAILED_MESSAGE, e.kind, e.status, retryable = true, terminal = false),
                )
            } else {
                outboxDao.upsert(
                    current.copy(
                        state = OutboxEntity.STATE_PENDING,
                        attemptCount = attempts,
                        lastError = ApiErrorMessages.userMessage(e),
                        nextRetryAt = System.currentTimeMillis() + delayMs,
                    )
                )
                scheduleOutboxRetry(entity.roomId, entity.clientId, delayMs, openGen)
            }
            return
        }
        val failure = SendFailure(
            message = ApiErrorMessages.userMessage(e),
            kind = e.kind,
            status = e.status,
            retryable = false,
            terminal = e.kind != ApiErrorKind.FORBIDDEN,
        )
        markOutboxFailed(current, failure)
    }

    private suspend fun markOutboxFailed(entity: OutboxEntity, failure: SendFailure) {
        val current = outboxDao.getById(entity.clientId) ?: return
        outboxDao.upsert(
            current.copy(
                state = OutboxEntity.STATE_FAILED,
                lastError = failure.message,
                nextRetryAt = 0L,
                lastAttemptAt = System.currentTimeMillis(),
            )
        )
    }

    private fun resumeOutbox(roomId: String) {
        if (_activeRoomId.value != roomId || !networkMonitor.isOnline.value) return
        val openGen = activeOpenGeneration
        val sid = currentSessionId() ?: return
        scope.launch {
            if (!stillCurrent(roomId, null, openGen)) return@launch
            val list = try {
                outboxDao.getByRoom(roomId)
            } catch (_: Exception) {
                return@launch
            }
            if (!stillCurrent(roomId, null, openGen)) return@launch
            for (entity in list) {
                if (!stillCurrent(roomId, null, openGen)) return@launch
                if (entity.state == OutboxEntity.STATE_CANCELLED) continue
                if (entity.sessionId.isNotEmpty() && entity.sessionId != sid) continue
                if (entity.state == OutboxEntity.STATE_PENDING ||
                    entity.state == OutboxEntity.STATE_UPLOADING ||
                    entity.state == OutboxEntity.STATE_SENDING
                ) {
                    if (entity.state != OutboxEntity.STATE_PENDING) {
                        outboxDao.upsert(entity.copy(state = OutboxEntity.STATE_PENDING, nextRetryAt = 0L))
                        if (!stillCurrent(roomId, null, openGen)) return@launch
                    }
                    startOutboxWorker(roomId, entity.clientId, 0L, force = false, openGen = openGen)
                }
            }
        }
    }

    // ---------------------------------------------------------------- Message mutations

    private suspend fun handleSocketEvent(roomId: String, generation: Long, event: ChatSocketEvent) {
        when (event) {
            is ChatSocketEvent.Message -> {
                if (!isCurrentConnection(roomId, generation)) return
                mergeMessages(roomId, listOf(event.message), live = true) {
                    isCurrentConnection(roomId, generation)
                }
            }
            is ChatSocketEvent.Deleted -> {
                if (!isCurrentConnection(roomId, generation)) return
                markDeleted(roomId, event.id)
            }
            is ChatSocketEvent.Presence -> {
                if (!isCurrentConnection(roomId, generation)) return
                val members = event.members
                    .distinctBy { it.id.ifBlank { it.nickname } }
                    .map { PresenceMember(it.id, it.nickname) }
                _presence.update {
                    it + (roomId to PresenceState(event.count.coerceAtLeast(members.size), members))
                }
            }
            is ChatSocketEvent.Typing -> {
                if (!isCurrentConnection(roomId, generation)) return
                val nickname = event.nickname.ifBlank { "有人" }
                _typing.update { it + (roomId to nickname) }
                typingJobs.remove(roomId)?.cancel()
                typingJobs[roomId] = scope.launch {
                    delay(3_000L)
                    if (isCurrentConnection(roomId, generation)) {
                        _typing.update { it + (roomId to null) }
                    }
                }
            }
            ChatSocketEvent.Pong, ChatSocketEvent.Ready -> Unit
        }
    }

    private suspend fun mergeMessages(
        roomId: String,
        apiMessages: List<ApiMessage>,
        live: Boolean,
        guard: (() -> Boolean)? = null,
    ): Int {
        requireGuard(guard)
        if (apiMessages.isEmpty()) return 0
        val sid = currentSessionId()
        val filesToDelete = ArrayList<String>()
        val outboxToCancel = ArrayList<String>()
        var count = 0
        db.withTransaction {
            var conv = conversationDao.getById(roomId)
                ?: defaultConversationEntity(roomId).also { conversationDao.upsert(it) }
            requireGuard(guard)
            var marker = readMarkerDao.get(roomId) ?: ReadMarkerEntity(roomId, "", 0L, 0L)
            requireGuard(guard)
            val now = System.currentTimeMillis()
            val entities = apiMessages.filter { it.id.isNotBlank() }.map { it.toEntity(roomId) }
            if (entities.isNotEmpty()) messageDao.upsertAllPreservingDeleted(entities)
            requireGuard(guard)
            for (effective in entities) {
                requireGuard(guard)
                count++

                if (sid != null && effective.clientId.isNotBlank() && effective.authorId == sid) {
                    val ob = outboxDao.getById(effective.clientId)
                    requireGuard(guard)
                    if (ob != null && ob.roomId == roomId) {
                        outboxDao.delete(effective.clientId)
                        requireGuard(guard)
                        if (ob.localPath.isNotBlank()) filesToDelete.add(ob.localPath)
                        outboxToCancel.add("$roomId:${ob.clientId}")
                    }
                }

                val isMine = sid != null && effective.authorId == sid
                val keyCmp = compareKey(effective.createdAt, effective.id, conv.lastMessageAt, conv.lastMessageId)
                val isLatest = keyCmp >= 0 || conv.lastMessageId == effective.id
                var unread = conv.unreadCount
                if (effective.id != conv.lastMessageId && live) {
                    when {
                        roomId == LOBBY_ID -> unread = 0
                        isMine -> Unit
                        _activeRoomId.value == roomId -> unread = 0
                        compareKey(effective.createdAt, effective.id, marker.lastReadAt, marker.lastReadMessageId) > 0 ->
                            unread = (unread + 1).coerceAtMost(9999)
                    }
                }
                if (isLatest) {
                    conv = conv.copy(
                        preview = effective.toDomain(sid).preview(),
                        lastMessageAt = maxOf(conv.lastMessageAt, effective.createdAt),
                        lastMessageId = if (keyCmp > 0) effective.id else conv.lastMessageId,
                        unreadCount = unread,
                        updatedAt = now,
                    )
                } else if (unread != conv.unreadCount) {
                    conv = conv.copy(unreadCount = unread, updatedAt = now)
                }
                if (_activeRoomId.value == roomId &&
                    compareKey(effective.createdAt, effective.id, marker.lastReadAt, marker.lastReadMessageId) > 0
                ) {
                    marker = ReadMarkerEntity(roomId, effective.id, effective.createdAt, now)
                    if (roomId != LOBBY_ID && conv.unreadCount != 0) {
                        conv = conv.copy(unreadCount = 0, updatedAt = now)
                    }
                }
            }
            requireGuard(guard)
            conversationDao.upsert(conv)
            if (marker.lastReadMessageId.isNotBlank() || marker.lastReadAt > 0L) {
                requireGuard(guard)
                readMarkerDao.upsert(marker)
            }
        }
        for (key in outboxToCancel) outboxJobs.remove(key)?.cancel()
        for (path in filesToDelete) runCatching { File(path).delete() }
        return count
    }

    private suspend fun markDeleted(roomId: String, messageId: String) {
        if (messageId.isBlank()) return
        db.withTransaction {
            messageDao.markDeleted(roomId, messageId)
            val conv = conversationDao.getById(roomId) ?: return@withTransaction
            if (conv.lastMessageId == messageId) {
                conversationDao.upsert(conv.copy(preview = "消息已删除", updatedAt = System.currentTimeMillis()))
            }
        }
    }

    private suspend fun syncLatest(
        roomId: String,
        generation: Long?,
        openGen: Long?,
        updateCursor: Boolean,
    ) {
        if (!stillCurrent(roomId, generation, openGen)) return
        val latestEntity = messageDao.getLatest(roomId, 1).firstOrNull()
        if (!stillCurrent(roomId, generation, openGen)) return
        val knownLatestId = latestEntity?.id
        val knownKey = latestEntity?.let { it.createdAt to it.id }
        var before: String? = null
        var firstNext: String? = null
        var reached = knownLatestId == null
        var gap = false
        var pages = 0
        var fetched = 0
        val maxItems = 1000
        while (true) {
            if (!stillCurrent(roomId, generation, openGen)) return
            val page = withRoomAuth(roomId) { api.history(roomId, before) }
            if (!stillCurrent(roomId, generation, openGen)) return
            if (before == null) firstNext = page.next
            try {
                mergeMessages(roomId, page.messages, live = false) {
                    stillCurrent(roomId, generation, openGen)
                }
            } catch (_: StaleOperationException) {
                return
            }
            if (!stillCurrent(roomId, generation, openGen)) return
            fetched += page.messages.size
            if (knownLatestId != null && page.messages.any { it.id == knownLatestId }) {
                reached = true
            }
            if (knownLatestId != null && !reached && page.messages.isNotEmpty() && knownKey != null) {
                val newest = page.messages.maxWithOrNull(
                    compareBy<ApiMessage> { it.created }.thenBy { it.id }
                )
                if (newest != null && compareKey(newest.created, newest.id, knownKey.first, knownKey.second) < 0) {
                    // 已翻到锚点之前仍未见锚点，停止继续拉取并标记 gap。
                    gap = true
                    break
                }
            }
            if (reached) break
            val next = page.next
            if (next.isNullOrBlank()) break
            before = next
            pages++
            if (pages >= 20 || fetched >= maxItems) {
                if (!reached) gap = true
                break
            }
        }
        if (updateCursor && stillCurrent(roomId, generation, openGen)) {
            if (firstNext.isNullOrBlank()) nextCursor.remove(roomId) else nextCursor[roomId] = firstNext!!
        }
        if (stillCurrent(roomId, generation, openGen)) {
            updateSync(roomId) {
                it.copy(
                    gap = it.gap || gap,
                    hasMore = nextCursor.containsKey(roomId),
                )
            }
        }
    }

    // ---------------------------------------------------------------- Delete / Search

    suspend fun deleteMessage(roomId: String, messageId: String): Result<Unit> {
        ready()
        if (!isSignedIn()) return Result.failure(IllegalStateException(ApiErrorMessages.SESSION_EXPIRED_MESSAGE))
        return try {
            withRoomAuth(roomId) { api.deleteMessage(roomId, messageId) }
            markDeleted(roomId, messageId)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RoomAccessDeniedException) {
            Result.failure(ApiException(403, e.message, ApiErrorKind.FORBIDDEN))
        } catch (e: Throwable) {
            Result.failure(e)
        }
    }

    suspend fun search(roomId: String, query: String): Result<List<SearchResult>> {
        ready()
        if (!isSignedIn()) return Result.failure(IllegalStateException(ApiErrorMessages.SESSION_EXPIRED_MESSAGE))
        val q = query.trim()
        if (q.isEmpty()) return Result.failure(IllegalArgumentException("请输入搜索关键词"))
        if (q.length > 80) return Result.failure(IllegalArgumentException("搜索关键词最多 80 个字符"))
        return try {
            val hits = withRoomAuth(roomId) { api.search(roomId, q) }
            val sid = currentSessionId()
            Result.success(
                hits.map { hit ->
                    SearchResult(
                        id = hit.id,
                        nickname = hit.nickname,
                        kind = hit.kind,
                        snippet = hit.snippet,
                        filename = hit.filename,
                        created = hit.created,
                        mine = if (sid != null) hit.authorId == sid else hit.mine,
                    )
                }
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: RoomAccessDeniedException) {
            Result.failure(ApiException(403, e.message, ApiErrorKind.FORBIDDEN))
        } catch (e: Throwable) {
            Result.failure(e)
        }
    }

    // ---------------------------------------------------------------- Conversation / friend ops

    suspend fun markRead(roomId: String, messageId: String? = null) {
        ready()
        val target = if (messageId != null) {
            messageDao.getById(roomId, messageId)
        } else {
            messageDao.getLatest(roomId, 1).firstOrNull()
        }
        val now = System.currentTimeMillis()
        db.withTransaction {
            val existing = readMarkerDao.get(roomId)
            val marker = when {
                target != null -> ReadMarkerEntity(roomId, target.id, target.createdAt, now)
                existing != null -> existing.copy(updatedAt = now)
                else -> null
            }
            if (marker != null) readMarkerDao.upsert(marker)
            if (roomId != LOBBY_ID) {
                val conv = conversationDao.getById(roomId)
                if (conv != null && conv.unreadCount != 0) {
                    conversationDao.upsert(conv.copy(unreadCount = 0, updatedAt = now))
                }
            }
        }
    }

    suspend fun markUnread(roomId: String) {
        ready()
        if (roomId == LOBBY_ID) return
        val conv = conversationDao.getById(roomId) ?: return
        if (conv.unreadCount == 0) {
            conversationDao.upsert(conv.copy(unreadCount = 1, updatedAt = System.currentTimeMillis()))
        }
    }

    suspend fun setPinned(roomId: String, pinned: Boolean) {
        ready()
        if (roomId == LOBBY_ID) return
        val conv = conversationDao.getById(roomId) ?: return
        conversationDao.upsert(conv.copy(pinned = pinned, updatedAt = System.currentTimeMillis()))
    }

    suspend fun setMuted(roomId: String, muted: Boolean) {
        ready()
        if (roomId == LOBBY_ID) return
        val conv = conversationDao.getById(roomId) ?: return
        conversationDao.upsert(conv.copy(muted = muted, updatedAt = System.currentTimeMillis()))
    }

    suspend fun setArchived(roomId: String, archived: Boolean) {
        ready()
        if (roomId == LOBBY_ID) return
        val conv = conversationDao.getById(roomId) ?: return
        conversationDao.upsert(conv.copy(archived = archived, updatedAt = System.currentTimeMillis()))
    }

    /** 仅删除会话展示与本地缓存；绝不删除 FriendEntity。 */
    suspend fun deleteConversation(roomId: String) {
        ready()
        if (roomId == LOBBY_ID) return
        if (_activeRoomId.value == roomId) closeRoom(roomId)
        cancelOutboxJobsForRoom(roomId)
        val paths = collectOutboxPaths(roomId)
        db.withTransaction {
            conversationDao.delete(roomId)
            messageDao.deleteByRoom(roomId)
            draftDao.delete(roomId)
            readMarkerDao.delete(roomId)
            outboxDao.deleteByRoom(roomId)
        }
        deleteFiles(paths)
        nextCursor.remove(roomId)
        _presence.update { it - roomId }
        _typing.update { it - roomId }
        typingJobs.remove(roomId)?.cancel()
        _syncStates.update { it - roomId }
    }

    suspend fun hideConversation(roomId: String) = deleteConversation(roomId)

    /** 兼容旧调用名；与 deleteConversation 等价，不删好友。 */
    suspend fun removeConversation(roomId: String) = deleteConversation(roomId)

    suspend fun markAllRead() {
        ready()
        val now = System.currentTimeMillis()
        withContext(Dispatchers.IO) { conversationDao.markAllReadBlocking(now) }
    }

    suspend fun clearLocalRooms() {
        ready()
        val rooms = withContext(Dispatchers.IO) { conversationDao.getByKindBlocking(ConversationKind.ROOM.value) }
        for (c in rooms) {
            if (_activeRoomId.value == c.roomId) closeRoom(c.roomId)
            cancelOutboxJobsForRoom(c.roomId)
            val paths = collectOutboxPaths(c.roomId)
            deleteFiles(paths)
            nextCursor.remove(c.roomId)
            _syncStates.update { it - c.roomId }
            db.withTransaction {
                conversationDao.delete(c.roomId)
                messageDao.deleteByRoom(c.roomId)
                draftDao.delete(c.roomId)
                readMarkerDao.delete(c.roomId)
                outboxDao.deleteByRoom(c.roomId)
            }
        }
    }

    suspend fun createRoom(name: String, password: String, customRoomId: String? = null): Result<String> {
        ready()
        if (!isSignedIn()) return Result.failure(IllegalStateException(ApiErrorMessages.SESSION_EXPIRED_MESSAGE))
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return Result.failure(IllegalArgumentException("请填写房间名称"))
        if (trimmed.length > 80) return Result.failure(IllegalArgumentException("房间名称最多 80 个字符"))
        if (password.length < 8) return Result.failure(IllegalArgumentException("口令至少 8 个字符"))
        if (password.length > 128) return Result.failure(IllegalArgumentException("口令最多 128 个字符"))
        val custom = customRoomId?.trim().orEmpty()
        if (custom.isNotEmpty()) {
            if (!custom.matches(Regex("[A-Za-z0-9-]{3,24}"))) {
                return Result.failure(IllegalArgumentException("房间号需为 3–24 位字母、数字或连字符"))
            }
            if (custom.equals("lobby", ignoreCase = true)) {
                return Result.failure(IllegalArgumentException("该房间号不可用"))
            }
        }
        return try {
            val room = if (custom.isNotEmpty()) {
                api.createRoomWithId(trimmed, password, custom)
            } else {
                api.createRoom(trimmed, password)
            }
            val now = System.currentTimeMillis()
            val cipher = encryptPassword(password)
            db.withTransaction {
                val existing = conversationDao.getById(room.id)
                val entity = (existing ?: ConversationEntity(
                    roomId = room.id,
                    name = room.name.ifBlank { trimmed },
                    kind = ConversationKind.ROOM.value,
                    preview = "",
                    lastMessageAt = 0L,
                    lastMessageId = "",
                    unreadCount = 0,
                    passwordCipher = cipher,
                    pinned = false,
                    muted = false,
                    archived = false,
                    updatedAt = now,
                )).copy(
                    name = room.name.ifBlank { existing?.name ?: trimmed },
                    kind = if (existing?.kind == ConversationKind.FRIEND.value) ConversationKind.FRIEND.value else ConversationKind.ROOM.value,
                    passwordCipher = cipher,
                    updatedAt = now,
                )
                conversationDao.upsert(entity)
            }
            Result.success(room.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        }
    }

    suspend fun joinRoom(roomId: String, password: String): Result<String> {
        ready()
        if (!isSignedIn()) return Result.failure(IllegalStateException(ApiErrorMessages.SESSION_EXPIRED_MESSAGE))
        if (!ROOM_ID_REGEX.matches(roomId)) return Result.failure(IllegalArgumentException("房号格式不正确"))
        if (password.isEmpty()) return Result.failure(IllegalArgumentException("请填写房间口令"))
        if (password.length > 128) return Result.failure(IllegalArgumentException("口令最多 128 个字符"))
        return try {
            val room = api.joinRoom(roomId, password)
            val now = System.currentTimeMillis()
            val cipher = encryptPassword(password)
            db.withTransaction {
                val friend = friendDao.getById(roomId)
                val existing = conversationDao.getById(roomId)
                val displayName = if (friend != null) {
                    friend.note.ifBlank { friend.name }.ifBlank { room.name }.ifBlank { roomId }
                } else {
                    room.name.ifBlank { existing?.name ?: "私密房间" }
                }
                val kind = if (friend != null) ConversationKind.FRIEND.value else ConversationKind.ROOM.value
                if (friend != null && friend.passwordCipher != cipher) {
                    friendDao.upsert(friend.copy(passwordCipher = cipher))
                }
                val entity = (existing ?: ConversationEntity(
                    roomId = roomId,
                    name = displayName,
                    kind = kind,
                    preview = "",
                    lastMessageAt = 0L,
                    lastMessageId = "",
                    unreadCount = 0,
                    passwordCipher = cipher,
                    pinned = false,
                    muted = false,
                    archived = false,
                    updatedAt = now,
                )).copy(
                    name = displayName,
                    kind = kind,
                    passwordCipher = cipher,
                    updatedAt = now,
                )
                conversationDao.upsert(entity)
            }
            Result.success(room.id.ifBlank { roomId })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        }
    }

    suspend fun myFriendCode(): Result<String> {
        ready()
        if (!isSignedIn()) return Result.failure(IllegalStateException(ApiErrorMessages.SESSION_EXPIRED_MESSAGE))
        // 服务端会按账号/会话复用同一个好友房，反复点击不会重复建房或触发限流。
        val remote = try {
            api.friendCode()
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            if (e.status == 404 || e.status == 405 || e.status == 0) null else return Result.failure(e)
        } catch (e: Throwable) {
            return Result.failure(e)
        }
        if (remote != null) {
            val parsed = try {
                FriendCode.parse(remote.code)
            } catch (_: Exception) {
                return Result.failure(IllegalStateException("好友码解析失败"))
            }
            val nickname = prefs.nickname().trim().ifBlank { parsed.name }
            val roomName = remote.name.ifBlank { "$nickname 的好友房" }
            val cipher = try { encryptPassword(parsed.password) } catch (_: Throwable) { "" }
            val now = System.currentTimeMillis()
            runCatching {
                db.withTransaction {
                    val existing = conversationDao.getById(parsed.roomId)
                    conversationDao.upsert(
                        (existing ?: ConversationEntity(
                            roomId = parsed.roomId,
                            name = roomName,
                            kind = ConversationKind.FRIEND.value,
                            preview = "",
                            lastMessageAt = 0L,
                            lastMessageId = "",
                            unreadCount = 0,
                            passwordCipher = cipher,
                            pinned = false,
                            muted = false,
                            archived = false,
                            updatedAt = now,
                        )).copy(
                            name = roomName,
                            kind = ConversationKind.FRIEND.value,
                            passwordCipher = cipher.ifBlank { existing?.passwordCipher.orEmpty() },
                            updatedAt = now,
                        )
                    )
                }
            }
            runCatching { prefs.setOwnFriend(parsed.roomId, roomName, parsed.password, remote.code) }
            return Result.success(remote.code)
        }
        // 兼容尚未部署新接口的服务端：沿用旧流程（仅在本地没有任何缓存时创建一次）。
        val nickname = prefs.nickname().trim()
        if (nickname.isEmpty()) return Result.failure(IllegalStateException("请先设置昵称"))
        val existing = prefs.ownFriendCode()
        if (!existing.isNullOrBlank()) {
            try { FriendCode.parse(existing); return Result.success(existing) } catch (_: Exception) {}
        }
        val savedRoom = prefs.ownFriendRoomId()
        val savedPassword = prefs.ownFriendPassword().orEmpty()
        if (savedRoom.isNotBlank() && savedPassword.isNotBlank()) {
            val rebuilt = FriendCode.encode(savedRoom, nickname, savedPassword)
            runCatching { prefs.setOwnFriend(savedRoom, "$nickname 的好友房", savedPassword, rebuilt) }
            return Result.success(rebuilt)
        }
        return friendCodeMutex.withLock {
            try {
                val password = randomPassword(16)
                val room = api.createRoom("$nickname 的好友房", password)
                val code = FriendCode.encode(room.id, nickname, password)
                val cipher = encryptPassword(password)
                val now = System.currentTimeMillis()
                db.withTransaction {
                    val conv = conversationDao.getById(room.id)
                    conversationDao.upsert(
                        (conv ?: ConversationEntity(
                            roomId = room.id,
                            name = "$nickname 的好友房",
                            kind = ConversationKind.FRIEND.value,
                            preview = "",
                            lastMessageAt = 0L,
                            lastMessageId = "",
                            unreadCount = 0,
                            passwordCipher = cipher,
                            pinned = false,
                            muted = false,
                            archived = false,
                            updatedAt = now,
                        )).copy(passwordCipher = cipher, updatedAt = now)
                    )
                }
                runCatching { prefs.setOwnFriend(room.id, "$nickname 的好友房", password, code) }
                Result.success(code)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Result.failure(e)
            }
        }
    }

    suspend fun addFriend(rawCode: String): Result<String> {
        ready()
        if (!isSignedIn()) return Result.failure(IllegalStateException(ApiErrorMessages.SESSION_EXPIRED_MESSAGE))
        val parsed = try {
            FriendCode.parse(rawCode)
        } catch (e: IllegalArgumentException) {
            return Result.failure(e)
        }
        return try {
            api.joinRoom(parsed.roomId, parsed.password)
            val now = System.currentTimeMillis()
            val cipher = encryptPassword(parsed.password)
            db.withTransaction {
                val existingFriend = friendDao.getById(parsed.roomId)
                val friend = existingFriend?.copy(
                    name = parsed.name,
                    passwordCipher = cipher,
                ) ?: FriendEntity(
                    roomId = parsed.roomId,
                    name = parsed.name,
                    note = "",
                    addedAt = now,
                    passwordCipher = cipher,
                )
                friendDao.upsert(friend)
                val display = friend.note.ifBlank { friend.name }.ifBlank { parsed.roomId }
                val existingConv = conversationDao.getById(parsed.roomId)
                val conv = (existingConv ?: ConversationEntity(
                    roomId = parsed.roomId,
                    name = display,
                    kind = ConversationKind.FRIEND.value,
                    preview = "",
                    lastMessageAt = 0L,
                    lastMessageId = "",
                    unreadCount = 0,
                    passwordCipher = cipher,
                    pinned = false,
                    muted = false,
                    archived = false,
                    updatedAt = now,
                )).copy(
                    name = display,
                    kind = ConversationKind.FRIEND.value,
                    passwordCipher = cipher,
                    updatedAt = now,
                )
                conversationDao.upsert(conv)
            }
            Result.success(parsed.roomId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        }
    }

    suspend fun setFriendNote(roomId: String, note: String) {
        ready()
        if (roomId.isBlank() || roomId == LOBBY_ID) return
        val now = System.currentTimeMillis()
        db.withTransaction {
            val friend = friendDao.getById(roomId) ?: return@withTransaction
            val updated = if (friend.note != note) friend.copy(note = note) else friend
            if (updated != friend) friendDao.upsert(updated)
            val display = updated.note.ifBlank { updated.name }.ifBlank { roomId }
            val conv = conversationDao.getById(roomId)
            if (conv != null) {
                if (conv.name != display || conv.kind != ConversationKind.FRIEND.value) {
                    conversationDao.upsert(
                        conv.copy(name = display, kind = ConversationKind.FRIEND.value, updatedAt = now)
                    )
                }
            } else {
                conversationDao.upsert(
                    ConversationEntity(
                        roomId = roomId,
                        name = display,
                        kind = ConversationKind.FRIEND.value,
                        preview = "",
                        lastMessageAt = 0L,
                        lastMessageId = "",
                        unreadCount = 0,
                        passwordCipher = updated.passwordCipher,
                        pinned = false,
                        muted = false,
                        archived = false,
                        updatedAt = now,
                    )
                )
            }
        }
    }

    suspend fun removeFriend(roomId: String) {
        ready()
        if (roomId.isBlank() || roomId == LOBBY_ID) return
        if (_activeRoomId.value == roomId) closeRoom(roomId)
        cancelOutboxJobsForRoom(roomId)
        val paths = collectOutboxPaths(roomId)
        db.withTransaction {
            friendDao.delete(roomId)
            conversationDao.delete(roomId)
            messageDao.deleteByRoom(roomId)
            draftDao.delete(roomId)
            readMarkerDao.delete(roomId)
            outboxDao.deleteByRoom(roomId)
        }
        deleteFiles(paths)
        nextCursor.remove(roomId)
        _presence.update { it - roomId }
        _typing.update { it - roomId }
        typingJobs.remove(roomId)?.cancel()
        _syncStates.update { it - roomId }
    }

    suspend fun submitRoomPassword(roomId: String, password: String): Result<Unit> {
        ready()
        if (!isSignedIn()) return Result.failure(IllegalStateException(ApiErrorMessages.SESSION_EXPIRED_MESSAGE))
        if (password.isEmpty()) return Result.failure(IllegalArgumentException("请填写房间口令"))
        if (password.length > 128) return Result.failure(IllegalArgumentException("口令最多 128 个字符"))
        return try {
            val room = api.joinRoom(roomId, password)
            val now = System.currentTimeMillis()
            val cipher = encryptPassword(password)
            db.withTransaction {
                val friend = friendDao.getById(roomId)
                if (friend != null) friendDao.upsert(friend.copy(passwordCipher = cipher))
                val existing = conversationDao.getById(roomId)
                val displayName = if (friend != null) {
                    friend.note.ifBlank { friend.name }.ifBlank { room.name }.ifBlank { roomId }
                } else {
                    room.name.ifBlank { existing?.name ?: "私密房间" }
                }
                val kind = if (friend != null) ConversationKind.FRIEND.value else ConversationKind.ROOM.value
                val entity = (existing ?: ConversationEntity(
                    roomId = roomId,
                    name = displayName,
                    kind = kind,
                    preview = "",
                    lastMessageAt = 0L,
                    lastMessageId = "",
                    unreadCount = 0,
                    passwordCipher = cipher,
                    pinned = false,
                    muted = false,
                    archived = false,
                    updatedAt = now,
                )).copy(
                    name = displayName,
                    kind = kind,
                    passwordCipher = cipher,
                    updatedAt = now,
                )
                conversationDao.upsert(entity)
            }
            if (_activeRoomId.value == roomId) {
                machine.reconnect(roomId)
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        }
    }

    suspend fun updateSessionId(id: String?) {
        applySessionId(id)
    }

    /** 当前活动房间的单调 openGeneration（跨房间隔离用；关闭/切换/登录态变化递增）。 */
    fun currentOpenGeneration(): Long = activeOpenGeneration

    // ---------------------------------------------------------------- Auth / 401 / 403

    private suspend fun handleSessionExpired(notifyMachine: Boolean) {
        if (!expiredFlag.compareAndSet(false, true)) return
        val sid = _sessionId.value ?: prefs.identity().ifBlank { null }
        if (sid != null) {
            try {
                outboxDao.failActiveForSession(sid, "会话已过期，请重新发送")
            } catch (_: Exception) {
                // 数据库不可用时忽略，后续仍会阻止旧身份发送。
            }
        }
        cancelAllOutboxJobs()
        openGenerationCounter.incrementAndGet()
        activeOpenGeneration = 0L
        _activeRoomId.value = null
        if (notifyMachine) {
            try {
                machine.stop(null, ConnectionState.AuthExpired)
            } catch (_: Exception) {
                // 忽略状态机停止异常。
            }
        }
        try {
            onSessionExpired()
        } catch (_: Exception) {
            // 回调失败不阻断本地清理。
        }
    }

    private suspend fun applySessionId(id: String?) {
        val normalized = id?.takeIf { it.isNotBlank() }
        val old = _sessionId.value
        if (old == normalized) return
        _sessionId.value = normalized
        if (normalized != null) expiredFlag.set(false)
        if (!old.isNullOrBlank() && old != normalized) {
            cancelAllOutboxJobs()
            openGenerationCounter.incrementAndGet()
            activeOpenGeneration = 0L
            try {
                outboxDao.failActiveForSession(old, "会话已过期，请重新发送")
            } catch (_: Exception) {
                // 忽略。
            }
            if (_activeRoomId.value != null) {
                try {
                    machine.stop(null, ConnectionState.AuthExpired)
                } catch (_: Exception) {
                    // 忽略。
                }
                _activeRoomId.value = null
            }
        }
    }

    private suspend fun handleSocketAuthFailure(
        roomId: String,
        generation: Long,
        httpStatus: Int?,
        closeCode: Int?,
    ): SocketAuthOutcome {
        if (!isCurrentConnection(roomId, generation)) return SocketAuthOutcome.Terminal("连接已切换")
        if (httpStatus == 401) {
            handleSessionExpired(notifyMachine = false)
            return SocketAuthOutcome.SessionExpired
        }
        if (closeCode == 4003) {
            val session = try {
                api.getSession()
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiException) {
                if (e.isSessionExpired) {
                    handleSessionExpired(notifyMachine = false)
                    return SocketAuthOutcome.SessionExpired
                }
                if (e.retryable) return SocketAuthOutcome.RetryLater(e.retryAfterMs)
                return SocketAuthOutcome.RetryLater(null)
            } catch (_: Throwable) {
                return SocketAuthOutcome.RetryLater(null)
            }
            if (session == null) {
                handleSessionExpired(notifyMachine = false)
                return SocketAuthOutcome.SessionExpired
            }
            return rejoinForSocket(roomId)
        }
        if (httpStatus == 403) return rejoinForSocket(roomId)
        if (httpStatus == 404) return SocketAuthOutcome.Terminal(ApiErrorMessages.ROOM_NOT_FOUND_MESSAGE)
        if (httpStatus == 429) return SocketAuthOutcome.RetryLater(null)
        return SocketAuthOutcome.RetryLater(null)
    }

    private suspend fun rejoinForSocket(roomId: String): SocketAuthOutcome {
        val password = savedPassword(roomId)
        if (password.isBlank()) {
            return SocketAuthOutcome.AccessDenied(roomId, ApiErrorMessages.ROOM_AUTH_EXPIRED_MESSAGE)
        }
        return when (rejoinRoom(roomId)) {
            RejoinResult.Success -> SocketAuthOutcome.Retry
            RejoinResult.Forbidden -> SocketAuthOutcome.AccessDenied(roomId, ApiErrorMessages.ROOM_AUTH_EXPIRED_MESSAGE)
            RejoinResult.NotFound -> SocketAuthOutcome.Terminal(ApiErrorMessages.ROOM_NOT_FOUND_MESSAGE)
            RejoinResult.Unauthorized -> {
                handleSessionExpired(notifyMachine = false)
                SocketAuthOutcome.SessionExpired
            }
            RejoinResult.Network -> SocketAuthOutcome.RetryLater(null)
        }
    }

    private sealed interface RejoinResult {
        data object Success : RejoinResult
        data object Forbidden : RejoinResult
        data object NotFound : RejoinResult
        data object Unauthorized : RejoinResult
        data object Network : RejoinResult
    }

    private suspend fun rejoinRoom(roomId: String): RejoinResult {
        val password = savedPassword(roomId)
        if (password.isBlank()) return RejoinResult.Forbidden
        while (true) {
            val existing = rejoinJobs[roomId]
            if (existing != null) return existing.await()
            val deferred = CompletableDeferred<RejoinResult>()
            if (rejoinJobs.putIfAbsent(roomId, deferred) == null) {
                var result: RejoinResult = RejoinResult.Network
                try {
                    result = try {
                        val room = api.joinRoom(roomId, password)
                        val conv = conversationDao.getById(roomId)
                        if (conv != null && room.name.isNotBlank() && conv.kind == ConversationKind.ROOM.value) {
                            conversationDao.upsert(
                                conv.copy(name = room.name, updatedAt = System.currentTimeMillis())
                            )
                        }
                        RejoinResult.Success
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: ApiException) {
                        when {
                            e.isSessionExpired -> RejoinResult.Unauthorized
                            e.status == 403 -> RejoinResult.Forbidden
                            e.status == 404 -> RejoinResult.NotFound
                            else -> RejoinResult.Network
                        }
                    } catch (_: Throwable) {
                        RejoinResult.Network
                    }
                    deferred.complete(result)
                    return result
                } catch (e: CancellationException) {
                    deferred.complete(RejoinResult.Network)
                    throw e
                } finally {
                    rejoinJobs.remove(roomId, deferred)
                }
            }
        }
    }

    private suspend fun <T> withRoomAuth(roomId: String, block: suspend () -> T): T {
        try {
            return block()
        } catch (e: ApiException) {
            if (!e.isRoomAuthExpired) throw e
            return when (rejoinRoom(roomId)) {
                RejoinResult.Success -> {
                    try {
                        block()
                    } catch (e2: ApiException) {
                        if (e2.isRoomAuthExpired) {
                            markAccessDenied(roomId)
                            throw RoomAccessDeniedException(roomId, ApiErrorMessages.ROOM_AUTH_EXPIRED_MESSAGE)
                        }
                        throw e2
                    }
                }
                RejoinResult.Forbidden -> {
                    markAccessDenied(roomId)
                    throw RoomAccessDeniedException(roomId, ApiErrorMessages.ROOM_AUTH_EXPIRED_MESSAGE)
                }
                RejoinResult.NotFound -> throw ApiException(404, ApiErrorMessages.ROOM_NOT_FOUND_MESSAGE, ApiErrorKind.NOT_FOUND)
                RejoinResult.Unauthorized -> {
                    handleSessionExpired(notifyMachine = true)
                    throw ApiException(401, ApiErrorMessages.SESSION_EXPIRED_MESSAGE, ApiErrorKind.UNAUTHORIZED)
                }
                RejoinResult.Network -> throw ApiException(0, ApiErrorMessages.NETWORK_MESSAGE, ApiErrorKind.NETWORK)
            }
        }
    }

    private suspend fun markAccessDenied(roomId: String) {
        try {
            machine.stop(roomId, ConnectionState.AccessDenied(roomId, ApiErrorMessages.ROOM_AUTH_EXPIRED_MESSAGE))
        } catch (_: Exception) {
            // 忽略。
        }
    }

    // ---------------------------------------------------------------- Helpers

    private suspend fun ready() {
        storageGate?.awaitReady()
        syncSessionFromPrefs()
    }

    private fun syncSessionFromPrefs() {
        if (authState != null) return
        val id = prefs.identity().ifBlank { null }
        if (id != _sessionId.value) {
            _sessionId.value = id
            if (id != null) expiredFlag.set(false)
        }
    }

    private fun initialSessionId(): String? {
        val state = authState?.value
        if (state != null) return (state as? AuthState.SignedIn)?.profile?.id
        return prefs.identity().ifBlank { null }
    }

    private fun isSignedIn(): Boolean {
        val state = authState?.value
        if (state != null) return state is AuthState.SignedIn
        return prefs.identity().isNotBlank()
    }

    private fun currentSessionId(): String? {
        val state = authState?.value
        if (state != null) return (state as? AuthState.SignedIn)?.profile?.id
        return _sessionId.value?.takeIf { it.isNotBlank() } ?: prefs.identity().ifBlank { null }
    }

    private fun isCurrentConnection(roomId: String, generation: Long): Boolean =
        _activeRoomId.value == roomId && machine.currentGeneration() == generation

    /**
     * Outbox worker 的写入守卫：roomId + 单调 openGeneration。
     * 未打开任何房间（activeRoomId == null）时允许立即尝试（例如冷启动/测试直接发送）；
     * 一旦切换到其它房间或关闭重开（openGeneration 变化）即丢弃旧结果。
     */
    private fun isOutboxCurrent(roomId: String, openGen: Long): Boolean =
        activeOpenGeneration == openGen &&
            (_activeRoomId.value == roomId || _activeRoomId.value == null)

    private fun stillCurrent(roomId: String, generation: Long?, openGen: Long?): Boolean = when {
        generation != null -> _activeRoomId.value == roomId && machine.currentGeneration() == generation
        openGen != null -> _activeRoomId.value == roomId && activeOpenGeneration == openGen
        else -> true
    }

    private fun updateSync(roomId: String, transform: (SyncState) -> SyncState) {
        _syncStates.update { map ->
            val current = map[roomId] ?: SyncState(hasMore = nextCursor.containsKey(roomId))
            map + (roomId to transform(current))
        }
    }

    private suspend fun ensureConversationRow(roomId: String) {
        if (conversationDao.getById(roomId) != null) return
        val friend = friendDao.getById(roomId)
        if (friend != null) {
            val now = System.currentTimeMillis()
            val display = friend.note.ifBlank { friend.name }.ifBlank { roomId }
            conversationDao.upsert(
                ConversationEntity(
                    roomId = roomId,
                    name = display,
                    kind = ConversationKind.FRIEND.value,
                    preview = "",
                    lastMessageAt = 0L,
                    lastMessageId = "",
                    unreadCount = 0,
                    passwordCipher = friend.passwordCipher,
                    pinned = false,
                    muted = false,
                    archived = false,
                    updatedAt = now,
                )
            )
        } else {
            conversationDao.upsert(defaultConversationEntity(roomId))
        }
    }

    private suspend fun ensureConversationRowInTx(roomId: String) {
        if (conversationDao.getById(roomId) != null) return
        val friend = friendDao.getById(roomId)
        if (friend != null) {
            val now = System.currentTimeMillis()
            conversationDao.upsert(
                ConversationEntity(
                    roomId = roomId,
                    name = friend.note.ifBlank { friend.name }.ifBlank { roomId },
                    kind = ConversationKind.FRIEND.value,
                    preview = "",
                    lastMessageAt = 0L,
                    lastMessageId = "",
                    unreadCount = 0,
                    passwordCipher = friend.passwordCipher,
                    pinned = false,
                    muted = false,
                    archived = false,
                    updatedAt = now,
                )
            )
        } else {
            conversationDao.upsert(defaultConversationEntity(roomId))
        }
    }

    private fun defaultConversationEntity(roomId: String): ConversationEntity {
        val now = System.currentTimeMillis()
        return if (roomId == LOBBY_ID) {
            ConversationEntity(
                roomId = LOBBY_ID,
                name = "公共大厅",
                kind = ConversationKind.LOBBY.value,
                preview = "公开大厅 · 所有在线的人",
                lastMessageAt = 0L,
                lastMessageId = "",
                unreadCount = 0,
                passwordCipher = "",
                pinned = false,
                muted = false,
                archived = false,
                updatedAt = now,
            )
        } else {
            ConversationEntity(
                roomId = roomId,
                name = roomId,
                kind = ConversationKind.ROOM.value,
                preview = "",
                lastMessageAt = 0L,
                lastMessageId = "",
                unreadCount = 0,
                passwordCipher = "",
                pinned = false,
                muted = false,
                archived = false,
                updatedAt = now,
            )
        }
    }

    private suspend fun savedPassword(roomId: String): String {
        val conv = conversationDao.getById(roomId) ?: return ""
        return decryptPassword(conv.passwordCipher)
    }

    private fun decryptPassword(cipherText: String): String {
        if (cipherText.isBlank()) return ""
        if (cipherText.startsWith(FALLBACK_PREFIX)) {
            return try {
                String(java.util.Base64.getUrlDecoder().decode(cipherText.removePrefix(FALLBACK_PREFIX)), Charsets.UTF_8)
            } catch (_: Exception) {
                ""
            }
        }
        return try {
            prefs.cipher.decrypt(cipherText) ?: ""
        } catch (_: Exception) {
            ""
        }
    }

    private fun encryptPassword(plain: String): String {
        if (plain.isEmpty()) return ""
        val encrypted = try {
            prefs.cipher.encrypt(plain)
        } catch (_: Throwable) {
            ""
        }
        if (encrypted.isNotBlank()) return encrypted
        // Keystore 在个别设备/恢复后不可用时的本地兜底，避免创建房间/好友码半途失败。
        return FALLBACK_PREFIX + java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString(plain.toByteArray(Charsets.UTF_8))
    }

    private class StaleOperationException : Exception()

    private fun requireGuard(guard: (() -> Boolean)?) {
        if (guard != null && !guard()) throw StaleOperationException()
    }

    private fun cancelAllOutboxJobs() {
        outboxJobs.values.forEach { it.cancel() }
        outboxJobs.clear()
    }

    private fun cancelOutboxJobsForRoom(roomId: String) {
        val prefix = "$roomId:"
        val keys = outboxJobs.keys.filter { it.startsWith(prefix) }
        for (key in keys) outboxJobs.remove(key)?.cancel()
    }

    private suspend fun collectOutboxPaths(roomId: String): List<String> =
        try {
            outboxDao.getByRoom(roomId).mapNotNull { it.localPath.takeIf { p -> p.isNotBlank() } }
        } catch (_: Exception) {
            emptyList()
        }

    private fun deleteFiles(paths: List<String>) {
        for (path in paths) runCatching { File(path).delete() }
    }

    private fun randomPassword(length: Int): String {
        val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
        val sb = StringBuilder(length)
        repeat(length) { sb.append(chars[secureRandom.nextInt(chars.length)]) }
        return sb.toString()
    }

    private fun compareKey(aCreated: Long, aId: String, bCreated: Long, bId: String): Int =
        if (aCreated != bCreated) aCreated.compareTo(bCreated) else aId.compareTo(bId)

    private fun ConversationEntity.toDomain(): Conversation = Conversation(
        roomId = roomId,
        name = name,
        kind = ConversationKind.from(kind),
        preview = preview,
        lastMessageAt = lastMessageAt,
        lastMessageId = lastMessageId,
        unreadCount = unreadCount.coerceIn(0, 9999),
        password = decryptPassword(passwordCipher),
        pinned = pinned,
        muted = muted,
        archived = archived,
        updatedAt = updatedAt,
    )

    private fun MessageEntity.toDomain(sid: String?): ChatMessage = ChatMessage(
        id = id,
        clientId = clientId,
        roomId = roomId,
        nickname = nickname,
        authorId = authorId,
        kind = kind,
        text = text,
        mine = sid != null && authorId == sid,
        createdAt = createdAt,
        deleted = deleted,
        filename = filename,
        mime = mime,
        size = size,
        duration = duration,
        delivery = DeliveryState.SYNCED,
        localError = null,
    )

    private fun OutboxEntity.toDomain(sid: String?): ChatMessage = ChatMessage(
        id = "",
        clientId = clientId,
        roomId = roomId,
        nickname = "",
        authorId = sessionId,
        kind = kind,
        text = text,
        mine = sessionId == sid,
        createdAt = createdAt,
        deleted = false,
        filename = filename,
        mime = mime,
        size = size,
        duration = duration,
        delivery = when (state) {
            OutboxEntity.STATE_UPLOADING -> DeliveryState.UPLOADING
            OutboxEntity.STATE_SENDING -> DeliveryState.SENDING
            OutboxEntity.STATE_FAILED -> DeliveryState.FAILED
            else -> DeliveryState.PENDING
        },
        localError = lastError.takeIf { it.isNotBlank() },
    )

    private fun ApiMessage.toEntity(roomId: String): MessageEntity {
        val deleted = deleted
        return MessageEntity(
            roomId = roomId,
            id = id,
            clientId = clientId,
            nickname = nickname,
            authorId = authorId,
            kind = kind,
            text = if (deleted) "" else text,
            createdAt = created,
            deleted = deleted,
            filename = if (deleted) "" else filename,
            mime = if (deleted) "" else mime,
            size = if (deleted) 0L else size,
            duration = if (deleted) 0.0 else duration,
        )
    }

    companion object {
        private const val LOBBY_ID = "lobby"
        private val ROOM_ID_REGEX = Regex("[A-Za-z0-9-]{1,80}")
    }
}
