package com.lyrnox.qingliao.core.storage.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.lyrnox.qingliao.core.storage.entity.FriendEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface FriendDao {
    @Query("SELECT * FROM friends ORDER BY addedAt ASC, roomId ASC")
    fun observeAll(): Flow<List<FriendEntity>>

    @Query("SELECT * FROM friends WHERE roomId = :roomId LIMIT 1")
    suspend fun getById(roomId: String): FriendEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: FriendEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(list: List<FriendEntity>)

    @Query("DELETE FROM friends WHERE roomId = :roomId")
    suspend fun delete(roomId: String)

    @Query("DELETE FROM friends")
    suspend fun deleteAll()

    @Query("SELECT * FROM friends WHERE roomId = :roomId LIMIT 1")
    fun getByIdBlocking(roomId: String): FriendEntity?

    @Query("SELECT * FROM friends ORDER BY addedAt ASC, roomId ASC")
    fun getAllBlocking(): List<FriendEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertBlocking(entity: FriendEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertAllBlocking(list: List<FriendEntity>)

    @Query("DELETE FROM friends WHERE roomId = :roomId")
    fun deleteBlocking(roomId: String): Int

    @Query("DELETE FROM friends")
    fun deleteAllBlocking(): Int
}
