package com.lyrnox.qingliao.feature.chat

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 2.0 基线兼容草稿持久化（T6）。
 *
 * 独立于旧 `qingliao_conversations`，使用应用私有 SharedPreferences `qingliao_drafts`；
 * T3/T4 的 Room `drafts` 表落地后可由 Repository 适配器替换，接口保持不变。
 * 只存纯文本草稿，不存敏感凭据；`commit()` 在 IO 线程同步落盘，保证 onStop/杀进程前写入。
 */
class PrefsChatDraftStore(context: Context) : ChatDraftStore {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    override suspend fun load(roomId: String): String = withContext(Dispatchers.IO) {
        try {
            prefs.getString(key(roomId), "").orEmpty()
        } catch (_: Exception) {
            ""
        }
    }

    override suspend fun save(roomId: String, text: String) {
        withContext(Dispatchers.IO) {
            try {
                if (text.isEmpty()) prefs.edit().remove(key(roomId)).commit()
                else prefs.edit().putString(key(roomId), text).commit()
            } catch (_: Exception) {
            }
        }
    }

    override suspend fun clear(roomId: String) {
        withContext(Dispatchers.IO) {
            try {
                prefs.edit().remove(key(roomId)).commit()
            } catch (_: Exception) {
            }
        }
    }

    private fun key(roomId: String): String = "draft_$roomId"

    companion object {
        private const val PREFS = "qingliao_drafts"
    }
}
