package com.tushar.voidplayer.utils

import android.content.Context
import android.os.Build

object UpdateChecker {

    internal fun readBoundedText(inputStream: java.io.InputStream, maxBytes: Int): String? =
        JvmHttpClient.readBoundedText(inputStream, maxBytes)

    private fun getAppVersionName(context: Context): String {
        return try {
            val pm = context.packageManager
            val pInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(context.packageName, android.content.pm.PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, 0)
            }
            pInfo.versionName ?: com.tushar.voidplayer.AndroidBuildInfo.versionName
        } catch (_: Throwable) {
            com.tushar.voidplayer.AndroidBuildInfo.versionName
        }
    }

    suspend fun checkForUpdates(context: Context): UpdateInfo {
        val currentVersion = getAppVersionName(context)
        val isFdroid = isInstalledViaFdroid(context)
        return GitHubReleaseChecker.checkLatestRelease(
            currentVersion = currentVersion,
            userAgentPlatform = "Android",
            preferredAssetExtensions = listOf(".apk"),
            isManagedExternally = isFdroid,
            managedMessage = "Updates are managed by your F-Droid client."
        )
    }

    private fun isInstalledViaFdroid(context: Context): Boolean {
        if (com.tushar.voidplayer.AndroidBuildInfo.distribution == "fdroid") return true
        return try {
            val pm = context.packageManager
            val installer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                pm.getInstallSourceInfo(context.packageName).installingPackageName
            } else {
                @Suppress("DEPRECATION")
                pm.getInstallerPackageName(context.packageName)
            }
            installer?.contains("fdroid", ignoreCase = true) == true
        } catch (_: Throwable) {
            false
        }
    }

    internal fun isVersionNewer(remote: String, current: String): Boolean =
        GitHubReleaseChecker.isVersionNewer(remote, current)
}
