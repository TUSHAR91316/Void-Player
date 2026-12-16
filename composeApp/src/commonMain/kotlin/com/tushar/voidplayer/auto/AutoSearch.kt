package com.tushar.voidplayer.auto

import com.tushar.voidplayer.model.Song
import com.tushar.voidplayer.utils.SmlV2

/**
 * Ranking for the car's search box and for voice requests such as
 * "play Radiohead on Void Player" (V2.7 §2.3).
 *
 * Title matches beat artist matches, artist beats album, and an exact or prefix match
 * beats a match inside the middle of a word. Every term must match at least one field,
 * so "radiohead ok computer" ranks by both the artist and the album.
 */
object AutoSearch {

    /** Strips the words a voice assistant wraps around the real query, then folds it. */
    fun normalize(query: String): String {
        var value = query.trim()
        value = value.removePrefixIgnoreCase("play the ")
        value = value.removePrefixIgnoreCase("play ")
        value = value.removePrefixIgnoreCase("shuffle ")
        value = value.replace(TRAILING_TARGET, "")
        value = value.trim().trim('"', '\'')
        return SmlV2.foldForSearch(value).trim()
    }

    /**
     * Returns a positive score when every term in [foldedQuery] matches, or null when at
     * least one term does not.
     */
    fun score(song: Song, foldedQuery: String): Int? {
        if (foldedQuery.isBlank()) return null
        val title = SmlV2.foldForSearch(song.title)
        val artist = SmlV2.foldForSearch(song.artist)
        val album = SmlV2.foldForSearch(song.album)
        val genre = SmlV2.foldForSearch(song.genre)

        var total = 0
        for (term in foldedQuery.split(' ', '\u0000').filter { it.isNotBlank() }) {
            val termScore = when {
                title == term -> 9
                title.startsWith(term) -> 8
                title.contains(term) -> 7
                artist == term -> 6
                artist.startsWith(term) -> 5
                artist.contains(term) -> 4
                album.startsWith(term) -> 3
                album.contains(term) -> 2
                genre.contains(term) -> 1
                else -> return null
            }
            total += termScore
        }
        return total
    }

    private val TRAILING_TARGET = Regex("\\s+on\\s+void\\s+player\\s*$", RegexOption.IGNORE_CASE)

    private fun String.removePrefixIgnoreCase(prefix: String): String =
        if (startsWith(prefix, ignoreCase = true)) substring(prefix.length) else this
}
