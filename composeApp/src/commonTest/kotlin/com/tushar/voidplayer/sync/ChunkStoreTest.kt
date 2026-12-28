package com.tushar.voidplayer.sync

import com.tushar.voidplayer.sync.protocol.SyncProtocol
import com.tushar.voidplayer.sync.transfer.ChunkStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChunkStoreTest {

    @Test
    fun tracksOutOfOrderChunksAndReportsMissingRanges() {
        val store = ChunkStore("abc", totalSizeBytes = 200_000L)
        assertFalse(store.isComplete())
        assertEquals(0L, store.bytesHave())

        // Receive middle chunk first
        store.markReceived(65_536L, 65_536)
        assertEquals(65_536L, store.bytesHave())
        assertEquals(0L, store.contiguousBytesFrom(0L))

        val missing = store.missingChunks(fromOffset = 0L, maxCount = 4, chunkBytes = 65_536)
        assertEquals(
            listOf(0L to 65_536, 131_072L to 65_536, 196_608L to 3_392),
            missing
        )

        // Fill start and end
        store.markReceived(0L, 65_536)
        assertEquals(131_072L, store.contiguousBytesFrom(0L))
        store.markReceived(131_072L, 65_536)
        store.markReceived(196_608L, 3_392)
        assertTrue(store.isComplete())
        assertEquals(200_000L, store.bytesHave())
        assertTrue(store.missingChunks().isEmpty())
    }

    @Test
    fun asksForEachPartOnce() {
        val store = ChunkStore("abc", 40L * SyncProtocol.MAX_CHUNK_BYTES - 10)
        val requests = generateSequence { store.nextRequest() }.toList()
        assertEquals(40, requests.size)
        requests.forEach { (offset, length) -> store.markReceived(offset, length) }
        assertTrue(store.isComplete())
    }
}
