package com.batterymonitor.hyper

import com.batterymonitor.hyper.update.UpdateChecker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {

    private val sha = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

    private val releaseJson = """
        {
          "tag_name": "v1.0.2",
          "name": "HyperBatteryMonitor v1.0.2",
          "draft": false,
          "prerelease": false,
          "html_url": "https://github.com/NetlApps/HyperBatteryMonitor/releases/tag/v1.0.2",
          "body": "## What's Changed\n* Fix parser\n",
          "assets": [
            {
              "name": "HyperBatteryMonitor-v1.0.2.apk",
              "browser_download_url": "https://github.com/NetlApps/HyperBatteryMonitor/releases/download/v1.0.2/HyperBatteryMonitor-v1.0.2.apk",
              "size": 2882784
            },
            {
              "name": "HyperBatteryMonitor-v1.0.2.apk.sha256",
              "browser_download_url": "https://github.com/NetlApps/HyperBatteryMonitor/releases/download/v1.0.2/HyperBatteryMonitor-v1.0.2.apk.sha256",
              "size": 120
            }
          ]
        }
    """.trimIndent()

    @Test
    fun comparesVersions() {
        assertTrue(UpdateChecker.compareVersions("1.0.2", "1.0.1") > 0)
        assertTrue(UpdateChecker.compareVersions("1.0.10", "1.0.2") > 0)
        assertTrue(UpdateChecker.compareVersions("v2.0", "1.9.9") > 0)
        assertEquals(0, UpdateChecker.compareVersions("1.0.1", "v1.0.1"))
        assertEquals(0, UpdateChecker.compareVersions("1.0", "1.0.0"))
        assertTrue(UpdateChecker.compareVersions("1.0.1", "1.0.2") < 0)
    }

    @Test
    fun parsesNewerRelease() {
        var requestedShaUrl: String? = null
        val res = UpdateChecker.parseRelease(releaseJson, "1.0.1") { url ->
            requestedShaUrl = url
            "$sha  HyperBatteryMonitor-v1.0.2.apk\n"
        }
        assertTrue(res.ok)
        assertTrue(res.hasUpdate)
        assertNull(res.error)
        val info = res.info
        assertNotNull(info)
        assertEquals("1.0.2", info!!.versionName)
        assertEquals("v1.0.2", info.tag)
        assertEquals("HyperBatteryMonitor-v1.0.2.apk", info.apkName)
        assertEquals(2882784L, info.apkSize)
        assertEquals(sha, info.sha256)
        assertTrue(info.apkUrl.endsWith(".apk"))
        assertEquals(
            "https://github.com/NetlApps/HyperBatteryMonitor/releases/download/v1.0.2/HyperBatteryMonitor-v1.0.2.apk.sha256",
            requestedShaUrl
        )
        assertTrue(info.notes.contains("What's Changed"))
    }

    @Test
    fun upToDateWhenSameVersion() {
        val res = UpdateChecker.parseRelease(releaseJson, "1.0.2")
        assertTrue(res.ok)
        assertFalse(res.hasUpdate)
        assertNotNull(res.info)
        assertNull(res.info!!.sha256)
    }

    @Test
    fun errorWhenNoApkAsset() {
        val json = """{"tag_name":"v2.0.0","assets":[{"name":"notes.txt","browser_download_url":"https://example.com/notes.txt","size":10}]}"""
        val res = UpdateChecker.parseRelease(json, "1.0.1")
        assertFalse(res.ok)
        assertFalse(res.hasUpdate)
        assertTrue(res.error!!.contains("APK"))
    }

    @Test
    fun errorOnBrokenJson() {
        val res = UpdateChecker.parseRelease("<html>rate limited</html>", "1.0.1")
        assertFalse(res.ok)
        assertNotNull(res.error)
    }

    @Test
    fun skipsDraftAndHandlesMissingTag() {
        val draft = UpdateChecker.parseRelease("""{"draft":true,"tag_name":"v9.9.9","assets":[]}""", "1.0.1")
        assertFalse(draft.ok)
        val noTag = UpdateChecker.parseRelease("""{"tag_name":"","assets":[]}""", "1.0.1")
        assertFalse(noTag.ok)
    }

    @Test
    fun prefersMainApkAsset() {
        val json = """
            {
              "tag_name": "v1.0.3",
              "body": "",
              "assets": [
                {"name": "other-tool.apk", "browser_download_url": "https://example.com/other.apk", "size": 5},
                {"name": "HyperBatteryMonitor-v1.0.3.apk", "browser_download_url": "https://example.com/main.apk", "size": 100}
              ]
            }
        """.trimIndent()
        val res = UpdateChecker.parseRelease(json, "1.0.2")
        assertTrue(res.ok)
        assertTrue(res.hasUpdate)
        assertEquals("HyperBatteryMonitor-v1.0.3.apk", res.info!!.apkName)
        assertEquals("https://example.com/main.apk", res.info!!.apkUrl)
    }
}
