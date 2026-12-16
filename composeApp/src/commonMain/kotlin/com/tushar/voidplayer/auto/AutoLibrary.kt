package com.tushar.voidplayer.auto

import com.tushar.voidplayer.model.Playlist
import com.tushar.voidplayer.model.Song
import com.tushar.voidplayer.utils.AiCategorizer
import com.tushar.voidplayer.utils.FolderNode
import com.tushar.voidplayer.utils.FolderTreeBuilder

/** How the car should render a node. */
enum class AutoMediaKind { MIXED, MUSIC, ALBUM, ARTIST, PLAYLIST, FOLDER, RADIO }

/**
 * One row or tile in the Android Auto browse tree. It carries just enough metadata for
 * the Android layer to build a `MediaItem` without knowing how the tree is organised.
 */
data class AutoEntry(
    val mediaId: String,
    val title: String,
    val subtitle: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val genre: String? = null,
    val durationMs: Long = 0L,
    val isBrowsable: Boolean = false,
    val isPlayable: Boolean = false,
    val songId: Long? = null,
    /** A song whose embedded art represents this entry (used for album/playlist tiles). */
    val artSongId: Long? = null,
    val isFavorite: Boolean = false,
    val kind: AutoMediaKind = AutoMediaKind.MIXED
)

/** A page of [AutoEntry] rows plus the real total, for controllers that ask for one page. */
data class AutoPage(
    val entries: List<AutoEntry>,
    val totalCount: Int
) {
    companion object {
        val EMPTY = AutoPage(emptyList(), 0)
    }
}

/**
 * Builds the four-tab Android Auto browse tree from a library snapshot (V2.7 §2.3).
 *
 * The class is immutable and pure Kotlin: no Android types, no file-system access, and no
 * raw paths in the IDs it emits. The service rebuilds it when the library changes.
 */
class AutoLibraryIndex(
    val songs: List<Song>,
    val playlists: List<Playlist> = emptyList(),
    private val resumeQueueIds: List<Long> = emptyList(),
    private val recentLimit: Int = 100
) {
    private data class Container(
        val id: String,
        val title: String,
        val subtitle: String?,
        val songs: List<Song>,
        val kind: AutoMediaKind,
        val artSongId: Long?
    )

    private val songById: Map<Long, Song> = songs.associateBy(Song::id)

    private val favourites: List<Song> = songs.filter { it.isFavorite }

    /** The repository returns MediaStore rows newest-first; SAF scans keep their scan order. */
    private val recent: List<Song> = songs.take(recentLimit.coerceAtLeast(0))

    private val resumeSongs: List<Song> = resumeQueueIds.mapNotNull(songById::get)

    private val albumContainers: List<Container> by lazy {
        songs.groupBy { it.album.ifBlank { "Unknown Album" } }
            .toList()
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.first })
            .map { (name, list) ->
                val sorted = list.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })
                Container(
                    id = AutoMediaIds.albumId(stableHash(name)),
                    title = name,
                    subtitle = countLabel(sorted.size, "song"),
                    songs = sorted,
                    kind = AutoMediaKind.ALBUM,
                    artSongId = sorted.firstOrNull()?.id
                )
            }
    }

    private val artistContainers: List<Container> by lazy {
        songs.groupBy { it.artist.ifBlank { "Unknown Artist" } }
            .toList()
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.first })
            .map { (name, list) ->
                val sorted = list.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })
                Container(
                    id = AutoMediaIds.artistId(stableHash(name)),
                    title = name,
                    subtitle = countLabel(sorted.size, "song"),
                    songs = sorted,
                    kind = AutoMediaKind.ARTIST,
                    artSongId = sorted.firstOrNull()?.id
                )
            }
    }

    private val playlistContainers: List<Container> by lazy {
        playlists.mapNotNull { playlist ->
            val list = playlist.songIds.mapNotNull(songById::get)
            if (list.isEmpty()) return@mapNotNull null
            Container(
                id = AutoMediaIds.playlistId(playlist.id),
                title = playlist.name,
                subtitle = countLabel(list.size, "song"),
                songs = list,
                kind = AutoMediaKind.PLAYLIST,
                artSongId = list.firstOrNull()?.id
            )
        }
    }

    private val folderRoots: List<FolderNode> by lazy { FolderTreeBuilder.build(songs) }

    private val folderNodes: Map<String, FolderNode> by lazy {
        val map = HashMap<String, FolderNode>()
        fun visit(node: FolderNode) {
            map[node.path] = node
            node.subfolders.forEach(::visit)
        }
        folderRoots.forEach(::visit)
        map
    }

    private val topLevelFolders: List<Container> by lazy { folderRoots.map(::folderContainer) }

    private val moodContainers: List<Container> by lazy {
        AiCategorizer.categorize(songs).map { category ->
            Container(
                id = AutoMediaIds.moodId(category.id),
                title = listOf(category.emoji, category.title).filter { it.isNotBlank() }.joinToString(" "),
                subtitle = category.description,
                songs = category.songs,
                kind = AutoMediaKind.MIXED,
                artSongId = category.songs.firstOrNull()?.id
            )
        }
    }

    private val songBuckets: List<Pair<String, List<Song>>> by lazy {
        songs.groupBy { bucketLetter(it.title) }
            .toList()
            .sortedWith(compareBy { it.first })
            .map { (letter, list) -> letter to list.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title }) }
    }

    // ------------------------------------------------------------------
    // Tree navigation
    // ------------------------------------------------------------------

    fun rootEntries(): List<AutoEntry> = listOf(
        AutoEntry(
            mediaId = AutoMediaIds.ROOT_FOR_YOU,
            title = "For you",
            subtitle = "Resume, favourites and moods",
            isBrowsable = true,
            kind = AutoMediaKind.MIXED
        ),
        AutoEntry(
            mediaId = AutoMediaIds.ROOT_ALBUMS,
            title = "Albums",
            subtitle = countLabel(albumContainers.size, "album"),
            isBrowsable = true,
            kind = AutoMediaKind.ALBUM
        ),
        AutoEntry(
            mediaId = AutoMediaIds.ROOT_PLAYLISTS,
            title = "Playlists",
            subtitle = countLabel(playlistContainers.size, "playlist"),
            isBrowsable = true,
            kind = AutoMediaKind.PLAYLIST
        ),
        AutoEntry(
            mediaId = AutoMediaIds.ROOT_LIBRARY,
            title = "Library",
            subtitle = "Artists, folders and songs",
            isBrowsable = true,
            kind = AutoMediaKind.MIXED
        )
    )

    fun children(mediaId: String, page: Int, pageSize: Int): AutoPage {
        val entries = when (val key = AutoMediaIds.parse(mediaId)) {
            AutoMediaKey.Root -> rootEntries()
            AutoMediaKey.RootForYou -> forYouEntries()
            AutoMediaKey.RootAlbums -> albumContainers.map(::containerEntry)
            AutoMediaKey.RootPlaylists -> playlistContainers.map(::containerEntry)
            AutoMediaKey.RootLibrary -> libraryEntries()
            AutoMediaKey.LibraryArtists -> artistContainers.map(::containerEntry)
            AutoMediaKey.LibraryFolders -> topLevelFolders.map(::containerEntry)
            AutoMediaKey.LibrarySongs -> songBuckets.map { (letter, list) ->
                AutoEntry(
                    mediaId = AutoMediaIds.songsBucketId(letter),
                    title = letter,
                    subtitle = countLabel(list.size, "song"),
                    isBrowsable = true,
                    isPlayable = true,
                    kind = AutoMediaKind.MIXED
                )
            }
            AutoMediaKey.ForYouResume -> resumeSongs.map(::songEntry)
            AutoMediaKey.ForYouFavourites -> favourites.map(::songEntry)
            AutoMediaKey.ForYouRecent -> recent.map(::songEntry)
            AutoMediaKey.ForYouAiDj -> emptyList()
            is AutoMediaKey.Mood -> moodContainer(key.categoryId)?.songs?.map(::songEntry).orEmpty()
            is AutoMediaKey.Album -> albumContainers.firstOrNull { it.id == mediaId }?.songs?.map(::songEntry).orEmpty()
            is AutoMediaKey.Artist -> artistContainers.firstOrNull { it.id == mediaId }?.songs?.map(::songEntry).orEmpty()
            is AutoMediaKey.Folder -> folderNode(key.hash)?.let(::folderChildren).orEmpty()
            is AutoMediaKey.PlaylistRef -> playlistContainers.firstOrNull { it.id == mediaId }?.songs?.map(::songEntry).orEmpty()
            is AutoMediaKey.SongsBucket -> songBuckets.firstOrNull { it.first == key.letter }?.second?.map(::songEntry).orEmpty()
            is AutoMediaKey.SongRef -> emptyList()
            null -> emptyList()
        }
        return entries.paginate(page, pageSize)
    }

    fun entry(mediaId: String): AutoEntry? = when (val key = AutoMediaIds.parse(mediaId)) {
        AutoMediaKey.Root -> AutoEntry(
            mediaId = AutoMediaIds.ROOT,
            title = "Void Player",
            isBrowsable = true,
            kind = AutoMediaKind.MIXED
        )
        AutoMediaKey.RootForYou, AutoMediaKey.RootAlbums, AutoMediaKey.RootPlaylists,
        AutoMediaKey.RootLibrary, AutoMediaKey.LibraryArtists, AutoMediaKey.LibraryFolders,
        AutoMediaKey.LibrarySongs, AutoMediaKey.ForYouResume, AutoMediaKey.ForYouFavourites,
        AutoMediaKey.ForYouRecent, AutoMediaKey.ForYouAiDj -> {
            (rootEntries() + forYouEntries() + libraryEntries()).firstOrNull { it.mediaId == mediaId }
        }
        is AutoMediaKey.Mood -> moodContainer(key.categoryId)?.let(::containerEntry)
        is AutoMediaKey.Album -> albumContainers.firstOrNull { it.id == mediaId }?.let(::containerEntry)
        is AutoMediaKey.Artist -> artistContainers.firstOrNull { it.id == mediaId }?.let(::containerEntry)
        is AutoMediaKey.Folder -> folderNode(key.hash)?.let(::folderContainer)?.let(::containerEntry)
        is AutoMediaKey.PlaylistRef -> playlistContainers.firstOrNull { it.id == mediaId }?.let(::containerEntry)
        is AutoMediaKey.SongsBucket -> songBuckets.firstOrNull { it.first == key.letter }?.let { (letter, list) ->
            AutoEntry(
                mediaId = mediaId,
                title = letter,
                subtitle = countLabel(list.size, "song"),
                isBrowsable = true,
                isPlayable = true,
                kind = AutoMediaKind.MIXED
            )
        }
        is AutoMediaKey.SongRef -> songById[key.songId]?.let(::songEntry)
        null -> null
    }

    /**
     * Songs that make up a playable container. A controller that only knows the media ID
     * (for example onAddMediaItems) can resolve the whole queue through this.
     */
    fun resolveSongs(mediaId: String): List<Song> = when (val key = AutoMediaIds.parse(mediaId)) {
        AutoMediaKey.ForYouResume -> resumeSongs
        AutoMediaKey.ForYouFavourites -> favourites
        AutoMediaKey.ForYouRecent -> recent
        AutoMediaKey.ForYouAiDj -> songs
        is AutoMediaKey.Mood -> moodContainer(key.categoryId)?.songs.orEmpty()
        is AutoMediaKey.Album -> albumContainers.firstOrNull { it.id == mediaId }?.songs.orEmpty()
        is AutoMediaKey.Artist -> artistContainers.firstOrNull { it.id == mediaId }?.songs.orEmpty()
        is AutoMediaKey.Folder -> folderNode(key.hash)?.let(FolderTreeBuilder::songsInSubtree).orEmpty()
        is AutoMediaKey.PlaylistRef -> playlistContainers.firstOrNull { it.id == mediaId }?.songs.orEmpty()
        is AutoMediaKey.SongsBucket -> songBuckets.firstOrNull { it.first == key.letter }?.second.orEmpty()
        is AutoMediaKey.SongRef -> songById[key.songId]?.let(::listOf).orEmpty()
        else -> emptyList()
    }

    fun song(songId: Long): Song? = songById[songId]

    /** Title → artist → album ranking used by the car's keyboard and voice search. */
    fun search(query: String, page: Int, pageSize: Int): AutoPage {
        val folded = AutoSearch.normalize(query)
        if (folded.isBlank()) return AutoPage.EMPTY
        val ranked = songs.mapNotNull { song ->
            AutoSearch.score(song, folded)?.let { score -> score to song }
        }.sortedWith(
            compareByDescending<Pair<Int, Song>> { it.first }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.second.title }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.second.artist }
        )
        return ranked.map { songEntry(it.second) }.paginate(page, pageSize)
    }

    // ------------------------------------------------------------------
    // Entries
    // ------------------------------------------------------------------

    private fun forYouEntries(): List<AutoEntry> = buildList {
        if (resumeSongs.isNotEmpty()) {
            add(
                AutoEntry(
                    mediaId = AutoMediaIds.FOR_YOU_RESUME,
                    title = "Resume",
                    subtitle = "Last queue · ${countLabel(resumeSongs.size, "song")}",
                    isBrowsable = true,
                    isPlayable = true,
                    artSongId = resumeSongs.firstOrNull()?.id,
                    kind = AutoMediaKind.MIXED
                )
            )
        }
        add(
            AutoEntry(
                mediaId = AutoMediaIds.FOR_YOU_FAVOURITES,
                title = "Favourites",
                subtitle = countLabel(favourites.size, "song"),
                isBrowsable = true,
                isPlayable = true,
                artSongId = favourites.firstOrNull()?.id,
                kind = AutoMediaKind.MIXED
            )
        )
        add(
            AutoEntry(
                mediaId = AutoMediaIds.FOR_YOU_RECENT,
                title = "Recently added",
                subtitle = countLabel(recent.size, "song"),
                isBrowsable = true,
                isPlayable = true,
                artSongId = recent.firstOrNull()?.id,
                kind = AutoMediaKind.MIXED
            )
        )
        add(
            AutoEntry(
                mediaId = AutoMediaIds.FOR_YOU_AI_DJ,
                title = "AI DJ Smart Flow",
                subtitle = "Endless mix from your library",
                isBrowsable = false,
                isPlayable = true,
                kind = AutoMediaKind.RADIO
            )
        )
        moodContainers.forEach { add(containerEntry(it)) }
    }

    private fun libraryEntries(): List<AutoEntry> = listOf(
        AutoEntry(
            mediaId = AutoMediaIds.LIBRARY_ARTISTS,
            title = "Artists",
            subtitle = countLabel(artistContainers.size, "artist"),
            isBrowsable = true,
            kind = AutoMediaKind.ARTIST
        ),
        AutoEntry(
            mediaId = AutoMediaIds.LIBRARY_FOLDERS,
            title = "Folders",
            subtitle = countLabel(topLevelFolders.size, "folder"),
            isBrowsable = true,
            kind = AutoMediaKind.FOLDER
        ),
        AutoEntry(
            mediaId = AutoMediaIds.LIBRARY_SONGS,
            title = "Songs A–Z",
            subtitle = countLabel(songs.size, "song"),
            isBrowsable = true,
            kind = AutoMediaKind.MUSIC
        )
    )

    private fun songEntry(song: Song): AutoEntry = AutoEntry(
        mediaId = AutoMediaIds.songId(song.id),
        title = song.title,
        subtitle = song.artist,
        artist = song.artist,
        album = song.album,
        genre = song.genre,
        durationMs = song.duration,
        isBrowsable = false,
        isPlayable = true,
        songId = song.id,
        artSongId = song.id,
        isFavorite = song.isFavorite,
        kind = AutoMediaKind.MUSIC
    )

    private fun containerEntry(container: Container): AutoEntry = AutoEntry(
        mediaId = container.id,
        title = container.title,
        subtitle = container.subtitle,
        artist = if (container.kind == AutoMediaKind.ALBUM) container.songs.firstOrNull()?.artist else container.title,
        album = if (container.kind == AutoMediaKind.ALBUM) container.title else null,
        isBrowsable = true,
        isPlayable = container.songs.isNotEmpty(),
        artSongId = container.artSongId,
        kind = container.kind
    )

    private fun folderContainer(node: FolderNode): Container = Container(
        id = AutoMediaIds.folderId(stableHash(node.path)),
        title = node.name,
        subtitle = countLabel(node.totalSongCount, "song"),
        songs = FolderTreeBuilder.songsInSubtree(node),
        kind = AutoMediaKind.FOLDER,
        artSongId = node.directSongs.firstOrNull()?.id
            ?: node.subfolders.firstOrNull()?.let { FolderTreeBuilder.songsInSubtree(it).firstOrNull()?.id }
    )

    private fun folderChildren(node: FolderNode): List<AutoEntry> =
        node.subfolders.map(::folderContainer).map(::containerEntry) + node.directSongs.map(::songEntry)

    private fun moodContainer(categoryId: String): Container? =
        moodContainers.firstOrNull { it.id == AutoMediaIds.moodId(categoryId) }

    private fun folderNode(hash: String): FolderNode? =
        folderNodes.values.firstOrNull { stableHash(it.path) == hash }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private fun List<AutoEntry>.paginate(page: Int, pageSize: Int): AutoPage {
        if (pageSize <= 0) return AutoPage(emptyList(), size)
        val from = page.coerceAtLeast(0).toLong() * pageSize.toLong()
        if (from >= size) return AutoPage(emptyList(), size)
        val to = (from + pageSize.toLong()).coerceAtMost(size.toLong()).toInt()
        return AutoPage(subList(from.toInt(), to), size)
    }

    private fun countLabel(count: Int, singular: String): String =
        if (count == 1) "1 $singular" else "$count ${singular}s"

    private fun bucketLetter(title: String): String {
        val first = title.trim().firstOrNull() ?: return "#"
        return if (first.isLetter()) first.uppercaseChar().toString() else "#"
    }
}
