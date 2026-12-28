package com.tushar.voidplayer.data

import kotlin.test.Test
import kotlin.test.assertEquals

class SongLinkPlannerTest {
    private val a = SongFile("/music/a.mp3", 100_000)
    private val b = SongFile("/music/b.mp3", 200_000)

    private fun plan(known: Map<Long, SongFile>, scanned: Map<Long, SongFile>) =
        SongLinkPlanner.plan(known, scanned) { path -> if (path == a.path) -1L else -2L }

    @Test
    fun linksFollowTheFileAndNeverTheReusedId() {
        assertEquals(emptyMap(), plan(mapOf(1L to a), mapOf(1L to a, 2L to b)), "unchanged")
        assertEquals(mapOf(1L to 7L), plan(mapOf(1L to a), mapOf(7L to a)), "file got a new ID")
        assertEquals(mapOf(1L to 2L, 2L to 1L), plan(mapOf(1L to a, 2L to b), mapOf(1L to b, 2L to a)), "IDs swapped")
        assertEquals(mapOf(1L to -1L), plan(mapOf(1L to a), mapOf(1L to b)), "ID given to another file")
        assertEquals(mapOf(-1L to 9L), plan(mapOf(-1L to a), mapOf(9L to a)), "file came back")
    }

    @Test
    fun missingOrRenamedFilesKeepTheirLinks() {
        assertEquals(emptyMap(), plan(mapOf(1L to a), mapOf(2L to b)), "SD card removed")
        assertEquals(emptyMap(), plan(mapOf(1L to a), mapOf(1L to a.copy(path = "/music/new.mp3"))), "renamed")
    }
}
