package com.unifetch.app

import com.unifetch.app.util.StreamPicker
import com.unifetch.app.util.StreamPicker.Candidate
import com.unifetch.app.util.StreamPicker.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamPickerTest {
    private fun c(url: String) = Candidate(url, StreamPicker.classify(url)!!)

    @Test
    fun recognisesStreamsAndIgnoresPieces() {
        assertEquals(Kind.HLS, StreamPicker.classify("https://cdn.example.com/v/123/master.m3u8?token=abc"))
        assertEquals(Kind.HLS, StreamPicker.classify("https://cdn.example.com/play?file=video.m3u8"))
        assertEquals(Kind.DASH, StreamPicker.classify("https://cdn.example.com/v/manifest.mpd"))
        assertEquals(Kind.FILE, StreamPicker.classify("https://cdn.example.com/v/1080p.mp4?e=1"))
        assertNull(StreamPicker.classify("https://cdn.example.com/v/seg-12.ts"))
        assertNull(StreamPicker.classify("https://cdn.example.com/v/chunk-3.m4s"))
        assertNull(StreamPicker.classify("https://example.com/player.js"))
        assertNull(StreamPicker.classify("blob:https://example.com/123"))
    }

    @Test
    fun ignoresLocalAndHomeNetworkAddresses() {
        assertNull(StreamPicker.classify("http://127.0.0.1:8080/video.mp4"))
        assertNull(StreamPicker.classify("http://192.168.1.1/cam/live.m3u8"))
        assertNull(StreamPicker.classify("http://10.0.0.5/x.mp4"))
        assertNull(StreamPicker.classify("http://172.20.1.1/x.mpd"))
        assertNull(StreamPicker.classify("http://localhost/x.mp4"))
        assertNull(StreamPicker.classify("http://[::1]/x.mp4"))
        assertNull(StreamPicker.classify("http://printer.local/x.mp4"))
        assertEquals(Kind.FILE, StreamPicker.classify("https://172.217.1.1/x.mp4"))
        assertEquals(Kind.HLS, StreamPicker.classify("https://fdcdn.example.com/x.m3u8"))
    }

    @Test
    fun prefersTheMainHlsPlaylistOverPreviewsAndVariants() {
        val picked =
            StreamPicker.pick(
                listOf(
                    c("https://cdn.example.com/previews/clip1.mp4"),
                    c("https://cdn.example.com/v/123/master.m3u8"),
                    c("https://cdn.example.com/v/123/720p/index.m3u8"),
                )
            )
        assertEquals("https://cdn.example.com/v/123/master.m3u8", picked?.url)
    }

    @Test
    fun takesTheFirstPlaylistWhenNoneIsCalledMaster() {
        val picked =
            StreamPicker.pick(
                listOf(c("https://cdn.example.com/a/playlist.m3u8"), c("https://cdn.example.com/a/1080/chunks.m3u8"))
            )
        assertEquals("https://cdn.example.com/a/playlist.m3u8", picked?.url)
    }

    @Test
    fun plainFileWhenThatIsAllThereIs() {
        val picked =
            StreamPicker.pick(
                listOf(c("https://cdn.example.com/thumbs/sprite.mp4"), c("https://cdn.example.com/video/full.mp4"))
            )
        assertEquals("https://cdn.example.com/video/full.mp4", picked?.url)
    }

    @Test
    fun aTrailerIsStillBetterThanNothing() {
        val picked = StreamPicker.pick(listOf(c("https://cdn.example.com/trailers/scene.mp4")))
        assertEquals("https://cdn.example.com/trailers/scene.mp4", picked?.url)
    }

    @Test
    fun describeHidesTokens() {
        assertEquals(
            "HLS stream (cdn.example.com/…/master.m3u8)",
            StreamPicker.describe(c("https://cdn.example.com/v/123/master.m3u8?token=secret")),
        )
    }

    @Test
    fun ignoresOddWaysOfWritingLocalAddresses() {
        listOf(
                "http://0x7f.1/x.mp4", // hex
                "http://017700000001/x.mp4", // octal, one number
                "http://2130706433/x.mp4", // decimal, one number
                "http://127.1/x.mp4", // short form
                "http://0177.0.0.1/x.mp4", // octal parts
                "http://[::ffff:127.0.0.1]/x.mp4", // IPv4 inside IPv6
                "http://[::ffff:7f00:1]/x.mp4",
                "http://[::127.0.0.1]/x.mp4",
                "http://[64:ff9b::7f00:1]/x.mp4", // NAT64
                "http://[fd12:3456::1]/x.mp4",
                "http://[fe80::1]/x.mp4",
                "http://100.64.0.1/x.mp4", // carrier-grade NAT
                "http://100.127.255.255/x.mp4",
                "http://169.254.169.254/x.mp4", // cloud metadata
                "http://192.0.0.1/x.mp4",
                "http://198.18.0.1/x.mp4",
                "http://224.0.0.1/x.mp4",
                "http://localhost./x.mp4", // trailing dot
                "http://box.internal/x.mp4",
                "http://router.lan/x.mp4",
                "http://nas.home.arpa/x.mp4",
                "http://user:pw@127.0.0.1/x.mp4",
                "http://999.1.1.1/x.mp4", // not a valid address: refused, not guessed
            )
            .forEach { assertTrue(it, StreamPicker.isLocalAddress(it)) }
    }

    @Test
    fun publicAddressesAndNamesAreNotBlocked() {
        listOf(
                "https://172.217.1.1/x.mp4",
                "https://8.8.8.8/x.mp4",
                "https://100.63.255.255/x.mp4",
                "https://100.128.0.1/x.mp4",
                "https://172.15.0.1/x.mp4",
                "https://172.32.0.1/x.mp4",
                "https://[2606:4700::1111]/x.mp4",
                "https://cdn.example.com/x.mp4",
                "https://fdcdn.example.com/x.m3u8",
                "https://bad.ace/x.mp4",
                "https://video-0x7f.example.org/x.mp4",
            )
            .forEach { assertFalse(it, StreamPicker.isLocalAddress(it)) }
    }

    @Test
    fun resolvedAddressesAreCheckedToo() {
        fun addr(vararg b: Int) =
            java.net.InetAddress.getByAddress(ByteArray(b.size) { b[it].toByte() })
        assertTrue(StreamPicker.isLocalAddress(addr(127, 0, 0, 1)))
        assertTrue(StreamPicker.isLocalAddress(addr(192, 168, 0, 9)))
        assertTrue(StreamPicker.isLocalAddress(addr(100, 64, 1, 1)))
        assertTrue(StreamPicker.isLocalAddress(addr(0, 0, 0, 0)))
        assertTrue(StreamPicker.isLocalAddress(addr(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0xFF, 0xFF, 10, 0, 0, 1)))
        assertTrue(StreamPicker.isLocalAddress(addr(0xFD, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1)))
        assertFalse(StreamPicker.isLocalAddress(addr(93, 184, 216, 34)))
        assertFalse(StreamPicker.isLocalAddress(addr(0x26, 0x06, 0x47, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0x11, 0x11)))
    }

    @Test
    fun aBackslashIsReadLikeASlash() {
        assertTrue(StreamPicker.isLocalAddress("https://127.0.0.1\\@evil.com/x.mp4"))
        assertTrue(StreamPicker.isLocalAddress("https://192.168.1.1\\x.mp4"))
        assertFalse(StreamPicker.isLocalAddress("https://cdn.example.com/x.mp4"))
    }
}
