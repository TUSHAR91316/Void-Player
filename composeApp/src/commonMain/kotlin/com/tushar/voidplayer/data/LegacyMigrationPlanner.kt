package com.tushar.voidplayer.data

import com.tushar.voidplayer.model.Playlist
import com.tushar.voidplayer.utils.ListeningStats

data class LegacyTagEntry(
    val key: String,
    val modified: Long,
    val bpm: Int,
    val musicalKey: String,
    val title: String,
    val artist: String,
    val album: String,
    val duration: Long,
    val genre: String,
    val rgTrackDb: Float?,
    val rgAlbumDb: Float?
)

data class LegacyMigrationSnapshot(
    val favoriteIds: Set<Long>,
    val playlists: List<Playlist>,
    val tagCache: List<LegacyTagEntry>,
    val listeningStats: Map<Long, ListeningStats>
)

/**
 * Pure parser for v2.4 SharedPreferences records used when migrating one-time into SQLite v2.
 * Kept free of `android.*` APIs so full migration parsing can be unit-tested on JVM.
 */
object LegacyMigrationPlanner {

    fun parseFavorites(rawIds: Set<String>): Set<Long> =
        rawIds.mapNotNull { it.trim().toLongOrNull() }.toSet()

    fun parsePlaylistEntry(prefKey: String, rawValue: String?): Playlist? {
        if (!prefKey.startsWith("pl_") || rawValue.isNullOrBlank()) return null
        val id = prefKey.removePrefix("pl_")
        if (id.isBlank()) return null

        val trimmed = rawValue.trim()
        if (trimmed.startsWith("{")) {
            val name = extractJsonString(trimmed, "name").ifBlank { "Playlist" }
            val songIds = extractJsonLongArray(trimmed, "songIds")
            return Playlist(id = id, name = name, songIds = songIds)
        }

        // Legacy "Name:::id1,id2" representation
        val parts = trimmed.split(":::", limit = 2)
        val name = parts.getOrNull(0)?.trim()?.ifBlank { "Playlist" } ?: "Playlist"
        val songIds = parts.getOrNull(1).orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() }
        return Playlist(id = id, name = name, songIds = songIds)
    }

    fun buildSnapshot(
        rawFavoriteIds: Set<String>,
        rawPlaylists: Map<String, String>,
        parsedTagEntries: List<LegacyTagEntry>,
        parsedListeningStats: Map<Long, ListeningStats>
    ): LegacyMigrationSnapshot {
        val playlists = rawPlaylists.entries
            .mapNotNull { (key, value) -> parsePlaylistEntry(key, value) }
            .sortedBy { it.name.lowercase() }
        return LegacyMigrationSnapshot(
            favoriteIds = parseFavorites(rawFavoriteIds),
            playlists = playlists,
            tagCache = parsedTagEntries.filter { it.key.isNotBlank() && it.modified > 0L },
            listeningStats = parsedListeningStats.filterKeys { it != 0L }
        )
    }

    private fun extractJsonString(json: String, field: String): String {
        val regex = Regex(""""${Regex.escape(field)}"\s*:\s*"((?:\\.|[^"\\])*)"""")
        val match = regex.find(json) ?: return ""
        return match.groupValues[1]
            .replace("\\\"", "\"")
            .replace("\\\\", "\\")
    }

    private fun extractJsonLongArray(json: String, field: String): List<Long> {
        val regex = Regex(""""${Regex.escape(field)}"\s*:\s*\[([^\]]*)]""")
        val match = regex.find(json) ?: return emptyList()
        return match.groupValues[1]
            .split(',')
            .mapNotNull { it.trim().toLongOrNull() }
    }
}
