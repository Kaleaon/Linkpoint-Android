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
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.world.EffectsBudgetTier
import app.linkpoint.viewer.world.RenderSettingBounds

@Composable
internal fun GraphicsGeneralPromotedControls(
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
            ThemedSectionTitle(stringResource(R.string.settings_graphics_effects_budget_title))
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
            text = stringResource(R.string.settings_graphics_effects_budget_summary),
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
        )
    }

    val terrainTriplanarBadgeLabel = controlCap.terrainTriplanarBadgeKey?.localizedLabel()
    ThemedSwitchRow(
        title = stringResource(R.string.settings_graphics_terrain_triplanar_title),
        summary = stringResource(R.string.settings_graphics_terrain_triplanar_summary),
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
internal fun GraphicsLightingPromotedControls(
    host: ViewerHost,
    controlCap: GraphicsControlCapabilities,
    effectiveShadowDetail: Int,
) {
    val softShadowPcssEnabled by host.softShadowPcssEnabled.collectAsStateWithLifecycle()
    val volumetricCloudsEnabled by host.volumetricCloudsEnabled.collectAsStateWithLifecycle()

    val softShadowBadgeLabel = controlCap.softShadowPcssBadgeKey?.localizedLabel()
    ThemedSwitchRow(
        title = stringResource(R.string.settings_graphics_soft_shadow_pcss_title),
        summary = if (!controlCap.filamentQualityEnabled) {
            stringResource(R.string.settings_graphics_soft_shadow_pcss_summary_gles)
        } else {
            stringResource(R.string.settings_graphics_soft_shadow_pcss_summary)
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
        title = stringResource(R.string.settings_graphics_volumetric_clouds_title),
        summary = if (!controlCap.filamentQualityEnabled) {
            stringResource(R.string.settings_graphics_volumetric_clouds_summary_gles)
        } else {
            stringResource(R.string.settings_graphics_volumetric_clouds_summary)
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
internal fun GraphicsHardwarePromotedControls(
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
            ThemedSectionTitle(stringResource(R.string.settings_graphics_anisotropy_title))
            controlCap.anisotropyBadgeKey?.let { badgeKey ->
                BackendCapabilityBadge(badgeKey.localizedLabel())
            }
        }
        ThemedSegmentedSelector(
            options = RenderSettingBounds.ANISOTROPY_LEVEL_TIERS.map { tier ->
                ThemedSegmentedOption(
                    value = tier,
                    label = if (tier <= 1f) {
                        stringResource(R.string.settings_graphics_anisotropy_off)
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
            text = stringResource(R.string.settings_graphics_anisotropy_summary),
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
        )
    }
}

private fun effectsBudgetTierLabelRes(tier: EffectsBudgetTier): Int = when (tier) {
    EffectsBudgetTier.LOW -> R.string.settings_graphics_effects_budget_low
    EffectsBudgetTier.MEDIUM -> R.string.settings_graphics_effects_budget_medium
    EffectsBudgetTier.HIGH -> R.string.settings_graphics_effects_budget_high
    EffectsBudgetTier.ULTRA -> R.string.settings_graphics_effects_budget_ultra
}
