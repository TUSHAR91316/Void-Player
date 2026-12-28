package com.tushar.voidplayer.sync

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import com.tushar.voidplayer.sync.protocol.SyncProtocol
import com.tushar.voidplayer.sync.session.DiskChunkCache
import com.tushar.voidplayer.sync.transfer.ChunkStore
import java.io.IOException

/**
 * Media3 [androidx.media3.datasource.DataSource] backed by [ChunkStore] + [DiskChunkCache] (§9).
 * Blocks up to [readTimeoutMs] while requesting missing 64 KiB chunks so seeking works before the full file arrives.
 */
@UnstableApi
class SyncDataSource(
    private val chunkStore: ChunkStore,
    private val diskCache: DiskChunkCache,
    private val onNeedChunk: (offset: Long, length: Int) -> Unit,
    private val readTimeoutMs: Long = 10_000L
) : BaseDataSource(/* isNetwork = */ true) {

    private var uri: Uri? = null
    private var readOffset: Long = 0L
    private var bytesRemaining: Long = C.LENGTH_UNSET.toLong()
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        readOffset = dataSpec.position
        val total = chunkStore.totalSizeBytes
        if (readOffset < 0L || readOffset > total) {
            throw IOException("Invalid SyncDataSource offset $readOffset for size $total")
        }
        bytesRemaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            minOf(dataSpec.length, total - readOffset)
        } else {
            total - readOffset
        }
        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT

        val toRead = minOf(length.toLong(), bytesRemaining).toInt()
        val deadline = System.currentTimeMillis() + readTimeoutMs
        var requested = false

        while (!chunkStore.hasRange(readOffset, 1)) {
            if (!requested) {
                val alignedOffset = (readOffset / SyncProtocol.MAX_CHUNK_BYTES) * SyncProtocol.MAX_CHUNK_BYTES
                val chunkLen = minOf(
                    SyncProtocol.MAX_CHUNK_BYTES.toLong(),
                    chunkStore.totalSizeBytes - alignedOffset
                ).toInt()
                if (chunkLen > 0) onNeedChunk(alignedOffset, chunkLen)
                requested = true
            }
            if (System.currentTimeMillis() >= deadline) {
                throw IOException("Timed out waiting for sync chunk at offset $readOffset")
            }
            try {
                Thread.sleep(20L)
            } catch (ie: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("Interrupted waiting for sync chunk", ie)
            }
        }

        val avail = minOf(toRead.toLong(), chunkStore.contiguousBytesFrom(readOffset)).toInt()
        val data = diskCache.readChunk(chunkStore.contentKey, readOffset, avail)
        if (data.isEmpty()) return C.RESULT_END_OF_INPUT

        data.copyInto(buffer, offset)
        readOffset += data.size
        bytesRemaining -= data.size
        bytesTransferred(data.size)
        return data.size
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        if (opened) {
            opened = false
            transferEnded()
        }
    }
}
