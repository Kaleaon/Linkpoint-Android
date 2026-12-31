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
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedRadioRow
import app.linkpoint.feature.settings.R as FeatureSettingsR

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

        SunMoonShadowSummaryKey.BATTERY_SAVER -> stringResource(FeatureSettingsR.string.settings_graphics_shadow_sun_moon_summary_battery_saver)

        SunMoonShadowSummaryKey.THERMAL_THROTTLING -> stringResource(FeatureSettingsR.string.settings_graphics_shadow_sun_moon_summary_thermal)

        SunMoonShadowSummaryKey.CONSTRAINED_TIER -> stringResource(
            if (controlCap.sunMoonShadowEnabled) {
                FeatureSettingsR.string.settings_graphics_shadow_sun_moon_summary_constrained_filament
            } else {
                FeatureSettingsR.string.settings_graphics_shadow_sun_moon_summary_constrained
            },
        )
    }
    val projectorsSummary = when (controlCap.projectorsShadowSummaryKey) {
        ProjectorsShadowSummaryKey.UNSUPPORTED_ES2,
        ProjectorsShadowSummaryKey.AVAILABLE,
        -> backendCap.projectorsSummary

        ProjectorsShadowSummaryKey.BATTERY_SAVER -> stringResource(FeatureSettingsR.string.settings_graphics_shadow_projectors_summary_battery_saver)

        ProjectorsShadowSummaryKey.THERMAL_THROTTLING -> stringResource(FeatureSettingsR.string.settings_graphics_shadow_projectors_summary_thermal)

        ProjectorsShadowSummaryKey.CONSTRAINED_TIER -> stringResource(FeatureSettingsR.string.settings_graphics_shadow_projectors_summary_constrained)
    }
    Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
        Text(
            text = SettingsThemeStyle.formatTitle(
                stringResource(FeatureSettingsR.string.settings_graphics_shadows_title),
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
                    stringResource(FeatureSettingsR.string.settings_graphics_shadow_option_none),
                    stringResource(FeatureSettingsR.string.settings_graphics_shadow_option_none_summary),
                ),
                Triple(1, stringResource(FeatureSettingsR.string.settings_graphics_shadow_option_sun_moon), sunMoonSummary),
                Triple(
                    2,
                    stringResource(FeatureSettingsR.string.settings_graphics_shadow_option_sun_moon_projectors),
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
                label = stringResource(FeatureSettingsR.string.settings_graphics_shadow_scale_label),
                value = shadowScale,
                onValueChange = onShadowScaleChange,
                valueRange = 0.5f..1.5f,
                unit = SliderValueUnit.MULTIPLIER,
                sliderModifier = Modifier.testTag("settings_shadow_scale_slider"),
            )
        }
    }
}
