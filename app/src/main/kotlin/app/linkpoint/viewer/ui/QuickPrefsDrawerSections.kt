package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.DoubleTapLandAction
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
internal fun QuickPrefsHudLayoutSection(
    hudOverlayLayout: app.linkpoint.viewer.data.HudOverlayLayoutSettings,
    onOneHandedModeChange: (OneHandedHudMode) -> Unit,
    onOpenSettings: () -> Unit,
    onEdit2dLayout: () -> Unit,
) {
    ThemedSectionTitle(stringResource(R.string.hud_layout_one_handed_label))
    val oneHandedEntries = OneHandedHudMode.entries.map { mode ->
        SubViewEntry(
            id = mode.key,
            label = stringResource(oneHandedModeLabelRes(mode)),
        )
    }
    ThemedSegmentedSubViewBar(
        entries = oneHandedEntries,
        selectedId = hudOverlayLayout.oneHandedMode.key,
        onSelect = { id ->
            OneHandedHudMode.entries.firstOrNull { it.key == id }?.let(onOneHandedModeChange)
        },
        compact = true,
        hideOnLcars = false,
        testTagProvider = { entry -> "quick_prefs_one_handed_${entry.id}" },
    )
    ThemedClickableSurface(
        onClick = onOpenSettings,
        role = ThemedSurfaceRole.CARD,
        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .testTag("quick_prefs_hud_layout_settings_row"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                Text(
                    text = stringResource(R.string.hud_layout_section_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = contentCs.onSurface,
                )
                Text(
                    text = stringResource(
                        R.string.hud_layout_panel_subtitle,
                        hudOverlayLayout.globalScalePercent,
                        hudOverlayLayout.horizontalPaddingPercent,
                        hudOverlayLayout.topPaddingPercent,
                        hudOverlayLayout.bottomPaddingPercent,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.testTag("quick_prefs_hud_layout_settings_summary"),
                )
            }
            Icon(
                imageVector = LinkpointIcons.Nav.ChevronRight,
                contentDescription = null,
                tint = contentCs.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }

    ThemedButton(
        onClick = onEdit2dLayout,
        variant = ThemedButtonVariant.TONAL,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .testTag("quick_prefs_edit_2d_hud_layout_button"),
    ) {
        Icon(
            imageVector = LinkpointIcons.Nav.TilesGrid,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
        Text(stringResource(R.string.hud_layout_edit_2d_button))
    }
}

@Composable
internal fun QuickPrefsTouchInputSection(
    host: ViewerHost,
    rlvaCanAlwaysRun: Boolean,
) {
    val thumbstickPlacement by host.thumbstickPlacement.collectAsStateWithLifecycle()
    val joystickHorizontalMode by host.joystickHorizontalMode.collectAsStateWithLifecycle()
    val alwaysRun by host.session.alwaysRun.collectAsStateWithLifecycle()
    val doubleTapLandAction by host.doubleTapLandAction.collectAsStateWithLifecycle()
    val worldMapDoubleTapTeleport by host.worldMapDoubleTapTeleport.collectAsStateWithLifecycle()

    ThemedSectionTitle(stringResource(R.string.world_quick_prefs_thumbstick_section))
    val thumbstickEntries = ThumbstickPlacement.entries.map { placement ->
        SubViewEntry(
            id = placement.name.lowercase(),
            label = stringResource(placement.labelRes),
        )
    }
    ThemedSegmentedSubViewBar(
        entries = thumbstickEntries,
        selectedId = thumbstickPlacement.name.lowercase(),
        onSelect = { id ->
            ThumbstickPlacement.entries.firstOrNull { it.name.lowercase() == id }?.let(host::setThumbstickPlacement)
        },
        compact = true,
        hideOnLcars = false,
        testTagProvider = { entry -> "quick_prefs_thumbstick_${entry.id}" },
    )

    // Joystick Horizontal Mode (Turn / Strafe)
    ThemedSectionTitle(stringResource(R.string.world_quick_prefs_joystick_horizontal_section))
    val joystickHorizontalEntries = JoystickHorizontalMode.entries.map { mode ->
        SubViewEntry(
            id = mode.name.lowercase(),
            label = stringResource(
                if (mode == JoystickHorizontalMode.STRAFE) {
                    FeatureWorldToolsR.string.world_joystick_mode_strafe
                } else {
                    FeatureWorldToolsR.string.world_joystick_mode_turn
                },
            ),
        )
    }
    ThemedSegmentedSubViewBar(
        entries = joystickHorizontalEntries,
        selectedId = joystickHorizontalMode.name.lowercase(),
        onSelect = { id ->
            JoystickHorizontalMode.entries.firstOrNull { it.name.lowercase() == id }?.let {
                host.setJoystickHorizontalMode(it)
            }
        },
        compact = true,
        hideOnLcars = false,
        testTagProvider = { entry -> "quick_prefs_joystick_horizontal_${entry.id}" },
    )

    // Always Run toggle (2-tap access from Quick HUD chip)
    ThemedSwitchRow(
        title = stringResource(R.string.world_quick_prefs_always_run),
        summary = if (!rlvaCanAlwaysRun) stringResource(FeatureWorldToolsR.string.world_always_run_locked_cd) else null,
        checked = alwaysRun,
        enabled = rlvaCanAlwaysRun,
        onCheckedChange = { enabled -> host.session.setAlwaysRun(enabled) },
        modifier = Modifier.testTag("quick_prefs_always_run"),
    )

    // Double-Tap on Land (None / Auto-pilot Walk / Local Teleport)
    ThemedSectionTitle(stringResource(R.string.world_quick_prefs_double_tap_land_section))
    val doubleTapEntries = DoubleTapLandAction.entries.map { action ->
        SubViewEntry(
            id = action.name.lowercase(),
            label = stringResource(action.labelRes),
        )
    }
    ThemedSegmentedSubViewBar(
        entries = doubleTapEntries,
        selectedId = doubleTapLandAction.name.lowercase(),
        onSelect = { id ->
            DoubleTapLandAction.entries.firstOrNull { it.name.lowercase() == id }?.let(host::setDoubleTapLandAction)
        },
        compact = true,
        hideOnLcars = false,
        testTagProvider = { entry -> "quick_prefs_double_tap_land_${entry.id}" },
    )

    ThemedSwitchRow(
        title = stringResource(R.string.world_map_double_tap_teleport_title),
        summary = stringResource(R.string.world_map_double_tap_teleport_summary),
        checked = worldMapDoubleTapTeleport,
        onCheckedChange = host::setWorldMapDoubleTapTeleport,
        modifier = Modifier.testTag("quick_prefs_world_map_double_tap_teleport"),
    )
}

@Composable
internal fun QuickPrefsLookAtPrivacySection(host: ViewerHost) {
    val hideLookAtFromOthers by host.hideLookAtFromOthers.collectAsStateWithLifecycle()
    val dontSendAnyLookAt by host.dontSendAnyLookAt.collectAsStateWithLifecycle()
    val showLookAtCrosshairs by host.showLookAtCrosshairs.collectAsStateWithLifecycle()
    val showLookAtNames by host.showLookAtNames.collectAsStateWithLifecycle()
    val hideOwnLookAtCrosshair by host.hideOwnLookAtCrosshair.collectAsStateWithLifecycle()
    val showLookAtLines by host.showLookAtLines.collectAsStateWithLifecycle()
    val showSelectionBeam by host.showSelectionBeam.collectAsStateWithLifecycle()
    val privatePointAtTarget by host.privatePointAtTarget.collectAsStateWithLifecycle()

    ThemedSwitchRow(
        title = stringResource(R.string.world_quick_prefs_pointat_show_beam_title),
        summary = stringResource(R.string.world_quick_prefs_pointat_show_beam_summary),
        checked = showSelectionBeam,
        onCheckedChange = host::setShowSelectionBeam,
        modifier = Modifier.testTag("quick_prefs_pointat_show_beam"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.world_quick_prefs_pointat_private_title),
        summary = stringResource(R.string.world_quick_prefs_pointat_private_summary),
        checked = privatePointAtTarget,
        onCheckedChange = host::setPrivatePointAtTarget,
        modifier = Modifier.testTag("quick_prefs_pointat_private"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.world_quick_prefs_lookat_hide_others_title),
        summary = stringResource(R.string.world_quick_prefs_lookat_hide_others_summary),
        checked = hideLookAtFromOthers,
        onCheckedChange = host::setHideLookAtFromOthers,
        modifier = Modifier.testTag("quick_prefs_lookat_hide_others"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.world_quick_prefs_lookat_dont_send_any_title),
        summary = stringResource(R.string.world_quick_prefs_lookat_dont_send_any_summary),
        checked = dontSendAnyLookAt,
        onCheckedChange = host::setDontSendAnyLookAt,
        modifier = Modifier.testTag("quick_prefs_lookat_dont_send_any"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.world_quick_prefs_lookat_show_crosshairs_title),
        summary = stringResource(R.string.world_quick_prefs_lookat_show_crosshairs_summary),
        checked = showLookAtCrosshairs,
        onCheckedChange = host::setShowLookAtCrosshairs,
        modifier = Modifier.testTag("quick_prefs_lookat_show_crosshairs"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.world_quick_prefs_lookat_show_names_title),
        summary = stringResource(R.string.world_quick_prefs_lookat_show_names_summary),
        checked = showLookAtNames,
        onCheckedChange = host::setShowLookAtNames,
        modifier = Modifier.testTag("quick_prefs_lookat_show_names"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.world_quick_prefs_lookat_hide_own_title),
        summary = stringResource(R.string.world_quick_prefs_lookat_hide_own_summary),
        checked = hideOwnLookAtCrosshair,
        onCheckedChange = host::setHideOwnLookAtCrosshair,
        modifier = Modifier.testTag("quick_prefs_lookat_hide_own"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.world_quick_prefs_lookat_show_lines_title),
        summary = stringResource(R.string.world_quick_prefs_lookat_show_lines_summary),
        checked = showLookAtLines,
        onCheckedChange = host::setShowLookAtLines,
        modifier = Modifier.testTag("quick_prefs_lookat_show_lines"),
    )
}
