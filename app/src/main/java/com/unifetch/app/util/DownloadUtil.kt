package com.unifetch.app.util

import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabase.OPEN_READONLY
import android.media.MediaCodecList
import android.os.Build
import android.util.Log
import android.webkit.CookieManager
import androidx.annotation.CheckResult
import com.unifetch.app.App
import com.unifetch.app.App.Companion.audioDownloadDir
import com.unifetch.app.App.Companion.context
import com.unifetch.app.App.Companion.videoDownloadDir
import com.unifetch.app.Downloader
import com.unifetch.app.Downloader.onProcessEnded
import com.unifetch.app.Downloader.onProcessStarted
import com.unifetch.app.Downloader.onTaskEnded
import com.unifetch.app.Downloader.onTaskError
import com.unifetch.app.Downloader.onTaskStarted
import com.unifetch.app.Downloader.toNotificationId
import com.unifetch.app.R
import com.unifetch.app.database.objects.CommandTemplate
import com.unifetch.app.database.objects.DownloadedVideoInfo
import com.unifetch.app.ui.page.settings.network.Cookie
import com.unifetch.app.util.FileUtil.getArchiveFile
import com.unifetch.app.util.FileUtil.getConfigFile
import com.unifetch.app.util.FileUtil.getCookiesFile
import com.unifetch.app.util.FileUtil.getFileName
import com.unifetch.app.util.FileUtil.moveFilesToSdcard
import com.unifetch.app.util.PreferenceUtil.COOKIE_HEADER
import com.unifetch.app.util.PreferenceUtil.getBoolean
import com.unifetch.app.util.PreferenceUtil.getInt
import com.unifetch.app.util.PreferenceUtil.getString
import com.unifetch.app.util.PreferenceUtil.updateBoolean
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLException
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.YoutubeDLResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.Locale
import java.io.IOException
import java.io.File
import android.media.MediaScannerConnection

object DownloadUtil {
    /** Pause before the one extra attempt after a network problem. */
    private const val NETWORK_RETRY_DELAY_MS = 20_000L


    object CookieScheme {
        const val NAME = "name"
        const val VALUE = "value"
        const val SECURE = "is_secure"
        const val EXPIRY = "expires_utc"
        const val HOST = "host_key"
        const val PATH = "path"
    }

    private val jsonFormat = Json { ignoreUnknownKeys = true }

    private const val TAG = "DownloadUtil"

    const val BASENAME = "%(title).200B"

    const val EXTENSION = ".%(ext)s"

    private const val ID = "[%(id)s]"

    private const val CLIP_TIMESTAMP = "%(section_start)d-%(section_end)d"

    const val OUTPUT_TEMPLATE_DEFAULT = BASENAME + EXTENSION

    const val OUTPUT_TEMPLATE_ID = "$BASENAME $ID$EXTENSION"

    private const val OUTPUT_TEMPLATE_CLIPS = "$BASENAME [$CLIP_TIMESTAMP]$EXTENSION"

    private const val OUTPUT_TEMPLATE_CHAPTERS =
        "chapter:$BASENAME/%(section_number)d - %(section_title).200B$EXTENSION"

    private const val OUTPUT_TEMPLATE_SPLIT = "$BASENAME/$OUTPUT_TEMPLATE_DEFAULT"

    private const val PLAYLIST_TITLE_SUBDIRECTORY_PREFIX = "%(playlist)s/"

    private const val CROP_ARTWORK_COMMAND =
        """--ppa "ffmpeg: -c:v mjpeg -vf crop=\"'if(gt(ih,iw),iw,ih)':'if(gt(iw,ih),ih,iw)'\"""""

    @CheckResult
    fun getPlaylistOrVideoInfo(
        playlistURL: String,
        downloadPreferences: DownloadPreferences = DownloadPreferences.createFromPreferences(),
    ): Result<YoutubeDLInfo> =
        YoutubeDL.runCatching {
            ToastUtil.makeToastSuspend(context.getString(R.string.fetching_playlist_info))
            val request = YoutubeDLRequest(playlistURL)
            with(request) {
                //            addOption("--compat-options", "no-youtube-unavailable-videos")
                addOption("--flat-playlist")
                addOption("--dump-single-json")
                addOption("-o", BASENAME)
                addOption("-R", "1")
                addOption("--socket-timeout", "5")
                downloadPreferences.run {
                    if (extractAudio) {
                        addOption("-x")
                    }
                    applyFormatSorter(this, toFormatSorter())
                    if (proxy) {
                        enableProxy(proxyUrl)
                    }
                    if (forceIpv4) {
                        addOption("-4")
                    }
                    if (cookies) {
                        enableCookies(userAgentString)
                    }
                    if (restrictFilenames) {
                        addOption("--restrict-filenames")
                    }
                }
            }
            YtdlpUpdateManager.checkBeforeFetch()
            SiteSessions.run(playlistURL, request, taskId = null) { execute(request, playlistURL) }.out.run {
                val playlistInfo = jsonFormat.decodeFromString<PlaylistResult>(this)
                if (playlistInfo.type != "playlist") {
                    jsonFormat.decodeFromString<VideoInfo>(this)
                } else playlistInfo
            }
        }

    @CheckResult
    private fun getVideoInfo(
        url: String,
        request: YoutubeDLRequest,
        taskKey: String? = null,
    ): Result<VideoInfo> =
        request.runCatching {
            YtdlpUpdateManager.checkBeforeFetch()
            val response: YoutubeDLResponse =
                SiteSessions.run(url, request, taskId = taskKey) {
                    YoutubeDL.getInstance().execute(request, taskKey, null)
                }
            val info = jsonFormat.decodeFromString<VideoInfo>(response.out)
            if (info.type == "playlist") pageMainVideo(url, response.out) ?: info else info
        }

    /**
     * A page with several videos (for example a video plus short silent preview clips) comes back
     * as a list. Returns the page's main video, remembering what the other items are so they can be
     * skipped or sorted into their own folders. Null if this is a real playlist or channel.
     */
    private fun pageMainVideo(pageUrl: String, json: String): VideoInfo? =
        runCatching {
                val page = jsonFormat.decodeFromString<PageEntries>(json)
                val entries = page.entries ?: return null
                val items =
                    entries.map { e ->
                        PageMedia.Item(
                            ext = e?.ext,
                            duration = e?.duration,
                            hasAudio = e?.hasAudio() ?: true,
                            height = e?.height,
                            webpageUrl = e?.webpageUrl,
                            size = e?.fileSize ?: e?.fileSizeApprox,
                        )
                    }
                val kinds = PageMedia.plan(pageUrl, page.extractorKey, items) ?: return null
                val main = entries[kinds.indexOf(PageMedia.Kind.MAIN)] ?: return null
                main.copy(originalUrl = pageUrl, pageKinds = kinds.map { it.name })
            }
            .onFailure { Log.w(TAG, "Couldn't read the videos on this page", it) }
            .getOrNull()

    @CheckResult
    fun fetchVideoInfoFromUrl(
        url: String,
        playlistIndex: Int? = null,
        taskKey: String? = null,
        preferences: DownloadPreferences = DownloadPreferences.createFromPreferences(),
        /** False once the download was cancelled (checked before the video finder goes on). */
        shouldContinue: () -> Boolean = { true },
    ): Result<VideoInfo> {
        with(preferences) {
            val request =
                YoutubeDLRequest(url).apply {
                    addOption("-o", BASENAME)
                    if (restrictFilenames) {
                        addOption("--restrict-filenames")
                    }
                    if (extractAudio) {
                        addOption("-x")
                    }
                    applyFormatSorter(this@with, toFormatSorter())
                    if (cookies) {
                        enableCookies(userAgentString)
                    }
                    if (proxy) {
                        enableProxy(proxyUrl)
                    }
                    if (forceIpv4) {
                        addOption("-4")
                    }
                    /*            if (debug) {
                        addOption("-v")
                    }*/
                    if (autoSubtitle) {
                        addOption("--write-auto-subs")
                        if (!autoTranslatedSubtitles) {
                            addOption("--extractor-args", "youtube:skip=translated_subs")
                        }
                    }
                    if (playlistIndex != null) {
                        addOption("--playlist-items", playlistIndex)
                        addOption("--dump-json")
                    } else {
                        addOption("--dump-single-json")
                    }
                    addOption("-R", "1")
                    addOption("--no-playlist")
                    addOption("--socket-timeout", "5")
                }
            val result = getVideoInfo(url, request, taskKey)
            val error = result.exceptionOrNull() ?: return result
            if (
                error is YoutubeDL.CanceledException ||
                    playlistIndex != null ||
                    !StreamFinder.isEnabled() ||
                    error.failureReason() !in FINDER_REASONS ||
                    !shouldContinue()
            )
                return result
            return findVideoOnPage(url, error, this, taskKey, shouldContinue)
        }
    }

    /** Failures where the page itself may still have a playable video (see [StreamFinder]). */
    private val FINDER_REASONS = setOf(FailureReason.SITE_NOT_SUPPORTED, FailureReason.OTHER)

    /**
     * yt-dlp couldn't read [pageUrl]: looks for the video the page's own player loads and, if
     * there is one, reads that instead. If nothing is found, the download goes to "Action needed"
     * so the user can open the page and press play.
     */
    private fun findVideoOnPage(
        pageUrl: String,
        error: Throwable,
        preferences: DownloadPreferences,
        taskKey: String?,
        shouldContinue: () -> Boolean,
    ): Result<VideoInfo> {
        val rawError = (error as? SiteSessions.DownloadFailure)?.cause ?: error
        val steps =
            mutableListOf(
                context.getString(R.string.step_finder_start, error.failureReason().label(context))
            )
        val found = StreamFinder.find(pageUrl)
        if (found == null) {
            steps += context.getString(R.string.step_finder_nothing)
            // A post the site did hand over but with no video in it is nearly always photos.
            val reason =
                if (FailureReason.isNoVideoInPost(rawError.message)) FailureReason.NO_VIDEO_IN_POST
                else FailureReason.VIDEO_NOT_FOUND
            return Result.failure(SiteSessions.failureWith(reason, rawError, steps))
        }
        if (!shouldContinue()) return Result.failure(YoutubeDL.CanceledException())
        val stream = found.candidate.url
        steps += context.getString(R.string.step_finder_found, StreamPicker.describe(found.candidate))
        val request =
            YoutubeDLRequest(stream).apply {
                addOption("-o", BASENAME)
                if (preferences.restrictFilenames) addOption("--restrict-filenames")
                if (preferences.extractAudio) addOption("-x")
                if (preferences.proxy) enableProxy(preferences.proxyUrl)
                if (preferences.forceIpv4) addOption("-4")
                addOption("--referer", pageUrl)
                if (SiteSessions.isEnabled()) SiteSessions.applySessionTo(this)
                else if (preferences.cookies) enableCookies(preferences.userAgentString)
                addOption("--dump-single-json")
                addOption("-R", "2")
                addOption("--no-playlist")
                addOption("--socket-timeout", "10")
            }
        return getVideoInfo(stream, request, taskKey)
            .map { info ->
                info.copy(
                    // Its own ID, so two found videos never share a temporary folder.
                    id = "found-" + Integer.toHexString(pageUrl.hashCode()),
                    title = found.pageTitle ?: info.title,
                    originalUrl = stream,
                    webpageUrl = pageUrl,
                    finderPageUrl = pageUrl,
                )
            }
            .recoverCatching { e ->
                if (e is YoutubeDL.CanceledException) throw e
                val inner = (e as? SiteSessions.DownloadFailure)?.cause ?: e
                steps += context.getString(R.string.step_finder_failed)
                throw SiteSessions.failureWith(
                    FailureReason.classify(inner.message),
                    inner,
                    steps,
                )
            }
    }

    @Serializable
    data class DownloadPreferences(
        val extractAudio: Boolean,
        val createThumbnail: Boolean,
        val downloadPlaylist: Boolean,
        val subdirectoryExtractor: Boolean,
        val subdirectoryPlaylistTitle: Boolean,
        val commandDirectory: String,
        val downloadSubtitle: Boolean,
        val embedSubtitle: Boolean,
        val keepSubtitle: Boolean,
        val subtitleLanguage: String,
        val autoSubtitle: Boolean,
        val autoTranslatedSubtitles: Boolean,
        val convertSubtitle: Int,
        val concurrentFragments: Int,
        val sponsorBlock: Boolean,
        val sponsorBlockCategory: String,
        val cookies: Boolean,
        val aria2c: Boolean,
        val useCustomAudioPreset: Boolean,
        val audioFormat: Int,
        val audioQuality: Int,
        val convertAudio: Boolean,
        val formatSorting: Boolean,
        val sortingFields: String,
        val audioConvertFormat: Int,
        val videoFormat: Int,
        val formatIdString: String,
        val videoResolution: Int,
        val privateMode: Boolean,
        val rateLimit: Boolean,
        val maxDownloadRate: String,
        val privateDirectory: Boolean,
        val cropArtwork: Boolean,
        val sdcard: Boolean,
        val sdcardUri: String,
        val embedThumbnail: Boolean,
        val videoClips: List<VideoClip>,
        val splitByChapter: Boolean,
        val debug: Boolean,
        val proxy: Boolean,
        val proxyUrl: String,
        val newTitle: String,
        val userAgentString: String,
        val outputTemplate: String,
        val useDownloadArchive: Boolean,
        val embedMetadata: Boolean,
        val restrictFilenames: Boolean,
        val supportAv1HardwareDecoding: Boolean,
        val forceIpv4: Boolean,
        val mergeAudioStream: Boolean,
        val mergeToMkv: Boolean,
        /**
         * On pages with several videos: false = only the main video (the one the link is for),
         * true = everything, with extras sorted into their own folders ([PageMedia]).
         */
        val pageEverything: Boolean = false,
    ) {
        companion object {
            val EMPTY =
                DownloadPreferences(
                    extractAudio = false,
                    createThumbnail = false,
                    downloadPlaylist = false,
                    subdirectoryExtractor = false,
                    subdirectoryPlaylistTitle = false,
                    commandDirectory = "",
                    downloadSubtitle = false,
                    embedSubtitle = false,
                    keepSubtitle = false,
                    subtitleLanguage = "",
                    autoSubtitle = false,
                    autoTranslatedSubtitles = false,
                    convertSubtitle = 0,
                    concurrentFragments = 0,
                    sponsorBlock = false,
                    sponsorBlockCategory = "",
                    cookies = false,
                    aria2c = false,
                    audioFormat = 0,
                    audioQuality = 0,
                    convertAudio = false,
                    formatSorting = false,
                    sortingFields = "",
                    audioConvertFormat = 0,
                    videoFormat = 0,
                    formatIdString = "",
                    videoResolution = 0,
                    privateMode = false,
                    rateLimit = false,
                    maxDownloadRate = "",
                    privateDirectory = false,
                    cropArtwork = false,
                    sdcard = false,
                    sdcardUri = "",
                    embedThumbnail = false,
                    videoClips = emptyList(),
                    splitByChapter = false,
                    debug = false,
                    proxy = false,
                    proxyUrl = "",
                    newTitle = "",
                    userAgentString = "",
                    outputTemplate = "",
                    useDownloadArchive = false,
                    embedMetadata = false,
                    restrictFilenames = false,
                    supportAv1HardwareDecoding = false,
                    forceIpv4 = false,
                    mergeAudioStream = false,
                    mergeToMkv = false,
                    useCustomAudioPreset = false,
                )

            fun createFromPreferences(): DownloadPreferences {
                val downloadSubtitle = SUBTITLE.getBoolean()
                val embedSubtitle = EMBED_SUBTITLE.getBoolean()
                return DownloadPreferences(
                    extractAudio = EXTRACT_AUDIO.getBoolean(),
                    createThumbnail = THUMBNAIL.getBoolean(),
                    downloadPlaylist = PLAYLIST.getBoolean(),
                    subdirectoryExtractor = SUBDIRECTORY_EXTRACTOR.getBoolean(),
                    subdirectoryPlaylistTitle = SUBDIRECTORY_PLAYLIST_TITLE.getBoolean(),
                    commandDirectory = COMMAND_DIRECTORY.getString(),
                    downloadSubtitle = downloadSubtitle,
                    embedSubtitle = embedSubtitle,
                    keepSubtitle = KEEP_SUBTITLE_FILES.getBoolean(),
                    subtitleLanguage = SUBTITLE_LANGUAGE.getString(),
                    autoSubtitle = AUTO_SUBTITLE.getBoolean(),
                    autoTranslatedSubtitles = AUTO_TRANSLATED_SUBTITLES.getBoolean(),
                    convertSubtitle = CONVERT_SUBTITLE.getInt(),
                    concurrentFragments = CONCURRENT.getInt(),
                    sponsorBlock = SPONSORBLOCK.getBoolean(),
                    sponsorBlockCategory = PreferenceUtil.getSponsorBlockCategories(),
                    cookies = COOKIES.getBoolean(),
                    aria2c = ARIA2C.getBoolean(),
                    useCustomAudioPreset = USE_CUSTOM_AUDIO_PRESET.getBoolean(),
                    audioFormat = AUDIO_FORMAT.getInt(),
                    audioQuality = AUDIO_QUALITY.getInt(),
                    convertAudio = AUDIO_CONVERT.getBoolean(),
                    formatSorting = FORMAT_SORTING.getBoolean(),
                    sortingFields = SORTING_FIELDS.getString(),
                    audioConvertFormat = PreferenceUtil.getAudioConvertFormat(),
                    videoFormat = PreferenceUtil.getVideoFormat(),
                    formatIdString = "",
                    videoResolution = PreferenceUtil.getVideoResolution(),
                    privateMode = PRIVATE_MODE.getBoolean(),
                    rateLimit = RATE_LIMIT.getBoolean(),
                    maxDownloadRate = PreferenceUtil.getMaxDownloadRate(),
                    privateDirectory = PRIVATE_DIRECTORY.getBoolean(),
                    cropArtwork = CROP_ARTWORK.getBoolean(),
                    sdcard = SDCARD_DOWNLOAD.getBoolean(),
                    sdcardUri = SDCARD_URI.getString(),
                    embedThumbnail = EMBED_THUMBNAIL.getBoolean(),
                    videoClips = emptyList(),
                    splitByChapter = false,
                    debug = DEBUG.getBoolean(),
                    proxy = PROXY.getBoolean(),
                    proxyUrl = PROXY_URL.getString(),
                    newTitle = "",
                    userAgentString =
                        USER_AGENT_STRING.run { if (USER_AGENT.getBoolean()) getString() else "" },
                    outputTemplate = OUTPUT_TEMPLATE.getString(),
                    useDownloadArchive = DOWNLOAD_ARCHIVE.getBoolean(),
                    embedMetadata = EMBED_METADATA.getBoolean(),
                    restrictFilenames = RESTRICT_FILENAMES.getBoolean(),
                    supportAv1HardwareDecoding = checkIfAv1HardwareAccelerated(),
                    forceIpv4 = FORCE_IPV4.getBoolean(),
                    mergeAudioStream = false,
                    mergeToMkv =
                        (downloadSubtitle && embedSubtitle) || MERGE_OUTPUT_MKV.getBoolean(),
                    pageEverything = PAGE_EVERYTHING.getBoolean(),
                )
            }
        }
    }

    private fun YoutubeDLRequest.enableCookies(userAgentString: String): YoutubeDLRequest =
        this.addOption("--cookies", context.getCookiesFile().absolutePath).apply {
            if (userAgentString.isNotEmpty()) {
                addOption("--add-header", "User-Agent:$userAgentString")
            }
        }

    private fun YoutubeDLRequest.enableProxy(proxyUrl: String): YoutubeDLRequest =
        this.addOption("--proxy", proxyUrl)

    private fun YoutubeDLRequest.useDownloadArchive(): YoutubeDLRequest =
        this.addOption("--download-archive", context.getArchiveFile().absolutePath)

    @CheckResult
    fun getCookieListFromDatabase(): Result<List<Cookie>> = runCatching {
        CookieManager.getInstance().run {
            if (!hasCookies()) throw Exception("There is no cookies in the database!")
            flush()
        }
        SQLiteDatabase.openDatabase(
                context.dataDir.resolve("app_webview/Default/Cookies").absolutePath,
                null,
                OPEN_READONLY,
            )
            .run {
                val projection =
                    arrayOf(
                        CookieScheme.HOST,
                        CookieScheme.EXPIRY,
                        CookieScheme.PATH,
                        CookieScheme.NAME,
                        CookieScheme.VALUE,
                        CookieScheme.SECURE,
                    )
                val cookieList = mutableListOf<Cookie>()
                query("cookies", projection, null, null, null, null, null).run {
                    while (moveToNext()) {
                        val expiry = getLong(getColumnIndexOrThrow(CookieScheme.EXPIRY))
                        val name = getString(getColumnIndexOrThrow(CookieScheme.NAME))
                        val value = getString(getColumnIndexOrThrow(CookieScheme.VALUE))
                        val path = getString(getColumnIndexOrThrow(CookieScheme.PATH))
                        val secure = getLong(getColumnIndexOrThrow(CookieScheme.SECURE)) == 1L
                        val hostKey = getString(getColumnIndexOrThrow(CookieScheme.HOST))

                        val host = if (hostKey[0] != '.') ".$hostKey" else hostKey
                        cookieList.add(
                            Cookie(
                                domain = host,
                                name = name,
                                value = value,
                                path = path,
                                secure = secure,
                                expiry = expiry,
                            )
                        )
                    }
                    close()
                }
                close()
                cookieList
            }
    }

    fun List<Cookie>.toCookiesFileContent(): String =
        this.fold(StringBuilder(COOKIE_HEADER)) { acc, cookie ->
                acc.append(cookie.toNetscapeCookieString()).append("\n")
            }
            .toString()

    fun getCookiesContentFromDatabase(): Result<String> =
        getCookieListFromDatabase().mapCatching { it.toCookiesFileContent() }

    private fun YoutubeDLRequest.enableAria2c(): YoutubeDLRequest =
        if (YtdlpUpdateManager.aria2cAllowed()) {
            this.addOption("--downloader", "libaria2c.so")
        } else {
            // Security (F-A): old yt-dlp + aria2c is unsafe; use yt-dlp's own downloader instead.
            Log.i(TAG, "aria2c skipped until yt-dlp is 2026.06.09 or newer")
            this
        }

    private fun YoutubeDLRequest.addOptionsForVideoDownloads(
        downloadPreferences: DownloadPreferences
    ): YoutubeDLRequest =
        this.apply {
            downloadPreferences.run {
                addOption("--add-metadata")
                addOption("--no-embed-info-json")
                if (formatIdString.isNotEmpty()) {
                    addOption("-f", formatIdString)
                    if (mergeAudioStream) {
                        addOption("--audio-multistreams")
                    }
                } else {
                    applyFormatSorter(this, toFormatSorter())
                }
                if (downloadSubtitle) {
                    if (autoSubtitle) {
                        addOption("--write-auto-subs")
                        if (!autoTranslatedSubtitles) {
                            addOption("--extractor-args", "youtube:skip=translated_subs")
                        }
                    }
                    subtitleLanguage
                        .takeIf { it.isNotEmpty() }
                        ?.let { addOption("--sub-langs", it) }
                    if (embedSubtitle) {
                        addOption("--embed-subs")
                        if (keepSubtitle) {
                            addOption("--write-subs")
                        }
                    } else {
                        addOption("--write-subs")
                    }
                    when (convertSubtitle) {
                        CONVERT_ASS -> addOption("--convert-subs", "ass")
                        CONVERT_SRT -> addOption("--convert-subs", "srt")
                        CONVERT_VTT -> addOption("--convert-subs", "vtt")
                        CONVERT_LRC -> addOption("--convert-subs", "lrc")
                        else -> {}
                    }
                }
                if (mergeToMkv) {
                    addOption("--remux-video", "mkv")
                    addOption("--merge-output-format", "mkv")
                }
                if (embedThumbnail) {
                    addOption("--embed-thumbnail")
                }
                if (videoClips.isEmpty()) addOption("--embed-chapters")
            }
        }

    @CheckResult
    private fun DownloadPreferences.toAudioFormatSorter(): String =
        this.run {
            if (!useCustomAudioPreset) return@run ""
            val format =
                when (audioFormat) {
                    M4A -> "acodec:aac"
                    OPUS -> "acodec:opus"
                    else -> ""
                }
            val quality =
                when (audioQuality) {
                    HIGH -> "abr~192"
                    MEDIUM -> "abr~128"
                    LOW -> "abr~64"
                    else -> ""
                }
            return@run connectWithDelimiter(format, quality, delimiter = ",")
        }

    @CheckResult
    private fun DownloadPreferences.toVideoFormatSorter(): String =
        this.run {
            val format =
                when (videoFormat) {
                    FORMAT_COMPATIBILITY -> "proto,vcodec:h264,ext"
                    FORMAT_QUALITY ->
                        if (supportAv1HardwareDecoding) {
                            "vcodec:av01"
                        } else {
                            "vcodec:vp9.2"
                        }

                    else -> ""
                }
            val res =
                when (videoResolution) {
                    1 -> "res:2160"
                    2 -> "res:1440"
                    3 -> "res:1080"
                    4 -> "res:720"
                    5 -> "res:480"
                    6 -> "res:360"
                    7 -> "+res"
                    else -> ""
                }
            val sorter = if (videoFormat == FORMAT_COMPATIBILITY) {
                connectWithDelimiter(format, res, delimiter = ",")
            } else {
                connectWithDelimiter(res, format, delimiter = ",")
            }
            return@run sorter
        }

    private fun YoutubeDLRequest.applyFormatSorter(
        preferences: DownloadPreferences,
        sorter: String,
    ) =
        preferences.run {
            if (formatSorting && sortingFields.isNotEmpty()) addOption("-S", sortingFields)
            else if (sorter.isNotEmpty()) addOption("-S", sorter) else {}
        }

    @CheckResult
    fun DownloadPreferences.toFormatSorter(): String =
        connectWithDelimiter(
            this.toVideoFormatSorter(),
            this.toAudioFormatSorter(),
            delimiter = ",",
        )

    private fun YoutubeDLRequest.addOptionsForAudioDownloads(
        id: String,
        preferences: DownloadPreferences,
        playlistUrl: String,
    ): YoutubeDLRequest =
        this.apply {
            with(preferences) {
                addOption("-x")
                if (downloadSubtitle) {
                    addOption("--write-subs")

                    if (autoSubtitle) {
                        addOption("--write-auto-subs")
                        if (!autoTranslatedSubtitles) {
                            addOption("--extractor-args", "youtube:skip=translated_subs")
                        }
                    }
                    subtitleLanguage
                        .takeIf { it.isNotEmpty() }
                        ?.let { addOption("--sub-langs", it) }
                    when (convertSubtitle) {
                        CONVERT_ASS -> addOption("--convert-subs", "ass")
                        CONVERT_SRT -> addOption("--convert-subs", "srt")
                        CONVERT_VTT -> addOption("--convert-subs", "vtt")
                        CONVERT_LRC -> addOption("--convert-subs", "lrc")
                        else -> {}
                    }
                }
                if (formatIdString.isNotEmpty()) {
                    addOption("-f", formatIdString)
                    if (mergeAudioStream) {
                        addOption("--audio-multistreams")
                    }
                } else if (convertAudio) {
                    when (audioConvertFormat) {
                        CONVERT_MP3 -> {
                            addOption("--audio-format", "mp3")
                        }

                        CONVERT_M4A -> {
                            addOption("--audio-format", "m4a")
                        }
                    }
                } else {
                    applyFormatSorter(preferences, toAudioFormatSorter())
                }

                if (embedMetadata) {
                    addOption("--embed-metadata")
                    addOption("--embed-thumbnail")
                    addOption("--convert-thumbnails", "jpg")

                    if (cropArtwork) {
                        val configFile = context.getConfigFile(id)
                        FileUtil.writeContentToFile(CROP_ARTWORK_COMMAND, configFile)
                        addOption("--config", configFile.absolutePath)
                    }
                }
                addOption("--parse-metadata", "%(release_year,upload_date)s:%(meta_date)s")

                if (playlistUrl.isNotEmpty()) {
                    addOption("--parse-metadata", "%(album,playlist,title)s:%(meta_album)s")
                    addOption("--parse-metadata", "%(track_number,playlist_index)d:%(meta_track)s")
                } else {
                    addOption("--parse-metadata", "%(album,title)s:%(meta_album)s")
                }
            }
        }

    private fun insertInfoIntoDownloadHistory(
        videoInfo: VideoInfo,
        filePaths: List<String>,
    ): List<String> =
        filePaths.onEach {
            DatabaseUtil.insertInfo(videoInfo.toDownloadedVideoInfo(videoPath = it))
        }

    private fun VideoInfo.toDownloadedVideoInfo(
        id: Int = 0,
        videoPath: String,
    ): DownloadedVideoInfo =
        this.run {
            DownloadedVideoInfo(
                id = id,
                videoTitle = title,
                videoAuthor = uploader ?: channel ?: uploaderId.toString(),
                videoUrl = webpageUrl ?: originalUrl.toString(),
                thumbnailUrl = thumbnail.toHttpsUrl(),
                videoPath = videoPath,
                extractor = extractorKey,
            )
        }

    private fun insertSplitChapterIntoHistory(videoInfo: VideoInfo, filePaths: List<String>) =
        filePaths.onEach {
            DatabaseUtil.insertInfo(
                videoInfo.toDownloadedVideoInfo(videoPath = it).copy(videoTitle = it.getFileName())
            )
        }

    @CheckResult
    fun downloadVideo(
        videoInfo: VideoInfo? = null,
        playlistUrl: String = "",
        playlistItem: Int = 0,
        taskId: String,
        downloadPreferences: DownloadPreferences,
        /** False once the download was cancelled (checked before waiting retries). */
        shouldContinue: () -> Boolean = { true },
        progressCallback: ((Float, Long, String) -> Unit)?,
    ): Result<List<String>> {
        if (videoInfo == null)
            return Result.failure(Throwable(context.getString(R.string.fetch_info_error_msg)))

        with(downloadPreferences) {
            val url =
                playlistUrl.ifEmpty {
                    videoInfo.originalUrl
                        ?: videoInfo.webpageUrl
                        ?: return Result.failure(
                            Throwable(context.getString(R.string.fetch_info_error_msg))
                        )
                }
            // Temporary files (spec 4c): one folder per download in the chosen location. Never
            // falls back to another storage; if it isn't usable the download doesn't start.
            val tempWhere = TempStorage.resolve()
            val tempDir =
                TempStorage.taskDir(videoInfo.id)
                    ?: return Result.failure(
                        IOException(
                            context.getString(
                                if (tempWhere == TempStorage.Where.DriveHasNoAppFolder)
                                    R.string.storage_pause_no_app_folder
                                else R.string.storage_pause_removed
                            )
                        )
                    )
            val tempOnRemovable = (tempWhere as? TempStorage.Where.Ready)?.onRemovable == true

            val request = YoutubeDLRequest(url)
            val pageFileList = File(context.cacheDir, "page_lists/$taskId.txt")
            val pathBuilder = StringBuilder()
            val outputBuilder = StringBuilder()

            request
                .apply {
                    addOption("--no-mtime")
                    // Tougher retries for slow or flaky sites: more attempts, and a growing pause
                    // between them (up to 30 s) instead of retrying instantly.
                    addOption("--retries", "15")
                    addOption("--fragment-retries", "20")
                    addOption("--extractor-retries", "5")
                    addOption("--retry-sleep", "http:exp=1:30")
                    addOption("--retry-sleep", "fragment:exp=1:30")
                    addOption("--retry-sleep", "extractor:exp=1:10")
                    // A video found by the video finder: download it the way the page's player
                    // did (same page as referer, same browser identity and cookies).
                    videoInfo.finderPageUrl?.let { page ->
                        addOption("--referer", page)
                        if (SiteSessions.isEnabled()) SiteSessions.applySessionTo(this)
                        addCommands(
                            listOf(
                                "--replace-in-metadata",
                                "title",
                                ".+",
                                videoInfo.title.replace("\\", "\\\\"),
                            )
                        )
                    }
                    //                addOption("-v")
                    if (cookies) {
                        enableCookies(userAgentString)
                    }
                    if (restrictFilenames) {
                        addOption("--restrict-filenames")
                    }
                    if (proxy) {
                        enableProxy(proxyUrl)
                    }
                    if (forceIpv4) {
                        addOption("-4")
                    }
                    if (debug) {
                        addOption("-v")
                    }
                    // The download archive works by yt-dlp's video ID, which for a found stream is
                    // just its file name (e.g. "master"), so it's not used for those.
                    if (useDownloadArchive && videoInfo.finderPageUrl == null) {
                        val archiveFile = context.getArchiveFile()
                        val archiveFileContent = archiveFile.readText()
                        if (archiveFileContent.contains("${videoInfo.extractor} ${videoInfo.id}")) {
                            return Result.failure(
                                YoutubeDLException(
                                    context.getString(R.string.download_archive_error)
                                )
                            )
                        } else {
                            useDownloadArchive()
                        }
                    }

                    if (rateLimit && maxDownloadRate.isNumberInRange(1, 1000000)) {
                        addOption("-r", "${maxDownloadRate}K")
                    }

                    val pageMainItem = videoInfo.pageMainItem
                    if (playlistItem == 0 && pageMainItem != null) {
                        // A page with several videos (see PageMedia).
                        if (pageEverything) {
                            addOption("--yes-playlist")
                            pageFileList.parentFile?.mkdirs()
                            pageFileList.delete()
                            addCommands(
                                listOf(
                                    "--print-to-file",
                                    "after_move:%(playlist_index)s\t%(filepath)s",
                                    pageFileList.absolutePath,
                                )
                            )
                        } else {
                            addOption("--playlist-items", pageMainItem)
                        }
                    } else if (playlistItem != 0 && downloadPlaylist) {
                        addOption("--playlist-items", playlistItem)
                        if (subdirectoryPlaylistTitle && !videoInfo.playlist.isNullOrEmpty()) {
                            outputBuilder.append(PLAYLIST_TITLE_SUBDIRECTORY_PREFIX)
                        }
                        //                    addOption("--compat-options",
                        // "no-youtube-unavailable-videos")
                    } else {
                        addOption("--no-playlist")
                    }

                    if (aria2c) {
                        enableAria2c()
                    } else if (concurrentFragments > 1) {
                        addOption("--concurrent-fragments", concurrentFragments)
                    }

                    if (extractAudio || (videoInfo.vcodec == "none")) {
                        if (privateDirectory) pathBuilder.append(App.privateDownloadDir)
                        else pathBuilder.append(audioDownloadDir)
                        addOptionsForAudioDownloads(
                            id = videoInfo.id,
                            preferences = downloadPreferences,
                            playlistUrl = playlistUrl,
                        )
                    } else {
                        if (privateDirectory) pathBuilder.append(App.privateDownloadDir)
                        else pathBuilder.append(videoDownloadDir)
                        addOptionsForVideoDownloads(downloadPreferences)
                    }
                    if (sponsorBlock) {
                        addOption("--sponsorblock-remove", sponsorBlockCategory)
                    }

                    if (createThumbnail) {
                        addOption("--write-thumbnail")
                        addOption("--convert-thumbnails", "png")
                    }
                    if (subdirectoryExtractor) {
                        pathBuilder.append("/${videoInfo.extractorKey}")
                    }

                    if (sdcard) {
                        // The whole download happens in the temporary folder, then it's copied
                        // into the SD card / USB drive folder.
                        addOption("-P", tempDir.absolutePath)
                    } else {
                        addOption("-P", pathBuilder.toString())
                        addOption("-P", "temp:" + tempDir.absolutePath)
                    }
                    if (pageEverything && videoInfo.pageMainItem != null && playlistItem == 0) {
                        val home = if (sdcard) tempDir.absolutePath else pathBuilder.toString()
                        addOption("-P", "thumbnail:" + File(home, PageMedia.FOLDER_IMAGES).absolutePath)
                    }
                    if (sdcard || tempOnRemovable) {
                        // SD cards and USB drives (exFAT/FAT32) reject characters such as : ? |
                        // that are common in video titles.
                        addOption("--windows-filenames")
                    }

                    videoClips.forEach {
                        addOption(
                            "--download-sections",
                            "*%d-%d".format(locale = Locale.US, it.start, it.end),
                        )
                    }
                    if (newTitle.isNotEmpty()) {
                        addCommands(listOf("--replace-in-metadata", "title", ".+", newTitle))
                    }
                    if (splitByChapter) {
                        addOption("-o", OUTPUT_TEMPLATE_CHAPTERS)
                        addOption("--split-chapters")
                    }

                    val output =
                        if (splitByChapter) {
                            OUTPUT_TEMPLATE_SPLIT
                        } else if (videoClips.isEmpty()) {
                            outputTemplate
                        } else {
                            OUTPUT_TEMPLATE_CLIPS
                        }

                    addOption("-o", outputBuilder.append(output).toString())

                    // The exact files this download produces, to check them when it finishes.
                    val finished = File(tempDir, FINISHED_FILES)
                    finished.parentFile?.mkdirs()
                    finished.delete()
                    addCommands(
                        listOf("--print-to-file", "after_move:%(filepath)s", finished.absolutePath)
                    )

                    for (s in request.buildCommand()) Log.d(TAG, s)
                }
                .runCatching {
                    val request = this
                    val firstSteps =
                        if (videoInfo.finderPageUrl != null)
                            listOf(context.getString(R.string.step_finder_used))
                        else emptyList()
                    fun runOnce(steps: List<String>) =
                        SiteSessions.run(url, request, taskId = taskId, firstSteps = steps) {
                            YoutubeDL.getInstance()
                                .execute(
                                    request = request,
                                    processId = taskId,
                                    callback = progressCallback,
                                )
                        }
                    try {
                        runOnce(firstSteps)
                    } catch (e: Exception) {
                        // A network problem: wait a little, then try once more in smaller
                        // pieces (helps on sites that slow down or drop big downloads).
                        // yt-dlp carries on from where it stopped.
                        if (
                            e is YoutubeDL.CanceledException ||
                                e.failureReason() != FailureReason.NETWORK ||
                                !shouldContinue()
                        )
                            throw e
                        Log.i(TAG, "network problem, retrying once in smaller chunks")
                        Thread.sleep(NETWORK_RETRY_DELAY_MS)
                        if (!shouldContinue()) throw YoutubeDL.CanceledException()
                        request.addOption("--http-chunk-size", "10M")
                        runOnce(firstSteps + context.getString(R.string.step_network_retry))
                    }
                }
                .onFailure { th ->
                    return if (
                        sponsorBlock &&
                            th.message?.contains("Unable to communicate with SponsorBlock API") ==
                                true
                    ) {
                        th.printStackTrace()
                        onFinishDownloading(
                            preferences = this,
                            videoInfo = videoInfo,
                            downloadPath = pathBuilder.toString(),
                            sdcardUri = sdcardUri,
                            tempDir = tempDir,
                        )
                    } else Result.failure(th)
                }
            val removed = mutableListOf<String>()
            val mainFiles =
                if (pageEverything && videoInfo.pageMainItem != null && playlistItem == 0)
                    sortPageFiles(pageFileList, videoInfo.pageKinds.orEmpty(), removed)
                else null
            return onFinishDownloading(
                preferences = this,
                videoInfo = videoInfo,
                downloadPath = pathBuilder.toString(),
                sdcardUri = sdcardUri,
                tempDir = tempDir,
                mainFiles = mainFiles,
                removedEarlier = removed.size,
            )
        }
    }

    /**
     * After an "Everything on the page" download: moves each extra into its folder next to the
     * main video (UniFetcher short videos / other videos / images). Never overwrites a file.
     *
     * @return the main video's file(s), for the download history.
     */
    private fun sortPageFiles(
        listFile: File,
        kinds: List<String>,
        removed: MutableList<String>,
    ): List<String>? {
        val lines = runCatching { listFile.readLines() }.getOrNull() ?: return null
        listFile.delete()
        val mainFiles = mutableListOf<String>()
        val moved = mutableListOf<String>()
        for (line in lines) {
            val index = line.substringBefore('\t').trim().toIntOrNull() ?: continue
            val file = File(line.substringAfter('\t').trim())
            // Checked before it is moved; onFinishDownloading can only see the old address.
            if (!file.isFile) continue
            if (MediaCheck.removeUnexpected(listOf(file.absolutePath)) > 0) {
                removed += file.absolutePath
                continue
            }
            val kind =
                kinds.getOrNull(index - 1)?.let { runCatching { PageMedia.Kind.valueOf(it) }.getOrNull() }
                    ?: PageMedia.Kind.OTHER
            val folder = PageMedia.folderFor(kind)
            if (folder == null) {
                mainFiles += file.absolutePath
                continue
            }
            val dir = File(file.parentFile, folder).apply { mkdirs() }
            var target = File(dir, file.name)
            var n = 2
            while (target.exists()) {
                target = File(dir, "${file.nameWithoutExtension} ($n).${file.extension}")
                n++
            }
            val ok =
                file.renameTo(target) ||
                    runCatching {
                            file.copyTo(target)
                            file.delete()
                        }
                        .isSuccess
            if (ok) moved += target.absolutePath
            else Log.w(TAG, "Couldn't move ${file.name} into $folder; left it where it is")
        }
        if (moved.isNotEmpty()) {
            MediaScannerConnection.scanFile(context, moved.toTypedArray(), null, null)
        }
        return mainFiles.takeIf { it.isNotEmpty() }
    }

    private const val FINISHED_FILES = "unifetcher-files.txt"

    private fun onFinishDownloading(
        preferences: DownloadPreferences,
        videoInfo: VideoInfo,
        downloadPath: String,
        sdcardUri: String,
        tempDir: File,
        mainFiles: List<String>? = null,
        removedEarlier: Int = 0,
    ): Result<List<String>> =
        preferences.run {
            val fileName =
                preferences.newTitle.ifEmpty {
                    videoInfo.filename
                        ?: videoInfo.requestedDownloads?.firstOrNull()?.filename
                        ?: videoInfo.title
                }

            Log.d(TAG, "onFinishDownloading: $fileName")
            val finished = File(tempDir, FINISHED_FILES)
            val produced = runCatching { finished.readLines() }.getOrDefault(emptyList())
            finished.delete()
            // After "Everything on the page" the extras have moved, so check those where they are now.
            if (removedEarlier + MediaCheck.removeUnexpected(produced + mainFiles.orEmpty()) > 0) {
                runCatching { tempDir.deleteRecursively() }
                return Result.failure(Throwable(context.getString(R.string.unexpected_file_removed)))
            }
            if (sdcard) {
                moveFilesToSdcard(sdcardUri = sdcardUri, tempPath = tempDir)
                    .onSuccess {
                        if (privateMode) {
                            return Result.success(emptyList())
                        } else if (splitByChapter) {
                            insertSplitChapterIntoHistory(videoInfo, it)
                        } else {
                            insertInfoIntoDownloadHistory(videoInfo, it)
                        }
                    }
            } else {
                // yt-dlp moved the finished file out; remove anything left in its temp folder.
                runCatching { tempDir.deleteRecursively() }
                (mainFiles?.also {
                        MediaScannerConnection.scanFile(context, it.toTypedArray(), null, null)
                    }
                        ?: FileUtil.scanFileToMediaLibraryPostDownload(
                            title = fileName,
                            downloadDir = downloadPath,
                        ))
                    .run {
                        if (privateMode) Result.success(emptyList())
                        else
                            Result.success(
                                if (splitByChapter) {
                                    insertSplitChapterIntoHistory(videoInfo, this)
                                } else {
                                    insertInfoIntoDownloadHistory(videoInfo, this)
                                }
                            )
                    }
            }
        }

    @CheckResult
    fun executeCustomCommandTask(
        urlString: String,
        taskId: String,
        template: CommandTemplate,
        preferences: DownloadPreferences,
        progressCallback: ((Float, Long, String) -> Unit),
    ): Result<YoutubeDLResponse> {
        val urlList = urlString.split(Regex("[\n ]")).filter { it.isNotBlank() }

        val request =
            with(preferences) {
                YoutubeDLRequest(urlList).apply {
                    commandDirectory.takeIf { it.isNotEmpty() }?.let { addOption("-P", it) }
                    addOption("--newline")
                    if (aria2c) {
                        enableAria2c()
                    }
                    if (useDownloadArchive) {
                        useDownloadArchive()
                    }
                    if (restrictFilenames) {
                        addOption("--restrict-filenames")
                    }
                    addOption(
                        "--config-locations",
                        FileUtil.writeContentToFile(template.template, context.getConfigFile())
                            .absolutePath,
                    )
                    if (cookies) {
                        enableCookies(userAgentString)
                    }
                }
            }

        return runCatching {
            YtdlpUpdateManager.runYtdlp {
                YoutubeDL.getInstance()
                    .execute(request = request, processId = taskId, callback = progressCallback)
            }
        }
    }

    suspend fun executeCommandInBackground(
        url: String,
        template: CommandTemplate = PreferenceUtil.getTemplate(),
        downloadPreferences: DownloadPreferences = DownloadPreferences.createFromPreferences(),
    ) {
        downloadPreferences.run {
            val taskId = Downloader.makeKey(url = url, templateName = template.name)
            val notificationId = taskId.toNotificationId()
            val urlList = url.split(Regex("[\n ]")).filter { it.isNotBlank() }

            ToastUtil.makeToastSuspend(context.getString(R.string.start_execute))
            val request =
                YoutubeDLRequest(urlList).apply {
                    commandDirectory.takeIf { it.isNotEmpty() }?.let { addOption("-P", it) }
                    addOption("--newline")
                    if (aria2c) {
                        enableAria2c()
                    }
                    if (useDownloadArchive) {
                        useDownloadArchive()
                    }
                    if (restrictFilenames) {
                        addOption("--restrict-filenames")
                    }
                    addOption(
                        "--config-locations",
                        FileUtil.writeContentToFile(template.template, context.getConfigFile())
                            .absolutePath,
                    )
                    if (cookies) {
                        enableCookies(userAgentString)
                    }
                }

            onProcessStarted()
            withContext(Dispatchers.Main) { onTaskStarted(template, url) }
            runCatching {
                    val response =
                        YtdlpUpdateManager.runYtdlp {
                        YoutubeDL.getInstance().execute(request = request, processId = taskId) {
                            progress,
                            _,
                            text ->
                            NotificationUtil.makeNotificationForCustomCommand(
                                notificationId = notificationId,
                                taskId = taskId,
                                progress = progress.toInt(),
                                templateName = template.name,
                                taskUrl = url,
                                text = text,
                            )
                            Downloader.updateTaskOutput(
                                template = template,
                                url = url,
                                line = text,
                                progress = progress,
                            )
                        }
                        }
                    onTaskEnded(template, url, response.out + "\n" + response.err)
                }
                .onFailure {
                    it.printStackTrace()
                    if (it is YoutubeDL.CanceledException) return@onFailure
                    it.message.run {
                        if (isNullOrEmpty()) onTaskEnded(template, url)
                        else onTaskError(this, template, url)
                    }
                }
            onProcessEnded()
        }
    }

    private fun checkIfAv1HardwareAccelerated(): Boolean {
        if (PreferenceUtil.containsKey(AV1_HARDWARE_ACCELERATED)) {
            return AV1_HARDWARE_ACCELERATED.getBoolean()
        } else {
            val res =
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                    false
                } else {
                    MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
                        info.supportedTypes.any { it.equals("video/av01", ignoreCase = true) } &&
                            info.isHardwareAccelerated
                    }
                }
            AV1_HARDWARE_ACCELERATED.updateBoolean(res)
            return res
        }
    }
}
