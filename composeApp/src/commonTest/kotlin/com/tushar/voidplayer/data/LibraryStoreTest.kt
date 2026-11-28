package com.tushar.voidplayer.data

import com.tushar.voidplayer.model.Playlist
import com.tushar.voidplayer.model.Song
import com.tushar.voidplayer.utils.M3uEntry
import com.tushar.voidplayer.utils.UpdateInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LibraryStoreTest {

    private class FakeSongRepository(initialSongs: List<Song> = emptyList()) : SongRepository {
        var songList = initialSongs
        var getSongsCalls = 0
        var loadFromFolderCalls = 0
        val savedFavorites = mutableMapOf<Long, Boolean>()
        val savedPlaylists = mutableMapOf<String, Playlist>()

        override suspend fun getSongs(): List<Song> {
            getSongsCalls++
            return songList
        }

        override suspend fun loadFromFolder(uriString: String): List<Song> {
            loadFromFolderCalls++
            return songList
        }

        override suspend fun loadArt(uriString: String): ByteArray? = null

        override suspend fun toggleFavorite(songId: Long, isFav: Boolean) {
            savedFavorites[songId] = isFav
        }

        override suspend fun loadLyrics(song: Song): String? = null
        override suspend fun loadLyrics(uriString: String): String? = null
        override suspend fun fetchOnlineLyrics(song: Song): String? = null
        override suspend fun searchOnlineLyrics(query: String): List<LyricsSearchResult> = emptyList()
        override suspend fun isOnlineLyricsEnabled(): Boolean = false
        override suspend fun setOnlineLyricsEnabled(enabled: Boolean) {}
        override suspend fun saveLyrics(song: Song, lrcContent: String) {}
        override suspend fun getPlaylists(): List<Playlist> = savedPlaylists.values.toList()
        override suspend fun savePlaylist(playlist: Playlist) {
            savedPlaylists[playlist.id] = playlist
        }
        override suspend fun deletePlaylist(playlistId: String) {
            savedPlaylists.remove(playlistId)
        }
        override suspend fun checkForUpdates(): UpdateInfo =
            UpdateInfo(false, "2.5.0", "2.5.0", "", null, "", false)
    }

    private fun song(id: Long, title: String, fav: Boolean = false) =
        Song(id = id, title = title, artist = "Artist", album = "Album", duration = 120_000L, uri = "content://song/$id", isFavorite = fav)

    @Test
    fun ensureLoadedSkipsRescanForSameSourceAndReloadsWhenSourceOrForceChanges() = runBlocking {
        val repo = FakeSongRepository(listOf(song(1, "Track 1")))
        val store = LibraryStore(repo, Dispatchers.Unconfined)

        store.ensureLoaded(pickedFolderUri = null, permissionGranted = true)
        assertEquals(1, repo.getSongsCalls)
        assertEquals(1, store.songs.value.size)

        // Simulates dark-mode or locale Activity recreation with identical source parameters
        store.ensureLoaded(pickedFolderUri = null, permissionGranted = true)
        assertEquals(1, repo.getSongsCalls)

        // Force reload hits repository again
        repo.songList = listOf(song(1, "Track 1"), song(2, "Track 2"))
        store.ensureLoaded(pickedFolderUri = null, permissionGranted = true, force = true)
        assertEquals(2, repo.getSongsCalls)
        assertEquals(2, store.songs.value.size)

        // Switching to a picked folder calls loadFromFolder
        store.ensureLoaded(pickedFolderUri = "content://tree/music", permissionGranted = true)
        assertEquals(1, repo.loadFromFolderCalls)
    }

    @Test
    fun updateAndToggleFavoriteKeepCountAccurateInO1() = runBlocking {
        val s1 = song(1, "A", fav = false)
        val s2 = song(2, "B", fav = true)
        val repo = FakeSongRepository(listOf(s1, s2))
        val store = LibraryStore(repo, Dispatchers.Unconfined)
        store.ensureLoaded(null, permissionGranted = true)

        assertEquals(1, store.favoriteCount.value)

        store.toggleFavorite(s1.copy(isFavorite = true))
        assertEquals(2, store.favoriteCount.value)
        assertTrue(store.songs.value[0].isFavorite)
        assertEquals(true, repo.savedFavorites[1L])

        store.toggleFavorite(s2.copy(isFavorite = false))
        assertEquals(1, store.favoriteCount.value)
        assertFalse(store.songs.value[1].isFavorite)
        assertEquals(false, repo.savedFavorites[2L])
    }

    @Test
    fun playlistCrudAndM3uImportUpdateStoreAndRepository() = runBlocking {
        val s1 = song(1, "Alpha")
        val s2 = song(2, "Beta")
        val repo = FakeSongRepository(listOf(s1, s2))
        val store = LibraryStore(repo, Dispatchers.Unconfined)
        store.ensureLoaded(null, permissionGranted = true)

        store.createPlaylist("Focus", id = "pl_1")
        assertEquals(1, store.playlists.value.size)
        assertTrue(repo.savedPlaylists.containsKey("pl_1"))

        store.addSongToPlaylist(store.playlists.value[0], s1)
        assertEquals(listOf(1L), store.playlists.value[0].songIds)

        val imported = store.importM3uPlaylist(
            fileName = "Road Trip.m3u8",
            entries = listOf(M3uEntry("content://song/2", "Beta", 120L)),
            id = "pl_2"
        )
        assertNotNull(imported)
        assertEquals("Road Trip", imported.name)
        assertEquals(2, store.playlists.value.size)

        val emptyImport = store.importM3uPlaylist("Empty.m3u", listOf(M3uEntry("missing.mp3", "Missing", 0L)))
        assertNull(emptyImport)

        store.deletePlaylist("pl_1")
        assertEquals(1, store.playlists.value.size)
        assertFalse(repo.savedPlaylists.containsKey("pl_1"))
    }

    @Test
    fun edgeCasesCoverPermissionDeniedInvalidateBlankNameAndDuplicates() = runBlocking {
        val s1 = song(1, "One", fav = false)
        val repo = FakeSongRepository(listOf(s1))
        val store = LibraryStore(repo, Dispatchers.Unconfined)

        // Permission denied returns empty without calling MediaStore
        val denied = store.ensureLoaded(pickedFolderUri = null, permissionGranted = false)
        assertTrue(denied.isEmpty())
        assertEquals(0, repo.getSongsCalls)

        // Grant permission and load
        store.ensureLoaded(pickedFolderUri = null, permissionGranted = true)
        assertEquals(1, repo.getSongsCalls)

        // Invalidate forces repository reload even with identical source key
        store.invalidateCache()
        store.ensureLoaded(pickedFolderUri = null, permissionGranted = true)
        assertEquals(2, repo.getSongsCalls)

        // updateSong for missing id or unchanged favorite keeps favoriteCount untouched
        store.updateSong(song(999L, "Missing", fav = true))
        store.updateSong(s1.copy(title = "Renamed"))
        assertEquals(0, store.favoriteCount.value)

        // Duplicate playlist song add is ignored
        store.createPlaylist("Mix", id = "p_dup")
        val pl = store.playlists.value.single()
        store.addSongToPlaylist(pl, s1)
        store.addSongToPlaylist(store.playlists.value.single(), s1)
        assertEquals(1, store.playlists.value.single().songIds.size)

        // Blank M3U filename falls back to "Imported Playlist"
        val fallback = store.importM3uPlaylist(".m3u8", listOf(M3uEntry("content://song/1", "One", 10L)), id = "p_fb")
        assertEquals("Imported Playlist", fallback?.name)
    }
}
