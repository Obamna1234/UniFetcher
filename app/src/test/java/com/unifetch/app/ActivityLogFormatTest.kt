package com.unifetch.app

import com.unifetch.app.util.ActivityLogFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActivityLogFormatTest {

    @Test
    fun siteIsTheHostOnly() {
        assertEquals("instagram.com", ActivityLogFormat.siteOf("https://www.instagram.com/reel/AbC123/?igsh=xyz"))
        assertEquals("fb.watch", ActivityLogFormat.siteOf("https://fb.watch/abc/"))
        assertEquals("example.com", ActivityLogFormat.siteOf("https://user:pass@Example.com:8443/a?b=c#d"))
        assertEquals("unknown site", ActivityLogFormat.siteOf("not a link"))
        assertEquals("unknown site", ActivityLogFormat.siteOf(null))
        assertEquals("unknown site", ActivityLogFormat.siteOf("https://bad host/x"))
    }

    @Test
    fun linksAreCutDownToTheSite() {
        val out = ActivityLogFormat.redact("Unable to download https://www.example.com/watch/secret-video-name?token=abc now")
        assertEquals("Unable to download [link to example.com] now", out)
    }

    @Test
    fun videoIdsFromYtdlpErrorsAreRemoved() {
        val out = ActivityLogFormat.redact("ERROR: [Instagram] C8xYz_1: Requested content is not available")
        assertEquals("ERROR: [Instagram]: Requested content is not available", out)
    }

    @Test
    fun cookiesTokensAndPathsAreRemoved() {
        val out =
            ActivityLogFormat.redact(
                "Cookie: sessionid=12345; token=abcd password: hunter2 at /storage/emulated/0/Download/My Video.mp4 " +
                    "id 0123456789abcdef0123456789abcdef0123"
            )
        assertFalse(out.contains("12345"))
        assertFalse(out.contains("abcd "))
        assertFalse(out.contains("hunter2"))
        assertFalse(out.contains("Download/My"))
        assertFalse(out.contains("0123456789abcdef"))
    }

    @Test
    fun ordinaryTextAndErrorNamesAreLeftAlone() {
        val text = "NETWORK: Connection timed out after 30 seconds"
        assertEquals(text, ActivityLogFormat.redact(text))
        val crash = "android.app.ForegroundServiceStartNotAllowedException: not allowed\n\tat com.unifetch.app.DownloadService.onBind(DownloadService.kt:24)"
        assertEquals(crash, ActivityLogFormat.redact(crash))
    }

    @Test
    fun linesAreSingleLineAndCapped() {
        val line = ActivityLogFormat.line("2026-12-14 10:00:00", "Download failed", "first\nsecond   third")
        assertEquals("2026-12-14 10:00:00  Download failed · first second third", line)
        assertEquals("t  Event", ActivityLogFormat.line("t", "Event"))
        val long = ActivityLogFormat.line("t", "Event", "word ".repeat(200))
        assertEquals(ActivityLogFormat.MAX_LINE_LENGTH, long.length)
        assertTrue(long.endsWith("…"))
    }

    @Test
    fun keepsOnlyTheNewestLines() {
        val lines = (1..1000).map { "line $it" }
        val kept = ActivityLogFormat.trim(lines)
        assertEquals(ActivityLogFormat.MAX_LINES, kept.size)
        assertEquals("line 1000", kept.last())
        assertEquals(listOf("a"), ActivityLogFormat.trim(listOf("a")))
    }

    @Test
    fun crashesAreNewestFirstAndOnlyAFewAreKept() {
        var stored = ""
        for (i in 1..5) {
            stored = ActivityLogFormat.addCrash(stored, ActivityLogFormat.crashEntry("time$i", "java.lang.Error: boom $i"))
        }
        val parts = stored.split(ActivityLogFormat.CRASH_SEPARATOR)
        assertEquals(ActivityLogFormat.MAX_CRASHES, parts.size)
        assertTrue(parts.first().contains("boom 5"))
        assertTrue(parts.last().contains("boom 3"))
    }

    @Test
    fun crashReportsAreCleanedAndShortened() {
        val entry = ActivityLogFormat.crashEntry("now", "Failed for https://www.example.com/v/1?sig=zzz\n" + "x".repeat(50) + "\n".repeat(3) + "at line ".repeat(5000))
        assertTrue(entry.startsWith("Crash at now\n"))
        assertTrue(entry.contains("[link to example.com]"))
        assertTrue(entry.length < ActivityLogFormat.MAX_CRASH_LENGTH + 100)
        assertTrue(entry.endsWith("(shortened)"))
    }

    @Test
    fun wholeCookieHeadersAndBearerTokensAreRemoved() {
        val a = ActivityLogFormat.redact("Cookie: sessionid=abc; csrftoken=def; ds_user=me")
        assertFalse(a, "abc" in a || "def" in a || "ds_user" in a)
        val b = ActivityLogFormat.redact("Authorization: Bearer abc123")
        assertFalse(b, "abc123" in b)
        val c = ActivityLogFormat.redact("Authorization: Basic dXNlcjpwYXNz")
        assertFalse(c, "dXNlcjpwYXNz" in c)
    }

    @Test
    fun jsonStyleSecretsAreRemoved() {
        val a = ActivityLogFormat.redact("""{"token":"abc","password": "hunter2"}""")
        assertFalse(a, "abc" in a || "hunter2" in a)
    }

    @Test
    fun sdCardPathsAreRemoved() {
        val a = ActivityLogFormat.redact("Cannot write /storage/1A2B-3C4D/Movies/secret name.mp4 now")
        assertFalse(a, "1A2B" in a || "Movies" in a)
        assertTrue(a, "[file path]" in a)
    }

    @Test
    fun linksWithoutHttpsAreCutDownToTheSite() {
        val a = ActivityLogFormat.redact("opening www.instagram.com/reel/AbC123/?igsh=xyz now")
        assertFalse(a, "AbC123" in a || "igsh" in a)
        assertTrue(a, "[link to instagram.com]" in a)
        val b = ActivityLogFormat.redact("fb.watch/abcDEF123/ failed")
        assertFalse(b, "abcDEF123" in b)
        // A site name alone is fine, and ordinary words stay.
        assertEquals("opened facebook.com fine", ActivityLogFormat.redact("opened facebook.com fine"))
    }

    @Test
    fun quotedHeadersAreFullyRemoved() {
        val a = ActivityLogFormat.redact("""{'Cookie': 'SID=abc; HSID=def'}""")
        assertFalse(a, "abc" in a || "def" in a || "HSID" in a)
        val b = ActivityLogFormat.redact(""""Authorization": "Bearer abc123"""")
        assertFalse(b, "abc123" in b)
        val c = ActivityLogFormat.redact("""{"Set-Cookie": "a=1; b=2"}""")
        assertFalse(c, "a=1" in c || "b=2" in c)
    }

    @Test
    fun hugeTextIsCleanedQuickly() {
        val texts =
            listOf(
                "ab.".repeat(20_000) + "tail",
                "a1".repeat(20_000),
                "a".repeat(40_000),
                "[x".repeat(20_000),
                "Cookie: ".repeat(5_000),
                "x://".repeat(8_000),
                "token=".repeat(8_000),
            )
        val start = System.nanoTime()
        for (text in texts) {
            ActivityLogFormat.redact(text)
            ActivityLogFormat.crashEntry("now", text)
        }
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue("took $ms ms", ms < 5_000)
    }
}
