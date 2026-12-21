package com.lyrnox.qingliao.core.network

/** 连接状态机对外状态（docs/2.0/ARCHITECTURE.md §4.1）。 */
sealed interface ConnectionState {
    data object Idle : ConnectionState
    data object Connecting : ConnectionState
    data object Connected : ConnectionState
    data class Reconnecting(
        val attempt: Int,
        val nextDelayMs: Long,
        val reason: String,
    ) : ConnectionState

    data class WaitingForNetwork(val reason: String) : ConnectionState
    data class AccessDenied(val roomId: String, val message: String) : ConnectionState
    data object AuthExpired : ConnectionState
}
