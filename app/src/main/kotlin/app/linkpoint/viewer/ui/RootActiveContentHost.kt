package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalBackdropBlurController
import app.linkpoint.viewer.theme.LocalBackdropBlurEnabled
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.liquidGlassBackdropBlur

@Composable
internal fun rememberRootActiveContent(
    host: ViewerHost,
    snack: SnackbarHostState,
    splitSelectionState: NonWorldSplitSelectionState,
    camHudBridge: DesktopCameraHudOverlayBridge,
    dockedToolBridge: DesktopDockedToolOverlayBridge,
    desktopFloatersEnabledState: State<Boolean>,
    keepWorldInBackgroundState: State<Boolean>,
    pocketModeEnabledState: State<Boolean>,
    appInForegroundState: State<Boolean>,
    backgroundWorldTeardownActiveState: State<Boolean>,
    destinationState: MutableState<NavDestination>,
    returnDestinationState: MutableState<NavDestination?>,
    splitPaneTabState: MutableState<SplitCockpitPane>,
    splitCockpitEnabledState: MutableState<Boolean>,
    splitCockpitAvailableState: MutableState<Boolean>,
    desktopFloatersModeActiveState: MutableState<Boolean>,
    desktopFloaterFocusedState: MutableState<Boolean>,
    desktopModalOverlayOpenState: MutableState<Boolean>,
    desktopFloaterFocusRequestNonceState: MutableIntState,
    splitCockpitFocusNonceState: MutableIntState,
    persistentSidePaneModeState: MutableState<PersistentSidePaneMode>,
    explicitSidePaneModeDestinationState: MutableState<NavDestination?>,
    sidePaneVisibleState: MutableState<Boolean>,
    desktopMoreModalOpenState: MutableState<Boolean>,
    worldVisitedState: MutableState<Boolean>,
    hud2dEditLayoutModeState: MutableState<Boolean>,
    activePostRailSplitStateHolder: MutableState<RootPostRailSplitState>,
    shellActiveMoreState: State<String?>,
    hasOpenModalState: State<Boolean>,
    currentNavLayoutState: State<NavigationLayoutProjection>,
    currentDestinationBadgesState: State<Map<NavDestination, Int>>,
    currentHandleSelectDestinationState: State<(NavDestination) -> Unit>,
    worldViewport: @Composable (Boolean, Boolean, () -> Unit, () -> Unit) -> Unit,
    returnFocusToViewport: () -> Unit,
    dismissDesktopMoreModal: () -> Unit,
    applyProgrammaticNavigation: (NavDestination, Pair<Long, String?>?) -> Unit,
    openSettingsDestination: (String?, Boolean) -> Unit,
): @Composable (NavDestination, Boolean, () -> Unit) -> Unit {
    val session = host.session
    val desktopFloatersEnabled by desktopFloatersEnabledState
    val keepWorldInBackground by keepWorldInBackgroundState
    val pocketModeEnabled by pocketModeEnabledState
    val appInForeground by appInForegroundState
    val backgroundWorldTeardownActive by backgroundWorldTeardownActiveState
    var destination by destinationState
    var returnDestination by returnDestinationState
    var splitPaneTab by splitPaneTabState
    var splitCockpitEnabled by splitCockpitEnabledState
    var splitCockpitAvailable by splitCockpitAvailableState
    var desktopFloatersModeActive by desktopFloatersModeActiveState
    var desktopFloaterFocused by desktopFloaterFocusedState
    var desktopModalOverlayOpen by desktopModalOverlayOpenState
    val desktopFloaterFocusRequestNonce by desktopFloaterFocusRequestNonceState
    val splitCockpitFocusNonce by splitCockpitFocusNonceState
    var persistentSidePaneMode by persistentSidePaneModeState
    var explicitSidePaneModeDestination by explicitSidePaneModeDestinationState
    var sidePaneVisible by sidePaneVisibleState
    val desktopMoreModalOpen by desktopMoreModalOpenState
    val worldVisited by worldVisitedState
    val hud2dEditLayoutMode by hud2dEditLayoutModeState
    var activePostRailSplitState by activePostRailSplitStateHolder
    val currentReturnFocusToViewport by rememberUpdatedState(returnFocusToViewport)
    val currentDismissDesktopMoreModal by rememberUpdatedState(dismissDesktopMoreModal)
    val currentApplyProgrammaticNavigation by rememberUpdatedState(applyProgrammaticNavigation)
    val currentOpenSettingsDestination by rememberUpdatedState(openSettingsDestination)
    // movableContentOf preserves each screen's internal state — and keeps WorldScreen's
    // Filament WorldRenderer alive — across ANY layout pack swap or orientation change!
    return remember(host) {
        movableContentOf { currentDestination: NavDestination, isZen: Boolean, toggleZen: () -> Unit ->
            val showFavoritesBarPref by host.showFavoritesBar.collectAsStateWithLifecycle()
            val showFavoritesBarOnChatPref by host.showFavoritesBarOnChat.collectAsStateWithLifecycle()
            val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
            val rlvaRestrictions by session.rlvaRestrictions.collectAsStateWithLifecycle()
            val showFavoritesBar =
                remember(
                    isZen,
                    showFavoritesBarPref,
                    showFavoritesBarOnChatPref,
                    currentDestination,
                    rlvaEnabled,
                    rlvaRestrictions,
                ) {
                    PlacesUiLogic.shouldShowFavoritesBar(
                        isZen = isZen,
                        showFavoritesBarPref = showFavoritesBarPref,
                        rlvaEnabled = rlvaEnabled,
                        canTeleportLandmark = session.rlva.canTeleportLandmark(),
                        destination = currentDestination,
                        showFavoritesBarOnChatPref = showFavoritesBarOnChatPref,
                    )
                }
            val backdropLook = LocalLinkpointLook.current
            val backdropGlassEnabled = LocalGlassEffectsEnabled.current
            val backdropBlurAllowed = LocalBackdropBlurEnabled.current
            val backdropBlurActive = (LocalBackdropBlurController.current?.hasActiveOverlay == true || hasOpenModalState.value) &&
                currentDestination != NavDestination.WORLD
            var subViewLeadingOffsetDp by remember { mutableStateOf<Dp?>(null) }
            Box(Modifier.fillMaxSize().trackLeadingWindowOffset { if (subViewLeadingOffsetDp != it) subViewLeadingOffsetDp = it }) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .liquidGlassBackdropBlur(
                            active = backdropBlurActive,
                            surfaceTreatment = backdropLook.surfaceTreatment,
                            glassEffectsEnabled = backdropGlassEnabled,
                            backdropBlurAllowed = backdropBlurAllowed,
                            blurRadiusDp = backdropLook.backdropBlurRadiusDp,
                        ),
                ) {
                    val shellUseStartRail = LocalShellCompactHeightPolicy.current.useStartRail
                    val subViewBookMaxWidthDp = rememberSubViewBarBookMaxWidthDp(shellUseStartRail, subViewLeadingOffsetDp)
                    val bookBarModifier = subViewBookMaxWidthDp?.let { Modifier.widthIn(max = it) } ?: Modifier
                    if (showFavoritesBar) {
                        FavoritesBar(host = host, modifier = bookBarModifier)
                    }
                    if (shouldShowRootLovenseConsentBanner(isZen = isZen, destination = currentDestination)) {
                        LovenseConsentBanner(host = host, modifier = bookBarModifier)
                    }
                    val shellActiveWorldTool by host.activeWorldToolName.collectAsStateWithLifecycle()
                    val shellActivePeopleHubTab by host.activePeopleHubTab.collectAsStateWithLifecycle()
                    val shellSubViewKey = resolveSubViewKey(
                        destination = currentDestination,
                        activeMoreSubscreen = shellActiveMoreState.value,
                        activeWorldToolName = shellActiveWorldTool,
                        activePeopleHubTab = shellActivePeopleHubTab,
                    )
                    val shellNavChrome = LocalLinkpointLayout.current.navChrome
                    val shellInSplitPane = LocalInSplitCockpitPane.current
                    val shellImeVisible = rememberImeVisible()
                    val suppressTopSubViewBar = shouldSuppressTopSubViewBar(
                        navChrome = shellNavChrome,
                        screenKey = shellSubViewKey,
                        useStartRail = shellUseStartRail,
                        inSplitPane = shellInSplitPane,
                    )
                    if (!isZen && !suppressTopSubViewBar) {
                        SubViewBarHost(host = host, screenKey = shellSubViewKey, bookMaxWidthDp = subViewBookMaxWidthDp)
                    }
                    var containerOriginInWindow by remember { mutableStateOf(Offset.Zero) }
                    BoxWithConstraints(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .onGloballyPositioned { coords ->
                                containerOriginInWindow = coords.positionInWindow()
                            },
                    ) {
                        val currentWindowClass = currentLinkpointWindowClass()
                        val activeVisibleNavDestinations = resolveCurrentVisibleNavDestinations(currentNavLayoutState.value)
                        val currentPosture = currentWindowClass.posture
                        val layoutDirection = LocalLayoutDirection.current
                        val floatingWorldStartInsetDp = if (currentDestination == NavDestination.WORLD) {
                            LocalShellOverlayInsets.current.calculateStartPadding(layoutDirection).value
                        } else {
                            0f
                        }
                        val postRailWidthDp = (maxWidth.value - floatingWorldStartInsetDp).coerceAtLeast(0f)
                        val postRailSplitState = resolveRootPostRailSplitState(
                            windowClass = currentWindowClass,
                            containerWidthDp = postRailWidthDp,
                            desktopFloatersEnabled = desktopFloatersEnabled,
                        )
                        val splitMode = postRailSplitState.worldSplitMode
                        val canSplit = splitMode.isDockedSplitCockpit
                        val (baseWorldWeight, baseDockedWeight) = splitCockpitWeights(currentWindowClass)
                        val (worldWeight, dockedWeight) = resolvePostRailSplitCockpitWeights(
                            splitMode = splitMode,
                            containerWidthDp = maxWidth.value,
                            floatingStartInsetDp = floatingWorldStartInsetDp,
                            baseWorldWeight = baseWorldWeight,
                            baseDockedWeight = baseDockedWeight,
                        )
                        SideEffect {
                            if (activePostRailSplitState != postRailSplitState) {
                                activePostRailSplitState = postRailSplitState
                            }
                            splitCockpitAvailable = canSplit && !pocketModeEnabled
                            desktopFloatersModeActive = !pocketModeEnabled && splitMode == SplitCockpitMode.DESKTOP_FLOATERS
                        }
                        val useDesktopFloaters = shouldUseDesktopFloaters(currentDestination, pocketModeEnabled, splitMode)
                        val useSplitCockpit = currentDestination == NavDestination.WORLD &&
                            !pocketModeEnabled &&
                            !isZen &&
                            !useDesktopFloaters &&
                            canSplit &&
                            splitCockpitEnabled
                        val horizontalSplitCockpitActive = useSplitCockpit &&
                            (splitMode == SplitCockpitMode.WIDE_HORIZONTAL || splitMode == SplitCockpitMode.BOOK)
                        val mountWorldViewport = shouldMountWorldViewport(
                            isWorldDestination = currentDestination == NavDestination.WORLD,
                            worldVisited = worldVisited,
                            keepWorldInBackground = keepWorldInBackground,
                            appInForeground = appInForeground,
                            backgroundWorldTeardownActive = backgroundWorldTeardownActive,
                            pocketModeEnabled = pocketModeEnabled,
                        )
                        if (useDesktopFloaters) {
                            val showDesktopMoreModal = shouldShowDesktopMoreModal(desktopMoreModalOpen, isZen)
                            val desktopMoreModalTitle = if (showDesktopMoreModal) {
                                val activeScreen = shellActiveMoreState.value?.let { name ->
                                    MoreScreen.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
                                }
                                stringResource(activeScreen?.labelRes ?: NavDestination.MORE.labelRes)
                            } else {
                                null
                            }
                            DesktopFloatersHost(
                                host = host,
                                mountWorldViewport = mountWorldViewport,
                                toggleZen = toggleZen,
                                worldViewport = worldViewport,
                                showMinimisedTray = false,
                                activeModalTitle = desktopMoreModalTitle,
                                onDismissModal = if (showDesktopMoreModal) currentDismissDesktopMoreModal else null,
                                modalContent = if (showDesktopMoreModal) {
                                    {
                                        DesktopMoreModalContent(
                                            host = host,
                                            visibleNavDestinations = activeVisibleNavDestinations,
                                            onDismiss = currentDismissDesktopMoreModal,
                                            onSelectNavDestination = currentHandleSelectDestinationState.value,
                                            destinationBadges = currentDestinationBadgesState.value,
                                        )
                                    }
                                } else {
                                    null
                                },
                                desktopCameraHudOverlay = { HoistedDesktopCameraHudOverlay(camHudBridge) },
                                desktopDockedToolOverlay = { HoistedDesktopDockedToolOverlay(dockedToolBridge) },
                                hasHoistedDockedTool = dockedToolBridge.visible,
                                hud2dEditLayoutMode = hud2dEditLayoutMode,
                                onDesktopFloaterFocusChanged = { focused ->
                                    desktopFloaterFocused = focused
                                },
                                onDesktopModalOverlayOpenChanged = { open ->
                                    desktopModalOverlayOpen = open
                                },
                                floaterFocusRequestNonce = desktopFloaterFocusRequestNonce,
                                onReturnFocusToViewport = currentReturnFocusToViewport,
                                destinationBadges = currentDestinationBadgesState.value,
                            )
                        } else if (useSplitCockpit) {
                            RootSplitCockpitContent(
                                host = host,
                                splitMode = splitMode,
                                horizontalSplitCockpitActive = horizontalSplitCockpitActive,
                                currentPosture = currentPosture,
                                containerOriginInWindow = containerOriginInWindow,
                                containerMaxWidthPx = constraints.maxWidth.toFloat(),
                                containerMaxHeightPx = constraints.maxHeight.toFloat(),
                                worldWeight = worldWeight,
                                dockedWeight = dockedWeight,
                                mountWorldViewport = mountWorldViewport,
                                splitPaneTab = splitPaneTab,
                                focusRequestNonce = splitCockpitFocusNonce,
                                onReturnFocusToViewport = currentReturnFocusToViewport,
                                onSelectSplitPaneTab = { splitPaneTab = it },
                                onCollapseSplitCockpit = { splitCockpitEnabled = false },
                                onNavigateToDestination = { destination = it },
                                onNavigateToMoreSubscreen = { moreKey ->
                                    returnDestination = NavDestination.WORLD
                                    host.requestAppNavigation(moreScreen = moreKey)
                                    destination = NavDestination.MORE
                                },
                                toggleZen = toggleZen,
                                worldViewport = worldViewport,
                            )
                        } else {
                            val nonWorldSplitMode = if (currentDestination != NavDestination.WORLD) {
                                postRailSplitState.nonWorldSplitMode
                            } else {
                                SplitCockpitMode.NONE
                            }
                            val currentDestinationState = rememberUpdatedState(currentDestination)
                            val currentIsZenState = rememberUpdatedState(isZen)
                            val currentCanSplitState = rememberUpdatedState(canSplit)
                            val currentSplitModeState = rememberUpdatedState(splitMode)
                            val currentSplitCockpitEnabledState = rememberUpdatedState(splitCockpitEnabled)
                            val currentMountWorldViewportState = rememberUpdatedState(mountWorldViewport)
                            val currentPocketModeEnabledState = rememberUpdatedState(pocketModeEnabled)
                            val currentReturnDestinationState = rememberUpdatedState(returnDestination)
                            val currentToggleZenState = rememberUpdatedState(toggleZen)
                            val currentWorldViewportState = rememberUpdatedState(worldViewport)
                            val currentVisibleNavDestinationsState = rememberUpdatedState(activeVisibleNavDestinations)
                            val destinationBody = remember(host) {
                                movableContentOf {
                                    RootDestinationBody(
                                        host = host,
                                        currentDestination = currentDestinationState.value,
                                        isZen = currentIsZenState.value,
                                        canSplit = currentCanSplitState.value,
                                        splitMode = currentSplitModeState.value,
                                        splitCockpitEnabled = currentSplitCockpitEnabledState.value,
                                        mountWorldViewport = currentMountWorldViewportState.value,
                                        pocketModeEnabled = currentPocketModeEnabledState.value,
                                        returnDestination = currentReturnDestinationState.value,
                                        toggleZen = currentToggleZenState.value,
                                        onExpandSplitCockpit = { splitCockpitEnabled = true },
                                        onSelectDestination = currentHandleSelectDestinationState.value,
                                        onReturnToDestination = { target ->
                                            currentHandleSelectDestinationState.value(target)
                                            returnDestination = null
                                        },
                                        visibleNavDestinations = currentVisibleNavDestinationsState.value,
                                        destinationBadges = currentDestinationBadgesState.value,
                                        worldViewport = currentWorldViewportState.value,
                                    )
                                }
                            }
                            if (nonWorldSplitMode != SplitCockpitMode.NONE) {
                                NonWorldSplitHost(
                                    host = host,
                                    destination = currentDestination,
                                    splitMode = nonWorldSplitMode,
                                    posture = currentPosture,
                                    containerOriginInWindow = containerOriginInWindow,
                                    containerWidthPx = constraints.maxWidth.toFloat(),
                                    containerHeightPx = constraints.maxHeight.toFloat(),
                                    paneMode = persistentSidePaneMode,
                                    onCyclePaneMode = {
                                        if (allowedSidePaneModesFor(currentDestination).size > 1) {
                                            val currentEffectiveMode = resolveEffectiveSidePaneMode(
                                                destination = currentDestination,
                                                paneMode = persistentSidePaneMode,
                                                hasExplicitModeForDestination =
                                                explicitSidePaneModeDestination == currentDestination,
                                            )
                                            persistentSidePaneMode = nextAllowedSidePaneMode(
                                                destination = currentDestination,
                                                currentMode = currentEffectiveMode,
                                            )
                                            explicitSidePaneModeDestination = currentDestination
                                        }
                                    },
                                    onSelectPaneMode = {
                                        if (it in allowedSidePaneModesFor(currentDestination)) {
                                            persistentSidePaneMode = it
                                            explicitSidePaneModeDestination = currentDestination
                                        }
                                    },
                                    sidePaneVisible = sidePaneVisible,
                                    onToggleSidePaneVisible = { sidePaneVisible = !sidePaneVisible },
                                    selectionState = splitSelectionState,
                                    hasExplicitPaneMode = explicitSidePaneModeDestination == currentDestination,
                                    activeMoreSubscreen = shellActiveMoreState.value,
                                    primaryContent = destinationBody,
                                )
                            } else {
                                destinationBody()
                            }
                        }
                    }
                    val dockBottomSubViewBar = shouldDockBottomSubViewBar(
                        navChrome = shellNavChrome,
                        screenKey = shellSubViewKey,
                        useStartRail = shellUseStartRail,
                        inSplitPane = shellInSplitPane,
                    )
                    if (!isZen && dockBottomSubViewBar && !shellImeVisible) {
                        Box(
                            modifier = (subViewBookMaxWidthDp?.let { Modifier.widthIn(max = it) } ?: Modifier)
                                .fillMaxWidth()
                                .testTag("shell_pipboy_bottom_subview_bar"),
                        ) {
                            SubViewBarHost(host = host, screenKey = shellSubViewKey, bookMaxWidthDp = subViewBookMaxWidthDp)
                        }
                    }
                    ErrorRecoveryModal(
                        host,
                        onNavigateFallback = { target -> currentApplyProgrammaticNavigation(target, null) },
                    )
                }
                RootModalAndStatusOverlays(
                    host = host,
                    isZen = isZen,
                    currentDestination = currentDestination,
                    snack = snack,
                    onOpenSettings = { targetKey -> currentOpenSettingsDestination(targetKey, false) },
                )
            }
        }
    }
}
