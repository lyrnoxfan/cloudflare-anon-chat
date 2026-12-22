package com.lyrnox.qingliao.core.storage.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.lyrnox.qingliao.core.storage.entity.OutboxEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface OutboxDao {
    @Query("SELECT * FROM outbox WHERE roomId = :roomId ORDER BY createdAt ASC, clientId ASC")
    fun observeByRoom(roomId: String): Flow<List<OutboxEntity>>

    @Query("SELECT * FROM outbox WHERE roomId = :roomId ORDER BY createdAt ASC, clientId ASC")
    suspend fun getByRoom(roomId: String): List<OutboxEntity>

    @Query("SELECT * FROM outbox WHERE clientId = :clientId LIMIT 1")
    suspend fun getById(clientId: String): OutboxEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: OutboxEntity)

    @Query("DELETE FROM outbox WHERE clientId = :clientId")
    suspend fun delete(clientId: String)

    @Query("DELETE FROM outbox WHERE roomId = :roomId")
    suspend fun deleteByRoom(roomId: String): Int

    @Query("SELECT * FROM outbox WHERE sessionId = :sessionId ORDER BY createdAt ASC, clientId ASC")
    suspend fun listForSession(sessionId: String): List<OutboxEntity>

    @Query(
        """
        UPDATE outbox
        SET state = :state, attemptCount = :attemptCount, lastAttemptAt = :lastAttemptAt,
            nextRetryAt = :nextRetryAt, lastError = :lastError, uploadId = :uploadId
        WHERE clientId = :clientId
        """,
    )
    suspend fun updateState(
        clientId: String,
        state: String,
        attemptCount: Int,
        lastAttemptAt: Long,
        nextRetryAt: Long,
        lastError: String,
        uploadId: String,
    ): Int

    @Query("UPDATE outbox SET state = :state, lastError = :lastError, lastAttemptAt = :lastAttemptAt, nextRetryAt = :nextRetryAt WHERE clientId = :clientId")
    suspend fun updateStateBrief(clientId: String, state: String, lastError: String, lastAttemptAt: Long, nextRetryAt: Long): Int

    /** 身份切换/会话过期时，把旧 sessionId 下未完成的消息标为 FAILED，避免用新身份重发。 */
    @Query(
        """
        UPDATE outbox
        SET state = 'FAILED', lastError = :error, nextRetryAt = 0
        WHERE sessionId = :sessionId AND state IN ('PENDING', 'UPLOADING', 'SENDING')
        """,
    )
    suspend fun failActiveForSession(sessionId: String, error: String): Int

    @Query("SELECT * FROM outbox WHERE roomId = :roomId ORDER BY createdAt ASC, clientId ASC")
    fun getByRoomBlocking(roomId: String): List<OutboxEntity>

    @Query("SELECT * FROM outbox WHERE clientId = :clientId LIMIT 1")
    fun getByIdBlocking(clientId: String): OutboxEntity?

    @Query("DELETE FROM outbox WHERE clientId = :clientId")
    fun deleteBlocking(clientId: String): Int

    @Query("DELETE FROM outbox WHERE roomId = :roomId")
    fun deleteByRoomBlocking(roomId: String): Int

    @Query("DELETE FROM outbox")
    suspend fun deleteAll()

    @Query("DELETE FROM outbox")
    fun deleteAllBlocking(): Int
}
