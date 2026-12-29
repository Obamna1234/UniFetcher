@file:OptIn(UnstableApi::class)

package com.unifetch.app.ui.page.preview

import androidx.media3.datasource.ResolvingDataSource
import com.unifetch.app.util.StreamPicker
import com.unifetch.app.util.VpnGuard
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException
import androidx.media3.datasource.okhttp.OkHttpDataSource
import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import com.unifetch.app.R
import com.unifetch.app.util.ActivityLog
import com.unifetch.app.util.AppLock
import com.unifetch.app.util.DownloadUtil
import com.unifetch.app.util.FailureReason
import com.unifetch.app.util.PreviewPlan
import com.unifetch.app.util.PreviewPlan.Plan
import com.unifetch.app.util.PreviewPlan.Quality
import com.unifetch.app.util.PROXY
import com.unifetch.app.util.PreferenceUtil.getBoolean
import com.unifetch.app.util.VideoInfo
import com.unifetch.app.util.failureReason
import com.unifetch.app.util.label
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private sealed interface PreviewState {
    data object Loading : PreviewState

    data class Ready(val info: VideoInfo) : PreviewState

    /** "Pause downloads when no VPN is active" is on and the VPN is off: nothing is contacted. */
    data object VpnOff : PreviewState

    /** A proxy is set. The player can't use it, so playing would show the real address. */
    data object ProxyOn : PreviewState

    /** [reason] is null when the video was found but can't be streamed (download still works). */
    data class Failed(val reason: FailureReason?, val playbackFailed: Boolean = false) :
        PreviewState
}

/**
 * Plays [url] without saving anything. Nothing is written to disk: the player has no cache, the
 * info lookup isn't added to history, and the download only starts if the person taps Download.
 */
@Composable
fun PreviewPage(
    url: String,
    onClose: () -> Unit,
    onDownload: () -> Unit,
    onPlayerChanged: (ExoPlayer?) -> Unit,
) {
    val context = LocalContext.current
    var state by remember { mutableStateOf<PreviewState>(PreviewState.Loading) }
    var quality by remember { mutableStateOf(Quality.MEDIUM) }
    // Bumped to look the video up again (a retry, or a fresh address after the old one expired).
    var lookup by remember { mutableIntStateOf(0) }
    var refreshedOnce by remember { mutableStateOf(false) }
    var resumeAt by remember { mutableLongStateOf(0L) }
    // Bumped each time a look-up brings back new info, so playback restarts even if the plan looks the same.
    var infoVersion by remember { mutableIntStateOf(0) }
    val locked by AppLock.locked.collectAsState()

    val player = remember {
        // No cache is set up, so nothing from the video is ever written to disk.
        ExoPlayer.Builder(context).build().also { it.playWhenReady = true }
    }
    DisposableEffect(player) {
        onPlayerChanged(player)
        onDispose {
            onPlayerChanged(null)
            player.release()
        }
    }

    // The same rule as downloads: with "Pause downloads when no VPN is active" on and the VPN off,
    // the preview doesn't contact anything. It starts by itself when the VPN is back.
    val vpnOn by VpnGuard.vpnOn.collectAsState()
    val vpnAllows = !VpnGuard.isRequired() || vpnOn

    LaunchedEffect(url, lookup, vpnAllows) {
        if (PROXY.getBoolean()) {
            state = PreviewState.ProxyOn
            return@LaunchedEffect
        }
        if (!vpnAllows) {
            state = PreviewState.VpnOff
            return@LaunchedEffect
        }
        state = PreviewState.Loading
        val result =
            withContext(Dispatchers.IO) {
                DownloadUtil.fetchVideoInfoFromUrl(
                    url,
                    preferences =
                        DownloadUtil.DownloadPreferences.createFromPreferences()
                            .copy(extractAudio = false),
                )
            }
        result
            .onSuccess { ActivityLog.addForLink("Preview opened", url) }
            .onFailure { ActivityLog.addForLink("Preview failed", url, it.failureReason().name) }
        state =
            result.fold(
                onSuccess = { info ->
                    if (PreviewPlan.choose(info, quality) == null) PreviewState.Failed(null)
                    else PreviewState.Ready(info)
                },
                onFailure = { PreviewState.Failed(it.failureReason()) },
            )
        infoVersion++
    }

    // Start (or restart at the same place) whenever the video or quality changes.
    val ready = state as? PreviewState.Ready
    val plan = remember(ready, quality) { ready?.let { PreviewPlan.choose(it.info, quality) } }
    LaunchedEffect(plan, infoVersion) {
        if (plan == null) {
            player.stop()
            player.clearMediaItems()
        } else {
            player.setMediaSource(mediaSourceFor(plan), resumeAt)
            player.prepare()
        }
    }

    // One fresh look-up if the stream's address expired; then a plain message, never a loop.
    DisposableEffect(player, refreshedOnce) {
        val listener =
            object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    resumeAt = player.currentPosition
                    if (!refreshedOnce) {
                        refreshedOnce = true
                        lookup++
                    } else {
                        state = PreviewState.Failed(FailureReason.NETWORK, playbackFailed = true)
                    }
                }
            }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    // Nothing keeps playing behind the lock screen.
    LaunchedEffect(locked) { if (locked) player.pause() }

    Column(
        modifier =
            Modifier.fillMaxSize()
                .background(Color.Black)
                .statusBarsPadding()
                .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.Outlined.Close, stringResource(R.string.close), tint = Color.White)
            }
            Text(
                text = ready?.info?.title?.takeIf { it.isNotBlank() } ?: stringResource(R.string.preview),
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
        }

        when (val s = state) {
            PreviewState.Loading ->
                CenteredColumn {
                    CircularProgressIndicator()
                    Text(
                        stringResource(R.string.preview_loading),
                        color = Color.White,
                        modifier = Modifier.padding(top = 16.dp),
                    )
                }

            PreviewState.ProxyOn ->
                CenteredColumn {
                    Text(
                        stringResource(R.string.preview_proxy),
                        color = Color.White,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                    )
                }

            PreviewState.VpnOff ->
                CenteredColumn {
                    Text(
                        stringResource(R.string.vpn_paused_title),
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        stringResource(R.string.preview_vpn_off),
                        color = Color.White,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }

            is PreviewState.Failed ->
                CenteredColumn {
                    Text(
                        text =
                            when {
                                s.reason == null -> stringResource(R.string.preview_cant)
                                s.reason == FailureReason.NO_VIDEO_IN_POST ->
                                    stringResource(R.string.reason_no_video_in_post)
                                s.playbackFailed -> stringResource(R.string.preview_play_failed)
                                else -> s.reason.label(context)
                            },
                        color = Color.White,
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (s.reason == FailureReason.NEEDS_LOGIN || s.reason == FailureReason.VIDEO_UNAVAILABLE) {
                        Text(
                            stringResource(R.string.preview_public_only),
                            color = Color.White.copy(alpha = 0.8f),
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    Row(
                        modifier = Modifier.padding(top = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (s.reason != null) {
                            OutlinedButton(
                                onClick = {
                                    refreshedOnce = false
                                    resumeAt = 0L
                                    lookup++
                                }
                            ) {
                                Text(stringResource(R.string.preview_try_again))
                            }
                        }
                        FilledTonalButton(onClick = onDownload) {
                            Icon(Icons.Outlined.FileDownload, null)
                            Text(stringResource(R.string.download), modifier = Modifier.padding(start = 8.dp), maxLines = 1, softWrap = false)
                        }
                    }
                }

            is PreviewState.Ready -> {
                AndroidView(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    factory = { ctx ->
                        PlayerView(ctx).also { view ->
                            view.player = player
                            view.useController = true
                            view.setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                        }
                    },
                )
                val heights = remember(s.info) { PreviewPlan.heights(s.info) }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (heights.size > 1) {
                            // One small button with a menu, so the labels never get squeezed.
                            var menuOpen by remember { mutableStateOf(false) }
                            Box {
                                OutlinedButton(onClick = { menuOpen = true }) {
                                    Text(
                                        stringResource(
                                            R.string.preview_quality,
                                            stringResource(quality.labelRes()),
                                        ),
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                                DropdownMenu(
                                    expanded = menuOpen,
                                    onDismissRequest = { menuOpen = false },
                                ) {
                                    Quality.entries.forEach { q ->
                                        DropdownMenuItem(
                                            text = { Text(stringResource(q.labelRes())) },
                                            onClick = {
                                                menuOpen = false
                                                if (q != quality) {
                                                    resumeAt = player.currentPosition
                                                    quality = q
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    FilledTonalButton(onClick = onDownload) {
                        Icon(Icons.Outlined.FileDownload, null)
                        Text(stringResource(R.string.download), modifier = Modifier.padding(start = 8.dp), maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.CenteredColumn(
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth().weight(1f).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        content = content,
    )
}

private fun Quality.labelRes(): Int =
    when (this) {
        Quality.LOW -> R.string.preview_quality_low
        Quality.MEDIUM -> R.string.preview_quality_medium
        Quality.BEST -> R.string.preview_quality_best
    }

/** The player source for [plan]. Plain HTTPS only, and with no cache, nothing is saved. */
private fun mediaSourceFor(plan: Plan): MediaSource =
    when (plan) {
        is Plan.Single -> sourceOf(plan.stream)
        is Plan.Merged -> MergingMediaSource(sourceOf(plan.video), sourceOf(plan.audio))
    }

private fun sourceOf(stream: PreviewPlan.Stream): MediaSource {
    val userAgent = stream.headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value
    val otherHeaders = stream.headers.filterKeys { !it.equals("User-Agent", true) }
    val http =
        OkHttpDataSource.Factory(guardedClient)
            .setDefaultRequestProperties(otherHeaders)
            .also { if (userAgent != null) it.setUserAgent(userAgent) }
    // Every request (the page's playlist parts too) is checked first: never to this phone or the
    // home network, also not when a public-looking name points there.
    val dataSource = ResolvingDataSource.Factory(http, publicOnly)
    val item = MediaItem.fromUri(stream.url)
    return when (stream.kind) {
        PreviewPlan.Kind.HLS -> HlsMediaSource.Factory(dataSource).createMediaSource(item)
        PreviewPlan.Kind.PROGRESSIVE ->
            ProgressiveMediaSource.Factory(dataSource).createMediaSource(item)
    }
}

/**
 * The preview's own web client. It refuses to talk to this phone or the home network on every hop:
 * names are checked when they are looked up, and every connection (also after a redirect) is checked
 * before a request is sent. A redirect may not change from https to http.
 */
private val guardedClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .followSslRedirects(false)
        .dns(
            object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    Dns.SYSTEM.lookup(hostname).also { found ->
                        if (found.any { StreamPicker.isLocalAddress(it) }) {
                            throw UnknownHostException("Blocked: the name points to a local address")
                        }
                    }
            }
        )
        .addNetworkInterceptor(
            Interceptor { chain ->
            val request = chain.request()
            val route = chain.connection()?.route()
            // Behind a proxy the connection goes to the proxy, which is checked by the person's own setup.
            val peer = if (route?.proxy?.type() == java.net.Proxy.Type.DIRECT) route.socketAddress.address else null
            if (
                request.url.scheme != "https" ||
                    StreamPicker.isLocalAddress(request.url.toString()) ||
                    (peer != null && StreamPicker.isLocalAddress(peer))
            ) {
                throw IOException("Blocked: local address")
            }
            chain.proceed(request)
            }
        )
        .build()
}

private val publicOnly =
    ResolvingDataSource.Resolver { dataSpec ->
        val host = dataSpec.uri.host
        if (host.isNullOrBlank() || StreamPicker.isLocalAddress(dataSpec.uri.toString())) {
            throw IOException("Blocked: local address")
        }
        val addresses = InetAddress.getAllByName(host)
        if (addresses.isEmpty() || addresses.any { StreamPicker.isLocalAddress(it) }) {
            throw IOException("Blocked: the name points to a local address")
        }
        dataSpec
    }
