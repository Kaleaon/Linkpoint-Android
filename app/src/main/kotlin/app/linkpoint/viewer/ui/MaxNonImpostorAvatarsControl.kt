package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.world.AvatarPbrMaterialsMode
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.RenderSettingBounds
import kotlin.math.roundToInt

internal const val MAX_NON_IMPOSTOR_SLIDER_MIN: Float = 0f
internal const val MAX_NON_IMPOSTOR_SLIDER_MAX: Float = 66f

internal const val AVATAR_LOD_SLIDER_MIN: Float = 0.25f
internal const val AVATAR_LOD_SLIDER_MAX: Float = RenderSettingBounds.MAX_AVATAR_LOD_FACTOR

internal const val AVATAR_DRAW_DISTANCE_SLIDER_MIN: Float = 0f
internal const val AVATAR_DRAW_DISTANCE_SLIDER_MAX: Float = RenderSettingBounds.MAX_AVATAR_DRAW_DISTANCE_METERS

internal const val MAX_ATTACHMENTS_SLIDER_MIN: Float = 0f
internal const val MAX_ATTACHMENTS_SLIDER_MAX: Float = 65f

/** Maps persisted [RenderSettingBounds] value (`-1` Auto, `1..65`, `0` Unlimited) to slider stop `0f..66f`. */
internal fun maxNonImpostorAvatarsToSliderValue(limit: Int): Float = when (
    val clamped = RenderSettingBounds.clampMaxNonImpostorAvatars(limit)
) {
    RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO -> MAX_NON_IMPOSTOR_SLIDER_MIN
    RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_UNLIMITED -> MAX_NON_IMPOSTOR_SLIDER_MAX
    else -> clamped.toFloat()
}

/** Maps slider stop `0f..66f` back to persisted [RenderSettingBounds] value (`-1` Auto, `1..65`, `0` Unlimited). */
internal fun sliderValueToMaxNonImpostorAvatars(sliderValue: Float): Int = when (
    val rounded = sliderValue.roundToInt().coerceIn(
        MAX_NON_IMPOSTOR_SLIDER_MIN.toInt(),
        MAX_NON_IMPOSTOR_SLIDER_MAX.toInt(),
    )
) {
    0 -> RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO
    66 -> RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_UNLIMITED
    else -> rounded
}

/** Maps persisted avatar LOD (`0f` Match World, `0.5f..4.0f`) to slider stop `0.25f..4.0f`. */
internal fun avatarLodFactorToSliderValue(value: Float): Float {
    val clamped = RenderSettingBounds.clampAvatarLodFactor(value)
    return if (clamped <= RenderSettingBounds.AVATAR_LOD_FACTOR_MATCH_WORLD) {
        AVATAR_LOD_SLIDER_MIN
    } else {
        clamped
    }
}

/** Maps slider stop `0.25f..4.0f` back to persisted avatar LOD (`0f` Match World, `0.5f..4.0f`). */
internal fun sliderValueToAvatarLodFactor(sliderValue: Float): Float = if (sliderValue < 0.375f) {
    RenderSettingBounds.AVATAR_LOD_FACTOR_MATCH_WORLD
} else {
    RenderSettingBounds.clampAvatarLodFactor((sliderValue * 20f).roundToInt() / 20f)
}

/** Maps persisted avatar draw distance (`0f` Match World, `16f..512f`) to slider stop `0f..512f`. */
internal fun avatarDrawDistanceToSliderValue(meters: Float): Float {
    val clamped = RenderSettingBounds.clampAvatarDrawDistance(meters)
    return if (clamped <= RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD) {
        AVATAR_DRAW_DISTANCE_SLIDER_MIN
    } else {
        clamped
    }
}

/** Maps slider stop `0f..512f` back to persisted avatar draw distance (`0f` Match World, `16f..512f`). */
internal fun sliderValueToAvatarDrawDistance(sliderValue: Float): Float = if (sliderValue < 8f) {
    RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD
} else {
    RenderSettingBounds.clampAvatarDrawDistance(sliderValue.roundToInt().toFloat())
}

/** Maps persisted [RenderSettingBounds] attachment cap (`-1` Auto, `1..64`, `0` Unlimited) to slider stop `0f..65f`. */
internal fun maxAttachmentsPerAvatarToSliderValue(limit: Int): Float = when (
    val clamped = RenderSettingBounds.clampMaxAttachmentsPerAvatar(limit)
) {
    RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO -> MAX_ATTACHMENTS_SLIDER_MIN
    RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_UNLIMITED -> MAX_ATTACHMENTS_SLIDER_MAX
    else -> clamped.toFloat()
}

/** Maps slider stop `0f..65f` back to persisted [RenderSettingBounds] attachment cap (`-1` Auto, `1..64`, `0` Unlimited). */
internal fun sliderValueToMaxAttachmentsPerAvatar(sliderValue: Float): Int = when (
    val rounded = sliderValue.roundToInt().coerceIn(
        MAX_ATTACHMENTS_SLIDER_MIN.toInt(),
        MAX_ATTACHMENTS_SLIDER_MAX.toInt(),
    )
) {
    0 -> RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO
    65 -> RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_UNLIMITED
    else -> rounded
}

@Composable
internal fun MaxNonImpostorAvatarsSliderCard(
    maxNonImpostorAvatars: Int,
    onMaxNonImpostorAvatarsChange: (Int) -> Unit,
    safetyCeilingActive: Boolean,
    sliderTestTag: String,
    modifier: Modifier = Modifier,
    effectiveMaxNonImpostorAvatars: Int? = null,
    governorBadgeLabel: String? = null,
    badgeTestTag: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val autoLabel = stringResource(R.string.settings_graphics_max_non_impostor_avatars_auto)
    val unlimitedLabel = stringResource(R.string.settings_graphics_max_non_impostor_avatars_unlimited)
    val clamped = RenderSettingBounds.clampMaxNonImpostorAvatars(maxNonImpostorAvatars)
    val currentCountLabel = if (clamped in RenderSettingBounds.MIN_MAX_NON_IMPOSTOR_AVATARS..RenderSettingBounds.MAX_MAX_NON_IMPOSTOR_AVATARS) {
        pluralStringResource(R.plurals.settings_graphics_max_non_impostor_avatars_count, clamped, clamped)
    } else {
        null
    }
    val currentTargetLabel = when (clamped) {
        RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO -> autoLabel
        RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_UNLIMITED -> unlimitedLabel
        else -> currentCountLabel ?: "$clamped"
    }
    val cappedActiveCount = effectiveMaxNonImpostorAvatars?.takeIf { activeCap ->
        activeCap in 1 until app.linkpoint.core.scene.RenderTierPolicy.UNRESTRICTED_MAX_NON_IMPOSTOR_AVATARS && (
            clamped == RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO ||
                clamped == RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_UNLIMITED ||
                activeCap < clamped
            )
    }
    val cappedValueLabel = cappedActiveCount?.let { activeCap ->
        stringResource(R.string.settings_graphics_slider_effective_value, currentTargetLabel, "$activeCap")
    }
    val activeBadgeLabel = if (cappedActiveCount != null) governorBadgeLabel else null
    val summaryText = if (safetyCeilingActive && clamped != RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO) {
        stringResource(R.string.settings_graphics_max_non_impostor_avatars_summary_ceiling)
    } else {
        stringResource(R.string.settings_graphics_max_non_impostor_avatars_summary)
    }

    ThemedCard(
        containerColor = cs.surfaceContainer,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.screenPadding, vertical = density.cardPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            ThemedLabeledSlider(
                label = stringResource(R.string.settings_graphics_max_non_impostor_avatars_label),
                summary = summaryText,
                value = maxNonImpostorAvatarsToSliderValue(clamped),
                onValueChange = { onMaxNonImpostorAvatarsChange(sliderValueToMaxNonImpostorAvatars(it)) },
                valueRange = MAX_NON_IMPOSTOR_SLIDER_MIN..MAX_NON_IMPOSTOR_SLIDER_MAX,
                unit = SliderValueUnit.INTEGER,
                valueFormatter = { sliderValue ->
                    val mapped = sliderValueToMaxNonImpostorAvatars(sliderValue)
                    if (mapped == clamped && cappedValueLabel != null) {
                        cappedValueLabel
                    } else {
                        when (mapped) {
                            RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO -> autoLabel
                            RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_UNLIMITED -> unlimitedLabel
                            clamped -> currentCountLabel ?: "$mapped"
                            else -> "$mapped"
                        }
                    }
                },
                titleAccessory = activeBadgeLabel?.let { badgeLabel ->
                    {
                        BackendCapabilityBadge(
                            label = badgeLabel,
                            modifier = badgeTestTag?.let { Modifier.testTag(it) } ?: Modifier,
                        )
                    }
                },
                sliderModifier = Modifier.testTag(sliderTestTag),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.settings_graphics_max_non_impostor_avatars_tick_auto),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
                Text(
                    text = stringResource(R.string.settings_graphics_max_non_impostor_avatars_tick_range),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
                Text(
                    text = stringResource(R.string.settings_graphics_max_non_impostor_avatars_unlimited),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AvatarQualityBudgetControls(
    avatarLodFactor: Float,
    onAvatarLodFactorChange: (Float) -> Unit,
    avatarPbrMaterialsMode: AvatarPbrMaterialsMode,
    onAvatarPbrMaterialsModeChange: (AvatarPbrMaterialsMode) -> Unit,
    avatarDrawDistanceMeters: Float,
    onAvatarDrawDistanceMetersChange: (Float) -> Unit,
    maxAttachmentsPerAvatar: Int,
    onMaxAttachmentsPerAvatarChange: (Int) -> Unit,
    safetyCeilingActive: Boolean,
    testTagPrefix: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val lookDensity = LocalLinkpointLook.current.densityTokens

    val matchWorldLodLabel = stringResource(R.string.settings_graphics_avatar_lod_match_world)
    val matchWorldDistLabel = stringResource(R.string.settings_graphics_avatar_draw_distance_match_world)
    val autoAttachLabel = stringResource(R.string.settings_graphics_max_attachments_per_avatar_auto)
    val unlimitedAttachLabel = stringResource(R.string.settings_graphics_max_attachments_per_avatar_unlimited)
    val clampedAttach = RenderSettingBounds.clampMaxAttachmentsPerAvatar(maxAttachmentsPerAvatar)
    val currentAttachLabel = if (clampedAttach in RenderSettingBounds.MIN_MAX_ATTACHMENTS_PER_AVATAR..RenderSettingBounds.MAX_MAX_ATTACHMENTS_PER_AVATAR) {
        pluralStringResource(R.plurals.settings_graphics_max_attachments_per_avatar_count, clampedAttach, clampedAttach)
    } else {
        null
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(lookDensity.sectionSpacing),
    ) {
        ThemedCard(
            containerColor = cs.surfaceContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = density.screenPadding, vertical = density.cardPadding),
                verticalArrangement = Arrangement.spacedBy(lookDensity.microSpacing),
            ) {
                ThemedLabeledSlider(
                    label = stringResource(R.string.settings_graphics_avatar_lod_label),
                    summary = if (safetyCeilingActive) {
                        stringResource(R.string.settings_graphics_avatar_lod_summary_ceiling)
                    } else {
                        stringResource(R.string.settings_graphics_avatar_lod_summary)
                    },
                    value = avatarLodFactorToSliderValue(avatarLodFactor),
                    onValueChange = { onAvatarLodFactorChange(sliderValueToAvatarLodFactor(it)) },
                    valueRange = AVATAR_LOD_SLIDER_MIN..AVATAR_LOD_SLIDER_MAX,
                    unit = SliderValueUnit.MULTIPLIER,
                    valueFormatter = { sliderValue ->
                        val mapped = sliderValueToAvatarLodFactor(sliderValue)
                        if (mapped <= RenderSettingBounds.AVATAR_LOD_FACTOR_MATCH_WORLD) {
                            matchWorldLodLabel
                        } else {
                            "${LocaleFormatters.formatDecimal(mapped, decimals = 2)}x"
                        }
                    },
                    sliderModifier = Modifier.testTag("${testTagPrefix}_avatar_lod_slider"),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = matchWorldLodLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                    Text(
                        text = stringResource(R.string.settings_graphics_avatar_lod_tick_range),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
        }

        ThemedCard(
            containerColor = cs.surfaceContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = density.screenPadding, vertical = density.cardPadding),
                verticalArrangement = Arrangement.spacedBy(lookDensity.listSpacing),
            ) {
                Text(
                    text = stringResource(R.string.settings_graphics_avatar_pbr_mode_label),
                    style = MaterialTheme.typography.titleSmall,
                    color = cs.onSurface,
                )
                Text(
                    text = if (safetyCeilingActive && (avatarPbrMaterialsMode == AvatarPbrMaterialsMode.MATCH_WORLD || avatarPbrMaterialsMode == AvatarPbrMaterialsMode.FULL)) {
                        stringResource(R.string.settings_graphics_avatar_pbr_mode_summary_ceiling)
                    } else {
                        stringResource(R.string.settings_graphics_avatar_pbr_mode_summary)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(lookDensity.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(lookDensity.listSpacing),
                ) {
                    for (mode in AvatarPbrMaterialsMode.entries) {
                        ThemedChip(
                            label = stringResource(mode.shortLabelRes),
                            selected = avatarPbrMaterialsMode == mode,
                            role = Role.RadioButton,
                            onClick = { onAvatarPbrMaterialsModeChange(mode) },
                            modifier = Modifier.testTag("${testTagPrefix}_avatar_pbr_mode_${mode.name.lowercase()}"),
                        )
                    }
                }
            }
        }

        ThemedCard(
            containerColor = cs.surfaceContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = density.screenPadding, vertical = density.cardPadding),
                verticalArrangement = Arrangement.spacedBy(lookDensity.microSpacing),
            ) {
                ThemedLabeledSlider(
                    label = stringResource(R.string.settings_graphics_avatar_draw_distance_label),
                    summary = stringResource(R.string.settings_graphics_avatar_draw_distance_summary),
                    value = avatarDrawDistanceToSliderValue(avatarDrawDistanceMeters),
                    onValueChange = { onAvatarDrawDistanceMetersChange(sliderValueToAvatarDrawDistance(it)) },
                    valueRange = AVATAR_DRAW_DISTANCE_SLIDER_MIN..AVATAR_DRAW_DISTANCE_SLIDER_MAX,
                    unit = SliderValueUnit.METERS,
                    valueFormatter = { sliderValue ->
                        val mapped = sliderValueToAvatarDrawDistance(sliderValue)
                        if (mapped <= RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD) {
                            matchWorldDistLabel
                        } else {
                            LocaleFormatters.formatMeters(mapped)
                        }
                    },
                    sliderModifier = Modifier.testTag("${testTagPrefix}_avatar_draw_distance_slider"),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = matchWorldDistLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                    Text(
                        text = stringResource(R.string.settings_graphics_avatar_draw_distance_tick_range),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
        }

        ThemedCard(
            containerColor = cs.surfaceContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = density.screenPadding, vertical = density.cardPadding),
                verticalArrangement = Arrangement.spacedBy(lookDensity.microSpacing),
            ) {
                ThemedLabeledSlider(
                    label = stringResource(R.string.settings_graphics_max_attachments_per_avatar_label),
                    summary = if (safetyCeilingActive && clampedAttach != RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO) {
                        stringResource(R.string.settings_graphics_max_attachments_per_avatar_summary_ceiling)
                    } else {
                        stringResource(R.string.settings_graphics_max_attachments_per_avatar_summary)
                    },
                    value = maxAttachmentsPerAvatarToSliderValue(clampedAttach),
                    onValueChange = { onMaxAttachmentsPerAvatarChange(sliderValueToMaxAttachmentsPerAvatar(it)) },
                    valueRange = MAX_ATTACHMENTS_SLIDER_MIN..MAX_ATTACHMENTS_SLIDER_MAX,
                    unit = SliderValueUnit.INTEGER,
                    valueFormatter = { sliderValue ->
                        when (val mapped = sliderValueToMaxAttachmentsPerAvatar(sliderValue)) {
                            RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO -> autoAttachLabel
                            RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_UNLIMITED -> unlimitedAttachLabel
                            clampedAttach -> currentAttachLabel ?: "$mapped"
                            else -> "$mapped"
                        }
                    },
                    sliderModifier = Modifier.testTag("${testTagPrefix}_max_attachments_per_avatar_slider"),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.settings_graphics_max_attachments_per_avatar_tick_auto),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                    Text(
                        text = stringResource(R.string.settings_graphics_max_attachments_per_avatar_tick_range),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                    Text(
                        text = unlimitedAttachLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
        }
    }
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
