package com.tushar.voidplayer.data

data class SongFile(val path: String, val durationMs: Long)

/**
 * Favorites, playlists and play counts are stored by song ID, but Android can give a file a
 * new ID, or an old ID to another file. This decides which links must move after a scan.
 */
object SongLinkPlanner {

    /** Returns old ID to new ID. IDs that are not in the result keep their links. */
    fun plan(known: Map<Long, SongFile>, scanned: Map<Long, SongFile>, parkedId: (path: String) -> Long): Map<Long, Long> {
        val idByPath = scanned.entries.associate { (id, file) -> file.path to id }
        val moves = HashMap<Long, Long>()
        for ((id, old) in known) {
            val now = scanned[id]
            val idAtOldPath = idByPath[old.path]
            val target = when {
                now?.path == old.path -> id
                idAtOldPath != null -> idAtOldPath
                now == null -> id // Missing for now, for example a removed SD card.
                now.durationMs == old.durationMs -> id // Same file, moved or renamed.
                else -> parkedId(old.path) // The ID belongs to another file now.
            }
            if (target != id) moves[id] = target
        }
        return moves
    }
}
