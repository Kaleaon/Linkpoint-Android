package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.components.PredictiveBackContentHost
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.linkpointHeading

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
    CompositionLocalProvider(LocalDockedToolDismissGuardRegistrar provides registerDismissGuard) {
        PredictiveBackContentHost(
            enabled = true,
            onBack = navigateStartupOverlayBack,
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
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = LocalLinkpointDensity.current.microSpacing, vertical = LocalLinkpointDensity.current.microSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ThemedIconButton(
                            onClick = navigateStartupOverlayBack,
                            playInteractionSound = false,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("startup_settings_back"),
                        ) {
                            Icon(LinkpointIcons.Nav.Back, contentDescription = stringResource(R.string.shell_login_back_cd))
                        }
                        Text(
                            text = overlayTitle,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.linkpointHeading(),
                        )
                    }
                    ThemedHorizontalDivider()
                    if (startupOverlay == StartupOverlay.SOUND) {
                        SubViewBarHost(
                            host = host,
                            screenKey = app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_SOUND,
                            hideOnLcars = false,
                        )
                        ThemedHorizontalDivider()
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
            }
        }
    }
}
