package com.tushar.voidplayer.player

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import com.tushar.voidplayer.MainActivity
import com.tushar.voidplayer.VoidPlayerApp
import com.tushar.voidplayer.auto.AutoLibrarySource
import com.tushar.voidplayer.auto.AutoMediaItemFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * Media3 session service for notifications, lock screen, Wear OS and Android Auto.
 *
 * The ExoPlayer is still owned by [VoidPlayerApp]; the session is created here because
 * [MediaLibrarySession.Builder] needs the service instance. The browse tree is loaded
 * from the last SQLite snapshot when the car binds before any Activity has run.
 */
class PlaybackService : MediaLibraryService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var librarySession: MediaLibrarySession? = null
    private var playerListener: Player.Listener? = null

    override fun onCreate() {
        super.onCreate()
        val app = runCatching { VoidPlayerApp.instance }.getOrNull() ?: return
        val player = runCatching { app.player.exoPlayer }.getOrNull() ?: return

        val callback = VoidLibraryCallback(
            app = app,
            source = AutoLibrarySource(this, app),
            factory = AutoMediaItemFactory(this, app.player, app.repository),
            scope = scope
        )
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val session = MediaLibrarySession.Builder(this, player, callback)
            .setSessionActivity(pendingIntent)
            .build()
        librarySession = session
        addSession(session)

        playerListener = object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                updateFavouriteLayout()
            }

            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                updateFavouriteLayout()
            }
        }.also(player::addListener)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? {
        if (!isTrustedController(controllerInfo)) return null
        return librarySession
    }

    private fun updateFavouriteLayout() {
        val session = librarySession ?: return
        val favourite = runCatching {
            VoidPlayerApp.instance.player.currentSong.value?.isFavorite == true
        }.getOrDefault(false)
        runCatching {
            session.setCustomLayout(listOf(VoidLibraryCallback.favouriteButton(favourite)))
        }
    }

    private fun isTrustedController(controllerInfo: MediaSession.ControllerInfo): Boolean {
        val uid = controllerInfo.uid
        if (uid == android.os.Process.myUid() || uid == android.os.Process.SYSTEM_UID || uid == 1002) {
            return true
        }
        val pkg = controllerInfo.packageName
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            val mgr = getSystemService(android.media.session.MediaSessionManager::class.java)
            val trustedBySystem = runCatching {
                mgr?.isTrustedForMediaControl(
                    android.media.session.MediaSessionManager.RemoteUserInfo(pkg, -1, uid)
                ) == true
            }.getOrDefault(false)
            if (trustedBySystem) return true
        }
        val uidPackages = runCatching { packageManager.getPackagesForUid(uid)?.toSet() }.getOrNull().orEmpty()
        return pkg in uidPackages && (pkg == packageName || pkg in TRUSTED_MEDIA_PACKAGES)
    }

    private companion object {
        val TRUSTED_MEDIA_PACKAGES = setOf(
            "com.android.systemui",
            "com.android.bluetooth",
            "com.google.android.projection.gearhead",
            "com.android.car",
            "com.google.android.wearable.app",
            "com.samsung.android.mdx"
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val result = super.onStartCommand(intent, flags, startId)
        val session = librarySession
        val player = runCatching { VoidPlayerApp.instance.player.exoPlayer }.getOrNull()
        if (session != null && player != null && (player.isPlaying || player.playWhenReady)) {
            onUpdateNotification(session, true)
        }
        return result
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val isPlaying = try {
            VoidPlayerApp.instance.player.isPlaying.value
        } catch (_: Throwable) {
            false
        }
        if (!isPlaying) stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        scope.cancel()
        playerListener?.let { listener ->
            runCatching { VoidPlayerApp.instance.player.exoPlayer.removeListener(listener) }
        }
        playerListener = null
        librarySession?.let { session ->
            runCatching { removeSession(session) }
            session.release()
        }
        librarySession = null
        // The ExoPlayer itself stays owned by the Application, not by this service.
        super.onDestroy()
    }
}
