package com.example.fitdash

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class UpdateTest {
    @Test fun `versions are compared by number, not by letter`() {
        for ((newer, older) in listOf("v0.8.1" to "0.8.0", "0.10.0" to "0.9.9", "v1.0.0" to "0.99.99", "V0.8.0.1" to "0.8.0", "1" to "0.8.0", "v0.9.0" to "0.9.0-beta.2", "0.9.0-beta.11" to "0.9.0-beta.2", "0.9.0-rc.1" to "0.9.0-beta", "0.9.0-beta.1" to "0.9.0-beta")) {
            assertTrue("$newer > $older", isNewer(newer, older)); assertFalse("$older > $newer", isNewer(older, newer))
        }
        for ((a, b) in listOf("v0.8.0" to "0.8.0", "0.8" to "0.8.0", "0.8.0+build5" to "0.8.0", " v0.8.0 " to "0.8.0")) { assertFalse("$a = $b", isNewer(a, b)); assertFalse(isNewer(b, a)) }
        // Tags that aren't versions never nag
        for (tag in listOf("nightly", "", "v", "latest-0.9", "0.9.0 final", "99999999999.0")) { assertNull(tag, appVersion(tag)); assertFalse(tag, isNewer(tag, "0.8.0")) }
    }

    private val base = "https://github.com/jared-dot/FitDash/releases/download/v0.9.0/"
    private fun asset(name: String, url: String = base + name, state: String = "uploaded") = JSONObject().put("name", name).put("browser_download_url", url).put("size", 60_000_000).put("state", state).put("digest", "sha256:ABCD")

    @Test fun `the apk is picked out of the release's files`() {
        val files = JSONArray().put(asset("FitDash-0.9.0.apk.sha256")).put(asset("FitDash-0.9.0.aab")).put(asset("notes.txt")).put(asset("app-release-unsigned.apk")).put(asset("another-tool.apk")).put(asset("FitDash-0.9.0.APK"))
        assertEquals(ApkFile("FitDash-0.9.0.APK", base + "FitDash-0.9.0.APK", 60_000_000, "abcd"), pickApk(files))
        assertEquals("app-debug.apk", pickApk(JSONArray().put(asset("app-debug.apk")))!!.name)
        assertNull(pickApk(JSONArray().put(asset("FitDash-0.9.0.aab")))); assertNull(pickApk(JSONArray())); assertNull(pickApk(null))
        assertNull("still uploading", pickApk(JSONArray().put(asset("FitDash.apk", state = "starter"))))
        assertNull(pickApk(JSONArray().put(JSONObject().put("name", "FitDash.apk"))))
    }

    @Test fun `downloads only come from GitHub`() {
        assertTrue(trustedDownload(base + "a.apk")); assertTrue(trustedDownload("https://release-assets.githubusercontent.com/x"))
        for (u in listOf("http://github.com/a.apk", "https://github.com.evil.example/a.apk", "https://evil.example/github.com/a.apk", "https://github.com@evil.example/a.apk", "https://evilgithubusercontent.com/a.apk", "", "::")) assertFalse(u, trustedDownload(u))
        assertNull(pickApk(JSONArray().put(asset("FitDash.apk", "https://evil.example/FitDash.apk"))))
    }

    @Test fun `a release is read with its notes as plain text`() {
        val r = readRelease(JSONObject().put("tag_name", "v0.9.0").put("name", JSONObject.NULL).put("body", "## New\r\n\r\n\r\n\r\n- **Faster** scans\r\n- See [the guide](https://example.com)\r\n* `Fixes`").put("assets", JSONArray().put(asset("FitDash.apk"))).toString())
        assertEquals("0.9.0", r.version); assertEquals("v0.9.0", r.title); assertEquals("New\n\n• Faster scans\n• See the guide\n• Fixes", r.notes); assertNotNull(r.apk)
        assertEquals("", readRelease("""{"tag_name":"v1","body":null}""").notes)
        try { readRelease("{}"); fail() } catch (e: java.io.IOException) { }
    }

    @Test fun `what was found is still known the next time the app starts`() {
        val r = readRelease(JSONObject().put("tag_name", "v0.9.0").put("name", "FitDash 0.9.0").put("body", "## New\n- **Faster** scans\n\n- 5 * 3 and a_b").put("html_url", "https://github.com/jared-dot/FitDash/releases/tag/v0.9.0").put("assets", JSONArray().put(asset("FitDash.apk"))).toString())
        assertEquals("https://github.com/jared-dot/FitDash/releases/tag/v0.9.0", r.page); assertEquals(r, readRelease(r.json())); assertEquals(r.copy(apk = null), readRelease(r.copy(apk = null).json()))
        // Only a page on GitHub is ever opened
        for (page in listOf("https://evil.example/x", "http://github.com/x", "https://github.com@evil.example/", "")) assertEquals(page, RELEASE_PAGE, readRelease(JSONObject().put("tag_name", "v1").put("html_url", page).toString()).page)
        assertEquals(RELEASE_PAGE, readRelease("""{"tag_name":"v1"}""").page)
    }

    @Test fun `any answer counts for an hour, and no connection only for ten minutes`() {
        val now = 1_800_000_000_000; val minute = 60_000L
        assertFalse(checksNow(true, checkedAt(true, now), now + 59 * minute)); assertTrue(checksNow(true, checkedAt(true, now), now + 60 * minute))
        assertFalse(checksNow(true, checkedAt(false, now), now + 9 * minute)); assertTrue(checksNow(true, checkedAt(false, now), now + 10 * minute))
    }

    @Test fun `it asks once an hour, and Later keeps one version quiet for a day`() {
        val hour = 3_600_000L; val now = 1_800_000_000_000
        assertTrue(checksNow(true, 0, now)); assertFalse(checksNow(false, 0, now)); assertFalse(checksNow(true, now - hour + 1, now)); assertTrue(checksNow(true, now - hour, now))
        assertTrue("the clock was set back", checksNow(true, now + 5, now))
        assertTrue(isPutOff("v0.9.0", now - hour, "v0.9.0", now)); assertFalse(isPutOff("v0.9.0", now - 24 * hour, "v0.9.0", now)); assertFalse(isPutOff("v0.9.0", now, "v0.9.1", now)); assertFalse(isPutOff(null, 0, "v0.9.0", now))
    }

    @Test fun `progress only says 100 when it's done`() {
        assertEquals(0, percent(0, 200)); assertEquals(50, percent(100, 200)); assertEquals(99, percent(200, 200)); assertEquals(99, percent(300, 200)); assertNull(percent(5, 0)); assertNull(percent(5, -1))
        val r = AppRelease("v0.9.0", "", "", null)
        assertEquals("Downloading 0.9.0, 42%", updateLine(UpdateState.Downloading(r, 42))); assertNull(updateLine(UpdateState.Idle)); assertSame(r, UpdateState.Failed("x", r).release); assertNull(UpdateState.UpToDate("x").release)
    }
}
