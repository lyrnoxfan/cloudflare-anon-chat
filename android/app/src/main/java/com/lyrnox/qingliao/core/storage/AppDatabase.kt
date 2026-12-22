package com.lyrnox.qingliao.core.storage

import android.content.Context
import androidx.annotation.VisibleForTesting
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.lyrnox.qingliao.core.storage.dao.ConversationDao
import com.lyrnox.qingliao.core.storage.dao.DraftDao
import com.lyrnox.qingliao.core.storage.dao.FriendDao
import com.lyrnox.qingliao.core.storage.dao.MessageDao
import com.lyrnox.qingliao.core.storage.dao.OutboxDao
import com.lyrnox.qingliao.core.storage.dao.ReadMarkerDao
import com.lyrnox.qingliao.core.storage.entity.ConversationEntity
import com.lyrnox.qingliao.core.storage.entity.DraftEntity
import com.lyrnox.qingliao.core.storage.entity.FriendEntity
import com.lyrnox.qingliao.core.storage.entity.MessageEntity
import com.lyrnox.qingliao.core.storage.entity.OutboxEntity
import com.lyrnox.qingliao.core.storage.entity.ReadMarkerEntity

@Database(
    entities = [
        ConversationEntity::class,
        FriendEntity::class,
        MessageEntity::class,
        OutboxEntity::class,
        DraftEntity::class,
        ReadMarkerEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun conversationDao(): ConversationDao
    abstract fun friendDao(): FriendDao
    abstract fun messageDao(): MessageDao
    abstract fun outboxDao(): OutboxDao
    abstract fun draftDao(): DraftDao
    abstract fun readMarkerDao(): ReadMarkerDao

    companion object {
        const val NAME = "qingliao.db"

        @Volatile
        private var instance: AppDatabase? = null

        /** 进程内单例；禁止主线程查询（测试内存库除外）。 */
        fun getInstance(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: build(context.applicationContext).also { instance = it }
            }

        fun build(context: Context, name: String = NAME): AppDatabase =
            Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, name)
                .build()

        @VisibleForTesting
        fun buildInMemory(context: Context): AppDatabase =
            Room.inMemoryDatabaseBuilder(context.applicationContext, AppDatabase::class.java)
                .allowMainThreadQueries()
                .build()

        @VisibleForTesting
        fun resetInstanceForTests() {
            synchronized(this) {
                instance?.close()
                instance = null
            }
        }
    }
}
