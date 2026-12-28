package com.tushar.voidplayer.sync

import com.tushar.voidplayer.sync.clock.ClockQuality
import com.tushar.voidplayer.sync.clock.ClockSample
import com.tushar.voidplayer.sync.clock.ClockSync
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ClockSyncTest {

    @Test
    fun convergesWithin2MsDespiteSpikesDriftAndPacketLoss() {
        val sync = ClockSync()
        val rng = Random(2026)
        val initialOffsetNs = 5_000_000_000L // +5 seconds
        val driftPpm = 50.0 // +50 ppm
        val baseRttHalfNs = 2_000_000L // 4 ms base RTT

        fun trueOffsetAt(localNs: Long): Long =
            initialOffsetNs + (localNs * driftPpm * 1e-6).toLong()

        var localNs = 0L
        // Burst phase (16 pings, 30 ms apart)
        repeat(16) {
            localNs += 30_000_000L
            val spike = if (rng.nextDouble() < 0.25) rng.nextLong(20_000_000L, 120_000_000L) else 0L
            val t1 = localNs
            val t2 = t1 + trueOffsetAt(t1) + baseRttHalfNs + spike
            val t3 = t2 + 100_000L
            val t4 = t1 + 2 * baseRttHalfNs + spike + 100_000L
            sync.record(ClockSample(t1, t2, t3, t4))
        }

        // Steady state (20 s, 2 pings/s, 20% packet loss, Wi-Fi spikes)
        repeat(40) {
            localNs += 500_000_000L
            if (rng.nextDouble() < 0.20) return@repeat // dropped packet
            val spike = if (rng.nextDouble() < 0.20) rng.nextLong(15_000_000L, 150_000_000L) else 0L
            val t1 = localNs
            val t2 = t1 + trueOffsetAt(t1) + baseRttHalfNs + spike
            val t3 = t2 + 100_000L
            val t4 = t1 + 2 * baseRttHalfNs + spike + 100_000L
            sync.record(ClockSample(t1, t2, t3, t4))
        }

        val estimatedHost = sync.hostTimeNanos(localNs)
        val trueHost = localNs + trueOffsetAt(localNs)
        val errorMs = abs(estimatedHost - trueHost) / 1e6
        assertTrue(sync.isSynced)
        assertTrue(errorMs < 2.0, "Expected clock error < 2 ms, got $errorMs ms")
        assertEquals(ClockQuality.GOOD, sync.quality)
    }
}
