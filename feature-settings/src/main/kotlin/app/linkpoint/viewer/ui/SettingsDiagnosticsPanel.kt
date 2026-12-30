package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.viewerStringResource

@Composable
fun SettingsDiagnosticsPanel(
    subtitle: String,
    accentColor: Color,
    collapsible: Boolean,
    expanded: Boolean,
    onToggleExpanded: (() -> Unit)?,
    collapseToggleTestTag: String?,
    buttonShape: androidx.compose.ui.graphics.Shape,
    developerMode: Boolean,
    autoSaveDownloads: Boolean,
    performanceMonitor: Boolean,
    onOpenDeveloperSettings: () -> Unit,
) {
    ThemedToolPanel(
        title = viewerStringResource("settings_diagnostics_panel_title", "Developer Settings, Diagnostics & Bug Reporting"),
        subtitle = subtitle,
        accentColor = accentColor,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = Modifier.testTag("settings_diagnostics_panel"),
    ) {
        ThemedButton(
            onClick = onOpenDeveloperSettings,
            shape = buttonShape,
            modifier =
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("settings_open_developer_settings"),
            variant = ThemedButtonVariant.TONAL,
        ) {
            Icon(LinkpointIcons.Action.BuildTools, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
            val onLabel = viewerStringResource("world_always_run_state_on", "On")
            val offLabel = viewerStringResource("settings_cellular_data_saver_mode_off", "Off")
            Text(
                viewerStringResource(
                    "shell_more_developer_settings_3d_hud_log",
                    "Developer Settings (3D HUD: %1\$s · Log Export: %2\$s · Perf: %3\$s)",
                    if (developerMode) onLabel else offLabel,
                    if (autoSaveDownloads) onLabel else offLabel,
                    if (performanceMonitor) onLabel else offLabel,
                ),
            )
        }
    }
}
