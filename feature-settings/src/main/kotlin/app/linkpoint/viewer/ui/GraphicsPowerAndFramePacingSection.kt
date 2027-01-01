package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.world.AndroidGameMode
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.VSyncMode

@Composable
internal fun GraphicsPowerAndFramePacingSection(
    host: ViewerHost,
    batterySaver: Boolean,
    runtimePolicy: GraphicsRuntimePolicyState,
) {
    val cs = MaterialTheme.colorScheme
    val vsyncMode by host.vsyncMode.collectAsStateWithLifecycle()
    val frameRateCap by host.frameRateCap.collectAsStateWithLifecycle()
    val governorDegradationPriority by host.governorDegradationPriority.collectAsStateWithLifecycle()
    val displayTelemetry = runtimePolicy.displayTelemetry
    val previewVSyncDecision = runtimePolicy.vsyncDecision
    val controlCap = runtimePolicy.capabilities
    val thermalProtectionActive = controlCap.thermalProtectionActive

    val batterySaverBadgeLabel = controlCap.batterySaverBadgeKey?.localizedLabel()
    val batterySaverSystemSummary = batterySaverQuickPrefsSummaryText(
        controlCap.batterySaverSummaryKey(batterySaver),
    )
    ThemedSwitchRow(
        title = viewerStringResource("settings_graphics_badge_battery_saver", "Battery Saver"),
        summary = batterySaverSystemSummary ?: if (batterySaver) {
            viewerStringResource("settings_graphics_battery_saver_summary_active", "Active — 3D resolution reduced (50%–72% scale) and framerate capped at 30 FPS to extend mobile battery life")
        } else {
            viewerStringResource("settings_graphics_battery_saver_summary_off", "Off — reduces 3D render resolution and caps framerate to 30 FPS for mobile power efficiency")
        },
        checked = controlCap.effectiveBatterySaverChecked(batterySaver),
        enabled = controlCap.isBatterySaverControlEnabled,
        onCheckedChange = { host.setBatterySaverEnabled(it) },
        titleAccessory = batterySaverBadgeLabel?.let { badgeLabel ->
            { BackendCapabilityBadge(badgeLabel) }
        },
        modifier = Modifier.testTag("settings_battery_saver_toggle"),
    )

    Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
        ThemedSectionTitle(viewerStringResource("settings_graphics_section_vsync", "V-Sync & Frame Pacing"))
        ThemedSegmentedSelector(
            options = VSyncMode.entries.map { mode ->
                ThemedSegmentedOption(
                    value = mode,
                    label = stringResource(mode.shortLabelRes),
                    testTag = "settings_vsync_${mode.key}",
                )
            },
            selectedValue = vsyncMode,
            onSelect = { host.setVSyncMode(it) },
            role = Role.RadioButton,
            compact = true,
        )
        val powerLabel = formatPowerTelemetryLabel(
            displayTelemetry = displayTelemetry,
            thermalProtectionActive = thermalProtectionActive,
        )
        val gameModeLabelRes = when (displayTelemetry.powerState.gameMode) {
            AndroidGameMode.STANDARD -> ViewerResourceBridge.stringResByName("settings_graphics_game_mode_standard", "Standard")
            AndroidGameMode.PERFORMANCE -> ViewerResourceBridge.stringResByName("settings_graphics_game_mode_performance", "Performance")
            AndroidGameMode.BATTERY -> ViewerResourceBridge.stringResByName("settings_graphics_game_mode_battery", "Battery")
            AndroidGameMode.CUSTOM -> ViewerResourceBridge.stringResByName("settings_graphics_game_mode_custom", "Custom")
            AndroidGameMode.UNSUPPORTED -> null
        }
        if (gameModeLabelRes != null) {
            val gameModeName = stringResource(gameModeLabelRes)
            val badgeBg = when (displayTelemetry.powerState.gameMode) {
                AndroidGameMode.PERFORMANCE -> cs.primaryContainer
                AndroidGameMode.BATTERY -> cs.tertiaryContainer
                else -> cs.secondaryContainer
            }
            val badgeFg = when (displayTelemetry.powerState.gameMode) {
                AndroidGameMode.PERFORMANCE -> cs.onPrimaryContainer
                AndroidGameMode.BATTERY -> cs.onTertiaryContainer
                else -> cs.onSecondaryContainer
            }
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                containerColor = badgeBg,
                contentColor = badgeFg,
                useDefaultBorder = false,
                allowBorderlessInBrutalist = false,
                modifier = Modifier.testTag("settings_game_mode_badge"),
            ) {
                Text(
                    text = viewerStringResource("settings_graphics_game_mode_badge", "Game Mode: %1\$s", gameModeName),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = badgeFg,
                    modifier = Modifier.padding(
                        horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                        vertical = LocalLinkpointLook.current.densityTokens.microSpacing,
                    ),
                )
            }
        }
        val vsyncBadgeLabel = formatVSyncBadgeLabel(previewVSyncDecision)
        Text(
            text = viewerStringResource("settings_graphics_settings_live_target", "%1\$s. Live target: %2\$s (%3\$s).", stringResource(vsyncMode.summaryRes), vsyncBadgeLabel, powerLabel),
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("settings_vsync_live_summary"),
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
        val frameRateCapBadgeLabel = runtimePolicy.frameRateCapBadgeKey?.localizedLabel()
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.compactSpacing),
        ) {
            ThemedSectionTitle(
                title = viewerStringResource("frame_rate_cap_title", "Frame Rate Cap"),
                modifier = Modifier.weight(1f, fill = false),
            )
            frameRateCapBadgeLabel?.let { badgeLabel ->
                BackendCapabilityBadge(
                    label = badgeLabel,
                    modifier = Modifier.testTag("settings_frame_rate_cap_badge"),
                    mergeSemantics = true,
                )
            }
        }
        ThemedSegmentedSelector(
            options = FrameRateCap.entries.map { cap ->
                ThemedSegmentedOption(
                    value = cap,
                    label = stringResource(cap.labelRes()),
                    testTag = "settings_frame_rate_cap_${cap.key}",
                )
            },
            selectedValue = frameRateCap,
            onSelect = { host.setFrameRateCap(it) },
            role = Role.RadioButton,
            compact = true,
        )
        Text(
            text = viewerStringResource("frame_rate_cap_summary", "Caps viewport FPS independently of Battery Saver without reducing render resolution or visual effects. Lower power limits still take priority."),
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("settings_frame_rate_cap_summary"),
        )
        Text(
            text = formatVSyncLiveTargetCompactText(
                decision = previewVSyncDecision,
                displayTelemetry = displayTelemetry,
                thermalProtectionActive = thermalProtectionActive,
            ),
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("settings_frame_rate_cap_live_summary"),
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
        ThemedSectionTitle(viewerStringResource("settings_graphics_governor_priority_title", "Load Priority"))
        ThemedSegmentedSelector(
            options = GovernorDegradationPriority.entries.map { priority ->
                ThemedSegmentedOption(
                    value = priority,
                    label = stringResource(priority.labelRes()),
                    testTag = "settings_governor_priority_${priority.key}",
                )
            },
            selectedValue = governorDegradationPriority,
            onSelect = { host.setGovernorDegradationPriority(it) },
            role = Role.RadioButton,
            compact = true,
        )
        Text(
            text = stringResource(governorDegradationPriority.summaryRes()),
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("settings_governor_priority_summary"),
        )
    }
}
