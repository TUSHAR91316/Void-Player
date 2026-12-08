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
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LinuxSongRepositoryTest {

    @Test
    fun sqliteStorePersistsSongsFavoritesPlaylistsAndFtsSearch() {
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

        assertEquals(listOf(102L), store.searchSongs("Miles: \"Blue\""))
        assertNull(DesktopSqliteStore.sanitizeFtsQuery("   !@#   "))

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
