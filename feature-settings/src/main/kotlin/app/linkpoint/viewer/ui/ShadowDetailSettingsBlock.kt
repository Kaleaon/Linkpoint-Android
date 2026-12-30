package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedRadioRow
import app.linkpoint.viewer.ui.components.viewerStringResource

@Composable
fun ShadowDetailSettingsBlock(
    backendCap: RenderBackendCapabilities,
    controlCap: GraphicsControlCapabilities,
    effectiveShadowDetail: Int,
    shadowScale: Float,
    onSelectShadowDetail: (Int) -> Unit,
    onShadowScaleChange: (Float) -> Unit,
) {
    val layout = LocalLinkpointLayout.current
    val sunMoonSummary = when (controlCap.sunMoonShadowSummaryKey) {
        SunMoonShadowSummaryKey.UNSUPPORTED_ES2,
        SunMoonShadowSummaryKey.AVAILABLE,
        -> backendCap.sunMoonSummary

        SunMoonShadowSummaryKey.BATTERY_SAVER -> viewerStringResource(
            "settings_graphics_shadow_sun_moon_summary_battery_saver",
            "Sun/Moon shadows are paused while Battery Saver is active",
        )

        SunMoonShadowSummaryKey.THERMAL_THROTTLING -> viewerStringResource(
            "settings_graphics_shadow_sun_moon_summary_thermal",
            "Sun/Moon shadows are paused while thermal protection is active",
        )

        SunMoonShadowSummaryKey.CONSTRAINED_TIER -> stringResource(
            if (controlCap.sunMoonShadowEnabled) {
                ViewerResourceBridge.stringResByName("settings_graphics_shadow_sun_moon_summary_constrained_filament", "Sun/Moon shadows are limited to 1 cascade on constrained devices to protect framerate")
            } else {
                ViewerResourceBridge.stringResByName("settings_graphics_shadow_sun_moon_summary_constrained", "OpenGL ES Sun/Moon shadows are disabled on constrained devices to protect framerate")
            },
        )
    }
    val projectorsSummary = when (controlCap.projectorsShadowSummaryKey) {
        ProjectorsShadowSummaryKey.UNSUPPORTED_ES2,
        ProjectorsShadowSummaryKey.AVAILABLE,
        -> backendCap.projectorsSummary

        ProjectorsShadowSummaryKey.BATTERY_SAVER -> viewerStringResource(
            "settings_graphics_shadow_projectors_summary_battery_saver",
            "Spot projector shadows are paused while Battery Saver is active",
        )

        ProjectorsShadowSummaryKey.THERMAL_THROTTLING -> viewerStringResource(
            "settings_graphics_shadow_projectors_summary_thermal",
            "Spot projector shadows are paused while thermal protection is active",
        )

        ProjectorsShadowSummaryKey.CONSTRAINED_TIER -> viewerStringResource(
            "settings_graphics_shadow_projectors_summary_constrained",
            "Spot projector shadows are disabled on constrained devices to protect framerate",
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
        Text(
            text = SettingsThemeStyle.formatTitle(
                viewerStringResource("settings_graphics_shadows_title", "Shadows"),
                layout,
            ),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            val shadowOptions = listOf(
                Triple(
                    0,
                    viewerStringResource("settings_graphics_shadow_option_none", "None"),
                    viewerStringResource("settings_graphics_shadow_option_none_summary", "No shadow maps (fastest)"),
                ),
                Triple(1, viewerStringResource("settings_graphics_shadow_option_sun_moon", "Sun / Moon"), sunMoonSummary),
                Triple(
                    2,
                    viewerStringResource("settings_graphics_shadow_option_sun_moon_projectors", "Sun / Moon + Projectors"),
                    projectorsSummary,
                ),
            )
            for ((v, label, note) in shadowOptions) {
                val optionEnabled = when (v) {
                    0 -> true
                    1 -> controlCap.sunMoonShadowEnabled
                    else -> controlCap.projectorsShadowEnabled
                }
                val badge = when (v) {
                    1 -> controlCap.sunMoonShadowBadgeKey?.localizedLabel()
                    2 -> controlCap.projectorsShadowBadgeKey?.localizedLabel()
                    else -> null
                }
                ThemedRadioRow(
                    title = label,
                    summary = note,
                    selected = effectiveShadowDetail == v,
                    enabled = optionEnabled,
                    onClick = { onSelectShadowDetail(v) },
                    titleAccessory = badge?.let { badgeLabel ->
                        { BackendCapabilityBadge(badgeLabel) }
                    },
                    modifier = Modifier.testTag("settings_shadow_detail_$v"),
                )
            }
        }
        if (effectiveShadowDetail >= 1 && controlCap.sunMoonShadowEnabled) {
            Spacer(Modifier.height(LocalLinkpointLook.current.densityTokens.microSpacing))
            ThemedLabeledSlider(
                label = viewerStringResource("settings_graphics_shadow_scale_label", "Shadow Map Resolution Scale"),
                value = shadowScale,
                onValueChange = onShadowScaleChange,
                valueRange = 0.5f..1.5f,
                unit = SliderValueUnit.MULTIPLIER,
                sliderModifier = Modifier.testTag("settings_shadow_scale_slider"),
            )
        }
    }
}
