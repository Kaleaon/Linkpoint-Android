package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.WorldSnackbarBottomClearanceState
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer

@Stable
internal class RootMainState(
    val host: ViewerHost,
    private val rootFocusManager: FocusManager,
    private val onViewportFocusReturnNonceChanged: ((Int) -> Unit)?,
    val splitSelectionState: NonWorldSplitSelectionState,
    val snack: SnackbarHostState,
    val camHudBridge: DesktopCameraHudOverlayBridge,
    val dockedToolBridge: DesktopDockedToolOverlayBridge,
    val worldSnackbarBottomClearanceState: WorldSnackbarBottomClearanceState,
    val subscreenHeaderController: ShellSubscreenHeaderController,
    private val destinationState: MutableState<NavDestination>,
    private val returnDestinationState: MutableState<NavDestination?>,
    private val zenModeState: MutableState<Boolean>,
    private val showAppearanceSheetState: MutableState<Boolean>,
    private val showBalanceDialogState: MutableState<Boolean>,
    private val splitPaneTabState: MutableState<SplitCockpitPane>,
    private val splitCockpitEnabledState: MutableState<Boolean>,
    private val splitCockpitAvailableState: MutableState<Boolean>,
    private val desktopFloatersModeActiveState: MutableState<Boolean>,
    private val desktopFloaterFocusedState: MutableState<Boolean>,
    private val desktopModalOverlayOpenState: MutableState<Boolean>,
    private val desktopTaskbarActiveState: MutableState<Boolean>,
    private val desktopShellActiveState: MutableState<Boolean>,
    private val desktopMenuBarActivationNonceState: MutableState<Int>,
    private val desktopFloaterFocusRequestNonceState: MutableState<Int>,
    private val splitCockpitFocusNonceState: MutableState<Int>,
    private val viewportFocusReturnNonceState: MutableState<Int>,
    private val persistentSidePaneModeState: MutableState<PersistentSidePaneMode>,
    private val explicitSidePaneModeDestinationState: MutableState<NavDestination?>,
    private val sidePaneVisibleState: MutableState<Boolean>,
    private val desktopMoreModalOpenState: MutableState<Boolean>,
    private val worldVisitedState: MutableState<Boolean>,
    private val hud2dEditLayoutModeState: MutableState<Boolean>,
    private val activePostRailSplitStateHolder: MutableState<RootPostRailSplitState>,
    private val shellTopOverlayInsetDpState: MutableState<Dp>,
    private val currentDesktopFloatersModeState: State<Boolean>,
    private val currentPerformUiAudioState: State<(UiInteractionSound) -> Unit>,
    private val currentPerformHapticState: State<(HapticEffect) -> Unit>,
    private val currentWindowClassState: State<LinkpointWindowClass>,
    private val currentDesktopFloatersEnabledState: State<Boolean>,
    private val currentPocketModeEnabledState: State<Boolean>,
    private val currentShellActiveMoreState: State<String?>,
    private val currentHasOpenModalState: State<Boolean>,
    private val currentIsInPictureInPictureModeState: State<Boolean>,
) {
    var destination by destinationState
    var returnDestination by returnDestinationState
    var zenMode by zenModeState
    var showAppearanceSheet by showAppearanceSheetState
    var showBalanceDialog by showBalanceDialogState
    var splitPaneTab by splitPaneTabState
    var splitCockpitEnabled by splitCockpitEnabledState
    var splitCockpitAvailable by splitCockpitAvailableState
    var desktopFloatersModeActive by desktopFloatersModeActiveState
    var desktopFloaterFocused by desktopFloaterFocusedState
    var desktopModalOverlayOpen by desktopModalOverlayOpenState
    var desktopTaskbarActive by desktopTaskbarActiveState
    var desktopShellActive by desktopShellActiveState
    var desktopMenuBarActivationNonce by desktopMenuBarActivationNonceState
    var desktopFloaterFocusRequestNonce by desktopFloaterFocusRequestNonceState
    var splitCockpitFocusNonce by splitCockpitFocusNonceState
    var viewportFocusReturnNonce by viewportFocusReturnNonceState
    var persistentSidePaneMode by persistentSidePaneModeState
    var explicitSidePaneModeDestination by explicitSidePaneModeDestinationState
    var sidePaneVisible by sidePaneVisibleState
    var desktopMoreModalOpen by desktopMoreModalOpenState
    var worldVisited by worldVisitedState
    var hud2dEditLayoutMode by hud2dEditLayoutModeState
    var activePostRailSplitState by activePostRailSplitStateHolder
    var shellTopOverlayInsetDp by shellTopOverlayInsetDpState

    val currentDesktopFloatersMode: Boolean
        get() = currentDesktopFloatersModeState.value

    val currentPerformUiAudio: (UiInteractionSound) -> Unit
        get() = currentPerformUiAudioState.value

    val hasOpenModal: Boolean
        get() = currentHasOpenModalState.value

    fun returnFocusToViewport() {
        rootFocusManager.clearFocus(force = true)
        viewportFocusReturnNonce++
        onViewportFocusReturnNonceChanged?.invoke(viewportFocusReturnNonce)
    }

    fun dismissDesktopMoreModal() {
        desktopMoreModalOpen = false
        host.pendingMoreNavigation.value?.let { host.consumeMoreNavigation(it.first) }
        host.reportMoreSubscreen(null)
    }

    fun openDesktopMoreModal(moreScreen: String?) {
        destination = NavDestination.WORLD
        desktopMoreModalOpen = true
        if (moreScreen.isNullOrBlank()) {
            val _ = host.requestAppNavigation(clearMoreScreen = true)
        } else {
            val _ = host.requestAppNavigation(moreScreen = moreScreen)
        }
    }

    fun openDesktopFloater(floaterId: String) {
        if (desktopMoreModalOpen) {
            dismissDesktopMoreModal()
        }
        openDesktopFloaterInWorkspace(
            floaterId = floaterId,
            host = host,
            onPinWorldDestination = { destination = NavDestination.WORLD },
        )
    }

    fun applyProgrammaticNavigation(
        target: NavDestination,
        pendingMore: Pair<Long, String?>?,
    ) {
        dispatchProgrammaticNavigation(
            target = target,
            desktopFloatersModeActive = currentDesktopFloatersMode,
            pendingMoreNavigation = pendingMore,
            onConsumeMoreNavigation = host::consumeMoreNavigation,
            onOpenDesktopFloater = ::openDesktopFloater,
            onOpenDesktopMoreModal = ::openDesktopMoreModal,
            onNavigateDestination = { destination = it },
        )
    }

    fun openSettingsDestination(
        targetKey: String?,
        preserveReturnDestinationFromWorld: Boolean,
    ) {
        dispatchSettingsNavigation(
            desktopFloatersModeActive = currentDesktopFloatersMode,
            currentDestination = destination,
            targetKey = targetKey,
            preserveReturnDestinationFromWorld = preserveReturnDestinationFromWorld,
            onSetSettingsTargetKey = { host.openSettingsTargetKey.value = it },
            onSetReturnDestination = { returnDestination = it },
            onRequestMoreSettings = { host.openSettingsRequested.value = true },
            onOpenDesktopFloater = ::openDesktopFloater,
            onNavigateDestination = { destination = it },
        )
    }

    fun applyDeepLinkNavigation(nav: DeepLinkNavResult) {
        val openDesktopFloaterId = nav.openDesktopFloaterId
        if (openDesktopFloaterId != null) {
            openDesktopFloater(openDesktopFloaterId)
        } else {
            destination = nav.destination
        }
        if (nav.enableSplitCockpit) {
            splitCockpitEnabled = true
            splitPaneTab = nav.splitPane ?: SplitCockpitPane.CHAT
        }
        if (nav.exitZenMode && nav.destination == NavDestination.WORLD) zenMode = false
    }

    fun handleSelectDestination(tapped: NavDestination) {
        val activeSplitMode = resolveSplitCockpitMode(
            windowClass = currentWindowClassState.value,
            desktopFloatersEnabled = currentDesktopFloatersEnabledState.value,
        )
        if (!zenMode && activeSplitMode == SplitCockpitMode.DESKTOP_FLOATERS) {
            handleDesktopFloatersDestinationSelection(
                tapped = tapped,
                currentDestination = destination,
                isMoreModalOpen = desktopMoreModalOpen,
                performUiAudio = currentPerformUiAudio,
                performHaptic = currentPerformHapticState.value,
                onPinWorldDestination = { destination = NavDestination.WORLD },
                onOpenFloater = ::openDesktopFloater,
                onOpenMoreHubModal = { openDesktopMoreModal(null) },
                onDismissMoreModal = ::dismissDesktopMoreModal,
            )
        } else {
            val splitCockpitOpen =
                destination == NavDestination.WORLD &&
                    !currentPocketModeEnabledState.value &&
                    !zenMode &&
                    splitCockpitAvailable &&
                    splitCockpitEnabled
            val resolved = selectShellDestinationWithAudio(
                tapped = tapped,
                currentDestination = destination,
                currentSplitPane = splitPaneTab,
                isSplitCockpitOpen = splitCockpitOpen,
                performUiAudio = currentPerformUiAudio,
                performHaptic = currentPerformHapticState.value,
            )
            destination = resolved.destination
            splitPaneTab = resolved.splitPaneTab
        }
    }

    fun isPersistentRadarMapPaneVisible(
        targetDestination: NavDestination,
        postRailSplitState: RootPostRailSplitState,
    ): Boolean {
        val effectiveDestination = resolveEffectiveSplitDestination(
            destination = targetDestination,
            activeMoreSubscreen = currentShellActiveMoreState.value,
        )
        return !effectiveDestination.isDetailSplitDestination() &&
            allowedSidePaneModesFor(effectiveDestination).size > 1 &&
            isSwitchableSecondaryPaneVisible(
                destination = effectiveDestination,
                windowClass = postRailSplitState.windowClass,
                containerWidthDp = postRailSplitState.containerWidthDp,
                sidePaneVisible = sidePaneVisible,
            )
    }

    fun cyclePersistentSidePane(
        targetDestination: NavDestination,
        reverse: Boolean,
    ) {
        if (allowedSidePaneModesFor(targetDestination).size > 1) {
            val currentEffectiveMode = resolveEffectiveSidePaneMode(
                destination = targetDestination,
                paneMode = persistentSidePaneMode,
                hasExplicitModeForDestination = explicitSidePaneModeDestination == targetDestination,
            )
            persistentSidePaneMode = if (reverse) {
                previousAllowedSidePaneMode(
                    destination = targetDestination,
                    currentMode = currentEffectiveMode,
                )
            } else {
                nextAllowedSidePaneMode(
                    destination = targetDestination,
                    currentMode = currentEffectiveMode,
                )
            }
            explicitSidePaneModeDestination = targetDestination
        }
    }

    fun cycleWindowOrPane(reverse: Boolean) {
        val currentPostRailSplit = activePostRailSplitState
        val activeSplitMode = currentPostRailSplit.worldSplitMode
        if (destination == NavDestination.WORLD &&
            !zenMode &&
            activeSplitMode == SplitCockpitMode.DESKTOP_FLOATERS
        ) {
            val nextFloaterId = resolveNextDesktopFloaterToFocus(
                layoutState = host.layoutState.value,
                focusedFloaterId = null,
                reverse = reverse,
            )
            if (nextFloaterId != null) {
                host.focusLayoutPanel(nextFloaterId)
                if (LpLayoutModel.isInventoryPanelId(nextFloaterId)) {
                    host.inventoryPaneCoordinator.markFocused(nextFloaterId)
                }
            }
        } else if (isPersistentRadarMapPaneVisible(destination, currentPostRailSplit)) {
            cyclePersistentSidePane(destination, reverse)
        }
    }

    fun toggleDesktopFloater(floaterId: String) {
        toggleDesktopFloaterInWorkspace(
            floaterId = floaterId,
            host = host,
            isDesktopFloatersMode = currentDesktopFloatersMode,
            onPinWorldDestination = { destination = NavDestination.WORLD },
            onSelectDestination = ::handleSelectDestination,
        )
    }

    fun clickDesktopFloaterPill(floaterId: String) {
        clickDesktopFloaterPillInWorkspace(
            floaterId = floaterId,
            host = host,
            isDesktopFloatersMode = currentDesktopFloatersMode,
            onPinWorldDestination = { destination = NavDestination.WORLD },
            onSelectDestination = ::handleSelectDestination,
        )
    }

    fun isDesktopMenuBarActive(): Boolean = !((currentIsInPictureInPictureModeState.value || zenMode) && destination == NavDestination.WORLD) && desktopShellActive

    fun dispatchDesktopMenuAction(action: DesktopMenuAction) {
        executeDesktopMenuAction(
            action = action,
            host = host,
            session = host.session,
            onOpenAppearance = { showAppearanceSheet = true },
            onSelectDestination = ::handleSelectDestination,
            onToggleFloater = ::toggleDesktopFloater,
            onCycleWindowOrPane = ::cycleWindowOrPane,
            isDesktopFloatersMode = currentDesktopFloatersMode,
            onOpenFloater = ::openDesktopFloater,
            onOpenMoreModal = ::openDesktopMoreModal,
            onFocusMenuBar = { desktopMenuBarActivationNonce++ },
        )
    }

    fun handleShellPreviewKeyEvent(keyEvent: KeyEvent): Boolean {
        val persistentRadarMapVisible = isPersistentRadarMapPaneVisible(destination, activePostRailSplitState)
        return dispatchRootPreviewKeyEvent(
            key = keyEvent.key,
            type = keyEvent.type,
            isCtrlPressed = keyEvent.isCtrlPressed,
            isShiftPressed = keyEvent.isShiftPressed,
            isAltPressed = keyEvent.isAltPressed,
            textInputFocused = host.worldInput.textInputFocused,
            hasOpenModal = hasOpenModal,
            hasOpenWorldOverlay = host.worldInput.overlayOpen,
            isPersistentRadarMapVisible = persistentRadarMapVisible,
            floaters = buildDesktopFloatersFromLayout(host.layoutState.value),
            isDesktopFloatersMode = currentDesktopFloatersMode,
            isDesktopModeEnabled = isDesktopMenuBarActive(),
            repeatCount = keyEvent.nativeKeyEvent.repeatCount,
            performUiAudio = currentPerformUiAudio,
            onCyclePersistentPane = { cyclePersistentSidePane(destination, false) },
            onDispatchDesktopMenuAction = ::dispatchDesktopMenuAction,
        )
    }

    fun handleShellBubbleKeyEvent(keyEvent: KeyEvent): Boolean = dispatchRootBubbleKeyEvent(
        keyEvent = keyEvent,
        textInputFocused = host.worldInput.textInputFocused,
        hasOpenShellModal = hasOpenModal,
        hasOpenWorldOverlay = host.worldInput.overlayOpen,
        isDesktopModeEnabled = isDesktopMenuBarActive(),
        performUiAudio = currentPerformUiAudio,
        onActivateMenuBar = { desktopMenuBarActivationNonce++ },
    )
}

@Composable
internal fun rememberRootMainState(
    host: ViewerHost,
    state: ConnectionState,
    isInPictureInPictureMode: Boolean,
    desktopFloatersEnabled: Boolean,
    pocketModeEnabled: Boolean,
    shellActiveMore: String?,
    hasExternalModalOpen: Boolean,
    onViewportFocusReturnNonceChanged: ((Int) -> Unit)?,
): RootMainState {
    val windowClass = currentLinkpointWindowClass()
    val keypadActive = LocalKeypadMode.current.isKeypadActive
    val initialSplitMode = resolveSplitCockpitMode(
        windowClass = windowClass,
        desktopFloatersEnabled = desktopFloatersEnabled,
    )
    val initialSplitEligible = initialSplitMode.isDockedSplitCockpit
    val initialDesktopTaskbarActive = !keypadActive &&
        windowClass.useWideRail &&
        initialSplitMode == SplitCockpitMode.DESKTOP_FLOATERS

    val destinationState = rememberSaveable { mutableStateOf(resolveInitialDestination(initialSplitMode)) }
    val returnDestinationState = rememberSaveable { mutableStateOf<NavDestination?>(null) }
    val zenModeState = rememberSaveable { mutableStateOf(host.layoutState.value.zen) }
    val showAppearanceSheetState = rememberSaveable { mutableStateOf(false) }
    val showBalanceDialogState = rememberSaveable { mutableStateOf(false) }
    val splitPaneTabState = rememberSaveable { mutableStateOf(SplitCockpitPane.CHAT) }
    val splitCockpitEnabledState = rememberSaveable { mutableStateOf(true) }
    val splitCockpitAvailableState = remember { mutableStateOf(initialSplitEligible) }
    val desktopFloatersModeActiveState = remember {
        mutableStateOf(initialSplitMode == SplitCockpitMode.DESKTOP_FLOATERS)
    }
    val desktopFloaterFocusedState = remember { mutableStateOf(false) }
    val desktopModalOverlayOpenState = remember { mutableStateOf(false) }
    val desktopTaskbarActiveState = remember { mutableStateOf(initialDesktopTaskbarActive) }
    val desktopShellActiveState = remember { mutableStateOf(initialDesktopTaskbarActive) }
    val desktopMenuBarActivationNonceState = remember { mutableIntStateOf(0) }
    val desktopFloaterFocusRequestNonceState = remember { mutableIntStateOf(0) }
    val splitCockpitFocusNonceState = remember { mutableIntStateOf(0) }
    val viewportFocusReturnNonceState = remember { mutableIntStateOf(0) }
    val persistentSidePaneModeState = rememberSaveable { mutableStateOf(PersistentSidePaneMode.MAP) }
    val explicitSidePaneModeDestinationState = rememberSaveable { mutableStateOf<NavDestination?>(null) }
    val sidePaneVisibleState = rememberSaveable { mutableStateOf(DEFAULT_SIDE_PANE_VISIBLE) }
    val splitSelectionState = remember { NonWorldSplitSelectionState() }
    val snack = remember { SnackbarHostState() }
    val desktopMoreModalOpenState = rememberSaveable { mutableStateOf(false) }
    val worldVisitedState = rememberSaveable { mutableStateOf(destinationState.value == NavDestination.WORLD) }
    val camHudBridge = remember(host) { DesktopCameraHudOverlayBridge() }
    val dockedToolBridge = remember(host) { DesktopDockedToolOverlayBridge() }
    val hud2dEditLayoutModeState = remember(host) { mutableStateOf(false) }
    val activePostRailSplitStateHolder = remember {
        mutableStateOf(
            resolveRootPostRailSplitState(
                windowClass = windowClass,
                containerWidthDp = windowClass.widthDp,
                desktopFloatersEnabled = desktopFloatersEnabled,
            ),
        )
    }
    val worldSnackbarBottomClearanceState = remember { WorldSnackbarBottomClearanceState() }
    val shellTopOverlayInsetDpState = remember { mutableStateOf(0.dp) }
    val subscreenHeaderController = remember { ShellSubscreenHeaderController() }

    val rootFocusManager = LocalFocusManager.current
    val performUiAudio = rememberUiAudioPerformer()
    val performHaptic = rememberHapticPerformer()

    val hasOpenModal = showAppearanceSheetState.value ||
        showBalanceDialogState.value ||
        hasExternalModalOpen ||
        (desktopMoreModalOpenState.value && desktopFloatersModeActiveState.value)

    val currentDesktopFloatersModeState = rememberUpdatedState(desktopFloatersModeActiveState.value)
    val currentPerformUiAudioState = rememberUpdatedState(performUiAudio)
    val currentPerformHapticState = rememberUpdatedState(performHaptic)
    val currentWindowClassState = rememberUpdatedState(windowClass)
    val currentDesktopFloatersEnabledState = rememberUpdatedState(desktopFloatersEnabled)
    val currentPocketModeEnabledState = rememberUpdatedState(pocketModeEnabled)
    val currentShellActiveMoreState = rememberUpdatedState(shellActiveMore)
    val currentHasOpenModalState = rememberUpdatedState(hasOpenModal)
    val currentIsInPictureInPictureModeState = rememberUpdatedState(isInPictureInPictureMode)

    val mainState = remember(host, rootFocusManager, onViewportFocusReturnNonceChanged) {
        RootMainState(
            host = host,
            rootFocusManager = rootFocusManager,
            onViewportFocusReturnNonceChanged = onViewportFocusReturnNonceChanged,
            splitSelectionState = splitSelectionState,
            snack = snack,
            camHudBridge = camHudBridge,
            dockedToolBridge = dockedToolBridge,
            worldSnackbarBottomClearanceState = worldSnackbarBottomClearanceState,
            subscreenHeaderController = subscreenHeaderController,
            destinationState = destinationState,
            returnDestinationState = returnDestinationState,
            zenModeState = zenModeState,
            showAppearanceSheetState = showAppearanceSheetState,
            showBalanceDialogState = showBalanceDialogState,
            splitPaneTabState = splitPaneTabState,
            splitCockpitEnabledState = splitCockpitEnabledState,
            splitCockpitAvailableState = splitCockpitAvailableState,
            desktopFloatersModeActiveState = desktopFloatersModeActiveState,
            desktopFloaterFocusedState = desktopFloaterFocusedState,
            desktopModalOverlayOpenState = desktopModalOverlayOpenState,
            desktopTaskbarActiveState = desktopTaskbarActiveState,
            desktopShellActiveState = desktopShellActiveState,
            desktopMenuBarActivationNonceState = desktopMenuBarActivationNonceState,
            desktopFloaterFocusRequestNonceState = desktopFloaterFocusRequestNonceState,
            splitCockpitFocusNonceState = splitCockpitFocusNonceState,
            viewportFocusReturnNonceState = viewportFocusReturnNonceState,
            persistentSidePaneModeState = persistentSidePaneModeState,
            explicitSidePaneModeDestinationState = explicitSidePaneModeDestinationState,
            sidePaneVisibleState = sidePaneVisibleState,
            desktopMoreModalOpenState = desktopMoreModalOpenState,
            worldVisitedState = worldVisitedState,
            hud2dEditLayoutModeState = hud2dEditLayoutModeState,
            activePostRailSplitStateHolder = activePostRailSplitStateHolder,
            shellTopOverlayInsetDpState = shellTopOverlayInsetDpState,
            currentDesktopFloatersModeState = currentDesktopFloatersModeState,
            currentPerformUiAudioState = currentPerformUiAudioState,
            currentPerformHapticState = currentPerformHapticState,
            currentWindowClassState = currentWindowClassState,
            currentDesktopFloatersEnabledState = currentDesktopFloatersEnabledState,
            currentPocketModeEnabledState = currentPocketModeEnabledState,
            currentShellActiveMoreState = currentShellActiveMoreState,
            currentHasOpenModalState = currentHasOpenModalState,
            currentIsInPictureInPictureModeState = currentIsInPictureInPictureModeState,
        )
    }

    RootMainSideEffects(
        host = host,
        state = state,
        windowClass = windowClass,
        desktopFloatersEnabled = desktopFloatersEnabled,
        pocketModeEnabled = pocketModeEnabled,
        mainState = mainState,
        rootContext = LocalContext.current,
    )

    return mainState
}

@Composable
private fun RootMainSideEffects(
    host: ViewerHost,
    state: ConnectionState,
    windowClass: LinkpointWindowClass,
    desktopFloatersEnabled: Boolean,
    pocketModeEnabled: Boolean,
    mainState: RootMainState,
    rootContext: Context,
) {
    val activeAccountScope = host.activeAccountKey()
    LaunchedEffect(activeAccountScope, state) {
        if (state == ConnectionState.DISCONNECTED) {
            mainState.splitSelectionState.clearAll()
        }
    }
    LaunchedEffect(activeAccountScope) {
        mainState.splitSelectionState.clearAll()
    }

    SyncPersistedZenMode(
        host = host,
        zenMode = mainState.zenMode,
        onZenModeSync = { mainState.zenMode = it },
    )

    val imTarget by host.imTarget.collectAsStateWithLifecycle()
    DeepLinkNavigationEffect(
        target = imTarget,
        currentDestination = mainState.destination,
        splitCockpitAvailable = mainState.splitCockpitAvailable,
        desktopFloatersModeActive = mainState.desktopFloatersModeActive,
        onNavigate = mainState::applyDeepLinkNavigation,
    )
    val groupTarget by host.groupTarget.collectAsStateWithLifecycle()
    DeepLinkNavigationEffect(
        target = groupTarget,
        currentDestination = mainState.destination,
        splitCockpitAvailable = mainState.splitCockpitAvailable,
        desktopFloatersModeActive = mainState.desktopFloatersModeActive,
        onNavigate = mainState::applyDeepLinkNavigation,
    )
    val conferenceTarget by host.conferenceTarget.collectAsStateWithLifecycle()
    DeepLinkNavigationEffect(
        target = conferenceTarget,
        currentDestination = mainState.destination,
        splitCockpitAvailable = mainState.splitCockpitAvailable,
        desktopFloatersModeActive = mainState.desktopFloatersModeActive,
        onNavigate = mainState::applyDeepLinkNavigation,
    )
    val chatTabTarget by host.chatTabTarget.collectAsStateWithLifecycle()
    LaunchedEffect(chatTabTarget) {
        if (chatTabTarget != null) {
            if (mainState.desktopFloatersModeActive) {
                mainState.zenMode = false
            }
            mainState.applyProgrammaticNavigation(NavDestination.CHAT, null)
        }
    }
    val debugTab by host.debugTab.collectAsStateWithLifecycle()
    LaunchedEffect(debugTab) {
        debugTab?.let { name ->
            NavDestination.fromRouteName(name)?.let { target ->
                if (target == NavDestination.RADAR) {
                    host.peopleHubTab.value = PeopleHubTab.NEARBY
                }
                mainState.destination = target
            }
        }
    }
    val mcpTabReq by host.pendingTabNavigation.collectAsStateWithLifecycle()
    LaunchedEffect(mcpTabReq) {
        val req = mcpTabReq ?: return@LaunchedEffect
        NavDestination.fromRouteName(req.second)?.let { target ->
            if (target == NavDestination.RADAR) {
                host.peopleHubTab.value = PeopleHubTab.NEARBY
            }
            if (!mainState.desktopFloatersModeActive &&
                target == NavDestination.MORE &&
                mainState.destination != NavDestination.MORE &&
                host.pendingTabReturnPreserve.value == req.first
            ) {
                mainState.returnDestination = mainState.destination
            }
            if (target != NavDestination.MORE) {
                host.pendingMoreNavigation.value
                    ?.takeIf { it.second == null }
                    ?.let { host.consumeMoreNavigation(it.first) }
            }
            mainState.applyProgrammaticNavigation(
                target,
                if (target == NavDestination.MORE) host.pendingMoreNavigation.value else null,
            )
        }
        host.consumeTabNavigation(req.first)
    }
    val mcpZenReq by host.pendingZenModeRequest.collectAsStateWithLifecycle()
    LaunchedEffect(mcpZenReq) {
        val req = mcpZenReq ?: return@LaunchedEffect
        if (req.second && mainState.destination != NavDestination.WORLD) {
            mainState.destination = NavDestination.WORLD
        }
        mainState.zenMode = req.second
        host.consumeZenModeRequest(req.first)
    }
    val hud2dEditReq by host.pendingHud2dEditLayoutRequest.collectAsStateWithLifecycle()
    LaunchedEffect(hud2dEditReq) {
        hud2dEditReq ?: return@LaunchedEffect
        mainState.zenMode = false
        mainState.destination = NavDestination.WORLD
    }
    LaunchedEffect(mainState.destination) {
        if (mainState.destination != NavDestination.MORE && mainState.returnDestination != null) {
            mainState.returnDestination = null
        }
        val reportedTab = if (mainState.destination == NavDestination.RADAR) "RADAR" else mainState.destination.toTelemetryTabName()
        host.reportAppTab(reportedTab)
        if (mainState.destination != NavDestination.MORE) {
            host.reportMoreSubscreen(mainState.destination.toCompatMoreSubscreen())
        }
    }

    RootSessionNoticeEffect(
        session = host.session,
        snack = mainState.snack,
        host = host,
    )

    var previousDesktopFloatersModeActive by remember { mutableStateOf(mainState.desktopFloatersModeActive) }
    LaunchedEffect(mainState.desktopFloatersModeActive, pocketModeEnabled) {
        val enteredDesktopFloaters = !previousDesktopFloatersModeActive && mainState.desktopFloatersModeActive
        previousDesktopFloatersModeActive = mainState.desktopFloatersModeActive
        if (enteredDesktopFloaters && !pocketModeEnabled && mainState.destination != NavDestination.WORLD) {
            mainState.destination = NavDestination.WORLD
        }
    }

    val releaseParkedWorldSignal by host.releaseParkedWorldSignal.collectAsStateWithLifecycle()
    var lastHandledReleaseSignal by remember { mutableLongStateOf(releaseParkedWorldSignal) }
    LaunchedEffect(mainState.destination) {
        val isWorld = mainState.destination == NavDestination.WORLD
        if (isWorld) mainState.worldVisited = true
        host.setWorldTabActive(isWorld)
    }
    DisposableEffect(host) {
        onDispose {
            host.setWorldTabActive(false)
        }
    }
    LaunchedEffect(releaseParkedWorldSignal) {
        if (releaseParkedWorldSignal != lastHandledReleaseSignal) {
            lastHandledReleaseSignal = releaseParkedWorldSignal
            if (mainState.destination != NavDestination.WORLD) {
                mainState.worldVisited = false
            }
        }
    }
    RootPendingNavigationEffects(
        host = host,
        onNavigate = { target -> mainState.applyProgrammaticNavigation(target, null) },
    )

    SideEffect {
        if (mainState.zenMode && mainState.destination == NavDestination.WORLD) {
            val zenSplitState = resolveRootPostRailSplitState(
                windowClass = windowClass,
                containerWidthDp = windowClass.widthDp,
                desktopFloatersEnabled = desktopFloatersEnabled,
            )
            if (mainState.activePostRailSplitState != zenSplitState) {
                mainState.activePostRailSplitState = zenSplitState
            }
        }
    }

    val automationBanner by host.automationBannerState.collectAsStateWithLifecycle()
    val automationStopLabel = stringResource(R.string.quick_routines_stop_button)
    val automationUndoLabel = stringResource(R.string.automation_undo_button)
    val venueKeepLabel = stringResource(R.string.venue_profile_banner_keep)
    val automationBannerExecutionId = automationBanner?.executionId
    val automationBannerIsRunning = automationBanner?.isRunning
    LaunchedEffect(automationBannerExecutionId, automationBannerIsRunning) {
        val current = automationBanner ?: return@LaunchedEffect
        if (current.isRunning) {
            val _ = app.linkpoint.viewer.ui.components.showUndoSnackbar(
                hostState = mainState.snack,
                message = current.message,
                undoLabel = automationStopLabel,
                onUndo = { host.stopQuickRoutine() },
            )
        } else if (current.canUndo) {
            val actionLabel = if (
                current.isVenueProfile &&
                current.actionLabel == app.linkpoint.viewer.ParcelVenueProfileController.ACTION_KEEP
            ) {
                venueKeepLabel
            } else {
                automationUndoLabel
            }
            val _ = app.linkpoint.viewer.ui.components.showUndoSnackbar(
                hostState = mainState.snack,
                message = current.message,
                undoLabel = actionLabel,
                onUndo = { host.undoLastAutomationExecution() },
            )
        }
    }

    val unsupportedUriNotice by host.pendingUnsupportedUriNotice.collectAsStateWithLifecycle()
    LaunchedEffect(unsupportedUriNotice) {
        val command = unsupportedUriNotice ?: return@LaunchedEffect
        host.consumeUnsupportedUriNotice()
        val message = rootContext.getString(R.string.uri_unsupported_command_notice, command)
        val _ = mainState.snack.showSnackbar(message)
    }

    LaunchedEffect(mainState.destination) {
        if (mainState.destination != NavDestination.WORLD) {
            mainState.worldSnackbarBottomClearanceState.clearanceDp = 0.dp
        }
    }
}
