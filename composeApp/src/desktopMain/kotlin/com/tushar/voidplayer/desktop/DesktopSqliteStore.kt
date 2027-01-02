package com.tushar.voidplayer.desktop

import com.tushar.voidplayer.model.Playlist
import com.tushar.voidplayer.model.Song
import java.io.File
import java.sql.Connection
import java.sql.DriverManager

/** Size and time of a file when its tags were last read. */
internal data class FileStamp(val modified: Long, val size: Long)

internal class DesktopSqliteStore(private val dbFile: File) {

    init {
        dbFile.parentFile?.mkdirs()
        withConnection { conn ->
            conn.createStatement().use { st ->
                st.execute("PRAGMA journal_mode=WAL;")
                st.execute("PRAGMA synchronous=NORMAL;")
                st.execute(
                    """
                    CREATE TABLE IF NOT EXISTS songs (
                        id INTEGER PRIMARY KEY,
                        title TEXT NOT NULL,
                        artist TEXT NOT NULL,
                        album TEXT NOT NULL,
                        duration INTEGER NOT NULL,
                        uri TEXT NOT NULL UNIQUE,
                        year INTEGER NOT NULL DEFAULT 0,
                        track_number INTEGER NOT NULL DEFAULT 0,
                        date_added INTEGER NOT NULL DEFAULT 0,
                        genre TEXT NOT NULL DEFAULT '',
                        bpm INTEGER NOT NULL DEFAULT 0,
                        musical_key TEXT NOT NULL DEFAULT '',
                        replay_gain_track_db REAL,
                        replay_gain_album_db REAL,
                        folder_path TEXT NOT NULL DEFAULT '',
                        last_modified INTEGER NOT NULL DEFAULT 0,
                        file_size INTEGER NOT NULL DEFAULT 0,
                        content_key TEXT NOT NULL DEFAULT ''
                    );
                    """.trimIndent()
                )
                runCatching { st.execute("ALTER TABLE songs ADD COLUMN content_key TEXT NOT NULL DEFAULT '';") }
                st.execute("CREATE INDEX IF NOT EXISTS idx_songs_content_key ON songs(content_key);")
                // Search runs in memory. The triggers go first, or every insert would fail.
                st.execute("DROP TRIGGER IF EXISTS songs_ai;")
                st.execute("DROP TRIGGER IF EXISTS songs_ad;")
                st.execute("DROP TABLE IF EXISTS songs_fts;")
                st.execute(
                    """
                    CREATE TABLE IF NOT EXISTS favorites (
                        song_id INTEGER PRIMARY KEY
                    );
                    """.trimIndent()
                )
                st.execute(
                    """
                    CREATE TABLE IF NOT EXISTS playlists (
                        id TEXT PRIMARY KEY,
                        name TEXT NOT NULL,
                        created_at INTEGER NOT NULL DEFAULT 0
                    );
                    """.trimIndent()
                )
                st.execute(
                    """
                    CREATE TABLE IF NOT EXISTS playlist_songs (
                        playlist_id TEXT NOT NULL,
                        position INTEGER NOT NULL,
                        song_id INTEGER NOT NULL,
                        PRIMARY KEY (playlist_id, position)
                    );
                    """.trimIndent()
                )
                st.execute(
                    """
                    CREATE TABLE IF NOT EXISTS monitored_folders (
                        path TEXT PRIMARY KEY
                    );
                    """.trimIndent()
                )
            }
        }
    }

    private fun <T> withConnection(block: (Connection) -> T): T {
        return DriverManager.getConnection("jdbc:sqlite:${dbFile.absolutePath}").use { conn ->
            conn.createStatement().use { st -> st.execute("PRAGMA busy_timeout=5000;") }
            block(conn)
        }
    }

    fun getMonitoredFolders(): List<String> = withConnection { conn ->
        val list = mutableListOf<String>()
        conn.createStatement().use { st ->
            st.executeQuery("SELECT path FROM monitored_folders ORDER BY path ASC").use { rs ->
                while (rs.next()) list += rs.getString(1)
            }
        }
        list
    }

    fun addMonitoredFolder(path: String) = withConnection { conn ->
        conn.prepareStatement("INSERT OR IGNORE INTO monitored_folders(path) VALUES (?)").use { ps ->
            ps.setString(1, path)
            ps.executeUpdate()
        }
    }

    fun loadFileStamps(): Map<Long, FileStamp> = withConnection { conn ->
        conn.createStatement().use { st ->
            st.executeQuery("SELECT id, last_modified, file_size FROM songs").use { rs ->
                buildMap { while (rs.next()) put(rs.getLong(1), FileStamp(rs.getLong(2), rs.getLong(3))) }
            }
        }
    }

    /** Adds or replaces [songs] and deletes [removedIds]. Other rows keep their content key. */
    fun saveSongs(
        songs: List<Song>,
        stamps: Map<Long, FileStamp> = emptyMap(),
        removedIds: Collection<Long> = emptyList()
    ) = withConnection { conn ->
        conn.autoCommit = false
        try {
            conn.prepareStatement("DELETE FROM songs WHERE id = ?").use { ps ->
                removedIds.forEach {
                    ps.setLong(1, it)
                    ps.addBatch()
                }
                ps.executeBatch()
            }
            conn.prepareStatement(
                """
                INSERT OR REPLACE INTO songs(
                    id, title, artist, album, duration, uri, genre, bpm, musical_key,
                    replay_gain_track_db, replay_gain_album_db, folder_path, last_modified, file_size
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent()
            ).use { ps ->
                songs.forEach { song ->
                    ps.setLong(1, song.id)
                    ps.setString(2, song.title)
                    ps.setString(3, song.artist)
                    ps.setString(4, song.album)
                    ps.setLong(5, song.duration)
                    ps.setString(6, song.uri)
                    ps.setString(7, song.genre)
                    ps.setInt(8, song.bpm)
                    ps.setString(9, song.musicalKey)
                    if (song.replayGainTrackDb != null) ps.setFloat(10, song.replayGainTrackDb) else ps.setNull(10, java.sql.Types.REAL)
                    if (song.replayGainAlbumDb != null) ps.setFloat(11, song.replayGainAlbumDb) else ps.setNull(11, java.sql.Types.REAL)
                    ps.setString(12, song.folderPath)
                    ps.setLong(13, stamps[song.id]?.modified ?: 0L)
                    ps.setLong(14, stamps[song.id]?.size ?: 0L)
                    ps.addBatch()
                }
                ps.executeBatch()
            }
            conn.commit()
        } catch (t: Throwable) {
            runCatching { conn.rollback() }
            throw t
        } finally {
            conn.autoCommit = true
        }
    }

    fun loadSongs(): List<Song> = withConnection { conn ->
        val favIds = loadFavoriteIds(conn)
        val result = mutableListOf<Song>()
        conn.createStatement().use { st ->
            st.executeQuery(
                """
                SELECT id, title, artist, album, duration, uri,
                       genre, bpm, musical_key, replay_gain_track_db, replay_gain_album_db, folder_path
                FROM songs
                ORDER BY title COLLATE NOCASE ASC
                """.trimIndent()
            ).use { rs ->
                while (rs.next()) {
                    val id = rs.getLong(1)
                    val rgTrackObj = rs.getObject(10) as? Number
                    val rgAlbumObj = rs.getObject(11) as? Number
                    result += Song(
                        id = id,
                        title = rs.getString(2),
                        artist = rs.getString(3),
                        album = rs.getString(4),
                        duration = rs.getLong(5),
                        uri = rs.getString(6),
                        isFavorite = id in favIds,
                        genre = rs.getString(7),
                        bpm = rs.getInt(8),
                        musicalKey = rs.getString(9),
                        replayGainTrackDb = rgTrackObj?.toFloat(),
                        replayGainAlbumDb = rgAlbumObj?.toFloat(),
                        folderPath = rs.getString(12)
                    )
                }
            }
        }
        result
    }

    fun setFavorite(songId: Long, isFav: Boolean) = withConnection { conn ->
        val sql = if (isFav) "INSERT OR IGNORE INTO favorites(song_id) VALUES (?)" else "DELETE FROM favorites WHERE song_id = ?"
        conn.prepareStatement(sql).use { ps ->
            ps.setLong(1, songId)
            ps.executeUpdate()
        }
    }

    fun getPlaylists(): List<Playlist> = withConnection { conn ->
        val list = mutableListOf<Playlist>()
        conn.createStatement().use { st ->
            st.executeQuery("SELECT id, name FROM playlists ORDER BY created_at DESC").use { rs ->
                while (rs.next()) {
                    val pid = rs.getString(1)
                    val songIds = mutableListOf<Long>()
                    conn.prepareStatement(
                        "SELECT song_id FROM playlist_songs WHERE playlist_id = ? ORDER BY position ASC"
                    ).use { ps ->
                        ps.setString(1, pid)
                        ps.executeQuery().use { prs ->
                            while (prs.next()) songIds += prs.getLong(1)
                        }
                    }
                    list += Playlist(
                        id = pid,
                        name = rs.getString(2),
                        songIds = songIds
                    )
                }
            }
        }
        list
    }

    fun savePlaylist(playlist: Playlist) = withConnection { conn ->
        conn.autoCommit = false
        try {
            conn.prepareStatement(
                "INSERT OR REPLACE INTO playlists(id, name, created_at) VALUES (?, ?, ?)"
            ).use { ps ->
                ps.setString(1, playlist.id)
                ps.setString(2, playlist.name)
                ps.setLong(3, System.currentTimeMillis())
                ps.executeUpdate()
            }
            conn.prepareStatement("DELETE FROM playlist_songs WHERE playlist_id = ?").use { ps ->
                ps.setString(1, playlist.id)
                ps.executeUpdate()
            }
            conn.prepareStatement(
                "INSERT INTO playlist_songs(playlist_id, position, song_id) VALUES (?, ?, ?)"
            ).use { ps ->
                playlist.songIds.forEachIndexed { idx, sid ->
                    ps.setString(1, playlist.id)
                    ps.setInt(2, idx)
                    ps.setLong(3, sid)
                    ps.addBatch()
                }
                ps.executeBatch()
            }
            conn.commit()
        } catch (t: Throwable) {
            runCatching { conn.rollback() }
            throw t
        } finally {
            conn.autoCommit = true
        }
    }

    fun deletePlaylist(playlistId: String) = withConnection { conn ->
        conn.autoCommit = false
        try {
            conn.prepareStatement("DELETE FROM playlist_songs WHERE playlist_id = ?").use { ps ->
                ps.setString(1, playlistId)
                ps.executeUpdate()
            }
            conn.prepareStatement("DELETE FROM playlists WHERE id = ?").use { ps ->
                ps.setString(1, playlistId)
                ps.executeUpdate()
            }
            conn.commit()
        } catch (t: Throwable) {
            runCatching { conn.rollback() }
            throw t
        } finally {
            conn.autoCommit = true
        }
    }

    fun getContentKey(songId: Long): String? = withConnection { conn ->
        conn.prepareStatement("SELECT content_key FROM songs WHERE id = ? LIMIT 1").use { ps ->
            ps.setLong(1, songId)
            ps.executeQuery().use { rs ->
                if (!rs.next()) null else rs.getString(1)?.takeIf { it.isNotBlank() }
            }
        }
    }

    fun setContentKey(songId: Long, contentKey: String) = withConnection { conn ->
        conn.prepareStatement("UPDATE songs SET content_key = ? WHERE id = ?").use { ps ->
            ps.setString(1, contentKey)
            ps.setLong(2, songId)
            ps.executeUpdate()
        }
    }

    fun findSongUriByContentKey(contentKey: String): String? {
        if (contentKey.isBlank()) return null
        return withConnection { conn ->
            conn.prepareStatement("SELECT uri FROM songs WHERE content_key = ? LIMIT 1").use { ps ->
                ps.setString(1, contentKey)
                ps.executeQuery().use { rs -> if (rs.next()) rs.getString(1) else null }
            }
        }
    }

    /** IDs and paths of songs with this title, used to find a song another device offers. */
    fun findSongsByTitle(title: String): List<Pair<Long, String>> = withConnection { conn ->
        conn.prepareStatement("SELECT id, uri FROM songs WHERE title = ?").use { ps ->
            ps.setString(1, title)
            ps.executeQuery().use { rs -> buildList { while (rs.next()) add(rs.getLong(1) to rs.getString(2)) } }
        }
    }

    private fun loadFavoriteIds(conn: Connection): Set<Long> {
        val ids = HashSet<Long>()
        conn.createStatement().use { st ->
            st.executeQuery("SELECT song_id FROM favorites").use { rs ->
                while (rs.next()) ids += rs.getLong(1)
            }
        }
        return ids
    }
}
