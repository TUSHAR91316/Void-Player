package com.tushar.voidplayer.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.tushar.voidplayer.model.Playlist
import com.tushar.voidplayer.model.Song
import com.tushar.voidplayer.utils.ListeningStats

/**
 * Storage v2 SQLite database helper for Void Player on Android.
 * Stores songs, favorites, playlists, tag metadata cache, and
 * listening statistics, with an atomic one-time migration from v2.4 SharedPreferences.
 */
class VoidDatabaseHelper(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, AndroidDatabaseSchema.VERSION) {

    init {
        setWriteAheadLoggingEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) = AndroidDatabaseSchema.create(db::execSQL)

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) =
        AndroidDatabaseSchema.upgrade(oldVersion, db::execSQL)

    /**
     * Atomically migrates v2.4 SharedPreferences stores into SQLite exactly once.
     * Safe to invoke multiple times concurrently or across restarts.
     */
    fun migrateFromLegacyIfNeeded(snapshotProvider: () -> LegacyMigrationSnapshot) {
        val db = writableDatabase
        if (isMigrated(db)) return

        val snapshot = snapshotProvider()
        db.beginTransaction()
        try {
            if (isMigrated(db)) {
                db.setTransactionSuccessful()
                return
            }

            for (songId in snapshot.favoriteIds) {
                val cv = ContentValues().apply { put("song_id", songId) }
                db.insertWithOnConflict("favorites", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
            }

            snapshot.playlists.forEachIndexed { orderIdx, pl ->
                val pcv = ContentValues().apply {
                    put("id", pl.id)
                    put("name", pl.name)
                    put("sort_order", orderIdx)
                }
                db.insertWithOnConflict("playlists", null, pcv, SQLiteDatabase.CONFLICT_REPLACE)
                pl.songIds.forEachIndexed { pos, songId ->
                    val icv = ContentValues().apply {
                        put("playlist_id", pl.id)
                        put("song_id", songId)
                        put("position", pos)
                    }
                    db.insertWithOnConflict("playlist_items", null, icv, SQLiteDatabase.CONFLICT_REPLACE)
                }
            }

            for (tag in snapshot.tagCache) {
                val tcv = ContentValues().apply {
                    put("cache_key", tag.key)
                    put("modified", tag.modified)
                    put("bpm", tag.bpm)
                    put("musical_key", tag.musicalKey)
                    put("title", tag.title)
                    put("artist", tag.artist)
                    put("album", tag.album)
                    put("duration", tag.duration)
                    put("genre", tag.genre)
                    if (tag.rgTrackDb != null) put("rg_track", tag.rgTrackDb.toDouble()) else putNull("rg_track")
                    if (tag.rgAlbumDb != null) put("rg_album", tag.rgAlbumDb.toDouble()) else putNull("rg_album")
                }
                db.insertWithOnConflict("tag_cache", null, tcv, SQLiteDatabase.CONFLICT_REPLACE)
            }

            for ((songId, st) in snapshot.listeningStats) {
                val scv = ContentValues().apply {
                    put("song_id", songId)
                    put("plays", st.plays)
                    put("completions", st.completions)
                    put("skips", st.skips)
                    put("repeats", st.repeats)
                    put("last_played", st.lastPlayedEpochMillis)
                }
                db.insertWithOnConflict("listening_stats", null, scv, SQLiteDatabase.CONFLICT_REPLACE)
            }

            val mcv = ContentValues().apply {
                put("key", META_V2_MIGRATED)
                put("value", "1")
            }
            db.insertWithOnConflict("meta", null, mcv, SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun isMigrated(db: SQLiteDatabase): Boolean {
        db.rawQuery("SELECT value FROM meta WHERE key = ?", arrayOf(META_V2_MIGRATED)).use { c ->
            return c.moveToFirst() && c.getString(0) == "1"
        }
    }

    fun getFavoriteIds(): Set<Long> {
        val result = HashSet<Long>()
        readableDatabase.rawQuery("SELECT song_id FROM favorites", null).use { c ->
            while (c.moveToNext()) result.add(c.getLong(0))
        }
        return result
    }

    fun setFavorite(songId: Long, isFav: Boolean) {
        val db = writableDatabase
        if (isFav) {
            val cv = ContentValues().apply { put("song_id", songId) }
            db.insertWithOnConflict("favorites", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
        } else {
            db.delete("favorites", "song_id = ?", arrayOf(songId.toString()))
        }
    }

    fun getPlaylists(): List<Playlist> {
        val db = readableDatabase
        val heads = mutableListOf<Pair<String, String>>()
        db.rawQuery("SELECT id, name FROM playlists ORDER BY sort_order, LOWER(name)", null).use { c ->
            while (c.moveToNext()) {
                heads.add(c.getString(0) to c.getString(1))
            }
        }
        return heads.map { (id, name) ->
            val ids = mutableListOf<Long>()
            db.rawQuery(
                "SELECT song_id FROM playlist_items WHERE playlist_id = ? ORDER BY position ASC",
                arrayOf(id)
            ).use { ic ->
                while (ic.moveToNext()) ids.add(ic.getLong(0))
            }
            Playlist(id, name, ids)
        }
    }

    fun savePlaylist(playlist: Playlist) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val pcv = ContentValues().apply {
                put("id", playlist.id)
                put("name", playlist.name)
            }
            db.insertWithOnConflict("playlists", null, pcv, SQLiteDatabase.CONFLICT_REPLACE)
            db.delete("playlist_items", "playlist_id = ?", arrayOf(playlist.id))
            playlist.songIds.distinct().forEachIndexed { idx, songId ->
                val icv = ContentValues().apply {
                    put("playlist_id", playlist.id)
                    put("song_id", songId)
                    put("position", idx)
                }
                db.insertWithOnConflict("playlist_items", null, icv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun deletePlaylist(playlistId: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("playlist_items", "playlist_id = ?", arrayOf(playlistId))
            db.delete("playlists", "id = ?", arrayOf(playlistId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun loadTagCache(): MutableMap<String, LegacyTagEntry> {
        val result = LinkedHashMap<String, LegacyTagEntry>()
        readableDatabase.rawQuery(
            "SELECT cache_key, modified, bpm, musical_key, title, artist, album, duration, genre, rg_track, rg_album FROM tag_cache",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val entry = LegacyTagEntry(
                    key = c.getString(0),
                    modified = c.getLong(1),
                    bpm = c.getInt(2),
                    musicalKey = c.getString(3),
                    title = c.getString(4),
                    artist = c.getString(5),
                    album = c.getString(6),
                    duration = c.getLong(7),
                    genre = c.getString(8),
                    rgTrackDb = if (c.isNull(9)) null else c.getDouble(9).toFloat(),
                    rgAlbumDb = if (c.isNull(10)) null else c.getDouble(10).toFloat()
                )
                result[entry.key] = entry
            }
        }
        return result
    }

    fun saveTagEntries(entries: Collection<LegacyTagEntry>) {
        if (entries.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (tag in entries) {
                val cv = ContentValues().apply {
                    put("cache_key", tag.key)
                    put("modified", tag.modified)
                    put("bpm", tag.bpm)
                    put("musical_key", tag.musicalKey)
                    put("title", tag.title)
                    put("artist", tag.artist)
                    put("album", tag.album)
                    put("duration", tag.duration)
                    put("genre", tag.genre)
                    if (tag.rgTrackDb != null) put("rg_track", tag.rgTrackDb.toDouble()) else putNull("rg_track")
                    if (tag.rgAlbumDb != null) put("rg_album", tag.rgAlbumDb.toDouble()) else putNull("rg_album")
                }
                db.insertWithOnConflict("tag_cache", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun removeTagEntries(cacheKeys: Collection<String>) = inTransaction { db ->
        cacheKeys.forEach { db.delete("tag_cache", "cache_key = ?", arrayOf(it)) }
    }

    /**
     * Moves favorites, playlist entries and play counts to the right songs after a scan, then
     * remembers which file each ID stands for. Returns true when links moved.
     */
    fun reconcileSongLinks(scanned: Map<Long, SongFile>, parkedId: (String) -> Long): Boolean = inTransaction { db ->
        val known = HashMap<Long, SongFile>()
        db.rawQuery("SELECT song_id, path, duration FROM song_files", null).use { c ->
            while (c.moveToNext()) known[c.getLong(0)] = SongFile(c.getString(1), c.getLong(2))
        }
        val moves = SongLinkPlanner.plan(known, scanned, parkedId)
        AndroidDatabaseSchema.moveLinks(moves, db::execSQL)
        db.execSQL(AndroidDatabaseSchema.DELETE_UNLINKED_FILES)
        for ((id, file) in scanned) {
            val cv = ContentValues().apply {
                put("song_id", id)
                put("path", file.path)
                put("duration", file.durationMs)
            }
            db.insertWithOnConflict("song_files", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        }
        moves.isNotEmpty()
    }

    private fun <T> inTransaction(block: (SQLiteDatabase) -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        try {
            return block(db).also { db.setTransactionSuccessful() }
        } finally {
            db.endTransaction()
        }
    }

    fun replaceSongsSnapshot(songs: List<Song>) {
        val db = writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            db.delete("songs", null, null)
            for (song in songs) {
                val cv = ContentValues().apply {
                    put("id", song.id)
                    put("title", song.title)
                    put("artist", song.artist)
                    put("album", song.album)
                    put("duration", song.duration)
                    put("uri", song.uri)
                    put("genre", song.genre)
                    put("bpm", song.bpm)
                    put("musical_key", song.musicalKey)
                    put("acoustic_energy", song.acousticEnergy.toDouble())
                    put("dominant_mood", song.dominantMood)
                    if (song.replayGainTrackDb != null) put("rg_track", song.replayGainTrackDb.toDouble()) else putNull("rg_track")
                    if (song.replayGainAlbumDb != null) put("rg_album", song.replayGainAlbumDb.toDouble()) else putNull("rg_album")
                    put("folder_path", song.folderPath)
                    put("updated_at", now)
                }
                db.insertWithOnConflict("songs", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Rebuilds the library without touching MediaStore or SAF. The media library service
     * uses this on a cold start, when Android Auto binds the service before any Activity
     * has run and the in-memory [LibraryStore] is still empty (V2.7 §2.2).
     */
    fun loadSongsSnapshot(): List<Song> {
        val favoriteIds = getFavoriteIds()
        val songs = ArrayList<Song>()
        readableDatabase.rawQuery(
            """
            SELECT id, title, artist, album, duration, uri, genre, bpm, musical_key,
                   acoustic_energy, dominant_mood, rg_track, rg_album, folder_path
            FROM songs
            """.trimIndent(),
            null
        ).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                songs.add(
                    Song(
                        id = id,
                        title = c.getString(1),
                        artist = c.getString(2),
                        album = c.getString(3),
                        duration = c.getLong(4),
                        uri = c.getString(5),
                        isFavorite = id in favoriteIds,
                        genre = c.getString(6),
                        bpm = c.getInt(7),
                        musicalKey = c.getString(8),
                        acousticEnergy = c.getDouble(9).toFloat(),
                        dominantMood = c.getString(10),
                        replayGainTrackDb = if (c.isNull(11)) null else c.getDouble(11).toFloat(),
                        replayGainAlbumDb = if (c.isNull(12)) null else c.getDouble(12).toFloat(),
                        folderPath = c.getString(13)
                    )
                )
            }
        }
        return songs
    }

    fun loadListeningStats(): MutableMap<Long, ListeningStats> {
        val map = mutableMapOf<Long, ListeningStats>()
        readableDatabase.rawQuery(
            "SELECT song_id, plays, completions, skips, repeats, last_played FROM listening_stats",
            null
        ).use { c ->
            while (c.moveToNext()) {
                map[c.getLong(0)] = ListeningStats(
                    plays = c.getInt(1),
                    completions = c.getInt(2),
                    skips = c.getInt(3),
                    repeats = c.getInt(4),
                    lastPlayedEpochMillis = c.getLong(5)
                )
            }
        }
        return map
    }

    fun upsertListeningStat(songId: Long, stats: ListeningStats) {
        val cv = ContentValues().apply {
            put("song_id", songId)
            put("plays", stats.plays)
            put("completions", stats.completions)
            put("skips", stats.skips)
            put("repeats", stats.repeats)
            put("last_played", stats.lastPlayedEpochMillis)
        }
        writableDatabase.insertWithOnConflict("listening_stats", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getContentKey(songId: Long): String? {
        readableDatabase.rawQuery(
            "SELECT content_key FROM songs WHERE id = ? LIMIT 1",
            arrayOf(songId.toString())
        ).use { c ->
            if (!c.moveToFirst()) return null
            return c.getString(0).takeIf { it.isNotBlank() }
        }
    }

    fun setContentKey(songId: Long, contentKey: String) {
        val cv = ContentValues().apply { put("content_key", contentKey) }
        writableDatabase.update("songs", cv, "id = ?", arrayOf(songId.toString()))
    }

    fun findSongUriByContentKey(contentKey: String): String? {
        if (contentKey.isBlank()) return null
        readableDatabase.rawQuery(
            "SELECT uri FROM songs WHERE content_key = ? LIMIT 1",
            arrayOf(contentKey)
        ).use { c ->
            return if (c.moveToFirst()) c.getString(0) else null
        }
    }

    /** IDs and URIs of songs with this title, used to find a song another device offers. */
    fun findSongsByTitle(title: String): List<Pair<Long, String>> {
        val result = mutableListOf<Pair<Long, String>>()
        readableDatabase.rawQuery("SELECT id, uri FROM songs WHERE title = ?", arrayOf(title)).use { c ->
            while (c.moveToNext()) result += c.getLong(0) to c.getString(1)
        }
        return result
    }

    companion object {
        private const val DB_NAME = "VoidPlayer_v2.db"
        private const val META_V2_MIGRATED = "v2_migrated"

        @Volatile
        private var instance: VoidDatabaseHelper? = null

        fun getInstance(context: Context): VoidDatabaseHelper {
            return instance ?: synchronized(this) {
                instance ?: VoidDatabaseHelper(context.applicationContext).also { instance = it }
            }
        }
    }
}
