package com.tushar.voidplayer.sync.transfer

import com.tushar.voidplayer.sync.protocol.SyncProtocol

/**
 * Tracks received byte ranges for a single track transferred via 64 KiB pull chunks (§5.2, §9).
 */
class ChunkStore(val contentKey: String, val totalSizeBytes: Long) {
    private val receivedRanges = ArrayList<LongRange>()
    private val lock = Any()
    private var nextRequestOffset = 0L

    init {
        require(totalSizeBytes >= 0L) { "totalSizeBytes must be non-negative" }
    }

    /** The next part to ask the host for. Each part is returned once; null means all were asked for. */
    fun nextRequest(): Pair<Long, Int>? = synchronized(lock) {
        if (nextRequestOffset >= totalSizeBytes) return null
        val length = minOf(SyncProtocol.MAX_CHUNK_BYTES.toLong(), totalSizeBytes - nextRequestOffset).toInt()
        (nextRequestOffset to length).also { nextRequestOffset += length }
    }

    fun markReceived(offset: Long, length: Int) {
        if (length <= 0 || offset < 0L || offset >= totalSizeBytes) return
        val endInclusive = minOf(offset + length - 1, totalSizeBytes - 1)
        val newRange = offset..endInclusive
        synchronized(lock) {
            receivedRanges.add(newRange)
            mergeRanges()
        }
    }

    fun bytesHave(): Long = synchronized(lock) {
        receivedRanges.sumOf { it.last - it.first + 1L }
    }

    fun contiguousBytesFrom(startOffset: Long = 0L): Long = synchronized(lock) {
        var cursor = startOffset.coerceAtLeast(0L)
        for (r in receivedRanges) {
            if (r.last < cursor) continue
            if (r.first > cursor) break
            cursor = r.last + 1L
        }
        (cursor - startOffset.coerceAtLeast(0L)).coerceAtLeast(0L)
    }

    fun isComplete(): Boolean = bytesHave() >= totalSizeBytes

    fun hasRange(offset: Long, length: Int): Boolean = contiguousBytesFrom(offset) >= length.toLong()

    fun missingChunks(
        fromOffset: Long = 0L,
        maxCount: Int = 8,
        chunkBytes: Int = SyncProtocol.MAX_CHUNK_BYTES
    ): List<Pair<Long, Int>> = synchronized(lock) {
        if (totalSizeBytes == 0L || maxCount <= 0) return emptyList()
        val result = ArrayList<Pair<Long, Int>>(maxCount)
        var cursor = fromOffset.coerceIn(0L, totalSizeBytes)
        for (r in receivedRanges) {
            if (result.size >= maxCount) break
            if (r.last < cursor) continue
            while (cursor < r.first && result.size < maxCount) {
                val len = minOf(chunkBytes.toLong(), r.first - cursor).toInt()
                result += cursor to len
                cursor += len
            }
            if (cursor <= r.last) cursor = r.last + 1L
        }
        while (cursor < totalSizeBytes && result.size < maxCount) {
            val len = minOf(chunkBytes.toLong(), totalSizeBytes - cursor).toInt()
            result += cursor to len
            cursor += len
        }
        result
    }

    private fun mergeRanges() {
        if (receivedRanges.size <= 1) return
        receivedRanges.sortBy { it.first }
        val merged = ArrayList<LongRange>(receivedRanges.size)
        var current = receivedRanges[0]
        for (i in 1 until receivedRanges.size) {
            val next = receivedRanges[i]
            current = if (next.first <= current.last + 1L) {
                current.first..maxOf(current.last, next.last)
            } else {
                merged.add(current)
                next
            }
        }
        merged.add(current)
        receivedRanges.clear()
        receivedRanges.addAll(merged)
    }
}
