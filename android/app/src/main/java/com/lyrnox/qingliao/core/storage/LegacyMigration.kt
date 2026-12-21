package com.lyrnox.qingliao.core.storage

enum class LegacyMigrationState {
    NOT_STARTED,
    DONE,
    DEGRADED,
    FAILED,
    ;

    companion object {
        fun from(raw: String?): LegacyMigrationState =
            entries.firstOrNull { it.name == raw } ?: NOT_STARTED
    }
}

data class LegacyMigrationResult(
    val state: LegacyMigrationState,
    val skippedRecords: Int = 0,
    val errorType: String? = null,
) {
    val ready: Boolean get() = state == LegacyMigrationState.DONE || state == LegacyMigrationState.DEGRADED
    val skipped: Int get() = skippedRecords
    val error: String? get() = errorType
}
