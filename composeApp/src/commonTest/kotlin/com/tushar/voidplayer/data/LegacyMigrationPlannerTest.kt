package com.tushar.voidplayer.data

import com.tushar.voidplayer.utils.ListeningStats
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LegacyMigrationPlannerTest {

    @Test
    fun parsesFavoritesPlaylistsAndLegacyFormatsCleanly() {
        assertEquals(setOf(10L, 42L), LegacyMigrationPlanner.parseFavorites(setOf("10", " 42 ", "bad")))

        assertNull(LegacyMigrationPlanner.parsePlaylistEntry("other_key", "{}"))
        assertNull(LegacyMigrationPlanner.parsePlaylistEntry("pl_", "{}"))
        assertNull(LegacyMigrationPlanner.parsePlaylistEntry("pl_1", ""))

        val jsonPlaylist = LegacyMigrationPlanner.parsePlaylistEntry(
            "pl_abc",
            """{"name":"Night \"Mix\"","songIds":[1, 2, 99]}"""
        )!!
        assertEquals("abc", jsonPlaylist.id)
        assertEquals("""Night "Mix"""", jsonPlaylist.name)
        assertEquals(listOf(1L, 2L, 99L), jsonPlaylist.songIds)

        val legacyPlaylist = LegacyMigrationPlanner.parsePlaylistEntry("pl_old", "Roadtrip:::5,6,invalid,9")!!
        assertEquals("old", legacyPlaylist.id)
        assertEquals("Roadtrip", legacyPlaylist.name)
        assertEquals(listOf(5L, 6L, 9L), legacyPlaylist.songIds)

        val fallbackName = LegacyMigrationPlanner.parsePlaylistEntry("pl_noname", ":::")!!
        assertEquals("Playlist", fallbackName.name)
        assertEquals(emptyList(), fallbackName.songIds)
    }

    @Test
    fun buildSnapshotFiltersInvalidTagsAndSortsPlaylists() {
        val snapshot = LegacyMigrationPlanner.buildSnapshot(
            rawFavoriteIds = setOf("7", "8"),
            rawPlaylists = mapOf(
                "pl_2" to """{"name":"Zebra","songIds":[2]}""",
                "pl_1" to """{"name":"Alpha","songIds":[1]}""",
                "ignore" to "junk"
            ),
            parsedTagEntries = listOf(
                LegacyTagEntry("media:1", 1000L, 120, "Am", "Title", "Artist", "Album", 2000L, "Rock", -3.2f, -4.0f),
                LegacyTagEntry("", 1000L, 0, "", "", "", "", 0L, "", null, null),
                LegacyTagEntry("media:2", 0L, 0, "", "", "", "", 0L, "", null, null)
            ),
            parsedListeningStats = mapOf(
                0L to ListeningStats(plays = 5),
                7L to ListeningStats(plays = 3, completions = 2, skips = 1, repeats = 1, lastPlayedEpochMillis = 999L)
            )
        )

        assertEquals(setOf(7L, 8L), snapshot.favoriteIds)
        assertEquals(listOf("Alpha", "Zebra"), snapshot.playlists.map { it.name })
        assertEquals(1, snapshot.tagCache.size)
        assertEquals(-3.2f, snapshot.tagCache.single().rgTrackDb)
        assertEquals(mapOf(7L to ListeningStats(3, 2, 1, 1, 999L)), snapshot.listeningStats)
    }
}
