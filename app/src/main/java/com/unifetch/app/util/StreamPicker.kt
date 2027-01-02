package com.unifetch.app.util

/**
 * Video finder: decides which of the requests a page's player made is the actual video stream.
 * Pure logic with no Android code, so it can be unit-tested (see [StreamFinder] for the browser part).
 */
object StreamPicker {

    enum class Kind {
        /** HLS playlist (.m3u8): what most players use. */
        HLS,
        /** DASH manifest (.mpd). */
        DASH,
        /** A plain video file (.mp4, .webm...). */
        FILE,
    }

    data class Candidate(val url: String, val kind: Kind)

    private val fileExts = listOf(".mp4", ".webm", ".m4v", ".mov", ".mkv")

    /** Pieces of a stream (not the stream itself) and things that aren't the video. */
    private val ignoredExts =
        listOf(".ts", ".m4s", ".aac", ".m4a", ".vtt", ".srt", ".jpg", ".jpeg", ".png", ".webp", ".gif")

    /** Hints that a video is a preview, advert or similar rather than the main video. */
    private val sideWords =
        listOf(
            "preview",
            "thumb",
            "sprite",
            "trailer",
            "teaser",
            "promo",
            "banner",
            "/ads/",
            "/ad/",
            "advert",
            "vast",
            "doubleclick",
            "googlesyndication",
            "init.mp4",
        )

    /** The kind of video request [url] is, or null if it isn't one. */
    fun classify(url: String): Kind? {
        val lower = url.trim().lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null
        if (isLocalAddress(lower)) return null
        val path = lower.substringBefore('#').substringBefore('?')
        val query = lower.substringBefore('#').substringAfter('?', "")
        return when {
            ignoredExts.any { path.endsWith(it) } -> null
            path.endsWith(".m3u8") || query.contains(".m3u8") -> Kind.HLS
            path.endsWith(".mpd") || query.contains(".mpd") -> Kind.DASH
            fileExts.any { path.endsWith(it) } -> Kind.FILE
            else -> null
        }
    }

    private val localSuffixes =
        listOf(
            ".localhost", ".local", ".internal", ".lan", ".home.arpa", ".localdomain", ".intranet",
            ".corp", ".home",
        )

    /**
     * True for links to this device or the home network: localhost, private and link-local
     * addresses (also written in odd ways such as `0x7f.1`, `017700000001`, `[::ffff:127.0.0.1]`),
     * the carrier-grade range 100.64/10, and names like `.local` or `.internal`. A web page could
     * ask for these, but they're never the video, so the finder and the preview never open them.
     */
    fun isLocalAddress(url: String): Boolean {
        val host =
            // OkHttp reads a backslash as a slash, so this does too ("https://127.0.0.1\@evil.com/").
            url.lowercase().replace('\\', '/').substringAfter("://").substringBefore('/').substringBefore('?')
                .substringBefore('#').substringAfterLast('@').let { h ->
                    if (h.startsWith("[")) h.substringBefore(']').removePrefix("[")
                    else h.substringBefore(':')
                }
                .trimEnd('.')
        if (host.isEmpty()) return true
        if (host == "localhost" || localSuffixes.any { host.endsWith(it) }) return true
        if (':' in host) {
            // A literal IPv6 address (never looked up: only digits, a-f, ':' and '.').
            if (!host.all { it in "0123456789abcdef:." }) return true
            return runCatching { isLocalAddress(java.net.InetAddress.getByName(host)) }.getOrDefault(true)
        }
        val lastLabel = host.substringAfterLast('.')
        val numeric = lastLabel.isNotEmpty() && (lastLabel.all { it.isDigit() } || lastLabel.startsWith("0x"))
        if (!numeric) return false
        // Looks like an IPv4 address in some notation: block it unless it is clearly a public one.
        val bytes = parseIpv4(host) ?: return true
        return isLocalBytes(bytes)
    }

    /**
     * True if the link's host name leads to this device or the home network. Looks the name up, so call it
     * from a background thread. A name that can't be looked up is left to fail on its own.
     */
    fun resolvesToLocal(
        url: String,
        lookup: (String) -> List<java.net.InetAddress> = {
            java.net.InetAddress.getAllByName(it).toList()
        },
    ): Boolean {
        if (isLocalAddress(url)) return true
        val host =
            runCatching { java.net.URI(url.substringBefore('?').substringBefore('#')).host }.getOrNull()
                ?: url.substringAfter("://").substringBefore('/').substringAfterLast('@').substringBefore(':')
        // Some VPN apps answer every name with a stand-in address in 198.18.0.0/15, so that range
        // doesn't count for a looked-up name (it still does when written in the link itself).
        return runCatching { lookup(host).any { isLocalAddress(it) && !isVpnStandIn(it.address) } }
            .getOrDefault(false)
    }

    /** True if this resolved address is on this device or a private/special-use network. */
    private fun isVpnStandIn(b: ByteArray): Boolean =
        b.size == 4 && (b[0].toInt() and 0xFF) == 198 && (b[1].toInt() and 0xFF) in 18..19

    fun isLocalAddress(address: java.net.InetAddress): Boolean =
        address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress ||
            isLocalBytes(address.address)

    /** Reads an IPv4 address the way old network tools do: 1 to 4 parts, decimal, octal or 0x hex. */
    private fun parseIpv4(host: String): ByteArray? {
        val parts = host.split('.')
        if (parts.size !in 1..4) return null
        val numbers =
            parts.map { part ->
                when {
                    part.isEmpty() -> return null
                    part.startsWith("0x") -> part.drop(2).toLongOrNull(16)
                    part.length > 1 && part.startsWith("0") -> part.drop(1).toLongOrNull(8)
                    else -> part.toLongOrNull()
                } ?: return null
            }
        // The last part fills all the remaining bytes.
        val lastBytes = 5 - parts.size
        val limit = 1L shl (8 * lastBytes)
        if (numbers.dropLast(1).any { it !in 0..255 } || numbers.last() !in 0 until limit) return null
        var value = 0L
        numbers.dropLast(1).forEach { value = (value shl 8) or it }
        value = (value shl (8 * lastBytes)) or numbers.last()
        return ByteArray(4) { ((value shr (8 * (3 - it))) and 0xFF).toByte() }
    }

    private fun isLocalBytes(b: ByteArray): Boolean {
        fun u(i: Int) = b[i].toInt() and 0xFF
        return when (b.size) {
            4 ->
                u(0) == 0 || u(0) == 10 || u(0) == 127 || u(0) >= 224 ||
                    (u(0) == 100 && u(1) in 64..127) ||
                    (u(0) == 169 && u(1) == 254) ||
                    (u(0) == 172 && u(1) in 16..31) ||
                    (u(0) == 192 && u(1) == 168) ||
                    (u(0) == 192 && u(1) == 0 && u(2) == 0) ||
                    (u(0) == 198 && u(1) in 18..19)
            16 -> {
                val firstTenZero = (0 until 10).all { u(it) == 0 }
                when {
                    // :: and ::1, and the IPv4-compatible / IPv4-mapped forms
                    (0 until 12).all { u(it) == 0 } && (u(12) or u(13) or u(14) or u(15)) <= 1 -> true
                    (0 until 12).all { u(it) == 0 } -> isLocalBytes(b.copyOfRange(12, 16))
                    firstTenZero && u(10) == 0xFF && u(11) == 0xFF -> isLocalBytes(b.copyOfRange(12, 16))
                    // 64:ff9b::/96 (NAT64) carries an IPv4 address
                    u(0) == 0x00 && u(1) == 0x64 && u(2) == 0xFF && u(3) == 0x9B &&
                        (4 until 12).all { u(it) == 0 } -> isLocalBytes(b.copyOfRange(12, 16))
                    (u(0) and 0xFE) == 0xFC -> true // fc00::/7 unique local
                    u(0) == 0xFE && (u(1) and 0xC0) != 0 -> true // fe80::/10 and fec0::/10
                    u(0) == 0xFF -> true // multicast
                    else -> false
                }
            }
            else -> true
        }
    }

    fun isSide(url: String): Boolean = url.lowercase().let { u -> sideWords.any { it in u } }

    /**
     * The most likely main video among [candidates], in the order the page asked for them, or
     * null. Prefers HLS, then DASH, then plain files; avoids previews and adverts; and among
     * equals takes the first one (a player loads its main playlist before the quality variants).
     */
    fun pick(candidates: List<Candidate>): Candidate? =
        candidates
            .distinctBy { it.url }
            .withIndex()
            .maxWithOrNull(
                compareBy(
                    { if (isSide(it.value.url)) 0 else 1 },
                    {
                        when (it.value.kind) {
                            Kind.HLS -> 3
                            Kind.DASH -> 2
                            Kind.FILE -> 1
                        }
                    },
                    { if ("master" in it.value.url.lowercase()) 1 else 0 },
                    { -it.index },
                )
            )
            ?.value

    /** Short, safe description for diagnostics: kind, host and file name, without the query. */
    fun describe(candidate: Candidate): String {
        val noQuery = candidate.url.substringBefore('?').substringBefore('#')
        val host = noQuery.substringAfter("://").substringBefore('/')
        val name = noQuery.substringAfterLast('/')
        return "${candidate.kind} stream ($host/…/$name)"
    }
}
