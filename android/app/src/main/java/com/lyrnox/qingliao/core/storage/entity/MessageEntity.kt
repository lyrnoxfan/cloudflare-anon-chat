package com.lyrnox.qingliao.core.storage.entity

import androidx.room.Entity
import androidx.room.Index

@Entity(
    tableName = "messages",
    primaryKeys = ["roomId", "id"],
    indices = [
        Index(value = ["roomId", "createdAt", "id"]),
        Index(value = ["roomId", "clientId"]),
        Index(value = ["createdAt"]),
    ],
)
data class MessageEntity(
    val roomId: String,
    val id: String, // 服务端消息 id，非空
    val clientId: String, // 服务端 client_id；旧消息可能为空串
    val nickname: String,
    val authorId: String,
    val kind: String, // text/system/image/audio/video/file
    val text: String,
    val createdAt: Long,
    val deleted: Boolean,
    val filename: String,
    val mime: String,
    val size: Long,
    val duration: Double,
)
