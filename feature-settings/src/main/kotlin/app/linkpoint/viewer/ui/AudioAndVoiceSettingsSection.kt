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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlin.math.roundToInt

const val SETTINGS_AUDIO_VOICE_PANEL_KEY = "settings_audio_voice_panel"

/**
 * Audio & Voice preference panel rendered inside [SettingsScreen] and backed directly by
 * [ViewerHost.audioSettings] so master volume, mute, spatial 3D audio, parcel music, and
 * parcel media (MOAP) stay in two-way sync with the full live mixer in [SoundScreen].
 */
@Composable
fun AudioAndVoiceSettingsPanel(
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
        cfg.masterMuted -> viewerStringResource("settings_audio_voice_subtitle_muted", "Master 0% · Muted")
        cfg.soundOn -> viewerStringResource("settings_audio_voice_subtitle_active", "Master %1\$d%% · Spatial audio on", masterPercent)
        else -> viewerStringResource("settings_audio_voice_subtitle_spatial_off", "Master %1\$d%% · Spatial audio off", masterPercent)
    }
    val panelAccent = if (cfg.masterMuted) {
        cs.error
    } else {
        SettingsThemeStyle.sectionAccent(SettingsSectionRole.CONTROLS, presetGroup, cs, lp)
    }

    ThemedToolPanel(
        title = viewerStringResource("settings_audio_voice_panel_title", "Audio & Voice"),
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
                        viewerStringResource("world_sound_unmute_world_audio", "Unmute world audio")
                    } else {
                        viewerStringResource("world_sound_mute_world_audio", "Mute world audio")
                    },
                )
            }
        },
        modifier = modifier.testTag(SETTINGS_AUDIO_VOICE_PANEL_KEY),
    ) {
        ThemedLabeledSlider(
            label = viewerStringResource("settings_audio_voice_master_volume_label", "Master Volume"),
            value = cfg.masterVolume,
            onValueChange = { v ->
                host.setAudio { it.copy(masterVolume = v, masterMuted = false) }
            },
            enabled = !cfg.masterMuted,
            unit = SliderValueUnit.PERCENT,
            sliderModifier = Modifier.testTag("settings_audio_voice_master_slider"),
        )
        Text(
            text = viewerStringResource("settings_audio_voice_master_note", "Controls world audio, music, and parcel media."),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        ThemedSwitchRow(
            title = viewerStringResource(
                "settings_audio_voice_mute_when_minimized_title",
                "Mute audio when minimized",
            ),
            summary = viewerStringResource(
                "settings_audio_voice_mute_when_minimized_summary",
                "Mute 3D world audio, parcel music, and parcel media when switching apps",
            ),
            checked = cfg.muteWhenMinimized,
            onCheckedChange = { muted -> host.setAudio { it.copy(muteWhenMinimized = muted) } },
            modifier = Modifier.testTag("settings_audio_voice_mute_when_minimized_switch"),
        )
        ThemedSwitchRow(
            title = viewerStringResource("settings_audio_voice_3d_ambient_title", "3D Ambient Sounds"),
            summary = viewerStringResource("settings_audio_voice_3d_ambient_summary", "In-world object and environment audio"),
            checked = cfg.soundOn,
            onCheckedChange = { on -> host.setAudio { it.copy(soundOn = on) } },
            modifier = Modifier.testTag("settings_audio_voice_3d_ambient_switch"),
        )
        ThemedSwitchRow(
            title = viewerStringResource("settings_audio_voice_spatial_camera_title", "Spatialize from Camera"),
            summary = if (cfg.earsAtCamera) {
                viewerStringResource("settings_audio_voice_spatial_camera_summary", "Ears follow camera position instead of avatar")
            } else {
                viewerStringResource("settings_audio_voice_spatial_avatar_summary", "Ears follow avatar body position instead of camera")
            },
            checked = cfg.earsAtCamera,
            onCheckedChange = { on -> host.setAudio { it.copy(earsAtCamera = on) } },
            modifier = Modifier.testTag("settings_audio_voice_spatial_camera_switch"),
        )
        ThemedSwitchRow(
            title = viewerStringResource("world_sound_head_tracked_spatial_audio", "Head-Tracked Spatial Audio"),
            summary = if (cfg.headTrackedSpatialAudio) {
                viewerStringResource("settings_audio_voice_head_tracked_summary_on", "Head-tracked spatial audio enabled for supported headsets")
            } else {
                viewerStringResource("settings_audio_voice_head_tracked_summary_off", "Fixed stereo spatialization without head tracking")
            },
            checked = cfg.headTrackedSpatialAudio,
            onCheckedChange = { on -> host.setAudio { it.copy(headTrackedSpatialAudio = on) } },
            modifier = Modifier.testTag("settings_audio_voice_head_tracked_switch"),
        )
        ThemedHorizontalDivider()
        ThemedSwitchRow(
            title = viewerStringResource("settings_audio_voice_parcel_music_title", "Parcel Music Stream"),
            summary = viewerStringResource("settings_audio_voice_parcel_music_summary", "Auto-play parcel music URLs on entry"),
            checked = cfg.musicOn,
            onCheckedChange = { on -> host.setAudio { it.copy(musicOn = on) } },
            modifier = Modifier.testTag("settings_audio_voice_parcel_music_switch"),
        )
        ThemedSwitchRow(
            title = viewerStringResource("settings_audio_voice_parcel_media_title", "Autoplay Parcel Media (MOAP)"),
            summary = viewerStringResource("settings_audio_voice_parcel_media_summary", "Play shared parcel video and web media"),
            checked = cfg.mediaOn,
            onCheckedChange = { on -> host.setAudio { it.copy(mediaOn = on) } },
            modifier = Modifier.testTag("settings_audio_voice_parcel_media_switch"),
        )
        ThemedHorizontalDivider()
        ThemedSectionTitle(viewerStringResource("sound_ui_panel_title", "Local UI & Feedback Sounds"))
        ThemedSwitchRow(
            title = viewerStringResource("sound_ui_chimes_title", "Viewer UI & alert chimes"),
            summary = viewerStringResource("sound_ui_chimes_summary", "Local chimes for chat, IMs, offers, payments, teleports, and snapshots."),
            checked = cfg.uiSoundsOn,
            onCheckedChange = { on -> host.setAudio { it.copy(uiSoundsOn = on) } },
            modifier = Modifier.testTag("settings_audio_voice_ui_sounds_switch"),
        )
        ThemedLabeledSlider(
            label = viewerStringResource("sound_ui_chimes_volume_label", "Viewer UI and alert chimes volume"),
            value = cfg.uiSoundsVolume,
            onValueChange = { v -> host.setAudio { it.copy(uiSoundsVolume = v) } },
            enabled = cfg.effectiveUiOn,
            unit = SliderValueUnit.PERCENT,
            sliderModifier = Modifier.testTag("settings_audio_voice_ui_sounds_slider"),
        )
        ThemedSwitchRow(
            title = viewerStringResource("sound_ui_interaction_cues_title", "UI interaction & layout transition cues"),
            summary = viewerStringResource("sound_ui_interaction_cues_summary", "Subtle audio feedback for buttons, toggles, sliders, tabs, and tool drawers."),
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
            Text(viewerStringResource("settings_audio_voice_open_ui_sounds_button", "Open UI Sounds & Previews"))
        }
        ThemedHorizontalDivider()
        ThemedSectionTitle(viewerStringResource("settings_audio_voice_voice_section", "Voice Preferences"))
        if (listenOnly) {
            // Mirror c1199: listen-only status -> ThemedInline WARNING
            // assertive, existing string/tag kept, no bottom action.
            ThemedInlineStatusBanner(
                message = viewerStringResource("voice_status_listen_only", "Listen-only"),
                tone = StatusBadgeTone.WARNING,
                textStyle = MaterialTheme.typography.bodySmall,
                liveRegionMode = LiveRegionMode.Assertive,
                modifier = Modifier.testTag("settings_audio_voice_listen_only_status"),
            )
        }
        FeatureSettingsHostBridge.host.VoiceMicrophoneInputCard(
            host = host,
            showSectionTitle = true,
        )
        ThemedSwitchRow(
            title = viewerStringResource("social_voice_ptt_label", "Push-to-Talk"),
            summary = viewerStringResource("settings_audio_voice_ptt_summary", "Keep your microphone muted until you activate Push-to-Talk"),
            checked = pttEnabled,
            onCheckedChange = { enabled -> host.setVoicePttEnabled(enabled) },
            modifier = Modifier.testTag("settings_audio_voice_ptt_switch"),
        )
        ThemedSwitchRow(
            title = viewerStringResource("settings_audio_voice_ptt_toggle_title", "Toggle Push-to-Talk"),
            summary = if (pttToggleMode) {
                viewerStringResource("settings_audio_voice_ptt_toggle_summary_on", "Tap Push-to-Talk once to start transmitting and again to mute")
            } else {
                viewerStringResource("settings_audio_voice_ptt_toggle_summary_off", "Hold Push-to-Talk to transmit and release to mute")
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
            Text(viewerStringResource("settings_audio_voice_open_voice_button", "Open Voice Mixer & Routing"))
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
            Text(viewerStringResource("settings_audio_voice_open_mixer_button", "Open Live Sound Mixer"))
        }
    }
}
