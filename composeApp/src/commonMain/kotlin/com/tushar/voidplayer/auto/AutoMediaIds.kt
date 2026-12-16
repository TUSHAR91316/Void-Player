package com.tushar.voidplayer.auto

/**
 * Stable, path-free media IDs for the Android Auto browse tree (V2.7 §2.3).
 *
 * IDs are short, slash-separated strings that never contain a raw file path or an
 * unbounded value: folder, artist and album names are replaced by a short FNV-1a hash
 * that [AutoIdRegistry] maps back to the original string in memory. Song IDs reuse the
 * existing [com.tushar.voidplayer.model.Song.id] (positive MediaStore row ID or negative
 * SAF hash), so a media ID is `song/<id>`.
 *
 * Everything here is pure Kotlin so it can be unit tested on the JVM without Android.
 */
object AutoMediaIds {
    const val ROOT = "root"
    const val ROOT_FOR_YOU = "root/foryou"
    const val ROOT_ALBUMS = "root/albums"
    const val ROOT_PLAYLISTS = "root/playlists"
    const val ROOT_LIBRARY = "root/library"

    const val LIBRARY_ARTISTS = "library/artists"
    const val LIBRARY_FOLDERS = "library/folders"
    const val LIBRARY_SONGS = "library/songs"

    const val FOR_YOU_RESUME = "resume"
    const val FOR_YOU_FAVOURITES = "favourites"
    const val FOR_YOU_RECENT = "recent"
    const val FOR_YOU_AI_DJ = "ai-dj"

    /** Bundle key used to remember which container a song row was listed under. */
    const val EXTRA_CONTAINER_ID = "void.container_id"
    /** Bundle key used to tell the car whether the current song is a favourite. */
    const val EXTRA_IS_FAVORITE = "void.is_favorite"

    private const val MOOD = "mood/"
    private const val ALBUM = "album/"
    private const val ARTIST = "artist/"
    private const val FOLDER = "folder/"
    private const val PLAYLIST = "playlist/"
    private const val SONGS_BUCKET = "songs/"
    private const val SONG = "song/"

    fun songId(id: Long): String = "$SONG$id"
    fun albumId(hash: String): String = "$ALBUM$hash"
    fun artistId(hash: String): String = "$ARTIST$hash"
    fun folderId(hash: String): String = "$FOLDER$hash"
    fun playlistId(id: String): String = "$PLAYLIST$id"
    fun songsBucketId(letter: String): String = "$SONGS_BUCKET$letter"
    fun moodId(categoryId: String): String = "$MOOD$categoryId"

    /** Parses a media ID, or returns null when it is not one of ours. */
    fun parse(id: String): AutoMediaKey? = when {
        id == ROOT -> AutoMediaKey.Root
        id == ROOT_FOR_YOU -> AutoMediaKey.RootForYou
        id == ROOT_ALBUMS -> AutoMediaKey.RootAlbums
        id == ROOT_PLAYLISTS -> AutoMediaKey.RootPlaylists
        id == ROOT_LIBRARY -> AutoMediaKey.RootLibrary
        id == LIBRARY_ARTISTS -> AutoMediaKey.LibraryArtists
        id == LIBRARY_FOLDERS -> AutoMediaKey.LibraryFolders
        id == LIBRARY_SONGS -> AutoMediaKey.LibrarySongs
        id == FOR_YOU_RESUME -> AutoMediaKey.ForYouResume
        id == FOR_YOU_FAVOURITES -> AutoMediaKey.ForYouFavourites
        id == FOR_YOU_RECENT -> AutoMediaKey.ForYouRecent
        id == FOR_YOU_AI_DJ -> AutoMediaKey.ForYouAiDj
        id.startsWith(MOOD) -> id.removePrefix(MOOD).takeIf { it.isNotBlank() }?.let { AutoMediaKey.Mood(it) }
        id.startsWith(ALBUM) -> id.removePrefix(ALBUM).takeIf { it.isNotBlank() }?.let { AutoMediaKey.Album(it) }
        id.startsWith(ARTIST) -> id.removePrefix(ARTIST).takeIf { it.isNotBlank() }?.let { AutoMediaKey.Artist(it) }
        id.startsWith(FOLDER) -> id.removePrefix(FOLDER).takeIf { it.isNotBlank() }?.let { AutoMediaKey.Folder(it) }
        id.startsWith(PLAYLIST) -> id.removePrefix(PLAYLIST).takeIf { it.isNotBlank() }?.let { AutoMediaKey.PlaylistRef(it) }
        id.startsWith(SONGS_BUCKET) -> id.removePrefix(SONGS_BUCKET).takeIf { it.isNotBlank() }?.let { AutoMediaKey.SongsBucket(it) }
        id.startsWith(SONG) -> id.removePrefix(SONG).toLongOrNull()?.let { AutoMediaKey.SongRef(it) }
        else -> null
    }

    /** Maps a player media ID (`song/<id>` or the legacy bare `<id>`) back to a song ID. */
    fun songIdFromPlayerMediaId(mediaId: String): Long? =
        (parse(mediaId) as? AutoMediaKey.SongRef)?.songId ?: mediaId.toLongOrNull()
}

/** Parsed form of a browse-tree media ID. */
sealed interface AutoMediaKey {
    data object Root : AutoMediaKey
    data object RootForYou : AutoMediaKey
    data object RootAlbums : AutoMediaKey
    data object RootPlaylists : AutoMediaKey
    data object RootLibrary : AutoMediaKey
    data object LibraryArtists : AutoMediaKey
    data object LibraryFolders : AutoMediaKey
    data object LibrarySongs : AutoMediaKey
    data object ForYouResume : AutoMediaKey
    data object ForYouFavourites : AutoMediaKey
    data object ForYouRecent : AutoMediaKey
    data object ForYouAiDj : AutoMediaKey
    data class Mood(val categoryId: String) : AutoMediaKey
    data class Album(val hash: String) : AutoMediaKey
    data class Artist(val hash: String) : AutoMediaKey
    data class Folder(val hash: String) : AutoMediaKey
    data class PlaylistRef(val id: String) : AutoMediaKey
    data class SongsBucket(val letter: String) : AutoMediaKey
    data class SongRef(val songId: Long) : AutoMediaKey
}

/** 64-bit FNV-1a, rendered as unsigned hex. Stable across processes and platforms. */
fun stableHash(value: String): String {
    var hash = -0x340d631b7bdddcdbL
    for (byte in value.toByteArray(Charsets.UTF_8)) {
        hash = hash xor (byte.toLong() and 0xffL)
        hash *= 0x100000001b3L
    }
    return hash.toULong().toString(16)
}

/**
 * Maps the short hashes embedded in album / artist / folder media IDs back to the
 * original names. Rebuilt whenever the library snapshot changes; the hashes are stable
 * so a media ID stays valid across rebuilds as long as the name is unchanged.
 */
class AutoIdRegistry {
    private val albums = HashMap<String, String>()
    private val artists = HashMap<String, String>()
    private val folders = HashMap<String, String>()

    fun albumId(name: String): String = albums.intern(name)
    fun artistId(name: String): String = artists.intern(name)
    fun folderId(path: String): String = folders.intern(path)

    fun albumName(hash: String): String? = albums[hash]
    fun artistName(hash: String): String? = artists[hash]
    fun folderPath(hash: String): String? = folders[hash]

    private fun HashMap<String, String>.intern(value: String): String {
        val hash = stableHash(value)
        if (hash !in this) this[hash] = value
        return hash
    }
}
