package com.unifetch.app

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards for the privacy rules in the spec (sections 7 and v7 A/C/F). They read the project's own
 * files, so a change that breaks a rule fails the build before it can be released.
 */
class PrivacyGuardTest {

    // Unit tests run from the app module folder.
    private val appDir = File(".").absoluteFile.let { if (File(it, "src").exists()) it else File(it, "app") }

    private fun manifest(): String = File(appDir, "src/main/AndroidManifest.xml").readText()

    private fun kotlinSources(): List<File> =
        File(appDir, "src/main/java").walkTopDown().filter { it.extension == "kt" }.toList()

    @Test
    fun manifestRequestsOnlyTheKnownPermissions() {
        val declared =
            Regex("""<uses-permission[^>]*?android:name="([^"]+)"""")
                .findAll(manifest())
                .map { it.groupValues[1] }
                .toSet()
        val allowed =
            setOf(
                "android.permission.ACCESS_NETWORK_STATE",
                "android.permission.WRITE_EXTERNAL_STORAGE",
                "android.permission.INTERNET",
                "android.permission.FOREGROUND_SERVICE",
                "android.permission.POST_NOTIFICATIONS",
                "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
                "android.permission.REQUEST_INSTALL_PACKAGES",
                "android.permission.MANAGE_EXTERNAL_STORAGE",
                "android.permission.FOREGROUND_SERVICE_SPECIAL_USE",
            )
        assertEquals("New permissions need a spec change first", allowed, declared)
    }

    @Test
    fun appNeverAsksToBeTheDefaultBrowser() {
        val text = manifest()
        assertFalse(text.contains("APP_BROWSER"))
        assertFalse(text.contains("ROLE_BROWSER"))
    }

    @Test
    fun previewScreenIsNotExported() {
        val block = manifest().substringAfter("android:name=\".PreviewActivity\"").substringBefore("/>")
        assertTrue(block.contains("android:exported=\"false\""))
    }

    @Test
    fun previewNeverWritesVideoToDisk() {
        val offenders =
            kotlinSources().filter { f ->
                val t = f.readText()
                "SimpleCache" in t || "CacheDataSource" in t
            }
        assertTrue("Previews must not use a cache: $offenders", offenders.isEmpty())
    }

    @Test
    fun noAnalyticsOrTrackingLibraries() {
        val files =
            listOf(
                File(appDir, "build.gradle.kts"),
                File(appDir, "../gradle/libs.versions.toml"),
                File(appDir, "../build.gradle.kts"),
            )
        val banned = listOf("firebase", "crashlytics", "sentry", "play-services", "appcenter", "analytics", "mixpanel", "amplitude")
        for (f in files.filter { it.exists() }) {
            val text = f.readText().lowercase()
            for (word in banned) assertFalse("${f.name} mentions $word", word in text)
        }
    }

    @Test
    fun noCodeUsesAPIsThatCrashOnOlderAndroid() {
        // InputStream.readNBytes needs Android 13; the app supports Android 7 and up.
        val offenders = kotlinSources().filter { "readNBytes" in it.readText() && it.name != "LinkExtractor.kt" }
        assertTrue("Use readAtMost instead of readNBytes: $offenders", offenders.isEmpty())
        assertFalse("readNBytes is only allowed in a comment", Regex("""[.]readNBytes\(""").containsMatchIn(File(appDir, "src/main/java/com/unifetch/app/util/LinkExtractor.kt").readText()))
    }

    @Test
    fun theSeveralLinksScreenUsesTheTypeThePersonPicked() {
        val src = File(appDir, "src/main/java/com/unifetch/app/ui/page/downloadv2/configure/DownloadDialogV2.kt").readText()
        assertFalse(
            "ConfigurePagePlaylistVariant must pass selectedType, not the type it opened with",
            src.contains("onDownload(initialDownloadType)"),
        )
    }

    // The repository root (appDir can end in "/." so it is made canonical first).
    private val repoRoot: File
        get() = appDir.canonicalFile.parentFile

    private fun workflows(): List<File> {
        val files =
            File(repoRoot, ".github/workflows").listFiles { f -> f.extension == "yml" }.orEmpty().toList()
        // A test that finds nothing would pass without checking anything.
        assertTrue("No workflow files found under $repoRoot", files.size >= 5)
        return files
    }

    @Test
    fun theRetiredSigningKeyIsNeverReadByTheBuilds() {
        // The key exposed on 1 Nov 2026 was deleted. No workflow or script may read it again.
        val scripts = File(repoRoot, ".github/scripts").listFiles().orEmpty().toList()
        assertTrue("No scripts found under $repoRoot", scripts.isNotEmpty())
        val files = workflows() + scripts
        val offenders =
            files.filter { f ->
                val t = f.readText()
                Regex("""secrets\.UNIFETCH_(KEYSTORE|KEY_)""").containsMatchIn(t) ||
                    "ROTATE_FROM_OLD_KEY" in t
            }
        assertTrue("Old signing key still referenced: ${offenders.map { it.name }}", offenders.isEmpty())
    }

    @Test
    fun workflowsThatGetSigningSecretsPinEveryActionToACommit() {
        val pinned = Regex("""uses:\s+\S+@[0-9a-f]{40}\b""")
        // A workflow in this repository (uses: ./.github/…) always runs from the same commit as its
        // caller, so there is nothing to pin; the called files are checked here too.
        val local = Regex("""uses:\s+\./\.github/workflows/[\w-]+\.yml\s*$""")
        val checked =
            setOf("release.yml", "smoke-test.yml", "tag-on-main.yml", "win-release.yml", "win-build.yml", "security-checks.yml")
        val problems =
            workflows()
                .filter { it.name in checked }
                .flatMap { f ->
                    f.readLines()
                        .filter { it.trim().removePrefix("- ").trim().startsWith("uses:") }
                        .filterNot { pinned.containsMatchIn(it) || local.containsMatchIn(it) }
                        .map { "${f.name}: ${it.trim()}" }
                }
        assertTrue("Pin these actions to a full commit id: $problems", problems.isEmpty())
    }

    @Test
    fun signingDetailsAreBlankedBeforeLaterStepsRun() {
        for (name in listOf("release.yml")) {
            val t = File(repoRoot, ".github/workflows/$name").readText()
            val step = t.substringAfter("name: Remove signing key")
            assertTrue("$name must blank the password variables", "UNIFETCH_KEYSTORE_PASSWORD=" in step)
        }
    }

    @Test
    fun theDailySmokeTestHasNoAccessToSecrets() {
        val t = File(repoRoot, ".github/workflows/smoke-test.yml").readText()
        assertFalse("secrets." in t)
        assertFalse(Regex("""(?m)^\s*environment:""").containsMatchIn(t))
    }

    @Test
    fun noWorkflowRunsPullRequestCodeWithSecrets() {
        for (f in workflows()) {
            assertFalse("${f.name} uses pull_request_target", "pull_request_target" in f.readText())
            assertFalse("${f.name} uses secrets: inherit", Regex("""secrets:\s*inherit""").containsMatchIn(f.readText()))
        }
    }
}
