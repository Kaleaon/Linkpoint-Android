package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow

@Composable
internal fun AppearanceLayoutsDisplayToggles(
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
    val horizontalPad = LocalLinkpointLook.current.densityTokens.textButtonHorizontalPadding
    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        ThemedSwitchRow(
            title = stringResource(R.string.settings_compact_density_title),
            summary = stringResource(
                if (compactDensityEnabled) {
                    R.string.settings_compact_density_summary_on
                } else {
                    R.string.settings_compact_density_summary_off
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
        role = ThemedSurfaceRole.TILE,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        ThemedSwitchRow(
            title = stringResource(R.string.settings_large_type_title),
            summary = stringResource(
                if (largeTypeEnabled) {
                    R.string.settings_large_type_summary_on
                } else {
                    R.string.settings_large_type_summary_off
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
        role = ThemedSurfaceRole.TILE,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        ThemedSwitchRow(
            title = stringResource(R.string.settings_desktop_floaters_title),
            summary = stringResource(
                if (desktopFloatersEnabled) {
                    R.string.settings_desktop_floaters_summary_on
                } else {
                    R.string.settings_desktop_floaters_summary_off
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
        role = ThemedSurfaceRole.TILE,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        ThemedSwitchRow(
            title = stringResource(R.string.settings_reduce_motion),
            summary = stringResource(
                if (reduceMotionEnabled) {
                    R.string.settings_reduce_motion_enabled_summary
                } else {
                    R.string.settings_reduce_motion_disabled_summary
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
