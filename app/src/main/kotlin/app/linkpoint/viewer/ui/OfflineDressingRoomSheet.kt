package app.linkpoint.viewer.ui

import android.content.Context
import android.graphics.Bitmap
import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.OfflineOutfitEntry
import app.linkpoint.viewer.data.OutfitAppearanceSnapshot
import app.linkpoint.viewer.data.OutfitLookbookStore
import app.linkpoint.viewer.data.batterySaverEnabled
import app.linkpoint.viewer.data.loadCustomGrids
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.HingeSafeModalFrame
import app.linkpoint.viewer.ui.components.SkeletonDetail
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedModalDialog
import app.linkpoint.viewer.ui.components.ViewportBoundedPreviewContainer
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.resolveTabletModalBounds
import app.linkpoint.viewer.world.DressingRoomAssetAudit
import app.linkpoint.viewer.world.DressingRoomCameraState
import app.linkpoint.viewer.world.DressingRoomLightingPreset
import app.linkpoint.viewer.world.DressingRoomPosePreset
import app.linkpoint.viewer.world.DressingRoomPreFlightDecision
import app.linkpoint.viewer.world.DressingRoomRenderSettings
import app.linkpoint.viewer.world.DressingRoomViewportRenderer
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.OfflineDressingRoomAssetLoader
import app.linkpoint.viewer.world.OfflineDressingRoomRenderer
import app.linkpoint.viewer.world.PixelCopyCapturePolicy
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.evaluateDressingRoomPreFlight
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun handleDressingRoomTrimEvent(
    tier: MemoryTrimTier,
    onNormalTrim: (MemoryTrimTier) -> Unit,
    onAggressiveTrim: () -> Unit,
) {
    if (tier.isAggressive) {
        onAggressiveTrim()
    } else {
        onNormalTrim(tier)
    }
}

private data class DressingRoomLoadState(
    val loaded: Boolean = false,
    val snapshot: OutfitAppearanceSnapshot? = null,
    val initialAudit: DressingRoomAssetAudit? = null,
    val thumbnail: Bitmap? = null,
)

private data class DressingRoomStatusNotice(
    val message: String,
    val isError: Boolean,
)

/**
 * Strictly offline modal 3D dressing room launched from `OfflineOutfitsTab`.
 *
 * Reads only local [ViewerHost.outfitLookbookStore] snapshots/thumbnails and [ViewerHost.caches]
 * disk buckets, never touches `host.session` or network sockets, and releases its embedded
 * [OfflineDressingRoomRenderer] deterministically when dismissed.
 */
@Composable
internal fun OfflineDressingRoomSheet(
    host: ViewerHost,
    account: OfflineHubAccountOption,
    entry: OfflineOutfitEntry,
    fallbackTitle: String,
    isQueuedForNextLogin: Boolean,
    onQueueForNextLogin: () -> Unit,
    onThumbnailSaved: () -> Unit,
    onDismiss: () -> Unit,
    preFlightEvaluator: ((Context, RenderEngineBackend, FilamentGraphicsApi) -> DressingRoomPreFlightDecision)? = null,
    rendererFactory: (
        (
            Context,
            OutfitAppearanceSnapshot,
            DressingRoomPreFlightDecision,
            (DressingRoomAssetAudit) -> Unit,
        ) -> DressingRoomViewportRenderer
    )? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val displayTitle = entry.name?.takeIf { it.isNotBlank() } ?: fallbackTitle

    var thumbnailRefreshTick by remember(account.canonicalScope, entry.folderId) { mutableIntStateOf(0) }
    var force2DFallback by remember(account.canonicalScope, entry.folderId) { mutableStateOf(false) }
    var cameraState by remember(account.canonicalScope, entry.folderId) { mutableStateOf(DressingRoomCameraState.reset()) }
    var posePreset by remember(account.canonicalScope, entry.folderId) { mutableStateOf(DressingRoomPosePreset.NEUTRAL) }
    var lightingPreset by remember(account.canonicalScope, entry.folderId) { mutableStateOf(DressingRoomLightingPreset.SOFT_STUDIO) }
    var liveAudit by remember(account.canonicalScope, entry.folderId) { mutableStateOf<DressingRoomAssetAudit?>(null) }
    var statusNotice by remember(account.canonicalScope, entry.folderId) { mutableStateOf<DressingRoomStatusNotice?>(null) }
    var capturingThumbnail by remember(account.canonicalScope, entry.folderId) { mutableStateOf(false) }

    val customGrids by host.customGrids.collectAsStateWithLifecycle()
    val gridCacheKeyResolver: (String) -> String = remember(host.prefs, customGrids) {
        { rawGridKey ->
            val clean = rawGridKey.trim()
            if (clean.isEmpty()) {
                GridCacheKey.DEFAULT
            } else {
                val loadedGrids = host.prefs.loadCustomGrids()
                if (loadedGrids.any { it.key.trim().equals(clean, ignoreCase = true) }) {
                    host.prefs.canonicalGridCacheKey(clean, loadedGrids)
                } else {
                    GridCacheKey.sanitize(clean)
                }
            }
        }
    }

    val loadState by produceState(
        initialValue = DressingRoomLoadState(),
        keys = arrayOf(
            account.canonicalScope,
            account.gridCacheKey,
            entry.folderId,
            thumbnailRefreshTick,
            gridCacheKeyResolver,
        ),
    ) {
        value = withContext(Dispatchers.IO) {
            val snapshot = host.outfitLookbookStore.loadAppearanceSnapshot(account.canonicalScope, entry.folderId)
            val audit = snapshot?.let {
                OfflineDressingRoomAssetLoader.auditSnapshot(
                    snapshot = it,
                    gridKey = account.gridCacheKey,
                    assetCacheManager = host.caches,
                    gridCacheKeyResolver = gridCacheKeyResolver,
                )
            }
            val thumb = host.outfitLookbookStore.loadThumbnailBitmap(account.canonicalScope, entry.folderId)
            DressingRoomLoadState(
                loaded = true,
                snapshot = snapshot,
                initialAudit = audit,
                thumbnail = thumb,
            )
        }
    }

    val requestedBackend by host.renderEngineBackend.collectAsStateWithLifecycle()
    val filamentApiPreference by host.filamentGraphicsApi.collectAsStateWithLifecycle()
    val deviceTier by host.deviceTierState.collectAsStateWithLifecycle()
    val batterySaverEnabled by host.batterySaverEnabled.collectAsStateWithLifecycle()
    val frameRateCap by host.frameRateCap.collectAsStateWithLifecycle()
    val vsyncMode by host.vsyncMode.collectAsStateWithLifecycle()
    val renderSettings = remember(batterySaverEnabled, frameRateCap, vsyncMode) {
        DressingRoomRenderSettings(
            batterySaverEnabled = batterySaverEnabled,
            frameRateCap = frameRateCap,
            vsyncMode = vsyncMode,
        )
    }
    val preFlight = remember(context, requestedBackend, filamentApiPreference, preFlightEvaluator) {
        if (preFlightEvaluator != null) {
            preFlightEvaluator(context, requestedBackend, filamentApiPreference)
        } else {
            evaluateDressingRoomPreFlight(
                context = context,
                requestedBackend = requestedBackend,
                filamentApiPreference = filamentApiPreference,
            )
        }
    }
    val activeSnapshot = loadState.snapshot
    val rendererHolder = remember(
        activeSnapshot,
        account.gridCacheKey,
        gridCacheKeyResolver,
        preFlight,
        filamentApiPreference,
        force2DFallback,
        rendererFactory,
    ) {
        if (activeSnapshot == null || !preFlight.isFilamentSupported || force2DFallback) {
            null to false
        } else {
            try {
                val _ = host.prepareForOverlayRenderEngine(
                    deviceTier = host.deviceTier,
                    profile = host.memoryBudgetProfile,
                )
                val created = if (rendererFactory != null) {
                    rendererFactory(context, activeSnapshot, preFlight) { audit -> liveAudit = audit }
                } else {
                    OfflineDressingRoomRenderer(
                        context = context,
                        snapshot = activeSnapshot,
                        gridKey = account.gridCacheKey,
                        assetCacheManager = host.caches,
                        deviceTier = host.deviceTier,
                        memoryBudgetProfile = host.memoryBudgetProfile,
                        requestedFilamentApi = preFlight.activeFilamentApi,
                        filamentApiPreference = filamentApiPreference,
                        settings = DressingRoomRenderSettings(
                            batterySaverEnabled = host.batterySaverEnabled.value,
                            frameRateCap = host.frameRateCap.value,
                            vsyncMode = host.vsyncMode.value,
                        ),
                        gridCacheKeyResolver = gridCacheKeyResolver,
                        onAssetsLoaded = { audit -> liveAudit = audit },
                    )
                }
                created to false
            } catch (_: Throwable) {
                null to true
            }
        }
    }
    val activeRenderer = rendererHolder.first
    val rendererInitFailed = rendererHolder.second

    LaunchedEffect(activeRenderer, deviceTier) {
        activeRenderer?.applyDeviceTier(deviceTier)
    }

    LaunchedEffect(activeRenderer, renderSettings) {
        activeRenderer?.updateSettings(renderSettings)
    }

    LaunchedEffect(activeRenderer, cameraState) {
        activeRenderer?.updateCamera(cameraState)
    }

    LaunchedEffect(activeRenderer, posePreset) {
        activeRenderer?.setPosePreset(posePreset)
    }

    LaunchedEffect(activeRenderer, lightingPreset) {
        activeRenderer?.setLightingPreset(lightingPreset)
    }

    DisposableEffect(host, activeRenderer) {
        activeRenderer?.let(host::registerActiveRenderEngine)
        onDispose {
            activeRenderer?.let(host::unregisterActiveRenderEngine)
            activeRenderer?.destroy()
        }
    }

    val currentRenderer by rememberUpdatedState(activeRenderer)
    LaunchedEffect(host) {
        host.dressingRoomTrimEvent.drop(1).collect { event ->
            handleDressingRoomTrimEvent(
                tier = event.tier,
                onNormalTrim = { tier -> currentRenderer?.trimMemory(tier) },
                onAggressiveTrim = {
                    currentRenderer?.destroy()
                    force2DFallback = true
                },
            )
        }
    }

    val effectiveAudit = liveAudit ?: loadState.initialAudit
    val windowLayoutClass = LocalWindowLayoutClass.current
    val windowWidthDp = windowLayoutClass.widthDp.dp
    val windowHeightDp = windowLayoutClass.heightDp.dp
    val isTabletOrDesktop = resolveTabletModalBounds(
        windowWidthDp = windowWidthDp,
        windowHeightDp = windowHeightDp,
    ).isBoundedTabletModal

    ThemedModalDialog(
        onDismissRequest = onDismiss,
        paneTitle = displayTitle,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        hingeSafe = false,
        dimBehind = !isTabletOrDesktop,
        blurBackdrop = true,
    ) { dismiss ->
        HingeSafeModalFrame(
            paneContentAlignment = Alignment.Center,
            fillWindowWhenUnconstrained = isTabletOrDesktop,
            scrimColor = if (isTabletOrDesktop) MaterialTheme.colorScheme.scrim.copy(alpha = 0.55f) else Color.Unspecified,
            scrimTestTag = if (isTabletOrDesktop) "offline_dressing_room_scrim" else null,
            onScrimClick = if (isTabletOrDesktop) dismiss else null,
            paneTestTag = "hinge_safe_offline_dressing_room_pane",
        ) { activePane ->
            val bounds = resolveTabletModalBounds(
                windowWidthDp = windowWidthDp,
                windowHeightDp = windowHeightDp,
                safePaneWidthDp = if (activePane.isConstrained) activePane.paneWidthDp else Dp.Unspecified,
                safePaneHeightDp = if (activePane.isConstrained) activePane.paneHeightDp else Dp.Unspecified,
                tabletMaxWidthDp = 600.dp,
                desktopMaxWidthDp = 680.dp,
                tabletMaxHeightDp = 760.dp,
                phoneMaxHeightDp = 760.dp,
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .safeAreaChromePadding()
                    .padding(horizontal = if (bounds.isBoundedTabletModal) LocalLinkpointDensity.current.controlHorizontalPadding else LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.sectionSpacing),
                contentAlignment = Alignment.Center,
            ) {
                ThemedCard(
                    modifier = Modifier
                        .then(if (bounds.maxWidth != Dp.Unspecified) Modifier.widthIn(max = bounds.maxWidth) else Modifier)
                        .fillMaxWidth()
                        .heightIn(max = bounds.maxHeight)
                        .semantics { isTraversalGroup = true }
                        .pointerInput(Unit) {
                            // ui-audio-quiet: consumes interior sheet taps so backdrop scrim does not dismiss
                            detectTapGestures {}
                        }
                        .testTag("offline_dressing_room_sheet"),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    ) {
                        DressingRoomHeader(
                            title = displayTitle,
                            subtitle = account.displayLabel,
                            onClose = dismiss,
                        )

                        DressingRoomStatusBanners(
                            loadState = loadState,
                            isFilamentSupported = preFlight.isFilamentSupported,
                            rendererInitFailed = rendererInitFailed,
                            audit = effectiveAudit,
                        )

                        DressingRoomViewport(
                            loadState = loadState,
                            displayTitle = displayTitle,
                            renderer = activeRenderer,
                            onCameraTransform = { transform ->
                                val next = transform(cameraState)
                                cameraState = next
                                activeRenderer?.updateCamera(next)
                            },
                            onResetCamera = {
                                val reset = DressingRoomCameraState.reset()
                                cameraState = reset
                                activeRenderer?.updateCamera(reset)
                            },
                            canToggle3d = activeSnapshot != null && preFlight.isFilamentSupported && !rendererInitFailed,
                            showing2DFallback = activeRenderer == null,
                            onToggle2DFallback = { force2DFallback = !force2DFallback },
                        )

                        if (activeRenderer != null) {
                            DressingRoomCameraControls(
                                onCameraTransform = { transform ->
                                    val next = transform(cameraState)
                                    cameraState = next
                                    activeRenderer.updateCamera(next)
                                },
                            )
                        }

                        if (activeSnapshot != null) {
                            DressingRoomPoseSelector(
                                selected = posePreset,
                                onSelect = { next ->
                                    posePreset = next
                                    activeRenderer?.setPosePreset(next)
                                },
                            )

                            DressingRoomLightingSelector(
                                selected = lightingPreset,
                                onSelect = { next ->
                                    lightingPreset = next
                                    activeRenderer?.setLightingPreset(next)
                                },
                            )
                        }

                        statusNotice?.let { notice ->
                            if (notice.isError) {
                                ThemedInlineStatusBanner(
                                    message = notice.message,
                                    tone = StatusBadgeTone.ERROR,
                                    icon = LinkpointIcons.Status.Warning,
                                    liveRegionMode = LiveRegionMode.Assertive,
                                    modifier = Modifier.testTag("offline_dressing_room_notice"),
                                )
                            } else {
                                Text(
                                    text = notice.message,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .linkpointPoliteStatus(notice.message)
                                        .testTag("offline_dressing_room_notice"),
                                )
                            }
                        }

                        DressingRoomActionBar(
                            isQueuedForNextLogin = isQueuedForNextLogin,
                            canSavePortrait = activeRenderer != null && !capturingThumbnail,
                            onSavePortrait = {
                                val r = activeRenderer ?: return@DressingRoomActionBar
                                capturingThumbnail = true
                                val thumbnailCapturePolicy = PixelCopyCapturePolicy.FixedMaxLongEdge(
                                    maxOf(OutfitLookbookStore.MAX_THUMB_WIDTH, OutfitLookbookStore.MAX_THUMB_HEIGHT),
                                )
                                r.capturePortraitBitmap(capturePolicy = thumbnailCapturePolicy) { captured ->
                                    if (captured == null) {
                                        capturingThumbnail = false
                                        statusNotice = DressingRoomStatusNotice(
                                            message = context.getString(R.string.offline_dressing_room_portrait_failed),
                                            isError = true,
                                        )
                                        return@capturePortraitBitmap
                                    }
                                    scope.launch {
                                        val saved = try {
                                            withContext(Dispatchers.IO) {
                                                try {
                                                    host.outfitLookbookStore.saveThumbnail(
                                                        accountScope = account.canonicalScope,
                                                        folderId = entry.folderId,
                                                        source = captured,
                                                    )
                                                } finally {
                                                    if (!captured.isRecycled) {
                                                        captured.recycle()
                                                    }
                                                }
                                            }
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (_: Exception) {
                                            false
                                        }
                                        capturingThumbnail = false
                                        if (saved) {
                                            thumbnailRefreshTick += 1
                                            onThumbnailSaved()
                                            statusNotice = DressingRoomStatusNotice(
                                                message = context.getString(R.string.offline_dressing_room_portrait_saved),
                                                isError = false,
                                            )
                                        } else {
                                            statusNotice = DressingRoomStatusNotice(
                                                message = context.getString(R.string.offline_dressing_room_portrait_failed),
                                                isError = true,
                                            )
                                        }
                                    }
                                }
                            },
                            onQueueForNextLogin = onQueueForNextLogin,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DressingRoomHeader(
    title: String,
    subtitle: String,
    onClose: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .linkpointHeading()
                    .testTag("offline_dressing_room_title"),
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        ThemedIconButton(
            onClick = onClose,
            // ui-audio-quiet: closing modal sheet emits sheet close transition audio
            playInteractionSound = false,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("offline_dressing_room_close"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.Close,
                contentDescription = stringResource(R.string.offline_dressing_room_close_cd),
            )
        }
    }
}

@Composable
private fun DressingRoomStatusBanners(
    loadState: DressingRoomLoadState,
    isFilamentSupported: Boolean,
    rendererInitFailed: Boolean,
    audit: DressingRoomAssetAudit?,
) {
    if (!loadState.loaded) return
    when {
        loadState.snapshot == null -> {
            ThemedInlineStatusBanner(
                message = stringResource(R.string.offline_dressing_room_no_snapshot_banner),
                tone = StatusBadgeTone.PRIMARY,
                icon = LinkpointIcons.Status.Info,
                liveRegionMode = LiveRegionMode.Polite,
                modifier = Modifier.testTag("offline_dressing_room_asset_banner"),
            )
        }

        !isFilamentSupported || rendererInitFailed -> {
            ThemedInlineStatusBanner(
                message = stringResource(R.string.offline_dressing_room_backend_fallback_banner),
                tone = StatusBadgeTone.WARNING,
                icon = LinkpointIcons.Status.Warning,
                liveRegionMode = LiveRegionMode.Polite,
                modifier = Modifier.testTag("offline_dressing_room_asset_banner"),
            )
        }

        audit != null && audit.hasMissingAssets -> {
            val missingGeometryCount = audit.missingMeshes + audit.missingSculpts
            val missingTexturesCount = audit.missingTextures + audit.missingMaterials
            val missingMeshesLabel = pluralStringResource(
                R.plurals.offline_dressing_room_missing_meshes,
                missingGeometryCount,
                missingGeometryCount,
            )
            val missingTexturesLabel = pluralStringResource(
                R.plurals.offline_dressing_room_missing_textures,
                missingTexturesCount,
                missingTexturesCount,
            )
            ThemedInlineStatusBanner(
                message = stringResource(
                    R.string.offline_dressing_room_partial_assets_banner,
                    missingMeshesLabel,
                    missingTexturesLabel,
                ),
                tone = StatusBadgeTone.WARNING,
                icon = LinkpointIcons.Status.Warning,
                liveRegionMode = LiveRegionMode.Polite,
                modifier = Modifier.testTag("offline_dressing_room_asset_banner"),
            )
        }
    }
}

@Composable
private fun DressingRoomViewport(
    loadState: DressingRoomLoadState,
    displayTitle: String,
    renderer: DressingRoomViewportRenderer?,
    onCameraTransform: ((DressingRoomCameraState) -> DressingRoomCameraState) -> Unit,
    onResetCamera: () -> Unit,
    canToggle3d: Boolean,
    showing2DFallback: Boolean,
    onToggle2DFallback: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val currentOnCameraTransform by rememberUpdatedState(onCameraTransform)
    val imageBitmap = remember(loadState.thumbnail) {
        loadState.thumbnail?.takeIf { !it.isRecycled }?.asImageBitmap()
    }

    ViewportBoundedPreviewContainer(
        aspectRatio = 4f / 5f,
        compactHeightFraction = 0.55f,
        minHeight = 140.dp,
        previewModifier = Modifier
            .clip(LocalLinkpointLook.current.cardShape)
            .background(cs.surfaceContainerHigh)
            .testTag("offline_dressing_room_viewport"),
        contentAlignment = Alignment.Center,
    ) {
        when {
            !loadState.loaded -> {
                SkeletonDetail(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(densityTokens.cardPadding),
                )
            }

            renderer != null -> {
                val viewportCd = stringResource(R.string.offline_dressing_room_open_preview_cd, displayTitle)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .semantics { contentDescription = viewportCd }
                        .linkpointDpadCapture(
                            onCapturedKeyEvent = { event ->
                                if (event.type != KeyEventType.KeyDown) {
                                    false
                                } else {
                                    when (classifyKeypadZoomKey(event.key, event.type)) {
                                        KeypadZoomAction.ZOOM_IN -> {
                                            onCameraTransform { it.zoom(DRESSING_ROOM_ZOOM_IN_FACTOR) }
                                            return@linkpointDpadCapture true
                                        }

                                        KeypadZoomAction.ZOOM_OUT -> {
                                            onCameraTransform { it.zoom(DRESSING_ROOM_ZOOM_OUT_FACTOR) }
                                            return@linkpointDpadCapture true
                                        }

                                        null -> Unit
                                    }
                                    when (event.key) {
                                        Key.DirectionLeft -> {
                                            onCameraTransform { it.orbit(-DRESSING_ROOM_ORBIT_STEP_PX, 0f) }
                                            true
                                        }

                                        Key.DirectionRight -> {
                                            onCameraTransform { it.orbit(DRESSING_ROOM_ORBIT_STEP_PX, 0f) }
                                            true
                                        }

                                        Key.DirectionUp -> {
                                            onCameraTransform { it.orbit(0f, -DRESSING_ROOM_ORBIT_STEP_PX) }
                                            true
                                        }

                                        Key.DirectionDown -> {
                                            onCameraTransform { it.orbit(0f, DRESSING_ROOM_ORBIT_STEP_PX) }
                                            true
                                        }

                                        else -> false
                                    }
                                }
                            },
                        )
                        .pointerInput(renderer) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                currentOnCameraTransform { current ->
                                    current
                                        .orbit(pan.x, pan.y)
                                        .zoom(zoom)
                                }
                            }
                        }
                        .testTag("offline_dressing_room_3d_surface"),
                ) {
                    key(renderer) {
                        // Use TextureView so the 3D viewport honors rounded Compose clips and vertical scroll
                        // without SurfaceView corner bleed or header punch-through (see DialogCameraPreview).
                        AndroidView(
                            factory = { ctx -> TextureView(ctx) },
                            update = { view -> renderer.attach(view) },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }

            imageBitmap != null -> {
                Image(
                    bitmap = imageBitmap,
                    contentDescription = displayTitle,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("offline_dressing_room_2d_fallback"),
                )
            }

            else -> {
                Icon(
                    imageVector = LinkpointIcons.Avatar.Outfit,
                    contentDescription = null,
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("offline_dressing_room_2d_fallback"),
                )
            }
        }

        if (canToggle3d || renderer != null) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(LocalLinkpointDensity.current.menuItemVerticalPadding),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                if (renderer != null) {
                    ThemedIconButton(
                        onClick = onResetCamera,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("offline_dressing_room_reset_camera"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Refresh,
                            contentDescription = stringResource(R.string.offline_dressing_room_reset_camera_cd),
                        )
                    }
                }
                if (canToggle3d) {
                    val is3dActive = !showing2DFallback
                    val toggleLabel = stringResource(
                        if (is3dActive) {
                            R.string.offline_dressing_room_show_2d
                        } else {
                            R.string.offline_dressing_room_show_3d
                        },
                    )
                    val activeModeLabel = stringResource(
                        if (is3dActive) {
                            R.string.offline_dressing_room_show_3d
                        } else {
                            R.string.offline_dressing_room_show_2d
                        },
                    )
                    ThemedChip(
                        label = toggleLabel,
                        checked = is3dActive,
                        role = Role.Switch,
                        stateDescription = activeModeLabel,
                        onClick = onToggle2DFallback,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("offline_dressing_room_toggle_mode"),
                    )
                }
            }
        }
    }
}

private const val DRESSING_ROOM_ORBIT_STEP_PX: Float = 24f
private const val DRESSING_ROOM_ZOOM_IN_FACTOR: Float = 1.1f
private const val DRESSING_ROOM_ZOOM_OUT_FACTOR: Float = 0.9f

@Composable
private fun DressingRoomCameraControls(
    onCameraTransform: ((DressingRoomCameraState) -> DressingRoomCameraState) -> Unit,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    ThemedFlowActionRow(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("offline_dressing_room_camera_controls"),
        horizontalSpacing = densityTokens.listSpacing,
    ) {
        ThemedIconButton(
            onClick = { onCameraTransform { it.orbit(-DRESSING_ROOM_ORBIT_STEP_PX, 0f) } },
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("offline_dressing_room_orbit_left"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Nav.ChevronLeft,
                contentDescription = stringResource(R.string.offline_dressing_room_orbit_left_cd),
            )
        }
        ThemedIconButton(
            onClick = { onCameraTransform { it.orbit(DRESSING_ROOM_ORBIT_STEP_PX, 0f) } },
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("offline_dressing_room_orbit_right"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Nav.ChevronRight,
                contentDescription = stringResource(R.string.offline_dressing_room_orbit_right_cd),
            )
        }
        ThemedIconButton(
            onClick = { onCameraTransform { it.orbit(0f, -DRESSING_ROOM_ORBIT_STEP_PX) } },
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("offline_dressing_room_orbit_up"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Nav.ChevronUp,
                contentDescription = stringResource(R.string.offline_dressing_room_orbit_up_cd),
            )
        }
        ThemedIconButton(
            onClick = { onCameraTransform { it.orbit(0f, DRESSING_ROOM_ORBIT_STEP_PX) } },
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("offline_dressing_room_orbit_down"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Nav.ChevronDown,
                contentDescription = stringResource(R.string.offline_dressing_room_orbit_down_cd),
            )
        }
        ThemedIconButton(
            onClick = { onCameraTransform { it.zoom(DRESSING_ROOM_ZOOM_IN_FACTOR) } },
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("offline_dressing_room_zoom_in"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.Add,
                contentDescription = stringResource(R.string.offline_dressing_room_zoom_in_cd),
            )
        }
        ThemedIconButton(
            onClick = { onCameraTransform { it.zoom(DRESSING_ROOM_ZOOM_OUT_FACTOR) } },
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("offline_dressing_room_zoom_out"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.Decrease,
                contentDescription = stringResource(R.string.offline_dressing_room_zoom_out_cd),
            )
        }
    }
}

@Composable
private fun DressingRoomPoseSelector(
    selected: DressingRoomPosePreset,
    onSelect: (DressingRoomPosePreset) -> Unit,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    Column(verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing)) {
        Text(
            text = stringResource(R.string.offline_dressing_room_pose_label),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Medium,
        )
        ThemedFlowActionRow(
            modifier = Modifier
                .selectableGroup()
                .testTag("offline_dressing_room_pose_presets"),
            horizontalSpacing = densityTokens.listSpacing,
        ) {
            for (preset in DressingRoomPosePreset.entries) {
                val label = stringResource(posePresetLabelRes(preset))
                ThemedChip(
                    label = label,
                    selected = selected == preset,
                    role = Role.RadioButton,
                    onClick = { onSelect(preset) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_dressing_room_pose_${preset.name.lowercase()}"),
                )
            }
        }
    }
}

@Composable
private fun DressingRoomLightingSelector(
    selected: DressingRoomLightingPreset,
    onSelect: (DressingRoomLightingPreset) -> Unit,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    Column(verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing)) {
        Text(
            text = stringResource(R.string.offline_dressing_room_lighting_label),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Medium,
        )
        ThemedFlowActionRow(
            modifier = Modifier
                .selectableGroup()
                .testTag("offline_dressing_room_lighting_presets"),
            horizontalSpacing = densityTokens.listSpacing,
        ) {
            for (preset in DressingRoomLightingPreset.entries) {
                val label = stringResource(lightingPresetLabelRes(preset))
                ThemedChip(
                    label = label,
                    selected = selected == preset,
                    role = Role.RadioButton,
                    onClick = { onSelect(preset) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_dressing_room_light_${preset.name.lowercase()}"),
                )
            }
        }
    }
}

@Composable
private fun DressingRoomActionBar(
    isQueuedForNextLogin: Boolean,
    canSavePortrait: Boolean,
    onSavePortrait: () -> Unit,
    onQueueForNextLogin: () -> Unit,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val queueLabel = stringResource(
        if (isQueuedForNextLogin) {
            R.string.offline_hub_outfits_queued_next_login
        } else {
            R.string.offline_dressing_room_queue_next_login
        },
    )
    AdaptiveCardActionBar(
        actions = listOf(
            AdaptiveCardButtonAction(
                label = stringResource(R.string.offline_dressing_room_save_portrait),
                onClick = onSavePortrait,
                enabled = canSavePortrait,
                variant = ThemedButtonVariant.OUTLINED,
                icon = LinkpointIcons.Media.CameraSnapshot,
                contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                testTag = "offline_dressing_room_save_portrait",
            ),
            AdaptiveCardButtonAction(
                label = queueLabel,
                onClick = onQueueForNextLogin,
                variant = if (isQueuedForNextLogin) ThemedButtonVariant.TONAL else ThemedButtonVariant.PRIMARY,
                icon = if (isQueuedForNextLogin) LinkpointIcons.Status.Confirm else LinkpointIcons.World.Object3d,
                contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                stateDescription = queueLabel,
                testTag = "offline_dressing_room_queue_action",
            ),
        ),
        strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
        horizontalSpacing = densityTokens.listSpacing,
        verticalSpacing = densityTokens.listSpacing,
    )
}

private fun posePresetLabelRes(preset: DressingRoomPosePreset): Int = when (preset) {
    DressingRoomPosePreset.NEUTRAL -> R.string.offline_dressing_room_pose_neutral
    DressingRoomPosePreset.RELAXED -> R.string.offline_dressing_room_pose_relaxed
    DressingRoomPosePreset.WAVE -> R.string.offline_dressing_room_pose_wave
    DressingRoomPosePreset.HEROIC -> R.string.offline_dressing_room_pose_heroic
    DressingRoomPosePreset.EDITORIAL -> R.string.offline_dressing_room_pose_editorial
}

private fun lightingPresetLabelRes(preset: DressingRoomLightingPreset): Int = when (preset) {
    DressingRoomLightingPreset.SOFT_STUDIO -> R.string.offline_dressing_room_light_soft_studio
    DressingRoomLightingPreset.WARM_PORTRAIT -> R.string.offline_dressing_room_light_warm_portrait
    DressingRoomLightingPreset.RIM_DRAMA -> R.string.offline_dressing_room_light_rim_drama
    DressingRoomLightingPreset.NEUTRAL_DAYLIGHT -> R.string.offline_dressing_room_light_neutral_daylight
}
