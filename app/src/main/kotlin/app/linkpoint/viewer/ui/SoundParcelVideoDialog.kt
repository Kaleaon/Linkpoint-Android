package app.linkpoint.viewer.ui

import androidx.annotation.OptIn
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import app.linkpoint.core.audio.MediaFilterSource
import app.linkpoint.core.audio.StreamUrlResolver
import app.linkpoint.viewer.LocalizedContextProvider
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.media.CastMediaSource
import app.linkpoint.viewer.media.MediaPlayerRole
import app.linkpoint.viewer.media.PreCastValidationResult
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus

@OptIn(UnstableApi::class)
@Composable
internal fun ParcelVideoPlayerDialog(
    host: ViewerHost,
    url: String,
    volume: Float,
    onDismiss: () -> Unit,
    initialErrorMessage: String? = null,
) {
    val ctx = LocalContext.current
    val activeGridCacheKey by host.activeGridCacheKey.collectAsStateWithLifecycle()
    val streamingCacheGeneration by host.streamingCacheGeneration.collectAsStateWithLifecycle()
    val castState by host.castCoordinator.routeState.collectAsStateWithLifecycle()
    var errorMessage by remember(url, activeGridCacheKey, streamingCacheGeneration, initialErrorMessage) {
        mutableStateOf(initialErrorMessage)
    }
    LaunchedEffect(Unit) {
        host.castCoordinator.initializeIfAvailable()
    }
    val openCastPicker = rememberCastRoutePickerLauncher(
        isConnected = castState.isConnected,
        onEnsureInitialized = { host.castCoordinator.initializeIfAvailable() },
    )
    val exo =
        remember(url, activeGridCacheKey, streamingCacheGeneration) {
            val dsFactory =
                host.streamingCache.buildMediaDataSourceFactory(
                    "Linkpoint-Android/2.0 (SecondLife; ExoPlayer/Media3)",
                )
            host.mediaPlayerFactory
                .createPlayer(
                    context = ctx,
                    role = MediaPlayerRole.VIDEO_OVERLAY,
                    dataSourceFactory = dsFactory,
                ).apply {
                    this.volume = volume.coerceIn(0f, 1f)
                    addListener(
                        object : Player.Listener {
                            override fun onPlayerError(error: PlaybackException) {
                                var cur: Throwable? = error
                                var code: Int? = null
                                while (cur != null) {
                                    if (cur is HttpDataSource.InvalidResponseCodeException) {
                                        code = cur.responseCode
                                        break
                                    }
                                    cur = cur.cause
                                }
                                errorMessage =
                                    if (code != null) {
                                        LocalizedContextProvider.wrap(ctx).getString(
                                            R.string.world_sound_video_stream_unavailable_http,
                                            code,
                                        )
                                    } else {
                                        LocalizedContextProvider.wrap(ctx).getString(
                                            R.string.world_sound_video_playback_error,
                                            error.errorCodeName,
                                        )
                                    }
                            }
                        },
                    )
                    setMediaItem(MediaItem.fromUri(url.toUri()))
                    playWhenReady = !castState.isConnected
                    prepare()
                }
        }
    LaunchedEffect(castState.isConnected, url) {
        if (castState.isConnected) {
            exo.playWhenReady = false
            exo.pause()
            val result = host.castCoordinator.castMedia(
                rawUrl = url,
                source = CastMediaSource.PARCEL_VIDEO,
                isVideo = true,
                domainFilterEvaluator = { candidate ->
                    host.evaluateMediaDomain(candidate, MediaFilterSource.PARCEL_MEDIA)
                },
            )
            if (result is PreCastValidationResult.Rejected) {
                errorMessage = result.detail ?: result.reason.name
            }
        }
    }
    BindExoPlayerOverlayAudio(
        player = exo,
        targetVolume = volume,
        audioFocusCoordinator = host.audioFocusCoordinator,
    )
    DisposableEffect(exo) {
        onDispose {
            if (host.mediaPlayerFactory.unregisterIfActive(exo)) {
                val _ = runCatching { exo.stop() }
                val _ = runCatching { exo.clearMediaItems() }
                val _ = runCatching { exo.release() }
            }
        }
    }
    ThemedDialog(
        title = stringResource(R.string.world_sound_parcel_video_stream_title),
        subtitle = url,
        onDismissRequest = onDismiss,
        scrollableBody = false,
        maxWidth = 640.dp,
        applyReadingMeasure = false,
        modifier = Modifier.testTag("parcel_video_dialog"),
        dismissButton = {
            CastRouteButton(
                castState = castState,
                onClick = openCastPicker,
                testTag = "parcel_video_cast_button",
            )
        },
        confirmButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
            ) {
                Text(stringResource(R.string.world_sound_close_player))
            }
        },
    ) {
        errorMessage?.let { err ->
            Text(
                text = err,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier =
                Modifier
                    .padding(bottom = LocalLinkpointDensity.current.menuItemVerticalPadding)
                    .linkpointPoliteStatus(),
            )
        }
        if (castState.isConnected) {
            ActiveCastRouteStrip(
                castState = castState,
                onTogglePlayPause = { host.castCoordinator.togglePlayPauseRemote() },
                onStop = { host.castCoordinator.stopRemote() },
                onVolumeChange = { host.castCoordinator.setRemoteVolume(it) },
                onDisconnect = { host.castCoordinator.disconnect() },
                testTagPrefix = "parcel_video_cast_strip",
            )
        } else {
            val useCompactUnifiedScroll = LocalCompactChromeUnifiedScroll.current
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (!useCompactUnifiedScroll) Modifier.weight(1f, fill = false) else Modifier)
                    .testTag("parcel_video_player_container"),
                contentAlignment = Alignment.Center,
            ) {
                val aspectRatio = 16f / 9f
                val boundedWidth = if (constraints.hasBoundedHeight && maxHeight > 0.dp) {
                    minOf(maxWidth, maxHeight * aspectRatio)
                } else {
                    minOf(maxWidth, 240.dp * aspectRatio)
                }
                AndroidView(
                    factory = { context ->
                        inflateTexturePlayerView(context).apply {
                            player = exo
                            useController = true
                        }
                    },
                    update = { view ->
                        if (view.player !== exo) {
                            view.player = exo
                        }
                    },
                    onRelease = { view ->
                        view.player = null
                    },
                    modifier =
                    Modifier
                        .width(boundedWidth)
                        .aspectRatio(aspectRatio)
                        .testTag("parcel_video_player_view"),
                )
            }
        }
    }
}

internal fun validatedExternalParcelMediaUrl(url: String): String? {
    val trimmed = url.trim()
    return if (StreamUrlResolver.isPlayableHttpUrl(trimmed)) trimmed else null
}

internal fun isLikelyVideoUrl(
    url: String,
    mime: String,
): Boolean {
    val m = mime.lowercase()
    val u = url.lowercase()
    return m.startsWith("video/") ||
        u.endsWith(".mp4") || u.endsWith(".webm") || u.endsWith(".m3u8") || u.endsWith(".mov") || u.endsWith(".mkv")
}
