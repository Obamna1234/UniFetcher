package com.unifetch.app.util

import java.io.File

/**
 * Downloaded files are data: a finished download is kept only if its first bytes look like the kind of file its
 * name says it is (pure logic, unit-tested).
 */
object MediaCheck {
    private val media =
        setOf(
            "mp3", "m4a", "m4b", "aac", "ogg", "oga", "opus", "wav", "flac", "aif", "aiff", "wma", "mka",
            "weba", "ac3", "eac3", "mp4", "m4v", "mov", "webm", "mkv", "avi", "flv", "ts", "m2ts", "3gp",
            "mpg", "mpeg", "ogv", "wmv", "f4v", "f4a", "f4b", "3g2", "mts", "mp2", "spx", "caf", "asf", "amr",
            "mk3d", "unknown_video", // yt-dlp's name for a direct link of undetermined type
        )
    private val images = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "avif", "heic")

    /** Plain-text side files yt-dlp writes next to a video. */
    private val text = setOf("srt", "vtt", "ass", "ssa", "lrc", "txt", "description", "json", "m3u", "ttml", "srv1", "srv2", "srv3", "json3")

    fun isExpected(file: File): Boolean {
        val extension = file.extension.lowercase()
        if (extension in text) return true
        val head = ByteArray(16)
        var length = 0
        file.inputStream().use { input ->
            while (length < head.size) {
                val read = input.read(head, length, head.size - length)
                if (read == -1) break
                length += read
            }
        }
        val bytes = head.copyOf(length)
        return when (extension) {
            in media -> isMedia(bytes) || (extension == "mp3" && bytes.size == 16 && bytes.all { it.toInt() == 0 })
            in images -> isImage(bytes)
            else -> false
        }
    }

    private fun ByteArray.has(at: Int, vararg expected: Int): Boolean =
        size >= at + expected.size && expected.indices.all { (this[at + it].toInt() and 0xFF) == expected[it] }

    private fun ByteArray.has(at: Int, expected: String): Boolean =
        has(at, *IntArray(expected.length) { expected[it].code })

    fun isImage(b: ByteArray): Boolean =
        b.has(0, 0xFF, 0xD8, 0xFF) || b.has(0, 0x89, 0x50, 0x4E, 0x47) || b.has(0, "GIF8") ||
            (b.has(0, "RIFF") && b.has(8, "WEBP")) || b.has(0, "BM") ||
            (b.has(4, "ftyp") && listOf("avif", "avis", "heic", "heix", "mif1", "msf1").any { b.has(8, it) })

    /** Any known audio or video container (sites often use a neighbouring extension). */
    fun isMedia(b: ByteArray): Boolean {
        if (b.size < 4) return false
        if (listOf("ftyp", "moov", "mdat", "free", "wide", "skip", "styp").any { b.has(4, it) }) return true
        if (b.has(0, "RIFF") && (b.has(8, "WAVE") || b.has(8, "AVI "))) return true
        return listOf("ID3", "OggS", "fLaC", "FLV", "FORM", "caff", "ADIF", "#!AMR").any { b.has(0, it) } ||
            b.has(0, 0x1A, 0x45, 0xDF, 0xA3) || // WebM / Matroska
            b.has(0, 0x30, 0x26, 0xB2, 0x75) || // WMA / WMV
            b.has(0, 0x00, 0x00, 0x01, 0xBA) || b.has(0, 0x00, 0x00, 0x01, 0xB3) || // MPEG
            b.has(0, 0x0B, 0x77) || // AC-3
            (b.has(0, 0xFF) && (b[1].toInt() and 0xE0) == 0xE0) || // MP3 / AAC frame
            (b.has(0, 0x47) && (b[3].toInt() and 0x30) != 0) || // MPEG transport stream
            b.has(4, 0x47) // transport stream with timestamps (.m2ts, .mts)
    }

    /** Deletes the finished files that aren't what they claim to be; returns how many. */
    fun removeUnexpected(paths: List<String>): Int {
        var removed = 0
        for (path in paths.distinct()) {
            val file = File(path)
            if (!file.isFile) continue
            // A file that can't be read is left alone rather than deleted.
            val expected = runCatching { isExpected(file) }.getOrDefault(true)
            if (!expected && file.delete()) removed++
        }
        return removed
    }
}
