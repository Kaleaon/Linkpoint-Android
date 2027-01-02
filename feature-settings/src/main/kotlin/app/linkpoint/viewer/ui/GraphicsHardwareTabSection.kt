package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.world.WorldRenderOptimization
import app.linkpoint.viewer.xr.OpenXrSessionManager
import app.linkpoint.viewer.xr.XrRuntimeKind

@Composable
internal fun GraphicsHardwareTabSection(
    host: ViewerHost,
    runtimePolicy: GraphicsRuntimePolicyState,
    disclosure: SettingsSubSectionDisclosureState = rememberSettingsSubSectionDisclosureState(),
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val vramBudgetMb by host.vramBudgetMb.collectAsStateWithLifecycle()
    val maxTextureDimension by host.maxTextureDimension.collectAsStateWithLifecycle()
    val stereoPreview by host.stereoPreviewEnabled.collectAsStateWithLifecycle()
    val xrIpdMm by host.xrIpdMm.collectAsStateWithLifecycle()
    val xrHeadTracking by host.xrHeadTrackingEnabled.collectAsStateWithLifecycle()
    val xrStatus = remember(ctx) { OpenXrSessionManager(ctx).status.value }
    val controlCap = runtimePolicy.capabilities

    val effectiveVramMb = controlCap.effectiveVramBudgetMb(vramBudgetMb)
    val vramCapped = effectiveVramMb < vramBudgetMb
    val vramBadgeLabel = if (vramCapped) {
        controlCap.vramBudgetBadgeKey?.localizedLabel()
    } else {
        null
    }
    val vramEffectiveLabel = if (vramCapped) {
        viewerStringResource(
            "settings_graphics_slider_effective_value",
            "%1\$s (active %2\$s)",
            AccessibleControlsDefaults.formatSliderValue(vramBudgetMb.toFloat(), SliderValueUnit.MEGABYTES),
            AccessibleControlsDefaults.formatSliderValue(effectiveVramMb.toFloat(), SliderValueUnit.MEGABYTES),
        )
    } else {
        null
    }
    val vramSummary = vramBudgetSummaryText(
        summaryKey = if (vramCapped) controlCap.vramBudgetSummaryKey else VramBudgetSummaryKey.UNRESTRICTED,
        maxAllowedVramMb = controlCap.maxAllowedVramBudgetMb,
    )
    val textureBadgeLabel = controlCap.textureResolutionBadgeKey?.localizedLabel()
    val effectiveTextureDimension = controlCap.effectiveMaxTextureDimension(maxTextureDimension)
    val memoryOverrideCount = if (effectiveTextureDimension != 1024) 1 else 0
    ThemedAccordionSection(
        title = viewerStringResource("settings_graphics_max_texture_res_title", "Maximum Texture Resolution"),
        expanded = disclosure.isExpanded(SettingsSubSectionIds.GRAPHICS_HARDWARE_MEMORY_TEXTURES),
        onToggle = { disclosure.toggle(SettingsSubSectionIds.GRAPHICS_HARDWARE_MEMORY_TEXTURES) },
        activeCount = memoryOverrideCount,
        hasActiveOverride = memoryOverrideCount > 0,
        modifier = Modifier.testTag("settings_graphics_accordion_memory_textures"),
    ) {
        ThemedLabeledSlider(
            label = viewerStringResource("settings_graphics_vram_budget_label", "GPU Texture Memory (VRAM Budget)"),
            summary = vramSummary,
            value = vramBudgetMb.toFloat(),
            onValueChange = { host.setVramBudgetMb(it.toInt()) },
            valueRange = 64f..1024f,
            unit = SliderValueUnit.MEGABYTES,
            valueFormatter = vramEffectiveLabel?.let { label -> { label } },
            titleAccessory = vramBadgeLabel?.let { badgeLabel ->
                {
                    BackendCapabilityBadge(
                        label = badgeLabel,
                        modifier = Modifier.testTag("settings_vram_budget_badge"),
                    )
                }
            },
            sliderModifier = Modifier.testTag("settings_vram_slider"),
        )
        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                ThemedSectionTitle(
                    title = viewerStringResource("settings_graphics_max_texture_res_title", "Maximum Texture Resolution"),
                    modifier = Modifier.weight(1f, fill = false),
                )
                textureBadgeLabel?.let { badgeLabel ->
                    BackendCapabilityBadge(
                        label = badgeLabel,
                        modifier = Modifier.testTag("settings_max_texture_res_badge"),
                    )
                }
            }
            ThemedSegmentedSelector(
                options = WorldRenderOptimization.TEXTURE_RESOLUTION_TIERS.map { dim ->
                    ThemedSegmentedOption(
                        value = dim,
                        label = "${dim}px",
                        enabled = controlCap.isTextureDimensionEnabled(dim),
                        testTag = "settings_max_texture_dim_$dim",
                    )
                },
                selectedValue = effectiveTextureDimension,
                onSelect = { host.setMaxTextureDimension(it) },
                role = Role.RadioButton,
                compact = true,
            )
            Text(
                text = textureResolutionSummaryText(
                    summaryKey = controlCap.textureResolutionSummaryKey,
                    maxAllowedDimension = controlCap.maxAllowedTextureDimension,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("settings_max_texture_res_summary"),
            )
        }
        GraphicsHardwarePromotedControls(
            host = host,
            controlCap = controlCap,
        )
    }

    val effectiveStereoPreview = controlCap.effectiveStereoPreviewChecked(stereoPreview)
    val openXrOverrideCount = (if (effectiveStereoPreview) 1 else 0) + (if (xrHeadTracking) 1 else 0)
    ThemedAccordionSection(
        title = viewerStringResource("settings_graphics_openxr_stereo", "OpenXR / Stereo Dual-Eye Mode"),
        expanded = disclosure.isExpanded(SettingsSubSectionIds.GRAPHICS_HARDWARE_OPENXR_STEREO),
        onToggle = { disclosure.toggle(SettingsSubSectionIds.GRAPHICS_HARDWARE_OPENXR_STEREO) },
        activeCount = openXrOverrideCount,
        hasActiveOverride = openXrOverrideCount > 0,
        modifier = Modifier.testTag("settings_graphics_accordion_openxr_stereo"),
    ) {
        val xrRuntimeLabel = if (xrStatus.runtimeKind == XrRuntimeKind.OPENXR_PACKAGE) {
            stringResource(
                xrStatus.runtimeKind.labelRes,
                xrStatus.runtimePackage ?: xrStatus.runtimeName,
            )
        } else {
            stringResource(xrStatus.runtimeKind.labelRes)
        }
        val stereoBadgeLabel = controlCap.stereoPreviewBadgeKey?.localizedLabel()
        ThemedSwitchRow(
            title = viewerStringResource("settings_graphics_openxr_stereo", "OpenXR / Stereo Dual-Eye Mode"),
            summary = stereoPreviewSummaryText(
                summaryKey = controlCap.stereoPreviewSummaryKey(stereoPreview),
                xrRuntimeLabel = xrRuntimeLabel,
                xrIpdMm = xrIpdMm,
            ),
            checked = effectiveStereoPreview,
            enabled = controlCap.stereoPreviewEnabled,
            onCheckedChange = { host.setStereoPreviewEnabled(it) },
            titleAccessory = stereoBadgeLabel?.let { badgeLabel ->
                { BackendCapabilityBadge(badgeLabel) }
            },
            modifier = Modifier.testTag("settings_stereo_toggle"),
        )
        if (effectiveStereoPreview) {
            ThemedLabeledSlider(
                label = viewerStringResource("settings_graphics_ipd_label", "Interpupillary Distance (IPD)"),
                value = xrIpdMm,
                onValueChange = { host.setXrIpdMm(it) },
                valueRange = 55f..74f,
                unit = SliderValueUnit.MILLIMETERS,
                sliderModifier = Modifier.testTag("settings_xr_ipd_slider"),
            )
            ThemedSwitchRow(
                title = viewerStringResource("settings_graphics_imu_head_tracking", "Hardware IMU Head Tracking"),
                summary = if (xrStatus.hasRotationSensor) {
                    viewerStringResource("settings_graphics_imu_head_tracking_summary_available", "Uses device rotation sensor to steer stereo view")
                } else {
                    viewerStringResource("settings_graphics_imu_head_tracking_summary_unavailable", "No rotation-vector sensor detected on this device")
                },
                checked = xrHeadTracking,
                onCheckedChange = { host.setXrHeadTrackingEnabled(it) },
                enabled = xrStatus.hasRotationSensor,
                modifier = Modifier.testTag("settings_xr_headtrack_toggle"),
            )
        }
    }
}
