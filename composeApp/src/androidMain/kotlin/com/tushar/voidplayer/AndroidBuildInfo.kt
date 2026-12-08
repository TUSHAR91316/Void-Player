package com.tushar.voidplayer

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

object AndroidBuildInfo {
    @Volatile
    var versionName: String = "2.6.0"
        private set

    @Volatile
    var distribution: String = "fdroid"
        private set

    fun init(context: Context) {
        runCatching {
            val pm = context.packageManager
            val pInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, 0)
            }
            pInfo.versionName?.takeIf { it.isNotBlank() }?.let { versionName = it }

            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(context.packageName, PackageManager.ApplicationInfoFlags.of(PackageManager.GET_META_DATA.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
            }
            appInfo.metaData?.getString("void.distribution")?.takeIf { it.isNotBlank() }?.let {
                distribution = it
            }
        }
    }
}
