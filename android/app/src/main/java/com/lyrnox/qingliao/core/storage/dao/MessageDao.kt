package com.lyrnox.qingliao.core.storage.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.lyrnox.qingliao.core.storage.entity.MessageEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE roomId = :roomId ORDER BY createdAt ASC, id ASC")
    fun observeByRoom(roomId: String): Flow<List<MessageEntity>>

    /** 最新 limit 条，按 createdAt DESC, id DESC 返回；展示时由调用方反转为升序。 */
    @Query("SELECT * FROM messages WHERE roomId = :roomId ORDER BY createdAt DESC, id DESC LIMIT :limit")
    suspend fun getLatest(roomId: String, limit: Int): List<MessageEntity>

    @Query(
        """
        SELECT * FROM messages
        WHERE roomId = :roomId
          AND (createdAt < :beforeCreated OR (createdAt = :beforeCreated AND id < :beforeId))
        ORDER BY createdAt DESC, id DESC
        LIMIT :limit
        """,
    )
    suspend fun getOlder(roomId: String, beforeCreated: Long, beforeId: String, limit: Int): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE roomId = :roomId AND id = :id LIMIT 1")
    suspend fun getById(roomId: String, id: String): MessageEntity?

    @Query(
        """
        SELECT * FROM messages
        WHERE roomId = :roomId AND clientId = :clientId AND clientId != ''
        ORDER BY createdAt DESC, id DESC
        LIMIT 1
        """,
    )
    suspend fun findByClientId(roomId: String, clientId: String): MessageEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: MessageEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(list: List<MessageEntity>)

    @Query("SELECT id FROM messages WHERE roomId = :roomId AND deleted = 1")
    suspend fun deletedIds(roomId: String): List<String>

    /**
     * 按 (roomId, id) upsert；deleted 单调：库中已删除的记录不会被改回未删除，
     * 删除态的 text/filename/mime 保持空串。先一次性读取已删除 id，避免每条消息额外查询。
     */
    @Transaction
    suspend fun upsertAllPreservingDeleted(items: List<MessageEntity>) {
        if (items.isEmpty()) return
        val roomId = items.first().roomId
        val deletedIds = deletedIds(roomId).toHashSet()
        val merged = items.map { item ->
            if (item.deleted || item.id in deletedIds) {
                item.copy(deleted = true, text = "", filename = "", mime = "")
            } else {
                item
            }
        }
        upsertAll(merged)
    }

    @Query("UPDATE messages SET deleted = 1, text = '', filename = '', mime = '' WHERE roomId = :roomId AND id = :id")
    suspend fun markDeleted(roomId: String, id: String)

    @Query("DELETE FROM messages WHERE roomId = :roomId")
    suspend fun deleteByRoom(roomId: String): Int

    @Query("SELECT * FROM messages WHERE roomId = :roomId ORDER BY createdAt DESC, id DESC LIMIT :limit")
    fun getLatestBlocking(roomId: String, limit: Int): List<MessageEntity>

    @Query(
        """
        SELECT * FROM messages
        WHERE roomId = :roomId
          AND (createdAt < :beforeCreated OR (createdAt = :beforeCreated AND id < :beforeId))
        ORDER BY createdAt DESC, id DESC
        LIMIT :limit
        """,
    )
    fun getOlderBlocking(roomId: String, beforeCreated: Long, beforeId: String, limit: Int): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE roomId = :roomId AND id = :id LIMIT 1")
    fun getByIdBlocking(roomId: String, id: String): MessageEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertBlocking(entity: MessageEntity)

    @Query("UPDATE messages SET deleted = 1, text = '', filename = '', mime = '' WHERE roomId = :roomId AND id = :id")
    fun markDeletedBlocking(roomId: String, id: String)

    @Query("DELETE FROM messages WHERE roomId = :roomId")
    fun deleteByRoomBlocking(roomId: String): Int

    @Query("DELETE FROM messages")
    suspend fun deleteAll()

    @Query("DELETE FROM messages")
    fun deleteAllBlocking(): Int
}
