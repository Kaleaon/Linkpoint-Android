package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.ScreenHeaderDividerStyle
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.PredictiveBackContentHost
import app.linkpoint.viewer.ui.components.StargateTacticalRuleDivider
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedScreenHeader

@Composable
internal fun LoginStartupOverlay(
    host: ViewerHost,
    startupOverlay: StartupOverlay,
    gridKey: String,
    name: String,
    onBack: () -> Unit,
    onNavigateOverlay: (StartupOverlay) -> Unit,
    onOpenDiagnosticsFromDev: () -> Unit,
    onOpenMcpFromDev: () -> Unit,
    onConnectAndTeleport: (OfflineHubAccountOption, OfflineLandmarkItem) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val pack = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val lp = LocalLinkpoint.current
    val desktopFloatersEnabled by host.desktopFloatersEnabled.collectAsStateWithLifecycle()
    val windowClass = currentLinkpointWindowClass()
    val density = LocalDensity.current
    val windowContainerSize = LocalWindowInfo.current.containerSize
    val windowWidthDp = if (windowContainerSize.width > 0) {
        with(density) { windowContainerSize.width.toDp() }
    } else {
        windowClass.widthDp.dp
    }
    val windowHeightDp = if (windowContainerSize.height > 0) {
        with(density) { windowContainerSize.height.toDp() }
    } else {
        windowClass.heightDp.dp
    }
    val keypadActive = LocalKeypadMode.current.isKeypadActive
    val bookLeadingPaneWidthDp = rememberBookLeadingPaneWidthDp(
        viewportWidthDp = windowWidthDp,
        posture = windowClass.posture,
    )
    val renderedNavChromeMode = resolveShellNavChromeState(
        navChrome = pack.navChrome,
        windowClass = windowClass,
        windowWidthDp = windowWidthDp,
        windowHeightDp = windowHeightDp,
        desktopFloatersEnabled = desktopFloatersEnabled,
        keypadActive = keypadActive,
        hasBookLeadingPane = bookLeadingPaneWidthDp != null,
    ).renderedNavChromeMode
    val snackbarHostState = remember { SnackbarHostState() }
    val headerStyle = LookResolver.resolveScreenHeaderStyle(
        layout = pack,
        colorScheme = cs,
        typography = MaterialTheme.typography,
        accentColor = cs.primary,
        extra = lp,
        highContrast = look.highContrast,
    )
    var activeDismissGuard by remember { mutableStateOf<(() -> Boolean)?>(null) }
    val registerDismissGuard: (() -> Boolean) -> () -> Unit = remember {
        { guard ->
            activeDismissGuard = guard
            {
                if (activeDismissGuard === guard) {
                    activeDismissGuard = null
                }
            }
        }
    }
    val navigateStartupOverlayBack: () -> Unit = {
        if (activeDismissGuard?.invoke() != false) {
            onBack()
        }
    }
    val overlayTitle = when (startupOverlay) {
        StartupOverlay.SOUND -> stringResource(R.string.shell_login_overlay_sound)
        StartupOverlay.SETTINGS -> stringResource(R.string.shell_login_overlay_settings)
        StartupOverlay.CONTROLS -> stringResource(R.string.shell_login_overlay_controls)
        StartupOverlay.DEVELOPER_SETTINGS -> stringResource(R.string.shell_login_overlay_developer_settings)
        StartupOverlay.DEBUG_SETTINGS -> stringResource(R.string.debug_settings_title)
        StartupOverlay.DIAGNOSTICS -> stringResource(R.string.shell_login_overlay_diagnostics)
        StartupOverlay.MCP_AGENT -> stringResource(R.string.shell_login_overlay_mcp_agent)
        StartupOverlay.OFFLINE_HUB, StartupOverlay.OFFLINE_BUILD_STUDIO -> stringResource(R.string.shell_login_overlay_offline_hub)
        StartupOverlay.NONE -> ""
    }
    CompositionLocalProvider(
        LocalDockedToolDismissGuardRegistrar provides registerDismissGuard,
        LocalRenderedNavChromeMode provides renderedNavChromeMode,
        LocalSnackbarHostState provides snackbarHostState,
    ) {
        PredictiveBackContentHost(
            enabled = true,
            onBack = navigateStartupOverlayBack,
            backSound = null,
            modifier = Modifier.fillMaxSize(),
        ) {
            HingeSafeOverlayFrame(
                paneTestTag = "login_startup_overlay_hinge_pane",
                modifier = Modifier.fillMaxSize(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(cs.background)
                        .safeAreaChromePadding()
                        .imePadding(),
                ) {
                    ThemedScreenHeader(
                        title = overlayTitle,
                        onBack = navigateStartupOverlayBack,
                        backContentDescription = stringResource(R.string.shell_login_back_cd),
                        backButtonTestTag = "startup_settings_back",
                        playBackInteractionSound = false,
                        showDivider = true,
                        styleOverride = headerStyle,
                    )
                    if (startupOverlay == StartupOverlay.SOUND) {
                        SubViewBarHost(
                            host = host,
                            screenKey = app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_SOUND,
                            hideOnLcars = false,
                        )
                        if (headerStyle.dividerStyle == ScreenHeaderDividerStyle.STARGATE_TACTICAL_RULE) {
                            StargateTacticalRuleDivider(
                                modifier = Modifier.fillMaxWidth(),
                                accentColor = headerStyle.accentBandColor,
                                surfaceBackground = cs.background,
                                testTag = "login_startup_overlay_subview_stargate_divider",
                            )
                        } else {
                            ThemedHorizontalDivider()
                        }
                    }
                    when (startupOverlay) {
                        StartupOverlay.SOUND -> SoundScreen(host)

                        StartupOverlay.SETTINGS -> SettingsScreen(
                            host = host,
                            onOpenControls = { onNavigateOverlay(StartupOverlay.CONTROLS) },
                            onOpenDeveloperSettings = { onNavigateOverlay(StartupOverlay.DEVELOPER_SETTINGS) },
                            onOpenSoundNotifications = { onNavigateOverlay(StartupOverlay.SOUND) },
                            onOpenSoundMixer = { onNavigateOverlay(StartupOverlay.SOUND) },
                            onEdit2dHudLayout = null,
                        )

                        StartupOverlay.CONTROLS -> ControlsSettingsScreen(host)

                        StartupOverlay.DEVELOPER_SETTINGS -> DeveloperSettingsScreen(
                            host = host,
                            onOpenBugReports = onOpenDiagnosticsFromDev,
                            onOpenMcpAgent = onOpenMcpFromDev,
                            onOpenDebugSettings = { onNavigateOverlay(StartupOverlay.DEBUG_SETTINGS) },
                        )

                        StartupOverlay.DEBUG_SETTINGS -> DebugSettingsScreen(host)

                        StartupOverlay.DIAGNOSTICS -> DiagnosticsAndBugReportsContent(host)

                        StartupOverlay.MCP_AGENT -> McpControlCenterScreen(host)

                        StartupOverlay.OFFLINE_HUB, StartupOverlay.OFFLINE_BUILD_STUDIO -> OfflineCompanionHubScreen(
                            host = host,
                            currentGridKey = gridKey,
                            currentResidentName = name,
                            onConnectAndTeleport = onConnectAndTeleport,
                            initialTab = if (startupOverlay == StartupOverlay.OFFLINE_BUILD_STUDIO) {
                                OfflineHubTab.BUILD_STUDIO
                            } else {
                                OfflineHubTab.CHAT_LOGS
                            },
                            onRequestExit = onBack,
                        )

                        StartupOverlay.NONE -> Unit
                    }
                }
                LinkpointSnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier.align(Alignment.BottomCenter),
                    windowInsets = safeSnackbarInsets(),
                )
            }
        }
    }
}
