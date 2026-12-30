package app.linkpoint.viewer.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.PictureInPicturePolicy
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LiquidGlassBackdropBlurHost
import app.linkpoint.viewer.ui.components.LocalHapticsEnabled
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.LocalWorldInputController
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.cappedFractionalWidth
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.logo.LinkpointLogo
import app.linkpoint.viewer.ui.logo.LinkpointLogoVariant
import app.linkpoint.viewer.update.UpdateGate

@Composable
fun LinkpointApp(
    host: ViewerHost,
    onInitialContentReady: () -> Unit = {},
    onWorldViewportBoundsChanged: (PictureInPicturePolicy.PipViewportBounds?) -> Unit = {},
) {
    val hostActivity = LocalActivity.current
    LaunchedEffect(host, hostActivity) {
        val activeActivity = hostActivity ?: return@LaunchedEffect
        host.pendingCredentialSave.collect { pending ->
            if (pending != null) {
                host.consumePendingCredentialSave(pending.id)
                val _ = host.credentialGateway.savePasswordCredential(
                    activity = activeActivity,
                    id = pending.id,
                    password = pending.password,
                )
            }
        }
    }
    val paletteKey by host.palette.collectAsStateWithLifecycle()
    val layoutKey by host.layout.collectAsStateWithLifecycle()
    val hapticsEnabled by host.hapticFeedbackEnabled.collectAsStateWithLifecycle()
    val reduceMotionEnabled by host.reduceMotionEnabled.collectAsStateWithLifecycle()
    val uiEffects by host.uiEffectsState.collectAsStateWithLifecycle()
    val largeTypeEnabled by host.largeTypeEnabled.collectAsStateWithLifecycle()
    val colorVisionModeKey by host.colorVisionModeKey.collectAsStateWithLifecycle()
    val colorVisionMode = remember(colorVisionModeKey) {
        app.linkpoint.viewer.theme.ColorVisionMode.fromStorageKey(colorVisionModeKey)
    }
    val dyslexiaReadingModeEnabled by host.dyslexiaReadingModeEnabled.collectAsStateWithLifecycle()
    val compactDensityEnabled by host.compactDensityEnabled.collectAsStateWithLifecycle()
    val customTheme by host.customTheme.collectAsStateWithLifecycle()
    val appLanguageTag by host.appLanguageTag.collectAsStateWithLifecycle()
    val systemLayoutDirection = LocalLayoutDirection.current
    val resolvedLayoutDirection = remember(appLanguageTag, systemLayoutDirection) {
        if (appLanguageTag.isBlank()) {
            systemLayoutDirection
        } else if (app.linkpoint.viewer.locale.AppLanguages.isRtl(appLanguageTag)) {
            LayoutDirection.Rtl
        } else {
            LayoutDirection.Ltr
        }
    }
    val windowPosture = rememberWindowPosture()
    val windowClass = rememberLinkpointWindowClass(
        posture = windowPosture,
        largeTypeEnabled = largeTypeEnabled,
    )
    val keypadModeOverride by host.keypadModeOverride.collectAsStateWithLifecycle()
    val keypadMode = rememberKeypadMode(developerOverride = keypadModeOverride)
    val windowDensity = LocalDensity.current
    val windowContainerSize = LocalWindowInfo.current.containerSize
    val windowLayoutClass = remember(windowContainerSize, windowDensity, windowPosture) {
        with(windowDensity) {
            classifyWindowLayout(
                widthDp = windowContainerSize.width.toDp().value,
                heightDp = windowContainerSize.height.toDp().value,
                posture = windowPosture,
            )
        }
    }
    val activePack = LayoutPacks.byKey(layoutKey)
    val displayPrivacyPolicy by host.displayPrivacyPolicy.collectAsStateWithLifecycle()
    val uiAudioFeedback = remember(host, activePack.navChrome) {
        { sound: UiInteractionSound ->
            host.uiSounds.playInteraction(sound, activePack.navChrome)
        }
    }
    CompositionLocalProvider(
        LocalHapticsEnabled provides hapticsEnabled,
        LocalUiAudioFeedback provides uiAudioFeedback,
        LocalReduceMotionPreference provides reduceMotionEnabled,
        LocalLayoutDirection provides resolvedLayoutDirection,
        LocalWindowPosture provides windowPosture,
        LocalLinkpointWindowClass provides windowClass,
        LocalWindowLayoutClass provides windowLayoutClass,
        LocalKeypadMode provides keypadMode,
        LocalSoftKeyRegistry provides host.softKeyHost,
        LocalWorldInputController provides host.worldInput,
        LocalPipViewportBoundsReporter provides onWorldViewportBoundsChanged,
        LocalDisplayPrivacyPolicy provides displayPrivacyPolicy,
    ) {
        LinkpointTheme(
            palette = Palettes.byKey(paletteKey),
            layout = activePack,
            customTheme = customTheme,
            crtEffectsEnabled = uiEffects.crtEffectsEnabled,
            glassEffectsEnabled = uiEffects.glassEffectsEnabled,
            decorativeMotionAllowed = uiEffects.decorativeAnimationsEnabled,
            largeTypeEnabled = largeTypeEnabled,
            compactDensityEnabled = compactDensityEnabled,
            uiEffectsState = uiEffects,
            colorVisionMode = colorVisionMode,
            dyslexiaReadingModeEnabled = dyslexiaReadingModeEnabled,
        ) {
            ThemedSurface(
                modifier = Modifier
                    .fillMaxSize()
                    .semantics { testTagsAsResourceId = true },
                role = ThemedSurfaceRole.PANEL,
                shape = RectangleShape,
                containerColor = MaterialTheme.colorScheme.background,
                useDefaultBorder = false,
                allowBorderlessInBrutalist = true,
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
            ) {
                val state by host.session.state.collectAsStateWithLifecycle()
                val isInPip by host.isInPictureInPictureMode.collectAsStateWithLifecycle()
                val worldSession by host.worldSession.collectAsStateWithLifecycle()
                // TalkBack: entering/leaving PiP swaps the whole chrome for a
                // chrome-free viewport (or back) with no visible text change,
                // so announce the transition politely (WCAG 2.2 SC 4.1.3).
                // The initial composition is not a transition and stays silent.
                val pipEnteredAnnouncement = stringResource(R.string.pip_announcement_entered)
                val pipExitedAnnouncement = stringResource(R.string.pip_announcement_exited)
                var pipAnnouncement by remember { mutableStateOf("") }
                var pipWasInPip by remember { mutableStateOf<Boolean?>(null) }
                LaunchedEffect(isInPip) {
                    val previous = pipWasInPip
                    pipWasInPip = isInPip
                    if (previous != null && previous != isInPip) {
                        pipAnnouncement =
                            if (isInPip) pipEnteredAnnouncement else pipExitedAnnouncement
                    }
                }
                if (pipAnnouncement.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .size(1.dp)
                            .linkpointPoliteStatus(pipAnnouncement)
                            .testTag("pip_mode_live_region"),
                    )
                }
                when {
                    worldSession != null -> NonShellSoftKeyBarHost(isInPip = isInPip) {
                        PlanetScreen(host, worldSession!!, isInPip = isInPip)
                    }

                    state == ConnectionState.DISCONNECTED -> {
                        LaunchedEffect(Unit) {
                            androidx.compose.runtime.withFrameNanos { }
                            onInitialContentReady()
                        }
                        val loginDesktopFloatersEnabled by host.desktopFloatersEnabled.collectAsStateWithLifecycle()
                        val loginWindowWidthDp = with(LocalDensity.current) {
                            LocalWindowInfo.current.containerSize.width.toDp()
                        }
                        val loginSplitMode = resolveSplitCockpitMode(
                            availWidthDp = loginWindowWidthDp.value,
                            posture = windowPosture,
                            desktopFloatersEnabled = loginDesktopFloatersEnabled,
                        )
                        val currentLoginHostState = rememberUpdatedState(host)
                        val loginBody = remember(host) {
                            movableContentOf {
                                LoginScreen(currentLoginHostState.value)
                            }
                        }
                        NonShellSoftKeyBarHost(isInPip = isInPip) {
                            LiquidGlassBackdropBlurHost(modifier = Modifier.fillMaxSize()) {
                                if (loginSplitMode == SplitCockpitMode.DESKTOP_FLOATERS) {
                                    DesktopOverlayModalContainer(
                                        paneTitle = stringResource(R.string.desktop_overlay_login_pane_title),
                                    ) {
                                        loginBody()
                                    }
                                } else {
                                    loginBody()
                                }
                            }
                        }
                    }

                    state == ConnectionState.CONNECTING || state == ConnectionState.LOGGING_OUT ->
                        NonShellSoftKeyBarHost(isInPip = isInPip) {
                            LiquidGlassBackdropBlurHost(modifier = Modifier.fillMaxSize()) {
                                ConnectingScreen(host, state)
                            }
                        }

                    else -> Main(host, state, isInPip, onFirstViewportFrameReady = onInitialContentReady)
                }
                if (worldSession == null && state != ConnectionState.DISCONNECTED && !isInPip) {
                    CrashDetectedDialog(host)
                }
                val mcpPending by host.mcpPendingApprovals.collectAsStateWithLifecycle()
                val activeTab by host.activeAppTab.collectAsStateWithLifecycle()
                val activeMore by host.activeMoreSubscreen.collectAsStateWithLifecycle()
                val activeStartupOverlay by host.activeStartupOverlay.collectAsStateWithLifecycle()
                val inOwnMcpCard =
                    (state == ConnectionState.DISCONNECTED && activeStartupOverlay == "MCP_AGENT") ||
                        (state != ConnectionState.DISCONNECTED && activeTab == "WORLD") ||
                        (state != ConnectionState.DISCONNECTED && activeTab == "MORE" && activeMore == "MCP_AGENT")
                if (worldSession == null && mcpPending.isNotEmpty() && !inOwnMcpCard && !isInPip) {
                    HingeSafeOverlayFrame(
                        verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                        paneContentAlignment = Alignment.TopCenter,
                        modifier = Modifier.fillMaxSize(),
                        paneTestTag = "mcp_approval_overlay_pane",
                    ) {
                        Box(
                            modifier = Modifier
                                .safeAreaChromePadding()
                                .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.cardPadding),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            McpApprovalOverlayCard(
                                pending = mcpPending.first(),
                                queueCount = mcpPending.size,
                                onDecision = { id, choice -> host.resolveMcpApproval(id, choice) },
                                onKillSwitch = { host.triggerMcpKillSwitch("Global App Overlay") },
                                onExtend = { id -> host.extendMcpApproval(id) },
                                modifier = Modifier.widthIn(max = 460.dp),
                            )
                        }
                    }
                }
                if (worldSession == null && state == ConnectionState.CONNECTED && !isInPip) {
                    val pendingOutbox by host.pendingOutboxItems.collectAsStateWithLifecycle()
                    val bannerVisible by host.outboxReviewBannerVisible.collectAsStateWithLifecycle()
                    val sheetOpen by host.outboxReviewSheetOpen.collectAsStateWithLifecycle()
                    val outboxSyncing by host.outboxSyncing.collectAsStateWithLifecycle()
                    val outboxSyncNotice by host.outboxSyncNotice.collectAsStateWithLifecycle()
                    if (bannerVisible && pendingOutbox.isNotEmpty() && !sheetOpen) {
                        HingeSafeOverlayFrame(
                            verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                            paneContentAlignment = Alignment.TopCenter,
                            modifier = Modifier.fillMaxSize(),
                            paneTestTag = "offline_outbox_banner_overlay_pane",
                        ) {
                            Box(
                                modifier = Modifier
                                    .safeAreaChromePadding()
                                    .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.cardPadding),
                                contentAlignment = Alignment.TopCenter,
                            ) {
                                OfflineOutboxReadyBanner(
                                    pendingCount = pendingOutbox.size,
                                    onReview = { host.openOutboxReviewSheet() },
                                    onDismiss = { host.dismissOutboxReviewBanner() },
                                )
                            }
                        }
                    }
                    if (sheetOpen && pendingOutbox.isNotEmpty()) {
                        OfflineOutboxReviewSheet(
                            host = host,
                            items = pendingOutbox,
                            syncing = outboxSyncing,
                            syncNotice = outboxSyncNotice,
                            onDismiss = { host.dismissOutboxReviewSheet() },
                        )
                    }
                }
                if (worldSession == null && !isInPip) {
                    UpdateGate(host)
                }
            }
        }
    }
}

/**
 * Root-level [SoftKeyBar] host for non-shell screens ([PlanetScreen], [LoginScreen],
 * [ConnectingScreen]) so keypad/flip-phone users see contextual soft-key cues when keypad mode
 * is active, the software IME is hidden, and Picture-in-Picture is inactive.
 */
@Composable
internal fun NonShellSoftKeyBarHost(
    isInPip: Boolean = false,
    content: @Composable () -> Unit,
) {
    val keypadActive = LocalKeypadMode.current.isKeypadActive
    val imeVisible = rememberImeVisible()
    val showSoftKeyBar = keypadActive && !imeVisible && !isInPip
    // Keep a single stable Column -> Box composition tree around content() so toggling
    // SoftKeyBar visibility (e.g. when the software IME opens on D-pad/emulator devices)
    // never detaches FocusTargetNode or TextInputSession.
    Column(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            content()
        }
        if (showSoftKeyBar) {
            SoftKeyBar()
        }
    }
}

/**
 * Full-screen loading state shown while the session is connecting or
 * logging out: the canonical Linkpoint logo (animated, live-themed) with
 * the connection status — the in-app counterpart of the platform splash.
 */
@Composable
internal fun ConnectingScreen(
    host: ViewerHost,
    state: ConnectionState,
) {
    val region by host.session.region.collectAsStateWithLifecycle()
    val selectSoftKeyLabel = stringResource(R.string.shell_soft_key_select)
    val cancelSoftKeyLabel = stringResource(R.string.shell_login_cancel)
    RegisterSoftKeys(
        left = null,
        center = SoftKeyAction(
            label = selectSoftKeyLabel,
            legendOnly = true,
        ),
        right = SoftKeyAction(
            label = cancelSoftKeyLabel,
            onInvoke = { host.cancelLogin() },
        ),
    )
    Column(
        Modifier
            .fillMaxSize()
            .safeAreaChromePadding()
            .padding(LocalLinkpointDensity.current.sectionSpacing * 2),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        LinkpointLogo(
            modifier = Modifier.cappedFractionalWidth(fraction = 0.62f, maxWidth = 260.dp),
            variant = LinkpointLogoVariant.Full,
            bounded = false,
        )
        Spacer(Modifier.height(LocalLinkpointDensity.current.sectionSpacing))
        LinkpointLoadingState(
            layout = LinkpointLoadingLayout.Inline,
            label =
            stringResource(
                if (state == ConnectionState.LOGGING_OUT) {
                    R.string.shell_root_logging_out
                } else {
                    R.string.shell_root_connecting
                },
            ),
            labelStyle = MaterialTheme.typography.titleMedium,
            labelColor = MaterialTheme.colorScheme.onBackground,
            contentPadding = PaddingValues(),
            modifier = Modifier.testTag("connecting_status_loader"),
        )
        val detail = region?.name ?: host.session.selfName
        if (!detail.isNullOrBlank()) {
            Text(
                detail,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(LocalLinkpointDensity.current.sectionSpacing))
        ThemedButton(
            onClick = { host.cancelLogin() },
            modifier =
            Modifier
                .defaultMinSize(minWidth = 140.dp, minHeight = 48.dp)
                .testTag("connecting_cancel_button"),
            variant = ThemedButtonVariant.OUTLINED,
        ) {
            Text(stringResource(R.string.shell_login_cancel))
        }
    }
}

internal const val DEFAULT_SIDE_PANE_VISIBLE: Boolean = false

@Composable
internal fun Main(
    host: ViewerHost,
    state: ConnectionState,
    isInPictureInPictureMode: Boolean = false,
    onFirstViewportFrameReady: () -> Unit = {},
    worldViewportOverride: (@Composable (Boolean, Boolean, () -> Unit, () -> Unit) -> Unit)? = null,
    onViewportFocusReturnNonceChanged: ((Int) -> Unit)? = null,
) {
    val session = host.session
    val layout = LocalLinkpointLayout.current
    val windowClass = currentLinkpointWindowClass()
    val desktopFloatersEnabledState = host.desktopFloatersEnabled.collectAsStateWithLifecycle()
    val desktopFloatersEnabled by desktopFloatersEnabledState
    val keypadActive = LocalKeypadMode.current.isKeypadActive
    val initialSplitMode =
        resolveSplitCockpitMode(
            windowClass = windowClass,
            desktopFloatersEnabled = desktopFloatersEnabled,
        )
    val initialSplitEligible = initialSplitMode.isDockedSplitCockpit
    val initialDesktopTaskbarActive = !keypadActive &&
        windowClass.useWideRail &&
        initialSplitMode == SplitCockpitMode.DESKTOP_FLOATERS
    val destinationState = rememberSaveable { mutableStateOf(resolveInitialDestination(initialSplitMode)) }
    var destination by destinationState
    val returnDestinationState = rememberSaveable { mutableStateOf<NavDestination?>(null) }
    var returnDestination by returnDestinationState
    val zenModeState = rememberSaveable { mutableStateOf(host.layoutState.value.zen) }
    var zenMode by zenModeState
    val showAppearanceSheetState = rememberSaveable { mutableStateOf(false) }
    var showAppearanceSheet by showAppearanceSheetState
    val showBalanceDialogState = rememberSaveable { mutableStateOf(false) }
    var showBalanceDialog by showBalanceDialogState
    val splitPaneTabState = rememberSaveable { mutableStateOf(SplitCockpitPane.CHAT) }
    var splitPaneTab by splitPaneTabState
    val splitCockpitEnabledState = rememberSaveable { mutableStateOf(true) }
    var splitCockpitEnabled by splitCockpitEnabledState
    val splitCockpitAvailableState = remember { mutableStateOf(initialSplitEligible) }
    var splitCockpitAvailable by splitCockpitAvailableState
    val desktopFloatersModeActiveState = remember {
        mutableStateOf(initialSplitMode == SplitCockpitMode.DESKTOP_FLOATERS)
    }
    var desktopFloatersModeActive by desktopFloatersModeActiveState
    val desktopFloaterFocusedState = remember { mutableStateOf(false) }
    val desktopFloaterFocused by desktopFloaterFocusedState
    val desktopModalOverlayOpenState = remember { mutableStateOf(false) }
    val desktopModalOverlayOpen by desktopModalOverlayOpenState
    val desktopTaskbarActiveState = remember { mutableStateOf(initialDesktopTaskbarActive) }
    val desktopTaskbarActive by desktopTaskbarActiveState
    val desktopShellActiveState = remember { mutableStateOf(initialDesktopTaskbarActive) }
    val desktopShellActive by desktopShellActiveState
    var desktopMenuBarActivationNonce by remember { mutableIntStateOf(0) }
    val desktopFloaterFocusRequestNonceState = remember { mutableIntStateOf(0) }
    val splitCockpitFocusNonceState = remember { mutableIntStateOf(0) }
    var splitCockpitFocusNonce by splitCockpitFocusNonceState
    var viewportFocusReturnNonce by remember { mutableIntStateOf(0) }
    val rootFocusManager = LocalFocusManager.current
    val returnFocusToViewport: () -> Unit = {
        rootFocusManager.clearFocus(force = true)
        viewportFocusReturnNonce++
        onViewportFocusReturnNonceChanged?.invoke(viewportFocusReturnNonce)
    }
    val persistentSidePaneModeState = rememberSaveable { mutableStateOf(PersistentSidePaneMode.MAP) }
    var persistentSidePaneMode by persistentSidePaneModeState
    val explicitSidePaneModeDestinationState = rememberSaveable { mutableStateOf<NavDestination?>(null) }
    var explicitSidePaneModeDestination by explicitSidePaneModeDestinationState
    val sidePaneVisibleState = rememberSaveable { mutableStateOf(DEFAULT_SIDE_PANE_VISIBLE) }
    val sidePaneVisible by sidePaneVisibleState
    val splitSelectionState = remember { NonWorldSplitSelectionState() }
    val activeAccountScope = host.activeAccountKey()
    LaunchedEffect(activeAccountScope, state) {
        if (state == ConnectionState.DISCONNECTED) {
            splitSelectionState.clearAll()
        }
    }
    LaunchedEffect(activeAccountScope) {
        splitSelectionState.clearAll()
    }

    SyncPersistedZenMode(host = host, zenMode = zenMode, onZenModeSync = { zenMode = it })
    val region by session.region.collectAsStateWithLifecycle()
    val balance by session.balance.collectAsStateWithLifecycle()
    val inventoryShareTarget by host.inventoryShareTarget.collectAsStateWithLifecycle()
    val abuseReportTarget by host.abuseReportTarget.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    val desktopMoreModalOpenState = rememberSaveable { mutableStateOf(false) }
    var desktopMoreModalOpen by desktopMoreModalOpenState
    val currentDesktopFloatersMode by rememberUpdatedState(desktopFloatersModeActive)
    val isDesktopFloatersMode: () -> Boolean = { currentDesktopFloatersMode }

    val dismissDesktopMoreModal: () -> Unit = {
        desktopMoreModalOpen = false
        host.pendingMoreNavigation.value?.let { host.consumeMoreNavigation(it.first) }
        host.reportMoreSubscreen(null)
    }

    val openDesktopMoreModal: (String?) -> Unit = { moreScreen ->
        destination = NavDestination.WORLD
        desktopMoreModalOpen = true
        if (moreScreen.isNullOrBlank()) {
            val _ = host.requestAppNavigation(clearMoreScreen = true)
        } else {
            val _ = host.requestAppNavigation(moreScreen = moreScreen)
        }
    }

    val openDesktopFloater: (String) -> Unit = { floaterId ->
        if (desktopMoreModalOpen) {
            dismissDesktopMoreModal()
        }
        openDesktopFloaterInWorkspace(
            floaterId = floaterId,
            host = host,
            onPinWorldDestination = { destination = NavDestination.WORLD },
        )
    }

    val applyProgrammaticNavigation: (NavDestination, Pair<Long, String?>?) -> Unit =
        { target, pendingMore ->
            dispatchProgrammaticNavigation(
                target = target,
                desktopFloatersModeActive = currentDesktopFloatersMode,
                pendingMoreNavigation = pendingMore,
                onConsumeMoreNavigation = host::consumeMoreNavigation,
                onOpenDesktopFloater = openDesktopFloater,
                onOpenDesktopMoreModal = openDesktopMoreModal,
                onNavigateDestination = { destination = it },
            )
        }

    val openSettingsDestination: (String?, Boolean) -> Unit =
        { targetKey, preserveReturnDestinationFromWorld ->
            dispatchSettingsNavigation(
                desktopFloatersModeActive = currentDesktopFloatersMode,
                currentDestination = destination,
                targetKey = targetKey,
                preserveReturnDestinationFromWorld = preserveReturnDestinationFromWorld,
                onSetSettingsTargetKey = { host.openSettingsTargetKey.value = it },
                onSetReturnDestination = { returnDestination = it },
                onRequestMoreSettings = { host.openSettingsRequested.value = true },
                onOpenDesktopFloater = openDesktopFloater,
                onNavigateDestination = { destination = it },
            )
        }

    val applyDeepLinkNavigation: (DeepLinkNavResult) -> Unit = { nav ->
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
    val imTarget by host.imTarget.collectAsStateWithLifecycle()
    DeepLinkNavigationEffect(
        target = imTarget,
        currentDestination = destination,
        splitCockpitAvailable = splitCockpitAvailable,
        desktopFloatersModeActive = desktopFloatersModeActive,
        onNavigate = applyDeepLinkNavigation,
    )
    val groupTarget by host.groupTarget.collectAsStateWithLifecycle()
    DeepLinkNavigationEffect(
        target = groupTarget,
        currentDestination = destination,
        splitCockpitAvailable = splitCockpitAvailable,
        desktopFloatersModeActive = desktopFloatersModeActive,
        onNavigate = applyDeepLinkNavigation,
    )
    val conferenceTarget by host.conferenceTarget.collectAsStateWithLifecycle()
    DeepLinkNavigationEffect(
        target = conferenceTarget,
        currentDestination = destination,
        splitCockpitAvailable = splitCockpitAvailable,
        desktopFloatersModeActive = desktopFloatersModeActive,
        onNavigate = applyDeepLinkNavigation,
    )
    val chatTabTarget by host.chatTabTarget.collectAsStateWithLifecycle()
    LaunchedEffect(chatTabTarget) {
        if (chatTabTarget != null) {
            if (desktopFloatersModeActive) {
                zenMode = false
            }
            applyProgrammaticNavigation(NavDestination.CHAT, null)
        }
    }
    val debugTab by host.debugTab.collectAsStateWithLifecycle()
    LaunchedEffect(debugTab) {
        debugTab?.let { name ->
            NavDestination.fromRouteName(name)?.let { target ->
                if (target == NavDestination.RADAR) {
                    host.peopleHubTab.value = PeopleHubTab.NEARBY
                }
                destination = target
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
            if (!desktopFloatersModeActive &&
                target == NavDestination.MORE &&
                destination != NavDestination.MORE &&
                host.pendingTabReturnPreserve.value == req.first
            ) {
                returnDestination = destination
            }
            if (target != NavDestination.MORE) {
                host.pendingMoreNavigation.value
                    ?.takeIf { it.second == null }
                    ?.let { host.consumeMoreNavigation(it.first) }
            }
            applyProgrammaticNavigation(
                target,
                if (target == NavDestination.MORE) host.pendingMoreNavigation.value else null,
            )
        }
        host.consumeTabNavigation(req.first)
    }
    val mcpZenReq by host.pendingZenModeRequest.collectAsStateWithLifecycle()
    LaunchedEffect(mcpZenReq) {
        val req = mcpZenReq ?: return@LaunchedEffect
        if (req.second && destination != NavDestination.WORLD) {
            destination = NavDestination.WORLD
        }
        zenMode = req.second
        host.consumeZenModeRequest(req.first)
    }
    val hud2dEditReq by host.pendingHud2dEditLayoutRequest.collectAsStateWithLifecycle()
    LaunchedEffect(hud2dEditReq) {
        hud2dEditReq ?: return@LaunchedEffect
        zenMode = false
        destination = NavDestination.WORLD
    }
    LaunchedEffect(destination) {
        if (destination != NavDestination.MORE && returnDestination != null) returnDestination = null
        val reportedTab = if (destination == NavDestination.RADAR) "RADAR" else destination.toTelemetryTabName()
        host.reportAppTab(reportedTab)
        if (destination != NavDestination.MORE) {
            host.reportMoreSubscreen(destination.toCompatMoreSubscreen())
        }
    }

    RootSessionNoticeEffect(
        session = session,
        snack = snack,
        host = host,
    )

    val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
    val hideLocation = LocalDisplayPrivacyPolicy.current.hideLocation
    val regionTitle =
        if (hideLocation) {
            stringResource(R.string.shell_root_location_hidden)
        } else {
            region?.name ?: when (state) {
                ConnectionState.CONNECTED -> "—"
                ConnectionState.RECONNECTING -> stringResource(R.string.shell_root_reconnecting)
                else -> stringResource(R.string.shell_root_connecting)
            }
        }
    val formattedTitle = if (layout.uppercaseHeaders) regionTitle.uppercase() else regionTitle
    val residentSubtitle = session.selfName.orEmpty()
    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val maskedBalanceLabel = stringResource(R.string.privacy_shield_masked_balance)
    val balanceText =
        remember(balance, privacyShield.isActive, maskedBalanceLabel, activeLocaleTags) {
            privacyShield.formatBalance(balance, maskedBalanceLabel)
        }

    val keepWorldInBackgroundState = host.keepWorldSceneInBackground.collectAsStateWithLifecycle()
    val pocketModeEnabledState = host.pocketModeEnabled.collectAsStateWithLifecycle()
    val pocketModeEnabled by pocketModeEnabledState
    var previousDesktopFloatersModeActive by remember { mutableStateOf(desktopFloatersModeActive) }
    LaunchedEffect(desktopFloatersModeActive, pocketModeEnabled) {
        val enteredDesktopFloaters = !previousDesktopFloatersModeActive && desktopFloatersModeActive
        previousDesktopFloatersModeActive = desktopFloatersModeActive
        if (enteredDesktopFloaters && !pocketModeEnabled && destination != NavDestination.WORLD) {
            destination = NavDestination.WORLD
        }
    }
    val appInForegroundState = host.appInForeground.collectAsStateWithLifecycle()
    val backgroundWorldTeardownActiveState = host.backgroundWorldTeardownActive.collectAsStateWithLifecycle()
    val releaseParkedWorldSignal by host.releaseParkedWorldSignal.collectAsStateWithLifecycle()
    val worldVisitedState = rememberSaveable { mutableStateOf(destination == NavDestination.WORLD) }
    var worldVisited by worldVisitedState
    val desktopCameraHudVisible by host.desktopCameraHudVisible.collectAsStateWithLifecycle()
    var lastHandledReleaseSignal by remember { mutableLongStateOf(releaseParkedWorldSignal) }
    LaunchedEffect(destination) {
        val isWorld = destination == NavDestination.WORLD
        if (isWorld) worldVisited = true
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
            if (destination != NavDestination.WORLD) {
                worldVisited = false
            }
        }
    }
    RootPendingNavigationEffects(
        host = host,
        onNavigate = { target -> applyProgrammaticNavigation(target, null) },
    )

    val performUiAudio = rememberUiAudioPerformer()
    val currentPerformUiAudio by rememberUpdatedState(performUiAudio)

    // movableContentOf moves the live WorldScreen (and its active 3D WorldRenderEngine) seamlessly
    // across all 12 destination swaps, split-cockpit toggles, layout packs, and rotations!
    // Render backend swaps (Filament <-> OpenGL ES) happen in-place inside WorldScreen so camera
    // pose, flight state, HUD layout, and open tools survive backend switches.
    val camHudBridge = remember(host) { DesktopCameraHudOverlayBridge() }
    val dockedToolBridge = remember(host) { DesktopDockedToolOverlayBridge() }
    val hud2dEditLayoutModeState = remember(host) { mutableStateOf(false) }
    var hud2dEditLayoutMode by hud2dEditLayoutModeState
    val worldViewport =
        remember(host, worldViewportOverride) {
            movableContentOf { isWorldVisible: Boolean, isZen: Boolean, toggleZen: () -> Unit, focusChat: () -> Unit ->
                if (worldViewportOverride != null) {
                    worldViewportOverride(isWorldVisible, isZen, toggleZen, focusChat)
                } else {
                    val isSplitCockpitDocked = isWorldVisible && !isZen && splitCockpitAvailable && splitCockpitEnabled
                    val isDesktopFloatersActive = isWorldVisible && !isZen && desktopFloatersModeActive
                    WorldScreen(
                        host = host,
                        isActive = isWorldVisible,
                        zenMode = isZen,
                        onToggleZen = toggleZen,
                        onFocusChat = focusChat,
                        onOpenGraphicsSettings = {
                            openSettingsDestination(null, true)
                        },
                        onOpenHudLayoutSettings = {
                            openSettingsDestination(SETTINGS_HUD_OVERLAY_LAYOUT_PANEL_KEY, true)
                        },
                        onOpenMoreDestination = { moreScreen ->
                            if (currentDesktopFloatersMode) {
                                val floaterId = resolveDesktopFloaterPanelIdForMoreScreen(moreScreen)
                                if (floaterId != null) {
                                    openDesktopFloater(floaterId)
                                } else {
                                    openDesktopMoreModal(moreScreen)
                                }
                            } else {
                                returnDestination = NavDestination.WORLD
                                host.requestAppNavigation(moreScreen = moreScreen)
                                destination = NavDestination.MORE
                            }
                        },
                        onOpenWorldMap = {
                            if (currentDesktopFloatersMode) {
                                openDesktopFloater("map")
                            } else {
                                returnDestination = NavDestination.WORLD
                                destination = NavDestination.MAP
                            }
                        },
                        isSplitCockpitDocked = isSplitCockpitDocked,
                        isDesktopFloatersActive = isDesktopFloatersActive,
                        desktopFloaterFocused = desktopFloaterFocused && isDesktopFloatersActive,
                        desktopModalOverlayOpen = desktopModalOverlayOpen && isDesktopFloatersActive,
                        onOpenDockedPane = { pane ->
                            val sound = resolveOpenDockedPaneSound(
                                wasZenMode = zenMode,
                                wasSplitCockpitEnabled = splitCockpitEnabled,
                                currentPane = splitPaneTab,
                                targetPane = pane,
                            )
                            zenMode = false
                            splitCockpitEnabled = true
                            splitPaneTab = pane
                            splitCockpitFocusNonce++
                            currentPerformUiAudio(sound)
                        },
                        onOpenDesktopFloater = openDesktopFloater,
                        onToggleDesktopFloater = { floaterId ->
                            if (desktopMoreModalOpen) {
                                dismissDesktopMoreModal()
                            }
                            toggleDesktopFloaterInWorkspace(
                                floaterId = floaterId,
                                host = host,
                                isDesktopFloatersMode = currentDesktopFloatersMode,
                                onPinWorldDestination = { destination = NavDestination.WORLD },
                                onSelectDestination = { destination = it },
                            )
                        },
                        viewportFocusReturnNonce = viewportFocusReturnNonce,
                        onFirstViewportFrameReady = onFirstViewportFrameReady,
                        desktopCameraHudVisible = desktopCameraHudVisible,
                        hasDesktopTaskbar = !isZen && desktopTaskbarActive,
                        onToggleDesktopCameraHud = host::toggleDesktopCameraHudVisible,
                        onDismissDesktopCameraHud = { host.setDesktopCameraHudVisible(false) },
                        desktopCameraHudOverlayBridge = camHudBridge,
                        desktopDockedToolOverlayBridge = dockedToolBridge,
                        onHud2dEditLayoutModeChanged = { active ->
                            hud2dEditLayoutMode = active
                        },
                    )
                }
            }
        }

    val performHaptic = rememberHapticPerformer()
    val currentPerformHaptic by rememberUpdatedState(performHaptic)
    val handleSelectDestination: (NavDestination) -> Unit = { tapped ->
        val activeSplitMode = resolveSplitCockpitMode(
            windowClass = windowClass,
            desktopFloatersEnabled = desktopFloatersEnabled,
        )
        if (!zenMode && activeSplitMode == SplitCockpitMode.DESKTOP_FLOATERS) {
            handleDesktopFloatersDestinationSelection(
                tapped = tapped,
                currentDestination = destination,
                isMoreModalOpen = desktopMoreModalOpen,
                performUiAudio = currentPerformUiAudio,
                performHaptic = currentPerformHaptic,
                onPinWorldDestination = { destination = NavDestination.WORLD },
                onOpenFloater = openDesktopFloater,
                onOpenMoreHubModal = { openDesktopMoreModal(null) },
                onDismissMoreModal = dismissDesktopMoreModal,
            )
        } else {
            val splitCockpitOpen = destination == NavDestination.WORLD && !pocketModeEnabled && !zenMode && splitCockpitAvailable && splitCockpitEnabled
            val resolved = selectShellDestinationWithAudio(
                tapped = tapped,
                currentDestination = destination,
                currentSplitPane = splitPaneTab,
                isSplitCockpitOpen = splitCockpitOpen,
                performUiAudio = currentPerformUiAudio,
                performHaptic = currentPerformHaptic,
            )
            destination = resolved.destination
            splitPaneTab = resolved.splitPaneTab
        }
    }

    val activePostRailSplitStateHolder = remember {
        mutableStateOf(
            resolveRootPostRailSplitState(
                windowClass = windowClass,
                containerWidthDp = windowClass.widthDp,
                desktopFloatersEnabled = desktopFloatersEnabled,
            ),
        )
    }
    var activePostRailSplitState by activePostRailSplitStateHolder
    SideEffect {
        if (zenMode && destination == NavDestination.WORLD) {
            val zenSplitState = resolveRootPostRailSplitState(
                windowClass = windowClass,
                containerWidthDp = windowClass.widthDp,
                desktopFloatersEnabled = desktopFloatersEnabled,
            )
            if (activePostRailSplitState != zenSplitState) {
                activePostRailSplitState = zenSplitState
            }
        }
    }
    val teleportSession by session.teleportSession.collectAsStateWithLifecycle()
    val shellActiveMore by host.activeMoreSubscreen.collectAsStateWithLifecycle()
    val shellActiveMoreState = rememberUpdatedState(shellActiveMore)
    val hasOpenModal = showAppearanceSheet ||
        showBalanceDialog ||
        inventoryShareTarget != null ||
        abuseReportTarget != null ||
        teleportSession != null ||
        (desktopMoreModalOpen && desktopFloatersModeActive)
    val hasOpenModalState = rememberUpdatedState(hasOpenModal)
    val shortcutTextInputFocused by host.worldInput.textInputFocusedState.collectAsStateWithLifecycle()
    val hasOpenWorldOverlay by host.worldInput.overlayOpenState.collectAsStateWithLifecycle()

    val isPersistentRadarMapPaneVisible: (NavDestination, RootPostRailSplitState) -> Boolean =
        { targetDestination, postRailSplitState ->
            val effectiveDestination = resolveEffectiveSplitDestination(
                destination = targetDestination,
                activeMoreSubscreen = shellActiveMore,
            )
            !effectiveDestination.isDetailSplitDestination() &&
                allowedSidePaneModesFor(effectiveDestination).size > 1 &&
                isSwitchableSecondaryPaneVisible(
                    destination = effectiveDestination,
                    windowClass = postRailSplitState.windowClass,
                    containerWidthDp = postRailSplitState.containerWidthDp,
                    sidePaneVisible = sidePaneVisible,
                )
        }

    val cyclePersistentSidePane: (NavDestination, Boolean) -> Unit = { targetDestination, reverse ->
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

    val cycleWindowOrPane: (Boolean) -> Unit = { reverse ->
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

    val toggleDesktopFloater: (String) -> Unit = { floaterId ->
        toggleDesktopFloaterInWorkspace(
            floaterId = floaterId,
            host = host,
            isDesktopFloatersMode = isDesktopFloatersMode(),
            onPinWorldDestination = { destination = NavDestination.WORLD },
            onSelectDestination = handleSelectDestination,
        )
    }

    val clickDesktopFloaterPill: (String) -> Unit = { floaterId ->
        clickDesktopFloaterPillInWorkspace(
            floaterId = floaterId,
            host = host,
            isDesktopFloatersMode = isDesktopFloatersMode(),
            onPinWorldDestination = { destination = NavDestination.WORLD },
            onSelectDestination = handleSelectDestination,
        )
    }

    val isDesktopMenuBarActive: () -> Boolean = {
        !((isInPictureInPictureMode || zenMode) && destination == NavDestination.WORLD) && desktopShellActive
    }

    val dispatchDesktopMenuAction: (DesktopMenuAction) -> Unit = { action ->
        executeDesktopMenuAction(
            action = action,
            host = host,
            session = session,
            onOpenAppearance = { showAppearanceSheet = true },
            onSelectDestination = handleSelectDestination,
            onToggleFloater = toggleDesktopFloater,
            onCycleWindowOrPane = cycleWindowOrPane,
            isDesktopFloatersMode = isDesktopFloatersMode(),
            onOpenFloater = openDesktopFloater,
            onOpenMoreModal = openDesktopMoreModal,
            onFocusMenuBar = { desktopMenuBarActivationNonce++ },
        )
    }

    val handleShellPreviewKeyEvent: (KeyEvent) -> Boolean = { keyEvent ->
        val persistentRadarMapVisible = isPersistentRadarMapPaneVisible(destination, activePostRailSplitState)
        dispatchRootPreviewKeyEvent(
            key = keyEvent.key,
            type = keyEvent.type,
            isCtrlPressed = keyEvent.isCtrlPressed,
            isShiftPressed = keyEvent.isShiftPressed,
            isAltPressed = keyEvent.isAltPressed,
            textInputFocused = host.worldInput.textInputFocused,
            hasOpenModal = hasOpenModalState.value,
            hasOpenWorldOverlay = host.worldInput.overlayOpen,
            isPersistentRadarMapVisible = persistentRadarMapVisible,
            floaters = buildDesktopFloatersFromLayout(host.layoutState.value),
            isDesktopFloatersMode = isDesktopFloatersMode(),
            isDesktopModeEnabled = isDesktopMenuBarActive(),
            repeatCount = keyEvent.nativeKeyEvent.repeatCount,
            performUiAudio = currentPerformUiAudio,
            onCyclePersistentPane = { cyclePersistentSidePane(destination, false) },
            onDispatchDesktopMenuAction = dispatchDesktopMenuAction,
        )
    }

    val handleShellBubbleKeyEvent: (KeyEvent) -> Boolean = { keyEvent ->
        dispatchRootBubbleKeyEvent(
            keyEvent = keyEvent,
            textInputFocused = host.worldInput.textInputFocused,
            hasOpenShellModal = hasOpenModalState.value,
            hasOpenWorldOverlay = host.worldInput.overlayOpen,
            isDesktopModeEnabled = isDesktopMenuBarActive(),
            performUiAudio = currentPerformUiAudio,
            onActivateMenuBar = { desktopMenuBarActivationNonce++ },
        )
    }

    val navLayout = rememberRootNavigationLayoutProjection(host)
    val destinationBadges = rememberShellDestinationBadges(session = session)
    val currentNavLayoutState = rememberUpdatedState(navLayout)
    val currentDestinationBadgesState = rememberUpdatedState(destinationBadges)
    val currentHandleSelectDestinationState = rememberUpdatedState(handleSelectDestination)
    val activeContent = rememberRootActiveContent(
        host = host,
        snack = snack,
        splitSelectionState = splitSelectionState,
        camHudBridge = camHudBridge,
        dockedToolBridge = dockedToolBridge,
        desktopFloatersEnabledState = desktopFloatersEnabledState,
        keepWorldInBackgroundState = keepWorldInBackgroundState,
        pocketModeEnabledState = pocketModeEnabledState,
        appInForegroundState = appInForegroundState,
        backgroundWorldTeardownActiveState = backgroundWorldTeardownActiveState,
        destinationState = destinationState,
        returnDestinationState = returnDestinationState,
        splitPaneTabState = splitPaneTabState,
        splitCockpitEnabledState = splitCockpitEnabledState,
        splitCockpitAvailableState = splitCockpitAvailableState,
        desktopFloatersModeActiveState = desktopFloatersModeActiveState,
        desktopFloaterFocusedState = desktopFloaterFocusedState,
        desktopModalOverlayOpenState = desktopModalOverlayOpenState,
        desktopFloaterFocusRequestNonceState = desktopFloaterFocusRequestNonceState,
        splitCockpitFocusNonceState = splitCockpitFocusNonceState,
        persistentSidePaneModeState = persistentSidePaneModeState,
        explicitSidePaneModeDestinationState = explicitSidePaneModeDestinationState,
        sidePaneVisibleState = sidePaneVisibleState,
        desktopMoreModalOpenState = desktopMoreModalOpenState,
        worldVisitedState = worldVisitedState,
        hud2dEditLayoutModeState = hud2dEditLayoutModeState,
        activePostRailSplitStateHolder = activePostRailSplitStateHolder,
        shellActiveMoreState = shellActiveMoreState,
        hasOpenModalState = hasOpenModalState,
        currentNavLayoutState = currentNavLayoutState,
        currentDestinationBadgesState = currentDestinationBadgesState,
        currentHandleSelectDestinationState = currentHandleSelectDestinationState,
        worldViewport = worldViewport,
        returnFocusToViewport = returnFocusToViewport,
        dismissDesktopMoreModal = dismissDesktopMoreModal,
        applyProgrammaticNavigation = applyProgrammaticNavigation,
        openSettingsDestination = openSettingsDestination,
    )

    RootMainShellHost(
        host = host,
        state = state,
        isInPictureInPictureMode = isInPictureInPictureMode,
        desktopFloatersEnabled = desktopFloatersEnabled,
        destinationState = destinationState,
        zenModeState = zenModeState,
        showAppearanceSheetState = showAppearanceSheetState,
        showBalanceDialogState = showBalanceDialogState,
        splitPaneTab = splitPaneTab,
        splitCockpitEnabled = splitCockpitEnabled,
        splitCockpitAvailable = splitCockpitAvailable,
        desktopTaskbarActiveState = desktopTaskbarActiveState,
        desktopShellActiveState = desktopShellActiveState,
        desktopMenuBarActivationNonce = desktopMenuBarActivationNonce,
        desktopFloaterFocusRequestNonceState = desktopFloaterFocusRequestNonceState,
        returnFocusToViewport = returnFocusToViewport,
        inventoryShareTarget = inventoryShareTarget,
        abuseReportTarget = abuseReportTarget,
        snack = snack,
        openSettingsDestination = openSettingsDestination,
        privacyShield = privacyShield,
        hideLocation = hideLocation,
        formattedTitle = formattedTitle,
        residentSubtitle = residentSubtitle,
        balanceText = balanceText,
        pocketModeEnabled = pocketModeEnabled,
        desktopCameraHudVisible = desktopCameraHudVisible,
        worldViewport = worldViewport,
        activeContent = activeContent,
        handleSelectDestination = handleSelectDestination,
        activePostRailSplitState = activePostRailSplitState,
        hasOpenModal = hasOpenModal,
        hasOpenModalState = hasOpenModalState,
        shortcutTextInputFocused = shortcutTextInputFocused,
        hasOpenWorldOverlay = hasOpenWorldOverlay,
        toggleDesktopFloater = toggleDesktopFloater,
        clickDesktopFloaterPill = clickDesktopFloaterPill,
        dispatchDesktopMenuAction = dispatchDesktopMenuAction,
        handleShellPreviewKeyEvent = handleShellPreviewKeyEvent,
        handleShellBubbleKeyEvent = handleShellBubbleKeyEvent,
        navLayout = navLayout,
        destinationBadges = destinationBadges,
    )
}
