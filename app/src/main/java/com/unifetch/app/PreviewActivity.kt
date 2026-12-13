package com.unifetch.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.media3.exoplayer.ExoPlayer
import com.unifetch.app.ui.common.LocalDarkTheme
import com.unifetch.app.ui.common.SettingsProvider
import com.unifetch.app.ui.page.lock.AppLockGate
import com.unifetch.app.ui.page.preview.PreviewPage
import com.unifetch.app.ui.theme.SealTheme
import com.unifetch.app.util.PreferenceUtil
import com.unifetch.app.util.setLanguage
import kotlinx.coroutines.runBlocking

/**
 * Preview before download: plays a link's video straight from the site without saving anything
 * (no cache, no history, no files). Opened from the download screen's Preview button.
 *
 * The app lock and "hide from recents and screenshots" apply here like on every other screen
 * (see AppLock).
 */
class PreviewActivity : ComponentActivity() {

    private var player: ExoPlayer? = null

    @OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent.getStringExtra(EXTRA_URL)?.trim()
        if (url.isNullOrEmpty()) {
            finish()
            return
        }

        enableEdgeToEdge()

        if (android.os.Build.VERSION.SDK_INT < 33) {
            runBlocking { setLanguage(PreferenceUtil.getLocaleFromPreference()) }
        }

        setContent {
            SettingsProvider(calculateWindowSizeClass(this).widthSizeClass) {
                SealTheme(
                    darkTheme = LocalDarkTheme.current.isDarkTheme(),
                    isHighContrastModeEnabled = LocalDarkTheme.current.isHighContrastModeEnabled,
                ) {
                    AppLockGate(onBackWhileLocked = { finish() }) {
                        PreviewPage(
                            url = url,
                            onClose = { finish() },
                            onDownload = { startActivity(downloadIntent(this, url)) },
                            onPlayerChanged = { player = it },
                        )
                    }
                }
            }
        }
    }

    /** Nothing keeps playing in the background or behind the lock screen. */
    override fun onStop() {
        super.onStop()
        player?.pause()
    }

    companion object {
        private const val EXTRA_URL = "url"

        fun start(context: Context, url: String) {
            context.startActivity(
                Intent(context, PreviewActivity::class.java).putExtra(EXTRA_URL, url)
            )
        }

        /** The same screen the share sheet opens, so Download works exactly as usual. */
        private fun downloadIntent(context: Context, url: String): Intent =
            Intent(context, QuickDownloadActivity::class.java)
                .setAction(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, url)
    }
}
