package app.linkpoint.viewer.ui

import android.content.ClipData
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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isFinite
import androidx.compose.ui.unit.isSpecified
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.PrivacyShieldState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.isGuestHandoffActive
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.components.HingeSafeOverlayPaneMetrics
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ParcelStatusQuickSheet
import app.linkpoint.viewer.ui.components.PredictiveBackDefaults
import app.linkpoint.viewer.ui.components.PredictiveBackPreviewState
import app.linkpoint.viewer.ui.components.UiInteractionSound
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
internal fun RootMainZenShellHost(
    host: ViewerHost,
    snack: SnackbarHostState,
    destination: NavDestination,
    formattedTitle: String,
    navLayout: NavigationLayoutProjection,
    zenBackPreviewState: PredictiveBackPreviewState,
    zenReducedMotion: Boolean,
    onExitZenMode: () -> Unit,
    activeContent: @Composable (NavDestination, Boolean, () -> Unit) -> Unit,
) {
    LocalRecompositionObserver.current?.invoke("RootMainZenShellHost")
    val zenChromePreviewAlpha = PredictiveBackDefaults.computeZenChromePreviewAlpha(
        progress = zenBackPreviewState.progress,
        reducedMotion = zenReducedMotion,
    )
    val zenKeypadActive = LocalKeypadMode.current.isKeypadActive
    val zenImeVisible = rememberEffectiveImeVisible()
    val showZenSoftKeyBar = zenKeypadActive && !zenImeVisible
    val zenSelectSoftKeyLabel = stringResource(FeatureWorldToolsR.string.shell_soft_key_select)
    val zenBackSoftKeyLabel = stringResource(R.string.shell_soft_key_back)
    RegisterSoftKeys(
        left = null,
        center = SoftKeyAction(
            label = zenSelectSoftKeyLabel,
            legendOnly = true,
        ),
        right = SoftKeyAction(
            label = zenBackSoftKeyLabel,
            allowDuringTextInput = true,
            onInvoke = onExitZenMode,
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
            val zenErrorBannerActive = rememberErrorRecoveryBannerActive(host)
            CompositionLocalProvider(
                LocalShellBottomChromeHeightDp provides zenBottomChromeHeightDp,
            ) {
                Column(Modifier.keyboardSafeScaffoldBody(pad)) {
                    if (zenErrorBannerActive) {
                        ShellTopBarFrame(host = host) {}
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        activeContent(destination, true, onExitZenMode)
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
}

@Composable
internal fun RootMainChromeShellHost(
    host: ViewerHost,
    state: ConnectionState,
    destination: NavDestination,
    zenMode: Boolean,
    formattedTitle: String,
    residentSubtitle: String,
    parcelStatus: ParcelStatusSnapshot? = null,
    balanceText: String,
    hideLocation: Boolean,
    snack: SnackbarHostState,
    navLayout: NavigationLayoutProjection,
    destinationBadges: Map<NavDestination, Int>,
    desktopFloatersEnabled: Boolean,
    pocketModeEnabled: Boolean,
    splitCockpitAvailable: Boolean,
    splitCockpitEnabled: Boolean,
    splitPaneTab: SplitCockpitPane,
    activePostRailSplitState: RootPostRailSplitState,
    desktopCameraHudVisible: Boolean,
    shortcutTextInputFocused: Boolean,
    hasOpenModal: Boolean,
    hasOpenModalState: State<Boolean>,
    hasOpenWorldOverlay: Boolean,
    suppressWorldFloatingOverlays: Boolean = false,
    desktopMenuBarActivationNonce: Int,
    subscreenHeaderController: ShellSubscreenHeaderController,
    onSetDesktopTaskbarActive: (Boolean) -> Unit,
    onSetDesktopShellActive: (Boolean) -> Unit,
    onSetShellTopOverlayInsetDp: (Dp) -> Unit,
    onSetShellTopLeadingClearance: (ShellTopLeadingClearance) -> Unit = {},
    onSetShellTopCenterClearance: (ShellTopCenterClearance) -> Unit = {},
    onOpenBalanceDialog: () -> Unit,
    onOpenAppearanceSheet: () -> Unit,
    onOpenParcelStatusSheet: () -> Unit = {},
    onSelectDestination: (NavDestination) -> Unit,
    onOpenSettingsDestination: (String?, Boolean) -> Unit,
    onToggleDesktopFloater: (String) -> Unit,
    onClickDesktopFloaterPill: (String) -> Unit,
    onDispatchDesktopMenuAction: (DesktopMenuAction) -> Unit,
    onHandleShellPreviewKeyEvent: (KeyEvent) -> Boolean,
    onReturnFocusToViewport: () -> Unit,
    onFocusTopFloater: () -> Unit,
    onToggleZenMode: () -> Unit,
    activeContent: @Composable (NavDestination, Boolean, () -> Unit) -> Unit,
) {
    LocalRecompositionObserver.current?.invoke("RootMainChromeShellHost")
    val session = host.session
    val layout = LocalLinkpointLayout.current
    val rootContext = LocalContext.current
    val desktopChatScope = rememberCoroutineScope()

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
            dispatchOpenBalancePill(
                isGuestHandoffActive = host.isGuestHandoffActive,
                isConnected = isConnected,
                onRefreshBalance = {
                    val _ = runConnectedSessionAction(session) {
                        session.refreshBalance()
                    }
                },
                onOpenBalanceDialog = onOpenBalanceDialog,
            )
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
        val bookLeadingPaneWidthDp = rememberBookLeadingPaneWidthDp(
            viewportWidthDp = maxWidth,
            posture = shellWindowClass.posture,
        )
        val navChromeState = resolveShellNavChromeState(
            navChrome = layout.navChrome,
            windowClass = shellWindowClass,
            windowWidthDp = maxWidth,
            windowHeightDp = maxHeight,
            desktopFloatersEnabled = desktopFloatersEnabled,
            keypadActive = keypadActive,
            hasBookLeadingPane = bookLeadingPaneWidthDp != null,
            splitModeOverride = shellSplitMode,
        )
        val compactPolicy = navChromeState.compactPolicy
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
        SideEffect { onSetDesktopTaskbarActive(shellHasDesktopTaskbar) }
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
            onToggleFloater = onToggleDesktopFloater,
            onFloaterPillClick = onClickDesktopFloaterPill,
            onMenuAction = onDispatchDesktopMenuAction,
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
                onDispatchDesktopMenuAction(resolveDesktopDockAction(buttonId))
            },
            shortcutGating = DesktopShortcutGatingState(
                textInputFocused = shortcutTextInputFocused,
                hasOpenShellModal = hasOpenModal,
                hasOpenWorldOverlay = hasOpenWorldOverlay,
            ),
            onPreviewShortcutKeyEvent = onHandleShellPreviewKeyEvent,
            isTextInputFocused = { host.worldInput.textInputFocused },
            hasOpenModal = { hasOpenModalState.value },
            hasOpenWorldOverlay = { host.worldInput.overlayOpen },
            menuBarActivationNonce = desktopMenuBarActivationNonce,
            onReleaseMenuFocus = onReturnFocusToViewport,
            onFocusTopFloater = onFocusTopFloater,
            onReturnFocusToViewport = onReturnFocusToViewport,
        )
        val effectiveNavChrome = navChromeState.effectiveNavChrome
        val isDesktopShellActive = navChromeState.isDesktopShellActive && desktopChrome.enabled
        val effectiveCompactPolicy = navChromeState.effectiveCompactPolicy
        val renderedNavChromeMode = navChromeState.renderedNavChromeMode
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
        SideEffect { onSetDesktopShellActive(isDesktopShellActive) }
        val hostMoreHeaderInShell = shouldHostMoreHeaderInShell(
            effectiveNavChrome = effectiveNavChrome,
            isDesktopShellActive = isDesktopShellActive,
            zenMode = zenMode,
            compactPolicy = compactPolicy,
        )
        val headerActionController = rememberHeaderActionIconsController(host)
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
                onOpenAppearance = onOpenAppearanceSheet,
                onLogout = host::logout,
                selectedDestination = destination,
                onSelectDestination = onSelectDestination,
                compactItems = navLayout.compactItems,
                onOpenSettings = {
                    onOpenSettingsDestination(null, true)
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
                parcelStatus = parcelStatus,
                onOpenParcelStatus = onOpenParcelStatusSheet,
                onOpenSoundSheet = headerActionController::openSoundSheet,
                onOpenAccountHub = headerActionController::openAccountHub,
            )
        val shellBody: @Composable () -> Unit = {
            ShellBodyWithOverlayInsets(
                host = host,
                destination = destination,
                shellHeight = shellHeight,
                splitMode = if (isSplitCockpitOpen || desktopModeEnabled) shellSplitMode else SplitCockpitMode.NONE,
                isSplitCockpitOpen = isSplitCockpitOpen,
                suppressWorldFloatingOverlays = suppressWorldFloatingOverlays,
                content = { activeContent(destination, false, onToggleZenMode) },
            )
        }
        val homeDestination = remember(navLayout, renderedNavChromeMode) {
            resolveHomeDestination(
                navLayout = navLayout,
                chromeMode = renderedNavChromeMode,
            )
        }
        val softKeyOptionsLabel = stringResource(FeatureWorldToolsR.string.shell_soft_key_options)
        val softKeySelectLabel = stringResource(FeatureWorldToolsR.string.shell_soft_key_select)
        val softKeyBackLabel = stringResource(R.string.shell_soft_key_back)
        RegisterSoftKeys(
            left = SoftKeyAction(
                label = softKeyOptionsLabel,
                onInvoke = {
                    if (destination != NavDestination.MORE) {
                        onSelectDestination(NavDestination.MORE)
                    } else {
                        onOpenAppearanceSheet()
                    }
                },
            ),
            center = SoftKeyAction(
                label = softKeySelectLabel,
                legendOnly = true,
            ),
            right = if (destination != homeDestination) {
                SoftKeyAction(
                    label = softKeyBackLabel,
                    allowDuringTextInput = true,
                    onInvoke = { onSelectDestination(homeDestination) },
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
            LocalShellTopOverlayInsetReporter provides onSetShellTopOverlayInsetDp,
            LocalShellTopLeadingClearanceReporter provides onSetShellTopLeadingClearance,
            LocalShellTopCenterClearanceReporter provides onSetShellTopCenterClearance,
            LocalShellSubscreenHeaderController provides if (hostMoreHeaderInShell) subscreenHeaderController else null,
            LocalMoreSubscreenHeaderHost provides moreSubscreenHeaderHost,
            LocalShellCompactHeightPolicy provides effectiveCompactPolicy,
            LocalRenderedNavChromeMode provides renderedNavChromeMode,
            LocalRootHeaderActionModalHostPresent provides true,
        ) {
            LinkpointNavChromeShell(
                navChrome = layout.navChrome,
                state = chromeState,
                content = shellBody,
            )
            HeaderActionIcons(
                state = chromeState,
                slotVisibility = HeaderActionSlotVisibility.MODAL_HOST_ONLY,
                controller = headerActionController,
                isRootModalHost = true,
            )
        }
    }
}

internal data class ResolvedShellNavChromeState(
    val effectiveNavChrome: NavChrome,
    val compactPolicy: ShellCompactHeightPolicy,
    val effectiveCompactPolicy: ShellCompactHeightPolicy,
    val isDesktopShellActive: Boolean,
    val collapseHeaderForShell: Boolean,
    val renderedNavChromeMode: RenderedNavChromeMode,
)

internal fun resolveShellNavChromeState(
    navChrome: NavChrome,
    windowClass: LinkpointWindowClass,
    windowWidthDp: Dp,
    windowHeightDp: Dp,
    desktopFloatersEnabled: Boolean,
    keypadActive: Boolean,
    hasBookLeadingPane: Boolean = false,
    splitModeOverride: SplitCockpitMode? = null,
): ResolvedShellNavChromeState {
    val isWide = windowClass.useWideRail
    val isCompactHeight = windowHeightDp < SHELL_COMPACT_HEIGHT_BREAKPOINT
    val isUltraCompactWidth = windowWidthDp < SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT
    val compactPolicy = resolveShellCompactHeightPolicy(
        isWide = isWide,
        isCompactHeight = isCompactHeight,
        windowWidthDp = windowWidthDp,
        keypadActive = keypadActive,
        posture = windowClass.posture,
    )
    val effectiveSplitMode = splitModeOverride ?: resolveSplitCockpitMode(
        windowClass = windowClass,
        desktopFloatersEnabled = desktopFloatersEnabled,
        containerWidthDp = windowWidthDp.value,
    )
    val desktopModeEnabled = effectiveSplitMode == SplitCockpitMode.DESKTOP_FLOATERS
    val effectiveNavChrome = resolveEffectiveNavChrome(
        requested = navChrome,
        keypadActive = keypadActive,
    )
    val isDesktopShellActive = isWide && desktopModeEnabled
    val effectiveCompactPolicy = resolveEffectiveShellCompactHeightPolicy(
        effectiveNavChrome = effectiveNavChrome,
        keypadActive = keypadActive,
        hasBookLeadingPane = hasBookLeadingPane,
        isCompactHeight = isCompactHeight,
        compactPolicy = compactPolicy,
    )
    val collapseHeaderForShell = shouldCollapseShellHeader(
        compactPolicy = effectiveCompactPolicy,
        fontScale = windowClass.effectiveFontScale,
        isUltraCompactWidth = isUltraCompactWidth,
    )
    val renderedNavChromeMode = resolveRenderedNavChromeMode(
        effectiveNavChrome = effectiveNavChrome,
        useStartRail = effectiveCompactPolicy.useStartRail,
        isUltraCompact = isUltraCompactWidth || isCompactHeight,
        suppressPspPivotStrip = collapseHeaderForShell || windowClass.posture.isTabletop,
        isDesktopShellActive = isDesktopShellActive,
    )
    return ResolvedShellNavChromeState(
        effectiveNavChrome = effectiveNavChrome,
        compactPolicy = compactPolicy,
        effectiveCompactPolicy = effectiveCompactPolicy,
        isDesktopShellActive = isDesktopShellActive,
        collapseHeaderForShell = collapseHeaderForShell,
        renderedNavChromeMode = renderedNavChromeMode,
    )
}

internal fun resolveTopOverlayMaxHeightFraction(windowWidthDp: Dp): Float = when {
    windowWidthDp < 600.dp -> 0.70f
    windowWidthDp < 840.dp -> 0.65f
    else -> 0.60f
}

internal fun resolveTopOverlayMaxHeightDp(
    windowWidthDp: Dp,
    windowHeightDp: Dp,
    overlayMetrics: HingeSafeOverlayPaneMetrics,
): Dp {
    val breakpointCap = if (windowHeightDp.isSpecified && windowHeightDp.isFinite && windowHeightDp > 0.dp) {
        windowHeightDp * resolveTopOverlayMaxHeightFraction(windowWidthDp)
    } else {
        Dp.Unspecified
    }
    val tabletopCap = if (
        overlayMetrics.isConstrained &&
        overlayMetrics.postureKind == DevicePostureKind.TABLETOP &&
        overlayMetrics.paneHeightDp.isSpecified &&
        overlayMetrics.paneHeightDp.isFinite &&
        overlayMetrics.paneHeightDp > 0.dp
    ) {
        overlayMetrics.paneHeightDp
    } else {
        Dp.Unspecified
    }
    return when {
        breakpointCap.isSpecified && tabletopCap.isSpecified -> minOf(breakpointCap, tabletopCap)
        tabletopCap.isSpecified -> tabletopCap
        else -> breakpointCap
    }
}

@Composable
internal fun RootMainTopOverlayHost(
    host: ViewerHost,
    privacyShield: PrivacyShieldState,
    zenMode: Boolean,
    shellTopOverlayInsetDp: Dp,
    shellTopLeadingClearance: ShellTopLeadingClearance = ShellTopLeadingClearance.Zero,
    shellTopCenterClearance: ShellTopCenterClearance = ShellTopCenterClearance.Zero,
    dismissedRestartId: String? = null,
    onDismissRestartId: ((String) -> Unit)? = null,
    onOpenOptions: (() -> Unit)? = null,
    regionRestartStateOverride: app.linkpoint.core.model.RegionRestartState? = null,
) {
    LocalRecompositionObserver.current?.invoke("RootMainTopOverlayHost")
    val collectedRegionRestartState by host.session.regionRestartState.collectAsStateWithLifecycle()
    val regionRestartState = regionRestartStateOverride ?: collectedRegionRestartState
    val activeAlertToasts by host.activeAlertToasts.collectAsStateWithLifecycle()
    val quickReplyItems by host.quickReplyToasts.items.collectAsStateWithLifecycle()
    var localDismissedRestartId by rememberSaveable { mutableStateOf<String?>(null) }
    val effectiveDismissedRestartId = if (onDismissRestartId != null) {
        dismissedRestartId
    } else {
        localDismissedRestartId
    }
    val markRestartDismissed: (String) -> Unit = { notificationId ->
        if (onDismissRestartId != null) {
            onDismissRestartId(notificationId)
        } else {
            localDismissedRestartId = notificationId
        }
    }
    val hasActiveTopOverlay = hasActiveTopOverlayItem(
        host = host,
        privacyShield = privacyShield,
        dismissedRestartId = effectiveDismissedRestartId,
        regionRestartState = regionRestartState,
        hasActiveAlertToasts = activeAlertToasts.isNotEmpty(),
        hasActiveQuickReplyToasts = quickReplyItems.isNotEmpty(),
    )
    val softKeyOptionsLabel = stringResource(FeatureWorldToolsR.string.shell_soft_key_options)
    val softKeySelectLabel = stringResource(FeatureWorldToolsR.string.shell_soft_key_select)
    val softKeyDismissLabel = stringResource(R.string.shell_soft_key_dismiss)
    RegisterSoftKeys(
        left = if (!zenMode && onOpenOptions != null) {
            SoftKeyAction(
                label = softKeyOptionsLabel,
                onInvoke = onOpenOptions,
            )
        } else {
            null
        },
        center = SoftKeyAction(
            label = softKeySelectLabel,
            legendOnly = true,
        ),
        right = SoftKeyAction(
            label = softKeyDismissLabel,
            sound = UiInteractionSound.DRAWER_CLOSE,
            allowDuringTextInput = true,
            onInvoke = {
                val _ = dismissTopmostOverlayItem(
                    host = host,
                    privacyShield = privacyShield,
                    dismissedRestartId = effectiveDismissedRestartId,
                    onDismissRestartId = markRestartDismissed,
                    regionRestartState = regionRestartState,
                )
            },
        ),
        enabled = hasActiveTopOverlay,
        priority = SoftKeyPriority.TOP_OVERLAY,
    )
    val windowWidthDp = rememberWindowWidthDp()
    val windowHeightDp = rememberWindowHeightDp()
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
            topLeadingClearance = if (!zenMode) shellTopLeadingClearance else ShellTopLeadingClearance.Zero,
            topCenterClearance = if (!zenMode) shellTopCenterClearance else ShellTopCenterClearance.Zero,
            maxHeightDp = resolveTopOverlayMaxHeightDp(
                windowWidthDp = windowWidthDp,
                windowHeightDp = windowHeightDp,
                overlayMetrics = overlayMetrics,
            ),
            dismissedRestartId = effectiveDismissedRestartId,
            onDismissRestartId = markRestartDismissed,
            regionRestartStateOverride = regionRestartStateOverride,
        )
    }
}

@Composable
internal fun RootMainGlobalModalOverlays(
    host: ViewerHost,
    snack: SnackbarHostState,
    isInPictureInPictureMode: Boolean,
    destination: NavDestination,
    showAppearanceSheet: Boolean,
    showBalanceDialog: Boolean,
    showParcelStatusSheet: Boolean,
    parcelStatus: ParcelStatusSnapshot,
    abuseReportTarget: ViewerHost.AbuseReportTarget?,
    inventoryShareTarget: ViewerHost.InventoryShareTarget?,
    onDismissAppearanceSheet: () -> Unit,
    onDismissBalanceDialog: () -> Unit,
    onDismissParcelStatusSheet: () -> Unit,
    onSelectDestination: (NavDestination) -> Unit,
    onOpenSettingsDestination: (String?, Boolean) -> Unit,
) {
    val clipboard = LocalClipboard.current
    val overlayContext = LocalContext.current
    val overlayScope = rememberCoroutineScope()
    if (!isInPictureInPictureMode && showParcelStatusSheet) {
        ParcelStatusQuickSheetOverlay(
            host = host,
            parcelStatus = parcelStatus,
            onDismiss = onDismissParcelStatusSheet,
            onAboutLand = {
                onDismissParcelStatusSheet()
                onSelectDestination(NavDestination.PARCEL)
            },
            onCopySlurl = { slurl ->
                onDismissParcelStatusSheet()
                val _ = overlayScope.launch {
                    clipboard.setClipEntry(ClipData.newPlainText("SLurl", slurl).toClipEntry())
                    val _ = snack.showSnackbar(overlayContext.getString(FeatureInventoryR.string.world_places_slurl_copied))
                }
            },
            onAddLandmark = {
                onDismissParcelStatusSheet()
                val createdId = runCatching { host.session.createLandmarkHere() }.getOrNull()
                val message = when {
                    createdId != null -> overlayContext.getString(FeatureWorldToolsR.string.parcel_action_landmark_saved)

                    host.rlvaEnabled.value && !host.session.rlva.canShowLocation() ->
                        overlayContext.getString(UiComponentsR.string.core_notice_rlva_location_restricted)

                    else -> overlayContext.getString(FeatureWorldToolsR.string.parcel_action_landmark_failed)
                }
                val _ = overlayScope.launch {
                    val _ = snack.showSnackbar(message)
                }
            },
        )
    }
    if (!isInPictureInPictureMode && showAppearanceSheet) {
        AppearanceBottomSheet(host = host, onDismiss = onDismissAppearanceSheet)
    }
    if (!isInPictureInPictureMode && showBalanceDialog) {
        BalanceAndPaymentsDialog(
            host = host,
            onDismiss = onDismissBalanceDialog,
            onOpenTransactions = {
                onDismissBalanceDialog()
                onSelectDestination(NavDestination.TRANSACTIONS)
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
            onOpenSettingsDestination(SETTINGS_NOTIFICATIONS_PANEL_KEY, false)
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

private fun Vec3.toRoundedCoordinates(): Triple<Int, Int, Int> = Triple(
    x.roundToInt(),
    y.roundToInt(),
    z.roundToInt(),
)

@Composable
private fun ParcelStatusQuickSheetOverlay(
    host: ViewerHost,
    parcelStatus: ParcelStatusSnapshot,
    onDismiss: () -> Unit,
    onAboutLand: () -> Unit,
    onCopySlurl: (String) -> Unit,
    onAddLandmark: () -> Unit,
) {
    val agentPosition = host.session.agentPosition
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val hideLocation = remember(parcelStatus.hideLocation, rlvaEnabled, rlvaRestrictions) {
        parcelStatus.hideLocation || (rlvaEnabled && !host.session.rlva.canShowLocation())
    }
    val initialCoords = remember(agentPosition, hideLocation) {
        if (hideLocation) null else agentPosition.value?.toRoundedCoordinates()
    }
    val coordsFlow = remember(agentPosition, hideLocation) {
        if (hideLocation) {
            flowOf(null)
        } else {
            agentPosition.map { it?.toRoundedCoordinates() }.distinctUntilChanged()
        }
    }
    val roundedCoords by coordsFlow.collectAsStateWithLifecycle(initialValue = initialCoords)
    val sheetSnapshot = remember(parcelStatus, roundedCoords, hideLocation) {
        parcelStatus.copy(coordinates = roundedCoords, hideLocation = hideLocation)
    }
    ParcelStatusQuickSheet(
        snapshot = sheetSnapshot,
        onDismiss = onDismiss,
        onAboutLand = onAboutLand,
        onCopySlurl = onCopySlurl,
        onAddLandmark = onAddLandmark,
    )
}

internal fun dispatchOpenBalancePill(
    isGuestHandoffActive: Boolean,
    isConnected: Boolean,
    onRefreshBalance: () -> Unit,
    onOpenBalanceDialog: () -> Unit,
) {
    if (isGuestHandoffActive) return
    if (isConnected) {
        onRefreshBalance()
    }
    onOpenBalanceDialog()
}
