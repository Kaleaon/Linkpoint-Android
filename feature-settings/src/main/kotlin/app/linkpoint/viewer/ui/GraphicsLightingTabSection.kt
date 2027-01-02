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
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.scene.BOUNCE_LIGHT_OFF
import app.linkpoint.core.scene.BOUNCE_LIGHT_STRONG
import app.linkpoint.core.scene.BOUNCE_LIGHT_TINT
import app.linkpoint.core.scene.clampBounceLightLevel
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.world.AntiAliasingMode
import app.linkpoint.viewer.world.RenderSettingBounds
import app.linkpoint.viewer.world.SsaoQuality
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
internal fun GraphicsLightingTabSection(
    host: ViewerHost,
    runtimePolicy: GraphicsRuntimePolicyState,
    disclosure: SettingsSubSectionDisclosureState = rememberSettingsSubSectionDisclosureState(),
) {
    val cs = MaterialTheme.colorScheme
    val skyIbl by host.dynamicSkyIbl.collectAsStateWithLifecycle()
    val renderAttachedLights by host.renderAttachedLights.collectAsStateWithLifecycle()
    val maxLocalLights by host.maxLocalLights.collectAsStateWithLifecycle()
    val shadowDetail by host.shadowDetail.collectAsStateWithLifecycle()
    val shadowScale by host.shadowResolutionScale.collectAsStateWithLifecycle()
    val glowOn by host.glowOn.collectAsStateWithLifecycle()
    val bounceLightLevel by host.bounceLightLevel.collectAsStateWithLifecycle()
    val adaptiveExposure by host.adaptiveExposure.collectAsStateWithLifecycle()
    val dynamicResolution by host.dynamicResolutionEnabled.collectAsStateWithLifecycle()
    val antiAliasingMode by host.antiAliasingMode.collectAsStateWithLifecycle()
    val ssaoQuality by host.ssaoQuality.collectAsStateWithLifecycle()
    val ssrEnabled by host.ssrEnabled.collectAsStateWithLifecycle()
    val cinematicLook by host.cinematicLook.collectAsStateWithLifecycle()
    val auroraSettings by host.auroraSettings.collectAsStateWithLifecycle()

    val controlCap = runtimePolicy.capabilities
    val backendCap = controlCap.backend
    val effectiveShadowDetail = controlCap.effectiveShadowDetail(shadowDetail)
    val windowSize = LocalWindowInfo.current.containerSize
    val displayMetrics = LocalContext.current.resources.displayMetrics
    val viewportWidthPx = if (windowSize.width > 0) windowSize.width else displayMetrics.widthPixels
    val viewportHeightPx = if (windowSize.height > 0) windowSize.height else displayMetrics.heightPixels
    val initialGpuOverloaded = remember(host) { host.latestWorldStats.value.gpuOverloaded == true }
    val gpuOverloadedFlow = remember(host) {
        host.latestWorldStats
            .map { it.gpuOverloaded == true }
            .distinctUntilChanged()
    }
    val gpuOverloaded by gpuOverloadedFlow.collectAsStateWithLifecycle(initialValue = initialGpuOverloaded)

    backendCap.statusLine?.let { statusText ->
        ThemedInlineStatusBanner(
            message = statusText,
            tone = StatusBadgeTone.PRIMARY,
            icon = null,
            textStyle = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
            modifier = Modifier.testTag("settings_lighting_gles_status"),
        )
    }
    val skyShadowsOverrideCount = (if (!renderAttachedLights) 1 else 0) +
        (if (RenderSettingBounds.clampMaxLocalLights(maxLocalLights) != RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO) 1 else 0)
    ThemedAccordionSection(
        title = viewerStringResource("settings_graphics_local_attached_lights_title", "Local & Attached Lights"),
        expanded = disclosure.isExpanded(SettingsSubSectionIds.GRAPHICS_LIGHTING_SKY_SHADOWS),
        onToggle = { disclosure.toggle(SettingsSubSectionIds.GRAPHICS_LIGHTING_SKY_SHADOWS) },
        activeCount = skyShadowsOverrideCount,
        hasActiveOverride = skyShadowsOverrideCount > 0,
        modifier = Modifier.testTag("settings_graphics_accordion_sky_shadows"),
    ) {
        ThemedSwitchRow(
            title = viewerStringResource("settings_graphics_atmospheric_sky", "Atmospheric / Dynamic Sky Lighting"),
            summary = when {
                !backendCap.dynamicSkyIblEnabled -> backendCap.dynamicSkyIblUnsupportedSummary
                skyIbl -> viewerStringResource("settings_graphics_atmospheric_sky_summary_active", "Sky, reflections and IBL lighting follow the region's EEP day cycle")
                else -> viewerStringResource("settings_graphics_atmospheric_sky_summary_off", "Off — flat sky and legacy ambient lighting")
            },
            checked = if (backendCap.dynamicSkyIblEnabled) skyIbl else false,
            enabled = backendCap.dynamicSkyIblEnabled,
            onCheckedChange = { host.setDynamicSkyIbl(it) },
            titleAccessory = backendCap.dynamicSkyIblBadge?.let { badgeLabel ->
                { BackendCapabilityBadge(badgeLabel) }
            },
            modifier = Modifier.testTag("settings_sky_ibl_toggle"),
        )
        LocalAndAttachedLightsBlock(
            renderAttachedLights = renderAttachedLights,
            maxLocalLights = maxLocalLights,
            localLightsState = runtimePolicy.localLights,
            onRenderAttachedLightsChange = host::setRenderAttachedLights,
            onMaxLocalLightsChange = host::setMaxLocalLights,
        )
        ShadowDetailSettingsBlock(
            backendCap = backendCap,
            controlCap = controlCap,
            effectiveShadowDetail = effectiveShadowDetail,
            shadowScale = shadowScale,
            onSelectShadowDetail = { host.setShadowDetail(it) },
            onShadowScaleChange = { host.setShadowResolutionScale(it) },
            viewportWidthPx = viewportWidthPx,
            viewportHeightPx = viewportHeightPx,
            gpuOverloaded = gpuOverloaded,
        )
        GraphicsLightingPromotedControls(
            host = host,
            controlCap = controlCap,
            effectiveShadowDetail = effectiveShadowDetail,
        )
    }

    val postProcessingOverrideCount = (if (controlCap.effectiveGlowBloomChecked(glowOn)) 1 else 0) +
        (if (clampBounceLightLevel(bounceLightLevel) != BOUNCE_LIGHT_OFF) 1 else 0) +
        (if (controlCap.effectiveAdaptiveExposureChecked(adaptiveExposure)) 1 else 0)
    ThemedAccordionSection(
        title = viewerStringResource("settings_graphics_bounce_light_title", "Interior Bounce Tint"),
        expanded = disclosure.isExpanded(SettingsSubSectionIds.GRAPHICS_LIGHTING_POST_PROCESSING),
        onToggle = { disclosure.toggle(SettingsSubSectionIds.GRAPHICS_LIGHTING_POST_PROCESSING) },
        activeCount = postProcessingOverrideCount,
        hasActiveOverride = postProcessingOverrideCount > 0,
        modifier = Modifier.testTag("settings_graphics_accordion_post_processing"),
    ) {
        val glowBadgeLabel = controlCap.glowBloomBadgeKey?.localizedLabel()
        ThemedSwitchRow(
            title = viewerStringResource("settings_graphics_glow_bloom", "Glow / Bloom"),
            summary = stringResource(glowBloomSummaryRes(controlCap.glowBloomSummaryKey(glowOn))),
            checked = controlCap.effectiveGlowBloomChecked(glowOn),
            enabled = controlCap.glowBloomEnabled,
            onCheckedChange = { host.setGlowOn(it) },
            titleAccessory = glowBadgeLabel?.let { badgeLabel ->
                { BackendCapabilityBadge(badgeLabel) }
            },
            modifier = Modifier.testTag("settings_glow_toggle"),
        )
        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
            ThemedSectionTitle(viewerStringResource("settings_graphics_bounce_light_title", "Interior Bounce Tint"))
            ThemedSegmentedSelector(
                options = listOf(
                    ThemedSegmentedOption(
                        value = BOUNCE_LIGHT_OFF,
                        label = viewerStringResource("settings_graphics_bounce_light_off", "Off"),
                        testTag = "settings_bounce_light_$BOUNCE_LIGHT_OFF",
                    ),
                    ThemedSegmentedOption(
                        value = BOUNCE_LIGHT_TINT,
                        label = viewerStringResource("settings_graphics_bounce_light_tint", "Subtle"),
                        testTag = "settings_bounce_light_$BOUNCE_LIGHT_TINT",
                    ),
                    ThemedSegmentedOption(
                        value = BOUNCE_LIGHT_STRONG,
                        label = viewerStringResource("settings_graphics_bounce_light_strong", "Strong"),
                        testTag = "settings_bounce_light_$BOUNCE_LIGHT_STRONG",
                    ),
                ),
                selectedValue = clampBounceLightLevel(bounceLightLevel),
                onSelect = host::setBounceLightLevel,
                role = Role.RadioButton,
                compact = true,
            )
            Text(
                text = viewerStringResource("settings_graphics_bounce_light_summary", "Adds a sky and sun ambient tint to soften dark shadows indoors"),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
        }
        val adaptiveExposureBadgeLabel = controlCap.adaptiveExposureBadgeKey?.localizedLabel()
        ThemedSwitchRow(
            title = viewerStringResource("settings_graphics_adaptive_exposure_title", "Adaptive Exposure"),
            summary = stringResource(
                adaptiveExposureSummaryRes(controlCap.adaptiveExposureSummaryKey(adaptiveExposure)),
            ),
            checked = controlCap.effectiveAdaptiveExposureChecked(adaptiveExposure),
            enabled = controlCap.adaptiveExposureEnabled,
            onCheckedChange = host::setAdaptiveExposure,
            titleAccessory = adaptiveExposureBadgeLabel?.let { badgeLabel ->
                { BackendCapabilityBadge(badgeLabel) }
            },
            modifier = Modifier.testTag("settings_adaptive_exposure_toggle"),
        )
    }

    val depthPostFxActive = controlCap.isGles3DepthPostFxActive(
        ssaoQuality = ssaoQuality,
        ssrEnabled = ssrEnabled,
        dynamicSkyIbl = skyIbl,
        dofEnabled = cinematicLook.dofEnabled,
    )
    val spatialUpscalingActive = controlCap.isFilamentSpatialUpscalingActive(dynamicResolution)
    val effectiveAaMode = controlCap.effectiveAntiAliasingMode(
        rawMode = antiAliasingMode,
        spatialUpscalingActive = spatialUpscalingActive,
        depthPostFxActive = depthPostFxActive,
    )
    val effectiveSsao = controlCap.effectiveSsaoQuality(ssaoQuality)
    val effectiveSsr = controlCap.effectiveSsrChecked(ssrEnabled, skyIbl)
    val aaSsaoSsrOverrideCount = (if (effectiveAaMode != AntiAliasingMode.NONE) 1 else 0) +
        (if (effectiveSsao != SsaoQuality.OFF) 1 else 0) +
        (if (effectiveSsr) 1 else 0)
    ThemedAccordionSection(
        title = viewerStringResource("settings_graphics_aa_title", "Anti-Aliasing"),
        expanded = disclosure.isExpanded(SettingsSubSectionIds.GRAPHICS_LIGHTING_AA_SSAO_SSR),
        onToggle = { disclosure.toggle(SettingsSubSectionIds.GRAPHICS_LIGHTING_AA_SSAO_SSR) },
        activeCount = aaSsaoSsrOverrideCount,
        hasActiveOverride = aaSsaoSsrOverrideCount > 0,
        modifier = Modifier.testTag("settings_graphics_accordion_aa_ssao_ssr"),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedSectionTitle(viewerStringResource("settings_graphics_aa_title", "Anti-Aliasing"))
                controlCap.antiAliasingBadgeKey?.let { badgeKey ->
                    BackendCapabilityBadge(badgeKey.localizedLabel())
                }
            }
            ThemedSegmentedSelector(
                options = AntiAliasingMode.entries.map { mode ->
                    ThemedSegmentedOption(
                        value = mode,
                        label = stringResource(mode.shortLabelRes),
                        enabled = controlCap.isAntiAliasingModeEnabled(
                            mode = mode,
                            spatialUpscalingActive = spatialUpscalingActive,
                            depthPostFxActive = depthPostFxActive,
                        ),
                        testTag = "settings_aa_${mode.key}",
                    )
                },
                selectedValue = effectiveAaMode,
                onSelect = { host.setAntiAliasingMode(it) },
                role = Role.RadioButton,
                compact = true,
            )
            Text(
                text = stringResource(antiAliasingSummaryRes(controlCap.antiAliasingSummaryKey(depthPostFxActive))),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedSectionTitle(viewerStringResource("settings_graphics_ssao_title", "Ambient Occlusion (SSAO)"))
                controlCap.ssaoBadgeKey?.let { badgeKey ->
                    BackendCapabilityBadge(badgeKey.localizedLabel())
                }
            }
            ThemedSegmentedSelector(
                options = SsaoQuality.entries.map { quality ->
                    ThemedSegmentedOption(
                        value = quality,
                        label = stringResource(quality.shortLabelRes),
                        enabled = controlCap.ssaoEnabled,
                        testTag = "settings_ssao_${quality.key}",
                    )
                },
                selectedValue = effectiveSsao,
                onSelect = { host.setSsaoQuality(it) },
                role = Role.RadioButton,
                compact = true,
            )
            Text(
                text = stringResource(ssaoSummaryRes(controlCap.ssaoSummaryKey)),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
        }
        val ssrBadgeLabel = controlCap.ssrBadgeKey?.localizedLabel()
        ThemedSwitchRow(
            title = viewerStringResource("settings_graphics_ssr_title", "Screen-Space Reflections (SSR)"),
            summary = stringResource(ssrSummaryRes(controlCap.ssrSummaryKey(ssrEnabled, skyIbl))),
            checked = effectiveSsr,
            enabled = controlCap.isSsrEnabled(skyIbl),
            onCheckedChange = { host.setSsrEnabled(it) },
            titleAccessory = ssrBadgeLabel?.let { badgeLabel ->
                { BackendCapabilityBadge(badgeLabel) }
            },
            modifier = Modifier.testTag("settings_ssr_toggle"),
        )
    }

    val godRaysChecked = controlCap.effectiveGodRaysChecked(auroraSettings.godRaysEnabled)
    val skyAuroraChecked = controlCap.effectiveSkyAuroraChecked(auroraSettings.skyAuroraEnabled)
    val auroraOverrideCount = (if (godRaysChecked) 1 else 0) + (if (skyAuroraChecked) 1 else 0)
    ThemedAccordionSection(
        title = viewerStringResource("settings_graphics_section_aurora_shaders", "Aurora Atmosphere & Shaders"),
        expanded = disclosure.isExpanded(SettingsSubSectionIds.GRAPHICS_LIGHTING_AURORA_SHADERS),
        onToggle = { disclosure.toggle(SettingsSubSectionIds.GRAPHICS_LIGHTING_AURORA_SHADERS) },
        activeCount = auroraOverrideCount,
        hasActiveOverride = auroraOverrideCount > 0,
        modifier = Modifier.testTag("settings_graphics_accordion_aurora_shaders"),
    ) {
        val godRaysBadgeLabel = controlCap.godRaysBadgeKey?.localizedLabel()
        ThemedSwitchRow(
            title = viewerStringResource("settings_graphics_god_rays", "Sun & Moon God Rays"),
            summary = stringResource(godRaysSummaryRes(controlCap.godRaysSummaryKey)),
            checked = godRaysChecked,
            enabled = controlCap.godRaysEnabled,
            onCheckedChange = host::setAuroraGodRaysEnabled,
            titleAccessory = godRaysBadgeLabel?.let { badgeLabel ->
                { BackendCapabilityBadge(badgeLabel) }
            },
            modifier = Modifier.testTag("settings_god_rays_toggle"),
        )
        if (godRaysChecked) {
            ThemedLabeledSlider(
                label = viewerStringResource("settings_graphics_god_rays_intensity_label", "God-Ray Intensity"),
                value = auroraSettings.godRaysIntensity,
                onValueChange = host::setAuroraGodRaysIntensity,
                valueRange = 0f..1f,
                unit = SliderValueUnit.PERCENT,
                sliderModifier = Modifier.testTag("settings_god_rays_intensity"),
            )
        }
        val skyAuroraBadgeLabel = controlCap.skyAuroraBadgeKey?.localizedLabel()
        ThemedSwitchRow(
            title = viewerStringResource("settings_graphics_sky_aurora", "Night & Twilight Sky Aurora"),
            summary = stringResource(skyAuroraSummaryRes(controlCap.skyAuroraSummaryKey)),
            checked = skyAuroraChecked,
            enabled = controlCap.skyAuroraEnabled,
            onCheckedChange = host.auroraWeather::setAuroraSkyEnabled,
            titleAccessory = skyAuroraBadgeLabel?.let { badgeLabel ->
                { BackendCapabilityBadge(badgeLabel) }
            },
            modifier = Modifier.testTag("settings_sky_aurora_toggle"),
        )
        if (skyAuroraChecked) {
            ThemedLabeledSlider(
                label = viewerStringResource("settings_graphics_sky_aurora_intensity_label", "Sky Aurora Intensity"),
                value = auroraSettings.skyAuroraIntensity,
                onValueChange = host.auroraWeather::setAuroraSkyIntensity,
                valueRange = 0f..1f,
                unit = SliderValueUnit.PERCENT,
                sliderModifier = Modifier.testTag("settings_sky_aurora_intensity"),
            )
        }
        ThemedLabeledSlider(
            label = viewerStringResource("settings_graphics_fog_density_label", "Atmospheric Fog Density"),
            summary = viewerStringResource("settings_graphics_fog_density_summary", "Scales height-aware atmospheric haze and directional sun inscatter"),
            value = auroraSettings.fogDensityMultiplier,
            onValueChange = host::setAuroraFogDensityMultiplier,
            valueRange = 0f..2f,
            unit = SliderValueUnit.MULTIPLIER,
            sliderModifier = Modifier.testTag("settings_fog_density_slider"),
        )
        val bloomStrengthBadgeLabel = controlCap.bloomStrengthBadgeKey?.localizedLabel()
        ThemedLabeledSlider(
            label = viewerStringResource("settings_graphics_bloom_strength_label", "Bloom Glow Strength"),
            summary = stringResource(bloomStrengthSummaryRes(controlCap.bloomStrengthSummaryKey(glowOn))),
            value = auroraSettings.bloomStrength,
            onValueChange = host::setAuroraBloomStrength,
            valueRange = 0f..1.5f,
            enabled = controlCap.isBloomStrengthEnabled(glowOn),
            unit = SliderValueUnit.MULTIPLIER,
            sliderModifier = Modifier.testTag("settings_bloom_strength_slider"),
            titleAccessory = bloomStrengthBadgeLabel?.let { badgeLabel ->
                { BackendCapabilityBadge(badgeLabel) }
            },
        )
    }
}
