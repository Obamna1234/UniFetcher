package com.unifetch.app

import com.unifetch.app.util.LinkExtractor
import com.unifetch.app.util.LinkExtractor.Kind
import com.unifetch.app.util.readAtMost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkExtractorTest {
    private fun links(text: String, html: Boolean = false) = LinkExtractor.fromText(text, html)

    private fun bytes(s: String) = s.toByteArray(Charsets.UTF_8)

    @Test
    fun findsLinksInPlainNotes() {
        val text = "Watch these:\nhttps://www.instagram.com/reel/AbC123/\n- https://fb.watch/xyz/ and more\nhttp://example.com/a?b=1"
        assertEquals(
            listOf("https://www.instagram.com/reel/AbC123/", "https://fb.watch/xyz/", "http://example.com/a?b=1"),
            links(text),
        )
    }

    @Test
    fun sentencePunctuationIsNotPartOfTheLink() {
        assertEquals(listOf("https://example.com/a"), links("see (https://example.com/a)."))
        assertEquals(listOf("https://example.com/a"), links("\"https://example.com/a\", and"))
        assertEquals(listOf("https://example.com/a"), links("<https://example.com/a>!"))
        // Balanced brackets inside a link stay.
        assertEquals(listOf("https://en.wikipedia.org/wiki/Foo_(bar)"), links("https://en.wikipedia.org/wiki/Foo_(bar)"))
    }

    @Test
    fun onlyWebLinksAreTaken() {
        val text = "javascript:alert(1) file:///sdcard/x.mp4 intent://x#Intent;end ftp://example.com/a data:text/html,x mailto:a@b.com"
        assertTrue(links(text).isEmpty())
    }

    @Test
    fun linksWithPasswordsAndLocalAddressesAreDropped() {
        val text = """
            https://user:pass@example.com/a
            https://localhost/a
            http://127.0.0.1:8080/a
            http://192.168.1.5/a
            http://10.0.0.2/a
            http://172.20.1.1/a
            http://169.254.1.1/a
            https://printer.local/a
            https://nodot/a
            https://example.com:99999999/a
            https://good.example.com/ok
        """.trimIndent()
        assertEquals(listOf("https://good.example.com/ok"), links(text))
        // A public address next to a private range is kept.
        assertEquals(listOf("http://172.32.1.1/a"), links("http://172.32.1.1/a"))
    }

    @Test
    fun trackingPartsAreRemoved() {
        assertEquals(
            listOf("https://www.instagram.com/reel/AbC/"),
            links("https://www.instagram.com/reel/AbC/?igsh=MXx&utm_source=ig_web_copy_link"),
        )
        assertEquals(
            listOf("https://www.youtube.com/watch?v=abc&t=5"),
            links("https://www.youtube.com/watch?v=abc&si=zzz&t=5#frag"),
        )
        assertEquals(listOf("https://fb.watch/x/"), links("https://fb.watch/x/?fbclid=abc"))
    }

    @Test
    fun theSameLinkIsKeptOnce() {
        val text = "https://www.example.com/v/1\nhttps://example.com/v/1/\nhttps://EXAMPLE.com/v/1?utm_source=x#t\nhttps://example.com/v/2"
        assertEquals(listOf("https://www.example.com/v/1", "https://example.com/v/2"), links(text))
    }

    @Test
    fun webPagesGiveTheirLinksWithEntitiesDecoded() {
        val html = """<html><body><a href="https://example.com/watch?v=1&amp;list=2">One</a>
            <a href='https://example.com/two'>Two</a><script>var u="https:\/\/example.com\/three";</script></body></html>"""
        assertEquals(
            listOf("https://example.com/watch?v=1&list=2", "https://example.com/two", "https://example.com/three"),
            links(html, html = true),
        )
    }

    @Test
    fun kindComesFromTheContentNotTheName() {
        assertEquals(Kind.TEXT, LinkExtractor.detectKind(bytes("https://example.com/a")))
        assertEquals(Kind.HTML, LinkExtractor.detectKind(bytes("<!DOCTYPE html><title>x</title>")))
        assertEquals(Kind.HTML, LinkExtractor.detectKind(bytes("hi <a href=\"https://example.com\">x</a>")))
        assertEquals(Kind.PDF, LinkExtractor.detectKind(bytes("%PDF-1.7\nhttps://example.com/hidden")))
        assertEquals(Kind.BINARY, LinkExtractor.detectKind(byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4)))
        assertEquals(Kind.BINARY, LinkExtractor.detectKind(byteArrayOf(1, 2, 0, 3, 4)))
        assertEquals(Kind.TOO_BIG, LinkExtractor.detectKind(ByteArray(LinkExtractor.MAX_FILE_BYTES + 1) { 'a'.code.toByte() }))
    }

    @Test
    fun unsupportedFilesGiveNoLinks() {
        assertTrue(LinkExtractor.extract(bytes("%PDF-1.4 https://example.com/a")).links.isEmpty())
        assertEquals(Kind.PDF, LinkExtractor.extract(bytes("%PDF-1.4 https://example.com/a")).kind)
    }

    @Test
    fun byteOrderMarksAndUtf16AreHandled() {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + bytes("https://example.com/a")
        assertEquals(listOf("https://example.com/a"), LinkExtractor.extract(bom).links)
        val utf16 = "https://example.com/b\nhttps://example.com/c".toByteArray(Charsets.UTF_16)
        val found = LinkExtractor.extract(utf16)
        assertEquals(Kind.TEXT, found.kind)
        assertEquals(listOf("https://example.com/b", "https://example.com/c"), found.links)
    }

    @Test
    fun combiningFilesRemovesRepeatsAcrossFilesAndCounts() {
        val a = LinkExtractor.extract(bytes("https://example.com/1\nhttps://example.com/2"))
        val b = LinkExtractor.extract(bytes("https://www.example.com/2/\nhttps://example.com/3"))
        val pdf = LinkExtractor.extract(bytes("%PDF-1.4"))
        val c = LinkExtractor.combine(listOf(a, b, pdf))
        assertEquals(listOf("https://example.com/1", "https://example.com/2", "https://example.com/3"), c.links)
        assertEquals(1, c.duplicatesRemoved)
        assertEquals(2, c.filesRead)
        assertEquals(1, c.filesSkipped)
        assertFalse(c.truncated)
    }

    @Test
    fun hugeListsAreCapped() {
        val text = (1..LinkExtractor.MAX_LINKS + 50).joinToString("\n") { "https://example.com/v/$it" }
        val c = LinkExtractor.combine(listOf(LinkExtractor.extract(bytes(text))))
        assertEquals(LinkExtractor.MAX_LINKS, c.links.size)
        assertTrue(c.truncated)
    }

    @Test
    fun veryLongOrBrokenLinksAreIgnored() {
        assertTrue(links("https://example.com/" + "a".repeat(2100)).isEmpty())
        assertTrue(links("https://").isEmpty())
        assertTrue(links("https:///path").isEmpty())
        assertTrue(links("").isEmpty())
    }

    @Test
    fun readingStopsAtTheLimit() {
        val data = ByteArray(100_000) { (it % 251).toByte() }
        assertEquals(10, data.inputStream().readAtMost(10).size)
        assertEquals(100_000, data.inputStream().readAtMost(1_000_000).size)
        assertEquals(0, ByteArray(0).inputStream().readAtMost(10).size)
        assertEquals(0, data.inputStream().readAtMost(0).size)
        assertTrue(data.copyOf(50).contentEquals(data.inputStream().readAtMost(50)))
    }
}
