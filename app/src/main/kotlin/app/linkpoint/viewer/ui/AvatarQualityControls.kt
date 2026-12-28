package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.world.AvatarPbrMaterialsMode
import app.linkpoint.viewer.world.RenderSettingBounds
import java.util.Locale
import kotlin.math.roundToInt

internal const val AVATAR_LOD_SLIDER_MIN: Float = 0.4f
internal const val AVATAR_LOD_SLIDER_MAX: Float = RenderSettingBounds.MAX_LOD_FACTOR

internal const val AVATAR_DRAW_DISTANCE_SLIDER_MIN: Float = 8f
internal const val AVATAR_DRAW_DISTANCE_SLIDER_MAX: Float = RenderSettingBounds.MAX_DRAW_DISTANCE_METERS

internal const val MAX_ATTACHMENTS_SLIDER_MIN: Float = 0f
internal const val MAX_ATTACHMENTS_SLIDER_MAX: Float = 65f

/** Maps persisted avatar LOD (`0f` Match World or `0.5f..4.0f`) to slider position `0.4f..4.0f`. */
internal fun avatarLodFactorToSliderValue(factor: Float): Float {
    val clamped = RenderSettingBounds.clampAvatarLodFactor(factor)
    return if (clamped == RenderSettingBounds.AVATAR_LOD_FACTOR_MATCH_WORLD) {
        AVATAR_LOD_SLIDER_MIN
    } else {
        clamped
    }
}

/** Maps slider position `0.4f..4.0f` back to persisted avatar LOD (`0f` Match World or `0.5f..4.0f`). */
internal fun sliderValueToAvatarLodFactor(sliderValue: Float): Float {
    if (!sliderValue.isFinite() || sliderValue < RenderSettingBounds.MIN_LOD_FACTOR - 0.05f) {
        return RenderSettingBounds.AVATAR_LOD_FACTOR_MATCH_WORLD
    }
    val rounded = (sliderValue * 10f).roundToInt() / 10f
    return RenderSettingBounds.clampAvatarLodFactor(rounded)
}

/** Maps persisted avatar draw distance (`0f` Match World or `16f..512f`) to slider position `8f..512f`. */
internal fun avatarDrawDistanceToSliderValue(distanceMeters: Float): Float {
    val clamped = RenderSettingBounds.clampAvatarDrawDistance(distanceMeters)
    return if (clamped == RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD) {
        AVATAR_DRAW_DISTANCE_SLIDER_MIN
    } else {
        clamped
    }
}

/** Maps slider position `8f..512f` back to persisted avatar draw distance (`0f` Match World or `16f..512f` in 8m steps). */
internal fun sliderValueToAvatarDrawDistance(sliderValue: Float): Float {
    if (!sliderValue.isFinite() || sliderValue < RenderSettingBounds.MIN_AVATAR_DRAW_DISTANCE_METERS - 4f) {
        return RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD
    }
    val snapped = ((sliderValue / 8f).roundToInt() * 8f)
    return RenderSettingBounds.clampAvatarDrawDistance(snapped)
}

/** Maps persisted per-avatar attachment cap (`-1` Auto, `1..64`, `0` Unlimited) to slider stop `0f..65f`. */
internal fun maxAttachmentsPerAvatarToSliderValue(limit: Int): Float = when (
    val clamped = RenderSettingBounds.clampMaxAttachmentsPerAvatar(limit)
) {
    RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO -> MAX_ATTACHMENTS_SLIDER_MIN
    RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_UNLIMITED -> MAX_ATTACHMENTS_SLIDER_MAX
    else -> clamped.toFloat()
}

/** Maps slider stop `0f..65f` back to persisted per-avatar attachment cap (`-1` Auto, `1..64`, `0` Unlimited). */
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
internal fun AvatarQualityControlsSection(
    avatarLodFactor: Float,
    onAvatarLodFactorChange: (Float) -> Unit,
    avatarPbrMaterialsMode: AvatarPbrMaterialsMode,
    onAvatarPbrMaterialsModeChange: (AvatarPbrMaterialsMode) -> Unit,
    avatarDrawDistanceMeters: Float,
    onAvatarDrawDistanceChange: (Float) -> Unit,
    maxAttachmentsPerAvatar: Int,
    onMaxAttachmentsPerAvatarChange: (Int) -> Unit,
    safetyCeilingActive: Boolean,
    tagPrefix: String,
    modifier: Modifier = Modifier,
) {
    val density = LocalLinkpointDensity.current
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(density.cardPadding),
    ) {
        AvatarLodFactorSliderCard(
            avatarLodFactor = avatarLodFactor,
            onAvatarLodFactorChange = onAvatarLodFactorChange,
            safetyCeilingActive = safetyCeilingActive,
            sliderTestTag = "${tagPrefix}_avatar_lod_slider",
        )
        AvatarPbrMaterialsModeCard(
            mode = avatarPbrMaterialsMode,
            onModeChange = onAvatarPbrMaterialsModeChange,
            safetyCeilingActive = safetyCeilingActive,
            tagPrefix = "${tagPrefix}_avatar_pbr",
        )
        AvatarDrawDistanceSliderCard(
            avatarDrawDistanceMeters = avatarDrawDistanceMeters,
            onAvatarDrawDistanceChange = onAvatarDrawDistanceChange,
            sliderTestTag = "${tagPrefix}_avatar_draw_distance_slider",
        )
        MaxAttachmentsPerAvatarSliderCard(
            maxAttachmentsPerAvatar = maxAttachmentsPerAvatar,
            onMaxAttachmentsPerAvatarChange = onMaxAttachmentsPerAvatarChange,
            safetyCeilingActive = safetyCeilingActive,
            sliderTestTag = "${tagPrefix}_max_attachments_per_avatar_slider",
        )
    }
}

@Composable
internal fun AvatarLodFactorSliderCard(
    avatarLodFactor: Float,
    onAvatarLodFactorChange: (Float) -> Unit,
    safetyCeilingActive: Boolean,
    sliderTestTag: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val matchWorldLabel = stringResource(R.string.settings_graphics_avatar_lod_match_world)
    val clamped = RenderSettingBounds.clampAvatarLodFactor(avatarLodFactor)
    val summaryText = if (safetyCeilingActive && clamped != RenderSettingBounds.AVATAR_LOD_FACTOR_MATCH_WORLD) {
        stringResource(R.string.settings_graphics_avatar_lod_summary_ceiling)
    } else {
        stringResource(R.string.settings_graphics_avatar_lod_summary)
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
                label = stringResource(R.string.settings_graphics_avatar_lod_label),
                summary = summaryText,
                value = avatarLodFactorToSliderValue(clamped),
                onValueChange = { onAvatarLodFactorChange(sliderValueToAvatarLodFactor(it)) },
                valueRange = AVATAR_LOD_SLIDER_MIN..AVATAR_LOD_SLIDER_MAX,
                unit = SliderValueUnit.DECIMAL,
                valueFormatter = { sliderValue ->
                    val mapped = sliderValueToAvatarLodFactor(sliderValue)
                    if (mapped == RenderSettingBounds.AVATAR_LOD_FACTOR_MATCH_WORLD) {
                        matchWorldLabel
                    } else {
                        String.format(Locale.US, "%.1fx", mapped)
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
                    text = matchWorldLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
                Text(
                    text = "0.5x–4.0x",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun AvatarPbrMaterialsModeCard(
    mode: AvatarPbrMaterialsMode,
    onModeChange: (AvatarPbrMaterialsMode) -> Unit,
    safetyCeilingActive: Boolean,
    tagPrefix: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val summaryText = if (safetyCeilingActive &&
        (mode == AvatarPbrMaterialsMode.FULL || mode == AvatarPbrMaterialsMode.MATCH_WORLD)
    ) {
        stringResource(R.string.settings_graphics_avatar_pbr_summary_ceiling)
    } else {
        stringResource(R.string.settings_graphics_avatar_pbr_summary)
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
            Text(
                text = stringResource(R.string.settings_graphics_avatar_pbr_label),
                style = MaterialTheme.typography.titleSmall,
                color = cs.onSurface,
            )
            ThemedSegmentedSelector(
                options = AvatarPbrMaterialsMode.entries.map { entry ->
                    ThemedSegmentedOption(
                        value = entry,
                        label = stringResource(avatarPbrModeLabelRes(entry)),
                        testTag = "${tagPrefix}_${entry.key}",
                    )
                },
                selectedValue = mode,
                onSelect = onModeChange,
                role = Role.RadioButton,
                compact = true,
            )
            Text(
                text = summaryText,
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
        }
    }
}

private fun avatarPbrModeLabelRes(mode: AvatarPbrMaterialsMode): Int = when (mode) {
    AvatarPbrMaterialsMode.MATCH_WORLD -> R.string.settings_graphics_avatar_pbr_mode_match_world
    AvatarPbrMaterialsMode.FULL -> R.string.settings_graphics_avatar_pbr_mode_full
    AvatarPbrMaterialsMode.BASE_COLOR_ONLY -> R.string.settings_graphics_avatar_pbr_mode_base_only
    AvatarPbrMaterialsMode.OFF -> R.string.settings_graphics_avatar_pbr_mode_off
}

@Composable
internal fun AvatarDrawDistanceSliderCard(
    avatarDrawDistanceMeters: Float,
    onAvatarDrawDistanceChange: (Float) -> Unit,
    sliderTestTag: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val matchWorldLabel = stringResource(R.string.settings_graphics_avatar_draw_distance_match_world)
    val clamped = RenderSettingBounds.clampAvatarDrawDistance(avatarDrawDistanceMeters)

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
                label = stringResource(R.string.settings_graphics_avatar_draw_distance_label),
                summary = stringResource(R.string.settings_graphics_avatar_draw_distance_summary),
                value = avatarDrawDistanceToSliderValue(clamped),
                onValueChange = { onAvatarDrawDistanceChange(sliderValueToAvatarDrawDistance(it)) },
                valueRange = AVATAR_DRAW_DISTANCE_SLIDER_MIN..AVATAR_DRAW_DISTANCE_SLIDER_MAX,
                unit = SliderValueUnit.INTEGER,
                valueFormatter = { sliderValue ->
                    val mapped = sliderValueToAvatarDrawDistance(sliderValue)
                    if (mapped == RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD) {
                        matchWorldLabel
                    } else {
                        "${mapped.roundToInt()} m"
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
                    text = matchWorldLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
                Text(
                    text = "16–512 m",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun MaxAttachmentsPerAvatarSliderCard(
    maxAttachmentsPerAvatar: Int,
    onMaxAttachmentsPerAvatarChange: (Int) -> Unit,
    safetyCeilingActive: Boolean,
    sliderTestTag: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val autoLabel = stringResource(R.string.settings_graphics_max_attachments_per_avatar_auto)
    val unlimitedLabel = stringResource(R.string.settings_graphics_max_attachments_per_avatar_unlimited)
    val clamped = RenderSettingBounds.clampMaxAttachmentsPerAvatar(maxAttachmentsPerAvatar)
    val summaryText = if (safetyCeilingActive && clamped != RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO) {
        stringResource(R.string.settings_graphics_max_attachments_per_avatar_summary_ceiling)
    } else {
        stringResource(R.string.settings_graphics_max_attachments_per_avatar_summary)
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
                label = stringResource(R.string.settings_graphics_max_attachments_per_avatar_label),
                summary = summaryText,
                value = maxAttachmentsPerAvatarToSliderValue(clamped),
                onValueChange = { onMaxAttachmentsPerAvatarChange(sliderValueToMaxAttachmentsPerAvatar(it)) },
                valueRange = MAX_ATTACHMENTS_SLIDER_MIN..MAX_ATTACHMENTS_SLIDER_MAX,
                unit = SliderValueUnit.INTEGER,
                valueFormatter = { sliderValue ->
                    when (val mapped = sliderValueToMaxAttachmentsPerAvatar(sliderValue)) {
                        RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO -> autoLabel
                        RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_UNLIMITED -> unlimitedLabel
                        else -> "$mapped"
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
                    text = stringResource(R.string.settings_graphics_max_attachments_per_avatar_tick_range),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
                Text(
                    text = unlimitedLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
        }
    }
}
