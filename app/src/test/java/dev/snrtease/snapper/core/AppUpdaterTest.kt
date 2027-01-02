package dev.snrtease.snapper.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class AppUpdaterTest {

    @Test
    fun parsesAndComparesSemVerCorrectly() {
        val v100 = AppUpdater.parseSemVer("v1.0.0")!!
        val v101 = AppUpdater.parseSemVer("1.0.1")!!
        val v110Beta1 = AppUpdater.parseSemVer("v1.1.0-beta.1")!!
        val v110Beta2 = AppUpdater.parseSemVer("v1.1.0-beta.2")!!
        val v110 = AppUpdater.parseSemVer("v1.1.0")!!

        assertTrue(v100 < v101)
        assertTrue(v101 < v110Beta1)
        assertTrue(v110Beta1 < v110Beta2)
        assertTrue(v110Beta2 < v110)
        assertEquals(0, v100.compareTo(AppUpdater.parseSemVer("1.0.0")!!))

        assertNull(AppUpdater.parseSemVer("latest"))
        assertNull(AppUpdater.parseSemVer("v1.2"))
        assertNull(AppUpdater.parseSemVer(""))
    }

    @Test
    fun parsesReleaseJsonPreferringArm64ApkAndDigestAndIgnoringDraftOrPrerelease() {
        val hash = "a".repeat(64)
        val validJson = """
            {
              "tag_name": "v0.2.0",
              "draft": false,
              "prerelease": false,
              "published_at": "2027-01-02T10:00:00Z",
              "body": "Fix things\nImprove UI",
              "html_url": "https://github.com/SnrTease/snapper-tun/releases/tag/v0.2.0",
              "assets": [
                {
                  "name": "snapper-x86_64.apk",
                  "size": 1000,
                  "browser_download_url": "https://github.com/SnrTease/snapper-tun/releases/download/v0.2.0/snapper-x86_64.apk"
                },
                {
                  "name": "snapper-arm64-v8a.apk",
                  "size": 25000000,
                  "digest": "sha256:$hash",
                  "browser_download_url": "https://github.com/SnrTease/snapper-tun/releases/download/v0.2.0/snapper-arm64-v8a.apk"
                },
                {
                  "name": "checksums.txt",
                  "size": 200,
                  "browser_download_url": "https://github.com/SnrTease/snapper-tun/releases/download/v0.2.0/checksums.txt"
                }
              ]
            }
        """.trimIndent()

        val info = AppUpdater.parseReleaseJson(validJson)
        assertNotNull(info)
        assertEquals("0.2.0", info!!.version.toString())
        assertEquals("snapper-arm64-v8a.apk", info.apkAsset?.name)
        assertEquals(hash, info.expectedSha256)
        assertTrue(info.checksumAssetUrl?.endsWith("checksums.txt") == true)

        val draftJson = validJson.replace("\"draft\": false", "\"draft\": true")
        assertNull(AppUpdater.parseReleaseJson(draftJson))

        val preJson = validJson.replace("\"prerelease\": false", "\"prerelease\": true")
        assertNull(AppUpdater.parseReleaseJson(preJson))

        val httpAssetJson = validJson.replace(
            "https://github.com/SnrTease/snapper-tun/releases/download/v0.2.0/snapper-arm64-v8a.apk",
            "http://github.com/SnrTease/snapper-tun/releases/download/v0.2.0/snapper-arm64-v8a.apk",
        )
        val httpFiltered = AppUpdater.parseReleaseJson(httpAssetJson)
        assertEquals("snapper-x86_64.apk", httpFiltered?.apkAsset?.name)
    }

    @Test
    fun selectsAbiSpecificApkOrFallsBackToUniversal() {
        val single = listOf(
            ReleaseAsset("snapper-universal.apk", "https://example.com/u.apk", 10L, null),
        )
        assertEquals("snapper-universal.apk", AppUpdater.selectApkAsset(single, listOf("arm64-v8a"))?.name)

        val multi = listOf(
            ReleaseAsset("snapper-0.2.0-arm64-v8a.apk", "https://example.com/arm64.apk", 10L, null),
            ReleaseAsset("snapper-0.2.0-universal.apk", "https://example.com/univ.apk", 20L, null),
        )
        assertEquals(
            "snapper-0.2.0-arm64-v8a.apk",
            AppUpdater.selectApkAsset(multi, listOf("arm64-v8a", "armeabi-v7a"))?.name,
        )
        assertEquals(
            "snapper-0.2.0-universal.apk",
            AppUpdater.selectApkAsset(multi, listOf("armeabi-v7a"))?.name,
        )

        val ambiguous = listOf(
            ReleaseAsset("snapper-armeabi-v7a.apk", "https://example.com/v7.apk", 10L, null),
            ReleaseAsset("snapper-x86_64.apk", "https://example.com/x86.apk", 10L, null),
        )
        assertNull(AppUpdater.selectApkAsset(ambiguous, listOf("arm64-v8a")))
    }

    @Test
    fun parsesAllSupportedSha256ChecksumFormats() {
        val hex1 = "0123456789abcdef".repeat(4)
        val hex2 = "fedcba9876543210".repeat(4)

        assertEquals(hex1, AppUpdater.parseSha256FromDigest("sha256:${hex1.uppercase()}"))
        assertNull(AppUpdater.parseSha256FromDigest("md5:$hex1"))

        val twoSpaces = "$hex1  other.apk\n$hex2  snapper-arm64-v8a.apk\n"
        assertEquals(hex2, AppUpdater.parseSha256FromChecksums(twoSpaces, "snapper-arm64-v8a.apk"))

        val binaryStar = "$hex1 *snapper-arm64-v8a.apk\n"
        assertEquals(hex1, AppUpdater.parseSha256FromChecksums(binaryStar, "snapper-arm64-v8a.apk"))

        val standalone = "${hex2.uppercase()}\n"
        assertEquals(hex2, AppUpdater.parseSha256FromChecksums(standalone, "snapper-arm64-v8a.apk"))

        assertNull(AppUpdater.parseSha256FromChecksums("not-a-hash  snapper.apk", "snapper.apk"))
    }

    @Test(expected = IOException::class)
    fun redirectClientRejectsHttpDowngrade() {
        HttpsRedirectClient.resolveRedirect(
            baseUrl = "https://github.com/SnrTease/snapper-tun/releases/download/v1.0.0/app.apk",
            locationHeader = "http://objects.githubusercontent.com/app.apk",
        )
    }

    @Test
    fun redirectClientAcceptsHttpsAbsoluteAndRelativeRedirects() {
        val abs = HttpsRedirectClient.resolveRedirect(
            baseUrl = "https://github.com/a/b",
            locationHeader = "https://objects.githubusercontent.com/file.apk",
        )
        assertEquals("https://objects.githubusercontent.com/file.apk", abs)

        val rel = HttpsRedirectClient.resolveRedirect(
            baseUrl = "https://api.github.com/repos/a/b/releases/latest",
            locationHeader = "/repos/a/b/releases/1",
        )
        assertEquals("https://api.github.com/repos/a/b/releases/1", rel)
    }
}
