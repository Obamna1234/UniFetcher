package com.unifetch.app

import com.unifetch.app.util.VpnGuard
import android.annotation.SuppressLint
import android.app.Application
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.core.content.getSystemService
import com.google.android.material.color.DynamicColors
import com.unifetch.app.download.DownloaderV2
import com.unifetch.app.download.DownloaderV2Impl
import com.unifetch.app.ui.page.download.HomePageViewModel
import com.unifetch.app.ui.page.downloadv2.configure.DownloadDialogViewModel
import com.unifetch.app.ui.page.settings.directory.Directory
import com.unifetch.app.ui.page.settings.network.CookiesViewModel
import com.unifetch.app.ui.page.videolist.VideoListViewModel
import com.unifetch.app.util.AUDIO_DIRECTORY
import com.unifetch.app.util.COMMAND_DIRECTORY
import com.unifetch.app.util.DownloadUtil
import com.unifetch.app.util.FileUtil
import com.unifetch.app.util.FileUtil.createEmptyFile
import com.unifetch.app.util.FileUtil.getCookiesFile
import com.unifetch.app.util.FileUtil.getExternalDownloadDirectory
import com.unifetch.app.util.FileUtil.getExternalPrivateDownloadDirectory
import com.unifetch.app.util.NotificationUtil
import com.unifetch.app.util.PreferenceUtil
import com.unifetch.app.util.PreferenceUtil.getString
import com.unifetch.app.util.PreferenceUtil.updateString
import com.unifetch.app.util.SDCARD_URI
import com.unifetch.app.util.UpdateUtil
import com.unifetch.app.util.VIDEO_DIRECTORY
import com.unifetch.app.util.YT_DLP_VERSION
import com.tencent.mmkv.MMKV
import com.yausername.aria2c.Aria2c
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.unifetch.app.util.ActivityLog
import com.unifetch.app.util.AppLock
import com.unifetch.app.util.YtdlpUpdateWorker
import kotlinx.coroutines.CompletableDeferred
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.koin.androidContext
import org.koin.android.ext.koin.androidLogger
import org.koin.core.context.startKoin
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        MMKV.initialize(this)

        startKoin {
            androidLogger()
            androidContext(this@App)
            modules(
                module {
                    single<DownloaderV2> { DownloaderV2Impl(androidContext()) }
                    viewModel { DownloadDialogViewModel(downloader = get()) }
                    viewModel { HomePageViewModel() }
                    viewModel { CookiesViewModel() }
                    viewModel { VideoListViewModel() }
                }
            )
        }

        context = applicationContext
        packageInfo =
            packageManager.run {
                if (Build.VERSION.SDK_INT >= 33)
                    getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
                else getPackageInfo(packageName, 0)
            }
        applicationScope = CoroutineScope(SupervisorJob())
        DynamicColors.applyToActivitiesIfAvailable(this)

        clipboard = getSystemService()!!
        connectivityManager = getSystemService()!!

        applicationScope.launch((Dispatchers.IO)) {
            try {
                YoutubeDL.init(this@App)
                FFmpeg.init(this@App)
                Aria2c.init(this@App)
                ytdlpReady.complete(Unit)
                DownloadUtil.getCookiesContentFromDatabase().getOrNull()?.let {
                    FileUtil.writeContentToFile(it, getCookiesFile())
                }
                UpdateUtil.deleteOutdatedApk()
            } catch (th: Throwable) {
                withContext(Dispatchers.Main) { startCrashReportActivity(th) }
            }
        }

        videoDownloadDir = VIDEO_DIRECTORY.getString(getExternalDownloadDirectory().absolutePath)

        audioDownloadDir = AUDIO_DIRECTORY.getString(File(videoDownloadDir, "Audio").absolutePath)
        if (!PreferenceUtil.containsKey(COMMAND_DIRECTORY)) {
            COMMAND_DIRECTORY.updateString(videoDownloadDir)
        }
        if (Build.VERSION.SDK_INT >= 26) NotificationUtil.createNotificationChannel()
        YtdlpUpdateWorker.schedule(this)
        VpnGuard.init(this)
        // Last: reading settings loads the database code, which needs context and applicationScope.
        AppLock.init(this)
        ActivityLog.init(this)
        ActivityLog.add("App opened", runCatching { getVersionReport() }.getOrDefault(""))

        Thread.setDefaultUncaughtExceptionHandler { _, e -> startCrashReportActivity(e) }
    }

    private fun startCrashReportActivity(th: Throwable) {
        th.printStackTrace()
        // Kept so it can be copied later from Settings → Troubleshooting.
        ActivityLog.saveCrash(runCatching { getVersionReport() }.getOrDefault("") + "\n" + th.stackTraceToString())
        startActivity(
            Intent(this, CrashReportActivity::class.java)
                .setAction("$packageName.error_report")
                .apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    putExtra("error_report", getVersionReport() + "\n" + th.stackTraceToString())
                }
        )
    }

    companion object {
        lateinit var clipboard: ClipboardManager
        lateinit var videoDownloadDir: String
        lateinit var audioDownloadDir: String
        lateinit var applicationScope: CoroutineScope

        /** Completes once yt-dlp, FFmpeg and aria2c are set up at startup. */
        val ytdlpReady = CompletableDeferred<Unit>()
        lateinit var connectivityManager: ConnectivityManager
        lateinit var packageInfo: PackageInfo

        var isServiceRunning = false

        private val connection =
            object : ServiceConnection {
                override fun onServiceConnected(className: ComponentName, service: IBinder) {
                    val binder = service as DownloadService.DownloadServiceBinder
                    downloadService = binder.getService()
                    isServiceRunning = true
                }

                override fun onServiceDisconnected(arg0: ComponentName) {
                    downloadService = null
                }
            }

        private var downloadService: DownloadService? = null

        /**
         * Called when the app comes back on screen: if Android refused the download notification
         * earlier (the app was in the background), show it now.
         */
        fun ensureServiceForeground() {
            if (isServiceRunning) downloadService?.ensureForeground()
        }

        /** True from the moment the service is asked for, not only once it has connected. */
        private var serviceBound = false

        /** Who currently needs the service kept alive (the download queue, the share screen...). */
        private val serviceNeeds = HashSet<String>()

        /**
         * Says whether [who] needs the download service. It runs while anyone needs it, so one
         * part of the app finishing can't stop it under another part that is still downloading.
         *
         * Android 12+ only lets the service start while the app is on screen, so the share screen
         * asks for it as soon as it opens and keeps it until the download has taken over.
         */
        fun setServiceNeeded(who: String, needed: Boolean) {
            synchronized(serviceNeeds) {
                if (needed) serviceNeeds.add(who) else serviceNeeds.remove(who)
                if (serviceNeeds.isEmpty()) stopService() else startService()
            }
        }

        private fun startService() {
            if (serviceBound) return
            runCatching {
                    Intent(context.applicationContext, DownloadService::class.java).also { intent ->
                        serviceBound =
                            context.applicationContext.bindService(
                                intent,
                                connection,
                                Context.BIND_AUTO_CREATE,
                            )
                    }
                }
                .onFailure { it.printStackTrace() }
        }

        private fun stopService() {
            if (!serviceBound) return
            try {
                serviceBound = false
                isServiceRunning = false
                downloadService = null
                context.applicationContext.run { unbindService(connection) }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        val privateDownloadDir: String
            get() =
                getExternalPrivateDownloadDirectory().run {
                    createEmptyFile(".nomedia")
                    absolutePath
                }

        fun updateDownloadDir(uri: Uri, directoryType: Directory) {
            when (directoryType) {
                Directory.AUDIO -> {
                    val path = FileUtil.getRealPath(uri)
                    audioDownloadDir = path
                    PreferenceUtil.encodeString(AUDIO_DIRECTORY, path)
                }

                Directory.VIDEO -> {
                    val path = FileUtil.getRealPath(uri)
                    videoDownloadDir = path
                    PreferenceUtil.encodeString(VIDEO_DIRECTORY, path)
                }

                Directory.CUSTOM_COMMAND -> {
                    val path = FileUtil.getRealPath(uri)
                }

                Directory.SDCARD -> {
                    context.contentResolver?.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                    )
                    PreferenceUtil.encodeString(SDCARD_URI, uri.toString())
                }
            }
        }

        fun getVersionReport(): String {
            val versionName = packageInfo.versionName
            val page = packageInfo
            val versionCode =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    packageInfo.longVersionCode
                } else {
                    packageInfo.versionCode.toLong()
                }
            val release =
                if (Build.VERSION.SDK_INT >= 30) {
                    Build.VERSION.RELEASE_OR_CODENAME
                } else {
                    Build.VERSION.RELEASE
                }
            return StringBuilder()
                .append("App version: $versionName ($versionCode)\n")
                .append("Device information: Android $release (API ${Build.VERSION.SDK_INT})\n")
                .append("Supported ABIs: ${Build.SUPPORTED_ABIS.contentToString()}\n")
                .append("Yt-dlp version: ${YT_DLP_VERSION.getString()}\n")
                .toString()
        }

        fun isFDroidBuild(): Boolean = BuildConfig.FLAVOR == "fdroid"

        fun isDebugBuild(): Boolean = BuildConfig.DEBUG

        @SuppressLint("StaticFieldLeak") lateinit var context: Context
    }
}
