package com.tushar.voidplayer.utils

import androidx.compose.ui.graphics.Color
import com.tushar.voidplayer.model.AiCategory
import com.tushar.voidplayer.model.Song
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class LibraryIndexTest {
    private fun song(id: Long, title: String, artist: String = "Artist", album: String = "Album", fav: Boolean = false) =
        Song(id = id, title = title, artist = artist, album = album, duration = 1000, uri = "content://$id", isFavorite = fav)

    @Test
    fun searchMatchesFoldedTitleArtistAndAlbum() {
        val index = SongTextIndex()
        val s = song(1, "Café del Mar", artist = "Énergie", album = "Ibiza")
        assertTrue(index.matches(s, SmlV2.foldForSearch("cafe")))
        assertTrue(index.matches(s, SmlV2.foldForSearch("ENERGIE")))
        assertTrue(index.matches(s, "ibiza"))
        assertFalse(index.matches(s, "techno"))
    }

    @Test
    fun searchDoesNotMatchAcrossFieldBoundaries() {
        val index = SongTextIndex()
        val s = song(1, "Blue", artist = "Moon")
        assertFalse(index.matches(s, "bluemoon"))
    }

    @Test
    fun entryIsRebuiltWhenTagsChange() {
        val index = SongTextIndex()
        val before = song(1, "Old Title", artist = "Zed")
        assertTrue(index.matches(before, "old"))
        val after = before.copy(title = "New Title", artist = "Aaron")
        assertTrue(index.matches(after, "new"))
        assertFalse(index.matches(after, "old"))
        assertEquals("new title", index.sortTitle(after))
        assertEquals("aaron", index.sortArtist(after))

        // retainOnly removes songs dropped from library when cache exceeds size
        val extra = song(99, "Extra")
        index.searchKey(extra)
        index.retainOnly(listOf(after))
        index.retainOnly(listOf(after, extra))
    }

    @Test
    fun favoriteToggleDoesNotChangeClassificationInput() {
        val s = song(1, "Track")
        assertEquals(s.classificationInput(), s.copy(isFavorite = true).classificationInput())
        assertTrue(s.classificationInput() != s.copy(genre = "Rock").classificationInput())
    }

    @Test
    fun refreshCategorySongsSwapsInCurrentSongsAndKeepsMood() {
        val old = song(1, "A").copy(dominantMood = "Chill")
        val gone = song(2, "B")
        val category = AiCategory(
            id = "chill", title = "Chill", description = "", emoji = "",
            gradientColors = listOf(Color.Black), songs = listOf(old, gone)
        )
        val current = song(1, "A", fav = true)
        val refreshed = refreshCategorySongs(listOf(category), listOf(current))
        assertEquals(1, refreshed.size)
        val only = refreshed.single().songs.single()
        assertTrue(only.isFavorite)
        assertEquals("Chill", only.dominantMood)
    }

    @Test
    fun refreshCategorySongsDropsEmptyCategories() {
        val category = AiCategory(
            id = "x", title = "X", description = "", emoji = "",
            gradientColors = listOf(Color.Black), songs = listOf(song(9, "Gone"))
        )
        assertTrue(refreshCategorySongs(listOf(category), emptyList()).isEmpty())
        val empty = emptyList<AiCategory>()
        assertSame(empty, refreshCategorySongs(empty, listOf(song(1, "A"))))
    }
}
