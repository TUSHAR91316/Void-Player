package com.tushar.voidplayer.desktop

import java.io.File

internal object XdgPaths {
    private fun home(): String = System.getProperty("user.home", ".")

    val dataDir: File
        get() {
            val base = System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }
                ?: File(home(), ".local/share").absolutePath
            return File(base, "voidplayer").apply { mkdirs() }
        }

    val configDir: File
        get() {
            val base = System.getenv("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() }
                ?: File(home(), ".config").absolutePath
            return File(base, "voidplayer").apply { mkdirs() }
        }

    val cacheDir: File
        get() {
            val base = System.getenv("XDG_CACHE_HOME")?.takeIf { it.isNotBlank() }
                ?: File(home(), ".cache").absolutePath
            return File(base, "voidplayer").apply { mkdirs() }
        }

    val stateDir: File
        get() {
            val base = System.getenv("XDG_STATE_HOME")?.takeIf { it.isNotBlank() }
                ?: File(home(), ".local/state").absolutePath
            return File(base, "voidplayer").apply { mkdirs() }
        }

    val musicDir: File
        get() {
            val xdgMusic = System.getenv("XDG_MUSIC_DIR")?.takeIf { it.isNotBlank() }
            if (xdgMusic != null) return File(xdgMusic)
            val userDirs = File(configDir.parentFile, "user-dirs.dirs")
            if (userDirs.exists()) {
                runCatching {
                    userDirs.readLines().forEach { line ->
                        val trimmed = line.trim()
                        if (trimmed.startsWith("XDG_MUSIC_DIR=")) {
                            val raw = trimmed.substringAfter('=').trim().trim('"')
                            val resolved = raw.replace("\$HOME", home())
                            if (resolved.isNotBlank()) return File(resolved)
                        }
                    }
                }
            }
            return File(home(), "Music")
        }

    val databaseFile: File get() = File(dataDir, "voidplayer_v2.db")
    val lyricsCacheDir: File get() = File(dataDir, "lyrics_cache").apply { mkdirs() }
    val artworkCacheDir: File get() = File(cacheDir, "artwork").apply { mkdirs() }
    val settingsFile: File get() = File(configDir, "settings.json")
    val crashLogFile: File get() = File(stateDir, "crash.log")
}
