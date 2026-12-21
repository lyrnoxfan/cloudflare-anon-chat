package com.lyrnox.qingliao.core.storage.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "read_markers")
data class ReadMarkerEntity(
    @PrimaryKey val roomId: String,
    val lastReadMessageId: String,
    val lastReadAt: Long, // 已读消息的 createdAt；无记录为 0
    val updatedAt: Long, // 本地标记时间
)
