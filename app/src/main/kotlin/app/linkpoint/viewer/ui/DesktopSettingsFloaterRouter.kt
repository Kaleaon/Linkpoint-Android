package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider

/** Inline sub-screens hosted inside the desktop Preferences (`settings`) floater back stack. */
internal enum class DesktopSettingsSubscreen(
    @param:StringRes val titleRes: Int,
) {
    CONTROLS(R.string.more_controls_label),
    SOUND(R.string.more_sound_label),
    AVATAR_RENDER_SETTINGS(R.string.more_avatar_render_settings_label),
    DEVELOPER_SETTINGS(R.string.more_developer_settings_label),
    DEBUG_SETTINGS(R.string.debug_settings_title),
    MCP_AGENT(R.string.more_mcp_agent_label),
}

/**
 * Stateful inline router for the desktop Preferences (`settings`) floater.
 *
 * Keeps Settings and nested Developer Settings sub-screens non-modal inside the Preferences
 * floater with a compact themed Back bar, while floating dedicated windows for tools that own
 * first-class desktop floaters (`diagnostics`, `offline_grid`, `grid_console`). Because
 * [DesktopFloatersHost] scopes `SaveableStateProvider("settings")` to the open lifetime of the
 * floater and removes saved state on close, the back stack survives minimize/shade and resets
 * cleanly to root whenever the Preferences floater is closed or a settings deep link arrives
 * via [ViewerHost.openSettingsTargetKey].
 */
@Composable
internal fun DesktopSettingsFloaterRouter(
    host: ViewerHost,
) {
    var backStackNames by rememberSaveable(
        stateSaver = listSaver<List<String>, String>(save = { it }, restore = { it }),
    ) {
        mutableStateOf(emptyList())
    }
    val pendingTargetKey by host.openSettingsTargetKey.collectAsStateWithLifecycle()
    val backStack = backStackNames.mapNotNull { name ->
        DesktopSettingsSubscreen.entries.firstOrNull { it.name == name }
    }
    val activeSubscreen = backStack.lastOrNull()

    LaunchedEffect(pendingTargetKey) {
        if (pendingTargetKey != null && backStackNames.isNotEmpty()) {
            backStackNames = emptyList()
        }
    }

    fun pushSubscreen(target: DesktopSettingsSubscreen) {
        if (backStackNames.lastOrNull() != target.name) {
            backStackNames = backStackNames + target.name
        }
    }

    fun popSubscreen() {
        if (backStackNames.isNotEmpty()) {
            backStackNames = backStackNames.dropLast(1)
        }
    }

    if (activeSubscreen == null) {
        Column(modifier = Modifier.fillMaxSize()) {
            SubViewBarHost(
                host = host,
                screenKey = ScreenSubViewRegistry.SCREEN_SETTINGS,
                hideOnLcars = false,
            )
            ThemedHorizontalDivider()
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                SettingsScreen(
                    host = host,
                    onOpenControls = { pushSubscreen(DesktopSettingsSubscreen.CONTROLS) },
                    onOpenBugReports = { host.floatLayoutPanel("diagnostics") },
                    onOpenDeveloperSettings = { pushSubscreen(DesktopSettingsSubscreen.DEVELOPER_SETTINGS) },
                    onOpenSoundNotifications = { pushSubscreen(DesktopSettingsSubscreen.SOUND) },
                    onOpenSoundMixer = { pushSubscreen(DesktopSettingsSubscreen.SOUND) },
                    onOpenAvatarRenderSettings = { pushSubscreen(DesktopSettingsSubscreen.AVATAR_RENDER_SETTINGS) },
                )
            }
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .testTag("desktop_settings_subscreen_${activeSubscreen.name.lowercase()}"),
        ) {
            MoreSubscreenInlineHeader(
                title = stringResource(activeSubscreen.titleRes),
                onBack = ::popSubscreen,
                backButtonTestTag = "desktop_settings_subscreen_back",
                titleTestTag = "desktop_settings_subscreen_title",
                modifier = Modifier.testTag("desktop_settings_subscreen_header"),
            )
            if (activeSubscreen == DesktopSettingsSubscreen.SOUND) {
                SubViewBarHost(
                    host = host,
                    screenKey = ScreenSubViewRegistry.SCREEN_SOUND,
                    hideOnLcars = false,
                )
                ThemedHorizontalDivider()
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                when (activeSubscreen) {
                    DesktopSettingsSubscreen.CONTROLS -> ControlsSettingsScreen(host)

                    DesktopSettingsSubscreen.SOUND -> SoundScreen(host)

                    DesktopSettingsSubscreen.AVATAR_RENDER_SETTINGS -> AvatarRenderSettingsScreen(host)

                    DesktopSettingsSubscreen.DEVELOPER_SETTINGS -> DeveloperSettingsScreen(
                        host = host,
                        onOpenBugReports = { host.floatLayoutPanel("diagnostics") },
                        onOpenMcpAgent = { pushSubscreen(DesktopSettingsSubscreen.MCP_AGENT) },
                        onOpenOfflineGrid = { host.floatLayoutPanel("offline_grid") },
                        onOpenGridConsole = { host.floatLayoutPanel("grid_console") },
                        onOpenDebugSettings = { pushSubscreen(DesktopSettingsSubscreen.DEBUG_SETTINGS) },
                    )

                    DesktopSettingsSubscreen.DEBUG_SETTINGS -> DebugSettingsScreen(host)

                    DesktopSettingsSubscreen.MCP_AGENT -> McpControlCenterScreen(host)
                }
            }
        }
    }
}
