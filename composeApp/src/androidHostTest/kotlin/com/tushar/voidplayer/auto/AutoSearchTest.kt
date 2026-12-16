package com.tushar.voidplayer.auto

import com.tushar.voidplayer.model.Song
import com.tushar.voidplayer.utils.SmlV2
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AutoSearchTest {

    private val song = Song(
        id = 1,
        title = "Bohemian Rhapsody",
        artist = "Queen",
        album = "A Night at the Opera",
        duration = 354000,
        uri = "content://1",
        genre = "Rock",
        bpm = 0,
        acousticEnergy = 0.5f
    )

    private fun folded(s: String) = SmlV2.foldForSearch(s)

    @Test
    fun normalizeStripsPlayPrefix() {
        assertEquals(folded("bohemian rhapsody"), AutoSearch.normalize("play bohemian rhapsody"))
        assertEquals(folded("queen"), AutoSearch.normalize("play the queen"))
        assertEquals(folded("queen"), AutoSearch.normalize("PLAY QUEEN"))
        // TRAILING_TARGET regex removes "on void player" from end
        assertEquals(folded("radiohead"), AutoSearch.normalize("play Radiohead on Void Player"))
    }

    @Test
    fun normalizeTrimsQuotes() {
        assertEquals(folded("bohemian"), AutoSearch.normalize("\"bohemian\""))
        assertEquals(folded("queen"), AutoSearch.normalize("'queen'"))
    }

    @Test
    fun scoreExactTitleMatch() {
        // "bohemian rhapsody" splits into two terms: "bohemian" (title prefix=8) + "rhapsody" (title contains=7) = 15
        val score = AutoSearch.score(song, folded("bohemian rhapsody"))
        assertNotNull(score)
        assertEquals(15, score)
    }

    @Test
    fun scorePrefixTitleMatch() {
        val score = AutoSearch.score(song, folded("bohemian"))
        assertNotNull(score)
        assertEquals(8, score)
    }

    @Test
    fun scoreContainsTitleMatch() {
        val score = AutoSearch.score(song, folded("rhapsody"))
        assertNotNull(score)
        assertEquals(7, score)
    }

    @Test
    fun scoreExactArtistMatch() {
        val score = AutoSearch.score(song, folded("queen"))
        assertNotNull(score)
        assertEquals(6, score)
    }

    @Test
    fun scorePrefixArtistMatch() {
        val score = AutoSearch.score(song, folded("qu"))
        assertNotNull(score)
        assertEquals(5, score)
    }

    @Test
    fun scoreContainsArtistMatch() {
        val score = AutoSearch.score(song, folded("uee"))
        assertNotNull(score)
        assertEquals(4, score)
    }

    @Test
    fun scoreAlbumMatch() {
        // "a night at the opera" splits into 5 terms, each matching album:
        // "a" -> album.startsWith("a")=3, "night"->album.contains=2, "at"->album.contains=2, "the"->album.contains=2, "opera"->album.contains=2 = 11
        // But "a" also matches title.contains("a")=7, "at" matches title.contains("at")=7 (wait, "bohemian rhapsody" doesn't contain "at")...
        // Actual: "a"=7 (title), "night"=2 (album), "at"=2 (album), "the"=2 (album), "opera"=2 (album) = 15
        val score = AutoSearch.score(song, folded("a night at the opera"))
        assertNotNull(score)
        assertEquals(15, score)
    }

    @Test
    fun scoreMultiTermAllMustMatch() {
        // "queen" matches artist exact (6), "bohemian" matches title prefix (8) = 14
        val score = AutoSearch.score(song, "${folded("queen")} ${folded("bohemian")}")
        assertNotNull(score)
        assertEquals(14, score)
    }

    @Test
    fun scoreNoMatchReturnsNull() {
        assertNull(AutoSearch.score(song, folded("metallica")))
        assertNull(AutoSearch.score(song, folded("unknown")))
    }

    @Test
    fun scoreEmptyQueryReturnsNull() {
        assertNull(AutoSearch.score(song, ""))
        assertNull(AutoSearch.score(song, "   "))
    }

    @Test
    fun scoreGenreMatchLowest() {
        val score = AutoSearch.score(song, folded("rock"))
        assertNotNull(score)
        assertEquals(1, score)
    }
}
