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

    @Test
    fun findsOptionsThatWriteFiles() {
        assertEquals(
            listOf("--print-to-file"),
            TemplateSafety.riskyOptions("--print-to-file \"video:x = 1\" /data/x.py"),
        )
        assertEquals(listOf("--print-to-file"), TemplateSafety.riskyOptions("--print-to x y"))
        assertEquals(listOf("--js-runtimes"), TemplateSafety.riskyOptions("--j node"))
        assertEquals(listOf("--batch-file"), TemplateSafety.riskyOptions("-a /sdcard/list.txt"))
        assertEquals(listOf("-o /data/x.py"), TemplateSafety.riskyOptions("-o /data/x.py"))
        assertEquals(listOf("-o ../../x"), TemplateSafety.riskyOptions("--output=../../x"))
        assertEquals(listOf("-o ~/x"), TemplateSafety.riskyOptions("-qo~/x"))
        // An empty field makes this an absolute path
        assertEquals(
            listOf("-o %(zz|)s/data/x.py"),
            TemplateSafety.riskyOptions("-o \"%(zz|)s/data/x.py\""),
        )
        assertEquals(
            listOf("-o .%(zz|)s./x.py"),
            TemplateSafety.riskyOptions("-o .%(zz|)s./x.py"),
        )
        for (paths in listOf("-P HOME:/data/x", "-P home,temp:/data/x", "-P \" /data/x\"", "--pat=x")) {
            assertEquals(listOf("-P"), TemplateSafety.riskyOptions(paths))
        }
    }

    @Test
    fun ordinaryFileNamesAreFine() {
        assertTrue(TemplateSafety.riskyOptions("-o \"%(uploader)s - %(title)s.%(ext)s\"").isEmpty())
        assertTrue(TemplateSafety.riskyOptions("--print title -f best").isEmpty())
    }
}
