package app.linkpoint.viewer.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewSidebar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.viewer.PrivacyShieldState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalBackdropBlurController
import app.linkpoint.viewer.theme.LocalBackdropBlurEnabled
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.AudioPredictiveBackHandler
import app.linkpoint.viewer.ui.components.HapticEffect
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
import app.linkpoint.viewer.ui.components.ParcelAudioBar
import app.linkpoint.viewer.ui.components.ParcelAudioBarLogic
import app.linkpoint.viewer.ui.components.PredictiveBackDefaults
import app.linkpoint.viewer.ui.components.QuickReplyToastHost
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.liquidGlassBackdropBlur
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.rememberPredictiveBackPreviewState
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.crystal.TeleportModalSheet
import app.linkpoint.viewer.ui.crystal.localizedTeleportFailureNotice
import app.linkpoint.viewer.ui.logo.LinkpointLogo
import app.linkpoint.viewer.ui.logo.LinkpointLogoVariant
import app.linkpoint.viewer.update.UpdateGate
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun LinkpointApp(
    host: ViewerHost,
    onInitialContentReady: () -> Unit = {},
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
    val keypadModeOverride by host.keypadModeOverrideEnabled.collectAsStateWithLifecycle()
    val keypadMode = rememberKeypadMode(developerOverrideEnabled = keypadModeOverride)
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
        ) {
            ThemedSurface(
                modifier = Modifier
                    .fillMaxSize()
                    .semantics { testTagsAsResourceId = true },
                role = ThemedSurfaceRole.PANEL,
                shape = RectangleShape,
                containerColor = MaterialTheme.colorScheme.background,
                useDefaultBorder = false,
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
    if (keypadActive && !imeVisible && !isInPip) {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                content()
            }
            SoftKeyBar()
        }
    } else {
        content()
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
            modifier = Modifier.widthIn(max = 260.dp).fillMaxWidth(0.62f),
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
            contentPadding = PaddingValues(0.dp), // guardrail-allow-zero-padding: centered connecting status loader inside padded column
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

private suspend fun showViewerErrorNotice(
    context: android.content.Context,
    snack: SnackbarHostState,
    host: ViewerHost,
    notice: ViewerNotice.Error,
) {
    val message = localizedTeleportFailureNotice(
        context = context,
        reasonCode = notice.reasonCode,
        fallbackText = notice.typedReason.formatLocalized(context),
    )
    if (notice.reasonCode == ViewerNotice.REASON_BROKEN_OUTFIT_LINKS) {
        val snackResult = snack.showSnackbar(
            message = message,
            actionLabel = context.getString(R.string.link_manager_action_clean_up),
            duration = SnackbarDuration.Long,
        )
        if (snackResult == SnackbarResult.ActionPerformed) {
            host.openLinkManagerBrokenLinks()
        }
    } else {
        val _ = snack.showSnackbar(message)
    }
}

@Composable
private fun SyncPersistedZenMode(
    host: ViewerHost,
    zenMode: Boolean,
    onZenModeSync: (Boolean) -> Unit,
) {
    val persistedLayoutState by host.layoutState.collectAsStateWithLifecycle()
    var skipInitialZenReport by remember { mutableStateOf(true) }
    LaunchedEffect(persistedLayoutState.zen) {
        if (zenMode != persistedLayoutState.zen) onZenModeSync(persistedLayoutState.zen)
    }
    LaunchedEffect(zenMode) {
        if (skipInitialZenReport) {
            skipInitialZenReport = false
            return@LaunchedEffect
        }
        if (zenMode != host.layoutState.value.zen) {
            host.reportZenMode(zenMode)
        }
    }
}

@Composable
private fun DeepLinkNavigationEffect(
    target: Any?,
    currentDestination: NavDestination,
    splitCockpitAvailable: Boolean,
    desktopFloatersModeActive: Boolean,
    onNavigate: (DeepLinkNavResult) -> Unit,
) {
    LaunchedEffect(target) {
        if (target != null) {
            val nav =
                resolveDeepLinkNavigation(
                    currentDestination = currentDestination,
                    isSplitViewport = shouldRouteChatTriggerToDockedCockpit(currentDestination, splitCockpitAvailable),
                    desktopFloatersModeActive = desktopFloatersModeActive,
                )
            onNavigate(nav)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Main(
    host: ViewerHost,
    state: ConnectionState,
    isInPictureInPictureMode: Boolean = false,
    onFirstViewportFrameReady: () -> Unit = {},
    worldViewportOverride: (@Composable (Boolean, Boolean, () -> Unit, () -> Unit) -> Unit)? = null,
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
    var splitCockpitFocusNonce by remember { mutableIntStateOf(0) }
    var viewportFocusReturnNonce by remember { mutableIntStateOf(0) }
    val rootFocusManager = LocalFocusManager.current
    var persistentSidePaneMode by rememberSaveable { mutableStateOf(PersistentSidePaneMode.BOTH) }
    var explicitSidePaneModeDestination by rememberSaveable { mutableStateOf<NavDestination?>(null) }
    var sidePaneVisible by rememberSaveable { mutableStateOf(true) }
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

    val context = LocalContext.current
    LaunchedEffect(session) {
        session.notices.collect { n ->
            when (n) {
                is ViewerNotice.Teleport -> Unit

                is ViewerNotice.Info -> {
                    val _ = snack.showSnackbar(n.typedReason.formatLocalized(context))
                }

                // Presented in branded TeleportModalSheet
                is ViewerNotice.Disconnected -> snack.showSnackbar(
                    context.getString(R.string.shell_root_disconnected_reason, n.typedReason.formatLocalized(context)),
                )

                is ViewerNotice.Error -> if (session.teleportSession.value == null) showViewerErrorNotice(context, snack, host, n)
            }
        }
    }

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
                        viewportFocusReturnNonce = viewportFocusReturnNonce,
                        onFirstViewportFrameReady = onFirstViewportFrameReady,
                        desktopCameraHudVisible = desktopCameraHudVisible,
                        hasDesktopTaskbar = !isZen && desktopTaskbarActive,
                        onToggleDesktopCameraHud = host::toggleDesktopCameraHudVisible,
                        onDismissDesktopCameraHud = { host.setDesktopCameraHudVisible(false) },
                        desktopCameraHudOverlayBridge = camHudBridge,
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
    val currentNavLayoutState = rememberUpdatedState(navLayout)
    val currentHandleSelectDestinationState = rememberUpdatedState(handleSelectDestination)
    // movableContentOf preserves each screen's internal state — and keeps WorldScreen's
    // Filament WorldRenderer alive — across ANY layout pack swap or orientation change!
    val activeContent =
        remember(host) {
            movableContentOf { currentDestination: NavDestination, isZen: Boolean, toggleZen: () -> Unit ->
                val showFavoritesBarPref by host.showFavoritesBar.collectAsStateWithLifecycle()
                val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
                val rlvaRestrictions by session.rlvaRestrictions.collectAsStateWithLifecycle()
                val showFavoritesBar =
                    remember(isZen, showFavoritesBarPref, rlvaEnabled, rlvaRestrictions) {
                        PlacesUiLogic.shouldShowFavoritesBar(
                            isZen = isZen,
                            showFavoritesBarPref = showFavoritesBarPref,
                            rlvaEnabled = rlvaEnabled,
                            canTeleportLandmark = session.rlva.canTeleportLandmark(),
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
                        if (showFavoritesBar) {
                            FavoritesBar(host = host)
                        }
                        if (shouldShowRootLovenseConsentBanner(isZen = isZen, destination = currentDestination)) {
                            LovenseConsentBanner(host)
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
                        val shellUseStartRail = LocalShellCompactHeightPolicy.current.useStartRail
                        val subViewBookMaxWidthDp = rememberSubViewBarBookMaxWidthDp(shellUseStartRail, subViewLeadingOffsetDp)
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
                            val activeVisibleNavDestinations = resolveCurrentVisibleNavDestinations(currentNavLayoutState.value, currentWindowClass.useWideRail)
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
                            val (worldWeight, dockedWeight) = splitCockpitWeights(currentWindowClass)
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
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                    desktopCameraHudOverlay = { HoistedDesktopCameraHudOverlay(camHudBridge) },
                                    onDesktopFloaterFocusChanged = { focused ->
                                        desktopFloaterFocused = focused
                                    },
                                    onDesktopModalOverlayOpenChanged = { open ->
                                        desktopModalOverlayOpen = open
                                    },
                                    onReturnFocusToViewport = {
                                        rootFocusManager.clearFocus(force = true)
                                        viewportFocusReturnNonce++
                                    },
                                )
                            } else if (useSplitCockpit) {
                                RootSplitCockpitContent(
                                    host = host,
                                    splitMode = splitMode,
                                    currentPosture = currentPosture,
                                    containerOriginInWindow = containerOriginInWindow,
                                    containerMaxWidthPx = constraints.maxWidth.toFloat(),
                                    containerMaxHeightPx = constraints.maxHeight.toFloat(),
                                    worldWeight = worldWeight,
                                    dockedWeight = dockedWeight,
                                    mountWorldViewport = mountWorldViewport,
                                    splitPaneTab = splitPaneTab,
                                    focusRequestNonce = splitCockpitFocusNonce,
                                    onReturnFocusToViewport = {
                                        rootFocusManager.clearFocus(force = true)
                                        viewportFocusReturnNonce++
                                    },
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
            val _ = app.linkpoint.viewer.ui.components.showUndoSnackbar(
                hostState = snack,
                message = current.message,
                undoLabel = automationUndoLabel,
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

    CompositionLocalProvider(
        LocalSnackbarHostState provides snack,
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
        var moreSubscreenHeader by remember { mutableStateOf<ShellSubscreenHeader?>(null) }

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
                val destinationBadges = rememberShellDestinationBadges(session = session)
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
                    val desktopFloaters = remember(layoutState) {
                        buildDesktopFloatersFromLayout(
                            layoutState = layoutState,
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
                        defaultDesktopDockButtons(activeIds = activeIds)
                    }
                    val desktopChrome = DesktopChromeState(
                        enabled = desktopModeEnabled,
                        floaters = desktopFloaters,
                        dockButtons = desktopDockButtons,
                        camHudActive = desktopCameraHudVisible,
                        canUndoBuild = buildUndoRedoNow.canUndo,
                        canRedoBuild = buildUndoRedoNow.canRedo,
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
                        onReleaseMenuFocus = {
                            rootFocusManager.clearFocus(force = true)
                            viewportFocusReturnNonce++
                        },
                    )
                    val effectiveNavChrome = resolveEffectiveNavChrome(
                        requested = layout.navChrome,
                        keypadActive = keypadActive,
                    )
                    val isDesktopShellActive = isWide &&
                        shellSplitMode == SplitCockpitMode.DESKTOP_FLOATERS &&
                        desktopChrome.enabled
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
                            destinationBadges = destinationBadges,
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
                            subscreenHeader = if (hostMoreHeaderInShell && destination == NavDestination.MORE) {
                                moreSubscreenHeader
                            } else {
                                null
                            },
                        )
                    val shellBody: @Composable () -> Unit = {
                        ShellBodyWithOverlayInsets(
                            host = host,
                            destination = destination,
                            shellHeight = shellHeight,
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
                        remember(hostMoreHeaderInShell) {
                            if (hostMoreHeaderInShell) {
                                { header -> moreSubscreenHeader = header }
                            } else {
                                null
                            }
                        }
                    CompositionLocalProvider(
                        LocalShellTopOverlayInsetReporter provides { shellTopOverlayInsetDp = it },
                        LocalMoreSubscreenHeaderHost provides moreSubscreenHeaderHost,
                        LocalShellCompactHeightPolicy provides compactPolicy,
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

@Composable
private fun RootPendingNavigationEffects(
    host: ViewerHost,
    onNavigate: (NavDestination) -> Unit,
) {
    val currentOnNavigate by rememberUpdatedState(onNavigate)
    val pendingMapRegionQuery by host.pendingMapRegionQuery.collectAsStateWithLifecycle()
    val pendingOpenEepEditor by host.pendingOpenEepEditor.collectAsStateWithLifecycle()
    val pendingOpenLinkManager by host.pendingOpenLinkManager.collectAsStateWithLifecycle()
    LaunchedEffect(pendingMapRegionQuery) {
        if (!pendingMapRegionQuery.isNullOrBlank()) {
            currentOnNavigate(NavDestination.MAP)
        }
    }
    LaunchedEffect(pendingOpenEepEditor) {
        if (pendingOpenEepEditor) {
            currentOnNavigate(NavDestination.WORLD)
        }
    }
    LaunchedEffect(pendingOpenLinkManager) {
        if (pendingOpenLinkManager != null) {
            currentOnNavigate(NavDestination.INVENTORY)
        }
    }
}

internal fun openSettingsFromWorld(
    host: ViewerHost,
    targetKey: String? = null,
    onSetReturnDestination: (NavDestination) -> Unit,
    onNavigate: (NavDestination) -> Unit,
) {
    onSetReturnDestination(NavDestination.WORLD)
    if (targetKey != null) {
        host.openSettingsTargetKey.value = targetKey
    }
    host.openSettingsRequested.value = true
    onNavigate(NavDestination.MORE)
}

@Composable
private fun RootNotificationDrawerHost(
    host: ViewerHost,
    onOpenSettings: () -> Unit,
) {
    val showNotificationDrawer by host.notificationDrawerOpen.collectAsStateWithLifecycle()
    if (showNotificationDrawer) {
        NotificationCenterDrawer(
            host = host,
            onDismiss = host::closeNotificationDrawer,
            onOpenFullScreen = {
                host.notificationDrawerOpen.value = false
                host.requestAppNavigation(tab = "MORE", moreScreen = "NOTICES")
            },
            onOpenNotificationSettings = onOpenSettings,
        )
    }
}

internal fun shouldSuppressFloatingTeleportError(
    currentDestination: NavDestination,
    activeMoreSubscreen: String?,
): Boolean = currentDestination == NavDestination.MAP ||
    (currentDestination == NavDestination.MORE && activeMoreSubscreen == MoreScreen.TELEPORT.name)

@Composable
private fun BoxScope.RootModalAndStatusOverlays(
    host: ViewerHost,
    isZen: Boolean,
    currentDestination: NavDestination,
    snack: SnackbarHostState,
    onOpenSettings: (String?) -> Unit,
) {
    val session = host.session
    val context = LocalContext.current
    val recentTeleportLocations by host.recentTeleportLocations.collectAsStateWithLifecycle()
    val teleportState by session.teleportSession.collectAsStateWithLifecycle()
    val activeMoreSubscreen by host.activeMoreSubscreen.collectAsStateWithLifecycle()
    val hopItineraryState by host.hopItineraryController.state.collectAsStateWithLifecycle()
    val canSkipAndRetryLater = remember(teleportState, hopItineraryState) {
        host.hopItineraryController.canSkipAndRetryLater(teleportState)
    }
    val suppressFloatingTeleportError = shouldSuppressFloatingTeleportError(
        currentDestination = currentDestination,
        activeMoreSubscreen = activeMoreSubscreen,
    )
    HingeSafeOverlayFrame(
        verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
        paneContentAlignment = Alignment.TopCenter,
        modifier = Modifier.fillMaxSize(),
        paneTestTag = "teleport_banner_overlay_pane",
    ) { overlayMetrics ->
        TeleportModalSheet(
            session = session,
            recentLocations = recentTeleportLocations,
            onSelectRecentLocation = { host.teleportToHistoryLocation(it) },
            onClearRecentHistory = { clearRecentTeleportHistoryWithUndo(host, context, snack) },
            onRaiseMaturityAndRetry = { host.raiseAccountMaturityAndRetryTeleport() },
            onOpenMaturitySettings = {
                session.cancelTeleportSession()
                onOpenSettings(SETTINGS_MATURITY_PANEL_KEY)
            },
            canSkipAndRetryLater = canSkipAndRetryLater,
            onSkipAndRetryLater = {
                val _ = host.hopItineraryController.skipAndRetryLaterCurrentStop()
            },
            suppressErrorBanner = suppressFloatingTeleportError,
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
    HingeSafeOverlayFrame(
        verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
        paneContentAlignment = Alignment.TopCenter,
        modifier = Modifier.fillMaxSize(),
        paneTestTag = "autopilot_chip_overlay_pane",
    ) {
        RootAutoPilotChipOverlay(
            isZen = isZen,
            destination = currentDestination,
            host = host,
        )
    }
    val posture = LocalWindowPosture.current
    SystemDialogSheetHost(
        host = host,
        modifier = if (posture.isBook || posture.isTabletop) {
            Modifier.fillMaxSize()
        } else {
            Modifier.align(Alignment.BottomCenter)
        },
        isZen = isZen,
        renderPaymentModal = { target ->
            LindenPaymentModal(
                host = host,
                target = target,
                onDismiss = host::dismissPaymentModal,
            )
        },
    )
    val mediaFilterSnapshot by host.mediaDomainFilter.collectAsStateWithLifecycle()
    mediaFilterSnapshot.activePrompt?.let { prompt ->
        MediaFilterConsentDialog(
            prompt = prompt,
            onDecision = { decision ->
                host.respondToMediaFilterPrompt(prompt.domain, decision)
            },
        )
    }
}

@Composable
private fun RootAutoPilotChipOverlay(
    isZen: Boolean,
    destination: NavDestination,
    host: ViewerHost,
    modifier: Modifier = Modifier,
) {
    if (!shouldShowRootAutoPilotChip(isZen = isZen, destination = destination)) return
    val session = host.session
    val autoPilot by session.autoPilot.collectAsStateWithLifecycle()
    val context = LocalContext.current
    AutoPilotFloatingChip(
        autoPilot = autoPilot,
        onStop = { session.stopAutoPilot(context.getString(R.string.world_chat_status_autopilot_stopped)) },
        modifier = modifier,
    )
}

@Composable
private fun RootModalDialogs(
    host: ViewerHost,
    abuseReportTarget: ViewerHost.AbuseReportTarget?,
    inventoryShareTarget: ViewerHost.InventoryShareTarget?,
) {
    abuseReportTarget?.let { target ->
        ReportAbuseDialog(
            host = host,
            target = target,
            onDismiss = host::dismissAbuseReport,
        )
    }
    inventoryShareTarget?.let { target ->
        InventorySharePickerSheet(
            host = host,
            target = target,
            onDismiss = host::dismissInventorySharePicker,
        )
    }
    ExternalTeleportConfirmDialog(host)
    PreTeleportReadinessSheet(host)
    ExternalLocalRegionPairingDialog(host)
    CrossGridReminderTeleportConfirmDialog(host)
    val hopItineraryState by host.hopItineraryController.state.collectAsStateWithLifecycle()
    hopItineraryState.pendingCrossGridStop?.let { crossGridPrompt ->
        CrossGridHopStopConfirmDialog(
            prompt = crossGridPrompt,
            onConfirm = host.hopItineraryController::confirmCrossGridStopTeleport,
            onDismiss = host.hopItineraryController::dismissCrossGridStopTeleport,
        )
    }
    UriChatCommandConfirmDialog(host)
    UriRoutineTriggerConfirmDialog(host)
    UriGroupInspectorDialog(host)
    UriParcelInspectorDialog(host)
    UriAgentActionConfirmSheetHost(host)
    UriObjectImInfoSheetHost(host)
    UriExperienceInspectorSheetHost(host)
    UriClassifiedInspectorSheetHost(host)
    UriEventInspectorSheetHost(host)
    UriSpatialPinImportSheetHost(host)
}

@Composable
internal fun RootSplitCockpitContent(
    host: ViewerHost,
    splitMode: SplitCockpitMode,
    currentPosture: WindowPostureState,
    containerOriginInWindow: Offset,
    containerMaxWidthPx: Float,
    containerMaxHeightPx: Float,
    worldWeight: Float,
    dockedWeight: Float,
    mountWorldViewport: Boolean,
    splitPaneTab: SplitCockpitPane,
    focusRequestNonce: Int = 0,
    onReturnFocusToViewport: (() -> Unit)? = null,
    onSelectSplitPaneTab: (SplitCockpitPane) -> Unit,
    onCollapseSplitCockpit: () -> Unit,
    onNavigateToDestination: (NavDestination) -> Unit,
    onNavigateToMoreSubscreen: (String) -> Unit,
    toggleZen: () -> Unit,
    worldViewport: @Composable (Boolean, Boolean, () -> Unit, () -> Unit) -> Unit,
) {
    val dockedNavDest = splitPaneTab.toDockedNavDestination()
    val moreSubscreenKey = splitPaneTab.toMoreSubscreenKey()
    val layoutDirection = LocalLayoutDirection.current
    val isVerticalSplit = splitMode == SplitCockpitMode.TABLETOP || splitMode == SplitCockpitMode.PORTRAIT_STACKED
    val expandFullScreen: (() -> Unit)? =
        when {
            dockedNavDest != null -> {
                { onNavigateToDestination(dockedNavDest) }
            }

            moreSubscreenKey != null -> {
                { onNavigateToMoreSubscreen(moreSubscreenKey) }
            }

            else -> null
        }
    val imeVisible = rememberImeVisible()
    var primaryPaneHasFocus by remember { mutableStateOf(false) }
    var secondaryPaneHasFocus by remember { mutableStateOf(false) }
    val effectiveSplitWeights = resolveSplitPaneWeights(
        splitMode = splitMode,
        imeVisible = imeVisible,
        primaryFocused = primaryPaneHasFocus,
        secondaryFocused = secondaryPaneHasFocus,
        defaultPrimaryWeight = worldWeight,
        defaultSecondaryWeight = dockedWeight,
    )
    val secondarySafeAreaEdges = when {
        isVerticalSplit && imeVisible -> WindowInsetsSides.Start + WindowInsetsSides.End
        isVerticalSplit -> WindowInsetsSides.Start + WindowInsetsSides.End + WindowInsetsSides.Bottom
        imeVisible -> WindowInsetsSides.Top + WindowInsetsSides.End
        else -> WindowInsetsSides.Top + WindowInsetsSides.Bottom + WindowInsetsSides.End
    }
    FoldableTwoPaneScaffold(
        splitMode = splitMode,
        posture = currentPosture,
        containerOriginInWindow = containerOriginInWindow,
        containerWidthPx = containerMaxWidthPx,
        containerHeightPx = containerMaxHeightPx,
        primaryWeight = effectiveSplitWeights.primaryWeight,
        secondaryWeight = effectiveSplitWeights.secondaryWeight,
        structuralPrimaryWeight = worldWeight,
        structuralSecondaryWeight = dockedWeight,
        tabletopFallbackPrimaryWeight = 0.5f,
        tabletopFallbackSecondaryWeight = 0.5f,
        bookFallbackPrimaryWeight = 0.5f,
        bookFallbackSecondaryWeight = 0.5f,
        primaryContent = { paneModifier ->
            val primaryOverlay = LocalShellOverlayInsets.current
            var primaryCoveredSafeAreaSides: WindowInsetsSides? = null
            if (primaryOverlay.calculateTopPadding() > 0.dp) {
                primaryCoveredSafeAreaSides = primaryCoveredSafeAreaSides?.plus(WindowInsetsSides.Top) ?: WindowInsetsSides.Top
            }
            if (primaryOverlay.calculateStartPadding(layoutDirection) > 0.dp) {
                primaryCoveredSafeAreaSides = primaryCoveredSafeAreaSides?.plus(WindowInsetsSides.Start) ?: WindowInsetsSides.Start
            }
            if (primaryOverlay.calculateBottomPadding() > 0.dp) {
                primaryCoveredSafeAreaSides = primaryCoveredSafeAreaSides?.plus(WindowInsetsSides.Bottom) ?: WindowInsetsSides.Bottom
            }
            val primaryCoveredSafeAreaInsets = primaryCoveredSafeAreaSides?.let { safeAreaChromeInsets().only(it) }
            Box(
                paneModifier
                    .testTag("world_split_primary_pane")
                    .onFocusChanged { primaryPaneHasFocus = it.hasFocus }
                    .then(
                        if (primaryCoveredSafeAreaInsets != null) {
                            Modifier.consumeWindowInsets(primaryCoveredSafeAreaInsets)
                        } else {
                            Modifier
                        },
                    ),
            ) {
                if (mountWorldViewport) {
                    worldViewport(true, false, toggleZen) {
                        onSelectSplitPaneTab(SplitCockpitPane.CHAT)
                    }
                }
            }
        },
        secondaryContent = { paneModifier ->
            val secondaryOverlayPadding = LocalShellOverlayInsets.current
            Box(
                modifier = paneModifier
                    .testTag("world_split_secondary_pane")
                    .onFocusChanged { secondaryPaneHasFocus = it.hasFocus }
                    .padding(secondaryOverlayPadding)
                    .safeAreaChromePadding(secondarySafeAreaEdges),
            ) {
                CompositionLocalProvider(LocalShellOverlayInsets provides PaddingValues(0.dp)) {
                    AdaptiveSplitCockpitPane(
                        host = host,
                        selected = splitPaneTab,
                        onSelect = onSelectSplitPaneTab,
                        onCollapse = onCollapseSplitCockpit,
                        onExpandFullScreen = expandFullScreen,
                        isStackedVertical = isVerticalSplit,
                        focusRequestNonce = focusRequestNonce,
                        onReturnFocusToViewport = onReturnFocusToViewport,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        },
    )
}

internal fun resolveOpenDockedPaneSound(
    wasZenMode: Boolean,
    wasSplitCockpitEnabled: Boolean,
    currentPane: SplitCockpitPane,
    targetPane: SplitCockpitPane,
): UiInteractionSound = when {
    wasZenMode || !wasSplitCockpitEnabled -> UiInteractionSound.DRAWER_OPEN
    currentPane != targetPane -> UiInteractionSound.TAB_SWITCH
    else -> UiInteractionSound.SELECTION_TICK
}

internal fun selectShellDestinationWithAudio(
    tapped: NavDestination,
    currentDestination: NavDestination,
    currentSplitPane: SplitCockpitPane,
    isSplitCockpitOpen: Boolean,
    performUiAudio: (UiInteractionSound) -> Unit,
    performHaptic: (HapticEffect) -> Unit = {},
): ShellDestinationSelectionResult {
    val resolved =
        resolveShellDestinationSelection(
            tapped = tapped,
            currentDestination = currentDestination,
            currentSplitPane = currentSplitPane,
            isSplitCockpitOpen = isSplitCockpitOpen,
        )
    if (resolved.destination != currentDestination || resolved.splitPaneTab != currentSplitPane) {
        performUiAudio(UiInteractionSound.TAB_SWITCH)
        performHaptic(HapticEffect.SELECTION_TICK)
    }
    return resolved
}

@Composable
internal fun ShellBodyWithOverlayInsets(
    host: ViewerHost,
    destination: NavDestination,
    shellHeight: Dp,
    content: @Composable () -> Unit,
) {
    val imeVisible = rememberImeVisible()
    val parcelAudioState by host.parcelAudio.state.collectAsStateWithLifecycle()
    val overlayInsets = LocalShellOverlayInsets.current
    val layoutDirection = LocalLayoutDirection.current
    val isWorld = destination == NavDestination.WORLD
    val showParcelAudioBar = ParcelAudioBarLogic.shouldShowParcelAudioBar(
        imeVisible = imeVisible,
        availableHeightDp = shellHeight,
        audioState = parcelAudioState,
    )
    if (isWorld) {
        var parcelAudioOverlayBottomPx by remember { mutableIntStateOf(0) }
        val density = LocalDensity.current
        val worldOverlayStart = overlayInsets.calculateStartPadding(layoutDirection)
        val worldOverlayTop = overlayInsets.calculateTopPadding()
        val worldOverlayEnd = overlayInsets.calculateEndPadding(layoutDirection)
        val worldOverlayBottom = overlayInsets.calculateBottomPadding()
        val effectiveWorldTopInset = if (showParcelAudioBar) {
            maxOf(worldOverlayTop, with(density) { parcelAudioOverlayBottomPx.toDp() })
        } else {
            worldOverlayTop
        }
        val worldContentOverlayInsets = if (effectiveWorldTopInset != worldOverlayTop) {
            PaddingValues(
                start = worldOverlayStart,
                top = effectiveWorldTopInset,
                end = worldOverlayEnd,
                bottom = worldOverlayBottom,
            )
        } else {
            overlayInsets
        }
        Box(Modifier.fillMaxSize()) {
            CompositionLocalProvider(LocalShellOverlayInsets provides worldContentOverlayInsets) {
                content()
            }
            if (showParcelAudioBar) {
                val layout = LocalLinkpointLayout.current
                val bookLeadingPaneWidthDp = rememberBookLeadingPaneWidthDp(rememberWindowWidthDp())
                val audioBarHorizontalMargin = if (layout.navChrome == NavChrome.LIQUID_GLASS) {
                    LpLayoutModel.geometryFor(layout.key).panelGapDp.dp
                } else {
                    0.dp
                }
                Box(
                    modifier = Modifier.bookLeadingPaneOverlayHost(
                        boxScope = this,
                        bookLeadingPaneWidthDp = bookLeadingPaneWidthDp,
                        bookAlignment = Alignment.TopStart,
                        defaultAlignment = Alignment.TopStart,
                        startOffsetDp = worldOverlayStart,
                        verticalSafeAreaSide = if (worldOverlayTop <= 0.dp) WindowInsetsSides.Top else null,
                        applySafeAreaPadding = true,
                        endEdgeCovered = worldOverlayEnd > 0.dp,
                        onSizeChanged = { parcelAudioOverlayBottomPx = it.height },
                    )
                        .fillMaxWidth()
                        .padding(
                            top = worldOverlayTop,
                            end = if (bookLeadingPaneWidthDp != null) 0.dp else worldOverlayEnd,
                        )
                        .padding(horizontal = audioBarHorizontalMargin),
                ) {
                    ParcelAudioBar(
                        host = host,
                        floatingOverlay = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        return
    }
    val nonWorldTopPadding = overlayInsets.calculateTopPadding()
    val nonWorldStartPadding = overlayInsets.calculateStartPadding(layoutDirection)
    val nonWorldEndPadding = overlayInsets.calculateEndPadding(layoutDirection)
    val nonWorldBottomPadding = overlayInsets.calculateBottomPadding()
    val remainingNonWorldOverlayInsets = remember(nonWorldEndPadding, nonWorldBottomPadding) {
        PaddingValues(end = nonWorldEndPadding, bottom = nonWorldBottomPadding)
    }
    Column(
        Modifier
            .fillMaxSize()
            .padding(start = nonWorldStartPadding, top = nonWorldTopPadding),
    ) {
        if (showParcelAudioBar) {
            ParcelAudioBar(
                host = host,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            CompositionLocalProvider(LocalShellOverlayInsets provides remainingNonWorldOverlayInsets) {
                content()
            }
        }
    }
}

@Composable
internal fun RootDestinationBody(
    host: ViewerHost,
    currentDestination: NavDestination,
    isZen: Boolean,
    canSplit: Boolean,
    splitMode: SplitCockpitMode,
    splitCockpitEnabled: Boolean,
    mountWorldViewport: Boolean,
    pocketModeEnabled: Boolean = false,
    returnDestination: NavDestination?,
    toggleZen: () -> Unit,
    onExpandSplitCockpit: () -> Unit,
    onSelectDestination: (NavDestination) -> Unit,
    onReturnToDestination: (NavDestination) -> Unit,
    visibleNavDestinations: List<NavDestination>? = null,
    worldViewport: @Composable (Boolean, Boolean, () -> Unit, () -> Unit) -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        if (currentDestination != NavDestination.WORLD && mountWorldViewport) {
            worldViewport(false, false, toggleZen) { onSelectDestination(NavDestination.CHAT) }
        }
        when (currentDestination) {
            NavDestination.CHAT -> {
                ChatScreen(host)
            }

            NavDestination.FRIENDS -> {
                PeopleHubScreen(host)
            }

            NavDestination.RADAR -> {
                RadarScreen(host)
            }

            NavDestination.GROUPS -> {
                GroupsScreen(host)
            }

            NavDestination.MAP -> {
                MapScreen(
                    host = host,
                    onOpenMaturitySettings = {
                        onSelectDestination(NavDestination.MORE)
                    },
                )
            }

            NavDestination.WORLD -> {
                if (pocketModeEnabled) {
                    PocketModeCommuterDeck(
                        host = host,
                        onOpenRadar = { onSelectDestination(NavDestination.RADAR) },
                    )
                } else {
                    val showCollapsedSplitExpand = !isZen && canSplit && !splitCockpitEnabled
                    val isVerticalSplit = splitMode == SplitCockpitMode.TABLETOP ||
                        splitMode == SplitCockpitMode.PORTRAIT_STACKED
                    val density = LocalDensity.current
                    val menuItemVerticalPadding = LocalLinkpointDensity.current.menuItemVerticalPadding
                    var measuredExpandChipHeightPx by remember { mutableIntStateOf(0) }
                    if (!showCollapsedSplitExpand || !isVerticalSplit) {
                        measuredExpandChipHeightPx = 0
                    }
                    val collapsedVerticalExpandClearance = resolveCollapsedVerticalSplitExpandHudBottomClearanceDp(
                        isZen = isZen,
                        canSplit = canSplit,
                        splitCockpitEnabled = splitCockpitEnabled,
                        splitMode = splitMode,
                        menuItemVerticalPadding = menuItemVerticalPadding,
                        measuredExpandChipHeight = with(density) { measuredExpandChipHeightPx.toDp() },
                    )
                    if (mountWorldViewport) {
                        CompositionLocalProvider(
                            LocalWorldHudExtraBottomClearance provides collapsedVerticalExpandClearance,
                        ) {
                            worldViewport(true, isZen, toggleZen) { onSelectDestination(NavDestination.CHAT) }
                        }
                    }
                    if (!isZen && canSplit && !splitCockpitEnabled) {
                        val performUiAudio = rememberUiAudioPerformer()
                        val overlayInsets = LocalShellOverlayInsets.current
                        val layoutDirection = LocalLayoutDirection.current
                        val bottomOverlayInset = overlayInsets.calculateBottomPadding()
                        val endOverlayInset = overlayInsets.calculateEndPadding(layoutDirection)
                        val expandChipModifier = Modifier
                            .align(
                                if (isVerticalSplit) {
                                    Alignment.BottomCenter
                                } else {
                                    Alignment.CenterEnd
                                },
                            )
                            .then(
                                if (isVerticalSplit) {
                                    Modifier
                                        .then(
                                            if (bottomOverlayInset <= 0.dp) {
                                                Modifier.safeAreaChromePadding(WindowInsetsSides.Bottom)
                                            } else {
                                                Modifier
                                            },
                                        )
                                        .padding(
                                            start = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                            top = menuItemVerticalPadding,
                                            end = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                            bottom = bottomOverlayInset + menuItemVerticalPadding,
                                        )
                                } else {
                                    Modifier
                                        .then(
                                            if (endOverlayInset <= 0.dp) {
                                                Modifier.safeAreaChromePadding(WindowInsetsSides.End)
                                            } else {
                                                Modifier
                                            },
                                        )
                                        .padding(
                                            start = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                            top = menuItemVerticalPadding,
                                            end = endOverlayInset + LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                            bottom = menuItemVerticalPadding,
                                        )
                                },
                            )
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .onSizeChanged { size ->
                                if (isVerticalSplit && measuredExpandChipHeightPx != size.height) {
                                    measuredExpandChipHeightPx = size.height
                                }
                            }
                            .testTag("split_cockpit_expand")
                        ThemedChip(
                            label = stringResource(R.string.shell_root_split_cockpit_label),
                            icon =
                            if (isVerticalSplit) {
                                LinkpointIcons.Nav.ChevronUp
                            } else {
                                Icons.AutoMirrored.Filled.ViewSidebar
                            },
                            onClick = {
                                performUiAudio(UiInteractionSound.DRAWER_OPEN)
                                onExpandSplitCockpit()
                            },
                            playInteractionSound = false,
                            accessibilityLabel =
                            stringResource(
                                if (isVerticalSplit) {
                                    R.string.shell_root_open_bottom_cockpit
                                } else {
                                    R.string.shell_root_open_split_cockpit
                                },
                            ),
                            modifier = expandChipModifier,
                        )
                    }
                }
            }

            NavDestination.INVENTORY -> {
                InventoryScreen(host)
            }

            NavDestination.OUTFITS -> {
                OutfitsAppearanceScreen(host)
            }

            NavDestination.OBJECTS -> {
                AreaSearchWorkspaceHost(host = host, useDefaultPaddingWithoutShellOverlay = false)
            }

            NavDestination.PARCEL -> {
                ParcelAdminScreen(host)
            }

            NavDestination.TRANSACTIONS -> {
                TransactionsScreen(host)
            }

            NavDestination.MUTE_LIST -> {
                BlockedListScreen(host)
            }

            NavDestination.MORE -> {
                MoreScreen(
                    host = host,
                    returnDestination = returnDestination,
                    onReturnToDestination = onReturnToDestination,
                    visibleNavDestinations = visibleNavDestinations,
                    onSelectNavDestination = onSelectDestination,
                )
            }
        }
    }
}

@Composable
private fun RootZenExitChromePreview(
    formattedTitle: String,
    destination: NavDestination,
    alpha: Float,
    navLayout: NavigationLayoutProjection = NavigationLayoutProjection.DEFAULT,
) {
    val look = LocalLinkpointLook.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { this.alpha = alpha }
            .testTag("zen_exit_chrome_preview"),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        ThemedSurface(
            role = ThemedSurfaceRole.PANEL,
            shape = RectangleShape,
            containerColor = MaterialTheme.colorScheme.hudOverlaySurface(look),
            useDefaultBorder = false,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .safeTopBarPadding()
                    .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.menuItemHorizontalPadding),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = formattedTitle,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        ThemedSurface(
            role = ThemedSurfaceRole.PANEL,
            shape = RectangleShape,
            containerColor = MaterialTheme.colorScheme.hudOverlaySurface(look),
            useDefaultBorder = false,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .safeBottomBarPadding()
                    .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.cardPadding),
                horizontalArrangement = Arrangement.SpaceAround,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val compactSelection = navLayout.compactSelectionFor(destination)
                navLayout.compactItems.forEach { dest ->
                    Text(
                        text = stringResource(dest.labelRes),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (dest == compactSelection) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun UriChatCommandConfirmDialog(host: ViewerHost) {
    val pending by host.pendingChatCommandPrompt.collectAsStateWithLifecycle()
    val cmd = pending ?: return
    val cs = MaterialTheme.colorScheme

    ThemedDialog(
        title = stringResource(R.string.uri_chat_confirm_title),
        subtitle = stringResource(R.string.uri_chat_confirm_subtitle, cmd.channel),
        accentColor = cs.primary,
        onDismissRequest = host::dismissPendingChatCommand,
        modifier = Modifier.testTag("uri_chat_command_confirm_dialog"),
        dismissButton = {
            ThemedButton(
                onClick = host::dismissPendingChatCommand,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("uri_chat_command_cancel"),
            ) {
                Text(stringResource(R.string.shell_login_cancel))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = host::confirmPendingChatCommand,
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("uri_chat_command_confirm"),
            ) {
                Text(stringResource(R.string.uri_chat_confirm_send))
            }
        },
    ) {
        Text(
            text = stringResource(R.string.uri_chat_confirm_body, cmd.channel),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        ThemedSurface(
            shape = LocalLinkpointLook.current.cardShape,
            containerColor = cs.surfaceContainerLowest,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = cmd.message,
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurface,
                modifier = Modifier.padding(LocalLinkpointDensity.current.cardPadding),
            )
        }
    }
}

@Composable
private fun UriRoutineTriggerConfirmDialog(host: ViewerHost) {
    val pending by host.pendingRoutineTrigger.collectAsStateWithLifecycle()
    val trigger = pending ?: return
    UriRoutineTriggerConfirmDialogContent(
        trigger = trigger,
        onDismiss = host::dismissPendingRoutineTrigger,
        onConfirm = host::confirmPendingRoutineTrigger,
    )
}

@Composable
private fun ExternalLocalRegionPairingDialog(host: ViewerHost) {
    val pending by host.pendingLocalRegionPairing.collectAsStateWithLifecycle()
    val payload = pending ?: return
    val scope = rememberCoroutineScope()
    val defaultLocalRegionName = stringResource(R.string.shell_local_region_default_name)
    app.linkpoint.viewer.ui.qr.ScannedLocalRegionConfirmDialog(
        payload = payload,
        onConfirm = {
            host.dismissLocalRegionPairing()
            scope.launch {
                try {
                    val _ = host.addCustomGrid(
                        rawUri = payload.loginUrl,
                        customLabel = payload.label ?: defaultLocalRegionName,
                        tlsFingerprintSha256 = payload.tlsFingerprintSha256,
                    )
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Best-effort custom grid save; user can still add manually from LoginScreen.
                }
            }
        },
        onDismiss = host::dismissLocalRegionPairing,
    )
}

@Composable
private fun CrossGridReminderTeleportConfirmDialog(host: ViewerHost) {
    val prompt by host.pendingCrossGridReminderTeleport.collectAsStateWithLifecycle()
    val pending = prompt ?: return
    val activeGrid by host.activeGrid.collectAsStateWithLifecycle()
    val cs = MaterialTheme.colorScheme

    ThemedDialog(
        title = stringResource(R.string.event_reminder_cross_grid_title),
        accentColor = cs.error,
        onDismissRequest = host::dismissCrossGridReminderTeleport,
        modifier = Modifier.testTag("cross_grid_reminder_teleport_dialog"),
        dismissButton = {
            ThemedButton(
                onClick = host::dismissCrossGridReminderTeleport,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("cross_grid_reminder_teleport_cancel"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Text(stringResource(R.string.shell_login_cancel))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = host::confirmCrossGridReminderTeleport,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("cross_grid_reminder_teleport_confirm"),
            ) {
                Text(stringResource(R.string.event_reminder_cross_grid_confirm))
            }
        },
    ) {
        Text(
            text = stringResource(
                R.string.event_reminder_cross_grid_body,
                pending.reminderGridScope,
                activeGrid.label,
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurface,
        )
    }
}

/**
 * True whenever the on-screen soft keyboard (IME) is open or animating into view.
 * Mobile bottom-bar navigation shells hide their bottom dock while the IME is active so chat
 * composers and text fields sit flush above the keyboard without wasting vertical space.
 */
@Composable
internal fun rememberImeVisible(): Boolean {
    val density = LocalDensity.current
    return WindowInsets.ime.getBottom(density) > 0
}

/**
 * Applies a [Scaffold]'s inner padding, consumes those insets so system bars are never
 * double-counted, and applies [imePadding] so chat composers and text boxes ALWAYS remain
 * visibly above the on-screen soft keyboard in edge-to-edge mode.
 */
internal fun Modifier.keyboardSafeScaffoldBody(scaffoldPadding: PaddingValues): Modifier = this
    .padding(scaffoldPadding)
    .consumeWindowInsets(scaffoldPadding)
    .imePadding()
    .fillMaxSize()

/**
 * Shared top-center overlay container that applies safe-area and IME inset padding once,
 * enables vertical scrolling when stacked overlays overflow the safe viewport, and stacks
 * active alert toasts, quick-reply toasts, and [PrivacyShieldScreenshotBanner] vertically
 * without overlapping.
 */
@Composable
internal fun TopOverlayStack(
    host: ViewerHost,
    privacyShield: PrivacyShieldState,
    modifier: Modifier = Modifier,
    topChromeInsetDp: Dp = 0.dp,
    maxHeightDp: Dp = Dp.Unspecified,
) {
    val activeAlertToasts by host.activeAlertToasts.collectAsStateWithLifecycle()
    val quickReplyItems by host.quickReplyToasts.items.collectAsStateWithLifecycle()
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val showScreenshotBanner = privacyShield.screenshotNoticeVisible && !privacyShield.isActive
    if (activeAlertToasts.isEmpty() && quickReplyItems.isEmpty() && !showScreenshotBanner) return

    val quickReplySendUnavailableReason = remember(
        host,
        connectionState,
        rlvaEnabled,
        rlvaRestrictions,
    ) {
        { item: app.linkpoint.viewer.QuickReplyToastItem ->
            app.linkpoint.viewer.resolveQuickReplyAvailabilityFailure(
                item = item,
                connectionState = connectionState,
                rlvaEnabled = rlvaEnabled,
                canSendIm = { targetId -> host.session.rlva.canSendIm(targetId) },
            )
        }
    }

    Column(
        modifier = modifier
            .then(
                if (maxHeightDp != Dp.Unspecified) {
                    Modifier.heightIn(max = maxHeightDp)
                } else {
                    Modifier
                },
            )
            .then(
                if (topChromeInsetDp > 0.dp) {
                    Modifier
                        .safeAreaChromePadding(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
                        .padding(top = topChromeInsetDp)
                } else {
                    Modifier.safeAreaChromePadding()
                },
            )
            .imePadding()
            .widthIn(max = 460.dp)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.cardPadding)
            .testTag("top_overlay_stack"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AlertToastHost(
            host = host,
            applyTopInsetPadding = false,
        )
        QuickReplyToastHost(
            controller = host.quickReplyToasts,
            onSend = host::sendQuickReply,
            onOpen = host::openQuickReply,
            draftStore = host.chatDrafts,
            sendUnavailableReason = quickReplySendUnavailableReason,
            applyTopInsetPadding = false,
        )
        if (showScreenshotBanner) {
            PrivacyShieldScreenshotBanner(
                onEnablePrivacyShield = { host.setPrivacyShieldManualEnabled(true) },
                onDismiss = host::dismissPrivacyShieldScreenshotNotice,
                applyTopInsetPadding = false,
            )
        }
    }
}

@Composable
internal fun ShellScaffoldFrame(
    state: ShellChromeState,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.background,
    hideBottomBarOnWide: Boolean = true,
    hideBottomBarOnIme: Boolean = true,
    hideTopBarWhenHeaderMerged: Boolean = true,
    consumeStartInsetForRail: Boolean? = null,
    topBar: @Composable () -> Unit = {},
    bottomBar: (@Composable () -> Unit)? = null,
    showSnackbarHost: Boolean = true,
    bodyWrapper: @Composable (PaddingValues, @Composable () -> Unit) -> Unit = { pad, body ->
        Box(Modifier.keyboardSafeScaffoldBody(pad)) { body() }
    },
    content: @Composable () -> Unit,
) {
    val imeVisible = rememberImeVisible()
    val compactPolicy = rememberShellCompactHeightPolicy(state)
    val keypadActive = LocalKeypadMode.current.isKeypadActive
    val mergeHeaderIntoRail = hideTopBarWhenHeaderMerged && compactPolicy.mergeHeaderIntoRail
    val shouldConsumeStartInset = consumeStartInsetForRail ?: compactPolicy.useStartRail
    val scaffoldModifier = if (shouldConsumeStartInset) {
        modifier.consumeWindowInsets(safeAreaChromeInsets().only(WindowInsetsSides.Start))
    } else {
        modifier
    }
    Scaffold(
        modifier = scaffoldModifier,
        containerColor = containerColor,
        contentWindowInsets = safeAreaChromeInsets(),
        snackbarHost = {
            if (showSnackbarHost) {
                LinkpointSnackbarHost(
                    hostState = state.snack,
                    windowInsets = WindowInsets.ime
                        .exclude(safeAreaChromeInsets())
                        .only(WindowInsetsSides.Bottom),
                )
            }
        },
        topBar = {
            if (!mergeHeaderIntoRail) {
                topBar()
            }
        },
        bottomBar = {
            val showNavBottomBar = bottomBar != null &&
                (!hideBottomBarOnWide || !compactPolicy.hideBottomBar) &&
                (!hideBottomBarOnIme || !imeVisible)
            val showSoftKeyBar = keypadActive && !imeVisible
            if (showNavBottomBar && showSoftKeyBar) {
                Column(Modifier.fillMaxWidth()) {
                    bottomBar()
                    SoftKeyBar()
                }
            } else if (showNavBottomBar) {
                bottomBar()
            } else if (showSoftKeyBar) {
                SoftKeyBar()
            }
        },
    ) { pad ->
        val bottomChromeHeightDp = rememberPreImeBottomChromeHeightDp(
            measuredBottomPaddingDp = pad.calculateBottomPadding(),
            imeVisible = imeVisible,
            state.layout.key,
            state.packGeometry,
            compactPolicy,
            keypadActive,
            bottomBar != null,
            hideBottomBarOnWide,
            hideBottomBarOnIme,
            LocalDensity.current,
        )
        CompositionLocalProvider(LocalShellBottomChromeHeightDp provides bottomChromeHeightDp) {
            bodyWrapper(pad) {
                ShellCompactMergedHeaderContent(
                    host = state.host,
                    merged = mergeHeaderIntoRail,
                    content = content,
                )
            }
        }
    }
}

@Composable
internal fun ShellHeaderRow(
    state: ShellChromeState,
    modifier: Modifier = Modifier,
    titleText: String = state.title,
    titleContentDescription: String? = null,
    titleSemanticText: String? = null,
    subtitleText: String = state.subtitle,
    titleStyle: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.titleMedium,
    titleColor: Color = Color.Unspecified,
    titleFontWeight: FontWeight? = null,
    titleLetterSpacing: androidx.compose.ui.unit.TextUnit = androidx.compose.ui.unit.TextUnit.Unspecified,
    titleTextAlign: TextAlign? = null,
    subtitleStyle: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.labelSmall,
    subtitleColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    subtitleFontWeight: FontWeight? = null,
    leadingContent: (@Composable () -> Unit)? = null,
    trailingActions: @Composable () -> Unit = { HeaderActionIcons(state) },
    minHeight: Dp = state.packGeometry.toolbarHeightDp.dp,
    collapseToSingleLine: Boolean = state.isCompactHeight,
) {
    val compactHeight = collapseToSingleLine
    val density = LocalDensity.current
    val effectiveFontScale = currentEffectiveFontScale().coerceAtLeast(1f)
    val scaledTitleLineHeightDp = with(density) {
        val lineHeight = titleStyle.lineHeight
        when {
            lineHeight.isSp -> lineHeight.toDp()
            titleStyle.fontSize.isSp -> titleStyle.fontSize.toDp() * 1.25f
            else -> 0.dp
        }
    }
    val baseCompactMinHeight = minOf(SHELL_COMPACT_HEADER_MIN_HEIGHT, minHeight)
    val compactMinHeight = (baseCompactMinHeight * effectiveFontScale)
        .coerceAtLeast(scaledTitleLineHeightDp)
    val compactMaxHeight = (SHELL_COMPACT_HEADER_MAX_HEIGHT * effectiveFontScale)
        .coerceAtLeast(compactMinHeight)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (compactHeight) {
                    modifier.heightIn(
                        min = compactMinHeight,
                        max = compactMaxHeight,
                    )
                } else {
                    Modifier
                        .heightIn(min = minHeight)
                        .then(modifier)
                },
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leadingContent?.invoke()
        Column(
            modifier = Modifier
                .weight(1f)
                .clipToBounds()
                .testTag("shell_header_title_slot"),
        ) {
            ShellTitleHeading(
                text = titleText,
                modifier = if (titleTextAlign != null) Modifier.fillMaxWidth() else Modifier,
                style = titleStyle,
                color = titleColor,
                fontWeight = titleFontWeight,
                letterSpacing = titleLetterSpacing,
                textAlign = titleTextAlign,
                contentDescription = titleContentDescription,
                semanticText = titleSemanticText,
            )
            if (!compactHeight && subtitleText.isNotBlank()) {
                Text(
                    text = subtitleText,
                    style = subtitleStyle,
                    color = subtitleColor,
                    fontWeight = subtitleFontWeight,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.listSpacing))
        trailingActions()
    }
}

/** Dispatches the active [NavChrome] to its corresponding Linkpoint layout shell. */
@Composable
internal fun LinkpointNavChromeShell(
    navChrome: NavChrome,
    state: ShellChromeState,
    content: @Composable () -> Unit,
) {
    val keypadActive = LocalKeypadMode.current.isKeypadActive
    val effectiveNavChrome = resolveEffectiveNavChrome(requested = navChrome, keypadActive = keypadActive)
    val effectiveState = if (keypadActive && state.isWide) state.copy(isWide = false) else state
    if (
        effectiveState.isDesktopMode &&
        effectiveNavChrome != NavChrome.WIN95_CLASSIC &&
        effectiveNavChrome != NavChrome.WINAMP_CLASSIC
    ) {
        DesktopWorkspaceShell(state = effectiveState, content = content)
        return
    }
    when (effectiveNavChrome) {
        NavChrome.LCARS_SPLIT_FRAME -> LcarsSplitFrameShell(
            state = effectiveState,
            host = effectiveState.host,
            content = content,
        )

        NavChrome.TOP_PIVOT -> MetroPivotShell(state = effectiveState, content = content)

        NavChrome.LEFT_RAIL -> RuleAndRailShell(state = effectiveState, content = content)

        NavChrome.BOTTOM_TERMINAL -> TerminalWireframeShell(state = effectiveState, content = content)

        NavChrome.BOTTOM_EDITORIAL -> PressEditorialShell(state = effectiveState, content = content)

        NavChrome.BOTTOM_DOCK -> PolishedGlassShell(state = effectiveState, content = content)

        NavChrome.ORBITAL_HUD -> OrbitalHudShell(state = effectiveState, content = content)

        NavChrome.COMPACT_DOCK -> CompactDockShell(state = effectiveState, content = content)

        NavChrome.PIP_BOY -> PipBoyConsoleShell(state = effectiveState, content = content)

        NavChrome.STARGATE_COMMAND -> StargateCommandShell(state = effectiveState, content = content)

        NavChrome.LIQUID_GLASS -> LiquidGlassShell(state = effectiveState, content = content)

        NavChrome.M3_EXPRESSIVE -> M3ExpressiveShell(state = effectiveState, content = content)

        NavChrome.WINAMP_CLASSIC -> WinampClassicShell(state = effectiveState, content = content)

        NavChrome.WIN95_CLASSIC -> Win95ClassicShell(state = effectiveState, content = content)

        NavChrome.FRUTIGER_AERO -> FrutigerAeroShell(state = effectiveState, content = content)

        NavChrome.PSP_XMB -> PspXmbShell(state = effectiveState, content = content)

        NavChrome.MAC_AQUA -> MacAquaShell(state = effectiveState, content = content)

        NavChrome.SWISS_GRID -> SwissGridShell(state = effectiveState, content = content)

        NavChrome.BRUTALIST -> BrutalistShell(state = effectiveState, content = content)

        NavChrome.SKEUOMORPH -> SkeuomorphShell(state = effectiveState, content = content)

        NavChrome.CYBERPUNK -> CyberpunkShell(state = effectiveState, content = content)
    }
}
