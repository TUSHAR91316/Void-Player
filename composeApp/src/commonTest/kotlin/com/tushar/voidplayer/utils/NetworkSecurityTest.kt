package com.tushar.voidplayer.utils

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NetworkSecurityTest {

    @Test
    fun allowsOfficialHttpsReleaseAndFdroidUrlsOnly() {
        assertTrue(NetworkSecurity.isAllowedGitHubReleaseUrl("https://github.com/TUSHAR91316/Void-Player/releases/tag/V2.5.0"))
        assertTrue(NetworkSecurity.isAllowedGitHubReleaseUrl("https://objects.githubusercontent.com/github-production-release-asset-2e65be/app.apk"))
        assertTrue(NetworkSecurity.isAllowedGitHubReleaseUrl("https://release-assets.githubusercontent.com/VoidPlayer.apk"))
        assertTrue(NetworkSecurity.isAllowedUpdateUrl("https://f-droid.org/packages/com.tushar.voidplayer/"))

        assertFalse(NetworkSecurity.isAllowedUpdateUrl(null))
        assertFalse(NetworkSecurity.isAllowedUpdateUrl(""))
        assertFalse(NetworkSecurity.isAllowedUpdateUrl("http://github.com/TUSHAR91316/Void-Player/releases"))
        assertFalse(NetworkSecurity.isAllowedUpdateUrl("javascript:alert(1)"))
        assertFalse(NetworkSecurity.isAllowedUpdateUrl("file:///data/local/tmp/evil.apk"))
        assertFalse(NetworkSecurity.isAllowedUpdateUrl("https://github.com@evil.example/payload.apk"))
        assertFalse(NetworkSecurity.isAllowedUpdateUrl("https://evil-github.com/payload.apk"))
        assertFalse(NetworkSecurity.isAllowedGitHubReleaseUrl("https://f-droid.org/packages/com.tushar.voidplayer/"))
        assertFalse(NetworkSecurity.isAllowedUpdateUrl("https://github.com/\nnewline"))
    }
}
