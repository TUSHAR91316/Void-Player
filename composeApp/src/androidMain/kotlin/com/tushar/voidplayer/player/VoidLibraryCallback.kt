package com.tushar.voidplayer.player

import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import com.tushar.voidplayer.VoidPlayerApp
import com.tushar.voidplayer.auto.AutoEntry
import com.tushar.voidplayer.auto.AutoLibraryIndex
import com.tushar.voidplayer.auto.AutoLibrarySource
import com.tushar.voidplayer.auto.AutoMediaIds
import com.tushar.voidplayer.auto.AutoMediaItemFactory
import com.tushar.voidplayer.auto.AutoMediaKey
import com.tushar.voidplayer.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Android Auto browse, search, resumption and favourite action (V2.7 §2.2–2.4).
 *
 * Only trusted controllers reach this callback: [PlaybackService.onGetSession] rejects
 * every other caller before a session is returned.
 */
class VoidLibraryCallback(
    private val app: VoidPlayerApp,
    private val source: AutoLibrarySource,
    private val factory: AutoMediaItemFactory,
    private val scope: CoroutineScope
) : MediaLibrarySession.Callback {

    override fun onConnect(
        session: MediaSession,
        controller: MediaSession.ControllerInfo
    ): MediaSession.ConnectionResult {
        val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS
            .buildUpon()
            .add(FAVOURITE_COMMAND)
            .build()
        return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
            .setAvailableSessionCommands(commands)
            .setCustomLayout(listOf(favouriteButton(isFavourite())))
            .build()
    }

    override fun onGetLibraryRoot(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        params: MediaLibraryService.LibraryParams?
    ): ListenableFuture<LibraryResult<MediaItem>> = future {
        LibraryResult.ofItem(rootItem(), params)
    }

    override fun onGetItem(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        mediaId: String
    ): ListenableFuture<LibraryResult<MediaItem>> = future {
        val index = source.awaitIndex()
            ?: return@future LibraryResult.ofError(LibraryResult.RESULT_ERROR_IO)
        val entry = index.entry(mediaId)
            ?: return@future LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE)
        LibraryResult.ofItem(item(index, entry, browser), null)
    }

    override fun onGetChildren(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
        page: Int,
        pageSize: Int,
        params: MediaLibraryService.LibraryParams?
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = future {
        if (AutoMediaIds.parse(parentId) == null) {
            return@future LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE, params)
        }
        val index = source.awaitIndex()
            ?: return@future LibraryResult.ofError(LibraryResult.RESULT_ERROR_IO, params)
        val pageResult = index.children(parentId, page, pageSize)
        val items = withContext(Dispatchers.IO) {
            pageResult.entries.map { entry -> item(index, entry, browser, containerId = parentId) }
        }
        LibraryResult.ofItemList(items, params)
    }

    override fun onSubscribe(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
        params: MediaLibraryService.LibraryParams?
    ): ListenableFuture<LibraryResult<Void>> = future { LibraryResult.ofVoid(params) }

    override fun onUnsubscribe(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String
    ): ListenableFuture<LibraryResult<Void>> = future { LibraryResult.ofVoid() }

    override fun onSearch(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        params: MediaLibraryService.LibraryParams?
    ): ListenableFuture<LibraryResult<Void>> = future {
        // onGetSearchResult does the work; the car calls it next with the same query.
        LibraryResult.ofVoid(params)
    }

    override fun onGetSearchResult(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        page: Int,
        pageSize: Int,
        params: MediaLibraryService.LibraryParams?
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = future {
        val index = source.awaitIndex()
            ?: return@future LibraryResult.ofError(LibraryResult.RESULT_ERROR_IO, params)
        val result = index.search(query, page, pageSize)
        val items = withContext(Dispatchers.IO) {
            result.entries.map { entry -> item(index, entry, browser) }
        }
        LibraryResult.ofItemList(items, params)
    }

    /**
     * Controllers only send media IDs. Expand a container ID into its songs, and a single
     * song ID into that song. A blank [MediaItem.requestMetadata.searchQuery] means a voice
     * request like "play Radiohead on Void Player"; the best matches become the queue.
     */
    override fun onAddMediaItems(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: MutableList<MediaItem>
    ): ListenableFuture<MutableList<MediaItem>> = future {
        val index = source.awaitIndex() ?: return@future mutableListOf()
        val resolved = mutableListOf<MediaItem>()
        val songsToAppend = mutableListOf<Song>()
        for (requested in mediaItems) {
            val query = requested.requestMetadata.searchQuery
            if (!query.isNullOrBlank()) {
                val songs = index.search(query, 0, SEARCH_LIMIT).entries.mapNotNull { entry ->
                    entry.songId?.let(index::song)
                }
                songsToAppend += songs
                resolved += songs.map { song -> item(index, song, controller) }
                continue
            }

            val key = AutoMediaIds.parse(requested.mediaId)
            if (key is AutoMediaKey.SongRef) {
                val song = index.song(key.songId) ?: continue
                songsToAppend += song
                val containerId = requested.mediaMetadata.extras
                    ?.getString(AutoMediaIds.EXTRA_CONTAINER_ID)
                resolved += item(index, song, controller, containerId = containerId)
            } else {
                val songs = index.resolveSongs(requested.mediaId)
                songsToAppend += songs
                resolved += songs.map { song ->
                    item(index, song, controller, containerId = requested.mediaId)
                }
            }
        }
        app.player.appendSessionQueue(songsToAppend)
        resolved
    }

    override fun onSetMediaItems(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: MutableList<MediaItem>,
        startIndex: Int,
        startPositionMs: Long
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = future {
        val index = source.awaitIndex()
            ?: return@future MediaSession.MediaItemsWithStartPosition(emptyList(), 0, 0)

        val expanded = mutableListOf<MediaItem>()
        val songs = mutableListOf<Song>()
        var start = 0
        var aiDj = false
        for ((itemIndex, requested) in mediaItems.withIndex()) {
            val query = requested.requestMetadata.searchQuery
            val resolvedSongs: List<Song>
            val preferredSongId: Long?
            if (!query.isNullOrBlank()) {
                resolvedSongs = index.search(query, 0, SEARCH_LIMIT).entries
                    .mapNotNull { entry -> entry.songId?.let(index::song) }
                preferredSongId = resolvedSongs.firstOrNull()?.id
            } else {
                val key = AutoMediaIds.parse(requested.mediaId)
                if (key is AutoMediaKey.SongRef) {
                    val containerId = requested.mediaMetadata.extras
                        ?.getString(AutoMediaIds.EXTRA_CONTAINER_ID)
                    resolvedSongs = if (containerId != null) {
                        index.resolveSongs(containerId)
                    } else {
                        listOfNotNull(index.song(key.songId))
                    }
                    preferredSongId = key.songId
                } else {
                    resolvedSongs = index.resolveSongs(requested.mediaId)
                    preferredSongId = null
                    if (requested.mediaId == AutoMediaIds.FOR_YOU_AI_DJ) aiDj = true
                }
            }

            val groupStart = expanded.size
            if (itemIndex == startIndex) {
                val preferred = preferredSongId
                    ?.let { id -> resolvedSongs.indexOfFirst { it.id == id } }
                    ?.takeIf { it >= 0 }
                    ?: if (aiDj && resolvedSongs.size > 1) kotlin.random.Random.nextInt(resolvedSongs.size) else 0
                start = groupStart + preferred
            }
            for (song in resolvedSongs) {
                val entry = index.entry(AutoMediaIds.songId(song.id)) ?: continue
                songs += song
                expanded += item(index, entry, controller)
            }
        }

        if (expanded.isEmpty()) {
            MediaSession.MediaItemsWithStartPosition(emptyList(), 0, 0)
        } else {
            app.player.prepareSessionQueue(songs)
            if (aiDj) {
                app.player.setAiDjFlowEnabled(true)
            }
            MediaSession.MediaItemsWithStartPosition(
                expanded,
                start.coerceIn(0, expanded.lastIndex),
                startPositionMs.coerceAtLeast(0L)
            )
        }
    }

    override fun onPlaybackResumption(
        session: MediaSession,
        controller: MediaSession.ControllerInfo
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = future {
        val index = source.awaitIndex()
            ?: return@future MediaSession.MediaItemsWithStartPosition(emptyList(), 0, 0)
        val savedIds = app.player.resumeQueueIds()
        val songs = savedIds.mapNotNull(index::song)
        if (songs.isEmpty()) {
            return@future MediaSession.MediaItemsWithStartPosition(emptyList(), 0, 0)
        }
        val savedSongId = app.player.resumeSongId()
        val start = songs.indexOfFirst { it.id == savedSongId }.takeIf { it >= 0 } ?: 0
        val items = songs.mapNotNull { song ->
            index.entry(AutoMediaIds.songId(song.id))?.let { entry -> item(index, entry, controller) }
        }
        app.player.prepareSessionQueue(songs)
        MediaSession.MediaItemsWithStartPosition(
            items,
            start.coerceIn(0, items.lastIndex.coerceAtLeast(0)),
            app.player.resumePositionMs()
        )
    }

    override fun onCustomCommand(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        customCommand: SessionCommand,
        args: Bundle
    ): ListenableFuture<SessionResult> {
        if (customCommand.customAction != FAVOURITE_ACTION) {
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_NOT_SUPPORTED))
        }
        val song = app.player.currentSong.value
            ?: return Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_INVALID_STATE))
        val updated = song.copy(isFavorite = !song.isFavorite)
        app.player.updateFavorite(updated.id, updated.isFavorite)
        source.invalidate()
        session.setCustomLayout(listOf(favouriteButton(updated.isFavorite)))
        scope.launch(Dispatchers.IO) {
            app.libraryStore.toggleFavorite(updated)
        }
        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
    }

    private suspend fun item(
        index: AutoLibraryIndex,
        entry: AutoEntry,
        controller: MediaSession.ControllerInfo,
        containerId: String? = null
    ): MediaItem = factory.mediaItem(index, entry, controller.packageName, containerId)

    private suspend fun item(
        index: AutoLibraryIndex,
        song: Song,
        controller: MediaSession.ControllerInfo,
        containerId: String? = null
    ): MediaItem {
        val entry = index.entry(AutoMediaIds.songId(song.id))
            ?: AutoEntry(
                mediaId = AutoMediaIds.songId(song.id),
                title = song.title,
                subtitle = song.artist,
                artist = song.artist,
                album = song.album,
                genre = song.genre,
                durationMs = song.duration,
                isPlayable = true,
                songId = song.id,
                artSongId = song.id,
                isFavorite = song.isFavorite,
                kind = com.tushar.voidplayer.auto.AutoMediaKind.MUSIC
            )
        return item(index, entry, controller, containerId)
    }

    private fun rootItem(): MediaItem = MediaItem.Builder()
        .setMediaId(AutoMediaIds.ROOT)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle("Void Player")
                .setIsBrowsable(true)
                .setIsPlayable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_MIXED)
                .build()
        )
        .build()

    private fun isFavourite(): Boolean =
        runCatching { app.player.currentSong.value?.isFavorite == true }.getOrDefault(false)

    private fun <T> future(block: suspend () -> T): ListenableFuture<T> {
        val result = SettableFuture.create<T>()
        scope.launch {
            try {
                result.set(block())
            } catch (error: Throwable) {
                result.setException(error)
            }
        }
        return result
    }

    companion object {
        private const val FAVOURITE_ACTION = "void.favourite"
        private const val SEARCH_LIMIT = 50

        val FAVOURITE_COMMAND = SessionCommand(FAVOURITE_ACTION, Bundle())

        fun favouriteButton(isFavourite: Boolean): CommandButton = CommandButton.Builder(
            if (isFavourite) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED
        )
            .setSessionCommand(FAVOURITE_COMMAND)
            .setDisplayName(if (isFavourite) "Remove favourite" else "Favourite")
            .setSlots(CommandButton.SLOT_OVERFLOW)
            .build()
    }
}
