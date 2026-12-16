package com.tushar.voidplayer.auto

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.LruCache
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.tushar.voidplayer.ArtworkStore
import com.tushar.voidplayer.data.AndroidSongRepository
import com.tushar.voidplayer.model.Song
import com.tushar.voidplayer.player.AndroidAudioPlayer

/**
 * Turns [AutoEntry] rows into media3 [MediaItem]s for the car (V2.7 §2.3).
 *
 * Artwork uses the existing [ArtworkStore] content provider. The provider is not exported,
 * so the URI is granted to the requesting controller. If that grant fails, or the art is
 * only available as bytes, a 256 px JPEG is embedded in the metadata instead.
 */
class AutoMediaItemFactory(
    private val context: Context,
    private val player: AndroidAudioPlayer,
    private val repository: AndroidSongRepository
) {
    private data class Artwork(val uri: Uri?, val data: ByteArray?)

    private val artworkCache = LruCache<Long, ByteArray>(64)

    suspend fun mediaItem(
        index: AutoLibraryIndex,
        entry: AutoEntry,
        controllerPackage: String?,
        containerId: String? = null
    ): MediaItem {
        val song = entry.songId?.let(index::song)
        val artwork = artworkFor(index, entry, song, controllerPackage)
        val extras = Bundle().apply {
            putBoolean(AutoMediaIds.EXTRA_IS_FAVORITE, entry.isFavorite)
            // A song row remembers the container it was listed under, so "play this song"
            // can start the whole album/playlist at that track.
            if (containerId != null && entry.songId != null) {
                putString(AutoMediaIds.EXTRA_CONTAINER_ID, containerId)
            }
        }
        val metadata = MediaMetadata.Builder()
            .setTitle(entry.title)
            .setIsBrowsable(entry.isBrowsable)
            .setIsPlayable(entry.isPlayable)
            .setMediaType(mediaType(entry.kind))
            .setExtras(extras)
            .apply {
                entry.artist?.let(::setArtist)
                entry.album?.let(::setAlbumTitle)
                entry.genre?.let(::setGenre)
                if (entry.durationMs > 0L) setDurationMs(entry.durationMs)
                artwork?.uri?.let(::setArtworkUri)
                if (artwork?.uri == null) {
                    artwork?.data?.let { setArtworkData(it, MediaMetadata.PICTURE_TYPE_FRONT_COVER) }
                }
            }
            .build()

        return MediaItem.Builder()
            .setMediaId(entry.mediaId)
            .apply { song?.let { setUri(Uri.parse(it.uri)) } }
            .setMediaMetadata(metadata)
            .build()
    }

    private suspend fun artworkFor(
        index: AutoLibraryIndex,
        entry: AutoEntry,
        song: Song?,
        controllerPackage: String?
    ): Artwork? {
        val artSong = entry.artSongId?.let(index::song)
        val subject = song ?: artSong ?: return null

        // The player already caches notification artwork; reuse it when present.
        player.artworkUriForAuto(subject)?.let { uri ->
            if (controllerPackage != null && grant(uri, controllerPackage)) {
                return Artwork(uri, null)
            }
        }

        // Loading from the file is only worth it for a container tile. Doing it for every
        // song row would extract 20k embedded pictures just to scroll a list.
        val bytes = song?.coverArt
            ?: artworkCache.get(subject.id)
            ?: if (entry.isBrowsable) {
                repository.loadArt(subject.uri)?.also { artworkCache.put(subject.id, it) }
            } else {
                null
            }
            ?: return null

        val carBytes = ArtworkStore.downsampleToJpeg(bytes, 256) ?: bytes
        val stored = ArtworkStore.store(context, carBytes)
        if (stored != null && controllerPackage != null && grant(stored, controllerPackage)) {
            return Artwork(stored, null)
        }
        return Artwork(null, carBytes)
    }

    private fun grant(uri: Uri, packageName: String): Boolean = runCatching {
        context.grantUriPermission(packageName, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        true
    }.getOrDefault(false)

    private fun mediaType(kind: AutoMediaKind): Int = when (kind) {
        AutoMediaKind.MUSIC -> MediaMetadata.MEDIA_TYPE_MUSIC
        AutoMediaKind.ALBUM -> MediaMetadata.MEDIA_TYPE_ALBUM
        AutoMediaKind.ARTIST -> MediaMetadata.MEDIA_TYPE_ARTIST
        AutoMediaKind.PLAYLIST -> MediaMetadata.MEDIA_TYPE_PLAYLIST
        AutoMediaKind.FOLDER -> MediaMetadata.MEDIA_TYPE_FOLDER_MIXED
        AutoMediaKind.RADIO -> MediaMetadata.MEDIA_TYPE_RADIO_STATION
        AutoMediaKind.MIXED -> MediaMetadata.MEDIA_TYPE_MIXED
    }
}
