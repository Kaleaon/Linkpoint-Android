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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.world.RenderSettingBounds
import kotlin.math.roundToInt

internal const val MAX_NON_IMPOSTOR_SLIDER_MIN: Float = 0f
internal const val MAX_NON_IMPOSTOR_SLIDER_MAX: Float = 66f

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
