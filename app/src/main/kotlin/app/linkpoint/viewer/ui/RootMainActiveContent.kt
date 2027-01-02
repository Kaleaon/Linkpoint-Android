package app.linkpoint.viewer.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.CompanionWindowLauncher
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalBackdropBlurController
import app.linkpoint.viewer.theme.LocalBackdropBlurEnabled
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocalLcarsRailHostedSubViewKey
import app.linkpoint.viewer.ui.components.LocalNestedMovableFocusCoordinator
import app.linkpoint.viewer.ui.components.MovableFocusController
import app.linkpoint.viewer.ui.components.NestedMovableFocusCoordinator
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.liquidGlassBackdropBlur
import app.linkpoint.viewer.ui.components.movableFocusPreserving
import app.linkpoint.viewer.ui.components.rememberMovableFocusController
import app.linkpoint.viewer.ui.components.resolveThemedDividerStyle

internal enum class WorldViewportHostBranch {
    PIP,
    DESKTOP_FLOATERS,
    SPLIT_COCKPIT,
    DESTINATION_BODY,
}

@Composable
internal fun RootMainActiveContent(
    host: ViewerHost,
    currentDestination: NavDestination,
    isZen: Boolean,
    toggleZen: () -> Unit,
    snack: SnackbarHostState,
    desktopFloatersEnabled: Boolean,
    pocketModeEnabled: Boolean,
    worldVisited: Boolean,
    keepWorldInBackground: Boolean,
    appInForeground: Boolean,
    backgroundWorldTeardownActive: Boolean,
    splitCockpitEnabled: Boolean,
    splitPaneTab: SplitCockpitPane,
    splitCockpitFocusNonce: Int,
    returnDestination: NavDestination?,
    desktopMoreModalOpen: Boolean,
    desktopFloaterFocusRequestNonce: Int,
    hud2dEditLayoutMode: Boolean,
    camHudBridge: DesktopCameraHudOverlayBridge,
    dockedToolBridge: DesktopDockedToolOverlayBridge,
    persistentSidePaneMode: PersistentSidePaneMode,
    explicitSidePaneModeDestination: NavDestination?,
    sidePaneVisible: Boolean,
    splitSelectionState: NonWorldSplitSelectionState,
    activePostRailSplitState: RootPostRailSplitState,
    hasOpenModalState: State<Boolean>,
    shellActiveMoreState: State<String?>,
    currentNavLayoutState: State<NavigationLayoutProjection>,
    currentDestinationBadgesState: State<Map<NavDestination, Int>>,
    currentHandleSelectDestinationState: State<(NavDestination) -> Unit>,
    worldViewport: @Composable (Boolean, Boolean, () -> Unit, () -> Unit) -> Unit,
    worldViewportFocusController: MovableFocusController? = null,
    onUpdatePostRailSplitState: (RootPostRailSplitState) -> Unit,
    onUpdateSplitCockpitAvailable: (Boolean) -> Unit,
    onUpdateDesktopFloatersModeActive: (Boolean) -> Unit,
    onDesktopFloaterFocusChanged: (Boolean) -> Unit,
    onDesktopModalOverlayOpenChanged: (Boolean) -> Unit,
    onDismissDesktopMoreModal: () -> Unit,
    onReturnFocusToViewport: () -> Unit,
    onSelectSplitPaneTab: (SplitCockpitPane) -> Unit,
    onOpenDockedPane: (SplitCockpitPane) -> Unit,
    onSetSplitCockpitEnabled: (Boolean) -> Unit,
    onSetDestination: (NavDestination) -> Unit,
    onSetReturnDestination: (NavDestination?) -> Unit,
    onSetPersistentSidePaneMode: (PersistentSidePaneMode) -> Unit,
    onSetExplicitSidePaneModeDestination: (NavDestination?) -> Unit,
    onToggleSidePaneVisible: () -> Unit,
    onApplyProgrammaticNavigation: (NavDestination, Pair<Long, String?>?) -> Unit,
    onOpenSettingsDestination: (String?, Boolean) -> Unit,
    onPopOutPane: ((SplitCockpitPane) -> Unit)? = null,
) {
    val session = host.session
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
            val shellImeVisible = rememberEffectiveImeVisible()
            val suppressTopSubViewBar = shouldSuppressTopSubViewBar(
                navChrome = shellNavChrome,
                screenKey = shellSubViewKey,
                useStartRail = shellUseStartRail,
                inSplitPane = shellInSplitPane,
            )
            val dockBottomSubViewBar = shouldDockBottomSubViewBar(
                navChrome = shellNavChrome,
                screenKey = shellSubViewKey,
                useStartRail = shellUseStartRail,
                inSplitPane = shellInSplitPane,
            )
            val hostedSubViewKey = shellSubViewKey?.takeIf {
                !isZen &&
                    ScreenSubViewRegistry.hasLiveShellConsumer(it) &&
                    (!suppressTopSubViewBar || dockBottomSubViewBar || LocalLcarsRailHostedSubViewKey.current == it)
            }
            val topSubViewBarChrome: (@Composable () -> Unit)? = if (
                !isZen &&
                !suppressTopSubViewBar &&
                shellSubViewKey != null &&
                ScreenSubViewRegistry.hasLiveShellConsumer(shellSubViewKey)
            ) {
                {
                    SubViewBarHost(
                        host = host,
                        screenKey = shellSubViewKey,
                        bookMaxWidthDp = subViewBookMaxWidthDp,
                    )
                }
            } else {
                null
            }
            val bottomSubViewBarChrome: (@Composable () -> Unit)? = if (!isZen && dockBottomSubViewBar && !shellImeVisible) {
                {
                    Box(
                        modifier = (subViewBookMaxWidthDp?.let { Modifier.widthIn(max = it) } ?: Modifier)
                            .fillMaxWidth()
                            .testTag("shell_pipboy_bottom_subview_bar"),
                    ) {
                        SubViewBarHost(
                            host = host,
                            screenKey = shellSubViewKey,
                            bookMaxWidthDp = subViewBookMaxWidthDp,
                        )
                    }
                }
            } else {
                null
            }
            var containerOriginInWindow by remember { mutableStateOf(Offset.Zero) }
            CompositionLocalProvider(LocalShellHostedSubViewKey provides hostedSubViewKey) {
                BoxWithConstraints(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .onGloballyPositioned { coords ->
                            containerOriginInWindow = coords.positionInWindow()
                        },
                ) {
                    val currentWindowClass = currentLinkpointWindowClass()
                    val hostActivity = LocalActivity.current
                    val canPopOutCompanionWindow = CompanionWindowLauncher.canPopOutCompanionWindow(
                        windowClass = currentWindowClass,
                        isInMultiWindowMode = CompanionWindowLauncher.isHostInMultiWindowMode(hostActivity),
                    )
                    val gatedPopOutPane = if (canPopOutCompanionWindow) onPopOutPane else null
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
                    val splitDividerThicknessDp = resolveThemedDividerStyle(
                        look = LocalLinkpointLook.current,
                        style = ThemedDividerStyle.SINGLE,
                        highContrast = LocalLinkpointLook.current.highContrast,
                    ).thickness
                    val wideHorizontalGeometry = if (splitMode == SplitCockpitMode.WIDE_HORIZONTAL) {
                        resolveWideHorizontalSplitGeometry(
                            containerWidthDp = maxWidth.value,
                            floatingStartInsetDp = floatingWorldStartInsetDp,
                            dividerWidthDp = splitDividerThicknessDp.value,
                        )
                    } else {
                        null
                    }
                    val (worldWeight, dockedWeight) = if (wideHorizontalGeometry != null) {
                        wideHorizontalGeometry.primaryWeight to wideHorizontalGeometry.secondaryWeight
                    } else {
                        resolvePostRailSplitCockpitWeights(
                            splitMode = splitMode,
                            containerWidthDp = maxWidth.value,
                            floatingStartInsetDp = floatingWorldStartInsetDp,
                            baseWorldWeight = baseWorldWeight,
                            baseDockedWeight = baseDockedWeight,
                            dividerWidthDp = splitDividerThicknessDp.value,
                        )
                    }
                    SideEffect {
                        if (activePostRailSplitState != postRailSplitState) {
                            onUpdatePostRailSplitState(postRailSplitState)
                        }
                        onUpdateSplitCockpitAvailable(canSplit && !pocketModeEnabled)
                        onUpdateDesktopFloatersModeActive(!pocketModeEnabled && splitMode == SplitCockpitMode.DESKTOP_FLOATERS)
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
                    val worldViewportHostBranch = when {
                        useDesktopFloaters -> WorldViewportHostBranch.DESKTOP_FLOATERS
                        useSplitCockpit -> WorldViewportHostBranch.SPLIT_COCKPIT
                        else -> WorldViewportHostBranch.DESTINATION_BODY
                    }
                    worldViewportFocusController?.onTransitionKey(worldViewportHostBranch)
                    if (useDesktopFloaters) {
                        val hudOverlayLayout by host.hudOverlayLayoutSettings.collectAsStateWithLifecycle()
                        val showDesktopMoreModal = shouldShowDesktopMoreModal(desktopMoreModalOpen, isZen)
                        val activeMoreScreen = if (showDesktopMoreModal) {
                            shellActiveMoreState.value?.let { name ->
                                MoreScreen.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
                            }
                        } else {
                            null
                        }
                        val desktopMoreModalTitle = if (showDesktopMoreModal) {
                            stringResource(activeMoreScreen?.labelRes ?: NavDestination.MORE.labelRes)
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
                            onDismissModal = if (showDesktopMoreModal) onDismissDesktopMoreModal else null,
                            modalContent = if (showDesktopMoreModal) {
                                {
                                    DesktopMoreModalContent(
                                        host = host,
                                        visibleNavDestinations = activeVisibleNavDestinations,
                                        onDismiss = onDismissDesktopMoreModal,
                                        onSelectNavDestination = currentHandleSelectDestinationState.value,
                                        destinationBadges = currentDestinationBadgesState.value,
                                    )
                                }
                            } else {
                                null
                            },
                            modalApplyReadingMeasure = resolveDesktopMoreModalApplyReadingMeasure(activeMoreScreen),
                            desktopCameraHudOverlay = { HoistedDesktopCameraHudOverlay(camHudBridge) },
                            desktopDockedToolOverlay = { HoistedDesktopDockedToolOverlay(dockedToolBridge) },
                            hasHoistedDockedTool = dockedToolBridge.visible,
                            hud2dEditLayoutMode = hud2dEditLayoutMode,
                            onDesktopFloaterFocusChanged = onDesktopFloaterFocusChanged,
                            onDesktopModalOverlayOpenChanged = onDesktopModalOverlayOpenChanged,
                            floaterFocusRequestNonce = desktopFloaterFocusRequestNonce,
                            onReturnFocusToViewport = onReturnFocusToViewport,
                            destinationBadges = currentDestinationBadgesState.value,
                            hudScale = hudOverlayLayout.desktopCameraHudScale,
                            onPopOutPane = gatedPopOutPane,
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
                            wideHorizontalSecondaryWidthDp = wideHorizontalGeometry
                                ?.secondaryWidthDp
                                ?.takeIf { it > 0f }
                                ?.dp,
                            mountWorldViewport = mountWorldViewport,
                            splitPaneTab = splitPaneTab,
                            focusRequestNonce = splitCockpitFocusNonce,
                            onReturnFocusToViewport = onReturnFocusToViewport,
                            onSelectSplitPaneTab = onSelectSplitPaneTab,
                            onOpenDockedPane = onOpenDockedPane,
                            onCollapseSplitCockpit = { onSetSplitCockpitEnabled(false) },
                            onNavigateToDestination = onSetDestination,
                            onNavigateToMoreSubscreen = { moreKey ->
                                onSetReturnDestination(NavDestination.WORLD)
                                host.requestAppNavigation(moreScreen = moreKey)
                                onSetDestination(NavDestination.MORE)
                            },
                            toggleZen = toggleZen,
                            worldViewport = worldViewport,
                            onPopOutToWindow = gatedPopOutPane,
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
                        val currentOpenDockedPaneState = rememberUpdatedState(onOpenDockedPane)
                        val currentWorldViewportState = rememberUpdatedState(worldViewport)
                        val currentVisibleNavDestinationsState = rememberUpdatedState(activeVisibleNavDestinations)
                        val currentWorldViewportExitDestinationState = rememberUpdatedState(
                            resolveWorldViewportExitDestination(
                                navLayout = currentNavLayoutState.value,
                                chromeMode = LocalRenderedNavChromeMode.current,
                            ),
                        )
                        val isNonWorldSplitHosted = nonWorldSplitMode != SplitCockpitMode.NONE
                        val destinationBodyFocusController = rememberMovableFocusController(isNonWorldSplitHosted)
                        val currentDestinationBodyFocusController = rememberUpdatedState(destinationBodyFocusController)
                        val destinationBodyNestedFocusCoordinator = remember(host) {
                            NestedMovableFocusCoordinator()
                        }
                        val destinationBody = remember(host) {
                            movableContentOf {
                                val deferDestinationBodyRestore =
                                    destinationBodyNestedFocusCoordinator.activeInnerRestoreCount > 0
                                currentDestinationBodyFocusController.value?.onDeferRestore(deferDestinationBodyRestore)
                                CompositionLocalProvider(
                                    LocalNestedMovableFocusCoordinator provides destinationBodyNestedFocusCoordinator,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .movableFocusPreserving(
                                                controller = currentDestinationBodyFocusController.value,
                                                deferRestore = deferDestinationBodyRestore,
                                            ),
                                    ) {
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
                                            onExpandSplitCockpit = { onSetSplitCockpitEnabled(true) },
                                            onOpenDockedPane = currentOpenDockedPaneState.value,
                                            onSelectDestination = currentHandleSelectDestinationState.value,
                                            onReturnToDestination = { target ->
                                                currentHandleSelectDestinationState.value(target)
                                                onSetReturnDestination(null)
                                            },
                                            visibleNavDestinations = currentVisibleNavDestinationsState.value,
                                            worldViewportExitDestination = currentWorldViewportExitDestinationState.value,
                                            destinationBadges = currentDestinationBadgesState.value,
                                            worldViewport = currentWorldViewportState.value,
                                        )
                                    }
                                }
                            }
                        }
                        if (isNonWorldSplitHosted) {
                            val effectiveSplitDestination = resolveEffectiveSplitDestination(
                                destination = currentDestination,
                                activeMoreSubscreen = shellActiveMoreState.value,
                                activePeopleHubTab = shellActivePeopleHubTab,
                            )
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
                                    if (allowedSidePaneModesFor(effectiveSplitDestination).size > 1) {
                                        val next = cyclePersistentSidePane(
                                            destination = currentDestination,
                                            paneMode = persistentSidePaneMode,
                                            explicitSidePaneModeDestination = explicitSidePaneModeDestination,
                                            reverse = false,
                                            activeMoreSubscreen = shellActiveMoreState.value,
                                            activePeopleHubTab = shellActivePeopleHubTab,
                                        )
                                        onSetPersistentSidePaneMode(next.paneMode)
                                        onSetExplicitSidePaneModeDestination(next.explicitSidePaneModeDestination)
                                    }
                                },
                                onSelectPaneMode = {
                                    val allowed = allowedSidePaneModesFor(effectiveSplitDestination)
                                    if (allowed.size > 1 && it in allowed) {
                                        onSetPersistentSidePaneMode(it)
                                        onSetExplicitSidePaneModeDestination(effectiveSplitDestination)
                                    }
                                },
                                sidePaneVisible = sidePaneVisible,
                                onToggleSidePaneVisible = onToggleSidePaneVisible,
                                selectionState = splitSelectionState,
                                hasExplicitPaneMode = explicitSidePaneModeDestination == effectiveSplitDestination,
                                activeMoreSubscreen = shellActiveMoreState.value,
                                activePeopleHubTab = shellActivePeopleHubTab,
                                primaryTopChrome = topSubViewBarChrome,
                                primaryBottomChrome = bottomSubViewBarChrome,
                                primaryContent = destinationBody,
                            )
                        } else {
                            Column(modifier = Modifier.fillMaxSize()) {
                                topSubViewBarChrome?.invoke()
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth(),
                                ) {
                                    destinationBody()
                                }
                                bottomSubViewBarChrome?.invoke()
                            }
                        }
                    }
                }
            }
            val safeHomeDestination = resolveHomeDestination(
                navLayout = currentNavLayoutState.value,
                chromeMode = LocalRenderedNavChromeMode.current,
            )
            ErrorRecoveryModal(
                host = host,
                onNavigateFallback = { target -> onApplyProgrammaticNavigation(target, null) },
                safeHomeDestination = safeHomeDestination,
            )
        }
        RootModalAndStatusOverlays(
            host = host,
            isZen = isZen,
            currentDestination = currentDestination,
            snack = snack,
            onOpenSettings = { targetKey -> onOpenSettingsDestination(targetKey, false) },
        )
    }
}

/**
 * Resolves whether the desktop More modal overlay should enforce the active layout pack's reading
 * measure (such as Press's `520.dp`). Reading-mode screens and the More hub clamp to the reading
 * measure; explicit wide-grid or multi-column tools opt out so they can use the full `720.dp`
 * desktop modal width.
 */
internal fun resolveDesktopMoreModalApplyReadingMeasure(activeScreen: MoreScreen?): Boolean = when (activeScreen) {
    MoreScreen.INVENTORY,
    MoreScreen.OUTFITS,
    MoreScreen.PERFORMANCE_DECK,
    -> false

    else -> true
}
