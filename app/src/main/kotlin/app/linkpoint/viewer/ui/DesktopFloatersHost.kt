package app.linkpoint.viewer.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.CompanionWindowLauncher
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.layout.LayoutPackStateController
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpLayoutState
import app.linkpoint.viewer.layout.LpPanelDef
import app.linkpoint.viewer.layout.LpPanelState
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.LocalEmbeddedInFloater
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.UnifiedSoundSection
import app.linkpoint.viewer.ui.components.UnifiedSoundSheetContent
import app.linkpoint.viewer.ui.components.accessibleOverlayPane
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import kotlinx.coroutines.CancellationException
import kotlin.math.roundToInt
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.feature.social.R as FeatureSocialR

/** Desktop screen presentation mode matching `linkpoint-design` `constants.js` `desktopMode`. */
enum class DesktopScreenMode {
    BASE_WORLD,
    FLOATER,
    MODAL_OVERLAY,
}

private val DESKTOP_MODAL_OVERLAY_IDS: Set<String> = setOf(
    "login",
    "connecting",
    "appearance_sheet",
    "settings_backup",
)

/**
 * Returns true when desktop floater mode is active, Zen mode is off, 2D HUD edit mode is off, and
 * at least one non-`world_3d` registry panel is currently open and not minimized.
 */
internal fun hasVisibleDesktopFloaters(
    layoutState: LpLayoutState,
    desktopFloatersActive: Boolean,
    hud2dEditLayoutMode: Boolean = false,
): Boolean {
    if (!desktopFloatersActive || layoutState.zen || hud2dEditLayoutMode) return false
    return layoutState.panels.any { (panelId, panelState) ->
        if (panelId == "world_3d") return@any false
        if (LpLayoutModel.def(panelId) == null) return@any false
        panelState.open && !panelState.minimised
    }
}

/** Classifies a desktop screen or panel ID into base world, floater, or centered modal overlay. */
internal fun resolveDesktopScreenMode(screenId: String): DesktopScreenMode = when (screenId.trim().lowercase()) {
    "world_3d", "world" -> DesktopScreenMode.BASE_WORLD
    in DESKTOP_MODAL_OVERLAY_IDS -> DesktopScreenMode.MODAL_OVERLAY
    else -> DesktopScreenMode.FLOATER
}

/**
 * Resolves the on-canvas floating rectangle for [panelId] in [DesktopFloatersHost].
 *
 * Uses persisted `floatRectDp` when present; otherwise derives a deterministic, non-overlapping
 * desktop default placement clamped inside [viewport] via [LayoutPackStateController.enforceFloaterRect].
 */
internal fun resolveDesktopFloaterRect(
    panelId: String,
    panelState: LpPanelState,
    viewport: LpViewport,
    packKey: String,
    shaded: Boolean = false,
    headerHeightDp: Int = LayoutPackStateController.DEFAULT_SHADED_HEADER_HEIGHT_DP,
): LpRect {
    panelState.floatRectDp?.let { existing ->
        return LayoutPackStateController.enforceFloaterRect(
            rect = existing,
            viewport = viewport,
            shaded = shaded,
            headerHeightDp = headerHeightDp,
        )
    }
    val geometry = LpLayoutModel.geometryFor(packKey)
    val defaultW = geometry.floatingDefaultWidthDp.coerceAtLeast(LayoutPackStateController.MIN_FLOATER_WIDTH_DP)
    val defaultH = geometry.floatingDefaultHeightDp.coerceAtLeast(LayoutPackStateController.MIN_FLOATER_HEIGHT_DP)
    val margin = 16
    val raw = when (panelId) {
        "chat" -> LpRect(
            xDp = margin,
            yDp = (viewport.height - defaultH - margin).coerceAtLeast(margin),
            widthDp = defaultW.coerceAtLeast(440),
            heightDp = defaultH.coerceAtMost(320).coerceAtLeast(220),
        )

        "friends" -> LpRect(
            xDp = margin,
            yDp = margin,
            widthDp = 340,
            heightDp = 420,
        )

        "radar" -> LpRect(
            xDp = (viewport.width - 340 - margin).coerceAtLeast(margin),
            yDp = margin,
            widthDp = 340,
            heightDp = 380,
        )

        "inventory" -> LpRect(
            xDp = (viewport.width - 420 - margin).coerceAtLeast(margin),
            yDp = (viewport.height - 460 - margin).coerceAtLeast(margin),
            widthDp = 420,
            heightDp = 440,
        )

        "map" -> LpRect(
            xDp = ((viewport.width - 460) / 2).coerceAtLeast(margin),
            yDp = margin + 24,
            widthDp = 460,
            heightDp = 400,
        )

        else -> {
            val secondaryInventoryNum = LpLayoutModel.inventoryInstanceNumber(panelId)?.takeIf { it >= 2 }
            if (secondaryInventoryNum != null) {
                val offset = (secondaryInventoryNum - 1) * LpLayoutModel.FLOAT_CASCADE_DP
                LpRect(
                    xDp = (viewport.width - 420 - margin - 436 + offset).coerceAtLeast(margin),
                    yDp = (viewport.height - 460 - margin - offset).coerceAtLeast(margin),
                    widthDp = 420,
                    heightDp = 440,
                )
            } else {
                val idx = LpLayoutModel.REGISTRY.indexOfFirst { it.id == panelId }.coerceAtLeast(0)
                val step = (idx % 8) * LpLayoutModel.FLOAT_CASCADE_DP
                LpRect(
                    xDp = margin + 48 + step,
                    yDp = margin + 48 + step,
                    widthDp = defaultW,
                    heightDp = defaultH,
                )
            }
        }
    }
    return LayoutPackStateController.enforceFloaterRect(
        rect = raw,
        viewport = viewport,
        shaded = shaded,
        headerHeightDp = headerHeightDp,
    )
}

private class OpenPanelIdsHolder(
    var ids: Set<String> = emptySet(),
)

/**
 * Multi-window desktop workspace host for flat `>= 1440dp` viewports (`SplitCockpitMode.DESKTOP_FLOATERS`).
 *
 * Mounts [worldViewport] (`movableContentOf`) as the full-size base layer so the live Filament/GLES
 * 3D engine survives mode switches, and renders all open [LpLayoutModel] panels as simultaneous
 * overlapping [FloaterWindowFrame] windows with z-order focus, drag/resize clamping, shade rollup,
 * minimized restore tray, and centered modal overlay support.
 */
@Composable
internal fun DesktopFloatersHost(
    host: ViewerHost,
    mountWorldViewport: Boolean,
    toggleZen: () -> Unit,
    worldViewport: @Composable (Boolean, Boolean, () -> Unit, () -> Unit) -> Unit,
    modifier: Modifier = Modifier,
    showMinimisedTray: Boolean = true,
    activeModalTitle: String? = null,
    onDismissModal: (() -> Unit)? = null,
    modalContent: (@Composable () -> Unit)? = null,
    modalApplyReadingMeasure: Boolean = true,
    desktopCameraHudOverlay: (@Composable BoxScope.() -> Unit)? = null,
    desktopDockedToolOverlay: (@Composable BoxScope.() -> Unit)? = null,
    hasHoistedDockedTool: Boolean = false,
    hud2dEditLayoutMode: Boolean = false,
    panelContentOverride: (@Composable (String) -> Unit)? = null,
    onDesktopFloaterFocusChanged: ((Boolean) -> Unit)? = null,
    onDesktopModalOverlayOpenChanged: ((Boolean) -> Unit)? = null,
    floaterFocusRequestNonce: Int = 0,
    onReturnFocusToViewport: (() -> Unit)? = null,
    destinationBadges: Map<NavDestination, Int>? = null,
    hudScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    onPopOutPane: ((SplitCockpitPane) -> Unit)? = null,
) {
    val layoutState by host.layoutState.collectAsStateWithLifecycle()
    val shadedPanels by host.shadedLayoutPanels.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val inventoryLocked = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canOpenInventory()
    }
    val performUiAudio = rememberUiAudioPerformer()
    val focusManager = LocalFocusManager.current
    val currentOnDesktopFloaterFocusChanged by rememberUpdatedState(onDesktopFloaterFocusChanged)
    val currentOnDesktopModalOverlayOpenChanged by rememberUpdatedState(onDesktopModalOverlayOpenChanged)
    val currentOnReturnFocusToViewport by rememberUpdatedState(onReturnFocusToViewport)
    val panelSaveableStateHolder = rememberSaveableStateHolder()
    val lastOpenPanelIds = remember { OpenPanelIdsHolder() }
    val focusedFloaterIds = remember { mutableStateMapOf<String, Boolean>() }
    val floaterFocusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    var lastFocusedFloaterId by remember { mutableStateOf<String?>(null) }
    var minimisedTrayFocused by remember { mutableStateOf(false) }
    var hadModalOverlayOpen by remember { mutableStateOf(false) }
    val hasModalOverlay = activeModalTitle != null && onDismissModal != null && modalContent != null
    val openEntries: List<Pair<LpPanelDef, LpPanelState>> = remember(layoutState.panels) {
        val staticOpenEntries = LpLayoutModel.REGISTRY.mapNotNull { panelDef ->
            if (panelDef.id == "world_3d") return@mapNotNull null
            val panelState = layoutState.panels[panelDef.id] ?: return@mapNotNull null
            if (!panelState.open) return@mapNotNull null
            panelDef to panelState
        }
        val secondaryInventoryOpenEntries = layoutState.panels
            .asSequence()
            .filter { (id, panelState) ->
                LpLayoutModel.isSecondaryInventoryPanelId(id) && panelState.open
            }
            .sortedBy { (id, _) -> LpLayoutModel.inventoryInstanceNumber(id) ?: Int.MAX_VALUE }
            .mapNotNull { (id, panelState) ->
                val panelDef = LpLayoutModel.def(id) ?: return@mapNotNull null
                panelDef to panelState
            }
            .toList()
        staticOpenEntries + secondaryInventoryOpenEntries
    }
    val floatersSuspended = layoutState.zen || hud2dEditLayoutMode
    val visibleFloaters = remember(openEntries, floatersSuspended) {
        if (floatersSuspended) {
            emptyList()
        } else {
            openEntries
                .filter { (_, panelState) -> !panelState.minimised }
                .sortedBy { (_, panelState) -> panelState.stackIndex }
        }
    }
    val visibleFloaterIds = remember(visibleFloaters) {
        visibleFloaters.mapTo(mutableSetOf()) { it.first.id }
    }
    val topVisibleFloaterId = visibleFloaters.lastOrNull()?.first?.id
    var lastTopVisibleFloaterId by remember(host) { mutableStateOf(topVisibleFloaterId) }
    var lastHandledFloaterFocusRequestNonce by remember(host) { mutableIntStateOf(floaterFocusRequestNonce) }
    var hadHoistedDockedTool by remember { mutableStateOf(false) }
    val currentVisibleFloaterIds by rememberUpdatedState(visibleFloaterIds)
    val currentFloatersSuspended by rememberUpdatedState(floatersSuspended)
    val currentTopVisibleFloaterId by rememberUpdatedState(topVisibleFloaterId)
    val anyFloaterFocused = !floatersSuspended && (
        focusedFloaterIds.any { (id, focused) -> focused && id in visibleFloaterIds } ||
            (showMinimisedTray && minimisedTrayFocused)
        )
    val effectiveDesktopFloaterFocused = anyFloaterFocused || hasModalOverlay
    val currentAnyFloaterFocused by rememberUpdatedState(anyFloaterFocused)
    val currentHasModalOverlay by rememberUpdatedState(hasModalOverlay)

    SideEffect {
        currentOnDesktopFloaterFocusChanged?.invoke(effectiveDesktopFloaterFocused)
        currentOnDesktopModalOverlayOpenChanged?.invoke(hasModalOverlay)
    }

    LaunchedEffect(hasModalOverlay) {
        if (hadModalOverlayOpen && !hasModalOverlay && !currentAnyFloaterFocused) {
            focusManager.clearFocus(force = true)
            currentOnReturnFocusToViewport?.invoke()
        }
        hadModalOverlayOpen = hasModalOverlay
    }
    LaunchedEffect(hasHoistedDockedTool) {
        if (hadHoistedDockedTool && !hasHoistedDockedTool && !currentHasModalOverlay) {
            val targetFloaterId = currentTopVisibleFloaterId
            if (!currentFloatersSuspended && targetFloaterId != null) {
                host.focusLayoutPanel(targetFloaterId)
                val _ = runCatching { floaterFocusRequesters[targetFloaterId]?.requestFocus() }
                    .onFailure { if (it is CancellationException) throw it }
            } else {
                focusManager.clearFocus(force = true)
                currentOnReturnFocusToViewport?.invoke()
            }
        }
        hadHoistedDockedTool = hasHoistedDockedTool
    }
    val openPanelIds = remember(layoutState.panels) {
        buildSet {
            for (panelDef in LpLayoutModel.REGISTRY) {
                if (panelDef.id == "world_3d") continue
                if (layoutState.panels[panelDef.id]?.open == true) {
                    add(panelDef.id)
                }
            }
            for ((id, panelState) in layoutState.panels) {
                if (LpLayoutModel.isSecondaryInventoryPanelId(id) &&
                    panelState.open &&
                    LpLayoutModel.def(id) != null
                ) {
                    add(id)
                }
            }
        }
    }
    SideEffect {
        for (closedPanelId in lastOpenPanelIds.ids) {
            if (closedPanelId !in openPanelIds) {
                panelSaveableStateHolder.removeState(closedPanelId)
            }
        }
        lastOpenPanelIds.ids = openPanelIds
    }
    val layoutDirection = LocalLayoutDirection.current
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val shadedHeaderHeightDp = resolveShadedFloaterOuterHeightDp(
        look = look,
        layout = layout,
    ).value
        .roundToInt()
        .coerceAtLeast(1)
    val shellOverlayInsets = LocalShellOverlayInsets.current
    val shellOverlayWindowInsets = WindowInsets(
        left = shellOverlayInsets.calculateLeftPadding(layoutDirection),
        top = shellOverlayInsets.calculateTopPadding(),
        right = shellOverlayInsets.calculateRightPadding(layoutDirection),
        bottom = shellOverlayInsets.calculateBottomPadding(),
    )
    val safeAreaInsets = safeAreaChromeInsets()
    val remainingSafeAreaInsets = safeAreaInsets.exclude(shellOverlayWindowInsets)

    DisposableEffect(host) {
        onDispose {
            focusedFloaterIds.clear()
            floaterFocusRequesters.clear()
            lastFocusedFloaterId = null
            minimisedTrayFocused = false
            currentOnDesktopFloaterFocusChanged?.invoke(false)
            currentOnDesktopModalOverlayOpenChanged?.invoke(false)
            host.commitLayoutState()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .testTag("desktop_floaters_host"),
    ) {
        if (mountWorldViewport) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val _ = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            if (currentAnyFloaterFocused && !currentHasModalOverlay) {
                                focusedFloaterIds.clear()
                                lastFocusedFloaterId = null
                                minimisedTrayFocused = false
                                focusManager.clearFocus(force = true)
                                currentOnDesktopFloaterFocusChanged?.invoke(false)
                                currentOnReturnFocusToViewport?.invoke()
                            }
                        }
                    }
                    .testTag("desktop_world_base_layer"),
            ) {
                worldViewport(true, layoutState.zen, toggleZen) {
                    host.floatLayoutPanel("chat")
                }
            }
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(remainingSafeAreaInsets)
                .padding(shellOverlayInsets)
                .consumeWindowInsets(shellOverlayWindowInsets)
                .consumeWindowInsets(safeAreaInsets),
        ) {
            val safeViewportWidthDp = maxWidth.value.toInt().coerceAtLeast(1)
            val safeViewportHeightDp = maxHeight.value.toInt().coerceAtLeast(1)

            LaunchedEffect(safeViewportWidthDp, safeViewportHeightDp, shadedHeaderHeightDp) {
                host.updateLayoutViewport(
                    widthDp = safeViewportWidthDp,
                    heightDp = safeViewportHeightDp,
                    headerHeightDp = shadedHeaderHeightDp,
                )
            }

            if (!hud2dEditLayoutMode) {
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.ime)
                        .consumeWindowInsets(WindowInsets.ime)
                        .testTag("desktop_floaters_safe_overlay"),
                    contentAlignment = AbsoluteAlignment.TopLeft,
                ) {
                    val viewportWidthDp = maxWidth.value.toInt().coerceAtLeast(1)
                    val viewportHeightDp = maxHeight.value.toInt().coerceAtLeast(1)
                    val liveViewport = LpViewport(widthDp = viewportWidthDp, heightDp = viewportHeightDp)

                    if (!floatersSuspended) {
                        val openInventoryFloaterCount = LpLayoutModel.openInventoryFloaterIds(layoutState).size
                        val canOpenMoreInventoryWindows =
                            openInventoryFloaterCount < LpLayoutModel.MAX_INVENTORY_FLOATERS && !inventoryLocked

                        CompositionLocalProvider(LocalShellOverlayInsets provides PaddingValues(0.dp)) {
                            for ((panelDef, panelState) in visibleFloaters) {
                                val panelId = panelDef.id
                                key(panelId) {
                                    val isShaded = panelId in shadedPanels
                                    val panelFocusRequester = remember(panelId) {
                                        floaterFocusRequesters.getOrPut(panelId) { FocusRequester() }
                                    }
                                    val resolvedRect = resolveDesktopFloaterRect(
                                        panelId = panelId,
                                        panelState = panelState,
                                        viewport = liveViewport,
                                        packKey = layoutState.packKey,
                                        shaded = isShaded,
                                        headerHeightDp = shadedHeaderHeightDp,
                                    )
                                    val isTopFocused = panelId == topVisibleFloaterId
                                    val titleBarExtraAction: (@Composable () -> Unit)? =
                                        if (panelId == LpLayoutModel.INVENTORY_PANEL_ID) {
                                            {
                                                val extraChrome = LocalLinkpointLook.current.resolveFloaterChrome(
                                                    isActive = isTopFocused,
                                                    isShaded = isShaded,
                                                )
                                                FloaterCaptionButton(
                                                    chrome = extraChrome,
                                                    icon = LinkpointIcons.Action.Add,
                                                    contentDescription = stringResource(FeatureInventoryR.string.inventory_menu_new_window),
                                                    enabled = canOpenMoreInventoryWindows,
                                                    onClick = {
                                                        host.focusLayoutPanel(panelId)
                                                        host.openNewInventoryWindow()
                                                    },
                                                    modifier = Modifier.testTag("floater_inventory_new_window"),
                                                )
                                            }
                                        } else {
                                            null
                                        }
                                    val popOutPane = if (onPopOutPane != null) {
                                        CompanionWindowLauncher.resolveSplitCockpitPaneForFloaterPanel(panelId)
                                    } else {
                                        null
                                    }
                                    FloaterWindowFrame(
                                        panelId = panelId,
                                        title = desktopFloaterTitle(panelDef),
                                        rect = resolvedRect,
                                        viewport = liveViewport,
                                        stackIndex = panelState.stackIndex,
                                        isFocused = isTopFocused,
                                        shaded = isShaded,
                                        canMinimise = panelDef.canMinimise,
                                        canClose = panelDef.canClose,
                                        onFocus = {
                                            host.focusLayoutPanel(panelId)
                                            if (LpLayoutModel.isInventoryPanelId(panelId)) {
                                                host.inventoryPaneCoordinator.markFocused(panelId)
                                            }
                                        },
                                        onRectChange = { updatedRect ->
                                            host.floatLayoutPanel(panelId, updatedRect, headerHeightDp = shadedHeaderHeightDp)
                                        },
                                        onResetRect = { host.resetLayoutPanelFloatRect(panelId) },
                                        onTransientRectChange = { updatedRect ->
                                            host.floatLayoutPanel(
                                                panelId = panelId,
                                                rect = updatedRect,
                                                persist = false,
                                                headerHeightDp = shadedHeaderHeightDp,
                                            )
                                        },
                                        onRectCommit = { host.commitLayoutState() },
                                        onToggleShade = { host.toggleLayoutPanelShaded(panelId) },
                                        onMinimise = { host.minimiseLayoutPanel(panelId) },
                                        onClose = { host.closeLayoutPanel(panelId) },
                                        focusRequester = panelFocusRequester,
                                        onComposeFocusChanged = { hasFocus ->
                                            if (hasFocus) {
                                                focusedFloaterIds[panelId] = true
                                                lastFocusedFloaterId = panelId
                                                currentOnDesktopFloaterFocusChanged?.invoke(true)
                                            } else {
                                                val _ = focusedFloaterIds.remove(panelId)
                                                if (lastFocusedFloaterId == panelId && panelId in currentVisibleFloaterIds) {
                                                    lastFocusedFloaterId = null
                                                }
                                                val stillFocused = currentHasModalOverlay ||
                                                    (showMinimisedTray && minimisedTrayFocused) ||
                                                    focusedFloaterIds.any { (id, focused) -> focused && id in currentVisibleFloaterIds }
                                                currentOnDesktopFloaterFocusChanged?.invoke(stillFocused)
                                            }
                                        },
                                        titleBarExtraAction = titleBarExtraAction,
                                        onPopOutToWindow = if (popOutPane != null && onPopOutPane != null) {
                                            {
                                                host.closeLayoutPanel(panelId)
                                                onPopOutPane(popOutPane)
                                            }
                                        } else {
                                            null
                                        },
                                    ) {
                                        panelSaveableStateHolder.SaveableStateProvider(panelId) {
                                            CompositionLocalProvider(LocalEmbeddedInFloater provides true) {
                                                if (panelContentOverride != null) {
                                                    panelContentOverride(panelId)
                                                } else {
                                                    DesktopFloaterPanelContent(
                                                        host = host,
                                                        panelId = panelId,
                                                        canOpenNewInventoryWindow = canOpenMoreInventoryWindows,
                                                        hasMultipleInventoryWindows = openInventoryFloaterCount > 1,
                                                        destinationBadges = destinationBadges,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        val minimisedFloaters = openEntries.filter { (_, panelState) -> panelState.minimised }
                        if (showMinimisedTray && minimisedFloaters.isNotEmpty()) {
                            val listSpacing = LocalLinkpointLook.current.listSpacing
                            val clampedHudScale = HudOverlayLayoutSettings.clampClusterScale(hudScale)
                            val restoreChipMinSize = computeScaledTouchTargetDp(scale = clampedHudScale)
                            LinkpointHorizontalScrollStrip(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.cardPadding)
                                    .onFocusChanged { focusState ->
                                        minimisedTrayFocused = focusState.hasFocus
                                    }
                                    .consumeUnconsumedOverlayPointerEvents()
                                    .testTag("desktop_minimised_tray"),
                                horizontalArrangement = Arrangement.spacedBy(listSpacing),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                for ((panelDef, _) in minimisedFloaters) {
                                    val panelTitle = desktopFloaterTitle(panelDef)
                                    ThemedHudChip(
                                        label = panelTitle,
                                        icon = LinkpointIcons.Action.OpenExternal,
                                        onClick = {
                                            performUiAudio(UiInteractionSound.DRAWER_OPEN)
                                            host.unminimiseLayoutPanel(panelDef.id)
                                        },
                                        playInteractionSound = false,
                                        scale = clampedHudScale,
                                        accessibilityLabel = stringResource(R.string.desktop_floater_restore_cd, panelTitle),
                                        modifier = Modifier
                                            .defaultMinSize(minWidth = restoreChipMinSize, minHeight = restoreChipMinSize)
                                            .testTag("desktop_restore_${panelDef.id}"),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        LaunchedEffect(
            visibleFloaterIds,
            topVisibleFloaterId,
            floatersSuspended,
            hasModalOverlay,
            floaterFocusRequestNonce,
        ) {
            val staleIds = focusedFloaterIds.keys.filter { it !in visibleFloaterIds }
            for (staleId in staleIds) {
                val _ = focusedFloaterIds.remove(staleId)
            }
            val staleRequesterIds = floaterFocusRequesters.keys.filter { it !in visibleFloaterIds }
            for (staleId in staleRequesterIds) {
                val _ = floaterFocusRequesters.remove(staleId)
            }
            if (floatersSuspended) {
                minimisedTrayFocused = false
            }
            val previousTopVisibleFloaterId = lastTopVisibleFloaterId
            lastTopVisibleFloaterId = topVisibleFloaterId
            val focusRequestedByNonce = floaterFocusRequestNonce != lastHandledFloaterFocusRequestNonce
            lastHandledFloaterFocusRequestNonce = floaterFocusRequestNonce
            val departedFocusedId = lastFocusedFloaterId?.takeIf { it !in visibleFloaterIds }
            if (departedFocusedId != null) {
                lastFocusedFloaterId = null
                if (!floatersSuspended && !hasModalOverlay) {
                    if (topVisibleFloaterId != null) {
                        host.focusLayoutPanel(topVisibleFloaterId)
                        val _ = runCatching { floaterFocusRequesters[topVisibleFloaterId]?.requestFocus() }
                            .onFailure { if (it is CancellationException) throw it }
                    } else {
                        focusManager.clearFocus(force = true)
                        currentOnReturnFocusToViewport?.invoke()
                    }
                } else if (floatersSuspended && !hasModalOverlay) {
                    focusManager.clearFocus(force = true)
                    currentOnReturnFocusToViewport?.invoke()
                }
            } else if (!floatersSuspended && !hasModalOverlay) {
                if (topVisibleFloaterId != null) {
                    if ((focusRequestedByNonce || topVisibleFloaterId != previousTopVisibleFloaterId) &&
                        focusedFloaterIds[topVisibleFloaterId] != true
                    ) {
                        val _ = runCatching { floaterFocusRequesters[topVisibleFloaterId]?.requestFocus() }
                            .onFailure { if (it is CancellationException) throw it }
                    }
                } else if (focusRequestedByNonce) {
                    focusManager.clearFocus(force = true)
                    currentOnReturnFocusToViewport?.invoke()
                }
            }
        }

        if (!layoutState.zen && desktopDockedToolOverlay != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .worldHudOverlayInsetPadding(shellOverlayInsets)
                    .consumeWindowInsets(shellOverlayWindowInsets)
                    .consumeWindowInsets(WindowInsets.safeDrawing)
                    .testTag("desktop_docked_tool_overlay"),
            ) {
                desktopDockedToolOverlay()
            }
        }

        if (!layoutState.zen && desktopCameraHudOverlay != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .worldHudOverlayInsetPadding(shellOverlayInsets)
                    .consumeWindowInsets(shellOverlayWindowInsets)
                    .consumeWindowInsets(WindowInsets.safeDrawing)
                    .testTag("desktop_camera_hud_overlay"),
            ) {
                desktopCameraHudOverlay()
            }
        }

        if (activeModalTitle != null && onDismissModal != null && modalContent != null) {
            DesktopModalOverlayDialog(
                title = activeModalTitle,
                onDismissRequest = onDismissModal,
                applyReadingMeasure = modalApplyReadingMeasure,
                content = modalContent,
            )
        }
    }
}

/**
 * Centered desktop modal dialog for overlay-mode screens above the desktop workspace.
 */
@Composable
internal fun DesktopModalOverlayDialog(
    title: String,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    applyReadingMeasure: Boolean = true,
    content: @Composable () -> Unit,
) {
    ThemedDialog(
        title = title,
        onDismissRequest = onDismissRequest,
        closeContentDescription = stringResource(R.string.desktop_floater_modal_close_cd),
        scrollableBody = false,
        maxWidth = 720.dp,
        applyReadingMeasure = applyReadingMeasure,
        modifier = modifier.testTag("desktop_modal_overlay_dialog"),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                // guardrail-allow-fixed-dialog-height: desktop floater modal host container capped to desktop workspace frame
                .heightIn(max = 680.dp)
                .testTag("desktop_modal_overlay_content"),
        ) {
            content()
        }
    }
}

/**
 * Centered desktop modal surface container used for full overlay flows such as Login on `>= 1440dp`
 * desktop workspaces, matching `FloatersDesktop.jsx`'s centered overlay presentation.
 */
@Composable
internal fun DesktopOverlayModalContainer(
    modifier: Modifier = Modifier,
    paneTitle: String = stringResource(R.string.desktop_overlay_login_pane_title),
    content: @Composable () -> Unit,
) {
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val glassEnabled = LocalGlassEffectsEnabled.current
    val modalShadowElevation = resolveShellChromeElevation(
        shadowPolicy = look.overlayShadowPolicy,
        cardElevation = look.overlayShadowElevation,
        surfaceTreatment = look.surfaceTreatment,
        glassEnabled = glassEnabled,
    )
    val modalSafeInsets = safeAreaChromeInsets().union(WindowInsets.ime)
    Box(
        modifier = modifier
            .fillMaxSize()
            .testTag("desktop_login_modal_backdrop")
            .windowInsetsPadding(modalSafeInsets)
            .consumeWindowInsets(modalSafeInsets)
            .padding(LocalLinkpointDensity.current.controlHorizontalPadding),
        contentAlignment = Alignment.Center,
    ) {
        ThemedSurface(
            role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
            shape = look.panelShape,
            containerColor = look.panelSurface,
            contentColor = cs.onSurface,
            borderColor = look.controlBorder,
            shadowElevation = modalShadowElevation,
            showTacticalChevronNotches = true,
            modifier = Modifier
                .widthIn(min = 420.dp, max = 960.dp)
                .heightIn(max = 760.dp)
                .accessibleOverlayPane(paneTitle)
                .testTag("desktop_login_modal_container"),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                content()
            }
        }
    }
}

@Composable
private fun desktopFloaterTitle(panelDef: LpPanelDef): String {
    val secondaryNumber = LpLayoutModel.inventoryInstanceNumber(panelDef.id)?.takeIf { it >= 2 }
    if (secondaryNumber != null) {
        return stringResource(FeatureInventoryR.string.inventory_window_numbered_title, secondaryNumber)
    }
    return when (panelDef.id) {
        "friends" -> stringResource(FeatureSocialR.string.tab_people)
        else -> stringResource(panelDef.titleRes)
    }
}

/** Dedicated content target for each desktop floater panel ID in [DesktopFloaterPanelContent]. */
internal enum class DesktopFloaterContentTarget {
    CHAT,
    FRIENDS,
    GROUPS,
    NOTICES,
    RADAR,
    MAP,
    TELEPORT,
    INVENTORY,
    OUTFITS,
    PROFILE,
    OBJECTS,
    PARCEL,
    SEARCH,
    TRANSACTIONS,
    MUTE_LIST,
    SETTINGS,
    CACHE,
    DIAGNOSTICS,
    OFFLINE_GRID,
    GRID_CONSOLE,
    VOICE,
    MORE_FALLBACK,
}

/** Resolves the dedicated composable target for [panelId] inside [DesktopFloatersHost]. */
internal fun resolveDesktopFloaterContentTarget(panelId: String): DesktopFloaterContentTarget = when (panelId) {
    "chat" -> DesktopFloaterContentTarget.CHAT

    "friends" -> DesktopFloaterContentTarget.FRIENDS

    "groups" -> DesktopFloaterContentTarget.GROUPS

    "notices" -> DesktopFloaterContentTarget.NOTICES

    "radar" -> DesktopFloaterContentTarget.RADAR

    "map" -> DesktopFloaterContentTarget.MAP

    "teleport" -> DesktopFloaterContentTarget.TELEPORT

    "inventory" -> DesktopFloaterContentTarget.INVENTORY

    "outfits" -> DesktopFloaterContentTarget.OUTFITS

    "profile" -> DesktopFloaterContentTarget.PROFILE

    "objects", "area_search" -> DesktopFloaterContentTarget.OBJECTS

    "parcel" -> DesktopFloaterContentTarget.PARCEL

    "search" -> DesktopFloaterContentTarget.SEARCH

    "transactions" -> DesktopFloaterContentTarget.TRANSACTIONS

    "mute_list", "blacklist" -> DesktopFloaterContentTarget.MUTE_LIST

    "settings" -> DesktopFloaterContentTarget.SETTINGS

    "cache" -> DesktopFloaterContentTarget.CACHE

    "diagnostics" -> DesktopFloaterContentTarget.DIAGNOSTICS

    "offline_grid" -> DesktopFloaterContentTarget.OFFLINE_GRID

    "grid_console" -> DesktopFloaterContentTarget.GRID_CONSOLE

    "voice" -> DesktopFloaterContentTarget.VOICE

    else -> if (LpLayoutModel.isInventoryPanelId(panelId)) {
        DesktopFloaterContentTarget.INVENTORY
    } else {
        DesktopFloaterContentTarget.MORE_FALLBACK
    }
}

/**
 * Maps directly hosted multi-view [DesktopFloaterContentTarget]s to their canonical
 * [ScreenSubViewRegistry.LIVE_SHELL_SCREENS] key.
 *
 * Excludes [DesktopFloaterContentTarget.FRIENDS] (`PeopleHubScreen` owns its hub bar),
 * [DesktopFloaterContentTarget.INVENTORY] (`InventoryScreen` uses `showInlineTabs = true` for
 * multi-window isolation), [DesktopFloaterContentTarget.SETTINGS] (hosted conditionally on root
 * `SettingsScreen` inside [DesktopSettingsFloaterRouter]), and targets without sub-views
 * ([DesktopFloaterContentTarget.VOICE], [DesktopFloaterContentTarget.MORE_FALLBACK]).
 */
internal fun resolveDesktopFloaterSubViewKey(target: DesktopFloaterContentTarget): String? = when (target) {
    DesktopFloaterContentTarget.CHAT -> ScreenSubViewRegistry.SCREEN_CHAT

    DesktopFloaterContentTarget.GROUPS -> ScreenSubViewRegistry.SCREEN_GROUPS

    DesktopFloaterContentTarget.NOTICES -> ScreenSubViewRegistry.SCREEN_NOTICES

    DesktopFloaterContentTarget.RADAR -> ScreenSubViewRegistry.SCREEN_RADAR

    DesktopFloaterContentTarget.MAP -> ScreenSubViewRegistry.SCREEN_MAP

    DesktopFloaterContentTarget.TELEPORT -> ScreenSubViewRegistry.SCREEN_TELEPORT

    DesktopFloaterContentTarget.PARCEL -> ScreenSubViewRegistry.SCREEN_PARCEL

    DesktopFloaterContentTarget.OUTFITS -> ScreenSubViewRegistry.SCREEN_OUTFITS

    DesktopFloaterContentTarget.PROFILE -> ScreenSubViewRegistry.SCREEN_PROFILE

    DesktopFloaterContentTarget.OBJECTS -> ScreenSubViewRegistry.SCREEN_OBJECTS

    DesktopFloaterContentTarget.SEARCH -> ScreenSubViewRegistry.SCREEN_SEARCH

    DesktopFloaterContentTarget.TRANSACTIONS -> ScreenSubViewRegistry.SCREEN_TRANSACTIONS

    DesktopFloaterContentTarget.MUTE_LIST -> ScreenSubViewRegistry.SCREEN_MUTE_LIST

    DesktopFloaterContentTarget.CACHE -> ScreenSubViewRegistry.SCREEN_CACHE

    DesktopFloaterContentTarget.DIAGNOSTICS -> ScreenSubViewRegistry.SCREEN_DIAGNOSTICS

    DesktopFloaterContentTarget.OFFLINE_GRID -> ScreenSubViewRegistry.SCREEN_OFFLINE_GRID

    DesktopFloaterContentTarget.GRID_CONSOLE -> ScreenSubViewRegistry.SCREEN_GRID_CONSOLE

    DesktopFloaterContentTarget.FRIENDS,
    DesktopFloaterContentTarget.INVENTORY,
    DesktopFloaterContentTarget.SETTINGS,
    DesktopFloaterContentTarget.VOICE,
    DesktopFloaterContentTarget.MORE_FALLBACK,
    -> null
}

@Composable
internal fun DesktopFloaterPanelContent(
    host: ViewerHost,
    panelId: String,
    canOpenNewInventoryWindow: Boolean = true,
    hasMultipleInventoryWindows: Boolean = false,
    destinationBadges: Map<NavDestination, Int>? = null,
) {
    val inventoryHostContext = if (LpLayoutModel.isInventoryPanelId(panelId)) {
        InventoryHostContext(
            canOpenNewWindow = canOpenNewInventoryWindow,
            hasMultipleWindows = hasMultipleInventoryWindows,
            onOpenNewWindow = { host.openNewInventoryWindow() },
            onCloseAllWindows = { host.closeAllInventoryWindows() },
        )
    } else {
        InventoryHostContext()
    }
    CompositionLocalProvider(
        LocalCockpitDragEnabled provides true,
        LocalInventoryHostContext provides inventoryHostContext,
    ) {
        val target = resolveDesktopFloaterContentTarget(panelId)
        val subViewKey = resolveDesktopFloaterSubViewKey(target)
        if (subViewKey != null) {
            Column(modifier = Modifier.fillMaxSize()) {
                SubViewBarHost(
                    host = host,
                    screenKey = subViewKey,
                    hideOnLcars = false,
                )
                ThemedHorizontalDivider()
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    DesktopFloaterTargetContent(
                        host = host,
                        target = target,
                        panelId = panelId,
                        destinationBadges = destinationBadges,
                    )
                }
            }
        } else {
            DesktopFloaterTargetContent(
                host = host,
                target = target,
                panelId = panelId,
                destinationBadges = destinationBadges,
            )
        }
    }
}

@Composable
private fun DesktopFloaterTargetContent(
    host: ViewerHost,
    target: DesktopFloaterContentTarget,
    panelId: String,
    destinationBadges: Map<NavDestination, Int>? = null,
) {
    when (target) {
        DesktopFloaterContentTarget.CHAT,
        DesktopFloaterContentTarget.FRIENDS,
        DesktopFloaterContentTarget.GROUPS,
        DesktopFloaterContentTarget.NOTICES,
        DesktopFloaterContentTarget.RADAR,
        DesktopFloaterContentTarget.MAP,
        DesktopFloaterContentTarget.TELEPORT,
        DesktopFloaterContentTarget.PARCEL,
        -> DesktopFloaterWorldAndSocialContent(host = host, target = target)

        DesktopFloaterContentTarget.INVENTORY,
        DesktopFloaterContentTarget.OUTFITS,
        DesktopFloaterContentTarget.PROFILE,
        DesktopFloaterContentTarget.OBJECTS,
        DesktopFloaterContentTarget.SEARCH,
        DesktopFloaterContentTarget.TRANSACTIONS,
        DesktopFloaterContentTarget.MUTE_LIST,
        -> DesktopFloaterAvatarAndEconomyContent(host = host, target = target, panelId = panelId)

        DesktopFloaterContentTarget.SETTINGS,
        DesktopFloaterContentTarget.CACHE,
        DesktopFloaterContentTarget.DIAGNOSTICS,
        DesktopFloaterContentTarget.OFFLINE_GRID,
        DesktopFloaterContentTarget.GRID_CONSOLE,
        DesktopFloaterContentTarget.VOICE,
        DesktopFloaterContentTarget.MORE_FALLBACK,
        -> DesktopFloaterSystemAndToolsContent(
            host = host,
            target = target,
            destinationBadges = destinationBadges,
        )
    }
}

@Composable
private fun DesktopFloaterWorldAndSocialContent(
    host: ViewerHost,
    target: DesktopFloaterContentTarget,
) {
    when (target) {
        DesktopFloaterContentTarget.CHAT -> ChatScreen(host)

        DesktopFloaterContentTarget.FRIENDS -> PeopleHubScreen(host)

        DesktopFloaterContentTarget.GROUPS -> GroupsScreen(host)

        DesktopFloaterContentTarget.NOTICES -> NoticesScreen(host)

        DesktopFloaterContentTarget.RADAR -> RadarScreen(host)

        DesktopFloaterContentTarget.MAP -> MapScreen(
            host = host,
            onOpenMaturitySettings = {
                host.openSettingsRequested.value = false
                host.floatLayoutPanel("settings")
            },
        )

        DesktopFloaterContentTarget.TELEPORT -> TeleportScreen(
            host = host,
            onOpenMaturitySettings = { host.floatLayoutPanel("settings") },
        )

        DesktopFloaterContentTarget.PARCEL -> ParcelAdminScreen(host)

        else -> Unit
    }
}

@Composable
private fun DesktopFloaterAvatarAndEconomyContent(
    host: ViewerHost,
    target: DesktopFloaterContentTarget,
    panelId: String,
) {
    when (target) {
        DesktopFloaterContentTarget.INVENTORY -> InventoryScreen(
            host = host,
            instanceId = panelId,
            showInlineTabs = true,
        )

        DesktopFloaterContentTarget.OUTFITS -> OutfitsAppearanceScreen(host)

        DesktopFloaterContentTarget.PROFILE -> {
            val activeProfileTarget by host.profileTarget.collectAsStateWithLifecycle()
            ProfileScreen(
                host = host,
                targetId = activeProfileTarget?.first,
                targetName = activeProfileTarget?.second,
            )
        }

        DesktopFloaterContentTarget.OBJECTS -> AreaSearchPanel(host = host)

        DesktopFloaterContentTarget.SEARCH -> GridSearchScreen(host)

        DesktopFloaterContentTarget.TRANSACTIONS -> TransactionsScreen(host)

        DesktopFloaterContentTarget.MUTE_LIST -> BlockedListScreen(host)

        else -> Unit
    }
}

@Composable
private fun DesktopFloaterSystemAndToolsContent(
    host: ViewerHost,
    target: DesktopFloaterContentTarget,
    destinationBadges: Map<NavDestination, Int>? = null,
) {
    when (target) {
        DesktopFloaterContentTarget.SETTINGS -> DesktopSettingsFloaterRouter(host = host)

        DesktopFloaterContentTarget.CACHE -> CacheScreen(host)

        DesktopFloaterContentTarget.DIAGNOSTICS -> DiagnosticsScreen(host)

        DesktopFloaterContentTarget.OFFLINE_GRID -> OfflineGridScreen(host = host)

        DesktopFloaterContentTarget.GRID_CONSOLE -> GridConsoleScreen(host)

        DesktopFloaterContentTarget.VOICE -> UnifiedSoundSheetContent(
            host = host,
            onClose = {},
            initialSection = UnifiedSoundSection.VOICE,
            modifier = Modifier.fillMaxSize().padding(LocalLinkpointDensity.current.listSpacing),
        )

        else -> {
            val navLayout = rememberRootNavigationLayoutProjection(host)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(PaddingValues(LocalLinkpointDensity.current.cardPadding)),
            ) {
                MoreScreen(
                    host = host,
                    returnDestination = null,
                    onReturnToDestination = {},
                    visibleNavDestinations = resolveCurrentVisibleNavDestinations(navLayout),
                    onSelectNavDestination = { destination ->
                        openDesktopMoreFallbackDestination(destination = destination, host = host)
                    },
                    destinationBadges = destinationBadges,
                )
            }
        }
    }
}

internal fun openDesktopMoreFallbackDestination(
    destination: NavDestination,
    host: ViewerHost,
) {
    val floaterId = destination.toDesktopFloaterPanelId() ?: return
    openDesktopFloaterInWorkspace(
        floaterId = floaterId,
        host = host,
        onPinWorldDestination = {},
    )
}
