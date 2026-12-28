package com.tushar.voidplayer.sync.clock

import kotlin.math.sqrt

enum class ClockQuality { GOOD, FAIR, POOR }

data class ClockSample(
    val t1LocalSendNanos: Long,
    val t2HostRecvNanos: Long,
    val t3HostSendNanos: Long,
    val t4LocalRecvNanos: Long
) {
    val rttNanos: Long = (t4LocalRecvNanos - t1LocalSendNanos) - (t3HostSendNanos - t2HostRecvNanos)
    val offsetNanos: Long = ((t2HostRecvNanos - t1LocalSendNanos) + (t3HostSendNanos - t4LocalRecvNanos)) / 2L
    val midpointLocalNanos: Long = t1LocalSendNanos + (t4LocalRecvNanos - t1LocalSendNanos) / 2L
}

/**
 * NTP-style monotonic clock synchronizer (§7.2):
 * - Burst (first [BURST_SIZE] samples): take median offset of the [BURST_KEEP] lowest-RTT samples.
 * - Steady state: maintain a [WINDOW_NANOS] window, filter to RTT <= minRtt + [RTT_FILTER_SLACK_NANOS],
 *   and fit offset(t) = offset0 + drift * (t - t0) via ordinary least squares.
 */
class ClockSync {
    private val samples = ArrayDeque<ClockSample>()
    private var burstCollected = 0
    private var anchorLocalNanos = 0L
    private var offsetNanosAtAnchor = 0.0
    private var driftPerNano = 0.0
    private var jitterMs = Double.POSITIVE_INFINITY
    private var hasEstimate = false

    val isSynced: Boolean get() = hasEstimate
    val lastOffsetMs: Double get() = offsetNanosAtAnchor / 1e6
    val driftPpm: Double get() = driftPerNano * 1e6
    val lastJitterMs: Double get() = if (jitterMs.isFinite()) jitterMs else 999.0

    val quality: ClockQuality
        get() = when {
            !hasEstimate -> ClockQuality.POOR
            jitterMs < 5.0 -> ClockQuality.GOOD
            jitterMs < 15.0 -> ClockQuality.FAIR
            else -> ClockQuality.POOR
        }

    fun record(sample: ClockSample) {
        if (sample.rttNanos < 0L) return
        val cutoff = sample.midpointLocalNanos - WINDOW_NANOS
        while (samples.isNotEmpty() && samples.first().midpointLocalNanos < cutoff) {
            samples.removeFirst()
        }
        samples.addLast(sample)
        burstCollected++
        recompute()
    }

    fun hostTimeNanos(localNowNanos: Long): Long {
        if (!hasEstimate) return localNowNanos
        val dt = (localNowNanos - anchorLocalNanos).toDouble()
        return localNowNanos + (offsetNanosAtAnchor + driftPerNano * dt).toLong()
    }

    fun reset() {
        samples.clear()
        burstCollected = 0
        anchorLocalNanos = 0L
        offsetNanosAtAnchor = 0.0
        driftPerNano = 0.0
        jitterMs = Double.POSITIVE_INFINITY
        hasEstimate = false
    }

    private fun recompute() {
        if (samples.isEmpty()) return

        if (burstCollected <= BURST_SIZE && samples.size >= 1) {
            val best = samples.sortedBy { it.rttNanos }.take(minOf(BURST_KEEP, samples.size))
            val medianOffset = median(best.map { it.offsetNanos.toDouble() })
            anchorLocalNanos = best.last().midpointLocalNanos
            offsetNanosAtAnchor = medianOffset
            driftPerNano = 0.0
            jitterMs = stdDev(best.map { it.rttNanos / 1e6 })
            hasEstimate = true
            return
        }

        val minRtt = samples.minOf { it.rttNanos }
        val filtered = samples.filter { it.rttNanos <= minRtt + RTT_FILTER_SLACK_NANOS }
        val working = if (filtered.size >= 3) filtered else samples.sortedBy { it.rttNanos }.take(minOf(4, samples.size))

        val t0 = working.first().midpointLocalNanos
        val n = working.size.toDouble()
        var sumX = 0.0
        var sumY = 0.0
        for (s in working) {
            sumX += (s.midpointLocalNanos - t0).toDouble()
            sumY += s.offsetNanos.toDouble()
        }
        val meanX = sumX / n
        val meanY = sumY / n

        var num = 0.0
        var den = 0.0
        for (s in working) {
            val dx = (s.midpointLocalNanos - t0).toDouble() - meanX
            val dy = s.offsetNanos.toDouble() - meanY
            num += dx * dy
            den += dx * dx
        }

        val slope = if (den > 1e12) (num / den).coerceIn(-MAX_DRIFT_PER_NANO, MAX_DRIFT_PER_NANO) else 0.0
        anchorLocalNanos = t0
        offsetNanosAtAnchor = meanY - slope * meanX
        driftPerNano = slope
        jitterMs = stdDev(working.map { it.rttNanos / 1e6 })
        hasEstimate = true
    }

    private fun median(values: List<Double>): Double {
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2.0
    }

    private fun stdDev(values: List<Double>): Double {
        if (values.size <= 1) return 0.0
        val mean = values.average()
        val variance = values.sumOf { (it - mean) * (it - mean) } / values.size
        return sqrt(variance)
    }

    companion object {
        const val BURST_SIZE = 16
        const val BURST_KEEP = 4
        const val WINDOW_NANOS = 60_000_000_000L
        const val RTT_FILTER_SLACK_NANOS = 3_000_000L
        const val MAX_DRIFT_PER_NANO = 500e-6 // clamp at ±500 ppm
    }
}
