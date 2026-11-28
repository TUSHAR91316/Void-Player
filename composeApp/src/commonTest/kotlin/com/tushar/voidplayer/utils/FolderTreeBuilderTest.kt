package com.tushar.voidplayer.utils

import com.tushar.voidplayer.model.Song
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FolderTreeBuilderTest {

    private fun song(id: Long, title: String, folder: String) =
        Song(id = id, title = title, artist = "Artist", duration = 180_000L, uri = "content://$id", folderPath = folder)

    @Test
    fun normalizeHandlesSlashesAndBlankInputs() {
        assertEquals("", FolderTreeBuilder.normalizeFolderPath(null))
        assertEquals("", FolderTreeBuilder.normalizeFolderPath("   "))
        assertEquals("Music/Rock/90s", FolderTreeBuilder.normalizeFolderPath("\\Music\\Rock//90s/"))
    }

    @Test
    fun buildCreatesSortedHierarchyAndAggregatesSubtreeCounts() {
        assertTrue(FolderTreeBuilder.build(emptyList()).isEmpty())

        val tracks = listOf(
            song(1, "B Track", "Music/Rock"),
            song(2, "A Track", "Music/Rock/Grunge"),
            song(3, "Jazz One", "Music/Jazz"),
            song(4, "Unsorted", ""),
            song(5, "Top Chill", "Ambient")
        )

        val roots = FolderTreeBuilder.build(tracks)
        // Top-level sorted alphabetically with blank root last: Ambient, Music, ""
        assertEquals(listOf("Ambient", "Music", FolderTreeBuilder.ROOT_LABEL), roots.map { it.name })

        val music = roots[1]
        assertEquals(3, music.totalSongCount)
        assertEquals(listOf("Jazz", "Rock"), music.subfolders.map { it.name })

        val rock = music.subfolders[1]
        assertEquals(2, rock.totalSongCount)
        assertEquals(listOf("B Track"), rock.directSongs.map { it.title })
        assertEquals(listOf("Grunge"), rock.subfolders.map { it.name })

        val subtreeIds = FolderTreeBuilder.songsInSubtree(music).map { it.id }
        assertEquals(listOf(3L, 1L, 2L), subtreeIds)

        val flat = FolderTreeBuilder.flatten(roots)
        assertEquals(listOf(0, 0, 1, 1, 2, 0), flat.map { it.depth })
        assertEquals(listOf(5L), FolderTreeBuilder.songsInSubtree(roots[0]).map { it.id })
    }
}
