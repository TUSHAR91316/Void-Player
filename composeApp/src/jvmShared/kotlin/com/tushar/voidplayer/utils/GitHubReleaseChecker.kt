package com.tushar.voidplayer.utils

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection

object GitHubReleaseChecker {

    private const val GITHUB_API_URL = "https://api.github.com/repos/TUSHAR91316/Void-Player/releases/latest"
    private const val RELEASES_PAGE = "https://github.com/TUSHAR91316/Void-Player/releases"
    private const val MAX_RESPONSE_BYTES = 512 * 1024

    suspend fun checkLatestRelease(
        currentVersion: String,
        userAgentPlatform: String,
        preferredAssetExtensions: List<String>,
        isManagedExternally: Boolean = false,
        managedMessage: String = ""
    ): UpdateInfo = withContext(Dispatchers.IO) {
        if (isManagedExternally) {
            return@withContext UpdateInfo(
                isUpdateAvailable = false,
                latestVersion = currentVersion,
                currentVersion = currentVersion,
                releaseNotes = managedMessage,
                downloadUrl = null,
                releasePageUrl = "",
                isFdroidInstall = true
            )
        }

        try {
            val (code, responseText) = JvmHttpClient.get(
                urlString = GITHUB_API_URL,
                userAgent = "VoidPlayer-$userAgentPlatform/$currentVersion",
                accept = "application/vnd.github.v3+json",
                timeoutMs = 4000,
                maxBytes = MAX_RESPONSE_BYTES
            )
            if (code == HttpURLConnection.HTTP_OK && responseText != null) {
                val json = JSONObject(responseText)
                val tagName = json.optString("tag_name", "").trim()
                val body = json.optString("body", "Bug fixes and performance improvements.")
                val rawHtmlUrl = json.optString("html_url", "")
                val safeHtmlUrl = if (NetworkSecurity.isAllowedGitHubReleaseUrl(rawHtmlUrl)) {
                    rawHtmlUrl
                } else {
                    RELEASES_PAGE
                }

                var assetUrl: String? = null
                val assets = json.optJSONArray("assets")
                if (assets != null) {
                    outer@ for (ext in preferredAssetExtensions) {
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            val name = asset.optString("name", "")
                            if (name.endsWith(ext, ignoreCase = true)) {
                                val candidateUrl = asset.optString("browser_download_url", "")
                                if (NetworkSecurity.isAllowedGitHubReleaseUrl(candidateUrl)) {
                                    assetUrl = candidateUrl
                                    break@outer
                                }
                            }
                        }
                    }
                }

                val cleanRemoteVersion = tagName.removePrefix("v").removePrefix("V").trim()
                val isNewer = isVersionNewer(cleanRemoteVersion, currentVersion)

                return@withContext UpdateInfo(
                    // A release can hold files for other platforms only.
                    isUpdateAvailable = isNewer && assetUrl != null,
                    latestVersion = cleanRemoteVersion.ifBlank { currentVersion },
                    currentVersion = currentVersion,
                    releaseNotes = body,
                    downloadUrl = assetUrl ?: safeHtmlUrl,
                    releasePageUrl = safeHtmlUrl,
                    isFdroidInstall = false
                )
            }
        } catch (e: Throwable) {
            System.err.println("GitHubReleaseChecker: Update check failed: ${e.message}")
        }

        UpdateInfo(
            isUpdateAvailable = false,
            latestVersion = currentVersion,
            currentVersion = currentVersion,
            releaseNotes = "",
            downloadUrl = null,
            releasePageUrl = RELEASES_PAGE,
            isFdroidInstall = false
        )
    }

    internal fun isVersionNewer(remote: String, current: String): Boolean {
        if (remote.isBlank()) return false
        val remoteParts = remote.substringBefore('-').split('.').mapNotNull { it.toIntOrNull() }
        val currentParts = current.substringBefore('-').split('.').mapNotNull { it.toIntOrNull() }

        val length = maxOf(remoteParts.size, currentParts.size)
        for (i in 0 until length) {
            val r = remoteParts.getOrElse(i) { 0 }
            val c = currentParts.getOrElse(i) { 0 }
            if (r > c) return true
            if (r < c) return false
        }
        return false
    }
}
