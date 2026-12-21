package com.lyrnox.qingliao.core.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** 退避序列与抖动契约（ARCHITECTURE §4.2 / §4.6）。纯 JVM。 */
class ReconnectBackoffTest {

    @Test
    fun baseDelays_are1_2_4_8_15AndClampAtTail() {
        assertEquals(1000L, ReconnectBackoff.baseDelay(0))
        assertEquals(1000L, ReconnectBackoff.baseDelay(1))
        assertEquals(2000L, ReconnectBackoff.baseDelay(2))
        assertEquals(4000L, ReconnectBackoff.baseDelay(3))
        assertEquals(8000L, ReconnectBackoff.baseDelay(4))
        assertEquals(15000L, ReconnectBackoff.baseDelay(5))
        assertEquals(15000L, ReconnectBackoff.baseDelay(50))
    }

    @Test
    fun delayForAttempt_withinZeroToTwentyPercentJitterAndCappedAt18s() {
        val random = Random(42)
        val bases = longArrayOf(1000, 2000, 4000, 8000, 15000, 15000, 15000)
        for (i in bases.indices) {
            repeat(50) {
                val d = ReconnectBackoff.delayForAttempt(i + 1, random)
                val base = bases[i]
                assertTrue("attempt=${i + 1} d=$d base=$base", d >= base)
                assertTrue("attempt=${i + 1} d=$d base=$base", d <= base + base * 0.2 + 1)
                assertTrue("cap violated: $d", d <= ReconnectBackoff.MAX_DELAY_MS)
            }
        }
    }

    @Test
    fun delayForAttempt_maxJitterNeverExceedsCap() {
        val maxRandom = object : Random() {
            override fun nextBits(bitCount: Int): Int = 0
            override fun nextDouble(): Double = 0.999999999
        }
        // nextDouble(from, until) 默认实现基于 nextDouble() 缩放
        assertEquals(18000L, ReconnectBackoff.delayForAttempt(6, maxRandom))
        assertEquals(18000L, ReconnectBackoff.delayForAttempt(5, maxRandom))
        assertEquals(1200L, ReconnectBackoff.delayForAttempt(1, maxRandom))
    }

    @Test
    fun outboxDelays_are1_2_4WithJitter() {
        val random = Random(7)
        for (attempt in 1..6) {
            val base = longArrayOf(1000, 2000, 4000)[(attempt - 1).coerceAtMost(2)]
            repeat(20) {
                val d = ReconnectBackoff.outboxDelay(attempt, random)
                assertTrue(d >= base)
                assertTrue(d <= base + base * 0.2 + 1)
            }
        }
    }
}
