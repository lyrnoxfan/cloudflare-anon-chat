package com.lyrnox.qingliao.core.storage.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.lyrnox.qingliao.core.storage.entity.ConversationEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ConversationDao {
    @Query(
        """
        SELECT * FROM conversations
        WHERE archived = 0
        ORDER BY CASE WHEN roomId = 'lobby' THEN 0 ELSE 1 END ASC,
                 CASE WHEN pinned = 1 THEN 0 ELSE 1 END ASC,
                 lastMessageAt DESC, name ASC, roomId ASC
        """,
    )
    fun observeActive(): Flow<List<ConversationEntity>>

    @Query(
        """
        SELECT * FROM conversations
        WHERE archived = 1 AND roomId != 'lobby'
        ORDER BY CASE WHEN pinned = 1 THEN 0 ELSE 1 END ASC,
                 lastMessageAt DESC, name ASC, roomId ASC
        """,
    )
    fun observeArchived(): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE roomId = :roomId LIMIT 1")
    fun observeById(roomId: String): Flow<ConversationEntity?>

    @Query("SELECT * FROM conversations WHERE roomId = :roomId LIMIT 1")
    suspend fun getById(roomId: String): ConversationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ConversationEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(list: List<ConversationEntity>)

    @Query("DELETE FROM conversations WHERE roomId = :roomId")
    suspend fun delete(roomId: String)

    /** 只清 kind=room 的会话，保留 lobby 与好友会话。 */
    @Query("DELETE FROM conversations WHERE kind = 'room' AND roomId != 'lobby'")
    suspend fun clearRooms(): Int

    /** 清空除 lobby 外的全部会话（迁移重试前使用）。 */
    @Query("DELETE FROM conversations WHERE roomId != 'lobby'")
    suspend fun clearAllExceptLobby(): Int

    @Query("DELETE FROM conversations WHERE kind = :kind AND roomId != 'lobby'")
    suspend fun deleteByKind(kind: String): Int

    @Query("SELECT * FROM conversations WHERE roomId = :roomId LIMIT 1")
    fun getByIdBlocking(roomId: String): ConversationEntity?

    @Query(
        """
        SELECT * FROM conversations
        WHERE archived = 0
        ORDER BY CASE WHEN roomId = 'lobby' THEN 0 ELSE 1 END ASC,
                 CASE WHEN pinned = 1 THEN 0 ELSE 1 END ASC,
                 lastMessageAt DESC, name ASC, roomId ASC
        """,
    )
    fun getActiveBlocking(): List<ConversationEntity>

    @Query(
        """
        SELECT * FROM conversations
        WHERE archived = 1 AND roomId != 'lobby'
        ORDER BY CASE WHEN pinned = 1 THEN 0 ELSE 1 END ASC,
                 lastMessageAt DESC, name ASC, roomId ASC
        """,
    )
    fun getArchivedBlocking(): List<ConversationEntity>

    @Query("SELECT * FROM conversations WHERE roomId != 'lobby' ORDER BY roomId ASC")
    fun getAllNonLobbyBlocking(): List<ConversationEntity>

    @Query("SELECT * FROM conversations WHERE kind = :kind ORDER BY roomId ASC")
    fun getByKindBlocking(kind: String): List<ConversationEntity>

    @Query("SELECT COALESCE(SUM(unreadCount), 0) FROM conversations WHERE roomId != 'lobby'")
    fun totalUnreadBlocking(): Long

    @Query("UPDATE conversations SET unreadCount = 0, updatedAt = :now WHERE roomId != 'lobby' AND unreadCount != 0")
    fun markAllReadBlocking(now: Long): Int

    @Query("UPDATE conversations SET unreadCount = 0, updatedAt = :now WHERE roomId = :roomId AND roomId != 'lobby' AND unreadCount != 0")
    fun markReadBlocking(roomId: String, now: Long): Int

    @Query(
        "UPDATE conversations SET unreadCount = CASE WHEN unreadCount < 1 THEN 1 ELSE unreadCount END, updatedAt = :now " +
            "WHERE roomId = :roomId AND roomId != 'lobby'",
    )
    fun markUnreadBlocking(roomId: String, now: Long): Int

    @Query("UPDATE conversations SET pinned = :value, updatedAt = :now WHERE roomId = :roomId AND roomId != 'lobby'")
    fun setPinnedBlocking(roomId: String, value: Boolean, now: Long): Int

    @Query("UPDATE conversations SET muted = :value, updatedAt = :now WHERE roomId = :roomId AND roomId != 'lobby'")
    fun setMutedBlocking(roomId: String, value: Boolean, now: Long): Int

    @Query("UPDATE conversations SET archived = :value, updatedAt = :now WHERE roomId = :roomId AND roomId != 'lobby'")
    fun setArchivedBlocking(roomId: String, value: Boolean, now: Long): Int

    @Query("DELETE FROM conversations WHERE roomId = :roomId AND roomId != 'lobby'")
    fun deleteBlocking(roomId: String): Int

    @Query("DELETE FROM conversations WHERE kind = :kind AND roomId != 'lobby'")
    fun deleteByKindBlocking(kind: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertBlocking(entity: ConversationEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertAllBlocking(list: List<ConversationEntity>)
}
