package com.tushar.voidplayer.auto

import com.tushar.voidplayer.model.Playlist
import com.tushar.voidplayer.model.Song
import com.tushar.voidplayer.utils.SmlV2
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AutoLibraryTest {

    private fun song(
        id: Long,
        title: String,
        artist: String = "Artist",
        album: String = "Album",
        genre: String = "Rock",
        duration: Long = 1000,
        isFavorite: Boolean = false,
        acousticEnergy: Float = 0.5f,
        folderPath: String = "/Music"
    ): Song = Song(
        id = id,
        title = title,
        artist = artist,
        album = album,
        duration = duration,
        uri = "content://$id",
        isFavorite = isFavorite,
        genre = genre,
        acousticEnergy = acousticEnergy,
        folderPath = folderPath
    )

    @Test
    fun rootEntriesHasFourTabs() {
        val songs = listOf(song(1, "A"), song(2, "B"))
        val index = AutoLibraryIndex(songs = songs)

        val roots = index.rootEntries()

        assertEquals(4, roots.size)
        assertEquals(AutoMediaIds.ROOT_FOR_YOU, roots[0].mediaId)
        assertEquals(AutoMediaIds.ROOT_ALBUMS, roots[1].mediaId)
        assertEquals(AutoMediaIds.ROOT_PLAYLISTS, roots[2].mediaId)
        assertEquals(AutoMediaIds.ROOT_LIBRARY, roots[3].mediaId)
    }

    @Test
    fun albumsContainerChildren() {
        val songs = listOf(
            song(1, "Track 1", album = "Album A"),
            song(2, "Track 2", album = "Album A"),
            song(3, "Track 3", album = "Album B")
        )
        val index = AutoLibraryIndex(songs = songs)

        val albums = index.children(AutoMediaIds.ROOT_ALBUMS, 0, 100)
        assertEquals(2, albums.entries.size)

        val albumA = albums.entries.first { it.title == "Album A" }
        val children = index.children(albumA.mediaId, 0, 100)
        assertEquals(2, children.entries.size)
        assertEquals("Track 1", children.entries[0].title)
        assertEquals("Track 2", children.entries[1].title)
    }

    @Test
    fun artistsContainerChildren() {
        val songs = listOf(
            song(1, "Track 1", artist = "Artist A"),
            song(2, "Track 2", artist = "Artist A"),
            song(3, "Track 3", artist = "Artist B")
        )
        val index = AutoLibraryIndex(songs = songs)

        val artists = index.children(AutoMediaIds.LIBRARY_ARTISTS, 0, 100)
        assertEquals(2, artists.entries.size)

        val artistA = artists.entries.first { it.title == "Artist A" }
        val children = index.children(artistA.mediaId, 0, 100)
        assertEquals(2, children.entries.size)
    }

    @Test
    fun playlistContainerChildren() {
        val songs = listOf(
            song(1, "Track 1"),
            song(2, "Track 2"),
            song(3, "Track 3")
        )
        val playlists = listOf(Playlist("pl_1", "My Playlist", listOf(1L, 2L)))
        val index = AutoLibraryIndex(songs = songs, playlists = playlists)

        val playlistsPage = index.children(AutoMediaIds.ROOT_PLAYLISTS, 0, 100)
        assertEquals(1, playlistsPage.entries.size)

        val playlist = playlistsPage.entries[0]
        val children = index.children(playlist.mediaId, 0, 100)
        assertEquals(2, children.entries.size)
    }

    @Test
    fun folderTreeChildren() {
        // Folder tree normalizes paths: /Music/Rock/Queen -> Music/Rock/Queen
        val songs = listOf(
            song(1, "Track 1", folderPath = "/Music/Rock/Queen"),
            song(2, "Track 2", folderPath = "/Music/Rock/Queen"),
            song(3, "Track 3", folderPath = "/Music/Pop/Madonna")
        )
        val index = AutoLibraryIndex(songs = songs)

        // Top level is "Music" (from /Music/...)
        val folders = index.children(AutoMediaIds.LIBRARY_FOLDERS, 0, 100)
        val musicFolder = folders.entries.first { it.title == "Music" }
        val musicChildren = index.children(musicFolder.mediaId, 0, 100)
        assertTrue(musicChildren.entries.size >= 2) // Rock, Pop

        // Navigate into Rock folder
        val rockFolder = musicChildren.entries.first { it.title == "Rock" }
        val rockChildren = index.children(rockFolder.mediaId, 0, 100)
        // Queen subfolder
        assertTrue(rockChildren.entries.size >= 1)
        val queenFolder = rockChildren.entries.first { it.title == "Queen" }
        val queenSongs = index.children(queenFolder.mediaId, 0, 100)
        assertEquals(2, queenSongs.entries.size)
    }

    @Test
    fun songsBucketAZ() {
        // All songs start with "S", so only "S" bucket
        val songs = (1..30).map { i ->
            song(i.toLong(), "Song $i")
        }
        val index = AutoLibraryIndex(songs = songs)

        val buckets = index.children(AutoMediaIds.LIBRARY_SONGS, 0, 100)
        assertEquals(1, buckets.entries.size) // only S bucket
        assertEquals("S", buckets.entries[0].title)

        val sSongs = index.children(buckets.entries[0].mediaId, 0, 100)
        assertEquals(30, sSongs.entries.size)
    }

    @Test
    fun songsBucketMultipleLetters() {
        val songs = listOf(
            song(1, "Apple"),
            song(2, "Banana"),
            song(3, "Cherry"),
            song(4, "123 Numbers")
        )
        val index = AutoLibraryIndex(songs = songs)

        val buckets = index.children(AutoMediaIds.LIBRARY_SONGS, 0, 100)
        // A, B, C, # (for numbers)
        assertEquals(4, buckets.entries.size)
        val titles = buckets.entries.map { it.title }.toSet()
        assertTrue(titles.contains("A"))
        assertTrue(titles.contains("B"))
        assertTrue(titles.contains("C"))
        assertTrue(titles.contains("#"))
    }

    @Test
    fun paginationEdges() {
        // Create 25 different albums to test pagination
        val songs = (1..25).map { i ->
            song(i.toLong(), "Song $i", album = "Album $i")
        }
        val index = AutoLibraryIndex(songs = songs)

        val page0 = index.children(AutoMediaIds.ROOT_ALBUMS, 0, 10)
        assertEquals(10, page0.entries.size)
        assertEquals(25, page0.totalCount)

        val page1 = index.children(AutoMediaIds.ROOT_ALBUMS, 1, 10)
        assertEquals(10, page1.entries.size)

        val page2 = index.children(AutoMediaIds.ROOT_ALBUMS, 2, 10)
        assertEquals(5, page2.entries.size)

        val page3 = index.children(AutoMediaIds.ROOT_ALBUMS, 3, 10)
        assertEquals(0, page3.entries.size)
    }

    @Test
    fun forYouResume() {
        val songs = listOf(song(1, "Resume Song"))
        val index = AutoLibraryIndex(songs = songs, resumeQueueIds = listOf(1L))

        val forYou = index.children(AutoMediaIds.ROOT_FOR_YOU, 0, 100)
        val resumeEntry = forYou.entries.first { it.mediaId == AutoMediaIds.FOR_YOU_RESUME }
        assertEquals("Resume", resumeEntry.title)

        val resumeSongs = index.children(AutoMediaIds.FOR_YOU_RESUME, 0, 100)
        assertEquals(1, resumeSongs.entries.size)
        assertEquals("Resume Song", resumeSongs.entries[0].title)
    }

    @Test
    fun forYouFavourites() {
        val songs = listOf(
            song(1, "Fav Song", isFavorite = true),
            song(2, "Not Fav", isFavorite = false)
        )
        val index = AutoLibraryIndex(songs = songs)

        val forYou = index.children(AutoMediaIds.ROOT_FOR_YOU, 0, 100)
        val favEntry = forYou.entries.first { it.mediaId == AutoMediaIds.FOR_YOU_FAVOURITES }
        assertEquals("Favourites", favEntry.title)

        val favSongs = index.children(AutoMediaIds.FOR_YOU_FAVOURITES, 0, 100)
        assertEquals(1, favSongs.entries.size)
        assertEquals("Fav Song", favSongs.entries[0].title)
    }

    @Test
    fun forYouRecent() {
        val songs = (1..150).map { i -> song(i.toLong(), "Song $i") }
        val index = AutoLibraryIndex(songs = songs, recentLimit = 100)

        val forYou = index.children(AutoMediaIds.ROOT_FOR_YOU, 0, 100)
        val recentEntry = forYou.entries.first { it.mediaId == AutoMediaIds.FOR_YOU_RECENT }
        assertEquals("Recently added", recentEntry.title)

        val recentSongs = index.children(AutoMediaIds.FOR_YOU_RECENT, 0, 100)
        assertEquals(100, recentSongs.entries.size) // capped at recentLimit
    }

    @Test
    fun searchRankingTitleBeatsArtist() {
        val songs = listOf(
            song(1, "Radiohead", artist = "Unknown"),
            song(2, "Unknown", artist = "Radiohead")
        )
        val index = AutoLibraryIndex(songs = songs)

        val result = index.search("radiohead", 0, 10)
        assertEquals(2, result.entries.size)
        // Title match should rank higher than artist match
        assertEquals("Radiohead", result.entries[0].title) // title match = 9
        assertEquals("Unknown", result.entries[1].title)   // artist match = 6
    }

    @Test
    fun searchAllTermsMustMatch() {
        val songs = listOf(
            song(1, "Bohemian Rhapsody", artist = "Queen"),
            song(2, "Bohemian", artist = "Other"),
            song(3, "Rhapsody", artist = "Queen")
        )
        val index = AutoLibraryIndex(songs = songs)

        // Only song 1 has both "bohemian" and "rhapsody"
        val result = index.search("bohemian rhapsody", 0, 10)
        assertEquals(1, result.entries.size)
        assertEquals("Bohemian Rhapsody", result.entries[0].title)
    }

    @Test
    fun searchVoiceQueryNormalized() {
        val songs = listOf(song(1, "Bohemian Rhapsody", artist = "Queen"))
        val index = AutoLibraryIndex(songs = songs)

        val result = index.search("play Bohemian Rhapsody on Void Player", 0, 10)
        assertEquals(1, result.entries.size)
        assertEquals("Bohemian Rhapsody", result.entries[0].title)
    }

    @Test
    fun resolveSongsAlbum() {
        val songs = listOf(
            song(1, "Track 1", album = "Album A"),
            song(2, "Track 2", album = "Album A"),
            song(3, "Track 3", album = "Album B")
        )
        val index = AutoLibraryIndex(songs = songs)

        val albumContainer = index.entry(AutoMediaIds.ROOT_ALBUMS)?.let { it }
        val albumId = index.children(AutoMediaIds.ROOT_ALBUMS, 0, 100).entries.first().mediaId

        val resolved = index.resolveSongs(albumId)
        assertEquals(2, resolved.size)
    }

    @Test
    fun resolveSongsPlaylist() {
        val songs = listOf(song(1, "A"), song(2, "B"), song(3, "C"))
        val playlists = listOf(Playlist("pl_1", "My Playlist", listOf(1L, 3L)))
        val index = AutoLibraryIndex(songs = songs, playlists = playlists)

        val playlistId = index.children(AutoMediaIds.ROOT_PLAYLISTS, 0, 100).entries[0].mediaId
        val resolved = index.resolveSongs(playlistId)
        assertEquals(2, resolved.size)
    }

    @Test
    fun resolveSongsSingleSong() {
        val songs = listOf(song(1, "Single Song"))
        val index = AutoLibraryIndex(songs = songs)

        val resolved = index.resolveSongs(AutoMediaIds.songId(1))
        assertEquals(1, resolved.size)
        assertEquals("Single Song", resolved[0].title)
    }

    @Test
    fun moodContainers() {
        // AiCategorizer.categorize will create mood containers from genre/acousticEnergy
        val songs = listOf(
            song(1, "Song 1", genre = "Rock", acousticEnergy = 0.9f),
            song(2, "Song 2", genre = "Pop", acousticEnergy = 0.3f),
            song(3, "Song 3", genre = "Ambient", acousticEnergy = 0.1f)
        )
        val index = AutoLibraryIndex(songs = songs)

        val forYou = index.children(AutoMediaIds.ROOT_FOR_YOU, 0, 100)
        val moodEntries = forYou.entries.filter { it.mediaId.startsWith("mood/") }
        assertTrue(moodEntries.isNotEmpty())
    }
}
