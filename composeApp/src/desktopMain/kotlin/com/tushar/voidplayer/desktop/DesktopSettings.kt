package com.tushar.voidplayer.desktop

import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** The one place that reads and writes settings.json, which the player and the library share. */
internal object DesktopSettings {

    @Synchronized
    fun read(file: File): JSONObject {
        if (!file.exists()) return JSONObject()
        return try {
            JSONObject(file.readText())
        } catch (e: JSONException) {
            System.err.println("DesktopSettings: ${file.name} is not valid JSON: ${e.message}")
            JSONObject()
        }
    }

    /** Writes a new file and renames it, so a crash never leaves half a settings file. */
    @Synchronized
    fun update(file: File, edit: (JSONObject) -> Unit) {
        val target = file.canonicalFile // Keeps a symlinked settings file a symlink.
        target.parentFile.mkdirs()
        val temp = File(target.parentFile, "${target.name}.tmp")
        temp.writeText(read(target).also(edit).toString(2))
        Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }
}

internal object DesktopBuildInfo {
    /** Set by composeApp/build.gradle.kts for `run` and for the packaged app. */
    val version: String = System.getProperty("voidplayer.version") ?: "0.0.0"
}
