package app.linkpoint.viewer.ui

import app.linkpoint.feature.worldtools.R as WorldToolsR
import app.linkpoint.feature.settings.R as SettingsR
import app.linkpoint.viewer.host.R as ViewerHostR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR
import android.content.Intent
import android.webkit.WebView
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import app.linkpoint.core.MediaNavigateResult
import app.linkpoint.core.RlvaTouchBlockReason
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.audio.MediaDomainEvaluation
import app.linkpoint.core.audio.MediaFilterSource
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaPlaybackState
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaPlugin
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.media.CastMediaSource
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocalAdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSlider
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.ui.components.viewportBoundedAspectRatio
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val SHARED_MEDIA_VIDEO_SCRIM_TOP_ALPHA: Float = 0.80f
internal const val SHARED_MEDIA_VIDEO_SCRIM_BOTTOM_ALPHA: Float = 0.92f

/**
 * Pure, unit-testable color tokens for the shared media video bottom overlay scrim and ink.
 *
 * The decorative top feather fades from [featherTop] (`alpha = 0f`) into [scrimTop] strictly
 * outside the text bounds so the title and timestamp labels always sit over [scrimTop]..
 * [scrimBottom] (`alpha >= 0.80f`) using [titleColor] and [timestampColor] (`onOverlayScrim`).
 */
internal data class SharedMediaVideoOverlayColors(
    val featherTop: Color,
    val scrimTop: Color,
    val scrimBottom: Color,
    val titleColor: Color,
    val timestampColor: Color,
)

/** Resolves the shared media video overlay scrim and ink tokens from [extra]. */
internal fun resolveSharedMediaVideoOverlayColors(
    extra: LinkpointColors,
    useFlatWireframeChrome: Boolean = false,
): SharedMediaVideoOverlayColors = SharedMediaVideoOverlayColors(
    featherTop = extra.overlayScrim.copy(alpha = if (useFlatWireframeChrome) 1f else 0f),
    scrimTop = extra.overlayScrim.copy(alpha = if (useFlatWireframeChrome) 1f else SHARED_MEDIA_VIDEO_SCRIM_TOP_ALPHA),
    scrimBottom = extra.overlayScrim.copy(alpha = if (useFlatWireframeChrome) 1f else SHARED_MEDIA_VIDEO_SCRIM_BOTTOM_ALPHA),
    titleColor = extra.onOverlayScrim,
    timestampColor = extra.onOverlayScrim,
)

internal const val SHARED_MEDIA_COMPACT_HEIGHT_FRACTION = 0.50f
internal val SHARED_MEDIA_COMPACT_MIN_HEIGHT = 140.dp

/** Fraction of the sheet width the 16:9 shared-media canvas uses. */
internal fun sharedMediaCanvasWidthFraction(twoColumn: Boolean): Float = if (twoColumn) 0.75f else 1.0f

/**
 * Native Android Shared Media (MOAP) bottom sheet modal.
 *
 * Hosts an embedded Android [WebView] for HTML web pages and a Media3 [ExoPlayer]
 * [PlayerView] for video and audio streams. Enforces [MediaEntry.controls],
 * [MediaEntry.permsControl], [MediaEntry.permsInteract], and whitelist bounce-back rules via
 * [ViewerSession.onMediaLocationChanged].
 */
@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SharedMediaSheet(
    host: ViewerHost,
    hit: PickHit,
    initialFaceIndex: Int,
    onFocusCamera: (Vec3) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    isHud: Boolean = false,
) {
    val session = host.session
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val layout = LocalLinkpointLayout.current
    val ctx = LocalContext.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()

    val knownNames by session.knownNames.collectAsStateWithLifecycle()
    val audioSettings by host.audioSettings.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by session.rlvaRestrictions.collectAsStateWithLifecycle()
    val quantizedAgentPos by rememberRlvaReachAgentPosition(session.agentPosition)
    val activeGridCacheKey by host.activeGridCacheKey.collectAsStateWithLifecycle()

    val obj = hit.obj
    val targetId = hit.fullId ?: obj.fullId
    val initialLiveObj = remember(targetId, obj) { targetId?.let { session.scene.findByFullId(it) } }
    var seenInScene by remember(targetId) { mutableStateOf(initialLiveObj != null) }
    var activeFaceIndex by remember(targetId, initialFaceIndex) {
        val seedObj = initialLiveObj ?: obj
        val seedFaces = SharedMediaLogic.listMediaFaces(seedObj)
        mutableIntStateOf(
            if (seedObj.mediaEntries.getOrNull(initialFaceIndex) != null) {
                initialFaceIndex
            } else {
                seedFaces.firstOrNull()?.first ?: initialFaceIndex
            },
        )
    }
    val observedMedia by rememberObservedSharedMediaState(
        session = session,
        targetId = targetId,
        activeFaceIndex = activeFaceIndex,
        fallbackObj = obj,
        isHud = isHud,
    )
    val liveObj = observedMedia.obj ?: obj
    val props = observedMedia.properties
    val ownerId = props?.ownerId ?: liveObj.ownerId
    val creatorId = props?.creatorId

    LaunchedEffect(obj.localId, targetId) {
        session.requestObjectProperties(obj.localId, targetId)
    }
    LaunchedEffect(ownerId, creatorId) {
        if (ownerId != null) session.requestAgentName(ownerId)
        if (creatorId != null) session.requestAgentName(creatorId)
    }

    val mediaFaces = remember(liveObj.mediaEntries) { SharedMediaLogic.listMediaFaces(liveObj) }
    LaunchedEffect(mediaFaces, activeFaceIndex) {
        if (liveObj.mediaEntries.getOrNull(activeFaceIndex) == null && mediaFaces.isNotEmpty()) {
            activeFaceIndex = mediaFaces.first().first
        }
    }
    val activeEntry = liveObj.mediaEntries.getOrNull(activeFaceIndex)
        ?: mediaFaces.firstOrNull()?.second
        ?: MediaEntry()

    val isOwner = observedMedia.isOwner
    val isGroupMember = observedMedia.isGroupMember
    val canControl = SharedMediaLogic.canControlMedia(activeEntry, isOwner, isGroupMember)
    val canNavigate = SharedMediaLogic.canEditUrlOrNavigate(activeEntry, isOwner, isGroupMember)

    val displayName = resolveObjectDisplayName(liveObj, props, knownNames)
    val ownerName = resolveObjectOwnerName(liveObj, props, knownNames)
    val creatorName = creatorId?.let { id ->
        if (id.mostSignificantBits == 0L && id.leastSignificantBits == 0L) {
            "—"
        } else {
            knownNames[id]?.takeIf { it.isNotBlank() } ?: "—"
        }
    } ?: "—"

    var implState by remember(targetId, activeFaceIndex) { mutableStateOf(observedMedia.impl) }
    var activeUrl by remember(targetId, activeFaceIndex) {
        mutableStateOf(SharedMediaLogic.activeUrlFor(activeEntry, implState))
    }
    var isBlockedByGuard by remember(targetId, activeFaceIndex, activeUrl) { mutableStateOf(false) }
    var urlInput by remember(targetId, activeFaceIndex) { mutableStateOf(activeUrl) }
    var isUrlFieldFocused by remember(targetId, activeFaceIndex) { mutableStateOf(false) }
    var lastSyncedMediaKey by remember(targetId, activeFaceIndex) { mutableStateOf(liveObj.mediaVersion to activeEntry) }
    var resolvedPlugin by remember(targetId, activeFaceIndex) { mutableStateOf(MediaPlugin.UNKNOWN) }
    var probing by remember(targetId, activeFaceIndex) { mutableStateOf(false) }
    var activeStatus by remember(targetId, activeFaceIndex) { mutableStateOf<SharedMediaStatus?>(null) }
    var showDetails by remember(targetId) { mutableStateOf(false) }
    var isMuted by remember(targetId) { mutableStateOf(false) }
    var isPlaying by remember(targetId, activeFaceIndex) {
        mutableStateOf(implState?.state != MediaPlaybackState.PAUSED && implState?.state != MediaPlaybackState.STOPPED)
    }
    var webCanGoBack by remember(targetId, activeFaceIndex) { mutableStateOf(false) }
    var webCanGoForward by remember(targetId, activeFaceIndex) { mutableStateOf(false) }
    var pageTitle by remember(targetId, activeFaceIndex) { mutableStateOf<String?>(null) }
    var exoPositionMs by remember(targetId, activeFaceIndex) { mutableLongStateOf(0L) }
    var exoDurationMs by remember(targetId, activeFaceIndex) { mutableLongStateOf(0L) }
    var isScrubbing by remember(targetId, activeFaceIndex) { mutableStateOf(false) }
    var scrubPositionFraction by remember(targetId, activeFaceIndex) { mutableFloatStateOf(0f) }
    var reloadNonce by remember(targetId, activeFaceIndex) { mutableIntStateOf(0) }
    var webViewGeneration by remember(targetId, activeFaceIndex) { mutableIntStateOf(0) }
    var lastBounceBackUrl by remember(targetId, activeFaceIndex) { mutableStateOf<String?>(null) }

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var exoPlayerRef by remember { mutableStateOf<ExoPlayer?>(null) }

    fun refreshImpl() {
        implState = targetId?.let { session.mediaImplFor(it, activeFaceIndex) }
    }

    LaunchedEffect(canNavigate) { if (!canNavigate) isUrlFieldFocused = false }
    LaunchedEffect(observedMedia.impl) {
        implState = observedMedia.impl
        observedMedia.impl?.state?.let { s -> isPlaying = s != MediaPlaybackState.PAUSED && s != MediaPlaybackState.STOPPED }
    }
    LaunchedEffect(liveObj.mediaVersion, activeEntry) {
        val key = liveObj.mediaVersion to activeEntry
        if (key == lastSyncedMediaKey) return@LaunchedEffect
        lastSyncedMediaKey = key
        val nextUrl = SharedMediaLogic.activeUrlFor(activeEntry, observedMedia.impl)
        if (nextUrl != activeUrl) {
            activeUrl = nextUrl
            if (!isUrlFieldFocused) urlInput = nextUrl
            reloadNonce++
        } else if (!isUrlFieldFocused && urlInput != nextUrl) {
            urlInput = nextUrl
        }
    }

    fun performReloadOrRetry() {
        val previousTarget = activeStatus?.recoveryTarget
        activeStatus = null
        if (resolvedPlugin == MediaPlugin.WEB) {
            val wv = webViewRef
            if (previousTarget == SharedMediaRecoveryTarget.WEBVIEW_REMOUNT || wv == null) {
                webViewGeneration++
                reloadNonce++
            } else {
                wv.reload()
            }
        } else {
            reloadNonce++
        }
        if (targetId != null && canControl) {
            session.playObjectMedia(targetId, activeFaceIndex)
            refreshImpl()
        }
        isPlaying = true
    }

    val mediaFilterSnapshot by host.mediaDomainFilter.collectAsStateWithLifecycle()
    val castState by host.castCoordinator.routeState.collectAsStateWithLifecycle()
    val openCastPicker = rememberCastRoutePickerLauncher(
        isConnected = castState.isConnected,
        onEnsureInitialized = { host.castCoordinator.initializeIfAvailable() },
    )
    LaunchedEffect(resolvedPlugin) {
        if (resolvedPlugin == MediaPlugin.VIDEO) {
            host.castCoordinator.initializeIfAvailable()
        }
    }
    val domainFilterCheck: (String) -> MediaDomainEvaluation = remember(
        audioSettings.mediaFilterEnabled,
        mediaFilterSnapshot,
    ) {
        { candidateUrl ->
            host.mediaDomainFilterStore.evaluateUrl(
                url = candidateUrl,
                filterEnabled = audioSettings.mediaFilterEnabled,
            )
        }
    }
    LaunchedEffect(castState.isConnected, resolvedPlugin, activeUrl) {
        if (resolvedPlugin == MediaPlugin.VIDEO && castState.isConnected && activeUrl.isNotBlank()) {
            exoPlayerRef?.let { exo ->
                exo.playWhenReady = false
                exo.pause()
            }
            val _ = host.castCoordinator.castMedia(
                rawUrl = activeUrl,
                source = CastMediaSource.SHARED_MEDIA_VIDEO,
                title = pageTitle?.takeIf { it.isNotBlank() } ?: displayName,
                isVideo = true,
                domainFilterEvaluator = domainFilterCheck,
            )
        }
    }

    fun openExternalUrl() {
        val eval = domainFilterCheck(activeUrl)
        if (eval == MediaDomainEvaluation.PROMPT_REQUIRED) {
            val _ = host.mediaDomainFilterStore.requestPrompt(activeUrl, MediaFilterSource.SHARED_MEDIA)
            activeStatus = SharedMediaRecovery.policyNotice(R.string.world_shared_media_error_domain_pending)
            return
        }
        if (eval == MediaDomainEvaluation.BLOCKED) {
            activeStatus = SharedMediaRecovery.policyNotice(R.string.world_shared_media_error_domain_blocked)
            return
        }
        if (!SharedMediaLogic.canOpenExternalUrl(activeUrl, isBlockedByGuard, domainFilterCheck)) return
        scope.launch {
            runCatching {
                val intent = Intent(Intent.ACTION_VIEW, activeUrl.toUri()).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                ctx.startActivity(intent)
            }.onFailure {
                activeStatus = SharedMediaRecovery.policyNotice(SettingsR.string.world_shared_media_error_no_browser)
            }
        }
    }

    fun stopLocalOverlayPlayback() {
        exoPlayerRef?.let { exo ->
            exo.playWhenReady = false
            exo.stop()
        }
        webViewRef?.let { wv ->
            wv.stopLoading()
            wv.onPause()
        }
    }

    fun stopAllPlayback() {
        if (targetId != null) {
            session.stopObjectMedia(targetId, activeFaceIndex)
            refreshImpl()
        }
        isPlaying = false
        stopLocalOverlayPlayback()
    }

    // Stream-driven dismissal when an observed scene object leaves the region.
    LaunchedEffect(targetId, observedMedia.obj) {
        if (targetId == null) return@LaunchedEffect
        if (observedMedia.obj != null) {
            seenInScene = true
        } else if (seenInScene) {
            stopAllPlayback()
            onDismiss()
        }
    }

    // Probe the active URL with OkHttp HEAD and dispatch navigateObjectMedia + playObjectMedia.
    LaunchedEffect(
        activeUrl,
        activeFaceIndex,
        reloadNonce,
        audioSettings.mediaFilterEnabled,
        mediaFilterSnapshot.allowedDomains,
        mediaFilterSnapshot.blockedDomains,
        mediaFilterSnapshot.sessionAllowedDomains,
        mediaFilterSnapshot.sessionDeniedDomains,
    ) {
        if (activeUrl.isBlank()) {
            isBlockedByGuard = false
            resolvedPlugin = MediaPlugin.UNKNOWN
            probing = false
            return@LaunchedEffect
        }
        isBlockedByGuard = false
        probing = true
        val probe = SharedMediaProber.probe(activeUrl, domainFilterCheck = domainFilterCheck)
        probing = false
        isBlockedByGuard = probe.blockedByGuard
        if (probe.blockedByGuard) {
            resolvedPlugin = MediaPlugin.UNKNOWN
            activeStatus = when {
                probe.pendingDomainPrompt -> {
                    val _ = host.mediaDomainFilterStore.requestPrompt(activeUrl, MediaFilterSource.SHARED_MEDIA)
                    SharedMediaRecovery.policyNotice(R.string.world_shared_media_error_domain_pending)
                }

                probe.blockedByDomainFilter -> {
                    SharedMediaRecovery.policyNotice(R.string.world_shared_media_error_domain_blocked)
                }

                else -> SharedMediaRecovery.policyNotice(R.string.world_shared_media_error_non_public_address)
            }
            webViewRef?.stopLoading()
            return@LaunchedEffect
        }
        if (activeStatus == SharedMediaRecovery.policyNotice(R.string.world_shared_media_error_domain_pending) ||
            activeStatus == SharedMediaRecovery.policyNotice(R.string.world_shared_media_error_domain_blocked)
        ) {
            activeStatus = null
        }
        resolvedPlugin = probe.plugin
        if (targetId != null) {
            session.navigateObjectMedia(targetId, activeFaceIndex, activeUrl, probe.contentType)
            if (isPlaying) {
                session.playObjectMedia(targetId, activeFaceIndex)
            }
            refreshImpl()
        }
        if (probe.plugin == MediaPlugin.WEB &&
            SharedMediaWebViewGuard.isSyntacticallyAllowedNavigationUrl(activeUrl, domainFilterCheck)
        ) {
            webViewRef?.loadUrlWithAppLocale(activeUrl, host)
        }
    }

    // Poll ExoPlayer playback position for the timeline scrubber.
    LaunchedEffect(exoPlayerRef, resolvedPlugin) {
        val exo = exoPlayerRef ?: return@LaunchedEffect
        if (resolvedPlugin != MediaPlugin.VIDEO) return@LaunchedEffect
        while (true) {
            val dur = exo.duration.coerceAtLeast(0L)
            val pos = exo.currentPosition.coerceAtLeast(0L)
            exoDurationMs = dur
            if (!isScrubbing) {
                exoPositionMs = pos
            }
            delay(400L)
        }
    }

    // Target volume for ExoPlayer; ducking and mute synchronization are handled by MediaOverlayAudioBinder.
    val targetVolume = if (isMuted) 0f else audioSettings.effectiveMediaVolume.coerceIn(0f, 1f)

    fun handleBounceBack(bounceUrl: String) {
        if (!SharedMediaWebViewGuard.isSyntacticallyAllowedNavigationUrl(bounceUrl)) {
            lastBounceBackUrl = null
            resolvedPlugin = MediaPlugin.UNKNOWN
            activeStatus = SharedMediaRecovery.policyNotice(R.string.world_shared_media_error_non_public_address)
            stopAllPlayback()
            refreshImpl()
            return
        }
        if (SharedMediaLogic.isAboutBlank(bounceUrl)) {
            lastBounceBackUrl = bounceUrl
            activeStatus = SharedMediaRecovery.policyNotice(R.string.world_shared_media_error_whitelist_bounce)
            activeUrl = bounceUrl
            urlInput = bounceUrl
            webViewRef?.loadUrl(bounceUrl)
            refreshImpl()
            return
        }
        scope.launch {
            val allowed = withContext(Dispatchers.IO) {
                SharedMediaWebViewGuard.isAllowedPublicHttpUrl(bounceUrl, domainFilterCheck = domainFilterCheck)
            }
            if (!allowed) {
                lastBounceBackUrl = null
                resolvedPlugin = MediaPlugin.UNKNOWN
                activeStatus = SharedMediaRecovery.policyNotice(R.string.world_shared_media_error_non_public_address)
                stopAllPlayback()
                refreshImpl()
            } else {
                lastBounceBackUrl = bounceUrl
                activeStatus = SharedMediaRecovery.policyNotice(R.string.world_shared_media_error_whitelist_bounce)
                activeUrl = bounceUrl
                urlInput = bounceUrl
                webViewRef?.loadUrlWithAppLocale(bounceUrl, host)
                refreshImpl()
            }
        }
    }

    fun navigateFromControls(rawCandidate: String) {
        if (!canNavigate) {
            activeStatus = SharedMediaRecovery.policyNotice(R.string.world_shared_media_error_navigation_disabled)
            return
        }
        val normalized = SharedMediaLogic.normalizeUserUrl(rawCandidate)
        if (normalized.isEmpty()) return
        focusManager.clearFocus()
        if (!SharedMediaLogic.isAllowedWebViewScheme(normalized)) {
            activeStatus = SharedMediaRecovery.policyNotice(R.string.world_shared_media_error_unsupported_scheme)
            return
        }
        if (!SharedMediaWebViewGuard.isSyntacticallyAllowedNavigationUrl(normalized)) {
            activeStatus = SharedMediaRecovery.policyNotice(R.string.world_shared_media_error_non_public_address)
            return
        }
        if (targetId != null) {
            when (val res = session.onMediaLocationChanged(targetId, activeFaceIndex, normalized, isOwner, isGroupMember)) {
                MediaNavigateResult.Allowed -> {
                    lastBounceBackUrl = null
                    activeStatus = null
                    activeUrl = normalized
                    urlInput = normalized
                    isPlaying = true
                    reloadNonce++
                    refreshImpl()
                }

                is MediaNavigateResult.BounceBack -> {
                    handleBounceBack(res.url)
                }

                MediaNavigateResult.Failed -> {
                    activeStatus = SharedMediaRecovery.policyNotice(R.string.world_shared_media_error_navigation_blocked)
                    stopAllPlayback()
                    refreshImpl()
                }
            }
        } else {
            activeStatus = null
            activeUrl = normalized
            urlInput = normalized
            isPlaying = true
            reloadNonce++
        }
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ThemedBottomSheet(
        onDismissRequest = {
            stopLocalOverlayPlayback()
            onDismiss()
        },
        title = displayName,
        paneTitleText = displayName,
        sheetState = sheetState,
        subtitle = if (isHud) {
            stringResource(R.string.world_shared_media_hud_subtitle, ownerName, activeFaceIndex)
        } else {
            stringResource(R.string.world_shared_media_subtitle, ownerName, hit.distance, activeFaceIndex)
        },
        accentColor = cs.primary,
        onClose = {
            stopLocalOverlayPlayback()
            onDismiss()
        },
        closeTestTag = "shared_media_close",
        scrollableBody = true,
        modifier = modifier.testTag("shared_media_sheet"),
        archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
    ) {
        val contentCs = MaterialTheme.colorScheme
        val adaptiveSpec = LocalAdaptiveSheetSpec.current

        // Multi-face selector when prim has media on more than one face
        if (mediaFaces.size > 1) {
            ThemedFlowActionRow(
                modifier = Modifier
                    .selectableGroup()
                    .testTag("shared_media_face_row"),
            ) {
                for ((faceIdx, _) in mediaFaces) {
                    ThemedChip(
                        selected = faceIdx == activeFaceIndex,
                        onClick = {
                            if (faceIdx != activeFaceIndex) {
                                stopLocalOverlayPlayback()
                                activeFaceIndex = faceIdx
                            }
                        },
                        label = { Text(stringResource(R.string.world_shared_media_face_chip, faceIdx)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("shared_media_face_$faceIdx"),
                    )
                }
            }
        }

        SharedMediaAddressBar(
            canNavigate = canNavigate,
            activeUrl = activeUrl,
            urlInput = urlInput,
            onUrlInputChange = { urlInput = it },
            onUrlFocusChanged = { isUrlFieldFocused = it },
            onReload = { performReloadOrRetry() },
            onNavigate = { navigateFromControls(it) },
            worldInput = host.worldInput,
        )

        // Status / Bounce-back banner (non-fatal errors, policy notices, and polite info)
        activeStatus?.takeUnless { it.isFatalCanvas }?.let { bannerStatus ->
            SharedMediaStatusBanner(
                status = bannerStatus,
                onRetry = { performReloadOrRetry() },
                onDismiss = { activeStatus = null },
            )
        }

        // 16:9 Media Canvas
        Box(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .viewportBoundedAspectRatio(
                    ratio = 16f / 9f,
                    compactHeightFraction = SHARED_MEDIA_COMPACT_HEIGHT_FRACTION,
                    minHeight = SHARED_MEDIA_COMPACT_MIN_HEIGHT,
                    widthFraction = sharedMediaCanvasWidthFraction(adaptiveSpec.twoColumn),
                )
                .clip(LocalLinkpointLook.current.cardShape)
                .background(contentCs.surfaceContainerLowest)
                .themedBorder(role = ThemedSurfaceRole.CARD)
                .testTag("shared_media_canvas"),
            contentAlignment = Alignment.Center,
        ) {
            when {
                activeUrl.isBlank() -> {
                    Text(
                        text = stringResource(R.string.world_shared_media_no_url, activeFaceIndex),
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentCs.onSurfaceVariant,
                    )
                }

                probing -> {
                    LinkpointLoadingState(
                        layout = LinkpointLoadingLayout.Block,
                        size = 44.dp,
                        label = stringResource(R.string.world_shared_media_probing),
                    )
                }

                activeStatus?.isFatalCanvas == true -> {
                    val fatalStatus = activeStatus!!
                    SharedMediaRecoveryOverlay(
                        status = fatalStatus,
                        canOpenExternal = SharedMediaLogic.canOpenExternalUrl(activeUrl, isBlockedByGuard, domainFilterCheck),
                        onRetry = { performReloadOrRetry() },
                        onOpenExternal = { openExternalUrl() },
                    )
                }

                resolvedPlugin == MediaPlugin.WEB -> {
                    SharedMediaWebViewCanvas(
                        url = activeUrl,
                        isMuted = isMuted,
                        gridCacheKey = activeGridCacheKey,
                        generation = webViewGeneration,
                        webViewStorage = host.webViewStorage,
                        appLanguageTag = host.appLanguageTag.collectAsStateWithLifecycle().value,
                        audioFocusCoordinator = host.audioFocusCoordinator,
                        isPlaybackActive = isPlaying,
                        domainFilterCheck = domainFilterCheck,
                        onDomainPromptRequired = { candidateUrl ->
                            val _ = host.mediaDomainFilterStore.requestPrompt(candidateUrl, MediaFilterSource.SHARED_MEDIA)
                        },
                        onPausedByLifecycleOrFocus = { isPlaying = false },
                        onWebViewReady = { wv ->
                            webViewRef = wv
                        },
                        onWebViewDisposed = { disposed -> if (webViewRef === disposed) webViewRef = null },
                        onPageTitleChanged = { title -> pageTitle = title },
                        onNavStateChanged = { back, fwd, current ->
                            webCanGoBack = back
                            webCanGoForward = fwd
                            if (!isUrlFieldFocused && current.isNotBlank() && current != "about:blank") {
                                urlInput = current
                            }
                        },
                        onInterceptNavigation = { candidateUrl ->
                            if (!SharedMediaLogic.isAllowedWebViewScheme(candidateUrl)) {
                                activeStatus = SharedMediaRecovery.policyNotice(R.string.world_shared_media_error_unsupported_scheme)
                                return@SharedMediaWebViewCanvas true
                            }
                            if (!SharedMediaWebViewGuard.isSyntacticallyAllowedNavigationUrl(candidateUrl)) {
                                activeStatus = SharedMediaRecovery.policyNotice(R.string.world_shared_media_error_non_public_address)
                                return@SharedMediaWebViewCanvas true
                            }
                            when (domainFilterCheck(candidateUrl)) {
                                MediaDomainEvaluation.BLOCKED -> {
                                    activeStatus = SharedMediaRecovery.policyNotice(R.string.world_shared_media_error_domain_blocked)
                                    return@SharedMediaWebViewCanvas true
                                }

                                MediaDomainEvaluation.PROMPT_REQUIRED -> {
                                    val _ = host.mediaDomainFilterStore.requestPrompt(candidateUrl, MediaFilterSource.SHARED_MEDIA)
                                    activeStatus = SharedMediaRecovery.policyNotice(R.string.world_shared_media_error_domain_pending)
                                    return@SharedMediaWebViewCanvas true
                                }

                                MediaDomainEvaluation.INVALID_HOST -> {
                                    activeStatus = SharedMediaRecovery.policyNotice(R.string.world_shared_media_error_non_public_address)
                                    return@SharedMediaWebViewCanvas true
                                }

                                MediaDomainEvaluation.ALLOWED -> Unit
                            }
                            if (SharedMediaWebViewGuard.isHttpsToHttpDowngrade(activeUrl, candidateUrl)) {
                                activeStatus = SharedMediaRecovery.policyNotice(R.string.world_shared_media_error_https_downgrade)
                                return@SharedMediaWebViewCanvas true
                            }
                            if (candidateUrl == lastBounceBackUrl) {
                                lastBounceBackUrl = null
                                return@SharedMediaWebViewCanvas false
                            }
                            if (targetId == null) return@SharedMediaWebViewCanvas false
                            when (val result = session.onMediaLocationChanged(targetId, activeFaceIndex, candidateUrl, isOwner, isGroupMember)) {
                                MediaNavigateResult.Allowed -> {
                                    activeStatus = null
                                    activeUrl = candidateUrl
                                    urlInput = candidateUrl
                                    refreshImpl()
                                    false
                                }

                                is MediaNavigateResult.BounceBack -> {
                                    handleBounceBack(result.url)
                                    true
                                }

                                MediaNavigateResult.Failed -> {
                                    activeStatus = SharedMediaRecovery.policyNotice(R.string.world_shared_media_error_navigation_blocked)
                                    stopAllPlayback()
                                    refreshImpl()
                                    true
                                }
                            }
                        },
                        onError = { status ->
                            activeStatus = status
                        },
                    )
                }

                resolvedPlugin == MediaPlugin.VIDEO -> {
                    if (castState.isConnected) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(LocalLinkpointDensity.current.screenPadding),
                            contentAlignment = Alignment.Center,
                        ) {
                            ActiveCastRouteStrip(
                                castState = castState,
                                onTogglePlayPause = { host.castCoordinator.togglePlayPauseRemote() },
                                onStop = { host.castCoordinator.stopRemote() },
                                onVolumeChange = { host.castCoordinator.setRemoteVolume(it) },
                                onDisconnect = { host.castCoordinator.disconnect() },
                                testTagPrefix = "shared_media_cast_strip",
                            )
                        }
                    } else {
                        SharedMediaExoPlayerCanvas(
                            host = host,
                            url = activeUrl,
                            reloadNonce = reloadNonce,
                            autoLoop = activeEntry.autoLoop,
                            volume = targetVolume,
                            onPlayerReady = { exo -> exoPlayerRef = exo },
                            onPlayerDisposed = { disposed ->
                                if (exoPlayerRef === disposed) {
                                    exoPlayerRef = null
                                }
                            },
                            onPlayingChanged = { playing -> isPlaying = playing },
                            onPausedByLifecycleOrFocus = { isPlaying = false },
                            onError = { status ->
                                activeStatus = status
                            },
                        )

                        // Bottom dark neutral overlayScrim + title & seek scrubber overlay
                        val look = LocalLinkpointLook.current
                        val useFlatWireframeChrome = look.usesFlatWireframeOverflowChrome()
                        val videoOverlayColors = resolveSharedMediaVideoOverlayColors(lp, useFlatWireframeChrome)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .align(Alignment.BottomCenter)
                                .testTag("shared_media_video_overlay"),
                        ) {
                            if (useFlatWireframeChrome) {
                                ThemedHorizontalDivider(
                                    modifier = Modifier.testTag("shared_media_video_overlay_rule"),
                                    thickness = look.controlBorderWidth,
                                    color = look.resolveInteractiveBorderColor(color = contentCs.outline, containerColor = videoOverlayColors.scrimTop),
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(12.dp)
                                        .testTag("shared_media_video_overlay_feather")
                                        .background(Brush.verticalGradient(listOf(videoOverlayColors.featherTop, videoOverlayColors.scrimTop))),
                                )
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("shared_media_video_overlay_content")
                                    .then(
                                        if (useFlatWireframeChrome) {
                                            Modifier.background(videoOverlayColors.scrimTop)
                                        } else {
                                            Modifier.background(Brush.verticalGradient(listOf(videoOverlayColors.scrimTop, videoOverlayColors.scrimBottom)))
                                        },
                                    )
                                    .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                                verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
                            ) {
                                Text(
                                    text = pageTitle?.takeIf { it.isNotBlank() } ?: displayName,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = videoOverlayColors.titleColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("shared_media_video_title"),
                                )
                                val durationMs = exoDurationMs.coerceAtLeast(0L)
                                val displayFraction = if (isScrubbing) {
                                    scrubPositionFraction
                                } else if (durationMs > 0L) {
                                    (exoPositionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                                } else {
                                    0f
                                }
                                val shownPosMs = if (isScrubbing && durationMs > 0L) {
                                    (scrubPositionFraction * durationMs).toLong()
                                } else {
                                    exoPositionMs
                                }
                                val scrubberLabel = stringResource(R.string.world_shared_media_scrubber_cd)
                                val scrubberState = stringResource(
                                    R.string.world_shared_media_scrubber_state,
                                    SharedMediaLogic.formatMediaTimestamp(shownPosMs),
                                    SharedMediaLogic.formatMediaTimestamp(durationMs),
                                )
                                ThemedSlider(
                                    value = displayFraction,
                                    onValueChange = { frac ->
                                        isScrubbing = true
                                        scrubPositionFraction = frac
                                    },
                                    onValueChangeFinished = {
                                        isScrubbing = false
                                        if (durationMs > 0L) {
                                            val targetMs = (scrubPositionFraction * durationMs).toLong()
                                            exoPlayerRef?.seekTo(targetMs)
                                            exoPositionMs = targetMs
                                            if (targetId != null) {
                                                session.seekObjectMedia(targetId, activeFaceIndex, targetMs / 1000f)
                                                refreshImpl()
                                            }
                                        }
                                    },
                                    enabled = durationMs > 0L && canControl,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("shared_media_scrubber")
                                        .semantics(
                                            mergeDescendants = true,
                                            properties = AccessibleControlsDefaults.buildSliderSemantics(
                                                label = scrubberLabel,
                                                formattedState = scrubberState,
                                            ),
                                        )
                                        .layout { measurable, constraints ->
                                            val placeable = measurable.measure(constraints)
                                            val minHeightPx = 48.dp.roundToPx()
                                            val finalHeight = maxOf(placeable.height, minHeightPx)
                                            layout(placeable.width, finalHeight) {
                                                placeable.placeRelative(0, (finalHeight - placeable.height) / 2)
                                            }
                                        }
                                        .defaultMinSize(minHeight = 48.dp)
                                        .minimumInteractiveComponentSize(),
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("shared_media_video_timestamps"),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = SharedMediaLogic.formatMediaTimestamp(shownPosMs),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = videoOverlayColors.timestampColor,
                                        modifier = Modifier.testTag("shared_media_video_position"),
                                    )
                                    Text(
                                        text = if (durationMs > 0L) {
                                            SharedMediaLogic.formatMediaTimestamp(durationMs)
                                        } else {
                                            stringResource(R.string.world_shared_media_live)
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = videoOverlayColors.timestampColor,
                                        modifier = Modifier.testTag("shared_media_video_duration"),
                                    )
                                }
                            }
                        }
                    }
                }

                else -> {
                    Text(
                        text = activeStatus?.message?.resolve() ?: stringResource(R.string.world_shared_media_unsupported),
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier.padding(LocalLinkpointDensity.current.sectionSpacing),
                    )
                }
            }
        }

        // Transport Control Row (reflows cleanly at 320dp/360dp with all >= 48 dp touch targets)
        ThemedFlowActionRow(
            modifier = Modifier.testTag("shared_media_transport_row"),
            horizontalSpacing = 8.dp,
            verticalSpacing = 8.dp,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.CenterHorizontally),
        ) {
            if (canNavigate) {
                TransportCircleButton(
                    icon = LinkpointIcons.Nav.Back,
                    contentDescription = stringResource(UiComponentsR.string.world_map_back),
                    enabled = resolvedPlugin == MediaPlugin.WEB && webCanGoBack,
                    onClick = { webViewRef?.goBack() },
                    testTag = "shared_media_back",
                )
                TransportCircleButton(
                    icon = LinkpointIcons.Nav.Forward,
                    contentDescription = stringResource(R.string.world_shared_media_forward_cd),
                    enabled = resolvedPlugin == MediaPlugin.WEB && webCanGoForward,
                    onClick = { webViewRef?.goForward() },
                    testTag = "shared_media_forward",
                )
                TransportCircleButton(
                    icon = LinkpointIcons.Nav.Home,
                    contentDescription = stringResource(UiComponentsR.string.automation_landmark_home_chip),
                    enabled = activeEntry.homeUrl.isNotBlank(),
                    onClick = { navigateFromControls(activeEntry.homeUrl) },
                    testTag = "shared_media_home",
                )
            }

            // Prominent Play/Pause Pill
            ThemedClickableSurface(
                onClick = {
                    if (!canControl) {
                        activeStatus = SharedMediaRecovery.policyNotice(R.string.world_shared_media_error_playback_denied)
                        return@ThemedClickableSurface
                    }
                    if (isPlaying) {
                        if (targetId != null) {
                            session.pauseObjectMedia(targetId, activeFaceIndex)
                            refreshImpl()
                        }
                        exoPlayerRef?.pause()
                        webViewRef?.onPause()
                        isPlaying = false
                    } else {
                        val wasFatal = activeStatus?.isFatalCanvas == true
                        activeStatus = null
                        if (wasFatal) {
                            performReloadOrRetry()
                            return@ThemedClickableSurface
                        }
                        if (targetId != null) {
                            session.playObjectMedia(targetId, activeFaceIndex)
                            refreshImpl()
                        }
                        if (resolvedPlugin == MediaPlugin.VIDEO) {
                            val exo = exoPlayerRef
                            if (exo == null) {
                                reloadNonce++
                            } else {
                                if (exo.playbackState == Player.STATE_IDLE || exo.playbackState == Player.STATE_ENDED) {
                                    exo.prepare()
                                }
                                exo.playWhenReady = true
                                exo.play()
                            }
                        } else if (resolvedPlugin == MediaPlugin.WEB) {
                            val wv = webViewRef
                            if (wv == null) {
                                webViewGeneration++
                                reloadNonce++
                            } else {
                                wv.onResume()
                                if ((wv.url.isNullOrBlank() || wv.url == "about:blank") &&
                                    SharedMediaWebViewGuard.isSyntacticallyAllowedNavigationUrl(activeUrl)
                                ) {
                                    wv.loadUrlWithAppLocale(activeUrl, host)
                                }
                            }
                        }
                        isPlaying = true
                    }
                },
                enabled = canControl && activeUrl.isNotBlank(),
                color = contentCs.primaryContainer,
                contentColor = contentCs.onPrimaryContainer,
                shape = LocalLinkpointLook.current.buttonShape,
                modifier = Modifier
                    .defaultMinSize(minWidth = 72.dp, minHeight = 48.dp)
                    .testTag("shared_media_play_pause"),
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.controlHorizontalPadding, vertical = LocalLinkpointDensity.current.cardPadding),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (isPlaying) LinkpointIcons.Media.Pause else LinkpointIcons.Media.Play,
                        contentDescription = stringResource(if (isPlaying) ViewerHostR.string.media_action_pause else ViewerHostR.string.media_action_play),
                    )
                }
            }

            TransportCircleButton(
                icon = LinkpointIcons.Media.Stop,
                contentDescription = stringResource(WorldToolsR.string.world_sound_explorer_stop),
                enabled = canControl && activeUrl.isNotBlank(),
                onClick = { stopAllPlayback() },
                testTag = "shared_media_stop",
            )

            TransportCircleButton(
                icon = if (isMuted) LinkpointIcons.Media.VolumeMuted else LinkpointIcons.Media.VolumeOn,
                contentDescription = stringResource(if (isMuted) ViewerHostR.string.voice_action_unmute else ViewerHostR.string.voice_action_mute),
                stateDescription = AccessibleControlsDefaults.masterAudioMuteStateDescription(
                    isMuted,
                    stringResource(R.string.shell_master_audio_mute_state_muted),
                    stringResource(R.string.shell_master_audio_mute_state_unmuted),
                ),
                enabled = true,
                onClick = { isMuted = !isMuted },
                testTag = "shared_media_mute",
            )

            if (resolvedPlugin == MediaPlugin.VIDEO) {
                CastRouteButton(
                    castState = castState,
                    onClick = openCastPicker,
                    testTag = "shared_media_cast_button",
                )
            }
        }

        // Bottom Action Strip (all >= 48 dp touch targets, matching Stitch mockup)
        ThemedFlowActionRow(
            modifier = Modifier.testTag("shared_media_action_strip"),
        ) {
            val touchReach = remember(rlvaEnabled, rlvaRestrictions, quantizedAgentPos, obj.localId, hit.worldPoint) {
                session.queryRlvaTouchReach(
                    localId = obj.localId,
                    position = hit.worldPoint,
                    rlvaEnabled = rlvaEnabled,
                )
            }
            val touchBlockedByRlva = touchReach.blockedByRlva
            val disconnectedMsg = stringResource(UiComponentsR.string.shell_reconnecting_action_unavailable)

            ThemedChip(
                selected = null,
                onClick = {
                    if (touchBlockedByRlva) {
                        activeStatus = SharedMediaRecovery.touchBlockedNotice(
                            touchReach.maxDistanceMeters.takeIf {
                                touchReach.blockReason == RlvaTouchBlockReason.DISTANCE_EXCEEDED
                            },
                        )
                    } else if (runConnectedSessionAction(
                            session = session,
                            disconnectedMessage = disconnectedMsg,
                            onDisconnected = {
                                activeStatus = SharedMediaRecovery.policyNotice(
                                    UiComponentsR.string.shell_reconnecting_action_unavailable,
                                )
                            },
                        ) {
                            val _ = session.touchObject(obj.localId, activeFaceIndex, hit.worldPoint, hit.uv, hit.st, hit.normal, hit.binormal)
                        }
                    ) {
                        activeStatus = SharedMediaRecovery.politeInfo(
                            R.string.world_shared_media_status_touched_face,
                            activeFaceIndex,
                        )
                    }
                },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.Action.TouchInteract,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                label = {
                    Text(
                        text = props?.touchName?.takeIf { it.isNotBlank() } ?: stringResource(R.string.world_area_search_action_touch),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("shared_media_action_touch"),
            )
            ThemedChip(
                selected = showDetails,
                onClick = { showDetails = !showDetails },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.Status.Info,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                label = {
                    Text(
                        text = stringResource(R.string.world_shared_media_action_details),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("shared_media_action_details"),
            )
            if (!isHud) {
                ThemedChip(
                    selected = null,
                    onClick = { onFocusCamera(hit.worldPoint) },
                    leadingIcon = {
                        Icon(
                            imageVector = LinkpointIcons.World.FocusCamera,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    label = {
                        Text(
                            text = stringResource(R.string.world_shared_media_action_focus),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("shared_media_action_focus"),
                )
            }
            if (SharedMediaLogic.canOpenExternalUrl(activeUrl, isBlockedByGuard, domainFilterCheck)) {
                ThemedChip(
                    selected = null,
                    onClick = { openExternalUrl() },
                    leadingIcon = {
                        Icon(
                            imageVector = LinkpointIcons.Action.OpenExternal,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    label = {
                        Text(
                            text = stringResource(R.string.world_shared_media_action_open_external),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("shared_media_action_open_external"),
                )
            }
        }

        if (showDetails) {
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            ThemedSectionTitle(stringResource(R.string.world_shared_media_details_heading))
            ObjectDetailsSummary(
                hit = hit,
                props = props,
                ownerName = ownerName,
                creatorName = creatorName,
                mediaFace = SharedMediaLogic.ResolvedMediaFace(
                    faceIndex = activeFaceIndex,
                    entry = activeEntry,
                    isPickedFace = activeFaceIndex == hit.faceIndex,
                ),
                mediaImpl = implState,
            )
        }
    }
}
