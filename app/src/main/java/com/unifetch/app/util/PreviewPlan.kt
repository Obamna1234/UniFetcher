package com.unifetch.app.util

/**
 * Preview before download: decides which of the streams yt-dlp found to play. Pure logic with no
 * Android code, so it can be unit-tested (the player itself is in PreviewActivity).
 *
 * Only plain HTTPS files and HLS playlists are played. Formats that need yt-dlp to stitch many
 * small pieces together (DASH segments, storyboards, etc.) can't be streamed by the player, so
 * they're skipped; if nothing playable is left the person is told they can still download.
 */
object PreviewPlan {

    enum class Kind {
        /** One file played straight from the site (mp4, webm...). */
        PROGRESSIVE,
        /** An HLS playlist (.m3u8). */
        HLS,
    }

    /** One address to play, with the headers the site wants. */
    data class Stream(val url: String, val kind: Kind, val headers: Map<String, String>)

    /** What to play, and at which height (null when the site doesn't say). */
    sealed interface Plan {
        val height: Int?

        /** A file or playlist that holds the video (and usually the sound) itself. */
        data class Single(val stream: Stream, override val height: Int?) : Plan

        /** A video-only stream and an audio-only stream, played together. */
        data class Merged(val video: Stream, val audio: Stream, override val height: Int?) : Plan
    }

    /** Preview qualities offered to the person. */
    enum class Quality(val maxHeight: Int?) {
        LOW(360),
        MEDIUM(720),
        BEST(null),
    }

    private enum class Content {
        VIDEO_AUDIO,
        VIDEO_ONLY,
        AUDIO_ONLY,
    }

    private data class Candidate(val format: Format, val stream: Stream, val content: Content) {
        val height: Int? = format.height?.toInt()?.takeIf { it > 0 }
        val bitrate: Double = format.tbr ?: format.abr ?: format.vbr ?: 0.0
    }

    private data class Option(val plan: Plan) {
        val merged = plan is Plan.Merged
        val height = plan.height ?: 0
    }

    /** Headers that must not be passed to the player (it sets these itself, or they'd be unsafe). */
    private val skippedHeaders = setOf(
            "accept-encoding", "host", "content-length", "connection",
            // Sign-in details are never forwarded: with HLS the player may ask other hosts for the
            // playlist parts, and they must not receive the person's cookies.
            "cookie", "authorization", "proxy-authorization",
        )

    private val headerName = Regex("^[A-Za-z0-9-]+$")

    /** Keeps only well-formed headers, so a bad value can never break or smuggle a request. */
    fun cleanHeaders(headers: Map<String, String>?): Map<String, String> =
        headers
            .orEmpty()
            .filter { (name, value) ->
                headerName.matches(name) &&
                    name.lowercase() !in skippedHeaders &&
                    value.none { it == '\r' || it == '\n' || it == '\u0000' }
            }

    /** The way to play [format], or null if the player can't stream it. */
    private fun candidate(format: Format): Candidate? {
        val url = format.url?.trim().orEmpty()
        // HTTPS only: the app blocks plain http (see network_security_config.xml).
        if (!url.startsWith("https://", ignoreCase = true)) return null
        if (StreamPicker.isLocalAddress(url)) return null
        if (format.ext.equals("mhtml", ignoreCase = true)) return null
        if (format.formatNote.equals("storyboard", ignoreCase = true)) return null
        val kind =
            when (format.protocol?.lowercase()) {
                null,
                "https" -> Kind.PROGRESSIVE
                "m3u8",
                "m3u8_native" -> Kind.HLS
                else -> return null
            }
        val hasVideo = format.containsVideo()
        val hasAudio = format.containsAudio()
        val content =
            when {
                hasVideo && hasAudio -> Content.VIDEO_AUDIO
                hasVideo -> Content.VIDEO_ONLY
                hasAudio -> Content.AUDIO_ONLY
                // Some sites don't say what a plain file holds; treat a video file as video + audio.
                format.vcodec == null &&
                    format.acodec == null &&
                    format.ext?.lowercase() in setOf("mp4", "webm", "m4v", "mov") ->
                    Content.VIDEO_AUDIO
                else -> return null
            }
        return Candidate(format, Stream(url, kind, cleanHeaders(format.httpHeaders)), content)
    }

    private fun candidates(info: VideoInfo): List<Candidate> =
        info.formats.orEmpty().mapNotNull { candidate(it) }

    private fun options(info: VideoInfo): List<Option> {
        val all = candidates(info)
        val combined =
            all.filter { it.content == Content.VIDEO_AUDIO }
                .map { Option(Plan.Single(it.stream, it.height)) }
        val bestAudio = all.filter { it.content == Content.AUDIO_ONLY }.maxByOrNull { it.bitrate }
        val videoOnly = all.filter { it.content == Content.VIDEO_ONLY }
        val merged =
            if (bestAudio == null) emptyList()
            else
                videoOnly
                    // HLS can't be merged with a separate file, so only same-kind pairs.
                    .filter { it.stream.kind == bestAudio.stream.kind }
                    .map { Option(Plan.Merged(it.stream, bestAudio.stream, it.height)) }
        val noSound = combined.isEmpty() && merged.isEmpty()
        // Video with no sound is better than nothing; with no video at all, play the audio.
        val silent =
            if (noSound) videoOnly.map { Option(Plan.Single(it.stream, it.height)) }
            else emptyList()
        val audioOnly =
            if (noSound && silent.isEmpty())
                all.filter { it.content == Content.AUDIO_ONLY }
                    .map { Option(Plan.Single(it.stream, null)) }
            else emptyList()
        return combined + merged + audioOnly + silent
    }

    /**
     * What to play for [info] at [quality]: the best option no taller than the limit (a single
     * file is preferred over two streams when they're equal), or, if every option is taller, the
     * smallest one. Null if nothing can be streamed.
     */
    fun choose(info: VideoInfo, quality: Quality = Quality.MEDIUM): Plan? {
        val options = options(info)
        if (options.isEmpty()) return null
        val limit = quality.maxHeight
        val fitting = if (limit == null) options else options.filter { it.height <= limit }
        val picked =
            if (fitting.isNotEmpty()) {
                fitting.maxWithOrNull(compareBy<Option>({ it.height }, { if (it.merged) 0 else 1 }))
            } else {
                options.minWithOrNull(compareBy<Option>({ it.height }, { if (it.merged) 1 else 0 }))
            }
        return picked?.plan
    }

    /** The heights that can be previewed, tallest first (for showing what quality is playing). */
    fun heights(info: VideoInfo): List<Int> =
        options(info).map { it.height }.filter { it > 0 }.distinct().sortedDescending()
}
