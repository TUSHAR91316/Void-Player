package com.tushar.voidplayer.utils

import androidx.compose.ui.graphics.ImageBitmap
import com.tushar.voidplayer.toImageBitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A bounded LRU cache for [ImageBitmap] instances.
 *
 * All public operations are @Synchronized to prevent data races when bitmap
 * loading coroutines (on Dispatchers.Default) and composition reads
 * (on the Main thread) access the cache concurrently.
 */
object ImageCache {
    private val MAX_ENTRIES = if (maxMemoryMB <= 256) 30 else if (maxMemoryMB <= 512) 60 else 100

    /** Thumbnails are about 1/8 the size of full art, so many more of them fit in the same memory. */
    private val MAX_THUMB_ENTRIES = if (maxMemoryMB <= 256) 80 else if (maxMemoryMB <= 512) 160 else 300

    /** Songs known to have no embedded art; checking again would reopen the file (P-03). */
    private const val MAX_MISSES = 4000

    private val cache = object : java.util.LinkedHashMap<String, ImageBitmap>(MAX_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean {
            return size > MAX_ENTRIES
        }
    }

    private val thumbs = object : java.util.LinkedHashMap<String, ImageBitmap>(MAX_THUMB_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean {
            return size > MAX_THUMB_ENTRIES
        }
    }

    private val misses = object : java.util.LinkedHashMap<String, Unit>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Unit>?): Boolean {
            return size > MAX_MISSES
        }
    }

    @Synchronized
    fun get(key: String): ImageBitmap? = cache[key]

    @Synchronized
    fun put(key: String, bitmap: ImageBitmap) { cache[key] = bitmap }

    @Synchronized
    fun getThumb(key: String): ImageBitmap? = thumbs[key]

    @Synchronized
    fun putThumb(key: String, bitmap: ImageBitmap) { thumbs[key] = bitmap }

    @Synchronized
    fun isKnownMissing(uri: String): Boolean = misses.containsKey(uri)

    @Synchronized
    fun markMissing(uri: String) { misses[uri] = Unit }

    /** Forgets everything cached for one song, for example after its tags or cover were edited. */
    @Synchronized
    fun invalidate(key: String, uri: String) {
        cache.remove(key)
        thumbs.remove(key)
        misses.remove(uri)
    }

    @Synchronized
    fun clear() {
        cache.clear()
        thumbs.clear()
        misses.clear()
    }
}

/**
 * A bounded LRU cache for dominant accent colors derived from album art.
 *
 * Synchronized for the same reasons as [ImageCache].
 */
object ColorCache {
    private const val MAX_ENTRIES = 50

    private val cache = object : java.util.LinkedHashMap<String, androidx.compose.ui.graphics.Color>(MAX_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, androidx.compose.ui.graphics.Color>?
        ): Boolean = size > MAX_ENTRIES
    }

    @Synchronized
    fun get(key: String): androidx.compose.ui.graphics.Color? = cache[key]

    @Synchronized
    fun put(key: String, color: androidx.compose.ui.graphics.Color) { cache[key] = color }

    @Synchronized
    fun clear() = cache.clear()
}

// ------------------------------------------------------------------
// Composable helper
// ------------------------------------------------------------------

/** Decode size for list rows and the mini player (about 50 dp at up to 4x density). */
const val THUMBNAIL_PX = 192

/**
 * Loads a song's cover for display. Pass [thumbnail] = true for small surfaces: the art is
 * decoded at [THUMBNAIL_PX] and kept in a separate, larger cache. Songs without art are
 * remembered, so scrolling past them again does not reopen the file.
 */
@androidx.compose.runtime.Composable
fun rememberSongImage(
    song: com.tushar.voidplayer.model.Song,
    repository: com.tushar.voidplayer.data.SongRepository,
    thumbnail: Boolean = false
): ImageBitmap? {
    val key = song.id.toString()
    var bitmap by androidx.compose.runtime.remember(song.id, thumbnail) {
        androidx.compose.runtime.mutableStateOf(
            if (thumbnail) ImageCache.getThumb(key) ?: ImageCache.get(key) else ImageCache.get(key)
        )
    }

    androidx.compose.runtime.LaunchedEffect(song.id, thumbnail) {
        if (bitmap != null || ImageCache.isKnownMissing(song.uri)) return@LaunchedEffect
        val artBytes = repository.loadArt(song.uri)
        if (artBytes == null) {
            ImageCache.markMissing(song.uri)
            return@LaunchedEffect
        }
        val imgBitmap = withContext(Dispatchers.Default) {
            try {
                artBytes.toImageBitmap(if (thumbnail) THUMBNAIL_PX else 0)
            } catch (_: Throwable) {
                // Art data may be corrupt — return null to keep UI stable with placeholder.
                null
            }
        }
        if (imgBitmap != null) {
            if (thumbnail) ImageCache.putThumb(key, imgBitmap) else ImageCache.put(key, imgBitmap)
            bitmap = imgBitmap
        } else {
            ImageCache.markMissing(song.uri)
        }
    }

    return bitmap
}
