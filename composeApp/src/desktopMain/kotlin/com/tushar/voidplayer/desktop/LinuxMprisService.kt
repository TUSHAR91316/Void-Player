package com.tushar.voidplayer.desktop

import com.tushar.voidplayer.model.Song
import com.tushar.voidplayer.player.AudioPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.types.Variant
import java.io.File

@DBusInterfaceName("org.mpris.MediaPlayer2")
interface MprisMediaPlayer2 : DBusInterface {
    fun Raise()
    fun Quit()
}

@DBusInterfaceName("org.mpris.MediaPlayer2.Player")
interface MprisPlayer : DBusInterface {
    fun Next()
    fun Previous()
    fun Pause()
    fun PlayPause()
    fun Stop()
    fun Play()
    fun Seek(offsetUs: Long)
    fun SetPosition(trackId: DBusPath, positionUs: Long)
    fun OpenUri(uri: String)
}

@DBusInterfaceName("io.github.tushar91316.VoidPlayer")
interface VoidSingleInstance : DBusInterface {
    fun OpenFiles(uris: Array<String>)
}

/**
 * Exposes MPRIS2 (`org.mpris.MediaPlayer2.VoidPlayer`) and single-instance D-Bus
 * (`io.github.tushar91316.VoidPlayer`) on Linux desktop sessions. Gracefully no-ops
 * when no session D-Bus is available.
 */
internal class LinuxMprisService(
    private val player: AudioPlayer,
    private val onRaiseWindow: () -> Unit,
    private val onQuit: () -> Unit,
    private val onOpenFiles: (List<String>) -> Unit,
    private val artworkCacheDir: File = XdgPaths.artworkCacheDir
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var connection: DBusConnection? = null

    fun start(): Boolean {
        return try {
            val conn = DBusConnectionBuilder.forSessionBus().build()
            connection = conn
            conn.requestBusName("org.mpris.MediaPlayer2.VoidPlayer")
            runCatching { conn.requestBusName("io.github.tushar91316.VoidPlayer") }

            val rootObj = MprisRootObject()
            conn.exportObject("/org/mpris/MediaPlayer2", rootObj)
            conn.exportObject("/io/github/tushar91316/VoidPlayer", SingleInstanceObject())

            scope.launch {
                combine(
                    player.isPlaying,
                    player.currentSong,
                    player.currentPosition
                ) { playing, song, pos ->
                    Triple(playing, song, pos)
                }.collect { (playing, song, _) ->
                    emitPropertiesChanged(playing, song)
                }
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun tryForwardToRunningInstance(uris: List<String>): Boolean {
        if (uris.isEmpty()) return false
        return try {
            DBusConnectionBuilder.forSessionBus().build().use { conn ->
                val proxy = conn.getRemoteObject(
                    "io.github.tushar91316.VoidPlayer",
                    "/io/github/tushar91316/VoidPlayer",
                    VoidSingleInstance::class.java
                )
                proxy.OpenFiles(uris.toTypedArray())
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun emitPropertiesChanged(isPlaying: Boolean, song: Song?) {
        val conn = connection ?: return
        runCatching {
            val status = if (isPlaying) "Playing" else if (song != null) "Paused" else "Stopped"
            val changed = mapOf<String, Variant<*>>(
                "PlaybackStatus" to Variant(status),
                "Metadata" to Variant(buildMetadataMap(song), "a{sv}")
            )
            conn.sendMessage(
                Properties.PropertiesChanged(
                    "/org/mpris/MediaPlayer2",
                    "org.mpris.MediaPlayer2.Player",
                    changed,
                    emptyList()
                )
            )
        }
    }

    private fun buildMetadataMap(song: Song?): Map<String, Variant<*>> {
        if (song == null) {
            return mapOf("mpris:trackid" to Variant(DBusPath("/org/mpris/MediaPlayer2/TrackList/NoTrack")))
        }
        val map = linkedMapOf<String, Variant<*>>(
            "mpris:trackid" to Variant(DBusPath("/com/tushar/voidplayer/track/${song.id}")),
            "mpris:length" to Variant(song.duration * 1000L),
            "xesam:title" to Variant(song.title),
            "xesam:artist" to Variant(arrayOf(song.artist)),
            "xesam:album" to Variant(song.album)
        )
        val art = song.coverArt
        if (art != null && art.isNotEmpty()) {
            val artFile = File(artworkCacheDir, "${song.id}.jpg")
            if (!artFile.exists()) {
                runCatching { artFile.writeBytes(art) }
            }
            if (artFile.exists()) {
                map["mpris:artUrl"] = Variant(artFile.toURI().toString())
            }
        }
        return map
    }

    fun stop() {
        scope.cancel()
        runCatching { connection?.close() }
        connection = null
    }

    private inner class MprisRootObject : MprisMediaPlayer2, MprisPlayer, Properties {
        override fun getObjectPath(): String = "/org/mpris/MediaPlayer2"
        override fun isRemote(): Boolean = false

        override fun Raise() = onRaiseWindow()
        override fun Quit() = onQuit()

        override fun Next() = player.next()
        override fun Previous() = player.previous()
        override fun Pause() = player.pause()
        override fun PlayPause() {
            if (player.isPlaying.value) player.pause() else player.resume()
        }
        override fun Stop() = player.pause()
        override fun Play() = player.resume()
        override fun Seek(offsetUs: Long) = player.seekForward(offsetUs / 1000L)
        override fun SetPosition(trackId: DBusPath, positionUs: Long) {
            player.seekTo((positionUs / 1000L).coerceAtLeast(0L))
        }
        override fun OpenUri(uri: String) {
            val clean = if (uri.startsWith("file://")) runCatching { File(java.net.URI(uri)).absolutePath }.getOrDefault(uri) else uri
            onOpenFiles(listOf(clean))
        }

        @Suppress("UNCHECKED_CAST")
        override fun <A : Any?> Get(interfaceName: String, propertyName: String): A {
            val value: Any = when (interfaceName) {
                "org.mpris.MediaPlayer2" -> when (propertyName) {
                    "Identity" -> "Void Player"
                    "DesktopEntry" -> "void-player"
                    "CanQuit" -> true
                    "CanRaise" -> true
                    "HasTrackList" -> false
                    "SupportedUriSchemes" -> arrayOf("file")
                    "SupportedMimeTypes" -> arrayOf("audio/mpeg", "audio/flac", "audio/ogg", "audio/x-wav", "audio/mp4")
                    else -> ""
                }
                "org.mpris.MediaPlayer2.Player" -> when (propertyName) {
                    "PlaybackStatus" -> if (player.isPlaying.value) "Playing" else if (player.currentSong.value != null) "Paused" else "Stopped"
                    "Rate" -> player.playbackSpeed.value.toDouble()
                    "Position" -> player.currentPosition.value * 1000L
                    "MinimumRate" -> 0.5
                    "MaximumRate" -> 2.0
                    "CanGoNext" -> true
                    "CanGoPrevious" -> true
                    "CanPlay" -> true
                    "CanPause" -> true
                    "CanSeek" -> true
                    "CanControl" -> true
                    "Metadata" -> buildMetadataMap(player.currentSong.value)
                    else -> ""
                }
                else -> ""
            }
            return value as A
        }

        override fun <A : Any?> Set(interfaceName: String, propertyName: String, value: A) {}

        override fun GetAll(interfaceName: String): MutableMap<String, Variant<*>> {
            val map = linkedMapOf<String, Variant<*>>()
            when (interfaceName) {
                "org.mpris.MediaPlayer2" -> {
                    map["Identity"] = Variant("Void Player")
                    map["DesktopEntry"] = Variant("void-player")
                    map["CanQuit"] = Variant(true)
                    map["CanRaise"] = Variant(true)
                    map["HasTrackList"] = Variant(false)
                    map["SupportedUriSchemes"] = Variant(arrayOf("file"))
                    map["SupportedMimeTypes"] = Variant(arrayOf("audio/mpeg", "audio/flac", "audio/ogg", "audio/x-wav", "audio/mp4"))
                }
                "org.mpris.MediaPlayer2.Player" -> {
                    val status = if (player.isPlaying.value) "Playing" else if (player.currentSong.value != null) "Paused" else "Stopped"
                    map["PlaybackStatus"] = Variant(status)
                    map["Rate"] = Variant(player.playbackSpeed.value.toDouble())
                    map["Position"] = Variant(player.currentPosition.value * 1000L)
                    map["MinimumRate"] = Variant(0.5)
                    map["MaximumRate"] = Variant(2.0)
                    map["CanGoNext"] = Variant(true)
                    map["CanGoPrevious"] = Variant(true)
                    map["CanPlay"] = Variant(true)
                    map["CanPause"] = Variant(true)
                    map["CanSeek"] = Variant(true)
                    map["CanControl"] = Variant(true)
                    map["Metadata"] = Variant(buildMetadataMap(player.currentSong.value), "a{sv}")
                }
            }
            return map
        }
    }

    private inner class SingleInstanceObject : VoidSingleInstance {
        override fun getObjectPath(): String = "/io/github/tushar91316/VoidPlayer"
        override fun isRemote(): Boolean = false
        override fun OpenFiles(uris: Array<String>) {
            onOpenFiles(uris.toList())
        }
    }
}
