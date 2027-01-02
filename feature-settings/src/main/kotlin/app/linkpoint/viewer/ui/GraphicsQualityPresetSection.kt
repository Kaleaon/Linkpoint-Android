package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.GraphicsPresetApplyScope
import app.linkpoint.feature.settings.R as FeatureSettingsR

@Composable
internal fun GraphicsQualityPresetSection(
    host: ViewerHost,
    state: GraphicsSettingsState,
    @Suppress("UNUSED_PARAMETER") panelAccent: Color,
    detectedTierLabel: String,
    recommendedPreset: GraphicsPreset,
    exactPreset: GraphicsPreset?,
    worldPreset: GraphicsPreset?,
    avatarPreset: GraphicsPreset?,
    avatarDiffersFromWorldPreset: Boolean,
    worldDiffersFromAvatarPreset: Boolean,
    sliderLevel: Int,
    presetApplyScope: GraphicsPresetApplyScope,
    maxAllowedTextureDimension: Int,
) {
    val cs = MaterialTheme.colorScheme
    val activeMatchedPreset = when (presetApplyScope) {
        GraphicsPresetApplyScope.ALL -> exactPreset
        GraphicsPresetApplyScope.WORLD_ONLY -> worldPreset
        GraphicsPresetApplyScope.AVATAR_ONLY -> avatarPreset
    }

    ThemedSectionTitle(viewerStringResource("settings_graphics_section_quality_speed", "Quality and Speed (Low to Ultra)"))
    Text(
        text = viewerStringResource(
            "settings_graphics_settings_detected_tier",
            "Detected device tier: %1\$s · Recommended: %2\$s",
            detectedTierLabel,
            stringResource(recommendedPreset.labelRes),
        ),
        style = MaterialTheme.typography.labelSmall,
        color = cs.onSurfaceVariant,
        modifier = Modifier.testTag("settings_graphics_detected_tier"),
    )

    GraphicsQualityMasterSlider(
        exactPreset = activeMatchedPreset,
        sliderLevel = sliderLevel,
        onApplyPreset = { preset -> host.applyGraphicsPreset(preset, scope = presetApplyScope) },
    )

    ThemedSegmentedSelector(
        options = GraphicsPreset.entries.map { preset ->
            ThemedSegmentedOption<GraphicsPreset?>(
                value = preset,
                label = stringResource(preset.shortLabelRes),
                testTag = "settings_graphics_preset_${preset.key}",
            )
        },
        selectedValue = activeMatchedPreset,
        onSelect = { preset ->
            if (preset != null) {
                host.applyGraphicsPreset(preset, scope = presetApplyScope)
            }
        },
        role = Role.RadioButton,
        wrapContentRows = true,
        compact = true,
    )

    if (
        presetApplyScope != GraphicsPresetApplyScope.AVATAR_ONLY &&
        activeMatchedPreset != null &&
        activeMatchedPreset.maxTextureDimension > maxAllowedTextureDimension
    ) {
        Text(
            text = stringResource(
                FeatureSettingsR.string.settings_graphics_preset_texture_cap_notice,
                maxAllowedTextureDimension,
            ),
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("settings_graphics_texture_cap_notice"),
        )
    }

    if (presetApplyScope == GraphicsPresetApplyScope.AVATAR_ONLY) {
        if (avatarPreset != null && exactPreset == null && worldDiffersFromAvatarPreset) {
            Text(
                text = stringResource(
                    FeatureSettingsR.string.settings_graphics_world_differs_from_tier,
                    stringResource(avatarPreset.labelRes),
                ),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("settings_graphics_world_differs_notice"),
            )
        }
    } else if (worldPreset != null && exactPreset == null && avatarDiffersFromWorldPreset) {
        Text(
            text = viewerStringResource(
                "settings_graphics_avatar_differs_from_tier",
                "Avatar settings differ from %1\$s tier.",
                stringResource(worldPreset.labelRes),
            ),
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("settings_graphics_avatar_differs_notice"),
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
        ThemedSectionTitle(stringResource(FeatureSettingsR.string.settings_graphics_preset_scope_title))
        ThemedSegmentedSelector(
            options = GraphicsPresetApplyScope.entries.map { scope ->
                ThemedSegmentedOption(
                    value = scope,
                    label = stringResource(
                        when (scope) {
                            GraphicsPresetApplyScope.ALL -> FeatureSettingsR.string.settings_graphics_preset_scope_all
                            GraphicsPresetApplyScope.WORLD_ONLY -> FeatureSettingsR.string.settings_graphics_preset_scope_world_only
                            GraphicsPresetApplyScope.AVATAR_ONLY -> FeatureSettingsR.string.settings_graphics_preset_scope_avatar_only
                        },
                    ),
                    testTag = "settings_graphics_preset_scope_${scope.name.lowercase()}",
                )
            },
            selectedValue = presetApplyScope,
            onSelect = { state.presetApplyScope = it },
            role = Role.RadioButton,
            compact = true,
        )
        Text(
            text = stringResource(
                when (presetApplyScope) {
                    GraphicsPresetApplyScope.ALL -> FeatureSettingsR.string.settings_graphics_preset_scope_summary_all
                    GraphicsPresetApplyScope.WORLD_ONLY -> FeatureSettingsR.string.settings_graphics_preset_scope_summary_world_only
                    GraphicsPresetApplyScope.AVATAR_ONLY -> FeatureSettingsR.string.settings_graphics_preset_scope_summary_avatar_only
                },
            ),
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("settings_graphics_preset_scope_summary"),
        )
    }
}
