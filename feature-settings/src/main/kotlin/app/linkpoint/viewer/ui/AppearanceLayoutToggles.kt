package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.viewerStringResource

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
                title = viewerStringResource("settings_compact_density_title", "Compact density mode"),
                summary = stringResource(
                    if (compactDensityEnabled) {
                        ViewerResourceBridge.stringResByName("settings_compact_density_summary_on", "Enabled — tighter margins and list spacing across all layouts while keeping 48dp touch targets")
                    } else {
                        ViewerResourceBridge.stringResByName("settings_compact_density_summary_off", "Layout default spacing — turn on for tighter margins and list spacing across all layouts")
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
                title = viewerStringResource("settings_large_type_title", "Large type"),
                summary = stringResource(
                    if (largeTypeEnabled) {
                        ViewerResourceBridge.stringResByName("settings_large_type_summary_on", "Enabled — scales body text to 18sp and raises small labels to 14sp across all layout packs")
                    } else {
                        ViewerResourceBridge.stringResByName("settings_large_type_summary_off", "Default type scale — turn on for larger 18sp body text and 14sp small labels across all layout packs")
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
                title = viewerStringResource("settings_desktop_floaters_title", "Desktop floaters"),
                summary = stringResource(
                    if (desktopFloatersEnabled) {
                        ViewerResourceBridge.stringResByName("settings_desktop_floaters_summary_on", "Show overlapping floating tool windows over the 3D world on 1440dp and wider screens")
                    } else {
                        ViewerResourceBridge.stringResByName("settings_desktop_floaters_summary_off", "Use the two-pane split cockpit on 1440dp and wider screens")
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
                        ViewerResourceBridge.stringResByName("settings_reduce_motion_enabled_summary", "Enabled — decorative branding and recovery animations snap to static frames immediately")
                    } else {
                        ViewerResourceBridge.stringResByName("settings_reduce_motion_disabled_summary", "Follows Android Remove Animations setting; turn on to disable non-essential motion in Linkpoint")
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
