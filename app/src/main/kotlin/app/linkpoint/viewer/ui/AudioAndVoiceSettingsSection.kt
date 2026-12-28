package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.ui.components.LinkpointUiAudio
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import kotlin.math.roundToInt

internal const val SETTINGS_AUDIO_VOICE_PANEL_KEY = "settings_audio_voice_panel"

/**
 * Audio & Voice preference panel rendered inside [SettingsScreen] and backed directly by
 * [ViewerHost.audioSettings] so master volume, mute, spatial 3D audio, parcel music, and
 * parcel media (MOAP) stay in two-way sync with the full live mixer in [SoundScreen].
 */
@Composable
internal fun AudioAndVoiceSettingsPanel(
    host: ViewerHost,
    presetGroup: PaletteFamily,
    modifier: Modifier = Modifier,
    onOpenSoundMixer: () -> Unit = {},
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val cfg by host.audioSettings.collectAsStateWithLifecycle()
    val voice = host.session.voice
    val listenOnly by voice.listenOnly.collectAsStateWithLifecycle()
    val pttEnabled by voice.pttEnabled.collectAsStateWithLifecycle()
    val pttToggleMode by voice.pttToggleMode.collectAsStateWithLifecycle()
    val performUiAudio = rememberUiAudioPerformer()

    val masterPercent = (cfg.masterVolume * 100f).roundToInt().coerceIn(0, 100)
    val subtitle = when {
        cfg.masterMuted -> stringResource(R.string.settings_audio_voice_subtitle_muted)
        cfg.soundOn -> stringResource(R.string.settings_audio_voice_subtitle_active, masterPercent)
        else -> stringResource(R.string.settings_audio_voice_subtitle_spatial_off, masterPercent)
    }
    val panelAccent = if (cfg.masterMuted) {
        cs.error
    } else {
        SettingsThemeStyle.sectionAccent(SettingsSectionRole.CONTROLS, presetGroup, cs, lp)
    }

    ThemedToolPanel(
        title = stringResource(R.string.settings_audio_voice_panel_title),
        subtitle = subtitle,
        accentColor = panelAccent,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        headerActions = {
            ThemedIconButton(
                onClick = {
                    val nextMuted = !cfg.masterMuted
                    host.setAudio { it.copy(masterMuted = nextMuted) }
                    LinkpointUiAudio.performToggle(performUiAudio, !nextMuted)
                },
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("settings_audio_voice_mute_button"),
                playInteractionSound = false,
            ) {
                Icon(
                    imageVector = if (cfg.masterMuted) {
                        LinkpointIcons.Media.VolumeMuted
                    } else {
                        LinkpointIcons.Media.VolumeOn
                    },
                    contentDescription = if (cfg.masterMuted) {
                        stringResource(R.string.world_sound_unmute_world_audio)
                    } else {
                        stringResource(R.string.world_sound_mute_world_audio)
                    },
                )
            }
        },
        modifier = modifier.testTag(SETTINGS_AUDIO_VOICE_PANEL_KEY),
    ) {
        ThemedLabeledSlider(
            label = stringResource(R.string.settings_audio_voice_master_volume_label),
            value = cfg.masterVolume,
            onValueChange = { v ->
                host.setAudio { it.copy(masterVolume = v, masterMuted = false) }
            },
            enabled = !cfg.masterMuted,
            unit = SliderValueUnit.PERCENT,
            sliderModifier = Modifier.testTag("settings_audio_voice_master_slider"),
        )
        Text(
            text = stringResource(R.string.settings_audio_voice_master_note),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        ThemedSwitchRow(
            title = stringResource(R.string.settings_audio_voice_3d_ambient_title),
            summary = stringResource(R.string.settings_audio_voice_3d_ambient_summary),
            checked = cfg.soundOn,
            onCheckedChange = { on -> host.setAudio { it.copy(soundOn = on) } },
            modifier = Modifier.testTag("settings_audio_voice_3d_ambient_switch"),
        )
        ThemedSwitchRow(
            title = stringResource(R.string.settings_audio_voice_spatial_camera_title),
            summary = if (cfg.earsAtCamera) {
                stringResource(R.string.settings_audio_voice_spatial_camera_summary)
            } else {
                stringResource(R.string.settings_audio_voice_spatial_avatar_summary)
            },
            checked = cfg.earsAtCamera,
            onCheckedChange = { on -> host.setAudio { it.copy(earsAtCamera = on) } },
            modifier = Modifier.testTag("settings_audio_voice_spatial_camera_switch"),
        )
        ThemedSwitchRow(
            title = stringResource(R.string.world_sound_head_tracked_spatial_audio),
            summary = if (cfg.headTrackedSpatialAudio) {
                stringResource(R.string.settings_audio_voice_head_tracked_summary_on)
            } else {
                stringResource(R.string.settings_audio_voice_head_tracked_summary_off)
            },
            checked = cfg.headTrackedSpatialAudio,
            onCheckedChange = { on -> host.setAudio { it.copy(headTrackedSpatialAudio = on) } },
            modifier = Modifier.testTag("settings_audio_voice_head_tracked_switch"),
        )
        ThemedHorizontalDivider()
        ThemedSwitchRow(
            title = stringResource(R.string.settings_audio_voice_parcel_music_title),
            summary = stringResource(R.string.settings_audio_voice_parcel_music_summary),
            checked = cfg.musicOn,
            onCheckedChange = { on -> host.setAudio { it.copy(musicOn = on) } },
            modifier = Modifier.testTag("settings_audio_voice_parcel_music_switch"),
        )
        ThemedSwitchRow(
            title = stringResource(R.string.settings_audio_voice_parcel_media_title),
            summary = stringResource(R.string.settings_audio_voice_parcel_media_summary),
            checked = cfg.mediaOn,
            onCheckedChange = { on -> host.setAudio { it.copy(mediaOn = on) } },
            modifier = Modifier.testTag("settings_audio_voice_parcel_media_switch"),
        )
        ThemedHorizontalDivider()
        ThemedSectionTitle(stringResource(R.string.sound_ui_panel_title))
        ThemedSwitchRow(
            title = stringResource(R.string.sound_ui_chimes_title),
            summary = stringResource(R.string.sound_ui_chimes_summary),
            checked = cfg.uiSoundsOn,
            onCheckedChange = { on -> host.setAudio { it.copy(uiSoundsOn = on) } },
            modifier = Modifier.testTag("settings_audio_voice_ui_sounds_switch"),
        )
        ThemedLabeledSlider(
            label = stringResource(R.string.sound_ui_chimes_volume_label),
            value = cfg.uiSoundsVolume,
            onValueChange = { v -> host.setAudio { it.copy(uiSoundsVolume = v) } },
            enabled = cfg.effectiveUiOn,
            unit = SliderValueUnit.PERCENT,
            sliderModifier = Modifier.testTag("settings_audio_voice_ui_sounds_slider"),
        )
        ThemedSwitchRow(
            title = stringResource(R.string.sound_ui_interaction_cues_title),
            summary = stringResource(R.string.sound_ui_interaction_cues_summary),
            checked = cfg.uiInteractionSoundsOn,
            enabled = cfg.effectiveUiOn,
            onCheckedChange = { on -> host.setAudio { it.copy(uiInteractionSoundsOn = on) } },
            modifier = Modifier.testTag("settings_audio_voice_ui_interaction_switch"),
        )
        ThemedButton(
            onClick = {
                host.openSoundTargetKey.value = SOUND_UI_SOUNDS_PANEL_KEY
                onOpenSoundMixer()
            },
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("settings_audio_voice_open_ui_sounds_button"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Media.VolumeOn,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(densityTokens.listSpacing))
            Text(stringResource(R.string.settings_audio_voice_open_ui_sounds_button))
        }
        ThemedHorizontalDivider()
        ThemedSectionTitle(stringResource(R.string.settings_audio_voice_voice_section))
        if (listenOnly) {
            // Mirror c1199: listen-only status -> ThemedInline WARNING
            // assertive, existing string/tag kept, no bottom action.
            ThemedInlineStatusBanner(
                message = stringResource(R.string.voice_status_listen_only),
                tone = StatusBadgeTone.WARNING,
                textStyle = MaterialTheme.typography.bodySmall,
                liveRegionMode = LiveRegionMode.Assertive,
                modifier = Modifier.testTag("settings_audio_voice_listen_only_status"),
            )
        }
        VoiceMicrophoneInputCard(
            host = host,
            showSectionTitle = true,
        )
        ThemedSwitchRow(
            title = stringResource(R.string.social_voice_ptt_label),
            summary = stringResource(R.string.settings_audio_voice_ptt_summary),
            checked = pttEnabled,
            onCheckedChange = { enabled -> host.setVoicePttEnabled(enabled) },
            modifier = Modifier.testTag("settings_audio_voice_ptt_switch"),
        )
        ThemedSwitchRow(
            title = stringResource(R.string.settings_audio_voice_ptt_toggle_title),
            summary = if (pttToggleMode) {
                stringResource(R.string.settings_audio_voice_ptt_toggle_summary_on)
            } else {
                stringResource(R.string.settings_audio_voice_ptt_toggle_summary_off)
            },
            checked = pttToggleMode,
            enabled = pttEnabled,
            onCheckedChange = { toggle -> host.setVoicePttToggleMode(toggle) },
            modifier = Modifier.testTag("settings_audio_voice_ptt_toggle_switch"),
        )
        ThemedButton(
            onClick = {
                host.openSoundTargetKey.value = SOUND_VOICE_PANEL_KEY
                onOpenSoundMixer()
            },
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("settings_audio_voice_open_voice_button"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Media.VoiceMic,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(densityTokens.listSpacing))
            Text(stringResource(R.string.settings_audio_voice_open_voice_button))
        }
        ThemedHorizontalDivider()
        ThemedButton(
            onClick = {
                host.openSoundTargetKey.value = null
                onOpenSoundMixer()
            },
            variant = ThemedButtonVariant.TONAL,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("settings_audio_voice_open_mixer_button"),
        ) {
            Icon(
                imageVector = LinkpointIcons.System.Sliders,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(densityTokens.listSpacing))
            Text(stringResource(R.string.settings_audio_voice_open_mixer_button))
        }
    }
}
