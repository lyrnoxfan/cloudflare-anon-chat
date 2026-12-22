package com.lyrnox.qingliao.core.storage.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.lyrnox.qingliao.core.storage.entity.ReadMarkerEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ReadMarkerDao {
    @Query("SELECT * FROM read_markers WHERE roomId = :roomId LIMIT 1")
    suspend fun get(roomId: String): ReadMarkerEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ReadMarkerEntity)

    @Query("SELECT * FROM read_markers WHERE roomId = :roomId LIMIT 1")
    fun observe(roomId: String): Flow<ReadMarkerEntity?>

    @Query("SELECT * FROM read_markers WHERE roomId = :roomId LIMIT 1")
    fun getBlocking(roomId: String): ReadMarkerEntity?

    @Query("DELETE FROM read_markers WHERE roomId = :roomId")
    suspend fun delete(roomId: String)

    @Query("DELETE FROM read_markers")
    suspend fun deleteAll()
}
