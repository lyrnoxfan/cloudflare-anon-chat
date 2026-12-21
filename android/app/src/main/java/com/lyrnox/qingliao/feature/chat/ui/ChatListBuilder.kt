package com.lyrnox.qingliao.feature.chat.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.graphics.Color
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** 气泡在消息组中的位置，用于圆角与间距。 */
enum class BubblePosition { SINGLE, FIRST, MIDDLE, LAST }

/** 消息列表中可渲染的条目（按时间升序）。 */
sealed interface ChatListEntry {
    val key: String

    data class Date(
        val epochMs: Long,
        val epochDay: Long,
        val label: String,
    ) : ChatListEntry {
        override val key: String get() = "date:$epochDay"
    }

    data class Unread(val count: Int) : ChatListEntry {
        override val key: String get() = "unread"
    }

    data class Message(
        val message: ChatUiMessage,
        val position: BubblePosition,
        val showAuthor: Boolean,
        val showAvatar: Boolean,
    ) : ChatListEntry {
        override val key: String get() = "msg:${message.stableKey}"
    }
}

/** 同一发送者的消息在此间隔内归为一组（Telegram 风格）。 */
const val CHAT_GROUP_WINDOW_MS: Long = 5 * 60 * 1000L

/**
 * 把消息列表整理成带日期分隔、未读分隔与分组信息的条目。
 *
 * - 日期分隔：按本地时区自然日切换，标签为“今天 / 昨天 / M月d日 / yyyy年M月d日”。
 * - 未读分隔：插在 [unreadDividerMessageId] 对应消息之前（仅当该消息不是第一条）。
 * - 分组：同一作者、同一自然日、间隔 ≤ 5 分钟且非系统/已删除消息归为一组；
 *   组内首条显示作者名（仅对方），组内末条显示头像（仅对方）。
 */
fun buildChatListEntries(
    messages: List<ChatUiMessage>,
    unreadDividerMessageId: String? = null,
    unreadDividerCount: Int = 0,
    zone: ZoneId = ZoneId.systemDefault(),
    nowMs: Long = System.currentTimeMillis(),
): List<ChatListEntry> {
    if (messages.isEmpty()) return emptyList()
    val dates = messages.map { localDate(it.createdAt, zone) }
    val groupable = messages.map { it.kind != "system" && !it.deleted }

    fun authorKey(m: ChatUiMessage): String =
        if (m.mine) "me" else "u:" + m.authorId.ifBlank { m.nickname }

    // 分组窗口从组首条起算（Telegram 语义）：组首与后续消息间隔 ≤ 5 分钟才归为同组。
    val groupIds = IntArray(messages.size)
    var currentGroup = -1
    var groupStartIdx = 0
    for (i in messages.indices) {
        val joins = i > 0 &&
            groupable[i] && groupable[groupStartIdx] &&
            messages[i].mine == messages[groupStartIdx].mine &&
            authorKey(messages[i]) == authorKey(messages[groupStartIdx]) &&
            dates[i] == dates[groupStartIdx] &&
            abs(messages[i].createdAt - messages[groupStartIdx].createdAt) <= CHAT_GROUP_WINDOW_MS
        if (!joins) {
            currentGroup += 1
            groupStartIdx = i
        }
        groupIds[i] = currentGroup
    }

    val result = ArrayList<ChatListEntry>(messages.size + 4)
    var dividerInserted = false
    var lastDate: LocalDate? = null

    messages.forEachIndexed { index, message ->
        val date = dates[index]
        if (date != lastDate) {
            result += ChatListEntry.Date(
                epochMs = message.createdAt,
                epochDay = date.toEpochDay(),
                label = formatDayLabel(message.createdAt, zone, nowMs),
            )
            lastDate = date
        }
        if (!dividerInserted && unreadDividerMessageId != null &&
            message.id == unreadDividerMessageId && index > 0
        ) {
            result += ChatListEntry.Unread(unreadDividerCount)
            dividerInserted = true
        }
        val joinPrev = index > 0 && groupIds[index] == groupIds[index - 1]
        val joinNext = index < messages.lastIndex && groupIds[index] == groupIds[index + 1]
        val position = when {
            joinPrev && joinNext -> BubblePosition.MIDDLE
            joinPrev -> BubblePosition.LAST
            joinNext -> BubblePosition.FIRST
            else -> BubblePosition.SINGLE
        }
        val isSystem = message.kind == "system" && !message.deleted
        result += ChatListEntry.Message(
            message = message,
            position = if (isSystem || message.deleted) BubblePosition.SINGLE else position,
            showAuthor = !message.mine && !isSystem && !message.deleted && !joinPrev,
            showAvatar = !message.mine && !isSystem && !message.deleted && !joinNext,
        )
    }
    return result
}

private fun localDate(epochMs: Long, zone: ZoneId): LocalDate =
    Instant.ofEpochMilli(if (epochMs > 0L) epochMs else 0L).atZone(zone).toLocalDate()

/** “今天 / 昨天 / M月d日 / yyyy年M月d日”。 */
fun formatDayLabel(
    epochMs: Long,
    zone: ZoneId = ZoneId.systemDefault(),
    nowMs: Long = System.currentTimeMillis(),
): String {
    val date = localDate(epochMs, zone)
    val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    return when {
        date == today -> "今天"
        date == today.minusDays(1) -> "昨天"
        date.year == today.year -> "${date.monthValue}月${date.dayOfMonth}日"
        else -> "${date.year}年${date.monthValue}月${date.dayOfMonth}日"
    }
}

private val CLOCK_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.CHINA)

/** 消息时间 HH:mm；无时间戳返回空串。 */
fun formatClock(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    if (epochMs <= 0L) return ""
    return Instant.ofEpochMilli(epochMs).atZone(zone).format(CLOCK_FORMATTER)
}

/** 搜索结果时间：今天 HH:mm，今年 M月d日 HH:mm，更早 yyyy年M月d日 HH:mm。 */
fun formatSearchTime(
    epochMs: Long,
    zone: ZoneId = ZoneId.systemDefault(),
    nowMs: Long = System.currentTimeMillis(),
): String {
    if (epochMs <= 0L) return ""
    val time = Instant.ofEpochMilli(epochMs).atZone(zone)
    val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    val date = time.toLocalDate()
    return when {
        date == today -> "今天 ${time.format(CLOCK_FORMATTER)}"
        date == today.minusDays(1) -> "昨天 ${time.format(CLOCK_FORMATTER)}"
        date.year == today.year -> "${date.monthValue}月${date.dayOfMonth}日 ${time.format(CLOCK_FORMATTER)}"
        else -> "${date.year}年${date.monthValue}月${date.dayOfMonth}日 ${time.format(CLOCK_FORMATTER)}"
    }
}

/** 语音/视频时长 m:ss（≥1 小时为 h:mm:ss）。 */
fun formatDuration(seconds: Double): String {
    val total = if (seconds.isFinite() && seconds > 0.0) seconds.roundToInt() else 0
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(Locale.US, h, m, s) else "%d:%02d".format(Locale.US, m, s)
}

/** 文件大小格式化（B / KB / MB / GB）。 */
fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return ""
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return trimZero(kb) + " KB"
    val mb = kb / 1024.0
    if (mb < 1024.0) return trimZero(mb) + " MB"
    return trimZero(mb / 1024.0) + " GB"
}

private fun trimZero(value: Double): String {
    val rounded = (value * 10.0).roundToInt() / 10.0
    return if (rounded % 1.0 == 0.0) rounded.toInt().toString() else rounded.toString()
}

private val URL_REGEX = Regex("https?://[^\\s]+")

/** 提取正文里第一个 http(s) 链接（去掉尾部中英文标点）。 */
fun findFirstUrl(text: String): String? {
    val match = URL_REGEX.find(text) ?: return null
    return trimUrlTail(match.value).takeIf { it.length > "https://".length }
}

internal fun trimUrlTail(raw: String): String {
    var end = raw.length
    while (end > 0 && raw[end - 1] in ".,;:!?)]}，。；：！？）】」』\"'") end--
    return raw.substring(0, end)
}

/** 把正文按 URL 拆分为片段，供富文本渲染。 */
sealed interface ChatTextSegment {
    data class Plain(val text: String) : ChatTextSegment
    data class Link(val url: String) : ChatTextSegment
}

fun splitTextLinks(text: String): List<ChatTextSegment> {
    if (text.isEmpty()) return emptyList()
    val segments = ArrayList<ChatTextSegment>()
    var last = 0
    URL_REGEX.findAll(text).forEach { match ->
        val url = trimUrlTail(match.value)
        if (url.length <= "https://".length) return@forEach
        val start = match.range.first
        if (start > last) segments += ChatTextSegment.Plain(text.substring(last, start))
        segments += ChatTextSegment.Link(url)
        last = start + url.length
    }
    if (last < text.length) segments += ChatTextSegment.Plain(text.substring(last))
    return segments
}

/** 消息单行摘要（用于长按菜单预览与通知）。 */
fun chatMessagePreview(message: ChatUiMessage): String {
    if (message.deleted) return "消息已删除"
    return when (message.kind) {
        "text", "system" -> message.text.replace('\n', ' ').trim()
        "image" -> if (message.text.isNotBlank()) "[图片] ${message.text}" else "[图片]"
        "video" -> if (message.text.isNotBlank()) "[视频] ${message.text}" else "[视频]"
        "audio" -> "[语音] ${formatDuration(message.duration)}".trim()
        "file" -> "[文件] " + message.filename.ifBlank { "文件" }
        else -> if (message.text.isNotBlank()) message.text else "[消息]"
    }
}

/** 为搜索片段中的关键词加高亮（大小写不敏感）。 */
fun highlightQuery(text: String, query: String, highlight: Color): AnnotatedString {
    val q = query.trim()
    if (q.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        var from = 0
        val lowerText = text.lowercase(Locale.ROOT)
        val lowerQuery = q.lowercase(Locale.ROOT)
        while (from <= text.length) {
            val idx = lowerText.indexOf(lowerQuery, from)
            if (idx < 0) {
                append(text.substring(from))
                break
            }
            if (idx > from) append(text.substring(from, idx))
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, background = highlight)) {
                append(text.substring(idx, idx + q.length))
            }
            from = idx + q.length
        }
    }
}
