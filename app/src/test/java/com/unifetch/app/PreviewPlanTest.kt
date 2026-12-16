package com.unifetch.app

import com.unifetch.app.util.Format
import com.unifetch.app.util.PreviewPlan
import com.unifetch.app.util.PreviewPlan.Plan
import com.unifetch.app.util.PreviewPlan.Quality
import com.unifetch.app.util.VideoInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewPlanTest {

    private fun both(height: Int, url: String = "https://cdn.example.com/v$height.mp4") =
        Format(
            formatId = "c$height",
            url = url,
            ext = "mp4",
            vcodec = "avc1",
            acodec = "mp4a",
            height = height.toDouble(),
            protocol = "https",
        )

    private fun videoOnly(height: Int) =
        Format(
            formatId = "v$height",
            url = "https://cdn.example.com/video$height.mp4",
            ext = "mp4",
            vcodec = "avc1",
            acodec = "none",
            height = height.toDouble(),
            protocol = "https",
        )

    private fun audioOnly(bitrate: Double, name: String = "a") =
        Format(
            formatId = name,
            url = "https://cdn.example.com/$name.m4a",
            ext = "m4a",
            vcodec = "none",
            acodec = "mp4a",
            abr = bitrate,
            protocol = "https",
        )

    private fun info(vararg formats: Format) = VideoInfo(formats = formats.toList())

    private fun Plan?.single(): Plan.Single = this as Plan.Single

    @Test
    fun picksTheTallestCombinedFileThatFitsTheQuality() {
        val i = info(both(360), both(720), both(1080))
        assertEquals(360, PreviewPlan.choose(i, Quality.LOW).single().height)
        assertEquals(720, PreviewPlan.choose(i, Quality.MEDIUM).single().height)
        assertEquals(1080, PreviewPlan.choose(i, Quality.BEST).single().height)
    }

    @Test
    fun ifEverythingIsTallerTakesTheSmallest() {
        val i = info(both(1080), both(1440))
        assertEquals(1080, PreviewPlan.choose(i, Quality.LOW).single().height)
    }

    @Test
    fun combinesVideoOnlyWithTheBestAudio() {
        val i = info(videoOnly(480), videoOnly(720), audioOnly(48.0, "low"), audioOnly(128.0, "high"))
        val plan = PreviewPlan.choose(i, Quality.MEDIUM)
        assertTrue(plan is Plan.Merged)
        plan as Plan.Merged
        assertEquals(720, plan.height)
        assertTrue(plan.video.url.endsWith("video720.mp4"))
        assertTrue(plan.audio.url.endsWith("high.m4a"))
    }

    @Test
    fun aCombinedFileBeatsTwoStreamsAtTheSameHeight() {
        val i = info(videoOnly(720), audioOnly(128.0), both(720))
        assertTrue(PreviewPlan.choose(i, Quality.MEDIUM) is Plan.Single)
    }

    @Test
    fun aTallerMergedPairBeatsAShorterCombinedFile() {
        val i = info(both(360), videoOnly(720), audioOnly(128.0))
        val plan = PreviewPlan.choose(i, Quality.MEDIUM)
        assertTrue(plan is Plan.Merged)
        assertEquals(720, plan?.height)
    }

    @Test
    fun videoOnlyWithoutAudioStreamPlaysSilently() {
        val i = info(videoOnly(480))
        val plan = PreviewPlan.choose(i, Quality.MEDIUM)
        assertTrue(plan is Plan.Single)
        assertEquals(480, plan?.height)
    }

    @Test
    fun audioOnlyPagesPlayTheAudio() {
        val plan = PreviewPlan.choose(info(audioOnly(128.0)), Quality.MEDIUM)
        assertTrue(plan is Plan.Single)
        assertNull(plan?.height)
    }

    @Test
    fun skipsFormatsThePlayerCantStream() {
        val dash = both(720).copy(protocol = "http_dash_segments")
        val story = both(90).copy(ext = "mhtml", formatNote = "storyboard")
        assertNull(PreviewPlan.choose(info(dash, story), Quality.BEST))
    }

    @Test
    fun onlyPlaysHttpsAndNeverThisDeviceOrTheHomeNetwork() {
        val http = both(720, "http://cdn.example.com/v.mp4")
        val local = both(720, "https://192.168.1.5/v.mp4")
        val localhost = both(720, "https://localhost/v.mp4")
        val other = both(720, "ftp://cdn.example.com/v.mp4")
        assertNull(PreviewPlan.choose(info(http, local, localhost, other), Quality.BEST))
    }

    @Test
    fun hlsPlaylistsAreAllowed() {
        val hls = both(720, "https://cdn.example.com/master.m3u8").copy(protocol = "m3u8_native")
        val plan = PreviewPlan.choose(info(hls), Quality.MEDIUM).single()
        assertEquals(PreviewPlan.Kind.HLS, plan.stream.kind)
    }

    @Test
    fun anHlsVideoIsNeverPairedWithAFileAudio() {
        val hlsVideo = videoOnly(720).copy(protocol = "m3u8_native")
        val plan = PreviewPlan.choose(info(hlsVideo, audioOnly(128.0)), Quality.MEDIUM)
        // Plays the video on its own rather than mixing playlist and file.
        assertTrue(plan is Plan.Single)
    }

    @Test
    fun filesWithNoCodecInfoCountAsVideoWithSound() {
        val plain =
            Format(url = "https://cdn.example.com/clip.mp4", ext = "mp4", height = 480.0)
        val plan = PreviewPlan.choose(info(plain), Quality.MEDIUM)
        assertEquals(480, plan?.height)
    }

    @Test
    fun nothingToPlayReturnsNull() {
        assertNull(PreviewPlan.choose(VideoInfo(), Quality.MEDIUM))
        assertNull(PreviewPlan.choose(VideoInfo(formats = null), Quality.MEDIUM))
    }

    @Test
    fun headersAreCleanedBeforeTheyReachThePlayer() {
        val headers =
            mapOf(
                "User-Agent" to "Mozilla/5.0",
                "Referer" to "https://www.example.com/",
                "Accept-Encoding" to "gzip",
                "Host" to "evil.example.com",
                "Bad Name" to "x",
                "X-Test" to "line1\r\nInjected: yes",
            )
        val clean = PreviewPlan.cleanHeaders(headers)
        assertEquals(setOf("User-Agent", "Referer"), clean.keys)
        assertNotNull(PreviewPlan.cleanHeaders(null))
    }

    @Test
    fun siteHeadersTravelWithTheStream() {
        val f = both(720).copy(httpHeaders = mapOf("Referer" to "https://www.example.com/"))
        val plan = PreviewPlan.choose(info(f), Quality.MEDIUM).single()
        assertEquals("https://www.example.com/", plan.stream.headers["Referer"])
    }

    @Test
    fun listsTheAvailableHeightsTallestFirst() {
        val i = info(both(360), videoOnly(1080), audioOnly(128.0), both(720))
        assertEquals(listOf(1080, 720, 360), PreviewPlan.heights(i))
    }

    @Test
    fun signInHeadersAreNeverForwardedToThePlayer() {
        val clean =
            PreviewPlan.cleanHeaders(
                mapOf(
                    "Cookie" to "a=1",
                    "Authorization" to "Bearer x",
                    "Proxy-Authorization" to "Basic y",
                    "User-Agent" to "UA",
                    "Referer" to "https://example.com/",
                )
            )
        assertEquals(setOf("User-Agent", "Referer"), clean.keys)
    }
}
