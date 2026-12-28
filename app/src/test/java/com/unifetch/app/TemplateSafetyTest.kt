package com.unifetch.app

import com.unifetch.app.util.TemplateSafety
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TemplateSafetyTest {
    @Test
    fun normalTemplatesAreFine() {
        assertTrue(TemplateSafety.riskyOptions("-f bv*+ba/b --embed-thumbnail -o \"%(title)s.%(ext)s\"").isEmpty())
        assertTrue(TemplateSafety.riskyOptions("--no-exec --extract-audio --audio-format mp3").isEmpty())
    }

    @Test
    fun findsOptionsThatRunPrograms() {
        assertEquals(listOf("--exec"), TemplateSafety.riskyOptions("-f best --exec \"rm -rf {}\""))
        assertEquals(
            listOf("--exec-before-download"),
            TemplateSafety.riskyOptions("--exec-before-download=sh"),
        )
        assertEquals(listOf("--downloader"), TemplateSafety.riskyOptions("--downloader aria2c"))
        assertEquals(
            listOf("--external-downloader-args"),
            TemplateSafety.riskyOptions("--External-Downloader-Args 'x'"),
        )
    }

    @Test
    fun findsShortenedOptionNames() {
        assertEquals(listOf("--exec-before-download"), TemplateSafety.riskyOptions("--exec-bef x"))
    }

    @Test
    fun findsNetrcCmdAndAlias() {
        assertEquals(listOf("--netrc-cmd"), TemplateSafety.riskyOptions("--netrc-cmd \"sh -c id\""))
        assertEquals(listOf("--netrc-cmd"), TemplateSafety.riskyOptions("--netrc-c=id"))
        assertEquals(listOf("--alias"), TemplateSafety.riskyOptions("--alias boo,-Z \"--exec id\" -Z"))
        assertEquals(listOf("--js-runtimes"), TemplateSafety.riskyOptions("--js node:/sdcard/x"))
        assertEquals(listOf("--update-to"), TemplateSafety.riskyOptions("--update-to someone/fork@latest"))
    }

    @Test
    fun findsQuotedOrEscapedOptionNames() {
        val exec = listOf("--exec")
        assertEquals(exec, TemplateSafety.riskyOptions("--ex\"ec\" id"))
        assertEquals(exec, TemplateSafety.riskyOptions("--ex''ec id"))
        assertEquals(exec, TemplateSafety.riskyOptions("\"--\"exec id"))
        assertEquals(exec, TemplateSafety.riskyOptions("--e\\xec id"))
        assertEquals(exec, TemplateSafety.riskyOptions("\uFEFF--exec id"))
    }

    @Test
    fun followsYtdlpCommentsAndQuotes() {
        assertTrue(TemplateSafety.riskyOptions("-f best # --exec is not used").isEmpty())
        // The # is inside quotes, so it doesn't start a comment and --exec still counts
        assertEquals(listOf("--exec"), TemplateSafety.riskyOptions("-o '# x' --exec id"))
        assertEquals(listOf("--exec"), TemplateSafety.riskyOptions("# note\n--exec id"))
    }

    @Test
    fun harmlessLookAlikesAreFine() {
        assertTrue(TemplateSafety.riskyOptions("--netrc --update --no-update").isEmpty())
        assertTrue(TemplateSafety.riskyOptions("# coding: utf-8\n-f best").isEmpty())
    }

    @Test
    fun flagsOtherTextEncodings() {
        assertEquals(
            listOf("# coding: utf-7"),
            TemplateSafety.riskyOptions("# coding: utf-7\n+AC0ALQ-exec id"),
        )
    }
}
