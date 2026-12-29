package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.batterySaverEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import kotlin.math.roundToInt

@Composable
internal fun rememberRenderBackendLabels(): RenderBackendLabels = RenderBackendLabels(
    sunMoonSummaryEs2 = stringResource(R.string.settings_graphics_backend_sun_moon_summary_es2),
    sunMoonSummaryGles = stringResource(R.string.settings_graphics_backend_sun_moon_summary_gles),
    sunMoonSummaryFilament = stringResource(R.string.settings_graphics_backend_sun_moon_summary_filament),
    projectorsSummaryEs2 = stringResource(R.string.settings_graphics_backend_sun_moon_summary_es2),
    projectorsSummaryGles = stringResource(R.string.settings_graphics_backend_projectors_summary_gles),
    projectorsSummaryFilament = stringResource(R.string.settings_graphics_backend_projectors_summary_filament),
    statusLine = stringResource(R.string.settings_graphics_backend_status_line),
    statusSuffixEs2 = stringResource(R.string.settings_graphics_backend_status_suffix_es2),
    statusSuffixGles = stringResource(R.string.settings_graphics_backend_status_suffix_gles),
    dynamicResolutionUnsupported = stringResource(R.string.settings_graphics_backend_dynamic_res_unsupported),
    dynamicSkyIblUnsupported = stringResource(R.string.settings_graphics_backend_dynamic_sky_ibl_unsupported),
    phototoolsNoticeEs2 = stringResource(R.string.settings_graphics_backend_phototools_notice_es2),
    phototoolsNoticeGles = stringResource(R.string.settings_graphics_backend_phototools_notice_gles),
    filamentOnlyBadge = stringResource(R.string.settings_graphics_badge_filament_only),
)

internal fun resolveDetectedTierLabelRes(
    tier: DeviceTier,
    isLowRamDevice: Boolean,
): Int = when (tier) {
    DeviceTier.CONSTRAINED -> if (isLowRamDevice) {
        R.string.settings_graphics_tier_low_ram
    } else {
        R.string.settings_graphics_tier_budget
    }

    DeviceTier.STANDARD -> R.string.settings_graphics_tier_mid_range

    DeviceTier.HIGH_END -> R.string.settings_graphics_tier_high_end
}

@Composable
internal fun GraphicsCapabilityBadgeKey.localizedLabel(): String = when (this) {
    GraphicsCapabilityBadgeKey.ES_3_0_PLUS -> "ES 3.0+"
    GraphicsCapabilityBadgeKey.FILAMENT_ONLY -> stringResource(R.string.settings_graphics_badge_filament_only)
    GraphicsCapabilityBadgeKey.BATTERY_SAVER -> stringResource(R.string.settings_graphics_badge_battery_saver)
    GraphicsCapabilityBadgeKey.THERMAL_THROTTLING -> stringResource(R.string.settings_graphics_badge_thermal_limit)
    GraphicsCapabilityBadgeKey.CONSTRAINED_TIER -> stringResource(R.string.settings_graphics_badge_constrained_tier)
    GraphicsCapabilityBadgeKey.VULKAN_BELOW_1_2 -> stringResource(R.string.settings_graphics_badge_vulkan_below_1_2)
    GraphicsCapabilityBadgeKey.GOVERNOR_BALANCED -> stringResource(R.string.settings_graphics_badge_governor_balanced)
    GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE -> stringResource(R.string.settings_graphics_badge_governor_conserve)
}

@StringRes
internal fun GovernorDegradationPriority.labelRes(): Int = when (this) {
    GovernorDegradationPriority.BALANCED -> R.string.settings_graphics_governor_priority_balanced
    GovernorDegradationPriority.PROTECT_AVATARS -> R.string.settings_graphics_governor_priority_protect_avatars
    GovernorDegradationPriority.PROTECT_WORLD -> R.string.settings_graphics_governor_priority_protect_world
}

@StringRes
internal fun GovernorDegradationPriority.summaryRes(): Int = when (this) {
    GovernorDegradationPriority.BALANCED -> R.string.settings_graphics_governor_priority_summary_balanced
    GovernorDegradationPriority.PROTECT_AVATARS -> R.string.settings_graphics_governor_priority_summary_protect_avatars
    GovernorDegradationPriority.PROTECT_WORLD -> R.string.settings_graphics_governor_priority_summary_protect_world
}

@Composable
internal fun BackendCapabilityBadge(
    label: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        shape = MaterialTheme.shapes.extraSmall,
        containerColor = cs.surfaceVariant,
        contentColor = cs.onSurfaceVariant,
        borderColor = cs.outlineVariant,
        modifier = modifier,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = density.compactSpacing, vertical = 2.dp),
        )
    }
}

@StringRes
internal fun FrameRateCap.labelRes(): Int = when (this) {
    FrameRateCap.AUTO -> R.string.frame_rate_cap_auto
    FrameRateCap.FPS_24 -> R.string.frame_rate_cap_24
    FrameRateCap.FPS_30 -> R.string.frame_rate_cap_30
    FrameRateCap.FPS_45 -> R.string.frame_rate_cap_45
    FrameRateCap.FPS_60 -> R.string.frame_rate_cap_60
}

@Composable
internal fun rememberGraphicsControlCapabilities(host: ViewerHost): GraphicsControlCapabilities {
    val renderBackendStatus by host.renderBackendStatus.collectAsStateWithLifecycle()
    val deviceTier by host.deviceTierState.collectAsStateWithLifecycle()
    val batterySaver by host.batterySaverEnabled.collectAsStateWithLifecycle()
    val displayTelemetry by host.displayPowerMonitor.telemetry.collectAsStateWithLifecycle()
    val backendLabels = rememberRenderBackendLabels()
    val effectiveBatterySaver = SharedFramePacingCoordinator.resolveEffectiveBatterySaver(
        batterySaverEnabled = batterySaver,
        telemetry = displayTelemetry,
    )
    val thermalProtectionActive = displayTelemetry.powerState.isThermalProtectionActive
    return remember(
        renderBackendStatus,
        deviceTier,
        effectiveBatterySaver,
        thermalProtectionActive,
        backendLabels,
    ) {
        resolveGraphicsControlCapabilities(
            status = renderBackendStatus,
            deviceTier = deviceTier,
            batterySaverEnabled = effectiveBatterySaver,
            labels = backendLabels,
            thermalProtectionActive = thermalProtectionActive,
        )
    }
}

@Composable
internal fun pbrMaterialsSummaryText(
    summaryKey: PbrMaterialsSummaryKey,
    vulkanVersionLabel: String,
): String = when (summaryKey) {
    PbrMaterialsSummaryKey.VULKAN_BELOW_1_2 -> stringResource(
        R.string.settings_graphics_pbr_materials_summary_vulkan_below_1_2,
        vulkanVersionLabel,
    )

    PbrMaterialsSummaryKey.ENABLED -> stringResource(
        R.string.settings_graphics_pbr_materials_summary_on,
    )

    PbrMaterialsSummaryKey.DISABLED -> stringResource(
        R.string.settings_graphics_pbr_materials_summary_off,
    )
}

@Composable
internal fun dynamicResolutionSummaryText(
    summaryKey: DynamicResolutionSummaryKey,
    backendCap: RenderBackendCapabilities,
    controlCap: GraphicsControlCapabilities,
): String? = when (summaryKey) {
    DynamicResolutionSummaryKey.UNSUPPORTED_ES2 -> backendCap.dynamicResolutionUnsupportedSummary

    DynamicResolutionSummaryKey.BATTERY_SAVER -> stringResource(R.string.settings_graphics_dynamic_res_summary_battery_saver)

    DynamicResolutionSummaryKey.THERMAL_THROTTLING -> stringResource(R.string.settings_graphics_dynamic_res_summary_thermal)

    DynamicResolutionSummaryKey.CONSTRAINED_TIER -> stringResource(
        R.string.settings_graphics_dynamic_res_summary_constrained,
        controlCap.dynamicResolutionMinScalePercent,
        controlCap.dynamicResolutionMaxScalePercent,
    )

    DynamicResolutionSummaryKey.ENABLED -> stringResource(R.string.settings_graphics_dynamic_res_summary_on)

    DynamicResolutionSummaryKey.DISABLED -> stringResource(R.string.settings_graphics_dynamic_res_summary_off)
}

@StringRes
internal fun glowBloomSummaryRes(summaryKey: GlowBloomSummaryKey): Int = when (summaryKey) {
    GlowBloomSummaryKey.BATTERY_SAVER -> R.string.settings_graphics_glow_summary_battery_saver
    GlowBloomSummaryKey.THERMAL_THROTTLING -> R.string.settings_graphics_glow_summary_thermal
    GlowBloomSummaryKey.CONSTRAINED_TIER -> R.string.settings_graphics_glow_summary_constrained
    GlowBloomSummaryKey.ENABLED -> R.string.settings_graphics_glow_summary_on
    GlowBloomSummaryKey.DISABLED -> R.string.settings_graphics_glow_summary_off
}

@StringRes
internal fun adaptiveExposureSummaryRes(summaryKey: AdaptiveExposureSummaryKey): Int = when (summaryKey) {
    AdaptiveExposureSummaryKey.UNSUPPORTED_ES2 -> R.string.settings_graphics_adaptive_exposure_summary_es2
    AdaptiveExposureSummaryKey.BATTERY_SAVER -> R.string.settings_graphics_adaptive_exposure_summary_battery_saver
    AdaptiveExposureSummaryKey.THERMAL_THROTTLING -> R.string.settings_graphics_adaptive_exposure_summary_thermal
    AdaptiveExposureSummaryKey.CONSTRAINED_TIER -> R.string.settings_graphics_adaptive_exposure_summary_constrained
    AdaptiveExposureSummaryKey.ENABLED -> R.string.settings_graphics_adaptive_exposure_summary_on
    AdaptiveExposureSummaryKey.DISABLED -> R.string.settings_graphics_adaptive_exposure_summary_off
}

@StringRes
internal fun antiAliasingSummaryRes(summaryKey: AntiAliasingSummaryKey): Int = when (summaryKey) {
    AntiAliasingSummaryKey.GLES -> R.string.settings_graphics_aa_summary_gles
    AntiAliasingSummaryKey.BATTERY_SAVER -> R.string.settings_graphics_aa_summary_battery_saver
    AntiAliasingSummaryKey.THERMAL_THROTTLING -> R.string.settings_graphics_aa_summary_thermal
    AntiAliasingSummaryKey.CONSTRAINED_TIER -> R.string.settings_graphics_aa_summary_constrained
    AntiAliasingSummaryKey.AVAILABLE -> R.string.settings_graphics_aa_summary
}

@StringRes
internal fun ssaoSummaryRes(summaryKey: SsaoSummaryKey): Int = when (summaryKey) {
    SsaoSummaryKey.UNSUPPORTED_ES2 -> R.string.settings_graphics_ssao_summary_gles
    SsaoSummaryKey.BATTERY_SAVER -> R.string.settings_graphics_ssao_summary_battery_saver
    SsaoSummaryKey.THERMAL_THROTTLING -> R.string.settings_graphics_ssao_summary_thermal
    SsaoSummaryKey.CONSTRAINED_TIER -> R.string.settings_graphics_ssao_summary_constrained
    SsaoSummaryKey.AVAILABLE -> R.string.settings_graphics_ssao_summary
}

@StringRes
internal fun ssrSummaryRes(summaryKey: SsrSummaryKey): Int = when (summaryKey) {
    SsrSummaryKey.UNSUPPORTED_ES2 -> R.string.settings_graphics_ssr_summary_gles
    SsrSummaryKey.BATTERY_SAVER -> R.string.settings_graphics_ssr_summary_battery_saver
    SsrSummaryKey.THERMAL_THROTTLING -> R.string.settings_graphics_ssr_summary_thermal
    SsrSummaryKey.CONSTRAINED_TIER -> R.string.settings_graphics_ssr_summary_constrained
    SsrSummaryKey.NEEDS_IBL -> R.string.settings_graphics_ssr_summary_needs_ibl
    SsrSummaryKey.ENABLED -> R.string.settings_graphics_ssr_summary_on
    SsrSummaryKey.DISABLED -> R.string.settings_graphics_ssr_summary_off
}

@StringRes
internal fun godRaysSummaryRes(summaryKey: OptionalPostFxSummaryKey): Int = when (summaryKey) {
    OptionalPostFxSummaryKey.BATTERY_SAVER -> R.string.settings_graphics_god_rays_summary_battery_saver
    OptionalPostFxSummaryKey.THERMAL_THROTTLING -> R.string.settings_graphics_god_rays_summary_thermal
    OptionalPostFxSummaryKey.CONSTRAINED_TIER -> R.string.settings_graphics_god_rays_summary_constrained
    OptionalPostFxSummaryKey.AVAILABLE -> R.string.settings_graphics_god_rays_summary
}

@StringRes
internal fun skyAuroraSummaryRes(summaryKey: OptionalPostFxSummaryKey): Int = when (summaryKey) {
    OptionalPostFxSummaryKey.BATTERY_SAVER -> R.string.settings_graphics_sky_aurora_summary_battery_saver
    OptionalPostFxSummaryKey.THERMAL_THROTTLING -> R.string.settings_graphics_sky_aurora_summary_thermal
    OptionalPostFxSummaryKey.CONSTRAINED_TIER -> R.string.settings_graphics_sky_aurora_summary_constrained
    OptionalPostFxSummaryKey.AVAILABLE -> R.string.settings_graphics_sky_aurora_summary
}

@StringRes
internal fun bloomStrengthSummaryRes(summaryKey: BloomStrengthSummaryKey): Int = when (summaryKey) {
    BloomStrengthSummaryKey.BATTERY_SAVER -> R.string.settings_graphics_bloom_strength_summary_battery_saver
    BloomStrengthSummaryKey.THERMAL_THROTTLING -> R.string.settings_graphics_bloom_strength_summary_thermal
    BloomStrengthSummaryKey.CONSTRAINED_TIER -> R.string.settings_graphics_bloom_strength_summary_constrained
    BloomStrengthSummaryKey.ENABLED -> R.string.settings_graphics_bloom_strength_summary_on
    BloomStrengthSummaryKey.NEEDS_GLOW -> R.string.settings_graphics_bloom_strength_summary_needs_glow
}

@Composable
internal fun GraphicsQualityMasterSlider(
    exactPreset: GraphicsPreset?,
    sliderLevel: Int,
    onApplyPreset: (GraphicsPreset) -> Unit,
) {
    val presetLabels = GraphicsPreset.entries.associateWith { stringResource(it.labelRes) }
    val customPresetPrefix = stringResource(R.string.settings_graphics_status_custom, "%1\$s")
    ThemedLabeledSlider(
        label = stringResource(R.string.settings_graphics_perf_vs_quality_label),
        summary = exactPreset?.let { stringResource(it.summaryRes) }
            ?: stringResource(R.string.settings_graphics_perf_vs_quality_custom_summary),
        value = sliderLevel.toFloat(),
        onValueChange = { raw ->
            onApplyPreset(GraphicsPreset.byLevel(raw.roundToInt()))
        },
        valueRange = 0f..GraphicsPreset.entries.lastIndex.toFloat(),
        steps = GraphicsPreset.entries.size - 2,
        unit = SliderValueUnit.INTEGER,
        valueFormatter = { v ->
            val p = GraphicsPreset.byLevel(v.roundToInt())
            val pLabel = presetLabels[p] ?: p.label
            if (exactPreset == null) customPresetPrefix.format(pLabel) else pLabel
        },
        sliderModifier = Modifier.testTag("settings_graphics_quality_slider"),
    )
}
