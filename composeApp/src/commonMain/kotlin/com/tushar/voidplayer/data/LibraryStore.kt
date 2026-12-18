package com.tushar.voidplayer.data

import com.tushar.voidplayer.model.Playlist
import com.tushar.voidplayer.model.Song
import com.tushar.voidplayer.utils.M3uEntry
import com.tushar.voidplayer.utils.M3uPlaylistCodec
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Shared library and playlist state store (P-07).
 *
 * Kept at application scope on Android so Activity recreations (for example dark mode or
 * locale changes) reuse the already-loaded library instead of rescanning MediaStore/SAF.
 * Single-song updates (favorites, metadata edits) mutate by O(1) ID lookup.
 */
class LibraryStore(
    private val repository: SongRepository,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default
) {
    private val _songs = MutableStateFlow<List<Song>>(emptyList())
    val songs: StateFlow<List<Song>> = _songs.asStateFlow()

    private val _playlists = MutableStateFlow<List<Playlist>>(emptyList())
    val playlists: StateFlow<List<Playlist>> = _playlists.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _favoriteCount = MutableStateFlow(0)
    val favoriteCount: StateFlow<Int> = _favoriteCount.asStateFlow()

    private val stateLock = Any()
    private var indexById = HashMap<Long, Int>()
    @Volatile private var hasLoaded = false
    @Volatile private var lastSourceKey: Pair<String?, Boolean>? = null

    suspend fun ensureLoaded(
        pickedFolderUri: String?,
        permissionGranted: Boolean,
        force: Boolean = false
    ): List<Song> {
        val sourceKey = pickedFolderUri to permissionGranted
        if (!force && hasLoaded && lastSourceKey == sourceKey) {
            return _songs.value
        }

        _isLoading.value = true
        return try {
            val loaded = when {
                pickedFolderUri != null -> repository.loadFromFolder(pickedFolderUri)
                permissionGranted -> repository.getSongs()
                else -> emptyList()
            }
            val loadedPlaylists = repository.getPlaylists()
            setLibrary(loaded, loadedPlaylists, sourceKey)
            loaded
        } finally {
            _isLoading.value = false
        }
    }

    private fun setLibrary(
        loadedSongs: List<Song>,
        loadedPlaylists: List<Playlist>,
        sourceKey: Pair<String?, Boolean>
    ) {
        synchronized(stateLock) {
            val index = HashMap<Long, Int>(loadedSongs.size * 2)
            var favs = 0
            loadedSongs.forEachIndexed { i, song ->
                index[song.id] = i
                if (song.isFavorite) favs++
            }
            indexById = index
            _songs.value = loadedSongs
            _playlists.value = loadedPlaylists
            _favoriteCount.value = favs
            lastSourceKey = sourceKey
            hasLoaded = true
        }
    }

    /**
     * Updates a single song in O(1) lookup time without scanning or rebuilding indices.
     */
    fun updateSong(updatedSong: Song) {
        synchronized(stateLock) {
            val idx = indexById[updatedSong.id] ?: return
            val current = _songs.value
            if (idx !in current.indices) return
            val oldSong = current[idx]
            val next = current.toMutableList().apply { set(idx, updatedSong) }
            _songs.value = next
            if (oldSong.isFavorite != updatedSong.isFavorite) {
                _favoriteCount.value = (_favoriteCount.value + if (updatedSong.isFavorite) 1 else -1).coerceAtLeast(0)
            }
        }
    }

    suspend fun toggleFavorite(updatedSong: Song) {
        updateSong(updatedSong)
        repository.toggleFavorite(updatedSong.id, updatedSong.isFavorite)
    }

    suspend fun createPlaylist(name: String, id: String = System.currentTimeMillis().toString(), songIds: List<Long> = emptyList()) {
        val created = Playlist(id = id, name = name, songIds = songIds.distinct())
        _playlists.value = _playlists.value + created
        repository.savePlaylist(created)
    }

    suspend fun deletePlaylist(playlistId: String) {
        _playlists.value = _playlists.value.filter { it.id != playlistId }
        repository.deletePlaylist(playlistId)
    }

    suspend fun addSongToPlaylist(playlist: Playlist, song: Song) {
        if (playlist.songIds.contains(song.id)) return
        val updated = playlist.copy(songIds = playlist.songIds + song.id)
        _playlists.value = _playlists.value.map { if (it.id == playlist.id) updated else it }
        repository.savePlaylist(updated)
    }

    suspend fun importM3uPlaylist(
        fileName: String,
        entries: List<M3uEntry>,
        id: String = System.currentTimeMillis().toString()
    ): Playlist? {
        val currentSongs = _songs.value
        val matched = withContext(computeDispatcher) {
            M3uPlaylistCodec.resolve(entries, currentSongs)
        }
        if (matched.isEmpty()) return null
        val playlistName = M3uPlaylistCodec.playlistNameFromFileName(fileName).ifBlank { "Imported Playlist" }
        val playlist = Playlist(id = id, name = playlistName, songIds = matched.map { it.id })
        _playlists.value = _playlists.value + playlist
        repository.savePlaylist(playlist)
        return playlist
    }

    fun invalidateCache() {
        hasLoaded = false
    }
}
