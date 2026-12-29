package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.Map
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.DeviceTier
import app.linkpoint.viewer.MemoryTrimTier
import app.linkpoint.viewer.R
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.world.ArCoreFallbackReason
import app.linkpoint.viewer.world.CameraPassthroughUnavailableReason
import app.linkpoint.viewer.world.PixelCopyCapturePolicy
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.WorldStats
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor

internal fun WorldScreenState.solveActive2dClusterLayout(
    viewportWidthDp: Dp,
    viewportHeightDp: Dp,
    anyBottomSheetExpanded: Boolean,
    dockedTrailingDrawerActive: Boolean,
    chatBarVisible: Boolean,
    liveCaptionHeightPx: Int,
    protectedTopEndBounds: HudRect,
    trailingDrawerClearance: Dp,
    effectiveOneHandedMode: OneHandedHudMode = OneHandedHudMode.OFF,
    imeBottomInsetDp: Dp = 0.dp,
    activeTopBanner: TopCenterBannerKind? = null,
    topBannerLayout: TopBannerSlotLayout? = null,
    perfLagTopOffsetDp: Dp = 8.dp,
    perfLagEndPaddingDp: Dp = topStartEndPadding,
    minimapTopClearanceDp: Dp = HUD_MIN_TOP_BAR_HEIGHT,
    hudBottomClearanceDp: Dp = HUD_MIN_BOTTOM_BAR_HEIGHT,
    extraHudPadH: Dp = 0.dp,
    extraHudPadTop: Dp = 0.dp,
    extraHudPadBottom: Dp = 0.dp,
    macroStripObstacleBounds: HudRect? = null,
    extraFixedObstacles: List<HudRect> = emptyList(),
    keypadActive: Boolean = false,
    desktopCameraHudActive: Boolean = false,
    macroStripActive: Boolean = false,
    voiceCaptionsActive: Boolean = liveCaptionHeightPx > 0,
    hopItineraryActive: Boolean = false,
    desktopCameraHudEditEligible: Boolean = false,
    voiceCaptionsSupported: Boolean = true,
    voiceCaptionsBottomLayout: VoiceCaptionsBottomLayout? = null,
    sideToolbarRailObstacles: List<HudRect> = emptyList(),
    sideToolbarStartClearanceDp: Dp = 0.dp,
    sideToolbarEndClearanceDp: Dp = 0.dp,
): WorldHudSlotLayout.Hud2dActiveLayoutSolution {
    val activeOrientation = Hud2dLayoutOrientation.fromViewport(
        viewportWidthDp = viewportWidthDp.value,
        viewportHeightDp = viewportHeightDp.value,
    )
    val activeClusterPositions = hudOverlayLayout.clusterPositionsFor(activeOrientation)
    if (zenMode || effectiveOneHandedMode.isActive || (!hud2dEditLayoutMode && activeClusterPositions.isEmpty())) {
        return WorldHudSlotLayout.Hud2dActiveLayoutSolution(
            placements = emptyMap(),
            previewContext = null,
        )
    }
    val hasRenderedTelemetry = hudVisibility.showPerformanceOverlays &&
        (perfMonitorEnabled || showRenderStats || showLagMeter)
    val activeSpecs = ArrayList<WorldHudSlotLayout.Hud2dClusterLayoutSpec>(Hud2dClusterId.entries.size)
    val fixedObstacles = ArrayList<HudRect>(Hud2dClusterId.entries.size + extraFixedObstacles.size + sideToolbarRailObstacles.size + 2)
    fixedObstacles.addAll(extraFixedObstacles)
    fixedObstacles.addAll(sideToolbarRailObstacles)
    if (!macroStripActive && macroStripObstacleBounds != null && macroStripObstacleBounds.width > 0f && macroStripObstacleBounds.height > 0f) {
        fixedObstacles.add(macroStripObstacleBounds)
    }
    WorldHudSlotLayout.resolveTopBannerFixedObstacle(
        activeTopBanner = activeTopBanner,
        isOneHandedActive = effectiveOneHandedMode.isActive,
        topBannerLayout = topBannerLayout,
        viewportWidthDp = viewportWidthDp.value,
        viewportHeightDp = viewportHeightDp.value,
        hudTopClearanceDp = hudTopClearance.value,
        measuredBannerHeightDp = with(density) { topBannerHeightPx.toDp().value },
    )?.let { fixedObstacles.add(it) }
    for (clusterId in Hud2dClusterId.entries) {
        val isClusterActive = when (clusterId) {
            Hud2dClusterId.TOP_ESSENTIALS -> hudVisibility.showTopEssentialsBar || hud2dEditLayoutMode

            Hud2dClusterId.PERF_LAG -> hasRenderedTelemetry || hud2dEditLayoutMode

            Hud2dClusterId.MINIMAP -> (miniMapState.visible && !anyBottomSheetExpanded && !dockedTrailingDrawerActive) || hud2dEditLayoutMode

            Hud2dClusterId.MOVEMENT_PAD -> !imeVisible && shouldReserveMovementPadCluster(
                showMovementPadSetting = hudVisibility.showMovementPad,
                keypadActive = keypadActive,
                hud2dEditLayoutMode = hud2dEditLayoutMode,
            )

            Hud2dClusterId.ACTION_CLUSTER -> !imeVisible && (hudVisibility.showActionCluster || hud2dEditLayoutMode)

            Hud2dClusterId.CHAT_BAR -> (chatBarVisible && activeTool.presentationMode != WorldToolPresentationMode.DOCKED_VIEWPORT && !camControlsExpanded) || hud2dEditLayoutMode

            Hud2dClusterId.DESKTOP_CAMERA_HUD -> isSecondary2dClusterActiveForLayout(
                clusterId = clusterId,
                liveActive = desktopCameraHudActive,
                hud2dEditLayoutMode = hud2dEditLayoutMode,
                activeToolPresentationMode = activeTool.presentationMode,
                desktopCameraHudEditEligible = desktopCameraHudEditEligible,
            )

            Hud2dClusterId.MACRO_STRIP -> isSecondary2dClusterActiveForLayout(
                clusterId = clusterId,
                liveActive = macroStripActive,
                hud2dEditLayoutMode = hud2dEditLayoutMode,
                activeToolPresentationMode = activeTool.presentationMode,
                imeVisible = imeVisible,
            )

            Hud2dClusterId.VOICE_CAPTIONS -> isSecondary2dClusterActiveForLayout(
                clusterId = clusterId,
                liveActive = voiceCaptionsActive,
                hud2dEditLayoutMode = hud2dEditLayoutMode,
                activeToolPresentationMode = activeTool.presentationMode,
                camControlsExpanded = camControlsExpanded,
                voiceCaptionsSupported = voiceCaptionsSupported,
            )

            Hud2dClusterId.HOP_ITINERARY -> isSecondary2dClusterActiveForLayout(
                clusterId = clusterId,
                liveActive = hopItineraryActive,
                hud2dEditLayoutMode = hud2dEditLayoutMode,
                activeToolPresentationMode = activeTool.presentationMode,
            )
        }
        if (!isClusterActive) continue
        val measured = hud2dClusterSizesDp[clusterId]
        val usesGrid = hud2dEditLayoutMode || activeClusterPositions.containsKey(clusterId)
        if (usesGrid) {
            val widthDp = (measured?.first ?: 48f).coerceAtLeast(48f)
            val heightDp = (measured?.second ?: 48f).coerceAtLeast(48f)
            activeSpecs.add(
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                    clusterId = clusterId,
                    widthDp = widthDp,
                    heightDp = heightDp,
                    customPosition = activeClusterPositions[clusterId],
                ),
            )
        } else {
            if (clusterId == Hud2dClusterId.PERF_LAG && measured != null && (measured.first <= 0f || measured.second <= 0f)) {
                continue
            }
            val widthDp = measured?.first?.takeIf { it > 0f } ?: 48f
            val heightDp = measured?.second?.takeIf { it > 0f } ?: 48f
            fixedObstacles.add(
                WorldHudSlotLayout.computeDefaultClusterBounds(
                    clusterId = clusterId,
                    viewportWidthDp = viewportWidthDp.value,
                    viewportHeightDp = viewportHeightDp.value,
                    clusterWidthDp = widthDp,
                    clusterHeightDp = heightDp,
                    thumbstickPlacement = thumbstickPlacement,
                    topStartEndPaddingDp = topStartEndPadding.value,
                    perfLagTopOffsetDp = perfLagTopOffsetDp.value,
                    perfLagEndPaddingDp = perfLagEndPaddingDp.value,
                    minimapTopClearanceDp = minimapTopClearanceDp.value,
                    hudBottomClearanceDp = hudBottomClearanceDp.value,
                    extraHudPadHDp = extraHudPadH.value,
                    extraHudPadTopDp = extraHudPadTop.value,
                    extraHudPadBottomDp = extraHudPadBottom.value,
                    trailingDrawerClearanceDp = trailingDrawerClearance.value,
                    hudTopClearanceDp = hudTopClearance.value,
                    activeTopBanner = activeTopBanner != null && !effectiveOneHandedMode.isActive,
                    measuredBannerHeightDp = with(density) { topBannerHeightPx.toDp().value },
                    topBannerLayout = topBannerLayout,
                    voiceCaptionsBottomLayout = voiceCaptionsBottomLayout,
                    sideToolbarStartClearanceDp = sideToolbarStartClearanceDp.value,
                    sideToolbarEndClearanceDp = sideToolbarEndClearanceDp.value,
                ),
            )
        }
    }
    val placements = WorldHudSlotLayout.solve2dClusterLayout(
        viewportWidthDp = viewportWidthDp.value,
        viewportHeightDp = viewportHeightDp.value,
        clusters = activeSpecs,
        layoutSettings = hudOverlayLayout,
        thumbstickPlacement = thumbstickPlacement,
        protectedTopEndBounds = protectedTopEndBounds,
        trailingDrawerClearanceDp = trailingDrawerClearance.value,
        imeBottomInsetDp = imeBottomInsetDp.value,
        fixedObstacles = fixedObstacles,
        sideToolbarStartClearanceDp = sideToolbarStartClearanceDp.value,
        sideToolbarEndClearanceDp = sideToolbarEndClearanceDp.value,
    )
    val safeArea = WorldHudSlotLayout.compute2dSafeArea(
        viewportWidthDp = viewportWidthDp.value,
        viewportHeightDp = viewportHeightDp.value,
        layoutSettings = hudOverlayLayout,
        trailingDrawerClearanceDp = trailingDrawerClearance.value,
        imeBottomInsetDp = imeBottomInsetDp.value,
        sideToolbarStartClearanceDp = sideToolbarStartClearanceDp.value,
        sideToolbarEndClearanceDp = sideToolbarEndClearanceDp.value,
    )
    val previewContext = WorldHudSlotLayout.Hud2dDragPreviewContext(
        viewportWidthDp = viewportWidthDp.value,
        viewportHeightDp = viewportHeightDp.value,
        safeArea = safeArea,
        clusters = activeSpecs,
        resolvedSiblingBounds = placements.mapValues { (_, placement) -> placement.bounds },
        layoutSettings = hudOverlayLayout,
        thumbstickPlacement = thumbstickPlacement,
        protectedTopEndBounds = protectedTopEndBounds,
        trailingDrawerClearanceDp = trailingDrawerClearance.value,
        imeBottomInsetDp = imeBottomInsetDp.value,
        fixedObstacles = fixedObstacles,
    )
    return WorldHudSlotLayout.Hud2dActiveLayoutSolution(
        placements = placements,
        previewContext = previewContext,
    )
}

internal fun isSecondary2dClusterActiveForLayout(
    clusterId: Hud2dClusterId,
    liveActive: Boolean,
    hud2dEditLayoutMode: Boolean,
    activeToolPresentationMode: WorldToolPresentationMode,
    imeVisible: Boolean = false,
    camControlsExpanded: Boolean = false,
    desktopCameraHudEditEligible: Boolean = false,
    voiceCaptionsSupported: Boolean = true,
): Boolean {
    val allowSecondaryEditPlaceholders = hud2dEditLayoutMode &&
        activeToolPresentationMode != WorldToolPresentationMode.DOCKED_VIEWPORT
    return when (clusterId) {
        Hud2dClusterId.DESKTOP_CAMERA_HUD -> liveActive || (allowSecondaryEditPlaceholders && desktopCameraHudEditEligible)
        Hud2dClusterId.MACRO_STRIP -> liveActive || (allowSecondaryEditPlaceholders && !imeVisible)
        Hud2dClusterId.VOICE_CAPTIONS -> liveActive || (allowSecondaryEditPlaceholders && voiceCaptionsSupported && !camControlsExpanded)
        Hud2dClusterId.HOP_ITINERARY -> liveActive || allowSecondaryEditPlaceholders
        else -> liveActive
    }
}

internal fun WorldScreenState.solveActive2dClusterPlacements(
    viewportWidthDp: Dp,
    viewportHeightDp: Dp,
    anyBottomSheetExpanded: Boolean,
    dockedTrailingDrawerActive: Boolean,
    chatBarVisible: Boolean,
    liveCaptionHeightPx: Int,
    protectedTopEndBounds: HudRect,
    trailingDrawerClearance: Dp,
    effectiveOneHandedMode: OneHandedHudMode = OneHandedHudMode.OFF,
    imeBottomInsetDp: Dp = 0.dp,
    activeTopBanner: TopCenterBannerKind? = null,
    topBannerLayout: TopBannerSlotLayout? = null,
    perfLagTopOffsetDp: Dp = 8.dp,
    perfLagEndPaddingDp: Dp = topStartEndPadding,
    minimapTopClearanceDp: Dp = HUD_MIN_TOP_BAR_HEIGHT,
    hudBottomClearanceDp: Dp = HUD_MIN_BOTTOM_BAR_HEIGHT,
    extraHudPadH: Dp = 0.dp,
    extraHudPadTop: Dp = 0.dp,
    extraHudPadBottom: Dp = 0.dp,
    macroStripObstacleBounds: HudRect? = null,
    extraFixedObstacles: List<HudRect> = emptyList(),
    keypadActive: Boolean = false,
    desktopCameraHudActive: Boolean = false,
    macroStripActive: Boolean = false,
    voiceCaptionsActive: Boolean = liveCaptionHeightPx > 0,
    hopItineraryActive: Boolean = false,
    desktopCameraHudEditEligible: Boolean = false,
    voiceCaptionsSupported: Boolean = true,
    sideToolbarRailObstacles: List<HudRect> = emptyList(),
    sideToolbarStartClearanceDp: Dp = 0.dp,
    sideToolbarEndClearanceDp: Dp = 0.dp,
): Map<Hud2dClusterId, WorldHudSlotLayout.Hud2dResolvedClusterPlacement> = solveActive2dClusterLayout(
    viewportWidthDp = viewportWidthDp,
    viewportHeightDp = viewportHeightDp,
    anyBottomSheetExpanded = anyBottomSheetExpanded,
    dockedTrailingDrawerActive = dockedTrailingDrawerActive,
    chatBarVisible = chatBarVisible,
    liveCaptionHeightPx = liveCaptionHeightPx,
    protectedTopEndBounds = protectedTopEndBounds,
    trailingDrawerClearance = trailingDrawerClearance,
    effectiveOneHandedMode = effectiveOneHandedMode,
    imeBottomInsetDp = imeBottomInsetDp,
    activeTopBanner = activeTopBanner,
    topBannerLayout = topBannerLayout,
    perfLagTopOffsetDp = perfLagTopOffsetDp,
    perfLagEndPaddingDp = perfLagEndPaddingDp,
    minimapTopClearanceDp = minimapTopClearanceDp,
    hudBottomClearanceDp = hudBottomClearanceDp,
    extraHudPadH = extraHudPadH,
    extraHudPadTop = extraHudPadTop,
    extraHudPadBottom = extraHudPadBottom,
    macroStripObstacleBounds = macroStripObstacleBounds,
    extraFixedObstacles = extraFixedObstacles,
    keypadActive = keypadActive,
    desktopCameraHudActive = desktopCameraHudActive,
    macroStripActive = macroStripActive,
    voiceCaptionsActive = voiceCaptionsActive,
    hopItineraryActive = hopItineraryActive,
    desktopCameraHudEditEligible = desktopCameraHudEditEligible,
    voiceCaptionsSupported = voiceCaptionsSupported,
    sideToolbarRailObstacles = sideToolbarRailObstacles,
    sideToolbarStartClearanceDp = sideToolbarStartClearanceDp,
    sideToolbarEndClearanceDp = sideToolbarEndClearanceDp,
).placements

internal const val HUD_LOUPE_MAX_LONG_EDGE_CONSTRAINED_PX = 640
internal const val HUD_LOUPE_MAX_LONG_EDGE_STANDARD_PX = 1080
internal const val PASSTHROUGH_SNAPSHOT_MAX_LONG_EDGE_CONSTRAINED_PX = 1280
internal const val PASSTHROUGH_SNAPSHOT_MAX_LONG_EDGE_STANDARD_PX = 1920

internal fun resolveHudLoupeMaxLongEdgePx(
    deviceTier: DeviceTier,
    batterySaver: Boolean,
): Int = if (deviceTier == DeviceTier.CONSTRAINED || batterySaver) {
    HUD_LOUPE_MAX_LONG_EDGE_CONSTRAINED_PX
} else {
    HUD_LOUPE_MAX_LONG_EDGE_STANDARD_PX
}

internal fun resolvePassthroughSnapshotMaxLongEdgePx(
    deviceTier: DeviceTier,
): Int = when (deviceTier) {
    DeviceTier.CONSTRAINED -> PASSTHROUGH_SNAPSHOT_MAX_LONG_EDGE_CONSTRAINED_PX
    DeviceTier.STANDARD, DeviceTier.HIGH_END -> PASSTHROUGH_SNAPSHOT_MAX_LONG_EDGE_STANDARD_PX
}

internal fun resolveSnapshotCaptureMaxLongEdgePx(
    deviceTier: DeviceTier,
    batterySaver: Boolean,
    thermalProtectionActive: Boolean,
): Int = PixelCopyCapturePolicy.TierAwareViewport(
    deviceTier = deviceTier,
    batterySaverEnabled = batterySaver,
    thermalProtectionActive = thermalProtectionActive,
).resolveMaxLongEdgePx(srcWidth = 0, srcHeight = 0)

internal fun shouldCaptureSnapshotBeforeFrame(
    colorGradingActive: Boolean,
    hasReferenceLook: Boolean,
    activeBackend: RenderEngineBackend,
    deviceTier: DeviceTier,
    batterySaver: Boolean,
    thermalProtectionActive: Boolean,
): Boolean = (colorGradingActive || hasReferenceLook) &&
    activeBackend == RenderEngineBackend.FILAMENT &&
    deviceTier != DeviceTier.CONSTRAINED &&
    !batterySaver &&
    !thermalProtectionActive

internal fun applySnapshotPreviewMemoryTrim(
    tier: MemoryTrimTier,
    canDismiss: Boolean,
    dropBeforeBitmap: () -> Unit,
    clearPreview: () -> Unit,
) {
    when (tier) {
        MemoryTrimTier.MODERATE,
        MemoryTrimTier.NORMAL,
        -> dropBeforeBitmap()

        MemoryTrimTier.AGGRESSIVE -> {
            if (canDismiss) {
                clearPreview()
            } else {
                dropBeforeBitmap()
            }
        }
    }
}

internal fun isSevereAdaptiveFrameBudget(stats: WorldStats): Boolean {
    val effectiveBudgetTier = stats.thermalGovernor?.budgetTier ?: stats.budgetTier
    return effectiveBudgetTier.equals(AdaptiveFrameGovernor.BudgetTier.CONSERVE.name, ignoreCase = true)
}

internal fun resolveCameraPassthroughNoticeRes(
    unavailableReason: CameraPassthroughUnavailableReason,
    arCoreFallbackReason: ArCoreFallbackReason,
): Int? = when (unavailableReason) {
    CameraPassthroughUnavailableReason.UNSUPPORTED_BACKEND ->
        R.string.world_phototools_passthrough_unavailable_backend

    CameraPassthroughUnavailableReason.NO_CAMERA_HARDWARE ->
        R.string.world_phototools_passthrough_unavailable_no_camera

    CameraPassthroughUnavailableReason.PERMISSION_DENIED ->
        R.string.world_phototools_passthrough_unavailable_permission

    CameraPassthroughUnavailableReason.THERMAL_THROTTLED ->
        R.string.world_phototools_passthrough_paused_thermal

    CameraPassthroughUnavailableReason.BATTERY_SAVER ->
        R.string.world_phototools_passthrough_paused_battery_saver

    CameraPassthroughUnavailableReason.MEMORY_TRIMMED ->
        R.string.world_phototools_passthrough_paused_memory

    CameraPassthroughUnavailableReason.NONE -> when (arCoreFallbackReason) {
        ArCoreFallbackReason.FRONT_CAMERA ->
            R.string.world_phototools_arcore_fallback_front_camera

        ArCoreFallbackReason.CONSTRAINED_DEVICE_TIER ->
            R.string.world_phototools_arcore_fallback_constrained_tier

        ArCoreFallbackReason.ADAPTIVE_BUDGET_CONSERVE ->
            R.string.world_phototools_arcore_fallback_performance_budget

        ArCoreFallbackReason.ARCORE_UNSUPPORTED ->
            R.string.world_phototools_arcore_fallback_unsupported

        ArCoreFallbackReason.ARCORE_INSTALL_REQUIRED ->
            R.string.world_phototools_arcore_fallback_install_required

        ArCoreFallbackReason.ARCORE_SESSION_FAILED ->
            R.string.world_phototools_arcore_fallback_session_failed

        ArCoreFallbackReason.NONE -> null
    }
}
