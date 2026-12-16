package com.unifetch.app.util

import android.content.Context
import android.util.Log
import com.unifetch.app.util.PreferenceUtil.getBoolean
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Text rules for the activity and crash log. Pure logic with no Android code, so it is unit-tested.
 *
 * Privacy: the log never holds full links, video titles, file names or cookies. A download is
 * recorded by its site name only (e.g. "instagram.com"), and error text has links cut down to the
 * site and anything that looks like a cookie or token removed.
 */
object ActivityLogFormat {
    const val MAX_LINES = 400
    const val MAX_LINE_LENGTH = 300
    const val MAX_CRASHES = 3
    const val MAX_CRASH_LENGTH = 12_000
    const val CRASH_SEPARATOR = "\n==========\n"

    private val link = Regex("""\b[a-zA-Z][a-zA-Z0-9+.-]{0,31}://[^\s'"<>)\]]+""")
    // A link written without "https://", such as "instagram.com/reel/AbC/": the part after the site goes.
    private val bareLink = Regex("""(?i)\b(?:[a-z0-9-]{1,63}\.){1,6}[a-z]{2,24}/[^\s'"<>)\]]*""")
    // A whole cookie header: "Cookie: a=1; b=2" has several values, all removed.
    private val cookieHeader = Regex("""(?i)\b(cookie|set-cookie)\b["']?\s*[:=]\s*(?:"[^"\n]*"|'[^'\n]*'|[^\n"']*)""")
    // name: value / name=value / "name":"value" / Authorization: Bearer abc
    private val secretPair =
        Regex(
            """(?i)\b(authorization|token|session(?:id)?|sid|csrf\w*|password|passwd|secret|key|signature|sig)\b["']?\s*[:=]\s*["']?(?:(?:bearer|basic)\s+)?[^\s;,&'"]+"""
        )
    // Long mixed letter-and-digit strings (tokens, ids). Plain long words such as error names stay.
    private val longToken =
        Regex("""\b(?=[A-Za-z0-9_\-]{0,200}\d)(?=[A-Za-z0-9_\-]{0,200}[A-Za-z])[A-Za-z0-9_\-]{32,}\b""")
    private val userPath =
        Regex("""/(?:storage/[^\s/:'"]+|sdcard|data/user/\d+|data/data)/[^\s:'"]*""")

    /** The site a link points to ("www." removed), or "unknown site". Never the rest of the link. */
    fun siteOf(url: String?): String {
        val text = url?.trim().orEmpty()
        val afterScheme = text.substringAfter("://", "")
        val authority = afterScheme.takeWhile { it != '/' && it != '?' && it != '#' }
        val host =
            authority.substringAfterLast('@').substringBefore(':').lowercase().removePrefix("www.")
        return if (host.isNotEmpty() && host.all { it.isLetterOrDigit() || it == '.' || it == '-' })
            host
        else "unknown site"
    }

    // yt-dlp errors name the video: "[Instagram] AbC123: message". The id is as good as the link.
    private val videoId = Regex("""(\[[A-Za-z][\w:.+-]{0,40}])\s+[^\s:]{1,200}:""")

    /** Removes links (keeping only the site), video ids, cookies, tokens and file paths. */
    /** Longest text cleaned in one go; anything longer is cut first, so a huge line can't make it slow. */
    private const val MAX_REDACT_INPUT = 30_000

    fun redact(text: String): String =
        text
            .take(MAX_REDACT_INPUT)
            .replace(link) { "[link to ${siteOf(it.value)}]" }
            .replace(bareLink) { "[link to ${siteOf("https://" + it.value)}]" }
            .replace(videoId) { "${it.groupValues[1]}:" }
            .replace(cookieHeader) { "${it.groupValues[1]}=[removed]" }
            .replace(secretPair) { "${it.groupValues[1]}=[removed]" }
            .replace(userPath, "[file path]")
            .replace(longToken, "[removed]")

    /** One log line: time, what happened, and a cleaned-up detail on a single line. */
    fun line(time: String, event: String, detail: String = ""): String {
        val clean = redact(detail).replace(Regex("""\s+"""), " ").trim()
        val text = if (clean.isEmpty()) "$time  $event" else "$time  $event · $clean"
        return if (text.length > MAX_LINE_LENGTH) text.take(MAX_LINE_LENGTH - 1) + "…" else text
    }

    /** Keeps only the newest [max] lines. */
    fun trim(lines: List<String>, max: Int = MAX_LINES): List<String> =
        if (lines.size <= max) lines else lines.takeLast(max)

    /** A crash report cleaned up and shortened for storing. */
    fun crashEntry(time: String, report: String): String {
        val clean = redact(report).trim()
        val body =
            if (clean.length > MAX_CRASH_LENGTH) clean.take(MAX_CRASH_LENGTH) + "\n… (shortened)"
            else clean
        return "Crash at $time\n$body"
    }

    /** Adds [entry] to the stored crash text, newest first, keeping only the last few. */
    fun addCrash(existing: String, entry: String): String =
        (listOf(entry) + existing.split(CRASH_SEPARATOR).filter { it.isNotBlank() })
            .take(MAX_CRASHES)
            .joinToString(CRASH_SEPARATOR)
}

/**
 * Activity and crash log (Settings → Troubleshooting → Activity and crash log), for copying into a
 * bug report.
 *
 * Kept only on this device in the app's private storage: never uploaded, never in the shared
 * Downloads folder. Nothing is recorded while Incognito is on or the log is switched off, and
 * Quick wipe and "Clear" delete it.
 */
object ActivityLog {
    private const val TAG = "ActivityLog"
    private val worker = Executors.newSingleThreadExecutor()
    private val lines = ArrayDeque<String>()
    @Volatile private var folder: File? = null
    private var linesInFile = 0

    private val activityFile
        get() = folder?.let { File(it, "activity.log") }

    private val crashFile
        get() = folder?.let { File(it, "crash.log") }

    private fun now(): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())

    private fun recording(): Boolean = ACTIVITY_LOG.getBoolean() && !PRIVATE_MODE.getBoolean()

    fun init(context: Context) {
        val dir = File(context.filesDir, "logs")
        folder = dir
        worker.execute {
            runCatching {
                    dir.mkdirs()
                    val saved =
                        activityFile?.takeIf { it.exists() }?.readLines().orEmpty().filter {
                            it.isNotBlank()
                        }
                    val kept = ActivityLogFormat.trim(saved)
                    synchronized(lines) {
                        // Anything logged before the file was read stays after the saved lines.
                        val early = lines.toList()
                        lines.clear()
                        lines.addAll(ActivityLogFormat.trim(kept + early))
                    }
                    if (kept.size != saved.size) rewrite()
                    else linesInFile = saved.size
                }
                .onFailure { Log.w(TAG, "init", it) }
        }
    }

    /** Records that something happened. [detail] is cleaned up; give a site name, not a link. */
    fun add(event: String, detail: String = "") {
        if (!runCatching { recording() }.getOrDefault(false)) return
        val line = ActivityLogFormat.line(now(), event, detail)
        synchronized(lines) {
            lines.addLast(line)
            while (lines.size > ActivityLogFormat.MAX_LINES) lines.removeFirst()
        }
        worker.execute {
            runCatching {
                    val file = activityFile ?: return@execute
                    file.parentFile?.mkdirs()
                    file.appendText(line + "\n")
                    linesInFile++
                    if (linesInFile > ActivityLogFormat.MAX_LINES * 2) rewrite()
                }
                .onFailure { Log.w(TAG, "add", it) }
        }
    }

    /** Records an event about a link, by its site name only. */
    fun addForLink(event: String, url: String?, detail: String = "") {
        val site = ActivityLogFormat.siteOf(url)
        add(event, if (detail.isBlank()) site else "$site · $detail")
    }

    private fun rewrite() {
        val snapshot = synchronized(lines) { lines.toList() }
        activityFile?.writeText(snapshot.joinToString("\n", postfix = if (snapshot.isEmpty()) "" else "\n"))
        linesInFile = snapshot.size
    }

    /**
     * Saves a crash report straight away (the app is about to close, so this can't wait for the
     * background worker).
     */
    fun saveCrash(report: String) {
        runCatching {
            // Same rule as the activity log: nothing is recorded in Incognito or when it is off.
            if (!recording()) return
            val file = crashFile ?: return
            file.parentFile?.mkdirs()
            val existing = if (file.exists()) file.readText() else ""
            file.writeText(
                ActivityLogFormat.addCrash(existing, ActivityLogFormat.crashEntry(now(), report))
            )
        }
    }

    fun activityText(): String = synchronized(lines) { lines.joinToString("\n") }

    fun crashText(): String =
        runCatching { crashFile?.takeIf { it.exists() }?.readText().orEmpty() }.getOrDefault("")

    /** Deletes the activity log and the saved crash reports. */
    fun clear() {
        synchronized(lines) { lines.clear() }
        runCatching { crashFile?.delete() }
        worker.execute {
            runCatching {
                activityFile?.delete()
                linesInFile = 0
            }
        }
    }
}
