package com.tushar.voidplayer.data

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.sql.Connection
import java.sql.DriverManager
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

/** Runs the Android upgrade SQL and tag write-back on the desktop, where real SQLite is available. */
class AndroidDataSafetyTest {

    private fun Connection.exec(sql: String) = createStatement().use { it.execute(sql); Unit }

    private fun Connection.rows(sql: String): List<String> = createStatement().use { st ->
        st.executeQuery(sql).use { rs ->
            buildList {
                while (rs.next()) add((1..rs.metaData.columnCount).joinToString("|") { rs.getString(it) })
            }
        }
    }

    @Test
    fun version1DatabaseUpgradesAndKeepsItsData() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            // The tables that matter here, as released in v2.5 to v2.7.
            db.exec("CREATE TABLE songs (id INTEGER PRIMARY KEY, title TEXT NOT NULL, artist TEXT NOT NULL, album TEXT NOT NULL, duration INTEGER NOT NULL, uri TEXT NOT NULL)")
            db.exec("CREATE VIRTUAL TABLE songs_fts USING fts4(song_id, title, artist, album, genre)")
            db.exec("CREATE TABLE favorites (song_id INTEGER PRIMARY KEY)")
            db.exec("INSERT INTO songs VALUES (1, 'T', 'A', 'B', 1000, 'content://1')")
            db.exec("INSERT INTO favorites VALUES (1)")

            AndroidDatabaseSchema.upgrade(1, { db.exec(it) })

            assertEquals(listOf("1|"), db.rows("SELECT id, content_key FROM songs"))
            assertEquals(listOf("1"), db.rows("SELECT song_id FROM favorites"))
            assertEquals(emptyList(), db.rows("SELECT name FROM sqlite_master WHERE name LIKE 'songs_fts%'"))
        }
    }

    @Test
    fun movedLinksSurviveSwappedIds() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            AndroidDatabaseSchema.create({ db.exec(it) })
            db.exec("INSERT INTO favorites VALUES (1)")
            db.exec("INSERT INTO playlist_items VALUES ('p', 1, 0), ('p', 2, 1), ('p', 3, 2)")
            db.exec("INSERT INTO listening_stats VALUES (1, 5, 4, 0, 0, 10), (2, 9, 9, 0, 0, 20)")
            db.exec("INSERT INTO song_files VALUES (1, '/a', 1), (2, '/b', 2), (8, '/gone', 3)")

            AndroidDatabaseSchema.moveLinks(mapOf(1L to 2L, 2L to 1L), { db.exec(it) })
            db.exec(AndroidDatabaseSchema.DELETE_UNLINKED_FILES)

            assertEquals(listOf("2"), db.rows("SELECT song_id FROM favorites"))
            assertEquals(listOf("2", "1", "3"), db.rows("SELECT song_id FROM playlist_items ORDER BY position"))
            assertEquals(listOf("1|9", "2|5"), db.rows("SELECT song_id, plays FROM listening_stats ORDER BY song_id"))
            assertEquals(listOf("1|/b", "2|/a"), db.rows("SELECT song_id, path FROM song_files ORDER BY song_id"))
        }
    }

    private class FullDisk : OutputStream() {
        override fun write(b: Int) = throw IOException("No space left")
    }

    @Test
    fun failedTagWriteIsRetriedAndThenKeepsAGoodCopy() {
        val dir = createTempDirectory("void-tags").toFile()
        val source = File(dir, "edited.mp3").apply { writeBytes(ByteArray(50_000) { it.toByte() }) }
        val recovered = File(dir, "recovered/song.mp3")

        var opens = 0
        val original = ByteArrayOutputStream()
        SafeFileReplacer.replace(source, recovered) { if (opens++ == 0) FullDisk() else original }
        assertContentEquals(source.readBytes(), original.toByteArray())
        assertFalse(recovered.exists())

        val error = assertFailsWith<SafeFileReplacer.DamagedOriginalException> {
            SafeFileReplacer.replace(source, recovered) { FullDisk() }
        }
        assertEquals(recovered, error.copy)
        assertContentEquals(source.readBytes(), recovered.readBytes())

        // Never opened means never emptied, so there is nothing to recover.
        assertFailsWith<SecurityException> { SafeFileReplacer.replace(source, File(dir, "x")) { throw SecurityException() } }
        assertFalse(File(dir, "x").exists())
    }
}
