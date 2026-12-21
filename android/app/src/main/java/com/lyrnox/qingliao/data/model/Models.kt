package com.lyrnox.qingliao.data.model

import java.io.File

/** 2.0 领域模型（docs/2.0/DATA-CONTRACT.md §3）。 */

data class SessionProfile(val id: String, val nickname: String)

enum class ConversationKind(val value: String) {
    LOBBY("lobby"),
    ROOM("room"),
    FRIEND("friend"),
    ;

    companion object {
        fun from(raw: String?): ConversationKind =
            entries.firstOrNull { it.value == raw } ?: ROOM
    }
}

data class Conversation(
    val roomId: String,
    val name: String,
    val kind: ConversationKind,
    val preview: String = "",
    val lastMessageAt: Long = 0L,
    val lastMessageId: String = "",
    val unreadCount: Int = 0,
    val password: String = "",
    val pinned: Boolean = false,
    val muted: Boolean = false,
    val archived: Boolean = false,
    val updatedAt: Long = 0L,
)

data class Friend(
    val roomId: String,
    val name: String,
    val note: String,
    val addedAt: Long,
    val conversation: Conversation? = null,
) {
    val displayName: String get() = note.ifBlank { name.ifBlank { roomId } }
}

enum class DeliveryState { SYNCED, PENDING, UPLOADING, SENDING, FAILED }

data class ChatMessage(
    val id: String,
    val clientId: String = "",
    val roomId: String,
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
    val delivery: DeliveryState = DeliveryState.SYNCED,
    val localError: String? = null,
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

data class SearchResult(
    val id: String,
    val nickname: String,
    val kind: String,
    val snippet: String,
    val filename: String,
    val created: Long,
    val mine: Boolean,
)

data class MediaRef(val roomId: String, val messageId: String, val kind: String)

data class PreparedAttachment(
    val clientId: String,
    val file: File,
    val kind: String,
    val filename: String,
    val mime: String,
    val size: Long,
    val duration: Double = 0.0,
)

sealed interface AuthState {
    data object Restoring : AuthState
    data class SignedOut(
        val notice: String? = null,
        val prefillNickname: String = "",
    ) : AuthState
    data object SigningIn : AuthState
    data class SignedIn(val profile: SessionProfile) : AuthState
}

sealed interface LoadMoreResult {
    data class Success(val loaded: Int, val hasMore: Boolean) : LoadMoreResult
    data object NoMore : LoadMoreResult
    data class Error(val message: String, val retryable: Boolean) : LoadMoreResult
}

data class SyncState(
    val resyncing: Boolean = false,
    val gap: Boolean = false,
    val hasMore: Boolean = false,
)

data class PresenceState(
    val count: Int = 0,
    val members: List<PresenceMember> = emptyList(),
)

data class PresenceMember(
    val id: String,
    val nickname: String,
)
