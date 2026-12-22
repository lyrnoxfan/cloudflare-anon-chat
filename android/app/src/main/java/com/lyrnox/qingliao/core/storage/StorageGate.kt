package com.lyrnox.qingliao.core.storage

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 迁移门闸：AppContainer.start() 启动一次；Repository 公开入口 await() 结果。
 * 失败/降级时 T6 启动页根据 state 展示提示，并可调用 retry() 幂等重试。
 * `awaitReady()` 在 FAILED 时抛 [StorageNotReadyException]，阻断 Repository 入口；
 * 只有显式 retry() 成功后才能继续。
 */
class StorageNotReadyException(
    val result: LegacyMigrationResult,
) : IllegalStateException("storage_not_ready")

class StorageGate(
    private val migrator: LegacyPrefsMigrator,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val lock = Any()
    private var deferred: Deferred<LegacyMigrationResult>? = null
    private val _state = MutableStateFlow(LegacyMigrationState.NOT_STARTED)
    val state: StateFlow<LegacyMigrationState> = _state.asStateFlow()

    fun start(): Deferred<LegacyMigrationResult> {
        deferred?.let { return it }
        synchronized(lock) {
            deferred?.let { return it }
            val job = scope.async {
                val result = migrator.migrate()
                _state.value = result.state
                result
            }
            deferred = job
            return job
        }
    }

    suspend fun await(): LegacyMigrationResult = start().await()

    /** AGENT-SCOPES §3.2 共享入口：Repository 公开 suspend 方法先等待迁移结果；FAILED 阻断。 */
    suspend fun awaitReady(): LegacyMigrationResult {
        val result = await()
        if (result.state == LegacyMigrationState.FAILED) {
            throw StorageNotReadyException(result)
        }
        return result
    }

    suspend fun retry(): LegacyMigrationResult {
        val previous = synchronized(lock) { deferred }
        try {
            previous?.await()
        } catch (_: Exception) {
        }
        val result = migrator.retry()
        _state.value = result.state
        synchronized(lock) {
            deferred = CompletableDeferred(result)
        }
        return result
    }
}
