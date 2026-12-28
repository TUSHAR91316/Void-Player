package com.tushar.voidplayer.desktop

import com.tushar.voidplayer.data.JaudioTaggerCodec
import com.tushar.voidplayer.data.LyricsSearchResult
import com.tushar.voidplayer.data.SongRepository
import com.tushar.voidplayer.model.Playlist
import com.tushar.voidplayer.model.Song
import com.tushar.voidplayer.model.SongTagEdits
import com.tushar.voidplayer.utils.GitHubReleaseChecker
import com.tushar.voidplayer.utils.LrclibApi
import com.tushar.voidplayer.utils.UpdateInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

class LinuxSongRepository internal constructor(
    private val store: DesktopSqliteStore = DesktopSqliteStore(XdgPaths.databaseFile),
    private val settingsFile: File = XdgPaths.settingsFile,
    private val lyricsCacheDir: File = XdgPaths.lyricsCacheDir,
    private val defaultMusicDir: File = XdgPaths.musicDir
) : SongRepository {

    private val scanMutex = Mutex()

    override suspend fun getSongs(): List<Song> = withContext(Dispatchers.IO) {
        if (store.getMonitoredFolders().isEmpty() && defaultMusicDir.isDirectory) {
            store.addMonitoredFolder(defaultMusicDir.absolutePath)
        }
        val existing = store.loadSongs()
        if (existing.isNotEmpty()) return@withContext existing
        scanFolders()
        store.loadSongs()
    }

    override suspend fun loadFromFolder(uriString: String): List<Song> = withContext(Dispatchers.IO) {
        val folder = File(uriString)
        if (folder.exists() && folder.isDirectory) {
            store.addMonitoredFolder(folder.absolutePath)
        }
        scanFolders()
        store.loadSongs()
    }

    fun monitoredFolders(): List<String> = store.getMonitoredFolders()

    /** Returns true when the library changed. */
    suspend fun rescanAll(): Boolean = withContext(Dispatchers.IO) {
        scanFolders()
    }

    private suspend fun scanFolders(): Boolean = scanMutex.withLock {
        // Read inside the lock, so a scan never works with a list that is out of date.
        val folders = store.getMonitoredFolders()
        if (folders.isEmpty()) return false
        val previous = store.loadSongs().associateBy { it.id }
        val stamps = store.loadFileStamps()
        val found = HashSet<Long>()
        val changed = ArrayList<Song>()
        val newStamps = HashMap<Long, FileStamp>()
        val seenRealDirs = HashSet<Path>()

        folders.forEach { folderPath ->
            val root = File(folderPath)
            if (!root.isDirectory) {
                // A drive that is not mounted right now keeps its songs.
                val prefix = root.absolutePath + File.separator
                previous.values.filter { it.uri.startsWith(prefix) }.forEach { found += it.id }
                return@forEach
            }
            walkAudioFiles(root, root, seenRealDirs) { file ->
                val id = stablePathId(file.absolutePath)
                if (!found.add(id)) return@walkAudioFiles
                val stamp = FileStamp(file.lastModified(), file.length())
                val folder = libraryFolder(root, file)
                val prev = previous[id]
                if (prev != null && stamps[id] == stamp) {
                    if (prev.folderPath == folder) return@walkAudioFiles
                    changed += prev.copy(folderPath = folder)
                } else {
                    changed += readSong(id, file, folder)
                }
                newStamps[id] = stamp
            }
        }
        val removed = previous.keys - found
        if (changed.isEmpty() && removed.isEmpty()) return false
        store.saveSongs(changed, newStamps, removed)
        true
    }

    private fun libraryFolder(root: File, file: File): String = runCatching {
        file.parentFile?.toPath()?.let { parent ->
            val rel = root.toPath().relativize(parent).toString().replace('\\', '/')
            if (rel.isBlank() || rel == ".") root.name else "${root.name}/$rel"
        }
    }.getOrNull() ?: file.parentFile?.name.orEmpty()

    private fun readSong(id: Long, file: File, folder: String): Song {
        val parsed = JaudioTaggerCodec.readMetadata(file)
        return Song(
            id = id,
            title = parsed?.title ?: file.nameWithoutExtension,
            artist = parsed?.artist ?: "Unknown Artist",
            album = parsed?.album ?: "Unknown Album",
            duration = parsed?.durationMs ?: 0L,
            uri = file.absolutePath,
            genre = parsed?.genre ?: "",
            bpm = parsed?.bpm ?: 0,
            musicalKey = parsed?.initialKey ?: "",
            replayGainTrackDb = parsed?.replayGainTrackDb,
            replayGainAlbumDb = parsed?.replayGainAlbumDb,
            folderPath = folder
        )
    }

    override suspend fun loadArt(uriString: String): ByteArray? = withContext(Dispatchers.IO) {
        JaudioTaggerCodec.readMetadata(File(uriString))?.artworkBytes
    }

    override suspend fun readSongTags(song: Song): SongTagEdits? = withContext(Dispatchers.IO) {
        val meta = JaudioTaggerCodec.readMetadata(File(song.uri)) ?: return@withContext null
        SongTagEdits(
            title = meta.title,
            artist = meta.artist,
            album = meta.album,
            year = if (meta.year > 0) meta.year.toString() else "",
            genre = meta.genre,
            track = if (meta.trackNumber > 0) meta.trackNumber.toString() else "",
            bpm = meta.bpm?.toString() ?: "",
            musicalKey = meta.initialKey,
            lyrics = meta.lyrics
        )
    }

    override suspend fun updateSongTags(song: Song, edits: SongTagEdits, coverBytes: ByteArray?): Boolean =
        withContext(Dispatchers.IO) {
            val file = File(song.uri)
            val ok = JaudioTaggerCodec.writeTags(file, edits, coverBytes)
            if (ok) {
                val cachedLrc = File(lyricsCacheDir, "${song.id}.lrc")
                if (edits.lyrics.isNotBlank()) {
                    runCatching { cachedLrc.writeText(edits.lyrics) }
                } else if (cachedLrc.exists()) {
                    runCatching { cachedLrc.delete() }
                }
            }
            ok
        }

    override suspend fun toggleFavorite(songId: Long, isFav: Boolean) {
        withContext(Dispatchers.IO) {
            store.setFavorite(songId, isFav)
        }
    }

    override suspend fun loadLyrics(song: Song): String? = withContext(Dispatchers.IO) {
        val cachedFile = File(lyricsCacheDir, "${song.id}.lrc")
        if (cachedFile.exists()) {
            try {
                val text = cachedFile.readText()
                if (text.isNotBlank()) return@withContext text
            } catch (e: Throwable) {
                System.err.println("LinuxSongRepository: Failed to read cached lyrics for ${song.id}: ${e.message}")
                return@withContext null
            }
        }
        loadLyrics(song.uri)
    }

    override suspend fun loadLyrics(uriString: String): String? = withContext(Dispatchers.IO) {
        val file = File(uriString)
        val parent = file.parentFile
        if (parent != null && parent.isDirectory) {
            val base = file.nameWithoutExtension
            val sibling = listOf(File(parent, "$base.lrc"), File(parent, "$base.LRC"))
                .firstOrNull { it.exists() && it.isFile }
            if (sibling != null) {
                runCatching { sibling.readText() }.getOrNull()?.takeIf { it.isNotBlank() }?.let { return@withContext it }
            }
        }
        JaudioTaggerCodec.readMetadata(file)?.lyrics?.takeIf { it.isNotBlank() }
    }

    override suspend fun fetchOnlineLyrics(song: Song): String? = withContext(Dispatchers.IO) {
        val cachedFile = File(lyricsCacheDir, "${song.id}.lrc")
        if (cachedFile.exists()) {
            try {
                val text = cachedFile.readText()
                if (text.isNotBlank()) return@withContext text
            } catch (e: Throwable) {
                System.err.println("LinuxSongRepository: Failed to read cached lyrics: ${e.message}")
                return@withContext null
            }
        }
        val result = LrclibApi.getLyrics(
            trackName = song.title,
            artistName = song.artist,
            albumName = song.album,
            durationSeconds = (song.duration / 1000L).toInt()
        )
        val lyrics = result?.syncedLyrics ?: result?.plainLyrics
        if (!lyrics.isNullOrBlank()) {
            saveLyrics(song, lyrics)
            return@withContext lyrics
        }
        null
    }

    override suspend fun searchOnlineLyrics(query: String): List<LyricsSearchResult> =
        LrclibApi.searchLyrics(query)

    override suspend fun isOnlineLyricsEnabled(): Boolean =
        readSettingBoolean("onlineLyricsEnabled", default = false)

    override suspend fun setOnlineLyricsEnabled(enabled: Boolean) {
        writeSetting("onlineLyricsEnabled", enabled)
    }

    override fun uiTheme(): String = readSettingString("uiTheme", default = "graphite")

    override fun setUiTheme(key: String) {
        writeSetting("uiTheme", key)
    }

    override fun isFdroidBuild(): Boolean = !System.getenv("FLATPAK_ID").isNullOrBlank()

    override fun appVersionName(): String = DesktopBuildInfo.version

    override suspend fun saveLyrics(song: Song, lrcContent: String) = withContext(Dispatchers.IO) {
        lyricsCacheDir.mkdirs()
        runCatching { File(lyricsCacheDir, "${song.id}.lrc").writeText(lrcContent) }
        Unit
    }

    override suspend fun getPlaylists(): List<Playlist> = withContext(Dispatchers.IO) {
        store.getPlaylists()
    }

    override suspend fun savePlaylist(playlist: Playlist) = withContext(Dispatchers.IO) {
        store.savePlaylist(playlist)
    }

    override suspend fun deletePlaylist(playlistId: String) {
        withContext(Dispatchers.IO) {
            store.deletePlaylist(playlistId)
        }
    }

    override suspend fun checkForUpdates(): UpdateInfo {
        val inFlatpak = !System.getenv("FLATPAK_ID").isNullOrBlank()
        return GitHubReleaseChecker.checkLatestRelease(
            currentVersion = appVersionName(),
            userAgentPlatform = "Linux",
            preferredAssetExtensions = listOf(".AppImage", ".deb"),
            isManagedExternally = inFlatpak,
            managedMessage = "Updates are managed by Flatpak / Flathub."
        )
    }

    private fun readSettingBoolean(key: String, default: Boolean): Boolean =
        runCatching { DesktopSettings.read(settingsFile).optBoolean(key, default) }.getOrDefault(default)

    private fun readSettingString(key: String, default: String): String =
        runCatching { DesktopSettings.read(settingsFile).optString(key, default) }.getOrDefault(default)

    private fun writeSetting(key: String, value: Any) {
        runCatching { DesktopSettings.update(settingsFile) { it.put(key, value) } }
    }

    companion object {
        private val AUDIO_EXTENSIONS = setOf("mp3", "flac", "wav", "m4a", "aac", "ogg", "opus", "wma", "alac", "aif", "aiff")

        internal fun stablePathId(absolutePath: String): Long {
            val digest = MessageDigest.getInstance("SHA-256").digest(absolutePath.toByteArray(Charsets.UTF_8))
            var acc = 0L
            for (i in 0 until 8) {
                acc = (acc shl 8) or (digest[i].toLong() and 0xFFL)
            }
            return acc
        }

        internal fun walkAudioFiles(
            dir: File,
            root: File,
            seenRealDirs: MutableSet<Path>,
            onFile: (File) -> Unit
        ) {
            if (!dir.exists() || !dir.isDirectory) return
            if (dir.name.startsWith(".") && dir != root) return
            if (File(dir, ".nomedia").exists()) return

            val realPath = runCatching { dir.toPath().toRealPath() }.getOrNull() ?: return
            if (!seenRealDirs.add(realPath)) return

            val children = dir.listFiles() ?: return
            for (child in children) {
                if (child.isDirectory) {
                    walkAudioFiles(child, root, seenRealDirs, onFile)
                } else if (child.isFile) {
                    val ext = child.extension.lowercase()
                    if (ext in AUDIO_EXTENSIONS && !child.name.startsWith(".")) {
                        onFile(child)
                    }
                }
            }
        }
    }
}
