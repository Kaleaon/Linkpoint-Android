package app.linkpoint.viewer.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.Dp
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
import app.linkpoint.viewer.theme.LocalBackdropBlurController
import app.linkpoint.viewer.theme.LocalBackdropBlurEnabled
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AudioPredictiveBackHandler
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LiquidGlassBackdropBlurHost
import app.linkpoint.viewer.ui.components.LocalHapticsEnabled
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.LocalWorldInputController
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.PredictiveBackDefaults
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.cappedFractionalWidth
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.liquidGlassBackdropBlur
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.rememberPredictiveBackPreviewState
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.logo.LinkpointLogo
import app.linkpoint.viewer.ui.logo.LinkpointLogoVariant
import app.linkpoint.viewer.update.UpdateGate
import kotlinx.coroutines.delay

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
    val desktopFloatersEnabled by host.desktopFloatersEnabled.collectAsStateWithLifecycle()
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
    var destination by rememberSaveable { mutableStateOf(resolveInitialDestination(initialSplitMode)) }
    var returnDestination by rememberSaveable { mutableStateOf<NavDestination?>(null) }
    var zenMode by rememberSaveable { mutableStateOf(host.layoutState.value.zen) }
    var showAppearanceSheet by rememberSaveable { mutableStateOf(false) }
    var showBalanceDialog by rememberSaveable { mutableStateOf(false) }
    var splitPaneTab by rememberSaveable { mutableStateOf(SplitCockpitPane.CHAT) }
    var splitCockpitEnabled by rememberSaveable { mutableStateOf(true) }
    var splitCockpitAvailable by remember { mutableStateOf(initialSplitEligible) }
    var desktopFloatersModeActive by remember {
        mutableStateOf(initialSplitMode == SplitCockpitMode.DESKTOP_FLOATERS)
    }
    var desktopFloaterFocused by remember { mutableStateOf(false) }
    var desktopModalOverlayOpen by remember { mutableStateOf(false) }
    var desktopTaskbarActive by remember { mutableStateOf(initialDesktopTaskbarActive) }
    var desktopShellActive by remember { mutableStateOf(initialDesktopTaskbarActive) }
    var desktopMenuBarActivationNonce by remember { mutableIntStateOf(0) }
    var desktopFloaterFocusRequestNonce by remember { mutableIntStateOf(0) }
    var splitCockpitFocusNonce by remember { mutableIntStateOf(0) }
    var viewportFocusReturnNonce by remember { mutableIntStateOf(0) }
    val rootFocusManager = LocalFocusManager.current
    val returnFocusToViewport: () -> Unit = {
        rootFocusManager.clearFocus(force = true)
        viewportFocusReturnNonce++
        onViewportFocusReturnNonceChanged?.invoke(viewportFocusReturnNonce)
    }
    var persistentSidePaneMode by rememberSaveable { mutableStateOf(PersistentSidePaneMode.MAP) }
    var explicitSidePaneModeDestination by rememberSaveable { mutableStateOf<NavDestination?>(null) }
    var sidePaneVisible by rememberSaveable { mutableStateOf(DEFAULT_SIDE_PANE_VISIBLE) }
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
    var desktopMoreModalOpen by rememberSaveable { mutableStateOf(false) }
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

    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by session.rlvaRestrictions.collectAsStateWithLifecycle()
    val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
    val hideLocation =
        remember(rlvaEnabled, rlvaRestrictions, privacyShield.isActive) {
            privacyShield.effectiveHideLocation(
                rlvaHidesLocation = rlvaEnabled && !session.rlva.canShowLocation(),
            )
        }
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

    val keepWorldInBackground by host.keepWorldSceneInBackground.collectAsStateWithLifecycle()
    val pocketModeEnabled by host.pocketModeEnabled.collectAsStateWithLifecycle()
    var previousDesktopFloatersModeActive by remember { mutableStateOf(desktopFloatersModeActive) }
    LaunchedEffect(desktopFloatersModeActive, pocketModeEnabled) {
        val enteredDesktopFloaters = !previousDesktopFloatersModeActive && desktopFloatersModeActive
        previousDesktopFloatersModeActive = desktopFloatersModeActive
        if (enteredDesktopFloaters && !pocketModeEnabled && destination != NavDestination.WORLD) {
            destination = NavDestination.WORLD
        }
    }
    val appInForeground by host.appInForeground.collectAsStateWithLifecycle()
    val backgroundWorldTeardownActive by host.backgroundWorldTeardownActive.collectAsStateWithLifecycle()
    val releaseParkedWorldSignal by host.releaseParkedWorldSignal.collectAsStateWithLifecycle()
    var worldVisited by rememberSaveable { mutableStateOf(destination == NavDestination.WORLD) }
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
    var hud2dEditLayoutMode by remember(host) { mutableStateOf(false) }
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

    var activePostRailSplitState by remember {
        mutableStateOf(
            resolveRootPostRailSplitState(
                windowClass = windowClass,
                containerWidthDp = windowClass.widthDp,
                desktopFloatersEnabled = desktopFloatersEnabled,
            ),
        )
    }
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
    // movableContentOf preserves each screen's internal state — and keeps WorldScreen's
    // Filament WorldRenderer alive — across ANY layout pack swap or orientation change!
    val activeContent =
        remember(host) {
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
                                blurRadiusDp = if (backdropLook.paletteBlurEnabled) backdropLook.paletteBlurRadius else 0f,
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
                                    onDismissModal = if (showDesktopMoreModal) dismissDesktopMoreModal else null,
                                    modalContent = if (showDesktopMoreModal) {
                                        {
                                            DesktopMoreModalContent(
                                                host = host,
                                                visibleNavDestinations = activeVisibleNavDestinations,
                                                onDismiss = dismissDesktopMoreModal,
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
                                    onReturnFocusToViewport = returnFocusToViewport,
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
                                    onReturnFocusToViewport = returnFocusToViewport,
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
                            onNavigateFallback = { target -> applyProgrammaticNavigation(target, null) },
                        )
                    }
                    RootModalAndStatusOverlays(
                        host = host,
                        isZen = isZen,
                        currentDestination = currentDestination,
                        snack = snack,
                        onOpenSettings = { targetKey -> openSettingsDestination(targetKey, false) },
                    )
                }
            }
        }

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
