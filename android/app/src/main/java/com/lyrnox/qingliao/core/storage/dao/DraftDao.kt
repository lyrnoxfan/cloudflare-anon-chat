package com.lyrnox.qingliao.core.storage.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.lyrnox.qingliao.core.storage.entity.DraftEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface DraftDao {
    @Query("SELECT * FROM drafts WHERE roomId = :roomId LIMIT 1")
    fun observe(roomId: String): Flow<DraftEntity?>

    @Query("SELECT * FROM drafts WHERE roomId = :roomId LIMIT 1")
    suspend fun get(roomId: String): DraftEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: DraftEntity)

    @Query("DELETE FROM drafts WHERE roomId = :roomId")
    suspend fun delete(roomId: String)

    @Query("SELECT * FROM drafts WHERE roomId = :roomId LIMIT 1")
    fun getBlocking(roomId: String): DraftEntity?

    @Query("DELETE FROM drafts WHERE roomId = :roomId")
    fun deleteBlocking(roomId: String): Int

    @Query("DELETE FROM drafts")
    suspend fun deleteAll()
}
