package com.tushar.voidplayer.data

/**
 * Schema of the Android library database. It holds plain SQL and no Android types so that
 * desktopTest can run the real upgrade steps against SQLite.
 */
internal object AndroidDatabaseSchema {
    const val VERSION = 3

    fun create(exec: (String) -> Unit) {
        exec(
            """
            CREATE TABLE IF NOT EXISTS songs (
                id INTEGER PRIMARY KEY,
                title TEXT NOT NULL,
                artist TEXT NOT NULL,
                album TEXT NOT NULL,
                duration INTEGER NOT NULL,
                uri TEXT NOT NULL,
                genre TEXT NOT NULL DEFAULT '',
                bpm INTEGER NOT NULL DEFAULT 0,
                musical_key TEXT NOT NULL DEFAULT '',
                acoustic_energy REAL NOT NULL DEFAULT 0.5,
                dominant_mood TEXT NOT NULL DEFAULT '',
                rg_track REAL,
                rg_album REAL,
                folder_path TEXT NOT NULL DEFAULT '',
                updated_at INTEGER NOT NULL DEFAULT 0,
                content_key TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )
        exec("CREATE INDEX IF NOT EXISTS idx_songs_content_key ON songs(content_key)")
        exec("CREATE TABLE IF NOT EXISTS favorites (song_id INTEGER PRIMARY KEY)")
        // The file behind each MediaStore ID, so links survive when Android reassigns IDs.
        exec("CREATE TABLE IF NOT EXISTS song_files (song_id INTEGER PRIMARY KEY, path TEXT NOT NULL, duration INTEGER NOT NULL)")
        exec("CREATE TABLE IF NOT EXISTS playlists (id TEXT PRIMARY KEY, name TEXT NOT NULL, sort_order INTEGER NOT NULL DEFAULT 0)")
        exec(
            """
            CREATE TABLE IF NOT EXISTS playlist_items (
                playlist_id TEXT NOT NULL,
                song_id INTEGER NOT NULL,
                position INTEGER NOT NULL,
                PRIMARY KEY (playlist_id, song_id)
            )
            """.trimIndent()
        )
        exec(
            """
            CREATE TABLE IF NOT EXISTS tag_cache (
                cache_key TEXT PRIMARY KEY,
                modified INTEGER NOT NULL,
                bpm INTEGER NOT NULL,
                musical_key TEXT NOT NULL,
                title TEXT NOT NULL,
                artist TEXT NOT NULL,
                album TEXT NOT NULL,
                duration INTEGER NOT NULL,
                genre TEXT NOT NULL,
                rg_track REAL,
                rg_album REAL
            )
            """.trimIndent()
        )
        exec(
            """
            CREATE TABLE IF NOT EXISTS listening_stats (
                song_id INTEGER PRIMARY KEY,
                plays INTEGER NOT NULL,
                completions INTEGER NOT NULL,
                skips INTEGER NOT NULL,
                repeats INTEGER NOT NULL,
                last_played INTEGER NOT NULL
            )
            """.trimIndent()
        )
        exec("CREATE TABLE IF NOT EXISTS meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
    }

    fun upgrade(oldVersion: Int, exec: (String) -> Unit) {
        // Before create(): its index on content_key needs the column to exist.
        if (oldVersion < 2) exec("ALTER TABLE songs ADD COLUMN content_key TEXT NOT NULL DEFAULT ''")
        if (oldVersion < 3) exec("DROP TABLE IF EXISTS songs_fts")
        create(exec)
    }

    /**
     * Moves favorites, playlist entries and play counts to new song IDs. Every link first goes
     * to a scratch table, because IDs can swap (1 -> 2 while 2 -> 1).
     */
    fun moveLinks(moves: Map<Long, Long>, exec: (String) -> Unit) {
        if (moves.isEmpty()) return
        exec("CREATE TEMP TABLE link_moves (old_id INTEGER PRIMARY KEY, new_id INTEGER NOT NULL)")
        moves.forEach { (old, new) -> exec("INSERT INTO link_moves VALUES ($old, $new)") }
        for ((table, columns) in LINK_TABLES) {
            val names = (listOf("song_id") + columns).joinToString()
            val moved = (listOf("m.new_id AS song_id") + columns.map { "t.$it" }).joinToString()
            exec("CREATE TEMP TABLE moved_rows AS SELECT $moved FROM $table t JOIN link_moves m ON m.old_id = t.song_id")
            exec("DELETE FROM $table WHERE song_id IN (SELECT old_id FROM link_moves)")
            exec("INSERT OR IGNORE INTO $table ($names) SELECT $names FROM moved_rows")
            exec("DROP TABLE moved_rows")
        }
        exec("DROP TABLE link_moves")
    }

    private val LINK_TABLES = listOf(
        "song_files" to listOf("path", "duration"),
        "playlist_items" to listOf("playlist_id", "position"),
        "listening_stats" to listOf("plays", "completions", "skips", "repeats", "last_played"),
        "favorites" to emptyList()
    )

    /** Remembered files that are gone and that nothing links to any more. */
    const val DELETE_UNLINKED_FILES =
        "DELETE FROM song_files WHERE song_id NOT IN (SELECT song_id FROM favorites) " +
            "AND song_id NOT IN (SELECT song_id FROM playlist_items) " +
            "AND song_id NOT IN (SELECT song_id FROM listening_stats)"
}
