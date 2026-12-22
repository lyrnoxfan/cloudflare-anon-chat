package com.lyrnox.qingliao.core.storage.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "drafts")
data class DraftEntity(
    @PrimaryKey val roomId: String,
    val text: String,
    val updatedAt: Long,
)
