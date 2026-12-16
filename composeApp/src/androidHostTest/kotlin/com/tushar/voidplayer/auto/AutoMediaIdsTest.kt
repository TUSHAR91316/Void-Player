package com.tushar.voidplayer.auto

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AutoMediaIdsTest {

    @Test
    fun songIdRoundTrip() {
        val id = 12345L
        val mediaId = AutoMediaIds.songId(id)
        val parsed = AutoMediaIds.parse(mediaId)
        assertTrue(parsed is AutoMediaKey.SongRef)
        assertEquals(id, (parsed as AutoMediaKey.SongRef).songId)
    }

    @Test
    fun albumIdRoundTrip() {
        val hash = "a1b2c3"
        val mediaId = AutoMediaIds.albumId(hash)
        val parsed = AutoMediaIds.parse(mediaId)
        assertTrue(parsed is AutoMediaKey.Album)
        assertEquals(hash, (parsed as AutoMediaKey.Album).hash)
    }

    @Test
    fun artistIdRoundTrip() {
        val hash = "deadbeef"
        val mediaId = AutoMediaIds.artistId(hash)
        val parsed = AutoMediaIds.parse(mediaId)
        assertTrue(parsed is AutoMediaKey.Artist)
        assertEquals(hash, (parsed as AutoMediaKey.Artist).hash)
    }

    @Test
    fun folderIdRoundTrip() {
        val hash = "feedface"
        val mediaId = AutoMediaIds.folderId(hash)
        val parsed = AutoMediaIds.parse(mediaId)
        assertTrue(parsed is AutoMediaKey.Folder)
        assertEquals(hash, (parsed as AutoMediaKey.Folder).hash)
    }

    @Test
    fun playlistIdRoundTrip() {
        val id = "my_playlist_1"
        val mediaId = AutoMediaIds.playlistId(id)
        val parsed = AutoMediaIds.parse(mediaId)
        assertTrue(parsed is AutoMediaKey.PlaylistRef)
        assertEquals(id, (parsed as AutoMediaKey.PlaylistRef).id)
    }

    @Test
    fun songsBucketIdRoundTrip() {
        val letter = "M"
        val mediaId = AutoMediaIds.songsBucketId(letter)
        val parsed = AutoMediaIds.parse(mediaId)
        assertTrue(parsed is AutoMediaKey.SongsBucket)
        assertEquals(letter, (parsed as AutoMediaKey.SongsBucket).letter)
    }

    @Test
    fun moodIdRoundTrip() {
        val category = "night_vibes"
        val mediaId = AutoMediaIds.moodId(category)
        val parsed = AutoMediaIds.parse(mediaId)
        assertTrue(parsed is AutoMediaKey.Mood)
        assertEquals(category, (parsed as AutoMediaKey.Mood).categoryId)
    }

    @Test
    fun rootAndForYou() {
        assertEquals(AutoMediaKey.Root, AutoMediaIds.parse(AutoMediaIds.ROOT))
        assertEquals(AutoMediaKey.RootForYou, AutoMediaIds.parse(AutoMediaIds.ROOT_FOR_YOU))
        assertEquals(AutoMediaKey.RootAlbums, AutoMediaIds.parse(AutoMediaIds.ROOT_ALBUMS))
        assertEquals(AutoMediaKey.RootPlaylists, AutoMediaIds.parse(AutoMediaIds.ROOT_PLAYLISTS))
        assertEquals(AutoMediaKey.RootLibrary, AutoMediaIds.parse(AutoMediaIds.ROOT_LIBRARY))
        assertEquals(AutoMediaKey.ForYouResume, AutoMediaIds.parse(AutoMediaIds.FOR_YOU_RESUME))
        assertEquals(AutoMediaKey.ForYouFavourites, AutoMediaIds.parse(AutoMediaIds.FOR_YOU_FAVOURITES))
        assertEquals(AutoMediaKey.ForYouRecent, AutoMediaIds.parse(AutoMediaIds.FOR_YOU_RECENT))
        assertEquals(AutoMediaKey.ForYouAiDj, AutoMediaIds.parse(AutoMediaIds.FOR_YOU_AI_DJ))
        assertEquals(AutoMediaKey.LibraryArtists, AutoMediaIds.parse(AutoMediaIds.LIBRARY_ARTISTS))
        assertEquals(AutoMediaKey.LibraryFolders, AutoMediaIds.parse(AutoMediaIds.LIBRARY_FOLDERS))
        assertEquals(AutoMediaKey.LibrarySongs, AutoMediaIds.parse(AutoMediaIds.LIBRARY_SONGS))
    }

    @Test
    fun unknownIdReturnsNull() {
        assertNull(AutoMediaIds.parse("unknown"))
        assertNull(AutoMediaIds.parse(""))
        assertNull(AutoMediaIds.parse("song/notanumber"))
    }

    @Test
    fun stableHashDeterministic() {
        assertEquals(stableHash("test"), stableHash("test"))
        // Just verify it produces consistent output and is case-sensitive
        val fooHash = stableHash("foo")
        assertEquals(fooHash, stableHash("foo"))
        assertTrue(stableHash("Foo") != fooHash)
        assertTrue(fooHash.length > 0)
    }

    @Test
    fun autoIdRegistryAlbum() {
        val registry = AutoIdRegistry()
        val id1 = registry.albumId("Abbey Road")
        val id2 = registry.albumId("Abbey Road")
        assertEquals(id1, id2)
        assertEquals("Abbey Road", registry.albumName(id1))
    }

    @Test
    fun autoIdRegistryArtist() {
        val registry = AutoIdRegistry()
        val id1 = registry.artistId("The Beatles")
        val id2 = registry.artistId("The Beatles")
        assertEquals(id1, id2)
        assertEquals("The Beatles", registry.artistName(id1))
    }

    @Test
    fun autoIdRegistryFolder() {
        val registry = AutoIdRegistry()
        val id1 = registry.folderId("/sdcard/Music/Rock")
        val id2 = registry.folderId("/sdcard/Music/Rock")
        assertEquals(id1, id2)
        assertEquals("/sdcard/Music/Rock", registry.folderPath(id1))
    }

    @Test
    fun songIdFromPlayerMediaId() {
        assertEquals(123L, AutoMediaIds.songIdFromPlayerMediaId("song/123"))
        assertEquals(456L, AutoMediaIds.songIdFromPlayerMediaId("456"))
        assertNull(AutoMediaIds.songIdFromPlayerMediaId("album/abc"))
        assertNull(AutoMediaIds.songIdFromPlayerMediaId("invalid"))
    }
}
