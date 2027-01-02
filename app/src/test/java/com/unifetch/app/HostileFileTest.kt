package com.unifetch.app

import com.unifetch.app.util.MediaCheck
import com.unifetch.app.util.StreamPicker
import com.unifetch.app.util.UpdateRules
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Harmless local stand-ins for bad files and addresses. These must keep failing safely. */
class HostileFileTest {
    private val fakeProgram = byteArrayOf(0x4D, 0x5A, 0x90.toByte(), 0, 3, 0, 0, 0, 4, 0, 0, 0, 0, 0, 0, 0)
    private val zip = byteArrayOf(0x50, 0x4B, 3, 4, 20, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)

    private fun file(name: String, content: ByteArray): File {
        val folder = java.nio.file.Files.createTempDirectory("unifetcher-test").toFile()
        folder.deleteOnExit()
        return File(folder, name).apply {
            writeBytes(content)
            deleteOnExit()
        }
    }

    @Test
    fun aProgramOrZipIsRemovedWhateverItIsCalled() {
        val files =
            listOf(file("song.mp3", fakeProgram), file("video.mp4", zip), file("setup.apk", zip), file("a.exe", fakeProgram))
        assertEquals(files.size, MediaCheck.removeUnexpected(files.map { it.absolutePath }))
        assertTrue(files.none { it.exists() })
    }

    @Test
    fun aRealVideoIsKept() {
        val mp4 = file("video.mp4", byteArrayOf(0, 0, 0, 24) + "ftypisom".toByteArray() + ByteArray(4))
        assertEquals(0, MediaCheck.removeUnexpected(listOf(mp4.absolutePath)))
        assertTrue(mp4.exists())
    }

    @Test
    fun lessCommonRealFilesAreKept() {
        val files =
            listOf(
                file("picture.avif", byteArrayOf(0, 0, 0, 32) + "ftypavif".toByteArray() + ByteArray(4)),
                file("picture.bmp", "BM012345678901234".toByteArray()),
                file("padded.mp3", ByteArray(32)),
                file("sound.amr", "#!AMR\n0123456789".toByteArray()),
            )
        assertEquals(0, MediaCheck.removeUnexpected(files.map { it.absolutePath }))
    }

    @Test
    fun updatesOnlyComeFromThisProjectsReleases() {
        val good = UpdateRules.DOWNLOAD_PREFIX + "v1.2.3/UniFetcher-1.2.3-universal.apk"
        assertTrue(UpdateRules.isAllowedApkUrl(good))
        assertFalse(UpdateRules.isAllowedApkUrl(good.replace("https", "http")))
        assertFalse(UpdateRules.isAllowedApkUrl(good.replace("Obamna1234", "someone")))
        assertFalse(UpdateRules.isAllowedApkUrl(good + ".exe"))
        assertFalse(UpdateRules.isAllowedApkUrl(UpdateRules.DOWNLOAD_PREFIX + "../../x.apk"))
    }

    @Test
    fun aRedirectElsewhereIsRefused() {
        assertTrue(UpdateRules.isAllowedFinalUrl("https://release-assets.githubusercontent.com/a?x=1"))
        assertFalse(UpdateRules.isAllowedFinalUrl("https://127.0.0.1/a.apk"))
        assertFalse(UpdateRules.isAllowedFinalUrl("http://github.com/a.apk"))
        assertFalse(UpdateRules.isAllowedFinalUrl("https://github.com@evil.example/a.apk"))
        assertFalse(UpdateRules.isAllowedFinalUrl("file:///sdcard/a.apk"))
    }

    @Test
    fun anEndlessStreamIsStopped() {
        val endless =
            object : InputStream() {
                override fun read(): Int = 0

                override fun read(b: ByteArray, off: Int, len: Int): Int = len
            }
        assertThrows(IOException::class.java) {
            UpdateRules.copyCapped(endless, ByteArrayOutputStream(), 100_000)
        }
    }

    @Test
    fun namesThatLeadHomeAreIgnored() {
        val home = { _: String -> listOf(InetAddress.getByAddress(byteArrayOf(192.toByte(), 168.toByte(), 1, 1))) }
        val away = { _: String -> listOf(InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34))) }
        assertTrue(StreamPicker.resolvesToLocal("https://video.example/a.m3u8", home))
        assertFalse(StreamPicker.resolvesToLocal("https://video.example/a.m3u8", away))
        assertTrue(StreamPicker.resolvesToLocal("https://127.0.0.1/a.m3u8", away))
    }

    @Test
    fun theChecksumListIsReadStrictly() {
        val hash = "a".repeat(64)
        assertEquals(hash, UpdateRules.sha256For("$hash  app.apk\n", "app.apk"))
        assertEquals(null, UpdateRules.sha256For("short  app.apk", "app.apk"))
        assertEquals(null, UpdateRules.sha256For("$hash  other.apk", "app.apk"))
    }
}
