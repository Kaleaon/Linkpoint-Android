package app.linkpoint.viewer.ui

import android.view.ViewGroup
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.data.MovementControlStyle
import app.linkpoint.viewer.theme.ResolvedDensityTokens
import app.linkpoint.viewer.ui.components.HapticEffect
import kotlinx.coroutines.launch

internal fun shouldCancelActiveTouchGestures(
    isActive: Boolean,
    isInPip: Boolean,
    anyOverlayOpen: Boolean,
    hudLoupeActive: Boolean,
): Boolean = (!isActive || isInPip) || (anyOverlayOpen && !hudLoupeActive)

internal fun resolveWorldHudSafeDrawingSides(
    shellOverlayInsets: PaddingValues,
    layoutDirection: LayoutDirection,
): WindowInsetsSides? {
    var sides: WindowInsetsSides? = null
    fun add(side: WindowInsetsSides) {
        sides = sides?.plus(side) ?: side
    }
    if (shellOverlayInsets.calculateStartPadding(layoutDirection) <= 0.dp) {
        add(WindowInsetsSides.Start)
    }
    if (shellOverlayInsets.calculateTopPadding() <= 0.dp) {
        add(WindowInsetsSides.Top)
    }
    if (shellOverlayInsets.calculateEndPadding(layoutDirection) <= 0.dp) {
        add(WindowInsetsSides.End)
    }
    if (shellOverlayInsets.calculateBottomPadding() <= 0.dp) {
        add(WindowInsetsSides.Bottom)
    }
    return sides
}

@Composable
internal fun Modifier.worldHudOverlayInsetPadding(shellOverlayInsets: PaddingValues): Modifier {
    val safeDrawingSides = resolveWorldHudSafeDrawingSides(
        shellOverlayInsets = shellOverlayInsets,
        layoutDirection = LocalLayoutDirection.current,
    )
    return this
        .then(
            if (safeDrawingSides != null) {
                Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(safeDrawingSides))
            } else {
                Modifier
            },
        )
        .padding(shellOverlayInsets)
}

@Composable
internal fun WorldScreenState.WorldViewportAndOverlayHost(
    onHudSharedMediaHostChanged: (ViewGroup) -> Unit,
    onHudSharedMediaHostReleased: (ViewGroup) -> Unit,
) {
    val shellOverlayInsets = LocalShellOverlayInsets.current
    val keypadActive = LocalKeypadMode.current.isKeypadActive
    val hudInsetModifier = Modifier.worldHudOverlayInsetPadding(shellOverlayInsets)
    val worldSoftKeyHudLabel = stringResource(R.string.world_soft_key_hud)
    val worldSoftKeyMoveLabel = stringResource(R.string.world_soft_key_move)
    val worldSoftKeySelectLabel = stringResource(R.string.shell_soft_key_select)
    val worldSoftKeyBackLabel = stringResource(R.string.shell_soft_key_back)

    RegisterSoftKeys(
        left = if (composeHudFocused) {
            SoftKeyAction(
                label = worldSoftKeyMoveLabel,
                onInvoke = { requestViewportFocus(clearComposeFocus = true) },
            )
        } else {
            SoftKeyAction(
                label = worldSoftKeyHudLabel,
                onInvoke = { releaseViewportFocusToHud() },
            )
        },
        center = SoftKeyAction(
            label = worldSoftKeySelectLabel,
            legendOnly = true,
        ),
        right = SoftKeyAction(
            label = worldSoftKeyBackLabel,
            onInvoke = {
                haltWorldInputs()
                onFocusChat()
            },
        ),
        enabled = shouldEnableWorldSoftKeys(
            isActive = isActive,
            isInPip = isInPip,
            zenMode = zenMode,
            theaterCockpitActive = theaterCockpitActive,
            anyOverlayOpen = anyOverlayOpen,
            textInputFocused = textInputFocused,
            imeVisible = imeVisible,
        ),
    )

    RegisterSoftKeys(
        left = null,
        center = SoftKeyAction(
            label = worldSoftKeySelectLabel,
            legendOnly = true,
        ),
        right = SoftKeyAction(
            label = worldSoftKeyBackLabel,
            onInvoke = { chatMiniFeedExpanded = false },
        ),
        enabled = isActive && !isInPip && !zenMode && chatMiniFeedExpanded,
    )

    RegisterSoftKeys(
        left = null,
        center = SoftKeyAction(
            label = worldSoftKeySelectLabel,
            legendOnly = true,
        ),
        right = SoftKeyAction(
            label = worldSoftKeyBackLabel,
            onInvoke = { hudEditLayoutMode = false },
        ),
        enabled = isActive && !isInPip && !zenMode && hudEditLayoutMode,
    )

    RegisterSoftKeys(
        left = null,
        center = SoftKeyAction(
            label = worldSoftKeySelectLabel,
            legendOnly = true,
        ),
        right = SoftKeyAction(
            label = worldSoftKeyBackLabel,
            onInvoke = { exitHud2dEditLayoutMode() },
        ),
        enabled = isActive && !isInPip && !zenMode && hud2dEditLayoutMode,
    )

    LaunchedEffect(isActive, isInPip, anyOverlayOpen) {
        if (!isActive || isInPip || anyOverlayOpen) {
            dragAndStylusState.clearStylusHover()
            renderer.clearViewportHover()
            if (shouldCancelActiveTouchGestures(
                    isActive = isActive,
                    isInPip = isInPip,
                    anyOverlayOpen = anyOverlayOpen,
                    hudLoupeActive = hudLoupeActive,
                )
            ) {
                renderer.cancelActiveTouchGestures()
            }
        }
    }

    val suppressViewportTouches = hud2dEditLayoutMode && !zenMode
    val suppressViewportHover = !isActive || isInPip || anyOverlayOpen || suppressViewportTouches
    DisposableEffect(renderer) {
        onDispose {
            renderer.setViewportTouchSuppressed(false)
            renderer.setViewportHoverSuppressed(false)
        }
    }
    LaunchedEffect(renderer, suppressViewportTouches) {
        renderer.setViewportTouchSuppressed(suppressViewportTouches)
    }
    LaunchedEffect(renderer, surfaceViewRef, suppressViewportHover) {
        renderer.setViewportHoverSuppressed(suppressViewportHover)
        surfaceViewRef?.setViewportPointerSuppressed(suppressViewportHover)
    }

    val worldDropTarget = remember(renderer, host, worldSnackbarHost, ctx) {
        dragAndStylusState.createDropTarget(
            context = ctx,
            renderer = renderer,
            host = host,
            scope = scope,
            onFeedback = { message, isError ->
                performHaptic(if (isError) HapticEffect.REJECT else HapticEffect.CONFIRM)
                val snackbarHost = worldSnackbarHost
                if (snackbarHost != null) {
                    scope.launch {
                        val _ = snackbarHost.showSnackbar(message)
                    }
                }
            },
        )
    }

    Box(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { dragAndStylusState.viewportOriginInRoot = it.positionInRoot() }
            .dragAndDropTarget(
                shouldStartDragAndDrop = InventoryDragPayload::hasInventoryMimeType,
                target = worldDropTarget,
            ),
    ) {
        HudSharedMediaOffscreenHost(
            onHostChanged = onHudSharedMediaHostChanged,
            onHostReleased = onHudSharedMediaHostReleased,
        )
        WorldViewportSurface(boxScope = this)
        val showStandardWorldHud = isActive && !isInPip && !theaterCockpitActive
        if (showStandardWorldHud) {
            WorldViewportLabelsAndReticle(boxScope = this)
            WorldStandardHudOverlayHost(
                hudInsetModifier = hudInsetModifier,
                keypadActive = keypadActive,
            )
            WorldRadialAndCaptureOverlays(boxScope = this)
            if (hudLoupeActive) {
                HudPrecisionLoupeOverlay(
                    snapshotBitmap = hudLoupeSnapshotBitmap,
                    reticleX = hudLoupeX,
                    reticleY = hudLoupeY,
                    pinOnRelease = hudLoupePinOnRelease,
                    onTogglePinOnRelease = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        hudLoupePinOnRelease = !hudLoupePinOnRelease
                    },
                    safeAreaInsets = WindowInsets.safeDrawing,
                    shellOverlayInsets = shellOverlayInsets,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        WorldTheaterAndSnapshotOverlays()
    }
}

internal fun WorldScreenState.resolveDesktopCameraHudPlacementAndObstacles(
    maxWidth: androidx.compose.ui.unit.Dp,
    maxHeight: androidx.compose.ui.unit.Dp,
    viewportMaxHeight: androidx.compose.ui.unit.Dp,
    isDesktopViewport: Boolean,
    isCompactPhone: Boolean,
    isTabletViewport: Boolean,
    isNarrowActionStack: Boolean,
    joystickDiameter: androidx.compose.ui.unit.Dp,
    bottomSlots: WorldHudBottomSlots,
    extraHudPadH: androidx.compose.ui.unit.Dp,
    extraHudPadBottom: androidx.compose.ui.unit.Dp,
    dockedTrailingDrawerActive: Boolean,
    trailingDrawerClearance: androidx.compose.ui.unit.Dp,
    hudBottomClearance: androidx.compose.ui.unit.Dp,
    anyBottomSheetExpanded: Boolean,
    showArPassthroughHud: Boolean,
    activeTopBanner: TopCenterBannerKind?,
    keypadActive: Boolean,
    fontScale: Float,
    largeTypeEnabled: Boolean,
    densityTokens: ResolvedDensityTokens,
): Pair<DesktopCameraHudPlacement?, List<HudRect>> {
    if (!isDesktopViewport || zenMode || imeVisible) {
        return null to emptyList()
    }
    val desktopCameraHudFallback = resolveDesktopCameraHudScaledFallbackDimensions(
        desktopCameraHudScale = hudOverlayLayout.desktopCameraHudScale,
    )
    val fallbackDesktopCameraHudWidthDp = desktopCameraHudFallback.panelWidthDp
    val fallbackDesktopCameraHudHeightDp = desktopCameraHudFallback.panelHeightDp
    val fallbackTaskbarWidthDp = desktopCameraHudFallback.taskbarToggleWidthDp
    val fallbackTaskbarHeightDp = desktopCameraHudFallback.taskbarToggleHeightDp
    val measuredDesktopCameraHudWidthDp = with(density) { desktopCameraHudWidthPx.toDp() }
    val measuredDesktopCameraHudHeightDp = with(density) { desktopCameraHudHeightPx.toDp() }
    val effectiveDesktopCameraHudWidthDp = if (measuredDesktopCameraHudWidthDp > 0.dp) {
        measuredDesktopCameraHudWidthDp
    } else {
        fallbackDesktopCameraHudWidthDp
    }
    val effectiveDesktopCameraHudHeightDp = if (measuredDesktopCameraHudHeightDp > 0.dp) {
        measuredDesktopCameraHudHeightDp
    } else {
        fallbackDesktopCameraHudHeightDp
    }
    val effectiveTaskbarWidthDp = with(density) { desktopCameraHudTaskbarWidthPx.toDp() }.let { measured ->
        if (measured > 0.dp) measured else fallbackTaskbarWidthDp
    }
    val effectiveTaskbarHeightDp = with(density) { desktopCameraHudTaskbarHeightPx.toDp() }.let { measured ->
        if (measured > 0.dp) measured else fallbackTaskbarHeightDp
    }
    val camFlyOnTrailingEdge = bottomSlots.camFlyHorizontalAlignment == Alignment.End
    val bottomEndClusterId = if (camFlyOnTrailingEdge) {
        Hud2dClusterId.ACTION_CLUSTER
    } else {
        Hud2dClusterId.MOVEMENT_PAD
    }
    val active2dOrientation = Hud2dLayoutOrientation.fromViewport(
        viewportWidthDp = maxWidth.value,
        viewportHeightDp = maxHeight.value,
    )
    val bottomEndClusterAtBottomEnd = isBottomClusterInBottomEndCorner(
        customPosition = hudOverlayLayout.clusterPositionFor(bottomEndClusterId, active2dOrientation),
    )
    val bottomEndClusterVisible = bottomEndClusterAtBottomEnd && if (camFlyOnTrailingEdge) {
        hudVisibility.showActionCluster || hud2dEditLayoutMode
    } else {
        shouldReserveMovementPadCluster(
            showMovementPadSetting = hudVisibility.showMovementPad,
            keypadActive = keypadActive,
            hud2dEditLayoutMode = hud2dEditLayoutMode,
        )
    }
    val (fallbackPadWidth, fallbackPadHeight) = computeMovementPadFallbackSizeDp(
        isNarrowToolbar = isNarrowActionStack,
        useDpad = movementControlStyle == MovementControlStyle.DPAD,
        autoHideWhenIdle = bottomSlots.autoHideWhenIdle,
        movementPadRevealed = movementPadRevealed,
        joystickDiameterDp = joystickDiameter,
        isTabletViewport = isTabletViewport,
        movementPadScale = hudOverlayLayout.movementPadScale,
    )
    val hasWornHud = displayedHud != null && rlvaCanShowHud
    val fallbackActionWidth = computeActionClusterFallbackWidthDp(
        compactActionRows = isNarrowActionStack,
        isSeated = isSeated,
        isGroundSitting = isGroundSitting,
        isFlying = isFlying,
        hasWornHud = hasWornHud,
        hudAdjustActive = hudEditLayoutMode,
        actionClusterScale = hudOverlayLayout.actionClusterScale,
    )
    val fallbackActionHeight = computeActionClusterFallbackHeightDp(
        compactActionRows = isNarrowActionStack,
        isSeated = isSeated,
        isGroundSitting = isGroundSitting,
        isFlying = isFlying,
        hasWornHud = hasWornHud,
        hudAdjustActive = hudEditLayoutMode,
        actionClusterScale = hudOverlayLayout.actionClusterScale,
    )
    val bannerActiveForDesktopHud = !showArPassthroughHud && activeTopBanner != null
    val measuredBannerHeightDp = with(density) { topBannerHeightPx.toDp() }
    val desktopMinimapClearance = computeMinimapAndBannerClearance(
        viewportWidthDp = maxWidth,
        viewportMaxHeightDp = viewportMaxHeight,
        hudTopClearance = hudTopClearance,
        hudBottomClearance = hudBottomClearance,
        measuredBannerHeight = measuredBannerHeightDp,
        isCompactPhone = isCompactPhone,
        bannerActive = bannerActiveForDesktopHud,
        camFlyOnTrailingEdge = camFlyOnTrailingEdge,
        measuredActionClusterHeight = with(density) { actionClusterHeightPx.toDp() },
        measuredMovementPadHeight = with(density) { movementPadHeightPx.toDp() },
        isNarrowActionStack = isNarrowActionStack,
        useDpad = movementControlStyle == MovementControlStyle.DPAD,
        autoHideWhenIdle = bottomSlots.autoHideWhenIdle,
        movementPadRevealed = movementPadRevealed,
        joystickDiameterDp = joystickDiameter,
        zenMode = zenMode,
        imeVisible = imeVisible,
        minimapScale = hudOverlayLayout.minimapScale,
        extraHorizontalInsetDp = extraHudPadH,
        minimapVisible = miniMapState.visible,
        minimapPanned = miniMapState.isPanned,
        anyBottomSheetExpanded = anyBottomSheetExpanded,
        trailingDrawerClearance = trailingDrawerClearance,
        desktopCameraHudVisible = desktopCameraHudVisible && !hud2dEditLayoutMode,
        measuredDesktopCameraHudHeight = measuredDesktopCameraHudHeightDp,
        extraBottomInsetDp = extraHudPadBottom,
        bottomEndClusterAtBottomEnd = bottomEndClusterAtBottomEnd,
        hasDesktopTaskbar = hasDesktopTaskbar,
        desktopCameraHudScale = hudOverlayLayout.desktopCameraHudScale,
        fontScale = fontScale,
        largeTypeEnabled = largeTypeEnabled,
        densityTokens = densityTokens,
    )
    val minimapBounds = if (
        !showArPassthroughHud &&
        miniMapState.visible &&
        !anyBottomSheetExpanded &&
        !dockedTrailingDrawerActive &&
        !hudOverlayLayout.clusterPositionsFor(active2dOrientation).containsKey(Hud2dClusterId.MINIMAP)
    ) {
        computeDefaultMinimapBounds(
            viewportWidthDp = maxWidth,
            viewportHeightDp = maxHeight,
            minimapTopClearance = desktopMinimapClearance.minimapTopClearance,
            minimapBudget = desktopMinimapClearance.minimapBudget,
            extraHorizontalInsetDp = extraHudPadH,
        )
    } else {
        null
    }
    val topBannerBounds = if (bannerActiveForDesktopHud) {
        computeTopBannerBounds(
            viewportWidthDp = maxWidth,
            hudTopClearance = hudTopClearance,
            topBannerLayout = desktopMinimapClearance.topBannerLayout,
            measuredBannerHeight = measuredBannerHeightDp,
        )
    } else {
        null
    }
    val placement = computeDesktopCameraHudPlacement(
        viewportWidthDp = maxWidth,
        viewportHeightDp = maxHeight,
        hudTopClearance = hudTopClearance,
        hudBottomClearance = hudBottomClearance,
        extraHorizontalInsetDp = extraHudPadH,
        extraBottomInsetDp = extraHudPadBottom,
        trailingDrawerClearance = trailingDrawerClearance,
        bottomEndClusterVisible = bottomEndClusterVisible,
        measuredBottomEndClusterHeight = if (camFlyOnTrailingEdge) {
            with(density) { actionClusterHeightPx.toDp() }
        } else {
            with(density) { movementPadHeightPx.toDp() }
        },
        fallbackBottomEndClusterHeight = if (camFlyOnTrailingEdge) {
            fallbackActionHeight
        } else {
            fallbackPadHeight
        },
        measuredBottomEndClusterWidth = if (camFlyOnTrailingEdge) {
            with(density) { actionClusterWidthPx.toDp() }
        } else {
            with(density) { movementPadWidthPx.toDp() }
        },
        fallbackBottomEndClusterWidth = if (camFlyOnTrailingEdge) {
            fallbackActionWidth
        } else {
            fallbackPadWidth
        },
        panelWidthDp = effectiveDesktopCameraHudWidthDp,
        panelHeightDp = effectiveDesktopCameraHudHeightDp,
        taskbarHeightDp = effectiveTaskbarHeightDp,
        hasDesktopTaskbar = hasDesktopTaskbar,
        minimapBounds = minimapBounds,
        topBannerBounds = topBannerBounds,
    )
    val obstacles = computeDesktopCameraHudObstacleRects(
        viewportWidthDp = maxWidth,
        viewportHeightDp = maxHeight,
        placement = placement,
        desktopCameraHudVisible = desktopCameraHudVisible,
        panelWidthDp = effectiveDesktopCameraHudWidthDp,
        panelHeightDp = effectiveDesktopCameraHudHeightDp,
        taskbarWidthDp = effectiveTaskbarWidthDp,
        taskbarHeightDp = effectiveTaskbarHeightDp,
        hasDesktopTaskbar = hasDesktopTaskbar,
    )
    return placement to obstacles
}
