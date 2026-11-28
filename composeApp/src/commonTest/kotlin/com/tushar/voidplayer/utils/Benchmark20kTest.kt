package com.tushar.voidplayer.utils

import com.tushar.voidplayer.model.Song
import kotlin.test.Test
import kotlin.test.assertTrue

class Benchmark20kTest {

    private fun buildSyntheticLibrary(count: Int = 20_000): List<Song> {
        val artists = arrayOf("Télépopmusik", "Møme", "Kavinsky", "Ólafur Arnalds", "Bonobo", "Sigur Rós", "Phoenix")
        val albums = arrayOf("Chronicle", "Énergie", "Nocturne", "Mirage", "Odyssey", "Solstice")
        val genres = arrayOf("Electronic", "Synthwave", "Rock", "Ambient", "Lo-Fi", "Jazz")
        return List(count) { i ->
            Song(
                id = i + 1L,
                title = if (i % 7 == 0) "Track ${i + 1} - Café Lumière" else "Track ${i + 1} Midnight Drift",
                artist = artists[i % artists.size],
                album = albums[(i / artists.size) % albums.size],
                duration = 150_000L + (i % 180) * 1000L,
                uri = "content://media/${i + 1}",
                isFavorite = i % 20 == 0,
                genre = genres[i % genres.size],
                bpm = 70 + (i % 90)
            )
        }
    }

    @Test
    fun searchAndCategoryRefreshStayFastAt20kSongs() {
        val songs = buildSyntheticLibrary(20_000)
        val index = SongTextIndex()

        // Warm index once at library load (P-02)
        val indexStartNs = System.nanoTime()
        songs.forEach { index.searchKey(it) }
        val indexMs = (System.nanoTime() - indexStartNs) / 1_000_000.0

        // Search keystroke filter timing
        val query = SmlV2.foldForSearch("cafe lumiere")
        val filterStartNs = System.nanoTime()
        val matches = songs.filter { index.matches(it, query) }
        val filterMs = (System.nanoTime() - filterStartNs) / 1_000_000.0

        assertTrue(matches.isNotEmpty())
        println("20k Android index warmup: ${indexMs}ms, search filter: ${filterMs}ms (${matches.size} matches)")
        assertTrue(filterMs < 200.0, "20k search filter regressed: ${filterMs}ms")

        // Classification input + favorite refresh (P-01)
        val categories = AiCategorizer.categorize(songs.take(500))
        val refreshStartNs = System.nanoTime()
        val inputs = songs.map { it.classificationInput() }
        val refreshed = refreshCategorySongs(categories, songs)
        val refreshMs = (System.nanoTime() - refreshStartNs) / 1_000_000.0

        assertTrue(inputs.size == 20_000 && refreshed.isNotEmpty())
        println("20k Android classificationInput + category refresh: ${refreshMs}ms")
        assertTrue(refreshMs < 200.0, "20k category refresh regressed: ${refreshMs}ms")
    }
}
