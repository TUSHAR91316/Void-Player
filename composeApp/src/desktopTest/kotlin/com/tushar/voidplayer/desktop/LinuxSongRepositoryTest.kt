package com.tushar.voidplayer.desktop

import com.tushar.voidplayer.model.Playlist
import com.tushar.voidplayer.model.Song
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class LinuxSongRepositoryTest {

    @Test
    fun sqliteStorePersistsSongsFavoritesAndPlaylists() {
        val dir = createTempDirectory("voidplayer-sqlite-test").toFile()
        val store = DesktopSqliteStore(File(dir, "test.db"))
        val songs = listOf(
            Song(101L, "Midnight City", "M83", "Hurry Up", 240_000, "/music/m83.flac", genre = "Electronic"),
            Song(102L, "Blue in Green", "Miles Davis", "Kind of Blue", 320_000, "/music/miles.flac", genre = "Jazz")
        )
        store.saveSongs(songs)
        store.setFavorite(102L, true)

        val loaded = store.loadSongs()
        assertEquals(2, loaded.size)
        assertTrue(loaded.first { it.id == 102L }.isFavorite)
        assertFalse(loaded.first { it.id == 101L }.isFavorite)

        val playlist = Playlist("pl-1", "Night Drive", listOf(101L, 102L))
        store.savePlaylist(playlist)
        val playlists = store.getPlaylists()
        assertEquals(1, playlists.size)
        assertEquals(listOf(101L, 102L), playlists[0].songIds)

        store.deletePlaylist("pl-1")
        assertTrue(store.getPlaylists().isEmpty())
    }

    @Test
    fun walkAudioFilesSkipsHiddenAndNomediaDirectories() {
        val root = createTempDirectory("voidplayer-scan-test").toFile()
        File(root, "keep.flac").writeBytes(byteArrayOf(0))
        val sub = File(root, "Album").apply { mkdirs() }
        File(sub, "track.mp3").writeBytes(byteArrayOf(0))
        val hidden = File(root, ".hidden").apply { mkdirs() }
        File(hidden, "secret.flac").writeBytes(byteArrayOf(0))
        val nomedia = File(root, "Ignored").apply { mkdirs() }
        File(nomedia, ".nomedia").writeText("")
        File(nomedia, "skip.flac").writeBytes(byteArrayOf(0))

        val found = mutableListOf<String>()
        LinuxSongRepository.walkAudioFiles(root, root, HashSet<Path>()) { file ->
            found += file.name
        }
        assertEquals(setOf("keep.flac", "track.mp3"), found.toSet())
    }

    @Test
    fun repositoryScansFolderAndLoadsSiblingLyrics() = runBlocking {
        val root = createTempDirectory("voidplayer-repo-test").toFile()
        val dbDir = createTempDirectory("voidplayer-repo-db").toFile()
        val store = DesktopSqliteStore(File(dbDir, "repo.db"))
        val repo = LinuxSongRepository(
            store = store,
            settingsFile = File(dbDir, "settings.json"),
            lyricsCacheDir = File(dbDir, "lyrics"),
            defaultMusicDir = root
        )
        val track = File(root, "01 Song.flac").apply { writeBytes(byteArrayOf(0)) }
        File(root, "01 Song.lrc").writeText("[00:01.00]Hello Linux")

        val songs = repo.loadFromFolder(root.absolutePath)
        assertEquals(1, songs.size)
        assertEquals(track.absolutePath, songs[0].uri)
        assertEquals("[00:01.00]Hello Linux", repo.loadLyrics(songs[0]))

        val id1 = LinuxSongRepository.stablePathId("/music/a.flac")
        val id2 = LinuxSongRepository.stablePathId("/music/b.flac")
        assertNotEquals(id1, id2)
    }

    @Test
    fun olderDatabaseWithSearchTriggersStillAcceptsSongs() {
        val file = File(createTempDirectory("voidplayer-old-db").toFile(), "old.db")
        DesktopSqliteStore(file)
        java.sql.DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { conn ->
            conn.createStatement().use { st ->
                st.execute("CREATE VIRTUAL TABLE songs_fts USING fts5(title, content='songs', content_rowid='id')")
                st.execute("CREATE TRIGGER songs_ai AFTER INSERT ON songs BEGIN INSERT INTO songs_fts(rowid, title) VALUES (new.id, new.title); END")
            }
        }
        val store = DesktopSqliteStore(file)
        store.saveSongs(listOf(Song(1L, "T", "A", duration = 1L, uri = "/a.flac")))
        assertEquals(1, store.loadSongs().size)
    }

    @Test
    fun rescanReadsOnlyChangedFilesAndKeepsSongsOfUnmountedFolders() = runBlocking {
        val root = createTempDirectory("voidplayer-rescan").toFile()
        val usb = File(root, "usb").apply { mkdirs() }
        val music = File(root, "music").apply { mkdirs() }
        val dbDir = createTempDirectory("voidplayer-rescan-db").toFile()
        val store = DesktopSqliteStore(File(dbDir, "repo.db"))
        val repo = LinuxSongRepository(store, File(dbDir, "settings.json"), File(dbDir, "lyrics"), music)
        val a = File(music, "a.flac").apply { writeBytes(byteArrayOf(0)) }
        val b = File(music, "b.flac").apply { writeBytes(byteArrayOf(0)) }
        val c = File(usb, "c.flac").apply { writeBytes(byteArrayOf(0)) }
        repo.loadFromFolder(music.absolutePath)
        val ids = repo.loadFromFolder(usb.absolutePath).associate { it.title to it.id }
        assertEquals(setOf("a", "b", "c"), ids.keys)
        ids.values.forEach { store.setContentKey(it, "key") }

        assertFalse(repo.rescanAll(), "nothing changed")

        b.writeBytes(byteArrayOf(0, 0)) // Changed, so it is read again and its content key goes.
        a.delete()
        c.delete()
        usb.delete()
        assertTrue(repo.rescanAll())
        assertEquals(setOf("b", "c"), store.loadSongs().map { it.title }.toSet())
        assertEquals(null, store.getContentKey(ids.getValue("b")))
        assertEquals("key", store.getContentKey(ids.getValue("c")))
    }

    @Test
    fun settingsWritersDoNotOverwriteEachOther() {
        val file = File(createTempDirectory("voidplayer-settings").toFile(), "settings.json")
        val threads = listOf("player", "library").map { key ->
            Thread { for (i in 1..100) DesktopSettings.update(file) { it.put(key, i) } }.apply { start() }
        }
        threads.forEach { it.join() }
        val saved = DesktopSettings.read(file)
        assertEquals(100, saved.getInt("player"))
        assertEquals(100, saved.getInt("library"))
    }

    @Test
    fun folderWatcherSeesFilesInNewFolders() {
        val dir = createTempDirectory("voidplayer-watch-new").toFile()
        val changes = java.util.concurrent.Semaphore(0)
        LinuxFolderWatcher(maxWatches = 16, debounceMs = 50L).use { watcher ->
            assertTrue(watcher.start(listOf(dir.absolutePath)) { changes.release() })
            val album = File(dir, "Album").apply { mkdirs() }
            assertTrue(changes.tryAcquire(3, java.util.concurrent.TimeUnit.SECONDS))
            Thread.sleep(200)
            changes.drainPermits()
            File(album, "new.flac").writeBytes(byteArrayOf(1))
            assertTrue(changes.tryAcquire(3, java.util.concurrent.TimeUnit.SECONDS))
        }
    }

    @Test
    fun folderWatcherDetectsFileCreationWithDebounce() {
        val dir = createTempDirectory("voidplayer-watch-test").toFile()
        val latch = java.util.concurrent.CountDownLatch(1)
        val watcher = LinuxFolderWatcher(maxWatches = 16, debounceMs = 100L)
        try {
            assertTrue(watcher.start(listOf(dir.absolutePath)) { latch.countDown() })
            File(dir, "new_track.flac").writeBytes(byteArrayOf(1, 2, 3))
            assertTrue(latch.await(3, java.util.concurrent.TimeUnit.SECONDS))
        } finally {
            watcher.close()
        }
    }
}
