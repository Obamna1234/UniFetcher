package com.unifetch.app

import com.unifetch.app.util.TemplateSafety
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TemplateSafetyTest {
    private fun reported(template: String) = TemplateSafety.riskyOptions(template)

    @Test
    fun normalTemplatesAreFine() {
        for (template in
            listOf(
                "-f bv*+ba/b --embed-thumbnail -o \"%(title)s.%(ext)s\"",
                "--no-exec --extract-audio --audio-format mp3",
                "-x --audio-quality=0 --embed-metadata --no-mtime",
                "-S res:1080 --merge-output-format mp4 --write-subs --sub-langs all,-live_chat",
                "-o \"%(uploader)s - %(title)s.%(ext)s\" --print title --sponsorblock-remove all",
                "-qx -N4 https://example.org/video",
            )) {
            assertEquals(template, emptyList<String>(), reported(template))
        }
    }

    @Test
    fun findsOptionsThatRunProgramsOrWriteFiles() {
        for (option in
            listOf(
                "--exec", "--exec-before-download", "--netrc-cmd", "--alias", "--downloader",
                "--external-downloader-args", "--use-postprocessor", "--plugin-dirs",
                "--ffmpeg-location", "--js-runtimes", "--remote-components", "--update-to",
                "--config-locations", "--print-to-file", "--postprocessor-args", "--ppa",
                "--batch-file", "--cookies", "--cache-dir", "--paths", "--parse-metadata",
                "--replace-in-metadata", "--compat-options",
            )) {
            assertEquals(listOf(option), reported("-f best $option x"))
        }
    }

    @Test
    fun findsShortenedAndUnknownOptions() {
        assertEquals(listOf("--exec-bef"), reported("--exec-bef x"))
        assertEquals(listOf("--j"), reported("--j node"))
        assertEquals(listOf("--brand-new-option"), reported("--brand-new-option=1"))
        assertEquals(listOf("-P"), reported("-P HOME:/data/x"))
        assertEquals(listOf("-a"), reported("-qa /sdcard/list.txt"))
        assertEquals(listOf("-U"), reported("-U"))
    }

    @Test
    fun findsDestinationsOutsideTheFolder() {
        assertEquals(listOf("-o /data/x.py"), reported("-o /data/x.py"))
        assertEquals(listOf("-o ../../x"), reported("--output=../../x"))
        assertEquals(listOf("-o ~/x"), reported("-qo~/x"))
        // An empty field makes these leave the folder
        assertEquals(listOf("-o %(zz|)s/data/x.py"), reported("-o \"%(zz|)s/data/x.py\""))
        assertEquals(listOf("-o .%(zz|)s./x.py"), reported("-o .%(zz|)s./x.py"))
    }

    @Test
    fun findsQuotedOrEscapedOptionNames() {
        val exec = listOf("--exec")
        assertEquals(exec, reported("--ex\"ec\" id"))
        assertEquals(exec, reported("--ex''ec id"))
        assertEquals(exec, reported("\"--\"exec id"))
        assertEquals(exec, reported("--e\\xec id"))
        assertEquals(exec, reported("\uFEFF--exec id"))
    }

    @Test
    fun followsYtdlpCommentsAndQuotes() {
        assertTrue(reported("-f best # --exec is not used").isEmpty())
        // The # is inside quotes, so it doesn't start a comment and --exec still counts
        assertEquals(listOf("--exec"), reported("--print '# x' --exec id"))
        assertEquals(listOf("--exec"), reported("# note\n--exec id"))
    }

    @Test
    fun flagsOtherTextEncodings() {
        assertTrue(reported("# coding: utf-8\n-f best").isEmpty())
        assertEquals(listOf("# coding: utf-7"), reported("# coding: utf-7\n+AC0ALQ-exec id"))
    }
}
