package com.tushar.voidplayer.utils

import com.tushar.voidplayer.model.AiCategory
import com.tushar.voidplayer.model.Song

/**
 * Per-song derived strings for search and sorting, computed once and reused.
 *
 * Library filtering used to fold title/artist/album for every song on every keystroke and
 * lowercase them again for every sort. Entries here are keyed by song id and rebuilt only
 * when the source text changes (for example after a tag edit), so a favorite toggle or a
 * new search query costs a lookup, not a fold.
 */
class SongTextIndex {
    private class Entry(
        val title: String,
        val artist: String,
        val album: String,
        val searchKey: String,
        val sortTitle: String,
        val sortArtist: String
    )

    private val entries = HashMap<Long, Entry>()

    private fun entryFor(song: Song): Entry {
        val cached = entries[song.id]
        if (cached != null && cached.title == song.title && cached.artist == song.artist && cached.album == song.album) {
            return cached
        }
        val entry = Entry(
            title = song.title,
            artist = song.artist,
            album = song.album,
            // A separator that never occurs in folded text keeps matches from spanning fields.
            searchKey = SmlV2.foldForSearch(song.title) + '\u0000' +
                SmlV2.foldForSearch(song.artist) + '\u0000' +
                SmlV2.foldForSearch(song.album),
            sortTitle = song.title.lowercase(),
            sortArtist = song.artist.lowercase()
        )
        entries[song.id] = entry
        return entry
    }

    fun searchKey(song: Song): String = entryFor(song).searchKey
    fun sortTitle(song: Song): String = entryFor(song).sortTitle
    fun sortArtist(song: Song): String = entryFor(song).sortArtist

    /** Drops entries for songs that are no longer in the library. */
    fun retainOnly(songs: List<Song>) {
        if (entries.size <= songs.size) return
        val ids = HashSet<Long>(songs.size * 2)
        songs.forEach { ids += it.id }
        entries.keys.retainAll(ids)
    }

    /** True when [song] matches an already folded, trimmed, non-blank [foldedQuery]. */
    fun matches(song: Song, foldedQuery: String): Boolean = searchKey(song).contains(foldedQuery)
}

/**
 * The song fields that affect [AiCategorizer.classifySong]. Favorites, artwork and mood are
 * left out so that toggling a favorite does not re-run classification over the whole library.
 */
data class ClassificationInput(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val genre: String,
    val bpm: Int,
    val acousticEnergy: Float
)

fun Song.classificationInput() = ClassificationInput(id, title, artist, album, genre, bpm, acousticEnergy)

/**
 * Replaces the song copies held inside [categories] with the current library versions
 * (fresh favorite flag, artwork, tags), keeping the mood the categorizer assigned.
 * Songs that left the library are dropped, and so are categories that end up empty.
 */
fun refreshCategorySongs(categories: List<AiCategory>, songs: List<Song>): List<AiCategory> {
    if (categories.isEmpty()) return categories
    val byId = HashMap<Long, Song>(songs.size * 2)
    songs.forEach { byId[it.id] = it }
    return categories.mapNotNull { category ->
        val refreshed = category.songs.mapNotNull { old ->
            val current = byId[old.id] ?: return@mapNotNull null
            if (current.dominantMood.isBlank() && old.dominantMood.isNotBlank()) {
                current.copy(dominantMood = old.dominantMood)
            } else {
                current
            }
        }
        if (refreshed.isEmpty()) null else category.copy(songs = refreshed)
    }
}
