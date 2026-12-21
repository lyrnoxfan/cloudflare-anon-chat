package com.lyrnox.qingliao.core.storage.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "outbox",
    indices = [
        Index(value = ["roomId", "createdAt"]),
        Index(value = ["state"]),
        Index(value = ["sessionId"]),
    ],
)
data class OutboxEntity(
    @PrimaryKey val clientId: String,
    val roomId: String,
    val sessionId: String, // 入队时的匿名会话 id；用于阻止跨身份重发
    val kind: String, // "text" | "image" | "audio" | "video" | "file"
    val text: String, // 文本消息；附件为空串
    val localPath: String, // 附件在应用缓存中的绝对路径；文本为空串
    val filename: String,
    val mime: String,
    val size: Long,
    val duration: Double,
    val createdAt: Long, // 本地入队时间（乐观气泡排序）
    val state: String, // PENDING | UPLOADING | SENDING | FAILED | CANCELLED
    val attemptCount: Int,
    val lastAttemptAt: Long,
    val nextRetryAt: Long,
    val lastError: String,
    val uploadId: String, // 最近一次服务端上传 id；无则空串
) {
    companion object {
        const val STATE_PENDING = "PENDING"
        const val STATE_UPLOADING = "UPLOADING"
        const val STATE_SENDING = "SENDING"
        const val STATE_FAILED = "FAILED"
        const val STATE_CANCELLED = "CANCELLED"

        val ACTIVE_STATES = setOf(STATE_PENDING, STATE_UPLOADING, STATE_SENDING)
    }
}
