package com.tushar.voidplayer.sync

import com.tushar.voidplayer.sync.protocol.SyncProtocol
import com.tushar.voidplayer.sync.transfer.ChunkStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChunkStoreTest {

    @Test
    fun isCompleteOnlyOnceEveryPartArrived() {
        val store = ChunkStore("abc", totalSizeBytes = 200_000L)
        assertFalse(store.isComplete())
        assertEquals(0L, store.bytesHave())

        // Receive middle chunk first
        store.markReceived(65_536L, 65_536)
        assertEquals(65_536L, store.bytesHave())

        // Fill start and end
        store.markReceived(0L, 65_536)
        store.markReceived(131_072L, 65_536)
        assertFalse(store.isComplete())
        store.markReceived(196_608L, 3_392)
        assertTrue(store.isComplete())
        assertEquals(200_000L, store.bytesHave())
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
