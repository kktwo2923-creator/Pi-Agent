package com.zhousl.aether.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateManagerTest {
    @Test
    fun stableAndNightlyUseOnlyTheFork() {
        val repository = "kktwo2923-creator/Pi-Agent"
        assertTrue(GithubLatestReleaseUrl == "https://api.github.com/repos/$repository/releases/latest")
        assertTrue(GithubLatestNightlyRunUrl.startsWith("https://api.github.com/repos/$repository/actions/workflows/"))
        assertTrue(NightlyArtifactDownloadUrl.startsWith("https://nightly.link/$repository/workflows/"))
        assertTrue(isAppUpdateDownloadUrl("https://github.com/$repository/releases/download/v2.1.8/2Agent.apk", false))
        assertTrue(isAppUpdateDownloadUrl(NightlyArtifactDownloadUrl, true))
        assertFalse(isAppUpdateDownloadUrl(NightlyArtifactDownloadUrl, false))
        assertFalse(isAppUpdateDownloadUrl("https://github.com/other/Pi-Agent/releases/download/v2.1.8/2Agent.apk", false))
        assertFalse(isAppUpdateDownloadUrl("https://nightly.link/other/Pi-Agent/workflows/build.yml/main/2Agent.zip", true))
    }

    @Test
    fun installerRequiresTheExactPackageIncludingVariantSuffix() {
        val appId = "com.baimoqilin.aether"
        assertTrue(matchesInstalledPackage(appId, appId))
        assertTrue(matchesInstalledPackage("$appId.nightly", "$appId.nightly"))
        assertFalse(matchesInstalledPackage("top.ktwo.twoagent", appId))
        assertFalse(matchesInstalledPackage(appId, "$appId.debug"))
        assertFalse(matchesInstalledPackage("$appId.showcase", appId))
        assertFalse(matchesInstalledPackage(null, appId))
    }

    @Test
    fun comparesSemanticVersions() {
        assertTrue(isVersionNewer("v1.2.1", "1.2.0"))
        assertTrue(isVersionNewer("2.0.0", "1.9.9"))
        assertFalse(isVersionNewer("1.2.0", "1.2.0"))
        assertFalse(isVersionNewer("1.1.9", "1.2.0"))
    }

    @Test
    fun ignoresTagPrefixAndBuildMetadata() {
        assertTrue(isVersionNewer("V1.0.1+5", "1.0.0"))
        assertFalse(isVersionNewer("v1.0.0-beta01", "1.0.0"))
    }
}
