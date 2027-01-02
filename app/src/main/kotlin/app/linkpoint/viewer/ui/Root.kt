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
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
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
import app.linkpoint.core.mcp.McpKillSwitchSource
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.PictureInPicturePolicy
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.hasSavedPassword
import app.linkpoint.viewer.guestHandoffState
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.security.BiometricGate
import app.linkpoint.viewer.security.BiometricGatePolicy
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.rememberSystemHighContrastEnabled
import app.linkpoint.viewer.ui.components.AudioPredictiveBackHandler
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LiquidGlassBackdropBlurHost
import app.linkpoint.viewer.ui.components.LocalHapticsEnabled
import app.linkpoint.viewer.ui.components.LocalNestedMovableFocusCoordinator
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocalTelemetryPauseController
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.LocalWorldInputController
import app.linkpoint.viewer.ui.components.MovableFocusController
import app.linkpoint.viewer.ui.components.NestedMovableFocusCoordinator
import app.linkpoint.viewer.ui.components.PredictiveBackPreviewState
import app.linkpoint.viewer.ui.components.TelemetryPauseController
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.cappedFractionalWidth
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.movableFocusPreserving
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.rememberPredictiveBackPreviewState
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.resolveEffectiveTelemetryPaused
import app.linkpoint.viewer.ui.logo.LinkpointLogo
import app.linkpoint.viewer.ui.logo.LinkpointLogoVariant
import app.linkpoint.viewer.ui.update.UpdateGate
import app.linkpoint.viewer.wear.WearPresencePublisher
import app.linkpoint.viewer.widgets.PresenceGlanceWidget
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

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
    LaunchedEffect(host, hostActivity) {
        val activeActivity = hostActivity ?: return@LaunchedEffect
        host.pendingBiometricAccountSwitch.collect { profile ->
            if (profile != null) {
                host.consumePendingBiometricAccountSwitch(profile)
                val hasSavedPwd = host.prefs.hasSavedPassword(profile.gridKey, profile.residentName)
                BiometricGatePolicy.dispatchSavedAccountSwitch(
                    enabled = host.biometricSavedAccountUnlockEnabled.value,
                    hasSavedCredential = hasSavedPwd,
                    capability = BiometricGate.capability(activeActivity),
                    prompt = { onResult ->
                        BiometricGate.authenticate(
                            context = activeActivity,
                            title = activeActivity.getString(R.string.social_alt_switch_biometric_title),
                            subtitle = activeActivity.getString(
                                R.string.social_alt_switch_biometric_subtitle,
                                profile.residentName,
                            ),
                            onResult = onResult,
                        )
                    },
                    onAuthorized = { biometricVerified ->
                        host.switchToSavedAccount(profile, biometricVerified = biometricVerified)
                    },
                )
            }
        }
    }
    val paletteKey by host.palette.collectAsStateWithLifecycle()
    val layoutKey by host.layout.collectAsStateWithLifecycle()
    val hapticsEnabled by host.hapticFeedbackEnabled.collectAsStateWithLifecycle()
    val reduceMotionEnabled by host.reduceMotionEnabled.collectAsStateWithLifecycle()
    val telemetryPausedOverride by host.telemetryPausedOverride.collectAsStateWithLifecycle()
    val systemReducedMotion = rememberReducedMotionEnabled()
    val effectiveReducedMotion = reduceMotionEnabled || systemReducedMotion
    val effectiveTelemetryPaused = resolveEffectiveTelemetryPaused(
        override = telemetryPausedOverride,
        reducedMotionEnabled = effectiveReducedMotion,
    )
    val telemetryPauseController = remember(
        effectiveTelemetryPaused,
        telemetryPausedOverride,
        effectiveReducedMotion,
        host,
    ) {
        TelemetryPauseController(
            isPaused = effectiveTelemetryPaused,
            isPausedByReducedMotionDefault = telemetryPausedOverride == null && effectiveReducedMotion,
            onSetPaused = { paused -> host.setTelemetryPausedOverride(paused) },
        )
    }
    val crtEffectsEnabled by host.crtEffectsEnabled.collectAsStateWithLifecycle()
    val uiEffects by host.uiEffectsState.collectAsStateWithLifecycle()
    val largeTypeEnabled by host.largeTypeEnabled.collectAsStateWithLifecycle()
    val colorVisionModeKey by host.colorVisionModeKey.collectAsStateWithLifecycle()
    val colorVisionMode = remember(colorVisionModeKey) {
        app.linkpoint.viewer.theme.ColorVisionMode.fromStorageKey(colorVisionModeKey)
    }
    val systemHighContrast = rememberSystemHighContrastEnabled()
    var lastObservedHighContrast by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(systemHighContrast) {
        val previous = lastObservedHighContrast
        lastObservedHighContrast = systemHighContrast
        if (previous != null && previous != systemHighContrast) {
            PresenceGlanceWidget.pushUpdate(host.app)
            val _ = WearPresencePublisher.publishPaletteUpdate(host.app)
        }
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
        LocalTelemetryPauseController provides telemetryPauseController,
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
            crtEffectsEnabled = crtEffectsEnabled,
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
                                onKillSwitch = { host.triggerMcpKillSwitch(McpKillSwitchSource.GLOBAL_APP_OVERLAY) },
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
    val imeVisible = rememberEffectiveImeVisible()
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
    val selectSoftKeyLabel = stringResource(FeatureWorldToolsR.string.shell_soft_key_select)
    val cancelSoftKeyLabel = stringResource(FeatureSocialR.string.shell_login_cancel)
    RegisterSoftKeys(
        left = null,
        center = SoftKeyAction(
            label = selectSoftKeyLabel,
            legendOnly = true,
        ),
        right = SoftKeyAction(
            label = cancelSoftKeyLabel,
            allowDuringTextInput = true,
            onInvoke = { host.cancelLogin() },
        ),
    )
    HingeSafeOverlayFrame(
        verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
        paneContentAlignment = Alignment.Center,
        paneTestTag = "connecting_screen_hinge_pane",
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .safeAreaChromePadding()
                .padding(LocalLinkpointDensity.current.sectionSpacing * 2),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            LinkpointLogo(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .cappedFractionalWidth(fraction = 0.62f, maxWidth = 260.dp)
                    .testTag("connecting_screen_logo"),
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
                Text(stringResource(FeatureSocialR.string.shell_login_cancel))
            }
        }
    }
}

internal const val DEFAULT_SIDE_PANE_VISIBLE: Boolean = false
internal const val DEFAULT_WORLD_SPLIT_COCKPIT_ENABLED: Boolean = DEFAULT_SIDE_PANE_VISIBLE

@Composable
internal fun Main(
    host: ViewerHost,
    state: ConnectionState,
    isInPictureInPictureMode: Boolean = false,
    onFirstViewportFrameReady: () -> Unit = {},
    worldViewportOverride: (@Composable (Boolean, Boolean, () -> Unit, () -> Unit) -> Unit)? = null,
    onViewportFocusReturnNonceChanged: ((Int) -> Unit)? = null,
) {
    LocalRecompositionObserver.current?.invoke("Main")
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
    val guestHandoffState by host.guestHandoffState.collectAsStateWithLifecycle()
    val guestHandoffActive = guestHandoffState.active
    val rawNavLayout = rememberRootNavigationLayoutProjection(host)
    val navLayout = remember(rawNavLayout, guestHandoffActive) {
        if (guestHandoffActive) {
            NavigationLayoutProjection(
                compactItems = listOf(NavDestination.WORLD),
                wideItems = listOf(NavDestination.WORLD),
                pivotItems = listOf(NavDestination.WORLD),
                overflowItems = emptyList(),
            )
        } else {
            rawNavLayout
        }
    }
    var destination by rememberSaveable {
        mutableStateOf(
            resolveInitialDestination(
                initialSplitMode = initialSplitMode,
                navLayout = navLayout,
            ),
        )
    }
    var returnDestination by rememberSaveable { mutableStateOf<NavDestination?>(null) }
    var zenMode by rememberSaveable { mutableStateOf(host.layoutState.value.zen) }
    var showAppearanceSheet by rememberSaveable { mutableStateOf(false) }
    var showBalanceDialog by rememberSaveable { mutableStateOf(false) }
    var showParcelStatusSheet by rememberSaveable { mutableStateOf(false) }
    var splitPaneTab by rememberSaveable { mutableStateOf(SplitCockpitPane.CHAT) }
    var splitCockpitEnabled by rememberSaveable { mutableStateOf(DEFAULT_WORLD_SPLIT_COCKPIT_ENABLED) }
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
    val parcel by session.parcel.collectAsStateWithLifecycle()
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
        if (!guestHandoffActive) {
            destination = NavDestination.WORLD
            desktopMoreModalOpen = true
            if (moreScreen.isNullOrBlank()) {
                val _ = host.requestAppNavigation(clearMoreScreen = true)
            } else {
                val _ = host.requestAppNavigation(moreScreen = moreScreen)
            }
        }
    }

    val performUiAudio = rememberUiAudioPerformer()
    val currentPerformUiAudio by rememberUpdatedState(performUiAudio)
    val performHaptic = rememberHapticPerformer()
    val currentPerformHaptic by rememberUpdatedState(performHaptic)
    val companionWindows = rememberCompanionWindowCoordinator(
        host = host,
        windowClass = windowClass,
        guestHandoffActive = guestHandoffActive,
        isDesktopFloatersMode = isDesktopFloatersMode,
        desktopMoreModalOpen = desktopMoreModalOpen,
        onDismissDesktopMoreModal = dismissDesktopMoreModal,
        zenMode = zenMode,
        splitCockpitEnabled = splitCockpitEnabled,
        splitPaneTab = splitPaneTab,
        onUpdateSplitWorkspace = { enabled, pane, pinWorld ->
            if (pinWorld) destination = NavDestination.WORLD
            if (enabled != null) splitCockpitEnabled = enabled
            if (pane != null) {
                zenMode = false
                splitPaneTab = pane
                splitCockpitFocusNonce++
            } else if (pinWorld) {
                zenMode = false
            }
        },
    )
    val openDesktopFloater = companionWindows.openDesktopFloater

    val applyProgrammaticNavigation: (NavDestination, Pair<Long, String?>?) -> Unit =
        { target, pendingMore ->
            if (guestHandoffActive) {
                destination = NavDestination.WORLD
            } else {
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
        }

    val openSettingsDestination: (String?, Boolean) -> Unit =
        { targetKey, preserveReturnDestinationFromWorld ->
            if (!guestHandoffActive) {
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
        }

    val applyDeepLinkNavigation: (DeepLinkNavResult) -> Unit = { nav ->
        if (!guestHandoffActive) {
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
    }
    GuestHandoffResetEffect(guestHandoffActive, host) {
        destination = NavDestination.WORLD
        returnDestination = null
        showAppearanceSheet = false
        showBalanceDialog = false
        desktopMoreModalOpen = false
        splitCockpitEnabled = false
        sidePaneVisible = false
    }
    RootMainNavigationEffects(
        host = host,
        session = session,
        snack = snack,
        destination = destination,
        returnDestination = returnDestination,
        splitCockpitAvailable = splitCockpitAvailable,
        desktopFloatersModeActive = desktopFloatersModeActive,
        onSetDestination = { destination = it },
        onSetReturnDestination = { returnDestination = it },
        onSetZenMode = { zenMode = it },
        onApplyDeepLinkNavigation = applyDeepLinkNavigation,
        onApplyProgrammaticNavigation = applyProgrammaticNavigation,
        onDockBackCompanionPane = companionWindows.dockBackPane,
    )

    val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
    val hideLocation = LocalDisplayPrivacyPolicy.current.hideLocation
    val regionTitle =
        if (hideLocation) {
            stringResource(UiComponentsR.string.shell_root_location_hidden)
        } else {
            region?.name ?: when (state) {
                ConnectionState.CONNECTED -> "—"
                ConnectionState.RECONNECTING -> stringResource(R.string.shell_root_reconnecting)
                else -> stringResource(R.string.shell_root_connecting)
            }
        }
    val formattedTitle = if (layout.uppercaseHeaders) regionTitle.uppercase() else regionTitle
    val residentSubtitle = session.selfName.orEmpty()
    val parcelStatusSnapshot =
        remember(region, parcel, hideLocation, state) {
            ParcelStatusSnapshot.from(
                region = region,
                parcel = parcel,
                agentPosition = null,
                hideLocation = hideLocation,
                isConnected = state == ConnectionState.CONNECTED,
            )
        }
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

    // movableContentOf moves the live WorldScreen (and its active 3D WorldRenderEngine) seamlessly
    // across all 12 destination swaps, split-cockpit toggles, layout packs, and rotations!
    // Render backend swaps (Filament <-> OpenGL ES) happen in-place inside WorldScreen so camera
    // pose, flight state, HUD layout, and open tools survive backend switches.
    val camHudBridge = remember(host) { DesktopCameraHudOverlayBridge() }
    val dockedToolBridge = remember(host) { DesktopDockedToolOverlayBridge() }
    var hud2dEditLayoutMode by remember(host) { mutableStateOf(false) }
    var suppressWorldFloatingOverlays by remember(host) { mutableStateOf(false) }
    val worldViewportFocusController = remember(host, worldViewportOverride) { MovableFocusController(initialKey = null) }
    val worldViewportNestedFocusCoordinator = remember(host, worldViewportOverride) { NestedMovableFocusCoordinator() }
    val worldViewport =
        remember(host, worldViewportOverride) {
            movableContentOf { isWorldVisible: Boolean, isZen: Boolean, toggleZen: () -> Unit, focusChat: () -> Unit ->
                WorldViewportFocusPreservingSlot(
                    isWorldVisible = isWorldVisible,
                    focusController = worldViewportFocusController,
                    nestedFocusCoordinator = worldViewportNestedFocusCoordinator,
                ) {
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
                            onOpenGraphicsSettings = { openSettingsDestination(null, true) },
                            onOpenHudLayoutSettings = { openSettingsDestination(SETTINGS_HUD_OVERLAY_LAYOUT_PANEL_KEY, true) },
                            onOpenMoreDestination = { moreScreen ->
                                if (currentDesktopFloatersMode) {
                                    val floaterId = resolveDesktopFloaterPanelIdForMoreScreen(moreScreen)
                                    if (floaterId != null) openDesktopFloater(floaterId) else openDesktopMoreModal(moreScreen)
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
                            onOpenDockedPane = companionWindows.openDockedPane,
                            onOpenDesktopFloater = openDesktopFloater,
                            onToggleDesktopFloater = { floaterId ->
                                if (desktopMoreModalOpen) dismissDesktopMoreModal()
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
                            onHud2dEditLayoutModeChanged = { active -> hud2dEditLayoutMode = active },
                            onSuppressWorldFloatingOverlaysChanged = { suppressWorldFloatingOverlays = it },
                        )
                    }
                }
            }
        }

    val handleSelectDestination: (NavDestination) -> Unit = { tapped ->
        if (guestHandoffActive && tapped != NavDestination.WORLD) {
            destination = NavDestination.WORLD
        } else if (!companionWindows.tryFocusPoppedOutDestination(tapped)) {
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
    val shellActivePeopleHubTab by host.activePeopleHubTab.collectAsStateWithLifecycle()
    val hasOpenModal = showAppearanceSheet ||
        showBalanceDialog ||
        showParcelStatusSheet ||
        inventoryShareTarget != null ||
        abuseReportTarget != null ||
        teleportSession != null ||
        (desktopMoreModalOpen && desktopFloatersModeActive)
    val hasOpenModalState = rememberUpdatedState(hasOpenModal)
    val shortcutTextInputFocused by host.worldInput.textInputFocusedState.collectAsStateWithLifecycle()
    val hasOpenWorldOverlay by host.worldInput.overlayOpenState.collectAsStateWithLifecycle()

    val isPersistentRadarMapPaneVisible: (NavDestination, RootPostRailSplitState) -> Boolean =
        { targetDestination, postRailSplitState ->
            isPersistentRadarMapPaneVisible(
                destination = targetDestination,
                postRailSplitState = postRailSplitState,
                sidePaneVisible = sidePaneVisible,
                activeMoreSubscreen = shellActiveMore,
                activePeopleHubTab = shellActivePeopleHubTab,
            )
        }

    val cyclePersistentSidePane: (NavDestination, Boolean) -> Unit = { targetDestination, reverse ->
        val next = cyclePersistentSidePane(
            destination = targetDestination,
            paneMode = persistentSidePaneMode,
            explicitSidePaneModeDestination = explicitSidePaneModeDestination,
            reverse = reverse,
            activeMoreSubscreen = shellActiveMore,
            activePeopleHubTab = shellActivePeopleHubTab,
        )
        if (next.paneMode != persistentSidePaneMode) {
            persistentSidePaneMode = next.paneMode
        }
        if (next.explicitSidePaneModeDestination != explicitSidePaneModeDestination) {
            explicitSidePaneModeDestination = next.explicitSidePaneModeDestination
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
        if (!guestHandoffActive) {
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
                snackbarHostState = snack,
            )
        }
    }

    var dismissedTopOverlayRestartId by rememberSaveable { mutableStateOf<String?>(null) }
    val handleShellPreviewKeyEvent: (KeyEvent) -> Boolean = { keyEvent ->
        val persistentRadarMapVisible = isPersistentRadarMapPaneVisible(destination, activePostRailSplitState)
        val currentPrivacyShield = host.privacyShieldState.value
        val hasActiveTopOverlay = !isInPictureInPictureMode && hasActiveTopOverlayItem(
            host = host,
            privacyShield = currentPrivacyShield,
            dismissedRestartId = dismissedTopOverlayRestartId,
        )
        dispatchRootPreviewKeyEvent(
            key = keyEvent.key,
            type = keyEvent.type,
            isCtrlPressed = keyEvent.isCtrlPressed,
            isShiftPressed = keyEvent.isShiftPressed,
            isAltPressed = keyEvent.isAltPressed,
            isMetaPressed = keyEvent.isMetaPressed,
            textInputFocused = host.worldInput.textInputFocused,
            hasOpenModal = hasOpenModalState.value,
            hasOpenWorldOverlay = host.worldInput.overlayOpen,
            isPersistentRadarMapVisible = persistentRadarMapVisible,
            floaters = buildDesktopFloatersFromLayout(host.layoutState.value),
            isDesktopFloatersMode = isDesktopFloatersMode(),
            isDesktopModeEnabled = isDesktopMenuBarActive(),
            repeatCount = keyEvent.nativeKeyEvent.repeatCount,
            hasActiveTopOverlay = hasActiveTopOverlay,
            performUiAudio = currentPerformUiAudio,
            onCyclePersistentPane = { cyclePersistentSidePane(destination, false) },
            onDispatchDesktopMenuAction = dispatchDesktopMenuAction,
            onDismissTopOverlay = {
                dismissTopmostOverlayItem(
                    host = host,
                    privacyShield = currentPrivacyShield,
                    dismissedRestartId = dismissedTopOverlayRestartId,
                    onDismissRestartId = { dismissedTopOverlayRestartId = it },
                )
            },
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

    val destinationBadges = rememberShellDestinationBadges(session = session)
    val currentNavLayoutState = rememberUpdatedState(navLayout)
    val currentDestinationBadgesState = rememberUpdatedState(destinationBadges)
    val currentHandleSelectDestinationState = rememberUpdatedState(handleSelectDestination)
    // movableContentOf preserves each screen's internal state — and keeps WorldScreen's
    // Filament WorldRenderer alive — across ANY layout pack swap or orientation change!
    val activeContent =
        remember(host) {
            movableContentOf { currentDestination: NavDestination, isZen: Boolean, toggleZen: () -> Unit ->
                RootMainActiveContent(
                    host = host,
                    currentDestination = currentDestination,
                    isZen = isZen,
                    toggleZen = toggleZen,
                    snack = snack,
                    desktopFloatersEnabled = desktopFloatersEnabled,
                    pocketModeEnabled = pocketModeEnabled,
                    worldVisited = worldVisited,
                    keepWorldInBackground = keepWorldInBackground,
                    appInForeground = appInForeground,
                    backgroundWorldTeardownActive = backgroundWorldTeardownActive,
                    splitCockpitEnabled = splitCockpitEnabled,
                    splitPaneTab = splitPaneTab,
                    splitCockpitFocusNonce = splitCockpitFocusNonce,
                    returnDestination = returnDestination,
                    desktopMoreModalOpen = desktopMoreModalOpen,
                    desktopFloaterFocusRequestNonce = desktopFloaterFocusRequestNonce,
                    hud2dEditLayoutMode = hud2dEditLayoutMode,
                    camHudBridge = camHudBridge,
                    dockedToolBridge = dockedToolBridge,
                    persistentSidePaneMode = persistentSidePaneMode,
                    explicitSidePaneModeDestination = explicitSidePaneModeDestination,
                    sidePaneVisible = sidePaneVisible,
                    splitSelectionState = splitSelectionState,
                    activePostRailSplitState = activePostRailSplitState,
                    hasOpenModalState = hasOpenModalState,
                    shellActiveMoreState = shellActiveMoreState,
                    currentNavLayoutState = currentNavLayoutState,
                    currentDestinationBadgesState = currentDestinationBadgesState,
                    currentHandleSelectDestinationState = currentHandleSelectDestinationState,
                    worldViewport = worldViewport,
                    worldViewportFocusController = worldViewportFocusController,
                    onUpdatePostRailSplitState = { activePostRailSplitState = it },
                    onUpdateSplitCockpitAvailable = { splitCockpitAvailable = it },
                    onUpdateDesktopFloatersModeActive = { desktopFloatersModeActive = it },
                    onDesktopFloaterFocusChanged = { desktopFloaterFocused = it },
                    onDesktopModalOverlayOpenChanged = { desktopModalOverlayOpen = it },
                    onDismissDesktopMoreModal = dismissDesktopMoreModal,
                    onReturnFocusToViewport = returnFocusToViewport,
                    onSelectSplitPaneTab = { pane -> if (!companionWindows.tryFocusPoppedOutPane(pane)) splitPaneTab = pane },
                    onOpenDockedPane = companionWindows.openDockedPane,
                    onSetSplitCockpitEnabled = { splitCockpitEnabled = it },
                    onSetDestination = { destination = it },
                    onSetReturnDestination = { returnDestination = it },
                    onSetPersistentSidePaneMode = { persistentSidePaneMode = it },
                    onSetExplicitSidePaneModeDestination = { explicitSidePaneModeDestination = it },
                    onToggleSidePaneVisible = { sidePaneVisible = !sidePaneVisible },
                    onApplyProgrammaticNavigation = applyProgrammaticNavigation,
                    onOpenSettingsDestination = openSettingsDestination,
                    onPopOutPane = companionWindows.popOutPane,
                )
            }
        }

    val zenBackPreviewState = rememberPredictiveBackPreviewState()
    val zenReducedMotion = rememberReducedMotionEnabled()
    RootMainSnackbarEffects(host = host, snack = snack)

    val worldSnackbarBottomClearanceState = remember {
        app.linkpoint.viewer.ui.components.WorldSnackbarBottomClearanceState()
    }
    LaunchedEffect(destination) {
        if (destination != NavDestination.WORLD) {
            worldSnackbarBottomClearanceState.clearanceDp = 0.dp
        }
    }

    val isBookSplitCollapsed = resolveRootBookSplitCollapsed(
        destination = destination,
        splitCockpitEnabled = splitCockpitEnabled,
        sidePaneVisible = sidePaneVisible,
        pocketModeEnabled = pocketModeEnabled,
        zenMode = zenMode,
    )

    CompositionLocalProvider(
        LocalSnackbarHostState provides snack,
        LocalBookSplitCollapsed provides isBookSplitCollapsed,
        app.linkpoint.viewer.ui.components.LocalWorldSnackbarBottomClearanceState provides worldSnackbarBottomClearanceState,
        LocalWorldInputController provides (LocalWorldInputController.current ?: host.worldInput),
        app.linkpoint.viewer.ui.components.LocalAvatarNamesFlow provides host.session.avatarNames,
        app.linkpoint.viewer.ui.components.LocalRequestAgentNames provides host.session::requestAvatarNames,
    ) {
        RootZenPredictiveBackHandler(
            enabled = zenMode && destination == NavDestination.WORLD,
            reducedMotion = zenReducedMotion,
            zenBackPreviewState = zenBackPreviewState,
            onExitZen = { zenMode = false },
        )

        var shellTopOverlayInsetDp by remember { mutableStateOf(0.dp) }
        var shellTopLeadingClearance by remember { mutableStateOf(ShellTopLeadingClearance.Zero) }
        var shellTopCenterClearance by remember { mutableStateOf(ShellTopCenterClearance.Zero) }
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
                worldViewportFocusController.onTransitionKey(WorldViewportHostBranch.PIP)
                worldViewport(true, true, { zenMode = false }) {
                    destination = resolveWorldViewportExitDestination(navLayout = navLayout)
                }
            } else if (zenMode && destination == NavDestination.WORLD) {
                RootMainZenShellHost(
                    host = host,
                    snack = snack,
                    destination = destination,
                    formattedTitle = formattedTitle,
                    navLayout = navLayout,
                    zenBackPreviewState = zenBackPreviewState,
                    zenReducedMotion = zenReducedMotion,
                    onExitZenMode = { zenMode = false },
                    activeContent = activeContent,
                )
            } else {
                RootMainChromeShellHost(
                    host = host,
                    state = state,
                    destination = destination,
                    zenMode = zenMode,
                    formattedTitle = formattedTitle,
                    residentSubtitle = residentSubtitle,
                    parcelStatus = parcelStatusSnapshot,
                    balanceText = balanceText,
                    hideLocation = hideLocation,
                    snack = snack,
                    navLayout = navLayout,
                    destinationBadges = destinationBadges,
                    desktopFloatersEnabled = desktopFloatersEnabled,
                    pocketModeEnabled = pocketModeEnabled,
                    splitCockpitAvailable = splitCockpitAvailable,
                    splitCockpitEnabled = splitCockpitEnabled,
                    splitPaneTab = splitPaneTab,
                    activePostRailSplitState = activePostRailSplitState,
                    desktopCameraHudVisible = desktopCameraHudVisible,
                    shortcutTextInputFocused = shortcutTextInputFocused,
                    hasOpenModal = hasOpenModal,
                    hasOpenModalState = hasOpenModalState,
                    hasOpenWorldOverlay = hasOpenWorldOverlay,
                    suppressWorldFloatingOverlays = suppressWorldFloatingOverlays,
                    desktopMenuBarActivationNonce = desktopMenuBarActivationNonce,
                    subscreenHeaderController = subscreenHeaderController,
                    onSetDesktopTaskbarActive = { desktopTaskbarActive = it },
                    onSetDesktopShellActive = { desktopShellActive = it },
                    onSetShellTopOverlayInsetDp = { shellTopOverlayInsetDp = it },
                    onSetShellTopLeadingClearance = { shellTopLeadingClearance = it },
                    onSetShellTopCenterClearance = { shellTopCenterClearance = it },
                    onOpenBalanceDialog = { showBalanceDialog = true },
                    onOpenAppearanceSheet = { showAppearanceSheet = true },
                    onOpenParcelStatusSheet = { showParcelStatusSheet = true },
                    onSelectDestination = handleSelectDestination,
                    onOpenSettingsDestination = openSettingsDestination,
                    onToggleDesktopFloater = toggleDesktopFloater,
                    onClickDesktopFloaterPill = clickDesktopFloaterPill,
                    onDispatchDesktopMenuAction = dispatchDesktopMenuAction,
                    onHandleShellPreviewKeyEvent = handleShellPreviewKeyEvent,
                    onReturnFocusToViewport = returnFocusToViewport,
                    onFocusTopFloater = { desktopFloaterFocusRequestNonce++ },
                    onToggleZenMode = { zenMode = !zenMode },
                    activeContent = activeContent,
                )
            }
            if (!isInPictureInPictureMode) {
                RootMainTopOverlayHost(
                    host = host,
                    privacyShield = privacyShield,
                    zenMode = zenMode,
                    shellTopOverlayInsetDp = shellTopOverlayInsetDp,
                    shellTopLeadingClearance = shellTopLeadingClearance,
                    shellTopCenterClearance = shellTopCenterClearance,
                    dismissedRestartId = dismissedTopOverlayRestartId,
                    onDismissRestartId = { dismissedTopOverlayRestartId = it },
                    onOpenOptions = resolveTopOverlayOpenOptions(
                        zenMode = zenMode,
                        destination = destination,
                        onSelectMore = { handleSelectDestination(NavDestination.MORE) },
                        onOpenAppearanceSheet = { showAppearanceSheet = true },
                    ),
                )
            }
        }

        RootMainGlobalModalOverlays(
            host = host,
            snack = snack,
            isInPictureInPictureMode = isInPictureInPictureMode,
            destination = destination,
            showAppearanceSheet = showAppearanceSheet,
            showBalanceDialog = showBalanceDialog,
            showParcelStatusSheet = showParcelStatusSheet,
            parcelStatus = parcelStatusSnapshot,
            abuseReportTarget = abuseReportTarget,
            inventoryShareTarget = inventoryShareTarget,
            onDismissAppearanceSheet = { showAppearanceSheet = false },
            onDismissBalanceDialog = { showBalanceDialog = false },
            onDismissParcelStatusSheet = { showParcelStatusSheet = false },
            onSelectDestination = handleSelectDestination,
            onOpenSettingsDestination = openSettingsDestination,
        )
    }
}

private fun resolveTopOverlayOpenOptions(
    zenMode: Boolean,
    destination: NavDestination,
    onSelectMore: () -> Unit,
    onOpenAppearanceSheet: () -> Unit,
): (() -> Unit)? = if (!zenMode) {
    {
        if (destination != NavDestination.MORE) {
            onSelectMore()
        } else {
            onOpenAppearanceSheet()
        }
    }
} else {
    null
}

@Composable
private fun RootZenPredictiveBackHandler(
    enabled: Boolean,
    reducedMotion: Boolean,
    zenBackPreviewState: PredictiveBackPreviewState,
    onExitZen: () -> Unit,
) {
    AudioPredictiveBackHandler(
        enabled = enabled,
        onProgress = { event ->
            zenBackPreviewState.onEvent(
                event = event,
                reducedMotion = reducedMotion,
            )
        },
        onCancel = {
            zenBackPreviewState.onCancelled(reducedMotion = reducedMotion)
        },
        onCommit = {
            onExitZen()
            zenBackPreviewState.onCompleted()
        },
    )
}

/**
 * Resolves whether the active root split host has collapsed its secondary pane, allowing outer
 * `BOOK` shell chrome to unclamp to full width on non-occluding flexible foldables while staying
 * bounded to the leading half-pane on occluding hinges.
 */
internal fun resolveRootBookSplitCollapsed(
    destination: NavDestination,
    splitCockpitEnabled: Boolean,
    sidePaneVisible: Boolean,
    pocketModeEnabled: Boolean,
    zenMode: Boolean,
): Boolean = if (destination == NavDestination.WORLD) {
    pocketModeEnabled || zenMode || !splitCockpitEnabled
} else {
    !sidePaneVisible
}

@Composable
private fun WorldViewportFocusPreservingSlot(
    isWorldVisible: Boolean,
    focusController: MovableFocusController,
    nestedFocusCoordinator: NestedMovableFocusCoordinator,
    content: @Composable () -> Unit,
) {
    val deferWorldFocusRestore = !isWorldVisible || nestedFocusCoordinator.activeInnerRestoreCount > 0
    focusController.onDeferRestore(deferWorldFocusRestore)
    CompositionLocalProvider(
        LocalNestedMovableFocusCoordinator provides nestedFocusCoordinator,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .movableFocusPreserving(
                    controller = focusController,
                    deferRestore = deferWorldFocusRestore,
                ),
        ) {
            content()
        }
    }
}
