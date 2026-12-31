package app.linkpoint.viewer.ui.poser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.AvatarPoseTimelineState
import app.linkpoint.core.scene.BvhToAnimEncoder
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSwitchRow

@Composable
internal fun PoserTimelineSection(
    host: ViewerHost,
    timelineState: AvatarPoseTimelineState,
    onDeleteKeyframe: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val inlineSpacing = LocalLinkpointDensity.current.compactSpacing
    val keyframes = timelineState.keyframes
    val selectedKf = timelineState.selectedKeyframe
    val durationSec = timelineState.durationSec

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("poser_timeline_section"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        if (keyframes.isNotEmpty()) {
            Text(
                text = pluralStringResource(
                    R.plurals.world_poser_timeline_summary,
                    keyframes.size,
                    keyframes.size,
                    LocaleFormatters.formatDecimal(durationSec, decimals = 1),
                ),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("poser_timeline_summary_text"),
            )
        }

        ThemedFlowActionRow(horizontalSpacing = 6.dp) {
            ThemedButton(
                onClick = { host.avatarPoser.setTimelinePlaying(!timelineState.isPlaying) },
                enabled = timelineState.hasMultiKeyframeTrack && durationSec > 1e-4f,
                variant = if (timelineState.isPlaying) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.OUTLINED,
                checked = timelineState.isPlaying,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("poser_timeline_play_button"),
            ) {
                Icon(
                    imageVector = if (timelineState.isPlaying) LinkpointIcons.Media.Pause else LinkpointIcons.Media.Play,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(inlineSpacing))
                Text(
                    stringResource(
                        if (timelineState.isPlaying) {
                            R.string.world_poser_timeline_pause
                        } else {
                            R.string.world_poser_timeline_play
                        },
                    ),
                )
            }
            ThemedButton(
                onClick = { val _ = host.avatarPoser.addTimelineKeyframe() },
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("poser_timeline_add_keyframe_button"),
            ) {
                Icon(LinkpointIcons.Action.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(inlineSpacing))
                Text(stringResource(R.string.world_poser_timeline_add_keyframe))
            }
            ThemedButton(
                onClick = { val _ = host.avatarPoser.duplicateSelectedTimelineKeyframe() },
                enabled = keyframes.isNotEmpty(),
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("poser_timeline_duplicate_keyframe_button"),
            ) {
                Icon(LinkpointIcons.Action.Copy, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(inlineSpacing))
                Text(stringResource(R.string.world_poser_timeline_duplicate_keyframe))
            }
            if (selectedKf != null) {
                ThemedButton(
                    onClick = { onDeleteKeyframe(selectedKf.id) },
                    variant = ThemedButtonVariant.OUTLINED,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = cs.error),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("poser_timeline_delete_keyframe_button"),
                ) {
                    Icon(LinkpointIcons.Action.Trash, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(inlineSpacing))
                    Text(stringResource(R.string.world_poser_timeline_delete_keyframe))
                }
            }
        }

        if (keyframes.isEmpty()) {
            Text(
                text = stringResource(R.string.world_poser_timeline_empty_hint),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("poser_timeline_empty_hint"),
            )
            return@Column
        }

        if (timelineState.hasMultiKeyframeTrack && durationSec > 1e-4f) {
            ThemedLabeledSlider(
                label = stringResource(
                    R.string.world_poser_timeline_scrubber_label,
                    LocaleFormatters.formatDecimal(timelineState.playheadSec, decimals = 2),
                    LocaleFormatters.formatDecimal(durationSec, decimals = 2),
                ),
                value = timelineState.playheadSec.coerceIn(0f, durationSec),
                onValueChange = { host.avatarPoser.scrubTimeline(it) },
                valueRange = 0f..durationSec,
                valueFormatter = { "${LocaleFormatters.formatDecimal(it, decimals = 2)}s" },
                precisionStep = 0.05f,
                defaultValue = 0f,
                testTagPrefix = "poser_timeline_scrubber",
                sliderModifier = Modifier.testTag("poser_timeline_scrubber"),
            )
        }

        ThemedFlowActionRow(
            modifier = Modifier.selectableGroup(),
            horizontalSpacing = 6.dp,
        ) {
            keyframes.forEachIndexed { idx, kf ->
                ThemedChip(
                    selected = timelineState.selectedKeyframeId == kf.id,
                    onClick = { host.avatarPoser.selectTimelineKeyframe(kf.id) },
                    label = {
                        Text(
                            stringResource(
                                R.string.world_poser_timeline_keyframe_chip,
                                idx + 1,
                                LocaleFormatters.formatDecimal(kf.timeSec, decimals = 1),
                            ),
                        )
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("poser_timeline_keyframe_$idx"),
                )
            }
        }

        if (selectedKf != null) {
            val selectedIndex = keyframes.indexOfFirst { it.id == selectedKf.id }.coerceAtLeast(0)
            AdaptiveContentActionRow(
                modifier = Modifier.fillMaxWidth(),
                content = {
                    Text(
                        text = stringResource(
                            R.string.world_poser_timeline_selected_time,
                            selectedIndex + 1,
                            LocaleFormatters.formatDecimal(selectedKf.timeSec, decimals = 2),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                },
                actions = {
                    ThemedButton(
                        onClick = {
                            host.avatarPoser.moveTimelineKeyframe(
                                selectedKf.id,
                                (selectedKf.timeSec - 0.1f).coerceAtLeast(0f),
                            )
                        },
                        enabled = selectedKf.timeSec > 0f,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("poser_timeline_move_earlier_button"),
                    ) {
                        Text(stringResource(R.string.world_poser_timeline_move_earlier))
                    }
                    ThemedButton(
                        onClick = {
                            host.avatarPoser.moveTimelineKeyframe(
                                selectedKf.id,
                                (selectedKf.timeSec + 0.1f).coerceAtMost(BvhToAnimEncoder.SL_MAX_ANIMATION_DURATION_SEC),
                            )
                        },
                        enabled = selectedKf.timeSec < BvhToAnimEncoder.SL_MAX_ANIMATION_DURATION_SEC,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("poser_timeline_move_later_button"),
                    ) {
                        Text(stringResource(R.string.world_poser_timeline_move_later))
                    }
                },
            )
        }

        if (timelineState.hasMultiKeyframeTrack && durationSec > 1e-4f) {
            ThemedSwitchRow(
                title = stringResource(R.string.world_poser_timeline_loop_title),
                summary = stringResource(R.string.world_poser_timeline_loop_summary),
                checked = timelineState.loopEnabled,
                onCheckedChange = { host.avatarPoser.setTimelineLoopEnabled(it) },
                modifier = Modifier.testTag("poser_timeline_loop_switch"),
            )
            if (timelineState.loopEnabled) {
                ThemedSwitchRow(
                    title = stringResource(R.string.world_poser_timeline_seamless_loop_title),
                    summary = stringResource(R.string.world_poser_timeline_seamless_loop_summary),
                    checked = timelineState.seamlessLoopBlend,
                    onCheckedChange = { host.avatarPoser.setTimelineSeamlessLoopBlend(it) },
                    modifier = Modifier.testTag("poser_timeline_seamless_loop_switch"),
                )
                ThemedLabeledSlider(
                    label = stringResource(R.string.world_poser_timeline_loop_in_label),
                    value = timelineState.loopInSec.coerceIn(0f, durationSec),
                    onValueChange = { nextIn ->
                        host.avatarPoser.setTimelineLoopBounds(
                            loopInSec = nextIn,
                            loopOutSec = timelineState.loopOutSec.coerceAtLeast(nextIn),
                        )
                    },
                    valueRange = 0f..durationSec,
                    valueFormatter = { "${LocaleFormatters.formatDecimal(it, decimals = 2)}s" },
                    precisionStep = 0.05f,
                    defaultValue = 0f,
                    testTagPrefix = "poser_timeline_loop_in",
                    sliderModifier = Modifier.testTag("poser_timeline_loop_in_slider"),
                )
                ThemedLabeledSlider(
                    label = stringResource(R.string.world_poser_timeline_loop_out_label),
                    value = timelineState.loopOutSec.coerceIn(0f, durationSec),
                    onValueChange = { nextOut ->
                        host.avatarPoser.setTimelineLoopBounds(
                            loopInSec = timelineState.loopInSec.coerceAtMost(nextOut),
                            loopOutSec = nextOut,
                        )
                    },
                    valueRange = 0f..durationSec,
                    valueFormatter = { "${LocaleFormatters.formatDecimal(it, decimals = 2)}s" },
                    precisionStep = 0.05f,
                    defaultValue = durationSec,
                    testTagPrefix = "poser_timeline_loop_out",
                    sliderModifier = Modifier.testTag("poser_timeline_loop_out_slider"),
                )
            }
        }
    }
}
