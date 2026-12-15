package com.unifetch.app.util

/**
 * Finds the web links in files the person picks (a note, a text file, a saved web page...). Pure
 * logic with no Android code, so it is unit-tested.
 *
 * Rules (spec v7 / section 4b):
 * - The kind of file is decided by what is **inside** it, not by its name.
 * - Only http and https links are taken. Links with a user name or password in them, and links to
 *   this phone or the home network, are dropped.
 * - Tracking parts (utm_*, igsh, fbclid...) are removed, and the same link found twice, in one
 *   file or across files, is kept once.
 * - PDF and other non-text files aren't read yet; they are counted so the person is told.
 */
object LinkExtractor {
    const val MAX_FILE_BYTES = 5 * 1024 * 1024
    const val MAX_LINKS = 2000

    /** Above this many links the person gets a "that's a lot" note. */
    const val WARN_ABOVE = 50

    private const val MAX_URL_LENGTH = 2000

    enum class Kind {
        TEXT,
        HTML,
        PDF,
        BINARY,
        TOO_BIG,
        UNREADABLE,
    }

    data class Found(val links: List<String>, val kind: Kind)

    data class Combined(
        val links: List<String>,
        /** Files that held readable text. */
        val filesRead: Int,
        /** Files that couldn't be used (PDF, other non-text, too big, unreadable). */
        val filesSkipped: Int,
        val duplicatesRemoved: Int,
        /** True if there were more than [MAX_LINKS] and the rest were left out. */
        val truncated: Boolean,
    )

    private val urlRegex = Regex("""https?://[^\s<>"'\\^`{|}\[\]]+""", RegexOption.IGNORE_CASE)
    private val hostRegex = Regex("""^[a-z0-9]([a-z0-9.\-]*[a-z0-9])?$""")
    private val trailing = charArrayOf('.', ',', ';', ':', '!', '?', '*', '\'', '"', '>')

    private val trackingParams =
        setOf(
            "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content", "utm_id",
            "igsh", "igshid", "fbclid", "gclid", "mc_cid", "mc_eid", "si",
        )

    /** What kind of file [bytes] is, from its content. */
    fun detectKind(bytes: ByteArray): Kind {
        if (bytes.size > MAX_FILE_BYTES) return Kind.TOO_BIG
        if (startsWith(bytes, "%PDF")) return Kind.PDF
        // Zip-based files (docx, odt, epub) and other containers.
        if (startsWith(bytes, "PK")) return Kind.BINARY
        val utf16 = hasUtf16Bom(bytes)
        if (!utf16 && bytes.take(4096).any { it == 0.toByte() }) return Kind.BINARY
        val text = decode(bytes)
        val head = text.take(4096).lowercase()
        return if ("<html" in head || "<!doctype html" in head || "<a " in head || "<body" in head)
            Kind.HTML
        else Kind.TEXT
    }

    private fun startsWith(bytes: ByteArray, prefix: String): Boolean =
        bytes.size >= prefix.length && prefix.indices.all { bytes[it] == prefix[it].code.toByte() }

    private fun hasUtf16Bom(b: ByteArray): Boolean =
        b.size >= 2 &&
            ((b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte()) ||
                (b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte()))

    /** The text in [bytes] (UTF-8, or UTF-16 if the file says so). */
    fun decode(bytes: ByteArray): String =
        when {
            hasUtf16Bom(bytes) -> String(bytes, Charsets.UTF_16)
            bytes.size >= 3 &&
                bytes[0] == 0xEF.toByte() &&
                bytes[1] == 0xBB.toByte() &&
                bytes[2] == 0xBF.toByte() -> String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
            else -> String(bytes, Charsets.UTF_8)
        }

    /** Reads one file's bytes. */
    fun extract(bytes: ByteArray): Found {
        val kind = detectKind(bytes)
        return when (kind) {
            Kind.TEXT,
            Kind.HTML -> Found(fromText(decode(bytes), html = kind == Kind.HTML), kind)
            else -> Found(emptyList(), kind)
        }
    }

    /** Every link in [text], in order, cleaned. Duplicates within the text are removed. */
    fun fromText(text: String, html: Boolean = false): List<String> {
        var t = text.replace("\\/", "/")
        if (html) t = unescapeHtml(t)
        val seen = LinkedHashMap<String, String>()
        for (match in urlRegex.findAll(t)) {
            val cleaned = clean(trimEnd(match.value)) ?: continue
            seen.putIfAbsent(key(cleaned), cleaned)
        }
        return seen.values.toList()
    }

    private fun unescapeHtml(s: String): String =
        s.replace("&amp;", "&")
            .replace("&#38;", "&")
            .replace("&#x26;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&#x2F;", "/")
            .replace("&lt;", "<")
            .replace("&gt;", ">")

    /** Removes punctuation that belongs to the sentence, not the link, e.g. "(see https://x.com/a)." */
    private fun trimEnd(url: String): String {
        var u = url
        while (u.isNotEmpty()) {
            val last = u.last()
            val drop =
                when {
                    last in trailing -> true
                    last == ')' -> u.count { it == '(' } < u.count { it == ')' }
                    last == ']' || last == '}' -> true
                    else -> false
                }
            if (!drop) break
            u = u.dropLast(1)
        }
        return u
    }

    /** The link with tracking removed, or null if it shouldn't be used. */
    private fun clean(url: String): String? {
        if (url.length > MAX_URL_LENGTH) return null
        val schemeEnd = url.indexOf("://")
        if (schemeEnd < 0) return null
        val scheme = url.substring(0, schemeEnd).lowercase()
        val rest = url.substring(schemeEnd + 3)
        val authorityEnd = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }.let { if (it < 0) rest.length else it }
        val authority = rest.substring(0, authorityEnd)
        if ('@' in authority) return null
        val host = authority.substringBefore(':').lowercase()
        val port = authority.substringAfter(':', "")
        if (port.isNotEmpty() && (port.length > 5 || !port.all { it.isDigit() })) return null
        if (!hostRegex.matches(host) || '.' !in host || isLocalHost(host)) return null
        var tail = rest.substring(authorityEnd).substringBefore('#')
        val q = tail.indexOf('?')
        if (q >= 0) {
            val path = tail.substring(0, q)
            val kept =
                tail.substring(q + 1).split('&').filter {
                    it.isNotEmpty() && it.substringBefore('=').lowercase() !in trackingParams
                }
            tail = if (kept.isEmpty()) path else path + "?" + kept.joinToString("&")
        }
        return "$scheme://$host${if (port.isEmpty()) "" else ":$port"}$tail"
    }

    private fun isLocalHost(host: String): Boolean {
        if (host == "localhost" || host.endsWith(".local") || host.endsWith(".localhost") ||
            host.endsWith(".internal") || host.endsWith(".lan") || host.endsWith(".home.arpa")) return true
        val parts = host.split('.')
        if (parts.size == 4 && parts.all { p -> p.isNotEmpty() && p.all { it.isDigit() } }) {
            val n = parts.map { it.toIntOrNull() ?: return true }
            return n[0] == 10 || n[0] == 127 || n[0] == 0 ||
                (n[0] == 169 && n[1] == 254) ||
                (n[0] == 172 && n[1] in 16..31) ||
                (n[0] == 192 && n[1] == 168) ||
                (n[0] == 100 && n[1] in 64..127)
        }
        return false
    }

    /** What makes two links "the same video": same site (without www), path and remaining query. */
    fun key(url: String): String {
        val schemeEnd = url.indexOf("://")
        val rest = if (schemeEnd >= 0) url.substring(schemeEnd + 3) else url
        val noFragment = rest.substringBefore('#')
        val host = noFragment.takeWhile { it != '/' && it != '?' }.removePrefix("www.")
        val after = noFragment.substring(noFragment.takeWhile { it != '/' && it != '?' }.length)
        val path = after.substringBefore('?').trimEnd('/')
        val query = if ('?' in after) "?" + after.substringAfter('?') else ""
        return host.lowercase() + path + query
    }

    /** Joins the results of several files into one list, without repeats. */
    fun combine(files: List<Found>): Combined {
        val seen = LinkedHashMap<String, String>()
        var total = 0
        for (file in files) for (link in file.links) {
            total++
            seen.putIfAbsent(key(link), link)
        }
        val all = seen.values.toList()
        val truncated = all.size > MAX_LINKS
        return Combined(
            links = if (truncated) all.take(MAX_LINKS) else all,
            filesRead = files.count { it.kind == Kind.TEXT || it.kind == Kind.HTML },
            filesSkipped = files.count { it.kind != Kind.TEXT && it.kind != Kind.HTML },
            duplicatesRemoved = total - all.size,
            truncated = truncated,
        )
    }
}

/**
 * Reads at most [max] bytes. Works on every Android version (InputStream.readNBytes needs Android
 * 13+). Reading stops at [max], so a huge file is never loaded whole.
 */
fun java.io.InputStream.readAtMost(max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    var left = max
    while (left > 0) {
        val n = read(buffer, 0, minOf(buffer.size, left))
        if (n < 0) break
        out.write(buffer, 0, n)
        left -= n
    }
    return out.toByteArray()
}
