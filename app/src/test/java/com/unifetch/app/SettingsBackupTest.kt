package com.unifetch.app

import com.unifetch.app.util.SettingsBackup
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsBackupTest {
    private val appDir = File(".").absoluteFile.let { if (File(it, "src").exists()) it else File(it, "app") }
    private val prefSource = File(appDir, "src/main/java/com/unifetch/app/util/PreferenceUtil.kt").readText()

    /** Every setting name declared in PreferenceUtil.kt. */
    private val declared: Set<String> =
        Regex("""(?:private )?const val ([A-Z_0-9]+) = "([^"]+)"""")
            .findAll(prefSource)
            // TAG is just the label used in the phone's log, not a stored setting.
            .filter { it.groupValues[1] != "TAG" }
            .map { it.groupValues[2] }
            .toSet()

    @Test
    fun everyStoredSettingIsClassifiedAsExportedOrNever() {
        val unclassified = declared - SettingsBackup.keys.keys - SettingsBackup.excluded
        assertTrue("Decide for each new setting if it may be exported: $unclassified", unclassified.isEmpty())
    }

    @Test
    fun noSettingIsInBothLists() {
        assertEquals(emptySet<String>(), SettingsBackup.keys.keys.intersect(SettingsBackup.excluded))
    }

    @Test
    fun listedSettingsReallyExist() {
        val missing = (SettingsBackup.keys.keys + SettingsBackup.excluded) - declared
        // template_shortcuts etc. are declared; anything else listed must be too, so renames are caught.
        assertTrue("Not found in PreferenceUtil: $missing", missing.isEmpty())
    }

    @Test
    fun anythingSensitiveIsNeverExportable() {
        // Whole words only: "sponsorblock" is fine, "app_lock_hash" is not.
        val bad = setOf("cookie", "cookies", "session", "sessions", "lock", "hash", "salt", "password", "token", "proxy", "uri", "dir", "directory", "template", "task", "link", "links", "private", "temp")
        // Just on/off switches or choices that hold no secret and no path.
        val fine = setOf("auto_sessions", "download_type_init", "subdirectory_playlist_title", "sub-directory")
        for (key in SettingsBackup.keys.keys - fine) {
            val words = key.lowercase().split('_', '-', '.').toSet()
            val hit = words.intersect(bad)
            assertTrue("$key looks sensitive: $hit", hit.isEmpty())
        }
    }

    @Test
    fun appLockAndCookiesNeverReachTheFile() {
        val everything: Map<String, Any> =
            mapOf(
                "app_lock_hash" to "abc",
                "app_lock_salt" to "def",
                "cookies" to true,
                "session_sites" to "instagram.com",
                "proxy_url" to "http://user:pass@host",
                "download_dir" to "/storage/emulated/0/Movies",
                "custom_output_template" to "../../x",
                "rate_limit" to true,
            )
        val json = SettingsBackup.toJson(everything)
        for (secret in listOf("app_lock", "cookies", "session_sites", "proxy", "download_dir", "output_template", "pass", "abc", "def", "Movies"))
            assertFalse("$secret leaked", secret in json)
        assertTrue("rate_limit" in json)
    }

    @Test
    fun roundTripKeepsValuesAndTypes() {
        val values: Map<String, Any> =
            mapOf(
                "secure_screen" to true,
                "concurrent_fragments" to 8,
                "storage_min_free" to 2_147_483_648L,
                "sub_lang" to "en.*,.*-orig",
                "max_rate" to "1000K",
                "theme_color" to -16711936,
            )
        val parsed = SettingsBackup.parse(SettingsBackup.toJson(values)).getOrThrow()
        assertEquals(values, parsed.values)
        assertEquals(0, parsed.skipped)
        assertTrue(parsed.values["storage_min_free"] is Long)
        assertTrue(parsed.values["concurrent_fragments"] is Int)
    }

    private fun file(settings: String, app: String = "UniFetcher", format: Int = 1) =
        """{"app":"$app","format":$format,"settings":{$settings}}"""

    @Test
    fun unknownAndSensitiveKeysInAFileAreIgnored() {
        val text = file("""
            "app_lock_hash":{"t":"s","v":"1234"},
            "cookies":{"t":"b","v":true},
            "totally_new":{"t":"b","v":true},
            "rate_limit":{"t":"b","v":true}
        """.trimIndent())
        val r = SettingsBackup.parse(text).getOrThrow()
        assertEquals(mapOf<String, Any>("rate_limit" to true), r.values)
        assertEquals(3, r.skipped)
    }

    @Test
    fun wrongTypesAndOutOfRangeValuesAreSkipped() {
        val text = file("""
            "secure_screen":{"t":"b","v":"true"},
            "concurrent_fragments":{"t":"i","v":9999},
            "audio_quality":{"t":"s","v":"5"},
            "max_rate":{"t":"s","v":"fast; rm -rf"},
            "sub_lang":{"t":"s","v":"line1\nline2"},
            "storage_min_free":{"t":"l","v":-5},
            "rate_limit":{"t":"b","v":true}
        """.trimIndent())
        val r = SettingsBackup.parse(text).getOrThrow()
        assertEquals(mapOf<String, Any>("rate_limit" to true), r.values)
        assertEquals(6, r.skipped)
    }

    @Test
    fun badFilesAreRefusedWithoutCrashing() {
        assertTrue(SettingsBackup.parse("").isFailure)
        assertTrue(SettingsBackup.parse("not json at all").isFailure)
        assertTrue(SettingsBackup.parse("[1,2,3]").isFailure)
        assertTrue(SettingsBackup.parse(file("", app = "SomethingElse")).isFailure)
        assertTrue(SettingsBackup.parse(file("", format = 2)).isFailure)
        assertTrue(SettingsBackup.parse("""{"app":"UniFetcher","format":1}""").isFailure)
        assertTrue(SettingsBackup.parse("x".repeat(SettingsBackup.MAX_FILE_BYTES + 1)).isFailure)
        assertTrue(SettingsBackup.parse(file("")).isSuccess)
    }

    @Test
    fun wrongTypeValuesPassedToExportAreDropped() {
        val json = SettingsBackup.toJson(mapOf("secure_screen" to "yes", "concurrent_fragments" to 99, "rate_limit" to true))
        val r = SettingsBackup.parse(json).getOrThrow()
        assertEquals(mapOf<String, Any>("rate_limit" to true), r.values)
        assertNull(r.values["secure_screen"])
    }
}
