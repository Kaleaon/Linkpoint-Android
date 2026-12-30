package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.world.EffectsBudgetTier
import app.linkpoint.viewer.world.RenderSettingBounds

@Composable
fun GraphicsGeneralPromotedControls(
    host: ViewerHost,
    controlCap: GraphicsControlCapabilities,
) {
    val cs = MaterialTheme.colorScheme
    val effectsBudgetTier by host.effectsBudgetTier.collectAsStateWithLifecycle()
    val terrainTriplanarEnabled by host.terrainTriplanarEnabled.collectAsStateWithLifecycle()

    Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedSectionTitle(viewerStringResource("settings_graphics_effects_budget_title", "Effects & Particles Budget"))
            controlCap.effectsBudgetBadgeKey?.let { badgeKey ->
                BackendCapabilityBadge(badgeKey.localizedLabel())
            }
        }
        ThemedSegmentedSelector(
            options = EffectsBudgetTier.entries.map { tier ->
                ThemedSegmentedOption(
                    value = tier,
                    label = stringResource(effectsBudgetTierLabelRes(tier)),
                    testTag = "settings_effects_budget_${tier.key}",
                )
            },
            selectedValue = effectsBudgetTier,
            onSelect = host::setEffectsBudgetTier,
            role = Role.RadioButton,
            compact = true,
        )
        Text(
            text = viewerStringResource("settings_graphics_effects_budget_summary", "Controls particle density, volumetric effects, and water ripples subject to device limits."),
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
        )
    }

    val terrainTriplanarBadgeLabel = controlCap.terrainTriplanarBadgeKey?.localizedLabel()
    ThemedSwitchRow(
        title = viewerStringResource("settings_graphics_terrain_triplanar_title", "Terrain Triplanar Blending"),
        summary = viewerStringResource("settings_graphics_terrain_triplanar_summary", "Reduces texture stretching on steep terrain cliffs and slopes."),
        checked = controlCap.effectiveTerrainTriplanarChecked(terrainTriplanarEnabled),
        enabled = controlCap.terrainTriplanarEnabled,
        onCheckedChange = host::setTerrainTriplanarEnabled,
        titleAccessory = terrainTriplanarBadgeLabel?.let { badgeLabel ->
            { BackendCapabilityBadge(badgeLabel) }
        },
        modifier = Modifier.testTag("settings_terrain_triplanar_toggle"),
    )
}

@Composable
fun GraphicsLightingPromotedControls(
    host: ViewerHost,
    controlCap: GraphicsControlCapabilities,
    effectiveShadowDetail: Int,
) {
    val softShadowPcssEnabled by host.softShadowPcssEnabled.collectAsStateWithLifecycle()
    val volumetricCloudsEnabled by host.volumetricCloudsEnabled.collectAsStateWithLifecycle()

    val softShadowBadgeLabel = controlCap.softShadowPcssBadgeKey?.localizedLabel()
    ThemedSwitchRow(
        title = viewerStringResource("settings_graphics_soft_shadow_pcss_title", "Soft Shadows (PCSS)"),
        summary = if (!controlCap.filamentQualityEnabled) {
            viewerStringResource("settings_graphics_soft_shadow_pcss_summary_gles", "Requires the Filament renderer; OpenGL ES uses standard shadow filtering.")
        } else {
            viewerStringResource("settings_graphics_soft_shadow_pcss_summary", "Uses contact-hardening soft shadow filtering on Filament.")
        },
        checked = controlCap.effectiveSoftShadowPcssChecked(softShadowPcssEnabled, effectiveShadowDetail),
        enabled = controlCap.isSoftShadowPcssEnabled(effectiveShadowDetail),
        onCheckedChange = host::setSoftShadowPcssEnabled,
        titleAccessory = softShadowBadgeLabel?.let { badgeLabel ->
            { BackendCapabilityBadge(badgeLabel) }
        },
        modifier = Modifier.testTag("settings_soft_shadow_pcss_toggle"),
    )

    val volumetricCloudsBadgeLabel = controlCap.volumetricCloudsBadgeKey?.localizedLabel()
    ThemedSwitchRow(
        title = viewerStringResource("settings_graphics_volumetric_clouds_title", "Volumetric Clouds"),
        summary = if (!controlCap.filamentQualityEnabled) {
            viewerStringResource("settings_graphics_volumetric_clouds_summary_gles", "Requires the Filament renderer; OpenGL ES uses flat cloud layers.")
        } else {
            viewerStringResource("settings_graphics_volumetric_clouds_summary", "Enables multi-layer volumetric cloud shading on Filament.")
        },
        checked = controlCap.effectiveVolumetricCloudsChecked(volumetricCloudsEnabled),
        enabled = controlCap.volumetricCloudsEnabled,
        onCheckedChange = host::setVolumetricCloudsEnabled,
        titleAccessory = volumetricCloudsBadgeLabel?.let { badgeLabel ->
            { BackendCapabilityBadge(badgeLabel) }
        },
        modifier = Modifier.testTag("settings_volumetric_clouds_toggle"),
    )
}

@Composable
fun GraphicsHardwarePromotedControls(
    host: ViewerHost,
    controlCap: GraphicsControlCapabilities,
) {
    val cs = MaterialTheme.colorScheme
    val anisotropyLevel by host.anisotropyLevel.collectAsStateWithLifecycle()
    val clampedAnisotropy = RenderSettingBounds.clampAnisotropyLevel(anisotropyLevel)
    val effectiveAnisotropy = if (controlCap.anisotropyEnabled) {
        RenderSettingBounds.ANISOTROPY_LEVEL_TIERS.minBy { kotlin.math.abs(it - clampedAnisotropy) }
    } else {
        RenderSettingBounds.MIN_ANISOTROPY_LEVEL
    }

    Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedSectionTitle(viewerStringResource("settings_graphics_anisotropy_title", "Anisotropic Filtering"))
            controlCap.anisotropyBadgeKey?.let { badgeKey ->
                BackendCapabilityBadge(badgeKey.localizedLabel())
            }
        }
        ThemedSegmentedSelector(
            options = RenderSettingBounds.ANISOTROPY_LEVEL_TIERS.map { tier ->
                ThemedSegmentedOption(
                    value = tier,
                    label = if (tier <= 1f) {
                        viewerStringResource("settings_graphics_anisotropy_off", "Off")
                    } else {
                        "${tier.toInt()}x"
                    },
                    enabled = controlCap.anisotropyEnabled,
                    testTag = "settings_anisotropy_${tier.toInt()}x",
                )
            },
            selectedValue = effectiveAnisotropy,
            onSelect = host::setAnisotropyLevel,
            role = Role.RadioButton,
            compact = true,
        )
        Text(
            text = viewerStringResource("settings_graphics_anisotropy_summary", "Sharpens textures viewed at oblique angles; higher levels cost more GPU bandwidth."),
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
        )
    }
}

private fun effectsBudgetTierLabelRes(tier: EffectsBudgetTier): Int = when (tier) {
    EffectsBudgetTier.LOW -> ViewerResourceBridge.stringResByName("settings_graphics_effects_budget_low", "Low")
    EffectsBudgetTier.MEDIUM -> ViewerResourceBridge.stringResByName("settings_graphics_effects_budget_medium", "Med")
    EffectsBudgetTier.HIGH -> ViewerResourceBridge.stringResByName("settings_graphics_effects_budget_high", "High")
    EffectsBudgetTier.ULTRA -> ViewerResourceBridge.stringResByName("settings_graphics_effects_budget_ultra", "Ultra")
}
