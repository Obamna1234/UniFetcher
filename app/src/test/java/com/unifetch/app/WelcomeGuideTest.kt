package com.unifetch.app

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** The first-run guide must keep telling people the privacy basics (spec v7 section E). */
class WelcomeGuideTest {
    private val appDir = File(".").absoluteFile.let { if (File(it, "src").exists()) it else File(it, "app") }

    @Test
    fun guideShowsPreviewPublicOnlyAndPrivacyLines() {
        val dialog = File(appDir, "src/main/java/com/unifetch/app/ui/page/WelcomeDialog.kt").readText()
        val strings = File(appDir, "src/main/res/values/strings.xml").readText()
        for (key in listOf("welcome_preview", "welcome_public_only", "welcome_privacy")) {
            assertTrue("$key missing from the guide", "R.string.$key" in dialog)
            assertTrue("$key missing from strings", "name=\"$key\"" in strings)
        }
    }

    @Test
    fun privacyLineStaysHonest() {
        val strings = File(appDir, "src/main/res/values/strings.xml").readText()
        val line = strings.substringAfter("name=\"welcome_privacy\">").substringBefore("</string>")
        assertTrue("no tracking" in line)
        assertTrue("VPN" in line)
        assertTrue("anonymous" !in line.lowercase() && "invisible" !in line.lowercase())
    }
}
