package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow

@Composable
internal fun SettingsLookAtPrivacySection(host: ViewerHost) {
    val hideLookAtFromOthers by host.hideLookAtFromOthers.collectAsStateWithLifecycle()
    val dontSendAnyLookAt by host.dontSendAnyLookAt.collectAsStateWithLifecycle()
    val showLookAtCrosshairs by host.showLookAtCrosshairs.collectAsStateWithLifecycle()
    val showLookAtNames by host.showLookAtNames.collectAsStateWithLifecycle()
    val hideOwnLookAtCrosshair by host.hideOwnLookAtCrosshair.collectAsStateWithLifecycle()
    val showLookAtLines by host.showLookAtLines.collectAsStateWithLifecycle()

    ThemedSectionTitle(stringResource(R.string.settings_privacy_lookat_section_title))
    ThemedSwitchRow(
        title = stringResource(R.string.world_quick_prefs_lookat_hide_others_title),
        summary = stringResource(R.string.world_quick_prefs_lookat_hide_others_summary),
        checked = hideLookAtFromOthers,
        onCheckedChange = host::setHideLookAtFromOthers,
        modifier = Modifier.testTag("settings_lookat_hide_others_toggle"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.world_quick_prefs_lookat_dont_send_any_title),
        summary = stringResource(R.string.world_quick_prefs_lookat_dont_send_any_summary),
        checked = dontSendAnyLookAt,
        onCheckedChange = host::setDontSendAnyLookAt,
        modifier = Modifier.testTag("settings_lookat_dont_send_any_toggle"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.world_quick_prefs_lookat_show_crosshairs_title),
        summary = stringResource(R.string.world_quick_prefs_lookat_show_crosshairs_summary),
        checked = showLookAtCrosshairs,
        onCheckedChange = host::setShowLookAtCrosshairs,
        modifier = Modifier.testTag("settings_lookat_show_crosshairs_toggle"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.world_quick_prefs_lookat_show_names_title),
        summary = stringResource(R.string.world_quick_prefs_lookat_show_names_summary),
        checked = showLookAtNames,
        onCheckedChange = host::setShowLookAtNames,
        modifier = Modifier.testTag("settings_lookat_show_names_toggle"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.world_quick_prefs_lookat_hide_own_title),
        summary = stringResource(R.string.world_quick_prefs_lookat_hide_own_summary),
        checked = hideOwnLookAtCrosshair,
        onCheckedChange = host::setHideOwnLookAtCrosshair,
        modifier = Modifier.testTag("settings_lookat_hide_own_toggle"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.world_quick_prefs_lookat_show_lines_title),
        summary = stringResource(R.string.world_quick_prefs_lookat_show_lines_summary),
        checked = showLookAtLines,
        onCheckedChange = host::setShowLookAtLines,
        modifier = Modifier.testTag("settings_lookat_show_lines_toggle"),
    )
}
