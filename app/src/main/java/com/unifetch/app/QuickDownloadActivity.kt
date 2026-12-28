package com.unifetch.app

import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.unifetch.app.ui.common.LocalDarkTheme
import com.unifetch.app.ui.common.SettingsProvider
import com.unifetch.app.ui.page.lock.AppLockGate
import com.unifetch.app.ui.page.downloadv2.configure.Config
import com.unifetch.app.ui.page.downloadv2.configure.DownloadDialog
import com.unifetch.app.ui.page.downloadv2.configure.DownloadDialogViewModel
import com.unifetch.app.ui.page.downloadv2.configure.DownloadDialogViewModel.Action
import com.unifetch.app.ui.page.downloadv2.configure.DownloadDialogViewModel.SelectionState
import com.unifetch.app.ui.page.downloadv2.configure.FormatPage
import com.unifetch.app.ui.page.downloadv2.configure.PlaylistSelectionPage
import com.unifetch.app.ui.theme.SealTheme
import com.unifetch.app.util.DownloadUtil
import com.unifetch.app.util.PreferenceUtil
import com.unifetch.app.util.isWebLink
import com.unifetch.app.util.matchAllUrlsFromSharedText
import com.unifetch.app.util.setLanguage
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import com.unifetch.app.download.DownloaderV2
import com.unifetch.app.download.SERVICE_NEED_QUEUE
import org.koin.android.ext.android.get
import org.koin.androidx.viewmodel.ext.android.getViewModel

private const val TAG = "QuickDownloadActivity"

class QuickDownloadActivity : ComponentActivity() {
    private var sharedUrlsCached: List<String> = emptyList()

    private fun Intent.getSharedURLs(): List<String>? {
        val intent = this

        return when (intent.action) {
            Intent.ACTION_VIEW -> {
                intent.dataString?.takeIf(::isWebLink)?.let { listOf(it) }
            }

            Intent.ACTION_SEND -> {
                intent.getStringExtra(Intent.EXTRA_TEXT)?.let { sharedContent ->
                    intent.removeExtra(Intent.EXTRA_TEXT)
                    matchAllUrlsFromSharedText(sharedContent)
                }
            }

            else -> {
                null
            }
        }
    }

    @OptIn(ExperimentalMaterial3WindowSizeClassApi::class, ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent.getSharedURLs()?.takeIf { it.isNotEmpty() }?.let { sharedUrlsCached = it }

        if (sharedUrlsCached.isEmpty()) {
            finish()
        }

        // Asked for while this screen is visible: Android 12+ refuses once the app is off screen,
        // which is where a shared link's download would otherwise start (see onDestroy).
        App.setServiceNeeded(SERVICE_NEED_SHARE, true)

        enableEdgeToEdge()

        window.run {
            setBackgroundDrawable(ColorDrawable(0))
            setLayout(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            } else {
                setType(WindowManager.LayoutParams.TYPE_SYSTEM_ALERT)
            }
        }

        if (Build.VERSION.SDK_INT < 33) {
            runBlocking { setLanguage(PreferenceUtil.getLocaleFromPreference()) }
        }

        val viewModel: DownloadDialogViewModel = getViewModel()
        viewModel.postAction(Action.ShowSheet(sharedUrlsCached))

        setContent {
            SettingsProvider(calculateWindowSizeClass(this).widthSizeClass) {
                SealTheme(
                    darkTheme = LocalDarkTheme.current.isDarkTheme(),
                    isHighContrastModeEnabled = LocalDarkTheme.current.isHighContrastModeEnabled,
                ) {
                    AppLockGate(onBackWhileLocked = { finish() }) {
                    var preferences by remember {
                        mutableStateOf(DownloadUtil.DownloadPreferences.createFromPreferences())
                    }

                    val sheetValue = viewModel.sheetValueFlow.collectAsStateWithLifecycle().value

                    val state = viewModel.sheetStateFlow.collectAsStateWithLifecycle().value

                    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

                    val selectionState =
                        viewModel.selectionStateFlow.collectAsStateWithLifecycle().value

                    var showDialog by remember { mutableStateOf(false) }

                    LaunchedEffect(sheetValue, selectionState) {
                        if (sheetValue == DownloadDialogViewModel.SheetValue.Expanded) {
                            showDialog = true
                        } else if (sheetValue == DownloadDialogViewModel.SheetValue.Hidden) {
                            launch { sheetState.hide() }
                                .invokeOnCompletion {
                                    showDialog = false
                                    if (selectionState == SelectionState.Idle) {
                                        this@QuickDownloadActivity.finish()
                                    }
                                }
                        }
                    }

                    if (showDialog) {
                        DownloadDialog(
                            state = state,
                            sheetState = sheetState,
                            config = Config(),
                            preferences = preferences,
                            onPreferencesUpdate = { preferences = it },
                            onActionPost = { viewModel.postAction(it) },
                        )
                    }

                    when (selectionState) {
                        is SelectionState.FormatSelection ->
                            FormatPage(
                                state = selectionState,
                                onDismissRequest = {
                                    viewModel.postAction(Action.Reset)
                                    this.finish()
                                },
                            )

                        SelectionState.Idle -> {}
                        is SelectionState.PlaylistSelection -> {
                            PlaylistSelectionPage(
                                state = selectionState,
                                onDismissRequest = {
                                    viewModel.postAction(Action.Reset)
                                    this.finish()
                                },
                            )
                        }
                    }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        // Hand the service over to the download queue before letting go of it, so there is no
        // moment in which nobody needs it and it stops under a download that is just starting.
        val downloader: DownloaderV2 = get()
        if (downloader.hasUnfinished()) App.setServiceNeeded(SERVICE_NEED_QUEUE, true)
        App.setServiceNeeded(SERVICE_NEED_SHARE, false)
    }

    private companion object {
        const val SERVICE_NEED_SHARE = "share-screen"
    }
}
