package com.unifetch.app.util

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import com.unifetch.app.App
import com.unifetch.app.App.Companion.context
import com.unifetch.app.R
import com.unifetch.app.util.FileUtil.getFileProvider
import com.unifetch.app.util.PreferenceUtil.getInt
import com.unifetch.app.util.PreferenceUtil.updateLong
import com.yausername.youtubedl_android.YoutubeDL
import java.io.File
import java.util.regex.Pattern
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody

object UpdateUtil {

    private const val OWNER = "Obamna1234"
    private const val REPO = "UniFetcher"
    private const val ARM64 = "arm64-v8a"
    private const val ARM32 = "armeabi-v7a"
    private const val X86 = "x86"
    private const val X64 = "x86_64"
    private const val TAG = "UpdateUtil"

    private val client = OkHttpClient()
    private val requestForLatestRelease =
        Request.Builder()
            .url("https://api.github.com/repos/${OWNER}/${REPO}/releases/latest")
            .build()

    private val requestForReleases =
        Request.Builder().url("https://api.github.com/repos/${OWNER}/${REPO}/releases").build()

    private const val ytdlpNightlyBuildRelease =
        "https://api.github.com/repos/yt-dlp/yt-dlp-nightly-builds/releases/latest"

    private val jsonFormat = Json { ignoreUnknownKeys = true }

    /**
     * The "check now" button: checks the chosen channel and installs a newer yt-dlp right away
     * (ignoring the automatic update setting). Throws if the check or update failed.
     */
    suspend fun updateYtDlp(): YoutubeDL.UpdateStatus =
        withContext(Dispatchers.IO) {
            when (YtdlpUpdateManager.checkAndUpdate(YtdlpUpdateManager.Trigger.MANUAL)) {
                YtdlpUpdateManager.Result.UPDATED -> YoutubeDL.UpdateStatus.DONE
                YtdlpUpdateManager.Result.UP_TO_DATE -> YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE
                YtdlpUpdateManager.Result.BUSY ->
                    throw IllegalStateException(context.getString(R.string.ytdlp_update_busy))
                else -> throw IllegalStateException("yt-dlp update check failed")
            }
        }

    private fun getLatestRelease(): Release =
        (client.newCall(requestForReleases).execute().body ?: throw Exception("empty response")).use {
            val releaseList = jsonFormat.decodeFromString<List<Release>>(it.string())
            val stable = UPDATE_CHANNEL.getInt() == STABLE
            val latestRelease =
                releaseList
                    .filter { if (stable) it.name.toVersion() is Version.Stable else true }
                    .maxByOrNull { it.name.toVersion() } ?: throw Exception("null response")
            latestRelease
        }

    fun checkForUpdate(context: Context = App.context): Release? {
        val currentVersion = context.getCurrentVersion()
        val latestRelease = getLatestRelease()
        val latestVersion = latestRelease.name.toVersion()
        return if (currentVersion < latestVersion) latestRelease else null
    }

    private fun Context.getCurrentVersion(): Version =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager
                .getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
                .versionName
                .toVersion()
        } else {
            packageManager.getPackageInfo(packageName, 0).versionName.toVersion()
        }

    private fun Context.getLatestApk() = File(getExternalFilesDir("apk"), "latest.apk")

    /**
     * Compares the signing certificate(s) of a downloaded APK against the signing
     * certificate(s) of the currently installed app.
     *
     * Returns true when they provably match, false when they provably differ, and null
     * when it cannot be determined (e.g. the archive can't be read on this device/API).
     * Callers treat null as "proceed" so a legitimate update is never blocked by this
     * check — Android's package installer still enforces same-signer on update as the
     * backstop. A definite mismatch (false) is the only case we refuse.
     */
    private fun Context.apkSignerMatchesInstalled(apkPath: String): Boolean? =
        runCatching {
            val pm = packageManager
            fun PackageManager.signatures(archivePath: String?): Set<String>? {
                val info =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        val flags = PackageManager.GET_SIGNING_CERTIFICATES
                        if (archivePath != null) getPackageArchiveInfo(archivePath, flags)
                        else getPackageInfo(packageName, flags)
                    } else {
                        @Suppress("DEPRECATION") val flags = PackageManager.GET_SIGNATURES
                        if (archivePath != null) getPackageArchiveInfo(archivePath, flags)
                        else getPackageInfo(packageName, flags)
                    } ?: return null
                val sigs =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        val si = info.signingInfo ?: return null
                        (if (si.hasMultipleSigners()) si.apkContentsSigners
                        else si.signingCertificateHistory) ?: return null
                    } else {
                        @Suppress("DEPRECATION") val s = info.signatures
                        s ?: return null
                    }
                return sigs.map { it.toCharsString() }.toSet().ifEmpty { null }
            }

            val installed = pm.signatures(null) ?: return@runCatching null
            val downloaded = pm.signatures(apkPath) ?: return@runCatching null
            // Match if the two sets intersect (covers key-rotation history).
            installed.any { it in downloaded }
        }.getOrNull()

    fun installLatestApk(context: Context = App.context) =
        context.run {
            kotlin
                .runCatching {
                    if (apkSignerMatchesInstalled(getLatestApk().absolutePath) == false) {
                        Log.e(TAG, "Refusing to install update: APK signer does not match installed app")
                        ToastUtil.makeToast(R.string.app_update_failed)
                        return@runCatching
                    }
                    val contentUri =
                        FileProvider.getUriForFile(this, getFileProvider(), getLatestApk())
                    val intent =
                        Intent(Intent.ACTION_VIEW).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            setDataAndType(contentUri, "application/vnd.android.package-archive")
                        }
                    startActivity(intent)
                }
                .onFailure { throwable: Throwable ->
                    throwable.printStackTrace()
                    ToastUtil.makeToast(R.string.app_update_failed)
                }
        }

    suspend fun deleteOutdatedApk(context: Context = App.context) =
        context.runCatching {
            val apkFile = getLatestApk()
            if (apkFile.exists()) {
                val apkVersion =
                    context.packageManager
                        .getPackageArchiveInfo(apkFile.absolutePath, 0)
                        ?.versionName
                        .toVersion()
                if (apkVersion <= context.getCurrentVersion()) {
                    apkFile.delete()
                }
            }
        }

    suspend fun downloadApk(
        context: Context = App.context,
        release: Release,
    ): Flow<DownloadStatus> =
        withContext(Dispatchers.IO) {
            val apkVersion =
                context.packageManager
                    .getPackageArchiveInfo(context.getLatestApk().absolutePath, 0)
                    ?.versionName
                    .toVersion()

            Log.d(TAG, apkVersion.toString())

            val abiList = Build.SUPPORTED_ABIS
            val preferredArch = abiList.firstOrNull() ?: return@withContext emptyFlow()

            val apkName =
                UpdateRules.chooseApk(release.assets.orEmpty().mapNotNull { it.name }, preferredArch)
                    ?: return@withContext emptyFlow()
            val apk = release.assets?.find { it.name == apkName }
            val url = apk?.browserDownloadUrl
            val size = apk?.size?.toLong() ?: 0L
            if (!UpdateRules.isAllowedApkUrl(url) || size !in 1..UpdateRules.MAX_APK_BYTES) {
                Log.e(TAG, "Refusing to download the update: unexpected address or size")
                return@withContext emptyFlow()
            }

            try {
                val sha256 =
                    publishedSha256(release, apkName) ?: return@withContext emptyFlow()
                val file = context.getLatestApk()
                // A copy downloaded earlier is used only if it is exactly the published file.
                if (apkVersion >= release.name.toVersion() && UpdateRules.sha256(file) == sha256) {
                    return@withContext flow<DownloadStatus> {
                        emit(DownloadStatus.Finished(file))
                    }
                }
                file.delete()
                val response = client.newCall(Request.Builder().url(url!!).build()).execute()
                if (!response.isSuccessful || !UpdateRules.isAllowedFinalUrl(response.request.url.toString())) {
                    response.close()
                    return@withContext emptyFlow()
                }
                val responseBody = response.body ?: return@withContext emptyFlow()
                return@withContext responseBody.downloadFileWithProgress(file, size, sha256)
            } catch (e: Exception) {
                e.printStackTrace()
            }
            emptyFlow()
        }

    /** The SHA-256 the release publishes for [apkName], or null. */
    private fun publishedSha256(release: Release, apkName: String): String? {
        val url = release.assets?.find { it.name == UpdateRules.CHECKSUMS }?.browserDownloadUrl
        if (url == null || !url.startsWith(UpdateRules.DOWNLOAD_PREFIX)) return null
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful || !UpdateRules.isAllowedFinalUrl(response.request.url.toString())) {
                return null
            }
            val bytes = java.io.ByteArrayOutputStream()
            val input = response.body?.byteStream() ?: return null
            UpdateRules.copyCapped(input, bytes, UpdateRules.MAX_CHECKSUM_BYTES)
            return UpdateRules.sha256For(bytes.toString("UTF-8"), apkName)
        }
    }

    private fun ResponseBody.downloadFileWithProgress(
        saveFile: File,
        size: Long,
        sha256: String,
    ): Flow<DownloadStatus> =
        flow {
                emit(DownloadStatus.Progress(0))

                val part = File(saveFile.path + ".part")
                try {
                    byteStream().use { inputStream ->
                        part.outputStream().use { outputStream ->
                            val data = ByteArray(8_192)
                            var progressBytes = 0L

                            while (true) {
                                val bytes = inputStream.read(data)

                                if (bytes == -1) {
                                    break
                                }

                                progressBytes += bytes
                                if (progressBytes > size) throw Exception("too many bytes")
                                outputStream.write(data, 0, bytes)
                                emit(
                                    DownloadStatus.Progress(
                                        percent = ((progressBytes * 100) / size).toInt()
                                    )
                                )
                            }

                            if (progressBytes < size) throw Exception("missing bytes")
                        }
                    }
                    if (UpdateRules.sha256(part) != sha256) throw Exception("checksum mismatch")
                    if (!part.renameTo(saveFile)) throw Exception("couldn't save the update")

                    emit(DownloadStatus.Finished(saveFile))
                } finally {
                    part.delete()
                }
            }
            .flowOn(Dispatchers.IO)
            .distinctUntilChanged()

    @Serializable
    data class Release(
        @SerialName("html_url") val htmlUrl: String? = null,
        @SerialName("tag_name") val tagName: String? = null,
        val name: String? = null,
        val draft: Boolean? = null,
        @SerialName("prerelease") val preRelease: Boolean? = null,
        @SerialName("created_at") val createdAt: String? = null,
        @SerialName("published_at") val publishedAt: String? = null,
        val assets: List<AssetsItem>? = null,
        val body: String? = null,
    )

    @Serializable
    data class AssetsItem(
        val name: String? = null,
        @SerialName("content_type") val contentType: String? = null,
        val size: Int? = null,
        @SerialName("download_count") val downloadCount: Int? = null,
        @SerialName("created_at") val createdAt: String? = null,
        @SerialName("updated_at") val updatedAt: String? = null,
        @SerialName("browser_download_url") val browserDownloadUrl: String? = null,
    )

    sealed class DownloadStatus {
        object NotYet : DownloadStatus()

        data class Progress(val percent: Int) : DownloadStatus()

        data class Finished(val file: File) : DownloadStatus()
    }

    private val pattern = Pattern.compile("""v?(\d+)\.(\d+)\.(\d+)(-(\w+)\.(\d+))?""")
    private val EMPTY_VERSION = Version.Stable()

    fun String?.toVersion(): Version =
        this?.run {
            val matcher = pattern.matcher(this)
            if (matcher.find()) {
                val major = matcher.group(1)?.toInt() ?: 0
                val minor = matcher.group(2)?.toInt() ?: 0
                val patch = matcher.group(3)?.toInt() ?: 0
                val buildNumber = matcher.group(6)?.toInt() ?: 0
                when (matcher.group(5)) {
                    "alpha" -> Version.Alpha(major, minor, patch, buildNumber)
                    "beta" -> Version.Beta(major, minor, patch, buildNumber)
                    "rc" -> Version.ReleaseCandidate(major, minor, patch, buildNumber)
                    else -> Version.Stable(major, minor, patch)
                }
            } else EMPTY_VERSION
        } ?: EMPTY_VERSION

    sealed class Version(val major: Int, val minor: Int, val patch: Int, val build: Int = 0) :
        Comparable<Version> {
        companion object {
            // private const val ABI = 1L
            private const val BUILD = 10L
            private const val VARIANT = 100L
            private const val PATCH = 10_000L
            private const val MINOR = 1_000_000L
            private const val MAJOR = 100_000_000L

            private const val STABLE = VARIANT * 4
            private const val ALPHA = VARIANT * 1
            private const val BETA = VARIANT * 2
            private const val RELEASE_CANDIDATE = VARIANT * 3
        }

        abstract fun toVersionName(): String

        abstract fun toNumber(): Long

        class Alpha(
            versionMajor: Int = 0,
            versionMinor: Int = 0,
            versionPatch: Int = 0,
            versionBuild: Int = 0,
        ) : Version(versionMajor, versionMinor, versionPatch, versionBuild) {
            override fun toVersionName(): String = "${major}.${minor}.${patch}-alpha.$build"

            override fun toNumber(): Long =
                major * MAJOR + minor * MINOR + patch * PATCH + build * BUILD + ALPHA
        }

        class Beta(versionMajor: Int, versionMinor: Int, versionPatch: Int, versionBuild: Int) :
            Version(versionMajor, versionMinor, versionPatch, versionBuild) {
            override fun toVersionName(): String = "${major}.${minor}.${patch}-beta.$build"

            override fun toNumber(): Long =
                major * MAJOR + minor * MINOR + patch * PATCH + build * BUILD + BETA
        }

        class ReleaseCandidate(
            versionMajor: Int,
            versionMinor: Int,
            versionPatch: Int,
            versionBuild: Int,
        ) : Version(versionMajor, versionMinor, versionPatch, versionBuild) {
            override fun toVersionName(): String = "${major}.${minor}.${patch}-rc.$build"

            override fun toNumber(): Long =
                major * MAJOR + minor * MINOR + patch * PATCH + build * BUILD + RELEASE_CANDIDATE
        }

        class Stable(versionMajor: Int = 0, versionMinor: Int = 0, versionPatch: Int = 0) :
            Version(versionMajor, versionMinor, versionPatch) {
            override fun toVersionName(): String = "${major}.${minor}.${patch}"

            override fun toNumber(): Long =
                major * MAJOR + minor * MINOR + patch * PATCH + build * BUILD + STABLE
            // Prioritize stable versions

        }

        override operator fun compareTo(other: Version): Int =
            this.toNumber().compareTo(other.toNumber())
    }
}
