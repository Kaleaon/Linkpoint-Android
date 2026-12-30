package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.PrivacyShieldState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AudioPredictiveBackHandler
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocalWorldInputController
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.PredictiveBackDefaults
import app.linkpoint.viewer.ui.components.rememberPredictiveBackPreviewState
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import kotlinx.coroutines.delay

@Composable
internal fun RootMainShellHost(
    host: ViewerHost,
    state: ConnectionState,
    isInPictureInPictureMode: Boolean,
    desktopFloatersEnabled: Boolean,
    destinationState: MutableState<NavDestination>,
    zenModeState: MutableState<Boolean>,
    showAppearanceSheetState: MutableState<Boolean>,
    showBalanceDialogState: MutableState<Boolean>,
    splitPaneTab: SplitCockpitPane,
    splitCockpitEnabled: Boolean,
    splitCockpitAvailable: Boolean,
    desktopTaskbarActiveState: MutableState<Boolean>,
    desktopShellActiveState: MutableState<Boolean>,
    desktopMenuBarActivationNonce: Int,
    desktopFloaterFocusRequestNonceState: MutableIntState,
    returnFocusToViewport: () -> Unit,
    inventoryShareTarget: ViewerHost.InventoryShareTarget?,
    abuseReportTarget: ViewerHost.AbuseReportTarget?,
    snack: SnackbarHostState,
    openSettingsDestination: (String?, Boolean) -> Unit,
    privacyShield: PrivacyShieldState,
    hideLocation: Boolean,
    formattedTitle: String,
    residentSubtitle: String,
    balanceText: String,
    pocketModeEnabled: Boolean,
    desktopCameraHudVisible: Boolean,
    worldViewport: @Composable (Boolean, Boolean, () -> Unit, () -> Unit) -> Unit,
    activeContent: @Composable (NavDestination, Boolean, () -> Unit) -> Unit,
    handleSelectDestination: (NavDestination) -> Unit,
    activePostRailSplitState: RootPostRailSplitState,
    hasOpenModal: Boolean,
    hasOpenModalState: State<Boolean>,
    shortcutTextInputFocused: Boolean,
    hasOpenWorldOverlay: Boolean,
    toggleDesktopFloater: (String) -> Unit,
    clickDesktopFloaterPill: (String) -> Unit,
    dispatchDesktopMenuAction: (DesktopMenuAction) -> Unit,
    handleShellPreviewKeyEvent: (KeyEvent) -> Boolean,
    handleShellBubbleKeyEvent: (KeyEvent) -> Boolean,
    navLayout: NavigationLayoutProjection,
    destinationBadges: Map<NavDestination, Int>,
) {
    val session = host.session
    val layout = LocalLinkpointLayout.current
    var destination by destinationState
    var zenMode by zenModeState
    var showAppearanceSheet by showAppearanceSheetState
    var showBalanceDialog by showBalanceDialogState
    var desktopTaskbarActive by desktopTaskbarActiveState
    var desktopShellActive by desktopShellActiveState
    var desktopFloaterFocusRequestNonce by desktopFloaterFocusRequestNonceState
    val zenBackPreviewState = rememberPredictiveBackPreviewState()
    val zenReducedMotion = rememberReducedMotionEnabled()
    val automationBanner by host.automationBannerState.collectAsStateWithLifecycle()
    val automationStopLabel = stringResource(R.string.quick_routines_stop_button)
    val automationUndoLabel = stringResource(R.string.automation_undo_button)
    val venueKeepLabel = stringResource(R.string.venue_profile_banner_keep)

    LaunchedEffect(automationBanner?.executionId, automationBanner?.isRunning) {
        val current = automationBanner ?: return@LaunchedEffect
        if (current.isRunning) {
            val _ = app.linkpoint.viewer.ui.components.showUndoSnackbar(
                hostState = snack,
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
                hostState = snack,
                message = current.message,
                undoLabel = actionLabel,
                onUndo = { host.undoLastAutomationExecution() },
            )
        }
    }

    val unsupportedUriNotice by host.pendingUnsupportedUriNotice.collectAsStateWithLifecycle()
    val rootContext = LocalContext.current
    val desktopChatScope = rememberCoroutineScope()
    LaunchedEffect(unsupportedUriNotice) {
        val command = unsupportedUriNotice ?: return@LaunchedEffect
        host.consumeUnsupportedUriNotice()
        val message = rootContext.getString(R.string.uri_unsupported_command_notice, command)
        val _ = snack.showSnackbar(message)
    }

    val worldSnackbarBottomClearanceState = remember {
        app.linkpoint.viewer.ui.components.WorldSnackbarBottomClearanceState()
    }
    LaunchedEffect(destination) {
        if (destination != NavDestination.WORLD) {
            worldSnackbarBottomClearanceState.clearanceDp = 0.dp
        }
    }

    CompositionLocalProvider(
        LocalSnackbarHostState provides snack,
        app.linkpoint.viewer.ui.components.LocalWorldSnackbarBottomClearanceState provides worldSnackbarBottomClearanceState,
        LocalWorldInputController provides (LocalWorldInputController.current ?: host.worldInput),
        app.linkpoint.viewer.ui.components.LocalAvatarNamesFlow provides host.session.avatarNames,
        app.linkpoint.viewer.ui.components.LocalRequestAgentNames provides host.session::requestAvatarNames,
    ) {
        AudioPredictiveBackHandler(
            enabled = zenMode && destination == NavDestination.WORLD,
            onProgress = { event ->
                zenBackPreviewState.onEvent(
                    event = event,
                    reducedMotion = zenReducedMotion,
                )
            },
            onCancel = {
                zenBackPreviewState.onCancelled(reducedMotion = zenReducedMotion)
            },
            onCommit = {
                zenMode = false
                zenBackPreviewState.onCompleted()
            },
        )

        var shellTopOverlayInsetDp by remember { mutableStateOf(0.dp) }
        val subscreenHeaderController = remember { ShellSubscreenHeaderController() }

        Box(
            Modifier
                .fillMaxSize()
                .onPreviewKeyEvent(handleShellPreviewKeyEvent)
                .onKeyEvent(handleShellBubbleKeyEvent),
        ) {
            if (isInPictureInPictureMode && destination == NavDestination.WORLD) {
                // Chrome-free Picture-in-Picture 3D viewport preserving the live WorldSurfaceView
                // and Filament WorldRenderEngine via movableContentOf.
                worldViewport(true, true, { zenMode = false }) { destination = NavDestination.CHAT }
            } else if (zenMode && destination == NavDestination.WORLD) {
                val zenChromePreviewAlpha = PredictiveBackDefaults.computeZenChromePreviewAlpha(
                    progress = zenBackPreviewState.progress,
                    reducedMotion = zenReducedMotion,
                )
                val zenKeypadActive = LocalKeypadMode.current.isKeypadActive
                val zenImeVisible = rememberImeVisible()
                val showZenSoftKeyBar = zenKeypadActive && !zenImeVisible
                val zenSelectSoftKeyLabel = stringResource(R.string.shell_soft_key_select)
                val zenBackSoftKeyLabel = stringResource(R.string.shell_soft_key_back)
                RegisterSoftKeys(
                    left = null,
                    center = SoftKeyAction(
                        label = zenSelectSoftKeyLabel,
                        legendOnly = true,
                    ),
                    right = SoftKeyAction(
                        label = zenBackSoftKeyLabel,
                        onInvoke = { zenMode = false },
                    ),
                )
                Box(Modifier.fillMaxSize()) {
                    Scaffold(
                        snackbarHost = { LinkpointSnackbarHost(snack) },
                        bottomBar = {
                            if (showZenSoftKeyBar) {
                                SoftKeyBar()
                            }
                        },
                        contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    ) { pad ->
                        val zenBottomChromeHeightDp = rememberPreImeBottomChromeHeightDp(
                            measuredBottomPaddingDp = pad.calculateBottomPadding(),
                            imeVisible = zenImeVisible,
                            zenKeypadActive,
                            LocalDensity.current,
                        )
                        CompositionLocalProvider(
                            LocalShellBottomChromeHeightDp provides zenBottomChromeHeightDp,
                        ) {
                            Column(Modifier.keyboardSafeScaffoldBody(pad)) {
                                ErrorRecoveryBanner(host, modifier = Modifier.safeTopBarPadding())
                                Box(Modifier.weight(1f).fillMaxWidth()) {
                                    activeContent(destination, true) { zenMode = false }
                                }
                            }
                        }
                    }
                    if (zenChromePreviewAlpha > 0f) {
                        RootZenExitChromePreview(
                            formattedTitle = formattedTitle,
                            destination = destination,
                            alpha = zenChromePreviewAlpha,
                            navLayout = navLayout,
                        )
                    }
                }
            } else {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val shellWindowClass = currentLinkpointWindowClass()
                    val isWide = shellWindowClass.useWideRail
                    val shellPostRailSplitState = resolveShellRootPostRailSplitState(
                        windowClass = shellWindowClass,
                        activePostRailSplitState = activePostRailSplitState,
                        desktopFloatersEnabled = desktopFloatersEnabled,
                    )
                    val shellSplitMode = shellPostRailSplitState.worldSplitMode
                    val shellHeight = maxHeight
                    val isCompactHeight = shellHeight < SHELL_COMPACT_HEIGHT_BREAKPOINT
                    val isUltraCompactWidth = maxWidth < SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT
                    val isConnected = state == ConnectionState.CONNECTED
                    val onOpenBalancePill: () -> Unit = {
                        if (isConnected) {
                            val _ = runConnectedSessionAction(session) {
                                session.refreshBalance()
                            }
                        }
                        showBalanceDialog = true
                    }
                    val isSplitCockpitOpen =
                        destination == NavDestination.WORLD &&
                            !pocketModeEnabled &&
                            !zenMode &&
                            splitCockpitAvailable &&
                            splitCockpitEnabled
                    val layoutState by host.layoutState.collectAsStateWithLifecycle()
                    val activeLayout = LocalLinkpointLayout.current
                    val packGeometry =
                        remember(layoutState.packKey, activeLayout.key) {
                            LpLayoutModel.geometryFor(layoutState.packKey.ifBlank { activeLayout.key })
                        }
                    val keypadActive = LocalKeypadMode.current.isKeypadActive
                    val compactPolicy = resolveShellCompactHeightPolicy(
                        isWide = isWide,
                        isCompactHeight = isCompactHeight,
                        windowWidthDp = maxWidth,
                        keypadActive = keypadActive,
                        posture = shellWindowClass.posture,
                    )
                    val desktopModeEnabled = shellSplitMode == SplitCockpitMode.DESKTOP_FLOATERS
                    val shellTelemetry =
                        rememberShellTelemetrySummary(
                            host = host,
                            session = session,
                            hideLocation = hideLocation,
                            enabled = shouldCollectShellTelemetry(
                                navChrome = layout.navChrome,
                                compactPolicy = compactPolicy,
                                desktopModeEnabled = desktopModeEnabled,
                                keypadActive = keypadActive,
                            ),
                        )
                    val isFlyingNow by session.isFlying.collectAsStateWithLifecycle()
                    val isSeatedNow by session.isSeated.collectAsStateWithLifecycle()
                    val isGroundSittingNow by session.isGroundSitting.collectAsStateWithLifecycle()
                    val aoProfileNow by host.aoProfile.collectAsStateWithLifecycle()
                    val shellHasDesktopTaskbar = !keypadActive && isWide && desktopModeEnabled
                    SideEffect { desktopTaskbarActive = shellHasDesktopTaskbar }
                    val miniMapStateNow by host.miniMapState.collectAsStateWithLifecycle()
                    val buildUndoRedoNow by host.buildUndoRedoAvailability.collectAsStateWithLifecycle()
                    val desktopClockLocale = LocalConfiguration.current.locales.get(0)
                        ?: LocaleFormatters.defaultLocale()
                    var desktopClockText by remember(desktopClockLocale) {
                        mutableStateOf(formatDesktopClockTime(locale = desktopClockLocale))
                    }
                    LaunchedEffect(desktopModeEnabled, desktopClockLocale) {
                        if (!desktopModeEnabled) return@LaunchedEffect
                        while (true) {
                            desktopClockText = formatDesktopClockTime(locale = desktopClockLocale)
                            delay(30_000L)
                        }
                    }
                    val desktopFloaters = remember(layoutState, destinationBadges) {
                        buildDesktopFloatersFromLayout(
                            layoutState = layoutState,
                            destinationBadges = destinationBadges,
                        )
                    }
                    val desktopDockButtons = remember(
                        isFlyingNow,
                        isSeatedNow,
                        isGroundSittingNow,
                        aoProfileNow.enabled,
                        miniMapStateNow.visible,
                        desktopModeEnabled,
                        desktopFloaters,
                        destination,
                        isConnected,
                    ) {
                        val activeIds = resolveDesktopDockActiveIds(
                            isFlying = isFlyingNow,
                            isSeated = isSeatedNow,
                            isGroundSitting = isGroundSittingNow,
                            aoEnabled = aoProfileNow.enabled,
                            miniMapVisible = miniMapStateNow.visible,
                            desktopModeEnabled = desktopModeEnabled,
                            desktopFloaters = desktopFloaters,
                            destination = destination,
                        )
                        defaultDesktopDockButtons(
                            activeIds = activeIds,
                            isConnected = isConnected,
                        )
                    }
                    val desktopChrome = DesktopChromeState(
                        enabled = desktopModeEnabled,
                        floaters = desktopFloaters,
                        dockButtons = desktopDockButtons,
                        camHudActive = desktopCameraHudVisible,
                        canUndoBuild = buildUndoRedoNow.canUndo,
                        canRedoBuild = buildUndoRedoNow.canRedo,
                        isConnected = isConnected,
                        clockText = desktopClockText,
                        onToggleFloater = toggleDesktopFloater,
                        onFloaterPillClick = clickDesktopFloaterPill,
                        onMenuAction = dispatchDesktopMenuAction,
                        onSendNearbyChat = { message ->
                            dispatchDesktopNearbyChat(
                                host = host,
                                raw = message,
                                scope = desktopChatScope,
                                context = rootContext,
                            )
                        },
                        onToggleCamHud = {
                            host.toggleDesktopCameraHudVisible()
                            if (host.desktopCameraHudVisible.value) {
                                val _ = host.requestAppNavigation(tab = "WORLD")
                            }
                        },
                        onDockButtonClick = { buttonId ->
                            dispatchDesktopMenuAction(resolveDesktopDockAction(buttonId))
                        },
                        shortcutGating = DesktopShortcutGatingState(
                            textInputFocused = shortcutTextInputFocused,
                            hasOpenShellModal = hasOpenModal,
                            hasOpenWorldOverlay = hasOpenWorldOverlay,
                        ),
                        onPreviewShortcutKeyEvent = handleShellPreviewKeyEvent,
                        isTextInputFocused = { host.worldInput.textInputFocused },
                        hasOpenModal = { hasOpenModalState.value },
                        hasOpenWorldOverlay = { host.worldInput.overlayOpen },
                        menuBarActivationNonce = desktopMenuBarActivationNonce,
                        onReleaseMenuFocus = returnFocusToViewport,
                        onFocusTopFloater = { desktopFloaterFocusRequestNonce++ },
                        onReturnFocusToViewport = returnFocusToViewport,
                    )
                    val effectiveNavChrome = resolveEffectiveNavChrome(
                        requested = layout.navChrome,
                        keypadActive = keypadActive,
                    )
                    val isDesktopShellActive = isWide &&
                        shellSplitMode == SplitCockpitMode.DESKTOP_FLOATERS &&
                        desktopChrome.enabled
                    val bookLeadingPaneWidthDp = rememberBookLeadingPaneWidthDp(
                        viewportWidthDp = maxWidth,
                        posture = shellWindowClass.posture,
                    )
                    val useStartRail = compactPolicy.useStartRail ||
                        shouldUseLiquidGlassBookCompactRail(
                            effectiveNavChrome = effectiveNavChrome,
                            keypadActive = keypadActive,
                            hasBookLeadingPane = bookLeadingPaneWidthDp != null,
                            isCompactHeight = isCompactHeight,
                            compactPolicy = compactPolicy,
                        )
                    val renderedNavChromeMode = resolveRenderedNavChromeMode(
                        effectiveNavChrome = effectiveNavChrome,
                        useStartRail = useStartRail,
                        isUltraCompact = isUltraCompactWidth || isCompactHeight,
                        suppressPspPivotStrip = compactPolicy.collapseHeaderToSingleLine || shellWindowClass.posture.isTabletop,
                        isDesktopShellActive = isDesktopShellActive,
                    )
                    val shellVisibleNavDestinations = remember(navLayout, renderedNavChromeMode) {
                        resolveVisibleNavDestinations(
                            navLayout = navLayout,
                            chromeMode = renderedNavChromeMode,
                        )
                    }
                    val shellDestinationBadges = remember(destinationBadges, shellVisibleNavDestinations) {
                        resolveShellDestinationBadgesWithMoreRollup(
                            baseBadges = destinationBadges,
                            visibleNavDestinations = shellVisibleNavDestinations,
                        )
                    }
                    SideEffect { desktopShellActive = isDesktopShellActive }
                    val hostMoreHeaderInShell = shouldHostMoreHeaderInShell(
                        effectiveNavChrome = effectiveNavChrome,
                        isDesktopShellActive = isDesktopShellActive,
                        zenMode = zenMode,
                        compactPolicy = compactPolicy,
                    )
                    val chromeState =
                        ShellChromeState(
                            title = formattedTitle,
                            subtitle = residentSubtitle,
                            balance = balanceText,
                            isWide = isWide,
                            isCompactHeight = isCompactHeight,
                            isUltraCompactWidth = isUltraCompactWidth,
                            snack = snack,
                            host = host,
                            destinationBadges = shellDestinationBadges,
                            onOpenBalance = onOpenBalancePill,
                            onOpenMyProfile = host::openOwnProfile,
                            onOpenAppearance = { showAppearanceSheet = true },
                            onLogout = host::logout,
                            selectedDestination = destination,
                            onSelectDestination = handleSelectDestination,
                            compactItems = navLayout.compactItems,
                            onOpenSettings = {
                                openSettingsDestination(null, true)
                            },
                            dockedDestination = if (isSplitCockpitOpen) splitPaneTab.toDockedNavDestination() else null,
                            navLayout = navLayout,
                            layout = LocalLinkpointLayout.current,
                            look = LocalLinkpointLook.current,
                            packGeometry = packGeometry,
                            telemetry = shellTelemetry,
                            desktopChrome = desktopChrome,
                            splitMode = if (isSplitCockpitOpen || desktopModeEnabled) shellSplitMode else SplitCockpitMode.NONE,
                            isSplitCockpitOpen = isSplitCockpitOpen,
                            viewportWidthDp = maxWidth,
                            subscreenHeader = if (hostMoreHeaderInShell) {
                                subscreenHeaderController.activeHeader
                            } else {
                                null
                            },
                            renderedNavChromeMode = renderedNavChromeMode,
                        )
                    val shellBody: @Composable () -> Unit = {
                        ShellBodyWithOverlayInsets(
                            host = host,
                            destination = destination,
                            shellHeight = shellHeight,
                            splitMode = if (isSplitCockpitOpen || desktopModeEnabled) shellSplitMode else SplitCockpitMode.NONE,
                            isSplitCockpitOpen = isSplitCockpitOpen,
                            content = { activeContent(destination, false) { zenMode = !zenMode } },
                        )
                    }
                    val softKeyOptionsLabel = stringResource(R.string.shell_soft_key_options)
                    val softKeySelectLabel = stringResource(R.string.shell_soft_key_select)
                    val softKeyBackLabel = stringResource(R.string.shell_soft_key_back)
                    RegisterSoftKeys(
                        left = SoftKeyAction(
                            label = softKeyOptionsLabel,
                            onInvoke = {
                                if (destination != NavDestination.MORE) {
                                    handleSelectDestination(NavDestination.MORE)
                                } else {
                                    showAppearanceSheet = true
                                }
                            },
                        ),
                        center = SoftKeyAction(
                            label = softKeySelectLabel,
                            legendOnly = true,
                        ),
                        right = if (destination != NavDestination.CHAT) {
                            SoftKeyAction(
                                label = softKeyBackLabel,
                                onInvoke = { handleSelectDestination(NavDestination.CHAT) },
                            )
                        } else {
                            null
                        },
                    )
                    val moreSubscreenHeaderHost: ((ShellSubscreenHeader?) -> Unit)? =
                        remember(hostMoreHeaderInShell, subscreenHeaderController) {
                            if (hostMoreHeaderInShell) {
                                { header -> subscreenHeaderController.set("more_subscreen", header) }
                            } else {
                                null
                            }
                        }
                    CompositionLocalProvider(
                        LocalShellTopOverlayInsetReporter provides { shellTopOverlayInsetDp = it },
                        LocalShellSubscreenHeaderController provides if (hostMoreHeaderInShell) subscreenHeaderController else null,
                        LocalMoreSubscreenHeaderHost provides moreSubscreenHeaderHost,
                        LocalShellCompactHeightPolicy provides compactPolicy,
                        LocalRenderedNavChromeMode provides renderedNavChromeMode,
                    ) {
                        LinkpointNavChromeShell(
                            navChrome = layout.navChrome,
                            state = chromeState,
                            content = shellBody,
                        )
                    }
                }
            }
            if (!isInPictureInPictureMode) {
                HingeSafeOverlayFrame(
                    verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                    paneContentAlignment = Alignment.TopCenter,
                    modifier = Modifier.fillMaxSize(),
                    paneTestTag = "top_overlay_stack_pane",
                ) { overlayMetrics ->
                    TopOverlayStack(
                        host = host,
                        privacyShield = privacyShield,
                        topChromeInsetDp = if (!zenMode) shellTopOverlayInsetDp else 0.dp,
                        maxHeightDp = if (
                            overlayMetrics.isConstrained &&
                            overlayMetrics.postureKind == DevicePostureKind.TABLETOP
                        ) {
                            overlayMetrics.paneHeightDp
                        } else {
                            Dp.Unspecified
                        },
                    )
                }
            }
        }

        if (!isInPictureInPictureMode && showAppearanceSheet) {
            AppearanceBottomSheet(host = host, onDismiss = { showAppearanceSheet = false })
        }
        if (!isInPictureInPictureMode && showBalanceDialog) {
            BalanceAndPaymentsDialog(
                host = host,
                onDismiss = { showBalanceDialog = false },
                onOpenTransactions = {
                    showBalanceDialog = false
                    handleSelectDestination(NavDestination.TRANSACTIONS)
                },
            )
        }
        if (!isInPictureInPictureMode) {
            RootModalDialogs(
                host = host,
                abuseReportTarget = abuseReportTarget,
                inventoryShareTarget = inventoryShareTarget,
            )
        }
        RootNotificationDrawerHost(
            host = host,
            onOpenSettings = {
                host.closeNotificationDrawer()
                openSettingsDestination(SETTINGS_NOTIFICATIONS_PANEL_KEY, false)
            },
        )
        val showPlacesDrawer by host.placesDrawerOpen.collectAsStateWithLifecycle()
        if (shouldShowRootPlacesDrawerOverlay(placesDrawerOpen = showPlacesDrawer, destination = destination)) {
            PlacesDrawer(host = host, onDismiss = host::closePlacesDrawer)
        }
        SimulatorAlertModalDialog(host)
        LoadUrlCautionModal(host)
        InboundShareDestinationSheet(host)
    }
}
