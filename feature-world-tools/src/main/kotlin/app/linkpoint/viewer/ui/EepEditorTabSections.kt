package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.env.Env
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import java.util.UUID
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
internal fun EepSkyTabContent(
    draft: EepDraftState,
    working: Boolean,
    envLockedByRlva: Boolean,
    textureNames: Map<UUID, String>,
    expandedGroups: Set<String>,
    overrides: EepGroupOverrides,
    onToggleGroup: (String) -> Unit,
    onMatchFromPhoto: () -> Unit,
    onMatchFromCamera: () -> Unit,
    onPickTexture: (EepTextureSlot) -> Unit,
    onResetTexture: (EepTextureSlot) -> Unit,
    onUpdateDraftAndPreview: ((EepDraftState) -> EepDraftState) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val controlsEnabled = !working && !envLockedByRlva
    var moonPositionExpanded by remember { mutableStateOf(false) }
    var cloudAdvancedExpanded by remember { mutableStateOf(false) }

    ThemedSectionTitle(stringResource(FeatureWorldToolsR.string.world_eep_section_match_lighting))
    ThemedFlowActionRow(
        horizontalSpacing = 6.dp,
        verticalSpacing = 6.dp,
    ) {
        ThemedChip(
            label = stringResource(FeatureWorldToolsR.string.world_eep_match_from_photo),
            icon = LinkpointIcons.Media.PhotoLibrary,
            enabled = controlsEnabled,
            onClick = onMatchFromPhoto,
            labelMaxLines = 2,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("eep_match_photo"),
        )
        ThemedChip(
            label = stringResource(FeatureWorldToolsR.string.world_eep_match_from_camera),
            icon = LinkpointIcons.Media.CameraSnapshot,
            enabled = controlsEnabled,
            onClick = onMatchFromCamera,
            labelMaxLines = 2,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("eep_match_camera"),
        )
    }
    if (envLockedByRlva) {
        Text(
            text = stringResource(ViewerResourceBridge.stringResByName("world_phototools_sky_env_locked_rlva", "Sky & environment edits locked by RLVa (@setenv=n)")),
            style = MaterialTheme.typography.labelSmall,
            color = cs.tertiary,
            modifier = Modifier.testTag("eep_rlva_env_locked"),
        )
    }
    ThemedHorizontalDivider(Modifier.padding(vertical = LocalLinkpointDensity.current.microSpacing))

    ThemedAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.world_eep_section_sun_moon_geometry),
        icon = LinkpointIcons.World.EnvironmentSun,
        expanded = "sun_moon_geometry" in expandedGroups,
        onToggle = { onToggleGroup("sun_moon_geometry") },
        count = 12,
        hasActiveOverride = overrides.sunMoonGeometry,
        activeBadgeTestTag = "eep_accordion_active_sun_moon_geometry",
        countBadgeTestTag = "eep_accordion_count_sun_moon_geometry",
        modifier = Modifier.testTag("eep_accordion_sun_moon_geometry"),
    ) {
        EepTexturePickerRow(
            slotLabel = stringResource(EepTextureSlot.SUN.labelRes),
            currentLabel = resolveTextureSlotLabel(
                assetId = draft.sunId,
                defaultId = null,
                textureNames = textureNames,
                defaultLabel = stringResource(FeatureWorldToolsR.string.world_eep_texture_default_none),
                customFallback = stringResource(FeatureWorldToolsR.string.world_eep_texture_custom),
            ),
            icon = LinkpointIcons.World.EnvironmentSun,
            tagPrefix = EepTextureSlot.SUN.tagPrefix,
            enabled = controlsEnabled,
            onPick = { onPickTexture(EepTextureSlot.SUN) },
            onReset = { onResetTexture(EepTextureSlot.SUN) },
        )
        EepTexturePickerRow(
            slotLabel = stringResource(EepTextureSlot.MOON.labelRes),
            currentLabel = resolveTextureSlotLabel(
                assetId = draft.moonId,
                defaultId = Env.DEFAULT_MOON,
                textureNames = textureNames,
                defaultLabel = stringResource(FeatureWorldToolsR.string.world_eep_texture_default),
                customFallback = stringResource(FeatureWorldToolsR.string.world_eep_texture_custom),
            ),
            icon = LinkpointIcons.System.DarkMode,
            tagPrefix = EepTextureSlot.MOON.tagPrefix,
            enabled = controlsEnabled,
            onPick = { onPickTexture(EepTextureSlot.MOON) },
            onReset = { onResetTexture(EepTextureSlot.MOON) },
        )
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_sun_azimuth), draft.sunAzimuth, 0f..360f, "${draft.sunAzimuth.roundToInt()}°", "eep_sun_az") {
            onUpdateDraftAndPreview { d -> d.copy(sunAzimuth = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_sun_elevation), draft.sunElevation, -45f..88f, "${draft.sunElevation.roundToInt()}°", "eep_sun_el") {
            onUpdateDraftAndPreview { d -> d.copy(sunElevation = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_sun_scale), draft.sunScale, 0.2f..10f, fmt2(draft.sunScale), "eep_sun_scale") {
            onUpdateDraftAndPreview { d -> d.copy(sunScale = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_moon_scale), draft.moonScale, 0.2f..10f, fmt2(draft.moonScale), "eep_moon_scale") {
            onUpdateDraftAndPreview { d -> d.copy(moonScale = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_glow_size), draft.glowSize, 0f..40f, fmt2(draft.glowSize), "eep_glow_size") {
            onUpdateDraftAndPreview { d -> d.copy(glowSize = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_glow_focus), draft.glowFocus, -10f..0f, fmt2(draft.glowFocus), "eep_glow_focus") {
            onUpdateDraftAndPreview { d -> d.copy(glowFocus = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_moon_brightness), draft.moonBrightness, 0f..2f, fmt2(draft.moonBrightness), "eep_moon_bright") {
            onUpdateDraftAndPreview { d -> d.copy(moonBrightness = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_star_brightness), draft.starBrightness, 0f..500f, "${draft.starBrightness.roundToInt()}", "eep_star_bright") {
            onUpdateDraftAndPreview { d -> d.copy(starBrightness = it) }
        }
        ThemedAccordionSection(
            title = stringResource(FeatureWorldToolsR.string.world_eep_section_moon_position),
            expanded = moonPositionExpanded,
            onToggle = { moonPositionExpanded = !moonPositionExpanded },
            modifier = Modifier.testTag("eep_section_moon_position"),
        ) {
            EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_moon_azimuth), draft.moonAzimuth, 0f..360f, "${draft.moonAzimuth.roundToInt()}°", "eep_moon_az") {
                onUpdateDraftAndPreview { d -> d.copy(moonAzimuth = it) }
            }
            EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_moon_elevation), draft.moonElevation, -90f..90f, "${draft.moonElevation.roundToInt()}°", "eep_moon_el") {
                onUpdateDraftAndPreview { d -> d.copy(moonElevation = it) }
            }
        }
    }

    ThemedAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.world_eep_section_sunlight_horizon),
        icon = LinkpointIcons.System.EffectsSparkle,
        expanded = "sunlight_horizon" in expandedGroups,
        onToggle = { onToggleGroup("sunlight_horizon") },
        count = 7,
        hasActiveOverride = overrides.sunlightHorizon,
        activeBadgeTestTag = "eep_accordion_active_sunlight_horizon",
        countBadgeTestTag = "eep_accordion_count_sunlight_horizon",
        modifier = Modifier.testTag("eep_accordion_sunlight_horizon"),
    ) {
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_sunlight_red), draft.sunlightR, 0f..1.5f, fmt2(draft.sunlightR), "eep_sun_r") {
            onUpdateDraftAndPreview { d -> d.copy(sunlightR = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_sunlight_green), draft.sunlightG, 0f..1.5f, fmt2(draft.sunlightG), "eep_sun_g") {
            onUpdateDraftAndPreview { d -> d.copy(sunlightG = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_sunlight_blue), draft.sunlightB, 0f..1.5f, fmt2(draft.sunlightB), "eep_sun_b") {
            onUpdateDraftAndPreview { d -> d.copy(sunlightB = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_ambient_light), draft.ambientLevel, 0f..1f, fmt2(draft.ambientLevel), "eep_ambient") {
            onUpdateDraftAndPreview { d -> d.copy(ambientLevel = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_horizon_red), draft.blueHorizonR, 0f..1.2f, fmt2(draft.blueHorizonR), "eep_hor_r") {
            onUpdateDraftAndPreview { d -> d.copy(blueHorizonR = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_horizon_green), draft.blueHorizonG, 0f..1.2f, fmt2(draft.blueHorizonG), "eep_hor_g") {
            onUpdateDraftAndPreview { d -> d.copy(blueHorizonG = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_horizon_blue), draft.blueHorizonB, 0f..1.2f, fmt2(draft.blueHorizonB), "eep_hor_b") {
            onUpdateDraftAndPreview { d -> d.copy(blueHorizonB = it) }
        }
    }

    ThemedAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.world_eep_section_atmosphere_clouds_ibl),
        icon = LinkpointIcons.World.Compass,
        expanded = "atmosphere_clouds_ibl" in expandedGroups,
        onToggle = { onToggleGroup("atmosphere_clouds_ibl") },
        count = 13,
        hasActiveOverride = overrides.atmosphereCloudsIbl,
        activeBadgeTestTag = "eep_accordion_active_atmosphere_clouds_ibl",
        countBadgeTestTag = "eep_accordion_count_atmosphere_clouds_ibl",
        modifier = Modifier.testTag("eep_accordion_atmosphere_clouds_ibl"),
    ) {
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_haze_horizon), draft.hazeHorizon, 0f..2f, fmt2(draft.hazeHorizon), "eep_haze_hor") {
            onUpdateDraftAndPreview { d -> d.copy(hazeHorizon = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_haze_density), draft.hazeDensity, 0f..3f, fmt2(draft.hazeDensity), "eep_haze_den") {
            onUpdateDraftAndPreview { d -> d.copy(hazeDensity = it) }
        }
        EepTexturePickerRow(
            slotLabel = stringResource(EepTextureSlot.CLOUD.labelRes),
            currentLabel = resolveTextureSlotLabel(
                assetId = draft.cloudId,
                defaultId = Env.DEFAULT_CLOUD_NOISE,
                textureNames = textureNames,
                defaultLabel = stringResource(FeatureWorldToolsR.string.world_eep_texture_default),
                customFallback = stringResource(FeatureWorldToolsR.string.world_eep_texture_custom),
            ),
            icon = LinkpointIcons.System.Cloud,
            tagPrefix = EepTextureSlot.CLOUD.tagPrefix,
            enabled = controlsEnabled,
            onPick = { onPickTexture(EepTextureSlot.CLOUD) },
            onReset = { onResetTexture(EepTextureSlot.CLOUD) },
        )
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_cloud_coverage), draft.cloudShadow, 0f..1f, fmt2(draft.cloudShadow), "eep_cloud_cov") {
            onUpdateDraftAndPreview { d -> d.copy(cloudShadow = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_cloud_scale), draft.cloudScale, 0.1f..3f, fmt2(draft.cloudScale), "eep_cloud_scale") {
            onUpdateDraftAndPreview { d -> d.copy(cloudScale = it) }
        }
        ThemedAccordionSection(
            title = stringResource(FeatureWorldToolsR.string.world_eep_section_cloud_advanced),
            expanded = cloudAdvancedExpanded,
            onToggle = { cloudAdvancedExpanded = !cloudAdvancedExpanded },
            modifier = Modifier.testTag("eep_section_cloud_advanced"),
        ) {
            EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_cloud_color_red), draft.cloudColorR, 0f..1f, fmt2(draft.cloudColorR), "eep_cloud_r") {
                onUpdateDraftAndPreview { d -> d.copy(cloudColorR = it) }
            }
            EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_cloud_color_green), draft.cloudColorG, 0f..1f, fmt2(draft.cloudColorG), "eep_cloud_g") {
                onUpdateDraftAndPreview { d -> d.copy(cloudColorG = it) }
            }
            EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_cloud_color_blue), draft.cloudColorB, 0f..1f, fmt2(draft.cloudColorB), "eep_cloud_b") {
                onUpdateDraftAndPreview { d -> d.copy(cloudColorB = it) }
            }
            EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_cloud_scroll_x), draft.cloudScrollX, -10f..10f, fmt2(draft.cloudScrollX), "eep_cloud_scroll_x") {
                onUpdateDraftAndPreview { d -> d.copy(cloudScrollX = it) }
            }
            EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_cloud_scroll_y), draft.cloudScrollY, -10f..10f, fmt2(draft.cloudScrollY), "eep_cloud_scroll_y") {
                onUpdateDraftAndPreview { d -> d.copy(cloudScrollY = it) }
            }
            EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_cloud_variance), draft.cloudVariance, 0f..1f, fmt2(draft.cloudVariance), "eep_cloud_variance") {
                onUpdateDraftAndPreview { d -> d.copy(cloudVariance = it) }
            }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_sky_gamma), draft.gamma, 0.4f..3f, fmt2(draft.gamma), "eep_gamma") {
            onUpdateDraftAndPreview { d -> d.copy(gamma = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_probe_ambiance), draft.probeAmbiance, 0f..2f, fmt2(draft.probeAmbiance), "eep_probe_amb") {
            onUpdateDraftAndPreview { d -> d.copy(probeAmbiance = it) }
        }
    }
}

@Composable
internal fun EepWaterTabContent(
    draft: EepDraftState,
    working: Boolean,
    envLockedByRlva: Boolean,
    textureNames: Map<UUID, String>,
    expandedGroups: Set<String>,
    overrides: EepGroupOverrides,
    onToggleGroup: (String) -> Unit,
    onPickTexture: (EepTextureSlot) -> Unit,
    onResetTexture: (EepTextureSlot) -> Unit,
    onUpdateDraftAndPreview: ((EepDraftState) -> EepDraftState) -> Unit,
) {
    val controlsEnabled = !working && !envLockedByRlva
    var waterAdvancedExpanded by remember { mutableStateOf(false) }

    ThemedAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.world_eep_section_water_absorption_fog),
        icon = LinkpointIcons.World.Water,
        expanded = "water_absorption_fog" in expandedGroups,
        onToggle = { onToggleGroup("water_absorption_fog") },
        count = 5,
        hasActiveOverride = overrides.waterAbsorptionFog,
        activeBadgeTestTag = "eep_accordion_active_water_absorption_fog",
        countBadgeTestTag = "eep_accordion_count_water_absorption_fog",
        modifier = Modifier.testTag("eep_accordion_water_absorption_fog"),
    ) {
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_water_fog_red), draft.fogR, 0f..1f, fmt2(draft.fogR), "eep_water_r") {
            onUpdateDraftAndPreview { d -> d.copy(fogR = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_water_fog_green), draft.fogG, 0f..1f, fmt2(draft.fogG), "eep_water_g") {
            onUpdateDraftAndPreview { d -> d.copy(fogG = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_water_fog_blue), draft.fogB, 0f..1f, fmt2(draft.fogB), "eep_water_b") {
            onUpdateDraftAndPreview { d -> d.copy(fogB = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_fog_density), draft.waterFogDensity, 0f..10f, fmt2(draft.waterFogDensity), "eep_water_den") {
            onUpdateDraftAndPreview { d -> d.copy(waterFogDensity = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_underwater_fog_mod), draft.underwaterFogMod, 0.05f..2f, fmt2(draft.underwaterFogMod), "eep_underwater_mod") {
            onUpdateDraftAndPreview { d -> d.copy(underwaterFogMod = it) }
        }
    }

    ThemedAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.world_eep_section_surface_reflections),
        icon = LinkpointIcons.World.Compass,
        expanded = "surface_reflections" in expandedGroups,
        onToggle = { onToggleGroup("surface_reflections") },
        count = 13,
        hasActiveOverride = overrides.surfaceReflections,
        activeBadgeTestTag = "eep_accordion_active_surface_reflections",
        countBadgeTestTag = "eep_accordion_count_surface_reflections",
        modifier = Modifier.testTag("eep_accordion_surface_reflections"),
    ) {
        EepTexturePickerRow(
            slotLabel = stringResource(EepTextureSlot.WATER_NORMAL.labelRes),
            currentLabel = resolveTextureSlotLabel(
                assetId = draft.waterNormalMap,
                defaultId = Env.DEFAULT_WATER_NORMAL,
                textureNames = textureNames,
                defaultLabel = stringResource(FeatureWorldToolsR.string.world_eep_texture_default),
                customFallback = stringResource(FeatureWorldToolsR.string.world_eep_texture_custom),
            ),
            icon = LinkpointIcons.World.Water,
            tagPrefix = EepTextureSlot.WATER_NORMAL.tagPrefix,
            enabled = controlsEnabled,
            onPick = { onPickTexture(EepTextureSlot.WATER_NORMAL) },
            onReset = { onResetTexture(EepTextureSlot.WATER_NORMAL) },
        )
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_fresnel_scale), draft.fresnelScale, 0f..1f, fmt2(draft.fresnelScale), "eep_fresnel_scale") {
            onUpdateDraftAndPreview { d -> d.copy(fresnelScale = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_fresnel_offset), draft.fresnelOffset, 0f..1f, fmt2(draft.fresnelOffset), "eep_fresnel_off") {
            onUpdateDraftAndPreview { d -> d.copy(fresnelOffset = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_blur_multiplier), draft.blurMultiplier, 0f..0.25f, fmt2(draft.blurMultiplier), "eep_blur_mult") {
            onUpdateDraftAndPreview { d -> d.copy(blurMultiplier = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_wave1_x), draft.wave1DirectionX, -10f..10f, fmt2(draft.wave1DirectionX), "eep_wave1_x") {
            onUpdateDraftAndPreview { d -> d.copy(wave1DirectionX = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_wave1_y), draft.wave1DirectionY, -10f..10f, fmt2(draft.wave1DirectionY), "eep_wave1_y") {
            onUpdateDraftAndPreview { d -> d.copy(wave1DirectionY = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_wave2_x), draft.wave2DirectionX, -10f..10f, fmt2(draft.wave2DirectionX), "eep_wave2_x") {
            onUpdateDraftAndPreview { d -> d.copy(wave2DirectionX = it) }
        }
        EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_wave2_y), draft.wave2DirectionY, -10f..10f, fmt2(draft.wave2DirectionY), "eep_wave2_y") {
            onUpdateDraftAndPreview { d -> d.copy(wave2DirectionY = it) }
        }
        ThemedAccordionSection(
            title = stringResource(FeatureWorldToolsR.string.world_eep_section_water_advanced),
            expanded = waterAdvancedExpanded,
            onToggle = { waterAdvancedExpanded = !waterAdvancedExpanded },
            modifier = Modifier.testTag("eep_section_water_advanced"),
        ) {
            EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_normal_scale_x), draft.normalScaleX, 0f..10f, fmt2(draft.normalScaleX), "eep_normal_scale_x") {
                onUpdateDraftAndPreview { d -> d.copy(normalScaleX = it) }
            }
            EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_normal_scale_y), draft.normalScaleY, 0f..10f, fmt2(draft.normalScaleY), "eep_normal_scale_y") {
                onUpdateDraftAndPreview { d -> d.copy(normalScaleY = it) }
            }
            EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_normal_scale_z), draft.normalScaleZ, 0f..10f, fmt2(draft.normalScaleZ), "eep_normal_scale_z") {
                onUpdateDraftAndPreview { d -> d.copy(normalScaleZ = it) }
            }
            EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_scale_above), draft.scaleAbove, 0f..3f, fmt2(draft.scaleAbove), "eep_scale_above") {
                onUpdateDraftAndPreview { d -> d.copy(scaleAbove = it) }
            }
            EepSliderRow(stringResource(FeatureWorldToolsR.string.world_eep_slider_scale_below), draft.scaleBelow, 0f..3f, fmt2(draft.scaleBelow), "eep_scale_below") {
                onUpdateDraftAndPreview { d -> d.copy(scaleBelow = it) }
            }
        }
    }
}

internal fun resolveTextureSlotLabel(
    assetId: UUID?,
    defaultId: UUID?,
    textureNames: Map<UUID, String>,
    defaultLabel: String,
    customFallback: String,
): String {
    if (assetId == defaultId) return defaultLabel
    if (assetId == null) return defaultLabel
    return textureNames[assetId]?.takeIf { it.isNotBlank() } ?: customFallback
}

@Composable
internal fun EepDayCycleTabContent(
    draft: EepDraftState,
    isPlaying: Boolean,
    working: Boolean,
    envLockedByRlva: Boolean,
    onTogglePlay: () -> Unit,
    onSelectTrack: (Int) -> Unit,
    onSelectKeyframe: (Int) -> Unit,
    onMoveKeyframe: (index: Int, newFraction: Float) -> Unit,
    onScrub: (Float) -> Unit,
    onAddKeyframe: () -> Unit,
    onLoadAssetToKeyframe: () -> Unit,
    onDeleteKeyframe: () -> Unit,
    onCloneTrack: () -> Unit,
    onLoadTrack: () -> Unit,
    onClearTrack: () -> Unit,
    onDayLengthChange: (Float) -> Unit,
    onDayOffsetChange: (Float) -> Unit,
    onAltitudeChange: (trackIdx: Int, meters: Float) -> Unit,
) {
    var altitudesExpanded by remember { mutableStateOf(false) }

    ThemedSectionTitle(stringResource(FeatureWorldToolsR.string.world_eep_section_day_cycle_scrubber))
    EepTrackSelectorStrip(
        draft = draft,
        onSelectTrack = onSelectTrack,
    )
    EepDayCycleTimelineCard(
        draft = draft,
        isPlaying = isPlaying,
        working = working,
        envLockedByRlva = envLockedByRlva,
        onTogglePlay = onTogglePlay,
        onScrub = onScrub,
        onSelectKeyframe = onSelectKeyframe,
        onMoveKeyframe = onMoveKeyframe,
        onAddKeyframe = onAddKeyframe,
        onLoadAssetToKeyframe = onLoadAssetToKeyframe,
        onDeleteKeyframe = onDeleteKeyframe,
    )
    EepSliderRow(
        label = stringResource(FeatureWorldToolsR.string.world_eep_slider_time_of_day_scrub),
        value = draft.timeOfDayFraction,
        range = 0f..1f,
        display = formatCycleHour(draft.timeOfDayFraction),
        tag = "eep_day_scrub",
        onValueChange = onScrub,
    )
    val dayLengthHours = draft.dayLengthHours.roundToInt()
    EepSliderRow(
        label = stringResource(FeatureWorldToolsR.string.world_eep_slider_day_length),
        value = draft.dayLengthHours,
        range = 1f..24f,
        display = pluralStringResource(FeatureWorldToolsR.plurals.world_eep_slider_day_length_hours, dayLengthHours, dayLengthHours),
        tag = "eep_day_length",
        onValueChange = onDayLengthChange,
    )
    val dayOffsetHours = draft.dayOffsetHours.roundToInt()
    EepSliderRow(
        label = stringResource(FeatureWorldToolsR.string.world_eep_slider_day_offset),
        value = draft.dayOffsetHours,
        range = 0f..24f,
        display = pluralStringResource(FeatureWorldToolsR.plurals.world_eep_slider_day_length_hours, dayOffsetHours, dayOffsetHours),
        tag = "eep_day_offset",
        onValueChange = onDayOffsetChange,
    )
    val trackDensity = LocalLinkpointDensity.current
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(trackDensity.listSpacing),
        verticalArrangement = Arrangement.spacedBy(trackDensity.listSpacing),
    ) {
        ThemedButton(
            onClick = onCloneTrack,
            enabled = !working && draft.canCloneSelectedTrack(),
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("eep_track_clone"),
        ) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.world_eep_action_clone_track),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        ThemedButton(
            onClick = onLoadTrack,
            enabled = !working && !envLockedByRlva,
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("eep_track_load"),
        ) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.world_eep_action_load_track),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        ThemedButton(
            onClick = onClearTrack,
            enabled = !working && draft.canClearSelectedTrack(),
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("eep_track_clear"),
        ) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.world_eep_action_clear_track),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    ThemedAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.world_eep_section_track_altitudes),
        expanded = altitudesExpanded,
        onToggle = { altitudesExpanded = !altitudesExpanded },
        modifier = Modifier.testTag("eep_section_track_altitudes"),
    ) {
        EepSliderRow(
            label = stringResource(FeatureWorldToolsR.string.world_eep_slider_sky_2_altitude),
            value = draft.trackAltitude2,
            range = 100f..4000f,
            display = "${draft.trackAltitude2.roundToInt()}m",
            tag = "eep_track_alt_2",
        ) { onAltitudeChange(2, it) }
        EepSliderRow(
            label = stringResource(FeatureWorldToolsR.string.world_eep_slider_sky_3_altitude),
            value = draft.trackAltitude3,
            range = 100f..4000f,
            display = "${draft.trackAltitude3.roundToInt()}m",
            tag = "eep_track_alt_3",
        ) { onAltitudeChange(3, it) }
        EepSliderRow(
            label = stringResource(FeatureWorldToolsR.string.world_eep_slider_sky_4_altitude),
            value = draft.trackAltitude4,
            range = 100f..4000f,
            display = "${draft.trackAltitude4.roundToInt()}m",
            tag = "eep_track_alt_4",
        ) { onAltitudeChange(4, it) }
    }
}

@Composable
internal fun EepSliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    display: String,
    tag: String,
    onValueChange: (Float) -> Unit,
) {
    ThemedLabeledSlider(
        label = label,
        value = value.coerceIn(range.start, range.endInclusive),
        onValueChange = onValueChange,
        valueRange = range,
        valueFormatter = { display },
        sliderModifier = Modifier.testTag(tag),
    )
}

internal fun fmt2(v: Float): String = LocaleFormatters.formatDecimal(v, decimals = 2)

internal fun formatCycleHour(frac: Float): String {
    val totalMinutes = (frac.coerceIn(0f, 1f) * 24f * 60f).roundToInt() % (24 * 60)
    val h = totalMinutes / 60
    val m = totalMinutes % 60
    return LocaleFormatters.format("%02d:%02d SLT-cycle", h, m)
}
