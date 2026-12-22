package com.lyrnox.qingliao

/** 轻聊 1.0.0 数据模型（全新 Compose 客户端）。 */

data class SessionInfo(val id: String, val nickname: String)

data class RoomInfo(val id: String, val name: String, val kind: String = "private")

data class Conversation(
    val roomId: String,
    val name: String,
    val kind: String, // lobby / room / friend
    val preview: String = "",
    val time: Long = 0L,
    val unread: Int = 0,
    val password: String = "",
    val pinned: Boolean = false,
    val muted: Boolean = false,
    val archived: Boolean = false,
    val lastMessageId: String = ""
)

data class ChatMessage(
    val id: String,
    val nickname: String = "",
    val authorId: String = "",
    val kind: String = "text",
    val text: String = "",
    val mine: Boolean = false,
    val created: Long = 0L,
    val deleted: Boolean = false,
    val filename: String = "",
    val mime: String = "",
    val size: Long = 0L,
    val duration: Double = 0.0
) {
    fun preview(): String {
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

data class HistoryPage(val messages: List<ChatMessage>, val next: String?)

class ApiException(val code: Int, message: String) : Exception(message)
