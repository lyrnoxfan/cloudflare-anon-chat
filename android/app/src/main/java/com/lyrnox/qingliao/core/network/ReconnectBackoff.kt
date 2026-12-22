package com.lyrnox.qingliao.core.network

import kotlin.math.roundToLong
import kotlin.random.Random

/** 重连/发送退避策略：基础 1s,2s,4s,8s,15s，每次加 0–20% 抖动，上限 18s。 */
object ReconnectBackoff {
    private val BASE_DELAYS_MS = longArrayOf(1_000L, 2_000L, 4_000L, 8_000L, 15_000L)
    private val OUTBOX_DELAYS_MS = longArrayOf(1_000L, 2_000L, 4_000L)
    const val MAX_DELAY_MS = 18_000L

    fun baseDelay(attempt: Int): Long =
        BASE_DELAYS_MS[(attempt.coerceAtLeast(1) - 1).coerceAtMost(BASE_DELAYS_MS.lastIndex)]

    fun delayForAttempt(attempt: Int, random: Random = Random.Default): Long {
        val base = baseDelay(attempt)
        val jitter = (base * random.nextDouble(0.0, 0.2)).roundToLong()
        return (base + jitter).coerceAtMost(MAX_DELAY_MS)
    }

    fun outboxDelay(attempt: Int, random: Random = Random.Default): Long {
        val base = OUTBOX_DELAYS_MS[(attempt.coerceAtLeast(1) - 1).coerceAtMost(OUTBOX_DELAYS_MS.lastIndex)]
        val jitter = (base * random.nextDouble(0.0, 0.2)).roundToLong()
        return base + jitter
    }
}
