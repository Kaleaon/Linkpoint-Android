package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.feature.settings.R as FeatureSettingsR

@Composable
fun AppearanceLayoutsDisplayToggles(
    compactDensityEnabled: Boolean,
    largeTypeEnabled: Boolean,
    desktopFloatersEnabled: Boolean,
    reduceMotionEnabled: Boolean,
    onToggleCompactDensity: (Boolean) -> Unit,
    onToggleLargeType: (Boolean) -> Unit,
    onToggleDesktopFloaters: (Boolean) -> Unit,
    onToggleReduceMotion: (Boolean) -> Unit,
    performHaptic: (HapticEffect) -> Unit,
) {
    val look = LocalLinkpointLook.current
    val horizontalPad = look.densityTokens.textButtonHorizontalPadding
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
    ) {
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            modifier = Modifier.fillMaxWidth(),
        ) {
            ThemedSwitchRow(
                title = stringResource(FeatureSettingsR.string.settings_compact_density_title),
                summary = stringResource(
                    if (compactDensityEnabled) {
                        FeatureSettingsR.string.settings_compact_density_summary_on
                    } else {
                        FeatureSettingsR.string.settings_compact_density_summary_off
                    },
                ),
                checked = compactDensityEnabled,
                onCheckedChange = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    onToggleCompactDensity(it)
                },
                modifier = Modifier
                    .padding(horizontal = horizontalPad)
                    .testTag("appearance_compact_density_switch"),
            )
        }
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            modifier = Modifier.fillMaxWidth(),
        ) {
            ThemedSwitchRow(
                title = stringResource(FeatureSettingsR.string.settings_large_type_title),
                summary = stringResource(
                    if (largeTypeEnabled) {
                        FeatureSettingsR.string.settings_large_type_summary_on
                    } else {
                        FeatureSettingsR.string.settings_large_type_summary_off
                    },
                ),
                checked = largeTypeEnabled,
                onCheckedChange = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    onToggleLargeType(it)
                },
                modifier = Modifier
                    .padding(horizontal = horizontalPad)
                    .testTag("appearance_large_type_switch"),
            )
        }
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            modifier = Modifier.fillMaxWidth(),
        ) {
            ThemedSwitchRow(
                title = stringResource(FeatureSettingsR.string.settings_desktop_floaters_title),
                summary = stringResource(
                    if (desktopFloatersEnabled) {
                        FeatureSettingsR.string.settings_desktop_floaters_summary_on
                    } else {
                        FeatureSettingsR.string.settings_desktop_floaters_summary_off
                    },
                ),
                checked = desktopFloatersEnabled,
                onCheckedChange = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    onToggleDesktopFloaters(it)
                },
                modifier = Modifier
                    .padding(horizontal = horizontalPad)
                    .testTag("appearance_desktop_floaters_switch"),
            )
        }
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            modifier = Modifier.fillMaxWidth(),
        ) {
            ThemedSwitchRow(
                title = viewerStringResource("settings_reduce_motion", "Reduce motion"),
                summary = stringResource(
                    if (reduceMotionEnabled) {
                        FeatureSettingsR.string.settings_reduce_motion_enabled_summary
                    } else {
                        FeatureSettingsR.string.settings_reduce_motion_disabled_summary
                    },
                ),
                checked = reduceMotionEnabled,
                onCheckedChange = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    onToggleReduceMotion(it)
                },
                modifier = Modifier
                    .padding(horizontal = horizontalPad)
                    .testTag("appearance_reduce_motion_switch"),
            )
        }
    }
}
