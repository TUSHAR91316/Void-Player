package com.tushar.voidplayer.auto

import android.content.Context
import com.tushar.voidplayer.VoidPlayerApp
import com.tushar.voidplayer.data.VoidDatabaseHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Supplies the Android Auto browse tree with a library snapshot without requiring the UI
 * to have run (V2.7 §2.2).
 *
 * On a warm start the in-memory [com.tushar.voidplayer.data.LibraryStore] is authoritative
 * because it is what the UI shows. On a cold start it is empty, so the SQLite snapshot
 * written by the last scan is used instead. A short TTL avoids rebuilding the tree for
 * every browse request while still picking up a new scan or a favourite toggle.
 */
class AutoLibrarySource(
    private val context: Context,
    private val app: VoidPlayerApp
) {
    private val mutex = Mutex()
    private val ttlMs = 30_000L

    @Volatile
    private var cached: AutoLibraryIndex? = null

    @Volatile
    private var cachedAtMs = 0L

    /**
     * Waits up to [timeoutMs] for the first load. Returns null on timeout, which the
     * callback maps to an error result instead of blocking the car's binder thread.
     */
    suspend fun awaitIndex(timeoutMs: Long = 3_000L): AutoLibraryIndex? {
        cached?.takeIf { !isStale() }?.let { return it }
        return withTimeoutOrNull(timeoutMs) {
            mutex.withLock {
                cached?.takeIf { !isStale() } ?: load()
            }
        }
    }

    fun invalidate() {
        cached = null
        cachedAtMs = 0L
    }

    private suspend fun load(): AutoLibraryIndex = withContext(Dispatchers.IO) {
        val storeSongs = app.libraryStore.songs.value
        val db = VoidDatabaseHelper.getInstance(context)
        val songs = storeSongs.ifEmpty { db.loadSongsSnapshot() }
        val storePlaylists = app.libraryStore.playlists.value
        val playlists = storePlaylists.ifEmpty { db.getPlaylists() }
        val index = AutoLibraryIndex(
            songs = songs,
            playlists = playlists,
            resumeQueueIds = app.player.resumeQueueIds()
        )
        cached = index
        cachedAtMs = System.currentTimeMillis()
        index
    }

    private fun isStale(): Boolean = System.currentTimeMillis() - cachedAtMs > ttlMs
}
