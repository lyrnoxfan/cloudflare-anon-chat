package com.lyrnox.qingliao.core.storage.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "conversations",
    indices = [
        Index(value = ["archived", "pinned", "lastMessageAt"]),
        Index(value = ["lastMessageAt"]),
        Index(value = ["kind"]),
    ],
)
data class ConversationEntity(
    @PrimaryKey val roomId: String,
    val name: String,
    val kind: String, // "lobby" | "room" | "friend"
    val preview: String,
    val lastMessageAt: Long,
    val lastMessageId: String,
    val unreadCount: Int, // 0..9999
    val passwordCipher: String, // 本机 AES-GCM 密文；大厅为空串；禁止明文
    val pinned: Boolean,
    val muted: Boolean,
    val archived: Boolean,
    val updatedAt: Long,
)
