package com.tushar.voidplayer.player

import android.content.Intent
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.tushar.voidplayer.VoidPlayerApp

class PlaybackService : MediaSessionService() {

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        if (!isTrustedController(controllerInfo)) return null
        // Guard against UninitializedPropertyAccessException. In rare cases Android may restart
        // the service process without calling Application.onCreate() first.
        return try {
            VoidPlayerApp.instance.player.getMediaSession()
        } catch (e: Throwable) {
            null
        }
    }

    private fun isTrustedController(controllerInfo: MediaSession.ControllerInfo): Boolean {
        val uid = controllerInfo.uid
        if (uid == android.os.Process.myUid() || uid == android.os.Process.SYSTEM_UID || uid == 1002) {
            return true
        }
        val pkg = controllerInfo.packageName
        if (pkg == packageName || pkg in TRUSTED_MEDIA_PACKAGES) {
            return true
        }
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            val mgr = getSystemService(android.media.session.MediaSessionManager::class.java)
            runCatching {
                mgr?.isTrustedForMediaControl(
                    android.media.session.MediaSessionManager.RemoteUserInfo(pkg, -1, uid)
                ) == true
            }.getOrDefault(false)
        } else {
            false
        }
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
        super.onStartCommand(intent, flags, startId)
        return START_STICKY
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
        super.onDestroy()
        // Player lifecycle is managed by the Application class for now
    }
}
