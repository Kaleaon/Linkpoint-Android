package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.SpokenReadoutChannel
import app.linkpoint.viewer.audio.SpokenReadoutEngineStatus
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.ui.components.LinkpointUiAudio
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
fun SpokenReadoutPanel(
    host: ViewerHost,
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
) {
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
    val performUiAudio = rememberUiAudioPerformer()
    val cfg by host.audioSettings.collectAsStateWithLifecycle()
    val spokenReadoutState by host.spokenReadout.state.collectAsStateWithLifecycle()
    val readoutSubtitle = when {
        !cfg.spokenReadoutEnabled -> stringResource(FeatureWorldToolsR.string.sound_spoken_readout_subtitle_off)

        spokenReadoutState.isMuted -> stringResource(FeatureWorldToolsR.string.sound_spoken_readout_subtitle_muted)

        else -> stringResource(
            FeatureWorldToolsR.string.sound_spoken_readout_subtitle_active,
            (cfg.spokenReadoutVolume * 100).roundToInt(),
        )
    }
    ThemedToolPanel(
        title = stringResource(FeatureWorldToolsR.string.sound_spoken_readout_panel_title),
        subtitle = readoutSubtitle,
        accentColor = MaterialTheme.colorScheme.tertiary,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
    ) {
        ThemedSwitchRow(
            title = stringResource(FeatureWorldToolsR.string.sound_spoken_readout_enable_title),
            summary = stringResource(FeatureWorldToolsR.string.sound_spoken_readout_enable_summary),
            checked = cfg.spokenReadoutEnabled,
            onCheckedChange = { enabled -> host.setAudio { it.copy(spokenReadoutEnabled = enabled) } },
            modifier = Modifier.testTag("sound_spoken_readout_switch"),
        )
        if (spokenReadoutState.engineStatus == SpokenReadoutEngineStatus.UNAVAILABLE) {
            ThemedInlineStatusBanner(
                message = stringResource(FeatureWorldToolsR.string.sound_spoken_readout_tts_unavailable_notice),
                tone = StatusBadgeTone.WARNING,
                icon = LinkpointIcons.Status.Info,
                liveRegionMode = LiveRegionMode.Polite,
                modifier = Modifier.testTag("sound_spoken_readout_tts_unavailable_banner"),
            )
        } else if (spokenReadoutState.engineStatus == SpokenReadoutEngineStatus.LANGUAGE_MISSING ||
            spokenReadoutState.lastMissingLocaleTag != null
        ) {
            val missingTag = spokenReadoutState.lastMissingLocaleTag ?: activeLocale.toLanguageTag()
            ThemedInlineStatusBanner(
                message = stringResource(FeatureWorldToolsR.string.sound_spoken_readout_tts_language_missing_notice, missingTag),
                tone = StatusBadgeTone.WARNING,
                icon = LinkpointIcons.Status.Info,
                liveRegionMode = LiveRegionMode.Polite,
                modifier = Modifier.testTag("sound_spoken_readout_tts_language_missing_banner"),
            )
        }
        ThemedLabeledSlider(
            label = stringResource(FeatureWorldToolsR.string.sound_spoken_readout_volume_label),
            value = cfg.spokenReadoutVolume,
            onValueChange = { v -> host.setAudio { it.copy(spokenReadoutVolume = v) } },
            enabled = cfg.effectiveSpokenReadoutOn,
            unit = SliderValueUnit.PERCENT,
            sliderModifier = Modifier.testTag("sound_spoken_readout_volume_slider"),
        )
        val rateTemplate = stringResource(ViewerResourceBridge.stringResByName("settings_controls_unit_multiplier", "%1\$s×"))
        ThemedLabeledSlider(
            label = stringResource(FeatureWorldToolsR.string.sound_spoken_readout_rate_label),
            value = cfg.spokenReadoutRate,
            onValueChange = { v -> host.setAudio { it.copy(spokenReadoutRate = v) } },
            valueRange = 0.5f..2.0f,
            enabled = cfg.effectiveSpokenReadoutOn,
            valueFormatter = { v -> LocaleFormatters.formatMultiplier(v, template = rateTemplate, locale = activeLocale) },
            sliderModifier = Modifier.testTag("sound_spoken_readout_rate_slider"),
        )
        ThemedSwitchRow(
            title = stringResource(FeatureWorldToolsR.string.sound_spoken_readout_headset_only_title),
            summary = stringResource(FeatureWorldToolsR.string.sound_spoken_readout_headset_only_summary),
            checked = cfg.spokenReadoutHeadsetOnly,
            enabled = cfg.spokenReadoutEnabled,
            onCheckedChange = { headsetOnly -> host.setAudio { it.copy(spokenReadoutHeadsetOnly = headsetOnly) } },
            modifier = Modifier.testTag("sound_spoken_readout_headset_only"),
        )
        ThemedSectionTitle(stringResource(FeatureWorldToolsR.string.sound_spoken_readout_channels_title))
        ThemedFlowActionRow(horizontalSpacing = 6.dp) {
            val channels = listOf(
                Triple(SpokenReadoutChannel.LOCAL_CHAT, FeatureWorldToolsR.string.sound_spoken_readout_channel_local_chat, "local_chat"),
                Triple(SpokenReadoutChannel.PRIVATE_IM, FeatureWorldToolsR.string.sound_spoken_readout_channel_private_im, "private_im"),
                Triple(SpokenReadoutChannel.GROUP_CHAT, FeatureWorldToolsR.string.sound_spoken_readout_channel_group_chat, "group_chat"),
                Triple(SpokenReadoutChannel.RADAR_ALERTS, FeatureWorldToolsR.string.sound_spoken_readout_channel_radar_alerts, "radar_alerts"),
                Triple(SpokenReadoutChannel.SCRIPT_DIALOGS, FeatureWorldToolsR.string.sound_spoken_readout_channel_script_dialogs, "script_dialogs"),
            )
            for ((channel, labelRes, tagSuffix) in channels) {
                val channelEnabled = cfg.isSpokenReadoutChannelEnabled(channel)
                ThemedChip(
                    checked = channelEnabled && cfg.spokenReadoutEnabled,
                    enabled = cfg.spokenReadoutEnabled,
                    onClick = {
                        host.setAudio { it.withSpokenReadoutChannelEnabled(channel, !channelEnabled) }
                    },
                    label = { Text(stringResource(labelRes)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("sound_spoken_readout_channel_$tagSuffix"),
                )
            }
        }
        if (cfg.spokenReadoutEnabled) {
            ThemedFlowActionRow(horizontalSpacing = 6.dp) {
                ThemedChip(
                    label = stringResource(FeatureWorldToolsR.string.sound_spoken_readout_skip_chip),
                    onClick = { host.spokenReadout.skipCurrent() },
                    enabled = spokenReadoutState.isSpeaking || spokenReadoutState.queueDepth > 0,
                    modifier = Modifier.testTag("sound_spoken_readout_skip"),
                )
                ThemedChip(
                    label = stringResource(
                        if (spokenReadoutState.isMuted) {
                            FeatureWorldToolsR.string.sound_spoken_readout_unmute_chip
                        } else {
                            FeatureWorldToolsR.string.sound_spoken_readout_mute_chip
                        },
                    ),
                    playInteractionSound = false,
                    onClick = {
                        val nextMuted = host.spokenReadout.toggleMuted()
                        LinkpointUiAudio.performToggle(performUiAudio, !nextMuted)
                    },
                    modifier = Modifier.testTag("sound_spoken_readout_mute"),
                )
            }
        }
    }
}
