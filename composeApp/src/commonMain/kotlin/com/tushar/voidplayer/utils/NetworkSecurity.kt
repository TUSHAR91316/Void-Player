package com.tushar.voidplayer.utils

/**
 * Security validators for external URLs opened or fetched by Void Player.
 * Prevents open-redirect / non-HTTPS schemes and authority-spoofing (`user@host`) payloads.
 */
object NetworkSecurity {
    private val allowedGitHubHosts = setOf(
        "github.com",
        "www.github.com",
        "objects.githubusercontent.com",
        "github-releases.githubusercontent.com",
        "release-assets.githubusercontent.com"
    )

    private val allowedFdroidHosts = setOf(
        "f-droid.org",
        "www.f-droid.org"
    )

    fun isAllowedUpdateUrl(rawUrl: String?): Boolean {
        val host = extractVerifiedHttpsHost(rawUrl) ?: return false
        return host in allowedGitHubHosts || host in allowedFdroidHosts
    }

    fun isAllowedGitHubReleaseUrl(rawUrl: String?): Boolean {
        val host = extractVerifiedHttpsHost(rawUrl) ?: return false
        return host in allowedGitHubHosts
    }

    internal fun extractVerifiedHttpsHost(rawUrl: String?): String? {
        if (rawUrl.isNullOrBlank()) return null
        val trimmed = rawUrl.trim()
        if (trimmed.any { it.isWhitespace() || it.code < 0x20 || it.code == 0x7F }) return null
        if (!trimmed.startsWith("https://", ignoreCase = true)) return null

        val afterScheme = trimmed.substring(8)
        if (afterScheme.isEmpty()) return null
        val slashIdx = afterScheme.indexOfAny(charArrayOf('/', '?', '#'))
        val authority = if (slashIdx >= 0) afterScheme.substring(0, slashIdx) else afterScheme
        if (authority.isEmpty() || authority.contains('@')) return null

        val host = authority.substringBefore(':').lowercase()
        if (host.isEmpty()) return null
        return host
    }
}
