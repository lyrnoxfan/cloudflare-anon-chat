package com.lyrnox.qingliao.feature.chat

import java.util.UUID
import kotlin.math.min

/**
 * 聊天运行时纯函数与常量（无 Android 依赖，JVM 单测可直接覆盖）。
 * 规则来源：docs/2.0/ARCHITECTURE.md §4.4–§4.6、§5.3–§5.4。
 */
object ChatRuntimeRules {
    const val MAX_TEXT_LENGTH = 4000
    const val MAX_SEARCH_LENGTH = 80
    const val MAX_UNREAD = 9999

    const val DRAFT_DEBOUNCE_MS = 300L
    const val TYPING_TTL_MS = 3000L
    const val TYPING_THROTTLE_MS = 1500L
    const val BACKGROUND_GRACE_MS = 30_000L
    const val HEARTBEAT_INTERVAL_MS = 25_000L
    const val HEARTBEAT_TIMEOUT_MS = 60_000L
    /** 授权恢复（rejoin）成功后稳定保持 ready 30 秒才重置计数。 */
    const val READY_STABLE_RESET_MS = 30_000L
    /** 连续自动 rejoin 上限（60 秒窗口内）。 */
    const val MAX_AUTO_REJOIN = 3
    const val REJOIN_WINDOW_MS = 60_000L
    /** 重连补偿上限：20 页 / 1000 条。 */
    const val MAX_RESYNC_PAGES = 20
    const val MAX_RESYNC_MESSAGES = 1000
    const val ERROR_REJOIN_LIMIT = "房间授权无法恢复，请重新输入口令"

    /** 退避基础序列：1s, 2s, 4s, 8s, 15s…（每次叠加 0–20% 抖动，上限 18s）。 */
    val BACKOFF_BASE_MS = longArrayOf(1_000L, 2_000L, 4_000L, 8_000L, 15_000L)
    const val BACKOFF_CAP_MS = 18_000L

    /** 文本自动重试次数（网络/超时/5xx/429）。 */
    const val AUTO_RETRY_LIMIT = 3
    /** 自动重试退避：1s, 2s, 4s（加抖动）。 */
    val AUTO_RETRY_BASE_MS = longArrayOf(1_000L, 2_000L, 4_000L)
    const val AUTO_RETRY_CAP_MS = 6_000L

    const val ERROR_NETWORK = "网络不可用，请检查连接后重试"
    const val ERROR_SESSION_EXPIRED = "会话已过期，请重新输入昵称"
    const val ERROR_OUTBOX_SESSION_EXPIRED = "会话已过期，请重新发送"
    const val ERROR_ROOM_PASSWORD = "房间口令已失效，请重新输入口令"
    const val ERROR_WRONG_PASSWORD = "口令不正确，请重新输入"
    const val ERROR_NOT_FOUND = "房间不存在或已删除"
    const val ERROR_CONFLICT = "消息状态已变化，已重新同步"
    const val ERROR_UPLOAD_EXPIRED = "上传已过期，请重新选择文件"
    const val ERROR_TOO_LARGE = "文件超过大小限制（图片/语音 10 MB、视频 100 MB、文件 50 MB）"
    const val ERROR_UNSUPPORTED = "不支持的文件类型"
    const val ERROR_RATE_LIMITED = "操作过于频繁，请稍后再试"
    const val ERROR_SERVER = "服务暂时不可用，请稍后重试"
    const val ERROR_PARSE = "数据解析失败，请重试"
    const val ERROR_DELETE_NOT_MINE = "只能删除自己发送的消息"
    const val ERROR_BAD_REQUEST = "请求参数有误，请检查后重试"
    const val ERROR_GENERIC = "操作失败，请稍后重试"
    const val ERROR_EMPTY_TEXT = "请输入消息内容"
    const val ERROR_TEXT_TOO_LONG = "消息最多 4000 个字符"
    const val ERROR_EMPTY_SEARCH = "请输入搜索关键词"
    const val ERROR_SEARCH_TOO_LONG = "搜索关键词最多 80 个字符"
    const val ERROR_NOT_IN_LOADED = "该消息不在已加载范围内"

    /** 规范化发送文本：trim 后校验 1–4000。返回错误文案；合法返回 null。 */
    fun validateOutgoingText(raw: String): String? {
        val text = raw.trim()
        if (text.isEmpty()) return ERROR_EMPTY_TEXT
        if (text.length > MAX_TEXT_LENGTH) return ERROR_TEXT_TOO_LONG
        return null
    }

    /** 发送前规范化（trim）。 */
    fun normalizeOutgoingText(raw: String): String = raw.trim()

    /** 搜索词校验：trim 后 1–80。返回错误文案；合法返回 null。 */
    fun validateSearchQuery(raw: String): String? {
        val q = raw.trim()
        if (q.isEmpty()) return ERROR_EMPTY_SEARCH
        if (q.length > MAX_SEARCH_LENGTH) return ERROR_SEARCH_TOO_LONG
        return null
    }

    fun newClientId(): String = UUID.randomUUID().toString()

    /**
     * 合并消息：按服务端 id 去重（deleted 单调 true），按 clientId 对账 Outbox（确认消息替换乐观气泡）。
     * 排序：已确认消息 (createdAt ASC, id ASC)；仅 Outbox 的乐观消息排在其后 (createdAt ASC, clientId ASC)。
     */
    fun mergeMessages(
        existing: List<ChatMessageItem>,
        incoming: List<ChatMessageItem>,
        sessionId: String? = null,
    ): List<ChatMessageItem> {
        val confirmed = LinkedHashMap<String, ChatMessageItem>()
        val confirmedByClientId = HashMap<String, String>()
        val outbox = LinkedHashMap<String, ChatMessageItem>()

        fun put(message: ChatMessageItem, incomingItem: Boolean) {
            val m = normalizeMessage(message, sessionId)
            if (m.id.isNotBlank()) {
                // 同一 clientId 的已确认消息只保留一条（服务端 id 为主键，但重复回执/重试不得产生第二条）
                if (m.clientId.isNotBlank()) {
                    val existingId = confirmedByClientId[m.clientId]
                    if (existingId != null && existingId != m.id) {
                        val existing = confirmed.remove(existingId)
                        if (existing != null) {
                            val merged = mergeConfirmed(existing, m)
                            confirmed[m.id] = merged
                            confirmedByClientId[m.clientId] = m.id
                            outbox.remove(m.clientId)
                            return
                        }
                    }
                    confirmedByClientId[m.clientId] = m.id
                    outbox.remove(m.clientId)
                }
                val prev = confirmed[m.id]
                confirmed[m.id] = if (prev == null) m else mergeConfirmed(prev, m)
            } else if (m.clientId.isNotBlank()) {
                // 已确认消息已存在同 clientId 时，不再保留幽灵乐观气泡
                if (confirmedByClientId.containsKey(m.clientId)) return
                val prev = outbox[m.clientId]
                if (prev == null || incomingItem) outbox[m.clientId] = m
            }
        }

        existing.forEach { put(it, false) }
        incoming.forEach { put(it, true) }

        val confirmedSorted = confirmed.values.sortedWith(
            compareBy<ChatMessageItem> { it.createdAt }.thenBy { it.id }
        )
        val outboxSorted = outbox.values.sortedWith(
            compareBy<ChatMessageItem> { it.createdAt }.thenBy { it.clientId }
        )
        return confirmedSorted + outboxSorted
    }

    /**
     * 单条合并：deleted 单调；删除后清空正文/媒体展示字段；
     * 空字段（空串 / 0 / 0.0）不覆盖已有非空值，避免重复帧/局部回包把正文或媒体元数据抹掉。
     */
    fun mergeConfirmed(prev: ChatMessageItem, next: ChatMessageItem): ChatMessageItem {
        val deleted = prev.deleted || next.deleted
        val merged = next.copy(
            id = next.id.ifBlank { prev.id },
            clientId = next.clientId.ifBlank { prev.clientId },
            roomId = next.roomId.ifBlank { prev.roomId },
            nickname = next.nickname.ifBlank { prev.nickname },
            authorId = next.authorId.ifBlank { prev.authorId },
            kind = next.kind.ifBlank { prev.kind },
            text = next.text.ifBlank { prev.text },
            mine = if (next.authorId.isNotBlank()) next.mine else prev.mine,
            createdAt = if (next.createdAt > 0L) next.createdAt else prev.createdAt,
            filename = next.filename.ifBlank { prev.filename },
            mime = next.mime.ifBlank { prev.mime },
            size = if (next.size > 0L) next.size else prev.size,
            duration = if (next.duration > 0.0) next.duration else prev.duration,
            delivery = next.delivery,
            localError = if (next.id.isNotBlank()) next.localError else (next.localError ?: prev.localError),
            deleted = deleted,
        )
        return if (deleted) {
            merged.copy(text = "", filename = "", mime = "")
        } else {
            merged
        }
    }

    /** 规范化单条消息：未知 kind 回落 text；deleted 清空展示；mine 由 authorId 计算。 */
    fun normalizeMessage(message: ChatMessageItem, sessionId: String?): ChatMessageItem {
        val knownKinds = setOf("text", "system", "image", "audio", "video", "file")
        val kind = if (message.kind in knownKinds) message.kind else "text"
        val mine = when {
            message.id.isBlank() -> message.mine
            message.authorId.isNotBlank() && !sessionId.isNullOrBlank() -> message.authorId == sessionId
            else -> message.mine
        }
        val deleted = message.deleted
        val normalized = message.copy(
            kind = kind,
            mine = mine,
            deleted = deleted,
            text = if (deleted) "" else message.text,
            filename = if (deleted) "" else message.filename,
            mime = if (deleted) "" else message.mime,
            uploadProgress = if (message.id.isNotBlank()) null else message.uploadProgress,
        )
        return normalized
    }

    /** 本地标记删除（保留占位，清空展示字段）。 */
    fun markDeleted(messages: List<ChatMessageItem>, messageId: String): List<ChatMessageItem> {
        if (messageId.isBlank()) return messages
        var changed = false
        val out = messages.map { m ->
            if (m.id == messageId && !m.deleted) {
                changed = true
                m.copy(deleted = true, text = "", filename = "", mime = "")
            } else {
                m
            }
        }
        return if (changed) out else messages
    }

    /** 更新指定 clientId 的乐观消息（状态/错误/进度）；不改已确认消息。 */
    fun updateOutbox(
        messages: List<ChatMessageItem>,
        clientId: String,
        transform: (ChatMessageItem) -> ChatMessageItem,
    ): List<ChatMessageItem> {
        if (clientId.isBlank()) return messages
        var changed = false
        val out = messages.map { m ->
            if (m.id.isBlank() && m.clientId == clientId) {
                changed = true
                transform(m)
            } else {
                m
            }
        }
        return if (changed) out else messages
    }

    /** 移除指定 clientId 的乐观消息（取消发送 / 已被确认消息替换后）。 */
    fun removeOutbox(messages: List<ChatMessageItem>, clientId: String): List<ChatMessageItem> {
        if (clientId.isBlank()) return messages
        return messages.filterNot { it.id.isBlank() && it.clientId == clientId }
    }

    /** 计算未读分隔线起点：返回已确认消息中未读第一条的 id；无未读/越界返回 null。 */
    fun unreadAnchorId(messages: List<ChatMessageItem>, unreadCount: Int): String? {
        if (unreadCount <= 0) return null
        val confirmed = messages.filter { it.id.isNotBlank() }
        if (confirmed.isEmpty()) return null
        val index = (confirmed.size - unreadCount.coerceAtMost(MAX_UNREAD)).coerceIn(0, confirmed.size - 1)
        return confirmed[index].id
    }

    /** 退避延迟：基础序列 [1s,2s,4s,8s,15s…] × (1 + jitter 0–20%)，上限 18s。 */
    fun backoffDelayMs(attempt: Int, jitterFraction: Double): Long {
        val idx = (attempt.coerceAtLeast(1) - 1).coerceAtMost(BACKOFF_BASE_MS.size - 1)
        val base = BACKOFF_BASE_MS[idx]
        val jitter = jitterFraction.coerceIn(0.0, 0.2)
        return min((base * (1.0 + jitter)).toLong(), BACKOFF_CAP_MS)
    }

    /** 发送自动重试退避：1s, 2s, 4s（加 0–20% 抖动），上限 6s。 */
    fun autoRetryDelayMs(attempt: Int, jitterFraction: Double): Long {
        val idx = (attempt.coerceAtLeast(1) - 1).coerceAtMost(AUTO_RETRY_BASE_MS.size - 1)
        val base = AUTO_RETRY_BASE_MS[idx]
        val jitter = jitterFraction.coerceIn(0.0, 0.2)
        return min((base * (1.0 + jitter)).toLong(), AUTO_RETRY_CAP_MS)
    }

    /**
     * 成员列表去重（presence 帧使用）：以最新帧的列表为准整体替换，不保留已离线成员。
     * 同 id 保留最后一次出现的昵称（非空优先）。
     */
    fun dedupeMembers(members: List<ChatMember>): List<ChatMember> {
        val map = LinkedHashMap<String, ChatMember>()
        members.forEach { m ->
            if (m.id.isBlank() && m.nickname.isBlank()) return@forEach
            val key = m.id.ifBlank { "name:${m.nickname}" }
            val prev = map[key]
            map[key] = if (prev == null) m else prev.copy(nickname = m.nickname.ifBlank { prev.nickname })
        }
        return map.values.toList()
    }

    /** 成员去重：按 id 合并（保留首次顺序，昵称取非空最新值）。 */
    fun mergeMembers(existing: List<ChatMember>, incoming: List<ChatMember>): List<ChatMember> {
        val map = LinkedHashMap<String, ChatMember>()
        (existing + incoming).forEach { m ->
            val key = m.id.ifBlank { "name:${m.nickname}" }
            if (m.id.isBlank() && m.nickname.isBlank()) return@forEach
            val prev = map[key]
            map[key] = if (prev == null) m else prev.copy(nickname = m.nickname.ifBlank { prev.nickname })
        }
        return map.values.toList()
    }

    /** 过滤已过期的输入中用户（3 秒自动消失），按 id 去重。 */
    fun activeTypingUsers(users: List<ChatTypingUser>, now: Long): List<ChatTypingUser> {
        val seen = HashSet<String>()
        return users.filter { it.expiresAt > now && seen.add(it.id) }
    }

    /** “昵称 正在输入…”。 */
    fun typingText(users: List<ChatTypingUser>, now: Long): String? {
        val active = activeTypingUsers(users, now)
        if (active.isEmpty()) return null
        val names = active.map { it.nickname.ifBlank { "有人" } }.distinct()
        return when {
            names.size == 1 -> "${names[0]} 正在输入…"
            names.size <= 3 -> "${names.joinToString("、")} 正在输入…"
            else -> "${names.size} 人正在输入…"
        }
    }

    /** 错误映射（禁止暴露异常 toString/HTTP 裸值/URL/cookie/口令）。 */
    fun mapError(error: Throwable): String {
        val e = error as? ChatBackendException
        if (e != null) {
            return when {
                e.authExpired || e.status == 401 -> ERROR_SESSION_EXPIRED
                e.status == 404 -> ERROR_NOT_FOUND
                e.status == 403 && e.authRequired -> ERROR_ROOM_PASSWORD
                e.status == 403 -> {
                    val raw = e.message
                    if (raw.contains("删除") || raw.contains("本人") || raw.contains("自己")) {
                        ERROR_DELETE_NOT_MINE
                    } else if (raw.contains("口令") || raw.contains("密码")) {
                        ERROR_ROOM_PASSWORD
                    } else {
                        ERROR_GENERIC
                    }
                }
                e.status == 409 -> ERROR_CONFLICT
                e.status == 410 -> ERROR_UPLOAD_EXPIRED
                e.status == 413 -> ERROR_TOO_LARGE
                e.status == 415 -> ERROR_UNSUPPORTED
                e.status == 429 -> ERROR_RATE_LIMITED
                e.status >= 500 -> ERROR_SERVER
                e.status == 400 -> ERROR_BAD_REQUEST
                e.status == 408 || e.status == 0 -> ERROR_NETWORK
                else -> ERROR_GENERIC
            }
        }
        return ERROR_NETWORK
    }

    /** 根据错误生成终态/连接状态；返回 null 表示可走普通重试路径。 */
    fun connectionForError(error: Throwable, roomId: String): ChatConnectionState? {
        val e = error as? ChatBackendException ?: return null
        return when {
            e.authExpired || e.status == 401 -> ChatConnectionState.AuthExpired
            e.status == 404 -> ChatConnectionState.NotFound(ERROR_NOT_FOUND)
            e.status == 403 && e.authRequired -> ChatConnectionState.AccessDenied(roomId, ERROR_ROOM_PASSWORD)
            else -> null
        }
    }

    /** 搜索词命中已加载消息时返回其 id；否则 null。 */
    fun findLoadedMessageId(messages: List<ChatMessageItem>, messageId: String): String? =
        messages.firstOrNull { it.id == messageId }?.id
}
