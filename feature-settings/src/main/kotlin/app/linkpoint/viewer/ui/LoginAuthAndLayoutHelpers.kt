package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.diagnostics.BugReport
import app.linkpoint.core.diagnostics.BugReportSeverity
import app.linkpoint.core.login.DestinationKind
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.GridHealthProbeResult
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.net.AutoReconnectState
import app.linkpoint.core.tools.PairingPayload
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.DisconnectNotice
import app.linkpoint.viewer.LocalGridStatus
import app.linkpoint.viewer.LoginUi
import app.linkpoint.viewer.PendingInboundTextShare
import app.linkpoint.viewer.PendingInboundUpload
import app.linkpoint.viewer.PendingShortcutAction
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.hasSavedPassword
import app.linkpoint.viewer.data.loadCachedFavoriteLandmarks
import app.linkpoint.viewer.data.savedPassword
import app.linkpoint.viewer.data.tosAccepted
import app.linkpoint.viewer.security.BiometricAuthResult
import app.linkpoint.viewer.security.BiometricGate
import app.linkpoint.viewer.security.BiometricGatePolicy
import app.linkpoint.viewer.security.BiometricUnlockFailureReason
import app.linkpoint.viewer.security.BiometricUnlockFeedback
import app.linkpoint.viewer.security.BiometricUnlockFeedbackPolicy
import app.linkpoint.viewer.security.BiometricUnlockOutcome
import app.linkpoint.viewer.security.CredentialGetResult
import app.linkpoint.viewer.security.GateDecision
import app.linkpoint.viewer.security.LoginCredentialCodec
import app.linkpoint.viewer.security.ResolvedCredentialIdentity
import app.linkpoint.viewer.security.findActivity
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalCrtEffectsEnabled
import app.linkpoint.viewer.theme.LocalLargeTypeEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LoginHeaderStyle
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.XmbSilkWaveBackdrop
import app.linkpoint.viewer.ui.components.effectiveResponsiveMaxWidth
import app.linkpoint.viewer.ui.components.rememberMovableSlot
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.requestFocusSafely
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import app.linkpoint.feature.settings.R as FeatureSettingsR

fun countAffectedSavedAccountsForCustomGrid(
    grid: Grid,
    customGrids: List<Grid>,
    savedAccounts: List<SavedAccountProfile>,
): Int = Prefs.countAffectedSavedAccountsForCustomGrid(grid, customGrids, savedAccounts)

fun launchCredentialManagerLogin(
    host: ViewerHost,
    context: android.content.Context,
    scope: kotlinx.coroutines.CoroutineScope,
    working: Boolean,
    credentialManagerLoading: Boolean,
    grid: Grid,
    gridKey: String,
    customGrids: List<Grid>,
    customStartMode: Boolean,
    start: String,
    isAutoPrompt: Boolean,
    onLoadingChange: (Boolean) -> Unit,
    onSuccess: (ResolvedCredentialIdentity, String, Boolean) -> Unit,
) {
    if (!working && !credentialManagerLoading && grid.kind == DestinationKind.LINDEN_GRID) {
        val activity = context.findActivity()
        if (activity != null) {
            onLoadingChange(true)
            scope.launch {
                try {
                    when (val result = host.credentialGateway.getPasswordCredential(activity)) {
                        is CredentialGetResult.Success -> {
                            val resolved = LoginCredentialCodec.parseIdentifier(
                                rawId = result.id,
                                fallbackGridKey = gridKey,
                                availableGrids = customGrids,
                            )
                            val resetStart =
                                gridKey != resolved.gridKey && !customStartMode && start.startsWith("uri:", ignoreCase = true)
                            onSuccess(resolved, result.password, resetStart)
                        }

                        CredentialGetResult.Cancelled -> {
                            host.markCredentialPromptDismissed()
                        }

                        CredentialGetResult.NoCredential,
                        CredentialGetResult.Unsupported,
                        is CredentialGetResult.Failed,
                        -> {
                            if (isAutoPrompt) {
                                host.markCredentialAutoPromptAttempted()
                            }
                        }
                    }
                } finally {
                    onLoadingChange(false)
                }
            }
        }
    }
}

fun requestPasswordFocusSafely(focusRequester: FocusRequester) {
    val _ = focusRequester.requestFocusSafely()
}

fun autoLoginFromOfflineHub(
    host: ViewerHost,
    residentName: String,
    startLocationUri: String,
    outcome: OfflineHubConnectOutcome,
    rememberMe: Boolean,
    savePassword: Boolean,
) {
    host.login(
        outcome.targetGrid,
        residentName,
        outcome.resolvedPassword,
        rememberMe,
        startLocationUri,
        "",
        savePassword,
        outcome.effectiveTos,
    )
}

fun formatBiometricUnlockErrorUiText(
    outcome: BiometricUnlockOutcome,
    errorCode: Int?,
): UiText? = when (outcome) {
    BiometricUnlockOutcome.UNLOCKED -> null

    BiometricUnlockOutcome.NOT_FOUND ->
        UiText.StringResource(FeatureSettingsR.string.shell_login_biometric_not_found)

    BiometricUnlockOutcome.CANCELLED ->
        UiText.StringResource(FeatureSettingsR.string.shell_login_biometric_cancelled)

    BiometricUnlockOutcome.UNAVAILABLE ->
        UiText.StringResource(FeatureSettingsR.string.shell_login_biometric_unavailable)

    // Vendor errString is unlocalized system text; show the localized
    // reason category for the error code instead (c726 audit item 4).
    BiometricUnlockOutcome.FAILED -> UiText.StringResource(
        FeatureSettingsR.string.shell_login_biometric_failed,
        UiText.StringResource(
            when (BiometricGatePolicy.failureReasonFor(errorCode)) {
                BiometricUnlockFailureReason.LOCKOUT ->
                    FeatureSettingsR.string.shell_login_biometric_failed_lockout

                BiometricUnlockFailureReason.TIMEOUT ->
                    FeatureSettingsR.string.shell_login_biometric_failed_timeout

                BiometricUnlockFailureReason.HARDWARE_UNAVAILABLE ->
                    FeatureSettingsR.string.shell_login_biometric_failed_hardware

                BiometricUnlockFailureReason.GENERIC ->
                    FeatureSettingsR.string.shell_login_biometric_failed_generic
            },
        ),
    )
}

fun formatBiometricUnlockErrorMessage(
    context: android.content.Context,
    outcome: BiometricUnlockOutcome,
    errorCode: Int?,
): String? = formatBiometricUnlockErrorUiText(outcome, errorCode)?.asString(context)

fun launchSavedAccountUnlock(
    prefs: Prefs,
    context: android.content.Context,
    biometricAccountUnlockEnabled: Boolean,
    targetGridKey: String,
    targetName: String,
    onOutcome: (BiometricUnlockOutcome, Int?) -> Unit,
    onUnlocked: (targetKey: String, storedPassword: String) -> Unit,
) {
    val targetKey = "$targetGridKey|$targetName"
    val hasStored = prefs.hasSavedPassword(targetGridKey, targetName)
    val decision = BiometricGatePolicy.evaluateSavedAccountGate(
        enabled = biometricAccountUnlockEnabled,
        hasSavedCredential = hasStored,
        capability = BiometricGate.capability(context),
    )
    when (decision) {
        is GateDecision.FallbackUnavailable -> onOutcome(BiometricUnlockOutcome.UNAVAILABLE, null)

        GateDecision.BlockedByGuestHandoff -> onOutcome(BiometricUnlockOutcome.CANCELLED, null)

        GateDecision.AllowDirectly -> {
            val stored = prefs.savedPassword(targetGridKey, targetName)
            if (stored.isNotEmpty()) {
                onUnlocked(targetKey, stored)
            } else if (hasStored) {
                onOutcome(BiometricUnlockOutcome.NOT_FOUND, null)
            }
        }

        GateDecision.RequirePrompt -> {
            BiometricGate.authenticate(
                context = context,
                title = context.getString(FeatureSettingsR.string.shell_login_biometric_title),
                subtitle = context.getString(FeatureSettingsR.string.shell_login_biometric_subtitle, targetName),
            ) { authResult ->
                val stored = prefs.savedPassword(targetGridKey, targetName)
                val outcome = BiometricUnlockFeedbackPolicy.outcomeFor(
                    authResult,
                    storedPasswordFound = stored.isNotEmpty(),
                )
                if (outcome == BiometricUnlockOutcome.UNLOCKED) {
                    onUnlocked(targetKey, stored)
                } else {
                    onOutcome(
                        outcome,
                        (authResult as? BiometricAuthResult.Failed)?.errorCode,
                    )
                }
            }
        }
    }
}

data class StartupOverlayBackTransition(
    val nextOverlay: StartupOverlay,
    val clearOpenedDiagnosticsDirectly: Boolean = false,
    val clearOpenedFromDeveloperSettings: Boolean = false,
)

fun resolveStartupOverlayBackTransition(
    current: StartupOverlay,
    openedDiagnosticsDirectly: Boolean,
    openedFromDeveloperSettings: Boolean,
): StartupOverlayBackTransition = when (current) {
    StartupOverlay.DIAGNOSTICS -> when {
        openedDiagnosticsDirectly -> StartupOverlayBackTransition(
            nextOverlay = StartupOverlay.NONE,
            clearOpenedDiagnosticsDirectly = true,
        )

        openedFromDeveloperSettings -> StartupOverlayBackTransition(
            nextOverlay = StartupOverlay.DEVELOPER_SETTINGS,
            clearOpenedFromDeveloperSettings = true,
        )

        else -> StartupOverlayBackTransition(StartupOverlay.SETTINGS)
    }

    StartupOverlay.MCP_AGENT -> if (openedFromDeveloperSettings) {
        StartupOverlayBackTransition(
            nextOverlay = StartupOverlay.DEVELOPER_SETTINGS,
            clearOpenedFromDeveloperSettings = true,
        )
    } else {
        StartupOverlayBackTransition(StartupOverlay.NONE)
    }

    StartupOverlay.DEBUG_SETTINGS -> StartupOverlayBackTransition(StartupOverlay.DEVELOPER_SETTINGS)

    StartupOverlay.CONTROLS, StartupOverlay.DEVELOPER_SETTINGS, StartupOverlay.SOUND -> StartupOverlayBackTransition(StartupOverlay.SETTINGS)

    StartupOverlay.SETTINGS, StartupOverlay.OFFLINE_HUB, StartupOverlay.OFFLINE_BUILD_STUDIO -> StartupOverlayBackTransition(StartupOverlay.NONE)

    StartupOverlay.NONE -> StartupOverlayBackTransition(StartupOverlay.NONE)
}

/**
 * Returns `true` when the book-posture login top bar should wrap onto multiple rows,
 * delegating to [shouldWrapLoginTopBar] with the leading pane width (or fallback width
 * when the hinge span is unavailable) and effective font scale.
 */
fun shouldWrapBookLoginTopBar(
    leadingPaneWidthDp: Dp?,
    fallbackLeadingPaneWidthDp: Dp,
    effectiveFontScale: Float,
): Boolean = shouldWrapLoginTopBar(
    containerWidth = leadingPaneWidthDp ?: fallbackLeadingPaneWidthDp,
    effectiveFontScale = effectiveFontScale,
)

/**
 * Preserves the pre-IME window height while the software keyboard is open so temporary
 * IME-driven height reductions across `480dp` ([COMPACT_HEIGHT_MIN_DP]) do not flip
 * [LoginResponsiveLayout] between wide `Row` and compact `Column` branches and detach focus.
 */
fun resolveStableLoginWindowHeightDp(
    liveWindowHeightDp: Float,
    preImeWindowHeightDp: Float,
    imeVisible: Boolean,
): Float = if (imeVisible && preImeWindowHeightDp > 0f) {
    maxOf(liveWindowHeightDp, preImeWindowHeightDp)
} else {
    liveWindowHeightDp
}

@Composable
fun LoginResponsiveLayout(
    host: ViewerHost,
    grid: Grid,
    selectedDest: SlurlDestination?,
    paletteKey: String,
    layoutKey: String,
    appLanguageTag: String,
    compactPane: CompactLoginPane,
    savedReports: List<BugReport>,
    loginFormCard: @Composable (Modifier) -> Unit,
    onOpenLanguagePicker: () -> Unit,
    onOpenAppearance: () -> Unit,
    onOpenSettings: () -> Unit,
    onCompactPaneChange: (CompactLoginPane) -> Unit,
    onSelectSplashDestination: (SlurlDestination, Boolean) -> Unit,
    onClearSplashDestination: () -> Unit,
    onOpenCrashDiagnostics: () -> Unit,
) {
    val layout = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val crtEnabled = LocalCrtEffectsEnabled.current
    val cs = MaterialTheme.colorScheme
    val posture = LocalWindowPosture.current
    val windowLayoutClass = LocalWindowLayoutClass.current
    val windowHeightDp = windowLayoutClass.heightDp
    val imeVisible = rememberEffectiveImeVisible()
    var containerOriginInWindow by remember { mutableStateOf(Offset.Zero) }
    val savedCrashCount = savedReports.count {
        it.severity == BugReportSeverity.FATAL_CRASH || it.severity == BugReportSeverity.NATIVE_OR_ANR
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.background),
    ) {
        if (layout.navChrome == NavChrome.PSP_XMB) {
            XmbSilkWaveBackdrop(modifier = Modifier.fillMaxSize())
        }
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .safeAreaChromePadding()
                .imePadding()
                .onGloballyPositioned { coords ->
                    containerOriginInWindow = coords.positionInWindow()
                },
        ) {
            val preImeWindowHeightDp = remember(maxWidth) { floatArrayOf(windowHeightDp) }
            if (!imeVisible) {
                preImeWindowHeightDp[0] = windowHeightDp
            }
            val stableWindowHeightDp = resolveStableLoginWindowHeightDp(
                liveWindowHeightDp = windowHeightDp,
                preImeWindowHeightDp = preImeWindowHeightDp[0],
                imeVisible = imeVisible,
            )
            val effectiveScale = currentEffectiveFontScale()
            val loginWindowClass = classifyLinkpointWindowClass(
                widthDp = maxWidth.value,
                heightDp = stableWindowHeightDp,
                posture = posture,
                fontScale = effectiveScale,
                largeTypeEnabled = LocalLargeTypeEnabled.current,
            )
            val splitMode = loginWindowClass.splitMode
            val wideLayout = loginWindowClass.allowLoginSplit &&
                (
                    splitMode == SplitCockpitMode.WIDE_HORIZONTAL ||
                        splitMode == SplitCockpitMode.PORTRAIT_STACKED ||
                        splitMode == SplitCockpitMode.DESKTOP_FLOATERS
                    )
            val isCompactWideLogin = wideLayout && maxWidth.value < WIDE_SPLIT_MIN_WIDTH_DP
            val wrapTopBar = shouldWrapLoginTopBar(
                containerWidth = maxWidth,
                effectiveFontScale = effectiveScale,
            )
            val wideContentMaxWidth = effectiveResponsiveMaxWidth(
                maxWidth = LOGIN_WIDE_MAX_WIDTH,
                lookMeasure = look.measure,
                respectLookMeasure = false,
            )
            val compactContentMaxWidth = effectiveResponsiveMaxWidth(
                maxWidth = LOGIN_COMPACT_MAX_WIDTH,
                lookMeasure = look.measure,
            )
            val supportsGridSplash = grid.kind != DestinationKind.LINKPOINT_WORLD
            LaunchedEffect(supportsGridSplash) {
                if (!supportsGridSplash) {
                    onCompactPaneChange(CompactLoginPane.SIGN_IN)
                }
            }

            val savedCrashButton: @Composable (Dp) -> Unit = { buttonMaxWidth ->
                if (savedCrashCount > 0) {
                    val bugReportCd = stringResource(FeatureSettingsR.string.shell_login_send_bug_report_cd)
                    Spacer(Modifier.height(LocalLinkpointDensity.current.listSpacing))
                    ThemedButton(
                        onClick = onOpenCrashDiagnostics,
                        modifier = Modifier
                            .widthIn(min = 200.dp.coerceAtMost(buttonMaxWidth), max = buttonMaxWidth)
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics { contentDescription = bugReportCd }
                            .testTag("login_send_bug_report_button"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Icon(LinkpointIcons.System.BugReport, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                        Text(
                            text = viewerPluralStringResource(
                                "shell_login_send_bug_report_saved",
                                "Send bug report (%1\$d saved)",
                                "Send bug report (%1\$d saved)",
                                savedCrashCount,
                                savedCrashCount,
                            ),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }

            val primaryScrollState = rememberScrollState()
            val secondaryScrollState = rememberScrollState()
            val isBookTwoPane = splitMode == SplitCockpitMode.BOOK && supportsGridSplash
            val isBookFormOnly = splitMode == SplitCockpitMode.BOOK && !supportsGridSplash
            val isTabletopTwoPane = splitMode == SplitCockpitMode.TABLETOP && supportsGridSplash
            val isTabletopFormOnly = splitMode == SplitCockpitMode.TABLETOP && !supportsGridSplash
            val isCompactSplashSelection = !wideLayout && !isBookTwoPane && !isTabletopTwoPane

            val currentLoginFormCard = rememberUpdatedState(loginFormCard)
            val currentHost = rememberUpdatedState(host)
            val currentGrid = rememberUpdatedState(grid)
            val currentSelectedDest = rememberUpdatedState(selectedDest)
            val currentOnSelectSplashDestination = rememberUpdatedState(onSelectSplashDestination)
            val currentOnClearSplashDestination = rememberUpdatedState(onClearSplashDestination)
            val currentIsCompactSplashSelection = rememberUpdatedState(isCompactSplashSelection)

            val loginLayoutTransitionKey = listOf(
                splitMode,
                wideLayout,
                supportsGridSplash,
                compactPane,
            )
            val movableLoginFormCard = rememberMovableSlot(transitionKey = loginLayoutTransitionKey) { cardModifier ->
                currentLoginFormCard.value(cardModifier)
            }
            val movableGridSplashPanel = rememberMovableSlot(transitionKey = loginLayoutTransitionKey) { panelModifier ->
                GridSplashPanel(
                    host = currentHost.value,
                    grid = currentGrid.value,
                    selectedDestination = currentSelectedDest.value,
                    onSelectDestination = { dest ->
                        currentOnSelectSplashDestination.value(dest, currentIsCompactSplashSelection.value)
                    },
                    onClearDestination = { currentOnClearSplashDestination.value() },
                    modifier = panelModifier,
                )
            }

            val renderFlatOrSinglePane: @Composable (Modifier) -> Unit = { paneModifier ->
                val activeMaxWidth = if (wideLayout && supportsGridSplash) wideContentMaxWidth else compactContentMaxWidth
                Column(
                    modifier = paneModifier
                        .verticalScroll(primaryScrollState)
                        .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.menuItemHorizontalPadding)
                        .testTag("login_scroll_container"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // Startup top bar: Master audio mute first (WCAG 1.4.2 / G170) + Language + Appearance + Proxy + Settings.
                    // Full Sound settings are routed through Settings per the pre-login header contract.
                    // Measure fixed chips at their natural single-line width first; let the longer
                    // layout/palette chip absorb remaining space (or wrap cleanly via FlowRow on narrow screens / large font scales).
                    LoginTopBar(
                        host = host,
                        maxWidth = activeMaxWidth,
                        wrapTopBar = wrapTopBar,
                        paletteKey = paletteKey,
                        layoutKey = layoutKey,
                        appLanguageTag = appLanguageTag,
                        onOpenLanguagePicker = onOpenLanguagePicker,
                        onOpenAppearance = onOpenAppearance,
                        onOpenSettings = onOpenSettings,
                    )

                    Spacer(Modifier.height(LocalLinkpointDensity.current.listSpacing))

                    PostCrashLoginBanner(
                        host = host,
                        modifier = Modifier
                            .widthIn(max = activeMaxWidth)
                            .fillMaxWidth()
                            .padding(bottom = LocalLinkpointDensity.current.cardPadding),
                    )

                    if (wideLayout) {
                        if (supportsGridSplash) {
                            Row(
                                modifier = Modifier
                                    .widthIn(max = wideContentMaxWidth)
                                    .fillMaxWidth()
                                    .testTag("login_wide_content"),
                                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.sectionSpacing),
                                verticalAlignment = Alignment.Top,
                            ) {
                                // Weight must sit on a direct Row child: passing RowScope.weight
                                // through movableContentOf<Modifier> buries the parent-data
                                // modifier inside the movable placeholder, so the splash panel
                                // is measured unweighted, consumes the full row width, and
                                // collapses the form pane to 0dp at tablet widths (CI36839:
                                // 47 collapsed nodes x5 1024dp configs, login_name_input
                                // zero-width, form below the 1024x768 viewport).
                                val formPaneWeight = if (isCompactWideLogin) 1.0f else 0.95f
                                val splashPaneWeight = if (isCompactWideLogin) 1.0f else 1.05f
                                Box(modifier = Modifier.weight(formPaneWeight)) {
                                    movableLoginFormCard(Modifier.fillMaxWidth())
                                }
                                Box(modifier = Modifier.weight(splashPaneWeight)) {
                                    movableGridSplashPanel(Modifier.fillMaxWidth())
                                }
                            }
                        } else {
                            movableLoginFormCard(Modifier.widthIn(max = compactContentMaxWidth).fillMaxWidth())
                        }
                    } else if (!supportsGridSplash) {
                        movableLoginFormCard(Modifier.widthIn(max = compactContentMaxWidth).fillMaxWidth())
                    } else {
                        // Compact phones: clean switch between Sign In and live Grid Splash / Destinations
                        ThemedSegmentedSelector(
                            options = listOf(
                                ThemedSegmentedOption(
                                    value = CompactLoginPane.SIGN_IN,
                                    label = viewerStringResource("shell_login_tab_sign_in", "Sign In"),
                                    icon = LinkpointIcons.System.Login,
                                    testTag = "login_pane_signin",
                                ),
                                ThemedSegmentedOption(
                                    value = CompactLoginPane.SPLASH,
                                    label = stringResource(FeatureSettingsR.string.shell_login_tab_splash_destinations),
                                    icon = LinkpointIcons.World.Compass,
                                    testTag = "login_pane_splash",
                                ),
                            ),
                            selectedValue = compactPane,
                            onSelect = onCompactPaneChange,
                            compact = true,
                            modifier = Modifier
                                .widthIn(max = compactContentMaxWidth)
                                .fillMaxWidth(),
                        )
                        Spacer(Modifier.height(LocalLinkpointDensity.current.listSpacing))

                        if (compactPane == CompactLoginPane.SIGN_IN) {
                            movableLoginFormCard(Modifier.widthIn(max = compactContentMaxWidth).fillMaxWidth())
                        } else {
                            movableGridSplashPanel(Modifier.widthIn(max = compactContentMaxWidth).fillMaxWidth())
                        }
                    }

                    savedCrashButton(compactContentMaxWidth)
                }
            }

            val scaffoldSplitMode = when {
                isBookTwoPane || isBookFormOnly -> SplitCockpitMode.BOOK
                isTabletopTwoPane || isTabletopFormOnly -> SplitCockpitMode.TABLETOP
                else -> SplitCockpitMode.NONE
            }
            val scaffoldShowSecondary = isBookTwoPane || isBookFormOnly || isTabletopTwoPane || isTabletopFormOnly

            FoldableTwoPaneScaffold(
                splitMode = scaffoldSplitMode,
                posture = posture,
                containerOriginInWindow = containerOriginInWindow,
                containerWidthPx = constraints.maxWidth.toFloat(),
                containerHeightPx = constraints.maxHeight.toFloat(),
                showSecondary = scaffoldShowSecondary,
                tabletopFallbackPrimaryWeight = 0.45f,
                tabletopFallbackSecondaryWeight = 0.55f,
                bookFallbackPrimaryWeight = 0.95f,
                bookFallbackSecondaryWeight = 1.05f,
                swapPanesInTabletop = isTabletopTwoPane,
                fallbackToSinglePaneInTabletopWithoutHinge = isTabletopFormOnly,
                fallbackToSinglePaneInBookWithoutHinge = isBookFormOnly,
                primaryContent = { paneModifier ->
                    if (isBookTwoPane || isBookFormOnly || isTabletopTwoPane || isTabletopFormOnly) {
                        val fallbackBookLeadingPaneWidthDp = if (isBookFormOnly) maxWidth else (maxWidth * 0.5f)
                        Box(modifier = paneModifier.testTag("login_split_primary_pane")) {
                            when {
                                isBookTwoPane || isBookFormOnly -> {
                                    val bookWrapTopBar = shouldWrapBookLoginTopBar(
                                        leadingPaneWidthDp = LocalFoldableLeadingPaneSpanDp.current,
                                        fallbackLeadingPaneWidthDp = fallbackBookLeadingPaneWidthDp,
                                        effectiveFontScale = effectiveScale,
                                    )
                                    Column(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .verticalScroll(primaryScrollState)
                                            .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.menuItemHorizontalPadding)
                                            .testTag("login_scroll_container"),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        LoginTopBar(
                                            host = host,
                                            maxWidth = compactContentMaxWidth,
                                            wrapTopBar = bookWrapTopBar,
                                            paletteKey = paletteKey,
                                            layoutKey = layoutKey,
                                            appLanguageTag = appLanguageTag,
                                            onOpenLanguagePicker = onOpenLanguagePicker,
                                            onOpenAppearance = onOpenAppearance,
                                            onOpenSettings = onOpenSettings,
                                        )
                                        Spacer(Modifier.height(LocalLinkpointDensity.current.listSpacing))
                                        PostCrashLoginBanner(
                                            host = host,
                                            modifier = Modifier
                                                .widthIn(max = compactContentMaxWidth)
                                                .fillMaxWidth()
                                                .padding(bottom = LocalLinkpointDensity.current.cardPadding),
                                        )
                                        movableLoginFormCard(Modifier.widthIn(max = compactContentMaxWidth).fillMaxWidth())
                                        savedCrashButton(compactContentMaxWidth)
                                    }
                                }

                                isTabletopTwoPane -> {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .verticalScroll(primaryScrollState)
                                            .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.cardPadding)
                                            .testTag("login_scroll_container"),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        PostCrashLoginBanner(
                                            host = host,
                                            modifier = Modifier
                                                .widthIn(max = compactContentMaxWidth)
                                                .fillMaxWidth()
                                                .padding(bottom = LocalLinkpointDensity.current.cardPadding),
                                        )
                                        movableLoginFormCard(Modifier.widthIn(max = compactContentMaxWidth).fillMaxWidth())
                                        savedCrashButton(compactContentMaxWidth)
                                    }
                                }

                                else -> {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .verticalScroll(primaryScrollState)
                                            .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.cardPadding)
                                            .testTag("login_scroll_container"),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        LoginTopBar(
                                            host = host,
                                            maxWidth = compactContentMaxWidth,
                                            wrapTopBar = wrapTopBar,
                                            paletteKey = paletteKey,
                                            layoutKey = layoutKey,
                                            appLanguageTag = appLanguageTag,
                                            onOpenLanguagePicker = onOpenLanguagePicker,
                                            onOpenAppearance = onOpenAppearance,
                                            onOpenSettings = onOpenSettings,
                                        )
                                        Spacer(Modifier.height(LocalLinkpointDensity.current.listSpacing))
                                        PostCrashLoginBanner(
                                            host = host,
                                            modifier = Modifier
                                                .widthIn(max = compactContentMaxWidth)
                                                .fillMaxWidth()
                                                .padding(bottom = LocalLinkpointDensity.current.cardPadding),
                                        )
                                        movableLoginFormCard(Modifier.widthIn(max = compactContentMaxWidth).fillMaxWidth())
                                        savedCrashButton(compactContentMaxWidth)
                                    }
                                }
                            }
                        }
                    } else {
                        renderFlatOrSinglePane(paneModifier)
                    }
                },
                secondaryContent = { paneModifier ->
                    when {
                        isBookTwoPane -> {
                            Column(
                                modifier = paneModifier
                                    .testTag("login_split_secondary_pane")
                                    .verticalScroll(secondaryScrollState)
                                    .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.menuItemHorizontalPadding),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                movableGridSplashPanel(
                                    Modifier
                                        .widthIn(max = compactContentMaxWidth)
                                        .fillMaxWidth(),
                                )
                            }
                        }

                        isTabletopTwoPane -> {
                            Column(
                                modifier = paneModifier
                                    .testTag("login_split_secondary_pane")
                                    .verticalScroll(secondaryScrollState)
                                    .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.cardPadding),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                LoginTopBar(
                                    host = host,
                                    maxWidth = compactContentMaxWidth,
                                    wrapTopBar = wrapTopBar,
                                    paletteKey = paletteKey,
                                    layoutKey = layoutKey,
                                    appLanguageTag = appLanguageTag,
                                    onOpenLanguagePicker = onOpenLanguagePicker,
                                    onOpenAppearance = onOpenAppearance,
                                    onOpenSettings = onOpenSettings,
                                )
                                Spacer(Modifier.height(LocalLinkpointDensity.current.listSpacing))
                                movableGridSplashPanel(
                                    Modifier
                                        .widthIn(max = compactContentMaxWidth)
                                        .fillMaxWidth(),
                                )
                            }
                        }

                        else -> Box(modifier = paneModifier.testTag("login_split_secondary_pane"))
                    }
                },
            )
        }
        if (layout.navChrome == NavChrome.PIP_BOY) {
            CrtScanlineOverlay(enabled = crtEnabled)
        }
    }
}

data class OfflineHubConnectOutcome(
    val switchingAccount: Boolean,
    val selectedFavoriteName: String?,
    val customStartMode: Boolean,
    val customStartInput: String,
    val clearPasswordForBiometric: Boolean,
    val resolvedPassword: String,
    val canAutoLogin: Boolean,
    val targetGrid: Grid,
    val effectiveTos: Boolean,
)

fun computeOfflineHubConnectOutcome(
    prefs: Prefs,
    context: android.content.Context,
    customGrids: List<Grid>,
    currentGridKey: String,
    currentName: String,
    currentPassword: String,
    biometricAccountUnlockEnabled: Boolean,
    unlockedAccountKey: String?,
    working: Boolean,
    ui: LoginUi,
    account: OfflineHubAccountOption,
    item: OfflineLandmarkItem,
): OfflineHubConnectOutcome {
    val targetGrid = Grid.byKey(account.gridKey, customGrids)
    val targetAccountKey = "${account.gridKey}|${account.residentName}"
    val switchingAccount = !currentGridKey.equals(account.gridKey, ignoreCase = true) ||
        !currentName.equals(account.residentName, ignoreCase = true)
    val targetFavorites = LoginStartSelectorLogic.buildFavoriteOptions(
        prefs.loadCachedFavoriteLandmarks(account.gridKey, account.residentName),
    )
    val targetRecents = LoginStartSelectorLogic.buildRecentOptions(
        prefs.loadRecentTeleportLocations(account.gridKey),
    )
    val matchedFav = LoginStartSelectorLogic.matchFavorite(item.startLocationUri, targetFavorites)
    val matchedRecent = LoginStartSelectorLogic.matchRecent(item.startLocationUri, targetRecents)
    val selectedFavName = if (item.isFavorite) matchedFav?.title ?: item.title else null
    val customMode = matchedFav == null && matchedRecent == null
    val customInput = if (customMode) item.destination.toCoordinatePath() else ""
    val hasStoredCred = prefs.hasSavedPassword(targetGrid.key, account.residentName)
    val gateDecision = BiometricGatePolicy.evaluateSavedAccountGate(
        enabled = biometricAccountUnlockEnabled,
        hasSavedCredential = hasStoredCred,
        capability = BiometricGate.capability(context),
    )
    val alreadyUnlocked = unlockedAccountKey == targetAccountKey
    val effectiveTos = !LoginMfaUiLogic.requiresTermsAcceptance(targetGrid.key) ||
        prefs.tosAccepted(targetGrid.key)
    val needsBiometricPrompt = gateDecision.blocksCredentialRelease && !alreadyUnlocked
    val resolvedPassword = when {
        needsBiometricPrompt -> ""
        hasStoredCred -> prefs.savedPassword(targetGrid.key, account.residentName)
        !switchingAccount -> currentPassword
        else -> ""
    }
    val canAutoLogin = OfflineCompanionHubLogic.canAutoStartLogin(
        isWorking = working,
        grid = targetGrid,
        tosAccepted = effectiveTos,
        loginUi = ui,
        biometricDecision = gateDecision,
        isAccountAlreadyUnlocked = alreadyUnlocked,
        hasUsablePassword = resolvedPassword.isNotEmpty(),
    )
    return OfflineHubConnectOutcome(
        switchingAccount = switchingAccount,
        selectedFavoriteName = selectedFavName,
        customStartMode = customMode,
        customStartInput = customInput,
        clearPasswordForBiometric = needsBiometricPrompt,
        resolvedPassword = resolvedPassword,
        canAutoLogin = canAutoLogin,
        targetGrid = targetGrid,
        effectiveTos = effectiveTos,
    )
}

data class SavedAccountSelectionOutcome(
    val selectedDest: SlurlDestination?,
    val selectedFavoriteName: String?,
    val customStartMode: Boolean,
    val customStartInput: String,
    val requireBiometricPrompt: Boolean,
)

fun computeSavedAccountSelectionOutcome(
    prefs: Prefs,
    context: android.content.Context,
    biometricAccountUnlockEnabled: Boolean,
    unlockedAccountKey: String?,
    account: SavedAccountProfile,
): SavedAccountSelectionOutcome {
    val selectedDest: SlurlDestination?
    val selectedFavoriteName: String?
    val customStartMode: Boolean
    val customStartInput: String
    if (account.startLocation.startsWith("uri:", ignoreCase = true)) {
        val accountFavs = LoginStartSelectorLogic.buildFavoriteOptions(
            prefs.loadCachedFavoriteLandmarks(account.gridKey, account.residentName),
        )
        val accountRecents = LoginStartSelectorLogic.buildRecentOptions(
            prefs.loadRecentTeleportLocations(account.gridKey),
        )
        val matchedFav = LoginStartSelectorLogic.matchFavorite(account.startLocation, accountFavs)
        val matchedRecent = LoginStartSelectorLogic.matchRecent(account.startLocation, accountRecents)
        val parsed = SlurlParser.parse(account.startLocation)
        selectedDest = matchedFav?.destination ?: matchedRecent?.destination ?: parsed
        selectedFavoriteName = matchedFav?.title
        customStartMode = matchedFav == null && matchedRecent == null
        customStartInput = if (customStartMode) {
            parsed?.toCoordinatePath() ?: account.startLocation.removePrefix("uri:").replace('&', '/')
        } else {
            ""
        }
    } else {
        customStartMode = false
        selectedDest = null
        selectedFavoriteName = null
        customStartInput = ""
    }
    val accountKey = "${account.gridKey}|${account.residentName}"
    val chipGateDecision = BiometricGatePolicy.evaluateSavedAccountGate(
        enabled = biometricAccountUnlockEnabled,
        hasSavedCredential = prefs.hasSavedPassword(account.gridKey, account.residentName),
        capability = BiometricGate.capability(context),
    )
    return SavedAccountSelectionOutcome(
        selectedDest = selectedDest,
        selectedFavoriteName = selectedFavoriteName,
        customStartMode = customStartMode,
        customStartInput = customStartInput,
        requireBiometricPrompt = chipGateDecision.blocksCredentialRelease && unlockedAccountKey != accountKey,
    )
}

data class LoginFormViewState(
    val grid: Grid,
    val gridKey: String,
    val presetGrids: List<Grid>,
    val customGrids: List<Grid>,
    val allCustomGrids: List<Grid>,
    val offlineCustomWorlds: List<Grid>,
    val savedAccounts: List<SavedAccountProfile>,
    val name: String,
    val password: String,
    val passwordVisible: Boolean,
    val passwordOptional: Boolean,
    val passwordEditedManually: Boolean,
    val rememberMe: Boolean,
    val savePassword: Boolean,
    val mfa: String,
    val tosAccepted: Boolean,
    val working: Boolean,
    val ui: LoginUi,
    val localGridStatus: LocalGridStatus,
    val pendingInboundUpload: PendingInboundUpload?,
    val pendingInboundTextShare: PendingInboundTextShare?,
    val pendingShortcutAction: PendingShortcutAction?,
    val autoReconnectState: AutoReconnectState,
    val disconnectNotice: DisconnectNotice?,
    val hasRetainedDisconnectChat: Boolean,
    val showDisconnectChatSheet: Boolean,
    val start: String,
    val customStartMode: Boolean,
    val customStartInput: String,
    val selectedDest: SlurlDestination?,
    val selectedFavoriteName: String?,
    val favoriteOptions: List<LoginStartOption>,
    val recentOptions: List<LoginStartOption>,
    val hostRecentTeleports: List<TeleportHistoryEntry>,
    val startMenu: Boolean,
    val credentialManagerLoading: Boolean,
    val hasSavedPasswordForAccount: Boolean,
    val unlockedAccountKey: String?,
    val biometricAccountUnlockEnabled: Boolean,
    val biometricUnlockError: String?,
    val biometricUnlockFeedback: BiometricUnlockFeedback?,
    val biometricUnlockToken: Long,
    val biometricUnlockAnnounce: Boolean,
    val saveProfileFeedbackMessage: String?,
    val saveProfileFeedbackIsError: Boolean,
    val saveProfileFeedbackToken: Long,
    val passwordFocusRequester: FocusRequester,
    val mfaFocusRequester: FocusRequester = FocusRequester(),
    val customStartFocusRequester: FocusRequester = FocusRequester(),
    val createAccountFocusRequester: FocusRequester = FocusRequester(),
    val hasOfflineData: Boolean,
    val gridHealthByKey: Map<String, GridHealthProbeResult> = emptyMap(),
    val gridHealthRefreshing: Boolean = false,
)

class LoginFormCallbacks(
    val onShowDisconnectChatSheetChange: (Boolean) -> Unit,
    val onSelectLoginMode: (String) -> Unit,
    val onSelectAccount: (SavedAccountProfile, Boolean) -> Unit,
    val onSelectCustomProfile: () -> Unit,
    val onRequestRemoveAccount: (SavedAccountProfile, String) -> Unit,
    val onSelectGrid: (String) -> Unit,
    val onEditCustomGrid: (String) -> Unit,
    val onDeleteCustomGrid: (String) -> Unit,
    val onRequestAddCustomGrid: () -> Unit,
    val onNameChange: (String) -> Unit,
    val onPasswordChange: (String) -> Unit,
    val onBeforeSubmitLogin: () -> Unit,
    val onTogglePasswordVisible: () -> Unit,
    val onMfaChange: (String) -> Unit,
    val onRequestCredentialManager: (Boolean) -> Unit,
    val onRequestBiometricUnlock: (String, String) -> Unit,
    val onStartMenuChange: (Boolean) -> Unit,
    val onSelectPresetStart: (String) -> Unit,
    val onSelectFavorite: (LoginStartOption) -> Unit,
    val onSelectRecent: (LoginStartOption) -> Unit,
    val onSelectCustomMode: () -> Unit,
    val onCustomStartInputChange: (String) -> Unit,
    val onApplyScannedSlurl: (SlurlDestination?, String) -> Unit,
    val onConfirmScannedLocalRegion: (PairingPayload.LocalRegion) -> Unit,
    val onRememberMeChange: (Boolean) -> Unit,
    val onSavePasswordChange: (Boolean) -> Unit,
    val onClearSavedPassword: () -> Unit,
    val onTosAcceptedChange: (Boolean) -> Unit,
    val onSaveProfile: () -> Unit,
    val onOpenOfflineHub: () -> Unit,
    val onOpenOfflineBuildStudio: () -> Unit,
    val onRefreshGridHealth: () -> Unit = {},
    val onRequestCreateAccount: () -> Unit = {},
)

@Composable
fun LoginFormCard(
    host: ViewerHost,
    state: LoginFormViewState,
    callbacks: LoginFormCallbacks,
    modifier: Modifier = Modifier,
) {
    val layout = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val brandHeader = if (layout.uppercaseHeaders) "LINKPOINT" else "Linkpoint"
    val hoistMacAquaHeader = look.loginHeaderStyle == LoginHeaderStyle.MAC_AQUA_TITLEBAR
    LoginFormCardContainer(
        modifier = modifier.testTag("login_form_card"),
        headerContent = if (hoistMacAquaHeader) {
            { LoginBrandHeader(brandHeader = brandHeader) }
        } else {
            null
        },
    ) {
        if (!hoistMacAquaHeader) {
            LoginBrandHeader(brandHeader = brandHeader)
        }

        LoginModeToggleBar(
            isOfflineMode = state.grid.kind == DestinationKind.LINKPOINT_WORLD,
            onSelectLoginMode = callbacks.onSelectLoginMode,
        )

        val requiresTos = LoginMfaUiLogic.requiresTermsAcceptance(state.grid.key)
        val effectiveTosAccepted = !requiresTos || state.tosAccepted

        LoginStatusBanners(
            host = host,
            grid = state.grid,
            name = state.name,
            password = state.password,
            passwordOptional = state.passwordOptional,
            passwordEditedManually = state.passwordEditedManually,
            rememberMe = state.rememberMe,
            savePassword = state.savePassword,
            mfa = state.mfa,
            effectiveTosAccepted = effectiveTosAccepted,
            working = state.working,
            pendingInboundUpload = state.pendingInboundUpload,
            pendingInboundTextShare = state.pendingInboundTextShare,
            pendingShortcutAction = state.pendingShortcutAction,
            autoReconnectState = state.autoReconnectState,
            disconnectNotice = state.disconnectNotice,
            hasRetainedDisconnectChat = state.hasRetainedDisconnectChat,
            showDisconnectChatSheet = state.showDisconnectChatSheet,
            onShowDisconnectChatSheetChange = callbacks.onShowDisconnectChatSheetChange,
        )

        val grid = state.grid
        if (grid.kind == DestinationKind.LINKPOINT_WORLD) {
            // Manifold world: display name + Enter. No password, MFA,
            // splash or ToS — those are SL-login-only, and federated
            // identity/cache stay segregated from SL credentials/cache.
            LoginOfflineWorldsSelector(
                grid = grid,
                offlineCustomWorlds = state.offlineCustomWorlds,
                working = state.working,
                onSelectGrid = callbacks.onSelectGrid,
                onDeleteCustomGrid = callbacks.onDeleteCustomGrid,
            )
            ThemedTextField(
                value = state.name,
                onValueChange = callbacks.onNameChange,
                label = { Text(viewerStringResource("shell_login_world_display_name", "Display name")) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        if (!state.working) {
                            host.enterWorld(state.grid, state.name)
                        }
                    },
                ),
                modifier = Modifier.fillMaxWidth().testTag("world_display_name_input"),
            )
            Text(
                viewerStringResource("shell_login_world_offline_planet_desc", "Your own offline planet, generated from seed %1\$d. Walk all the way around it — over both poles. No account needed.", state.grid.worldSeed),
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
            )
            ThemedButton(
                onClick = { host.enterWorld(state.grid, state.name) },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("world_enter_button"),
            ) {
                Text(viewerStringResource("shell_login_world_enter", "Enter My World"))
            }
            LoginOfflineBrowseButton(
                hasOfflineData = state.hasOfflineData,
                working = state.working,
                onOpenOfflineHub = callbacks.onOpenOfflineHub,
            )
            LoginOfflineBuildStudioButton(
                working = state.working,
                onOpenOfflineBuildStudio = callbacks.onOpenOfflineBuildStudio,
            )
        } else {
            val windowClass = currentLinkpointWindowClass()
            val defaultSecondaryExpanded = !windowClass.isCompactPhone && !windowClass.isCompactHeight
            var secondaryOptionsExpanded by rememberSaveable { mutableStateOf(defaultSecondaryExpanded) }
            val qrContext = LocalContext.current
            var qrScanNotice by rememberSaveable { mutableStateOf<String?>(null) }
            val pendingDisconnectedPass by host.pendingDisconnectedPassPayload.collectAsStateWithLifecycle()
            LaunchedEffect(pendingDisconnectedPass) {
                when (val pending = pendingDisconnectedPass) {
                    is PairingPayload.ResidentPass -> {
                        qrScanNotice = qrContext.getString(FeatureSettingsR.string.shell_login_qr_pass_signin_hint)
                    }

                    is PairingPayload.GroupInvite -> {
                        qrScanNotice = qrContext.getString(FeatureSettingsR.string.shell_login_qr_group_signin_hint)
                    }

                    is PairingPayload.PaymentRequest -> {
                        qrScanNotice = qrContext.getString(
                            FeatureSettingsR.string.shell_login_qr_pay_signin_hint,
                            pending.amountLinden,
                        )
                    }

                    else -> Unit
                }
            }
            val pendingHostLocalRegion by host.pendingLocalRegionPairing.collectAsStateWithLifecycle()
            val hasCustomStartError = state.customStartMode && state.customStartInput.isNotBlank() && state.selectedDest == null
            val needsSecondaryAttention = hasCustomStartError || !qrScanNotice.isNullOrBlank() || pendingHostLocalRegion != null
            LaunchedEffect(state.saveProfileFeedbackToken) {
                if (state.saveProfileFeedbackMessage != null && !secondaryOptionsExpanded) {
                    secondaryOptionsExpanded = true
                }
            }

            LoginGridSelectorField(
                grid = state.grid,
                presetGrids = state.presetGrids,
                customGrids = state.customGrids,
                working = state.working,
                gridHealthByKey = state.gridHealthByKey,
                gridHealthRefreshing = state.gridHealthRefreshing,
                onSelectGrid = callbacks.onSelectGrid,
                onEditCustomGrid = callbacks.onEditCustomGrid,
                onDeleteCustomGrid = callbacks.onDeleteCustomGrid,
                onRequestAddCustomGrid = callbacks.onRequestAddCustomGrid,
                onRefreshGridHealth = callbacks.onRefreshGridHealth,
                showAddCustomGridAction = false,
            )

            LoginSavedAccountsSection(
                savedAccounts = state.savedAccounts,
                customGrids = state.allCustomGrids,
                gridKey = state.gridKey,
                name = state.name,
                working = state.working,
                onSelectAccount = callbacks.onSelectAccount,
                onSelectCustomProfile = callbacks.onSelectCustomProfile,
                onRequestRemoveAccount = callbacks.onRequestRemoveAccount,
            )
            val needsMfa = state.ui as? LoginUi.NeedsMfa
            val showMfaField = LoginMfaUiLogic.shouldShowMfaField(state.ui, state.grid.key, state.mfa)
            val submitBlocker = LoginMfaUiLogic.submitBlockerReason(
                ui = state.ui,
                gridLabel = state.grid.label,
                name = state.name,
                password = state.password,
                tosAccepted = state.tosAccepted,
                customStartMode = state.customStartMode,
                hasSelectedDestination = state.selectedDest != null,
                mfaInput = state.mfa,
                requiresTos = requiresTos,
                passwordOptional = state.passwordOptional,
            )
            val canSubmit = submitBlocker == null
            val submitLogin = {
                callbacks.onBeforeSubmitLogin()
                host.login(
                    state.grid,
                    state.name,
                    state.password,
                    state.rememberMe,
                    state.start,
                    state.mfa,
                    state.savePassword,
                    effectiveTosAccepted,
                    passwordEditedManually = state.passwordEditedManually,
                )
            }

            val postureKind = LocalWindowPosture.current.kind
            val nameFocusRequester = remember { FocusRequester() }
            var activeFocusedField by remember { mutableStateOf<LoginCredentialFocusField?>(null) }
            var lastSettledPostureKind by remember { mutableStateOf(postureKind) }
            val isPostureTransitioning = remember { mutableStateOf(false) }
            if (lastSettledPostureKind != postureKind) {
                isPostureTransitioning.value = true
            }
            LaunchedEffect(postureKind) {
                if (lastSettledPostureKind != postureKind) {
                    when (activeFocusedField) {
                        LoginCredentialFocusField.NAME -> {
                            val _ = nameFocusRequester.requestFocusSafely()
                        }

                        LoginCredentialFocusField.PASSWORD -> requestPasswordFocusSafely(state.passwordFocusRequester)

                        LoginCredentialFocusField.MFA -> {
                            val _ = state.mfaFocusRequester.requestFocusSafely()
                        }

                        LoginCredentialFocusField.CUSTOM_START -> {
                            val _ = state.customStartFocusRequester.requestFocusSafely()
                        }

                        null -> Unit
                    }
                    lastSettledPostureKind = postureKind
                    isPostureTransitioning.value = false
                }
            }
            val onFieldFocusChanged: (LoginCredentialFocusField, Boolean) -> Unit = { field, isFocused ->
                if (isFocused) {
                    activeFocusedField = field
                } else if (activeFocusedField == field && !isPostureTransitioning.value) {
                    activeFocusedField = null
                }
            }

            LoginCredentialsFieldsSection(
                gridKey = state.gridKey,
                name = state.name,
                onNameChange = callbacks.onNameChange,
                password = state.password,
                onPasswordChange = callbacks.onPasswordChange,
                passwordVisible = state.passwordVisible,
                onTogglePasswordVisible = callbacks.onTogglePasswordVisible,
                passwordOptional = state.passwordOptional,
                working = state.working,
                credentialManagerLoading = state.credentialManagerLoading,
                hasSavedPasswordForAccount = state.hasSavedPasswordForAccount,
                unlockedAccountKey = state.unlockedAccountKey,
                biometricAccountUnlockEnabled = state.biometricAccountUnlockEnabled,
                biometricUnlockError = state.biometricUnlockError,
                biometricUnlockFeedback = state.biometricUnlockFeedback,
                biometricUnlockToken = state.biometricUnlockToken,
                biometricUnlockAnnounce = state.biometricUnlockAnnounce,
                passwordFocusRequester = state.passwordFocusRequester,
                needsMfa = needsMfa,
                showMfaField = showMfaField,
                mfa = state.mfa,
                onMfaChange = callbacks.onMfaChange,
                canSubmit = canSubmit,
                onSubmitLogin = submitLogin,
                onRequestCredentialManager = callbacks.onRequestCredentialManager,
                onRequestBiometricUnlock = callbacks.onRequestBiometricUnlock,
                nameFocusRequester = nameFocusRequester,
                mfaFocusRequester = state.mfaFocusRequester,
                onFieldFocusChanged = onFieldFocusChanged,
                showUseSavedCredentialButton = false,
            )

            LoginTermsAndLocalStatusSection(
                grid = state.grid,
                working = state.working,
                requiresTos = requiresTos,
                tosAccepted = state.tosAccepted,
                onTosAcceptedChange = callbacks.onTosAcceptedChange,
                localGridStatus = state.localGridStatus,
            )

            LoginSubmitAndFooterSection(
                host = host,
                grid = state.grid,
                ui = state.ui,
                needsMfa = needsMfa,
                working = state.working,
                canSubmit = canSubmit,
                submitBlocker = submitBlocker,
                hasOfflineData = state.hasOfflineData,
                savePassword = state.savePassword,
                savedAccounts = state.savedAccounts,
                allCustomGrids = state.allCustomGrids,
                hostRecentTeleports = state.hostRecentTeleports,
                biometricAccountUnlockEnabled = state.biometricAccountUnlockEnabled,
                saveProfileFeedbackMessage = state.saveProfileFeedbackMessage,
                saveProfileFeedbackIsError = state.saveProfileFeedbackIsError,
                saveProfileFeedbackToken = state.saveProfileFeedbackToken,
                onSaveProfile = callbacks.onSaveProfile,
                onSubmitLogin = submitLogin,
                onOpenOfflineHub = callbacks.onOpenOfflineHub,
                onRequestCreateAccount = callbacks.onRequestCreateAccount,
                createAccountFocusRequester = state.createAccountFocusRequester,
                showSaveProfile = false,
                secondaryOptionsSlot = {
                    LoginSecondaryOptionsDisclosure(
                        expanded = secondaryOptionsExpanded,
                        onExpandedChange = { secondaryOptionsExpanded = it },
                        needsAttention = needsSecondaryAttention,
                    ) {
                        LoginAddCustomGridAction(
                            enabled = !state.working,
                            onClick = callbacks.onRequestAddCustomGrid,
                        )
                        LoginUseSavedCredentialButton(
                            working = state.working,
                            credentialManagerLoading = state.credentialManagerLoading,
                            onRequestCredentialManager = callbacks.onRequestCredentialManager,
                        )
                        LoginStartLocationSection(
                            host = host,
                            start = state.start,
                            customStartMode = state.customStartMode,
                            customStartInput = state.customStartInput,
                            selectedDest = state.selectedDest,
                            selectedFavoriteName = state.selectedFavoriteName,
                            favoriteOptions = state.favoriteOptions,
                            recentOptions = state.recentOptions,
                            startMenu = state.startMenu,
                            working = state.working,
                            onStartMenuChange = callbacks.onStartMenuChange,
                            onSelectPresetStart = callbacks.onSelectPresetStart,
                            onSelectFavorite = callbacks.onSelectFavorite,
                            onSelectRecent = callbacks.onSelectRecent,
                            onSelectCustomMode = callbacks.onSelectCustomMode,
                            onCustomStartInputChange = callbacks.onCustomStartInputChange,
                            onApplyScannedSlurl = callbacks.onApplyScannedSlurl,
                            onConfirmScannedLocalRegion = callbacks.onConfirmScannedLocalRegion,
                            customStartFocusRequester = state.customStartFocusRequester,
                            canSubmit = canSubmit,
                            onSubmitLogin = submitLogin,
                            onCustomStartFocusChanged = { isFocused ->
                                onFieldFocusChanged(LoginCredentialFocusField.CUSTOM_START, isFocused)
                            },
                            externalQrScanNotice = qrScanNotice,
                            onQrScanNoticeChange = { qrScanNotice = it },
                        )
                        LoginRememberOptionsSection(
                            working = state.working,
                            rememberMe = state.rememberMe,
                            onRememberMeChange = callbacks.onRememberMeChange,
                            savePassword = state.savePassword,
                            onSavePasswordChange = callbacks.onSavePasswordChange,
                            hasSavedPasswordForAccount = state.hasSavedPasswordForAccount,
                            onClearSavedPassword = callbacks.onClearSavedPassword,
                        )
                        LoginSaveProfileSection(
                            working = state.working,
                            saveProfileFeedbackMessage = state.saveProfileFeedbackMessage,
                            saveProfileFeedbackIsError = state.saveProfileFeedbackIsError,
                            saveProfileFeedbackToken = state.saveProfileFeedbackToken,
                            onSaveProfile = callbacks.onSaveProfile,
                        )
                    }
                },
            )
        }
    }
}

@Composable
fun rememberHasOfflineCompanionData(
    host: ViewerHost,
    prefs: Prefs,
    savedAccounts: List<SavedAccountProfile>,
    gridKey: String,
    name: String,
    customGrids: List<Grid>,
    cachedFavoritesRevision: Long,
    hostRecentTeleports: List<TeleportHistoryEntry>,
    outfitThumbnailRevision: Long,
): Boolean {
    val offlineAccountCandidates = remember(savedAccounts, gridKey, name, customGrids) {
        OfflineCompanionHubLogic.buildAccountOptions(
            savedAccounts = savedAccounts,
            currentGridKey = gridKey,
            currentResidentName = name,
            customGrids = customGrids,
            canonicalScopeResolver = { gKey, rName ->
                prefs.canonicalAccountScope(gKey, rName, customGrids)
            },
            gridCacheKeyResolver = { gKey ->
                prefs.canonicalGridCacheKey(gKey, customGrids)
            },
        )
    }
    val outboxRevision by host.offlineOutboxStore.revision.collectAsStateWithLifecycle()
    val journalRevision by host.snapshotJournalStore.revision.collectAsStateWithLifecycle()
    val spatialPinRevision by host.spatialPinStore.revision.collectAsStateWithLifecycle()
    val inventorySnapshotRevision by host.offlineInventorySnapshotStore.revision.collectAsStateWithLifecycle()
    val hasOfflineData by produceState(
        initialValue = false,
        keys = arrayOf(
            offlineAccountCandidates,
            cachedFavoritesRevision,
            hostRecentTeleports,
            outfitThumbnailRevision,
            outboxRevision,
            journalRevision,
            spatialPinRevision,
            inventorySnapshotRevision,
        ),
    ) {
        value = withContext(Dispatchers.IO) {
            OfflineCompanionHubLogic.hasAnyOfflineData(
                accounts = offlineAccountCandidates,
                prefs = prefs,
                chatLogStore = host.chatLogStore,
                outfitLookbookStore = host.outfitLookbookStore,
                offlineOutboxStore = host.offlineOutboxStore,
                snapshotJournalStore = host.snapshotJournalStore,
                offlineInventorySnapshotStore = host.offlineInventorySnapshotStore,
                spatialPinStore = host.spatialPinStore,
            )
        }
    }
    return hasOfflineData
}

@Composable
fun rememberStartupOverlayBackNavigation(
    startupOverlay: StartupOverlay,
    openedDiagnosticsDirectly: Boolean,
    openedFromDeveloperSettings: Boolean,
    onClearOpenedDiagnosticsDirectly: () -> Unit,
    onClearOpenedFromDeveloperSettings: () -> Unit,
    onOverlayChange: (StartupOverlay) -> Unit,
): () -> Unit {
    val performUiAudio = rememberUiAudioPerformer()
    var lastAuditedStartupOverlay by rememberSaveable { mutableStateOf(startupOverlay) }
    var skipNextStartupOverlayOpenCue by remember { mutableStateOf(false) }
    LaunchedEffect(startupOverlay) {
        if (startupOverlay != lastAuditedStartupOverlay) {
            lastAuditedStartupOverlay = startupOverlay
            if (startupOverlay != StartupOverlay.NONE) {
                if (skipNextStartupOverlayOpenCue) {
                    skipNextStartupOverlayOpenCue = false
                } else {
                    performUiAudio(UiInteractionSound.DRAWER_OPEN)
                }
            } else {
                skipNextStartupOverlayOpenCue = false
            }
        }
    }
    return {
        val transition = resolveStartupOverlayBackTransition(
            current = startupOverlay,
            openedDiagnosticsDirectly = openedDiagnosticsDirectly,
            openedFromDeveloperSettings = openedFromDeveloperSettings,
        )
        if (transition.clearOpenedDiagnosticsDirectly) onClearOpenedDiagnosticsDirectly()
        if (transition.clearOpenedFromDeveloperSettings) onClearOpenedFromDeveloperSettings()
        if (transition.nextOverlay != startupOverlay) {
            performUiAudio(UiInteractionSound.DRAWER_CLOSE)
            if (transition.nextOverlay != StartupOverlay.NONE) {
                skipNextStartupOverlayOpenCue = true
            }
            onOverlayChange(transition.nextOverlay)
        }
    }
}

fun performSavedAccountRemoval(
    host: ViewerHost,
    prefs: Prefs,
    profile: SavedAccountProfile,
    state: LoginSavedAccountFormState,
): LoginSavedAccountFormState {
    host.removeSavedAccount(profile)
    val removal = LoginSavedAccountRemovalLogic.applyRemoval(
        state = state,
        removedProfile = profile,
        prefsGridKey = prefs.gridKey,
        prefsRememberedName = prefs.rememberedName,
    )
    if (removal.shouldClearRememberedName) {
        prefs.rememberedName = ""
    }
    if (removal.shouldClearLoginFormDraft) {
        host.clearLoginFormDraft()
    }
    if (removal.shouldClearLoginPrompt) {
        host.clearLoginPrompt()
    }
    return removal.formState
}

data class AccountSyncUpdate(
    val accountKey: String,
    val unlockedAccountKey: String?,
    val credentialManagerFilledAccountKey: String?,
    val hasSavedPasswordForAccount: Boolean,
    val password: String,
    val passwordEditedManually: Boolean,
    val mfa: String,
    val start: String,
    val selectedFavoriteName: String?,
    val selectedDest: SlurlDestination?,
    val clearBiometricError: Boolean,
)

fun computeAccountSyncUpdate(
    host: ViewerHost,
    prefs: Prefs,
    context: android.content.Context,
    gridKey: String,
    name: String,
    lastAccountKey: String,
    biometricAccountUnlockEnabled: Boolean,
    unlockedAccountKey: String?,
    credentialManagerFilledAccountKey: String?,
    password: String,
    passwordEditedManually: Boolean,
    mfa: String,
    customStartMode: Boolean,
    start: String,
    selectedFavoriteName: String?,
    selectedDest: SlurlDestination?,
    favoriteOptions: List<LoginStartOption>,
    recentOptions: List<LoginStartOption>,
): AccountSyncUpdate {
    val currentAccountKey = "$gridKey|$name"
    val accountChanged = lastAccountKey != currentAccountKey
    var nextUnlocked = unlockedAccountKey
    var nextCredFilled = credentialManagerFilledAccountKey
    if (accountChanged) {
        host.clearLoginFormDraft()
        if (nextUnlocked != currentAccountKey) nextUnlocked = null
        if (nextCredFilled != currentAccountKey) nextCredFilled = null
    }
    var hasStored = prefs.hasSavedPassword(gridKey, name)
    var nextPassword = password
    var nextEdited = passwordEditedManually
    val decision = BiometricGatePolicy.evaluateSavedAccountGate(
        enabled = biometricAccountUnlockEnabled,
        hasSavedCredential = hasStored,
        capability = BiometricGate.capability(context),
    )
    if (nextCredFilled != currentAccountKey) {
        if (hasStored) {
            if (decision.blocksCredentialRelease && nextUnlocked != currentAccountKey) {
                if (!nextEdited) nextPassword = ""
            } else {
                val stored = prefs.savedPassword(gridKey, name)
                hasStored = stored.isNotEmpty()
                if (!nextEdited) {
                    if (stored.isNotEmpty()) {
                        nextPassword = stored
                        nextEdited = false
                    } else {
                        nextPassword = ""
                    }
                }
            }
        } else if (!nextEdited) {
            nextPassword = ""
        }
    }
    var nextMfa = mfa
    var nextStart = start
    var nextFavName = selectedFavoriteName
    var nextDest = selectedDest
    if (accountChanged) {
        nextMfa = ""
        if (!customStartMode && nextStart.startsWith("uri:", ignoreCase = true)) {
            val matchedFav = LoginStartSelectorLogic.matchFavorite(nextStart, favoriteOptions)
            if (matchedFav != null) {
                nextFavName = matchedFav.title
            } else {
                nextFavName = null
                if (LoginStartSelectorLogic.matchRecent(nextStart, recentOptions) == null) {
                    nextStart = "last"
                    nextDest = null
                }
            }
        }
        host.clearLoginPrompt()
    }
    return AccountSyncUpdate(
        accountKey = currentAccountKey,
        unlockedAccountKey = nextUnlocked,
        credentialManagerFilledAccountKey = nextCredFilled,
        hasSavedPasswordForAccount = hasStored,
        password = nextPassword,
        passwordEditedManually = nextEdited,
        mfa = nextMfa,
        start = nextStart,
        selectedFavoriteName = nextFavName,
        selectedDest = nextDest,
        clearBiometricError = accountChanged,
    )
}
