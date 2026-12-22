package com.lyrnox.qingliao.core.storage.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "friends",
    indices = [Index(value = ["addedAt"])],
)
data class FriendEntity(
    @PrimaryKey val roomId: String,
    val name: String, // 好友码中的名称
    val note: String, // 备注，可为空
    val addedAt: Long,
    val passwordCipher: String, // 好友房口令密文；删除会话后仍保留，供从联系人重建会话
)
