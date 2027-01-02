package app.linkpoint.viewer.ui

import android.annotation.SuppressLint
import android.content.Context
import android.view.LayoutInflater
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import app.linkpoint.core.audio.MediaDomainEvaluation
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.AppAudioFocusCoordinator
import app.linkpoint.viewer.data.GridWebViewStorageManager
import app.linkpoint.viewer.input.TextInputFocusController
import app.linkpoint.viewer.locale.WebViewLocaleGuard
import app.linkpoint.viewer.media.MediaPlayerRole
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocalWorldInputController
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.WorldTextInputFocusViewBinding
import app.linkpoint.viewer.ui.components.applyThemedWebViewSurface
import app.linkpoint.viewer.ui.components.attachWorldTextInputFocusLease
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import okhttp3.Dns

@Composable
internal fun TransportCircleButton(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
    testTag: String,
    stateDescription: String? = null,
    playInteractionSound: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val stateTokens = rememberThemedControlStateTokens()
    ThemedClickableSurface(
        onClick = onClick,
        enabled = enabled,
        playInteractionSound = playInteractionSound,
        shape = LocalLinkpointLook.current.buttonShape,
        color = if (enabled) cs.surfaceContainerHigh else stateTokens.filledTonalIconButtonDisabledContainerColor,
        contentColor = if (enabled) cs.onSurface else stateTokens.filledTonalIconButtonDisabledContentColor,
        border = if (enabled) {
            null
        } else {
            LocalLinkpointLook.current.borderStroke(
                color = stateTokens.buttonOutlinedDisabledBorderColor,
                enforceContrast = false,
            )
        },
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .then(
                if (stateDescription != null) {
                    Modifier.semantics {
                        this.stateDescription = stateDescription
                    }
                } else {
                    Modifier
                },
            )
            .testTag(testTag),
    ) {
        Box(
            modifier = Modifier.size(48.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
internal fun SharedMediaStatusBanner(
    status: SharedMediaStatus,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isError = status.isError
    ThemedInlineStatusBanner(
        message = status.message.resolve(),
        tone = if (isError) StatusBadgeTone.ERROR else StatusBadgeTone.NEUTRAL,
        icon = null,
        textStyle = MaterialTheme.typography.labelMedium,
        liveRegionMode = if (isError) LiveRegionMode.Assertive else LiveRegionMode.Polite,
        modifier = modifier.testTag("shared_media_status_banner"),
        trailingAction = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (status.isRetryable) {
                    ThemedButton(
                        onClick = onRetry,
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("shared_media_banner_retry"),
                    ) {
                        Text(text = stringResource(R.string.world_shared_media_action_retry))
                    }
                }
                ThemedIconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("shared_media_banner_dismiss"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = stringResource(R.string.world_shared_media_dismiss_banner_cd),
                    )
                }
            }
        },
    )
}

@Composable
internal fun SharedMediaRecoveryOverlay(
    status: SharedMediaStatus,
    canOpenExternal: Boolean,
    onRetry: () -> Unit,
    onOpenExternal: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(cs.surfaceContainerLow)
            .padding(LocalLinkpointDensity.current.cardPadding)
            .linkpointAssertiveAlert()
            .testTag("shared_media_recovery_overlay"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing, Alignment.CenterVertically),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            Icon(
                imageVector = LinkpointIcons.Status.Warning,
                contentDescription = null,
                tint = cs.error,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = (status.title ?: SharedMediaMessage(R.string.world_shared_media_recovery_video_title)).resolve(),
                style = MaterialTheme.typography.titleSmall,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = status.message.resolve(),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        ThemedFlowActionRow(
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.CenterHorizontally),
            verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedButton(
                onClick = onRetry,
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("shared_media_recovery_retry"),
            ) {
                Text(stringResource(R.string.world_shared_media_action_retry))
            }
            if (canOpenExternal) {
                ThemedButton(
                    onClick = onOpenExternal,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("shared_media_recovery_open_external"),
                ) {
                    Text(stringResource(R.string.world_shared_media_action_open_external))
                }
            }
        }
    }
}

internal class SharedMediaWebViewClient(
    private val dns: Dns = SharedMediaWebViewGuard.defaultPublicOnlyDns,
    private val domainFilterCheck: ((String) -> MediaDomainEvaluation)? = null,
    private val onDomainPromptRequired: ((String) -> Unit)? = null,
    private val isMutedProvider: () -> Boolean = { false },
    private val currentUrlProvider: () -> String? = { null },
    private val canInteractProvider: () -> Boolean = { true },
    private val onNavStateChanged: (canGoBack: Boolean, canGoForward: Boolean, currentUrl: String) -> Unit = { _, _, _ -> },
    private val onInterceptNavigation: (String) -> Boolean = { false },
    private val onError: (SharedMediaStatus) -> Unit = {},
    private val onRenderProcessGoneCallback: (WebView?) -> Unit = {},
) : WebViewClient() {

    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
        val req = request ?: return false
        val candidate = req.url?.toString() ?: return false
        if (!SharedMediaWebViewGuard.isSyntacticallyAllowedNavigationUrl(candidate)) {
            if (req.isForMainFrame) {
                onError(
                    if (!SharedMediaLogic.isAllowedWebViewScheme(candidate)) {
                        SharedMediaRecovery.policyNotice(R.string.world_shared_media_error_unsupported_scheme)
                    } else {
                        SharedMediaRecovery.policyNotice(R.string.world_shared_media_error_non_public_address)
                    },
                )
            }
            return true
        }
        if (!req.isForMainFrame) return false
        if (!canInteractProvider()) {
            onError(SharedMediaRecovery.policyNotice(R.string.world_shared_media_error_navigation_disabled))
            return true
        }
        if (!SharedMediaLogic.isAboutBlank(candidate)) {
            when (domainFilterCheck?.invoke(candidate)) {
                MediaDomainEvaluation.BLOCKED -> {
                    onError(SharedMediaRecovery.policyNotice(R.string.world_shared_media_error_domain_blocked))
                    return true
                }

                MediaDomainEvaluation.PROMPT_REQUIRED -> {
                    onDomainPromptRequired?.invoke(candidate)
                    onError(SharedMediaRecovery.policyNotice(R.string.world_shared_media_error_domain_pending))
                    return true
                }

                MediaDomainEvaluation.INVALID_HOST -> {
                    onError(SharedMediaRecovery.policyNotice(R.string.world_shared_media_error_non_public_address))
                    return true
                }

                MediaDomainEvaluation.ALLOWED, null -> Unit
            }
        }
        val currentUrl = view?.url?.takeIf { it.isNotBlank() } ?: currentUrlProvider()
        if (SharedMediaWebViewGuard.isHttpsToHttpDowngrade(currentUrl, candidate)) {
            onError(SharedMediaRecovery.policyNotice(R.string.world_shared_media_error_https_downgrade))
            return true
        }
        return onInterceptNavigation(candidate)
    }

    override fun shouldInterceptRequest(
        view: WebView?,
        request: WebResourceRequest?,
    ): WebResourceResponse? {
        val url = request?.url?.toString()
        val effectiveFilter = if (request?.isForMainFrame == true) domainFilterCheck else null
        if (!SharedMediaWebViewGuard.isAllowedInterceptRequestUrl(url, dns, effectiveFilter)) {
            return SharedMediaWebViewGuard.blockedWebResourceResponse()
        }
        return null
    }

    override fun onPageFinished(view: WebView?, finishedUrl: String?) {
        val wv = view ?: return
        applySharedMediaWebViewMute(wv, isMutedProvider())
        onNavStateChanged(wv.canGoBack(), wv.canGoForward(), finishedUrl.orEmpty())
    }

    override fun onReceivedError(
        view: WebView?,
        request: WebResourceRequest?,
        error: WebResourceError?,
    ) {
        if (request?.isForMainFrame == true) {
            onError(SharedMediaRecovery.pageLoadError())
        }
    }

    override fun onRenderProcessGone(
        view: WebView?,
        detail: RenderProcessGoneDetail?,
    ): Boolean {
        onRenderProcessGoneCallback(view)
        onError(SharedMediaRecovery.webViewCrash())
        return true
    }
}

internal fun WebView.loadUrlWithAppLocale(url: String, host: ViewerHost) {
    val headers = WebViewLocaleGuard.acceptLanguageHeaders(
        context = context,
        explicitLanguageTag = host.appLanguageTag.value.takeIf { it.isNotBlank() },
    )
    loadUrl(url, headers)
}

@SuppressLint("ClickableViewAccessibility")
internal fun applySharedMediaWebViewInteractivity(view: WebView, canInteract: Boolean) {
    view.isClickable = canInteract
    view.isLongClickable = canInteract
    view.isFocusable = canInteract
    view.isFocusableInTouchMode = canInteract
    if (canInteract) {
        view.setOnTouchListener(null)
        view.setOnKeyListener(null)
    } else {
        if (view.hasFocus()) {
            view.clearFocus()
        }
        view.setOnTouchListener { _, _ -> true }
        view.setOnKeyListener { _, _, _ -> true }
    }
}

@Composable
internal fun SharedMediaWebViewCanvas(
    url: String,
    isMuted: Boolean,
    gridCacheKey: String,
    generation: Int,
    webViewStorage: GridWebViewStorageManager?,
    onWebViewReady: (WebView) -> Unit,
    onWebViewDisposed: (WebView) -> Unit = {},
    onPageTitleChanged: (String?) -> Unit,
    onNavStateChanged: (canGoBack: Boolean, canGoForward: Boolean, currentUrl: String) -> Unit,
    onInterceptNavigation: (String) -> Boolean,
    onError: (SharedMediaStatus) -> Unit,
    canInteract: Boolean = true,
    appLanguageTag: String = "",
    audioFocusCoordinator: AppAudioFocusCoordinator? = null,
    isPlaybackActive: Boolean = true,
    domainFilterCheck: ((String) -> MediaDomainEvaluation)? = null,
    onDomainPromptRequired: ((String) -> Unit)? = null,
    onPausedByLifecycleOrFocus: () -> Unit = {},
) {
    val worldInput = LocalWorldInputController.current
    var createdWebView by remember(gridCacheKey, generation, appLanguageTag) { mutableStateOf<WebView?>(null) }
    var focusLeaseBinding by remember(gridCacheKey, generation, appLanguageTag) {
        mutableStateOf<WorldTextInputFocusViewBinding?>(null)
    }
    var boundWorldInput by remember(gridCacheKey, generation, appLanguageTag) {
        mutableStateOf<TextInputFocusController?>(null)
    }
    val effectiveMuted = bindWebViewOverlayAudio(
        webView = createdWebView,
        isPlaybackActive = isPlaybackActive,
        isUserMuted = isMuted,
        audioFocusCoordinator = audioFocusCoordinator,
        onPausedByLifecycleOrFocus = onPausedByLifecycleOrFocus,
    )
    val latestMuted by rememberUpdatedState(effectiveMuted)
    val latestUrl by rememberUpdatedState(url)
    val latestCanInteract by rememberUpdatedState(canInteract)
    val latestDomainFilterCheck by rememberUpdatedState(domainFilterCheck)
    val latestOnDomainPromptRequired by rememberUpdatedState(onDomainPromptRequired)
    val latestOnNavStateChanged by rememberUpdatedState(onNavStateChanged)
    val latestOnInterceptNavigation by rememberUpdatedState(onInterceptNavigation)
    val webViewCd = stringResource(R.string.world_shared_media_webview_cd)
    val surfaceColor = MaterialTheme.colorScheme.surface
    val isDark = !LocalLinkpoint.current.isLight

    DisposableEffect(gridCacheKey, generation, appLanguageTag) {
        onDispose {
            focusLeaseBinding?.release()
            focusLeaseBinding = null
            boundWorldInput = null
            createdWebView?.let { wv ->
                wv.stopLoading()
                wv.onPause()
                wv.loadUrl("about:blank")
                wv.clearHistory()
                wv.removeAllViews()
                wv.destroy()
                webViewStorage?.detachWebView(wv, gridCacheKey)
                onWebViewDisposed(wv)
            }
            createdWebView = null
        }
    }

    key(gridCacheKey, generation, appLanguageTag) {
        AndroidView(
            factory = { context ->
                WebViewLocaleGuard.createWebView(context).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    contentDescription = webViewCd
                    val _ = webViewStorage?.attachWebView(this, gridCacheKey)
                    configureSharedMediaWebView(this)
                    applyThemedWebViewSurface(this, surfaceColor, isDark)
                    applySharedMediaWebViewInteractivity(this, canInteract)
                    focusLeaseBinding?.release()
                    if (canInteract) {
                        boundWorldInput = worldInput
                        focusLeaseBinding = worldInput?.let { attachWorldTextInputFocusLease(it) }
                    } else {
                        boundWorldInput = null
                        focusLeaseBinding = null
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun onReceivedTitle(view: WebView?, title: String?) {
                            onPageTitleChanged(title)
                        }
                    }
                    webViewClient = SharedMediaWebViewClient(
                        domainFilterCheck = { candidate -> latestDomainFilterCheck?.invoke(candidate) ?: MediaDomainEvaluation.ALLOWED },
                        onDomainPromptRequired = { candidate -> latestOnDomainPromptRequired?.invoke(candidate) },
                        isMutedProvider = { latestMuted },
                        currentUrlProvider = { latestUrl },
                        canInteractProvider = { latestCanInteract },
                        onNavStateChanged = { back, fwd, current -> latestOnNavStateChanged(back, fwd, current) },
                        onInterceptNavigation = { candidate -> latestOnInterceptNavigation(candidate) },
                        onError = onError,
                        onRenderProcessGoneCallback = { view ->
                            if (view == null || createdWebView === view) {
                                focusLeaseBinding?.release()
                                focusLeaseBinding = null
                                boundWorldInput = null
                            }
                            if (view != null) {
                                (view.parent as? ViewGroup)?.removeView(view)
                                val _ = runCatching { view.destroy() }
                                webViewStorage?.detachWebView(view, gridCacheKey)
                                onWebViewDisposed(view)
                            }
                            if (createdWebView === view) {
                                createdWebView = null
                            }
                        },
                    )
                    createdWebView = this
                    onWebViewReady(this)
                    if (url.isNotBlank() &&
                        SharedMediaWebViewGuard.isSyntacticallyAllowedNavigationUrl(url, latestDomainFilterCheck)
                    ) {
                        val headers = WebViewLocaleGuard.acceptLanguageHeaders(
                            context = context,
                            explicitLanguageTag = appLanguageTag.takeIf { it.isNotBlank() },
                        )
                        loadUrl(url, headers)
                    }
                }
            },
            update = { view ->
                if (view.contentDescription != webViewCd) {
                    view.contentDescription = webViewCd
                }
                applyThemedWebViewSurface(view, surfaceColor, isDark)
                applySharedMediaWebViewInteractivity(view, canInteract)
                if (!canInteract) {
                    focusLeaseBinding?.release()
                    focusLeaseBinding = null
                    boundWorldInput = null
                } else if (boundWorldInput !== worldInput) {
                    focusLeaseBinding?.release()
                    boundWorldInput = worldInput
                    focusLeaseBinding = worldInput?.let { view.attachWorldTextInputFocusLease(it) }
                }
            },
            onRelease = {
                focusLeaseBinding?.release()
                focusLeaseBinding = null
                boundWorldInput = null
            },
            modifier = Modifier
                .fillMaxSize()
                .semantics {
                    contentDescription = webViewCd
                }
                .testTag("shared_media_webview"),
        )
    }
}

@OptIn(UnstableApi::class)
@Composable
internal fun SharedMediaExoPlayerCanvas(
    host: ViewerHost,
    url: String,
    reloadNonce: Int,
    autoLoop: Boolean,
    volume: Float,
    onPlayerReady: (ExoPlayer) -> Unit,
    onPlayerDisposed: (ExoPlayer) -> Unit = {},
    onPlayingChanged: (Boolean) -> Unit,
    onError: (SharedMediaStatus) -> Unit,
    onPausedByLifecycleOrFocus: () -> Unit = {},
) {
    val ctx = LocalContext.current
    val videoCd = stringResource(R.string.world_shared_media_video_cd)
    val activeGridCacheKey by host.activeGridCacheKey.collectAsStateWithLifecycle()
    val streamingCacheGeneration by host.streamingCacheGeneration.collectAsStateWithLifecycle()
    val exo = remember(url, reloadNonce, activeGridCacheKey, streamingCacheGeneration) {
        val dsFactory = host.streamingCache.buildMediaDataSourceFactory(SharedMediaProber.USER_AGENT)
        host.mediaPlayerFactory.createPlayer(
            context = ctx,
            role = MediaPlayerRole.VIDEO_OVERLAY,
            dataSourceFactory = dsFactory,
        )
            .apply {
                this.volume = volume.coerceIn(0f, 1f)
                repeatMode = if (autoLoop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        onPlayingChanged(isPlaying)
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        onError(SharedMediaRecovery.classifyPlaybackException(error))
                    }
                })
                setMediaItem(MediaItem.fromUri(url.toUri()))
                playWhenReady = true
                prepare()
            }
    }

    BindExoPlayerOverlayAudio(
        player = exo,
        targetVolume = volume,
        audioFocusCoordinator = host.audioFocusCoordinator,
        onPausedByLifecycleOrFocus = onPausedByLifecycleOrFocus,
    )

    DisposableEffect(exo) {
        onPlayerReady(exo)
        onDispose {
            if (host.mediaPlayerFactory.unregisterIfActive(exo)) {
                val _ = runCatching { exo.stop() }
                val _ = runCatching { exo.clearMediaItems() }
                val _ = runCatching { exo.release() }
            }
            onPlayerDisposed(exo)
        }
    }

    AndroidView(
        factory = { context ->
            inflateTexturePlayerView(context).apply {
                contentDescription = videoCd
                player = exo
                useController = false
            }
        },
        update = { view ->
            if (view.player !== exo) {
                view.player = exo
            }
            if (view.contentDescription != videoCd) {
                view.contentDescription = videoCd
            }
        },
        onRelease = { view ->
            view.player = null
        },
        modifier = Modifier
            .fillMaxSize()
            .semantics {
                contentDescription = videoCd
            }
            .testTag("shared_media_exoplayer"),
    )
}

/**
 * Inflates a [PlayerView] backed by [android.view.TextureView] (`app:surface_type="texture_view"`)
 * so video playback inside clipped and scrollable Compose modals honors rounded bounds, overlay
 * scrims, and sheet/dialog transitions without [android.view.SurfaceView] punch-through.
 */
internal fun inflateTexturePlayerView(context: Context): PlayerView {
    val playerView = LayoutInflater.from(context).inflate(
        R.layout.view_texture_player,
        FrameLayout(context),
        false,
    ) as PlayerView
    playerView.layoutParams = ViewGroup.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT,
    )
    return playerView
}
