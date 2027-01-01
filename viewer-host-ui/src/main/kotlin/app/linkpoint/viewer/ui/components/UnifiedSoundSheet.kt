package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.ParcelAudioState
import app.linkpoint.viewer.audio.StreamStatus
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import kotlin.math.roundToInt
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/** Target section to emphasize when opening [UnifiedSoundSheetDialog] or [UnifiedSoundSheetContent]. */
enum class UnifiedSoundSection {
    MASTER,
    MUSIC,
    VOICE,
}

/** Combined header indicator state for the unified topbar Sound button. */
enum class HeaderSoundState {
    IDLE,
    MUSIC_ACTIVE,
    VOICE_LIVE,
    MASTER_MUTED,
    ERROR,
}

/** Pure, JVM-testable presentation model for the unified topbar Sound button. */
data class HeaderSoundIndicator(
    val state: HeaderSoundState,
    val icon: ImageVector,
    val isActiveSunken: Boolean,
    val isError: Boolean,
)

/**
 * Resolves the combined header Sound indicator from master audio, parcel music, and spatial voice
 * state. Priority: error > master muted > live/connecting voice > active parcel music > idle.
 */
fun resolveHeaderSoundIndicator(
    audioSettings: AudioSettings,
    parcelAudioState: ParcelAudioState,
    voiceState: VoiceSessionState,
    voiceMicMuted: Boolean = false,
    voiceListenOnly: Boolean = false,
    voiceModeratorMuted: Boolean = false,
    voicePttEnabled: Boolean = false,
    voicePttActive: Boolean = false,
    activeCallLabel: String? = null,
): HeaderSoundIndicator {
    val hasError =
        voiceState == VoiceSessionState.FAILED ||
            parcelAudioState.music == StreamStatus.ERROR ||
            parcelAudioState.mediaStatus == StreamStatus.ERROR
    if (hasError) {
        return HeaderSoundIndicator(
            state = HeaderSoundState.ERROR,
            icon = LinkpointIcons.Status.Warning,
            isActiveSunken = false,
            isError = true,
        )
    }
    if (audioSettings.masterMuted) {
        return HeaderSoundIndicator(
            state = HeaderSoundState.MASTER_MUTED,
            icon = LinkpointIcons.Media.VolumeMuted,
            isActiveSunken = true,
            isError = false,
        )
    }
    val voiceLive = voiceState == VoiceSessionState.CONNECTED &&
        !voiceMicMuted && !voiceListenOnly && !voiceModeratorMuted &&
        (!voicePttEnabled || voicePttActive)
    val voiceConnecting = voiceState == VoiceSessionState.CONNECTING
    if (voiceLive || voiceConnecting || voiceState == VoiceSessionState.CONNECTED || voicePttActive) {
        val voiceIcon = when {
            voiceConnecting -> LinkpointIcons.Media.AudioEqualizer
            !activeCallLabel.isNullOrBlank() -> LinkpointIcons.Comms.VoiceCall
            voiceLive || voicePttActive -> LinkpointIcons.Media.VoiceMic
            else -> LinkpointIcons.Media.VoiceMicOff
        }
        return HeaderSoundIndicator(
            state = HeaderSoundState.VOICE_LIVE,
            icon = voiceIcon,
            isActiveSunken = voiceLive || voicePttActive,
            isError = false,
        )
    }
    if (parcelAudioState.isAnyStreamActive) {
        return HeaderSoundIndicator(
            state = HeaderSoundState.MUSIC_ACTIVE,
            icon = LinkpointIcons.Media.AudioEqualizer,
            isActiveSunken = true,
            isError = false,
        )
    }
    return HeaderSoundIndicator(
        state = HeaderSoundState.IDLE,
        icon = LinkpointIcons.Media.VolumeOn,
        isActiveSunken = false,
        isError = false,
    )
}

/**
 * Modal bottom sheet hosting the unified Sound controls (Master, Parcel Music, and Voice).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UnifiedSoundSheetDialog(
    host: ViewerHost,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    initialSection: UnifiedSoundSection = UnifiedSoundSection.MASTER,
    voiceContent: @Composable () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = viewerStringResource("shell_login_sound", "Sound"),
        sheetState = sheetState,
        onClose = onDismiss,
        scrollableBody = false,
        compactHeightScrollAdaptive = false,
        modifier = modifier.testTag("topbar_sound_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        UnifiedSoundSheetContent(
            host = host,
            onClose = onDismiss,
            initialSection = initialSection,
            voiceContent = voiceContent,
        )
    }
}

/**
 * Unified Sound controls combining Master mute/volume, Parcel Music stream controls, and
 * voice controls in a single calm bottom sheet.
 */
@Composable
fun UnifiedSoundSheetContent(
    host: ViewerHost,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    initialSection: UnifiedSoundSection = UnifiedSoundSection.MASTER,
    scrollState: ScrollState = rememberScrollState(),
    scrollable: Boolean = true,
    voiceContent: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val performUiAudio = rememberUiAudioPerformer()
    val audioSettings by host.audioSettings.collectAsStateWithLifecycle()
    val parcelAudioState by host.parcelAudio.state.collectAsStateWithLifecycle()
    var voiceExpanded by rememberSaveable(initialSection) {
        mutableStateOf(initialSection == UnifiedSoundSection.VOICE)
    }
    LaunchedEffect(initialSection) {
        if (initialSection == UnifiedSoundSection.VOICE) {
            voiceExpanded = true
            scrollState.scrollTo(scrollState.maxValue)
        }
    }

    val noStreamFallback = viewerStringResource("parcel_audio_no_stream", "No parcel music stream configured")
    val streamTitle = remember(parcelAudioState, noStreamFallback) {
        ParcelAudioBarLogic.resolveStreamTitle(parcelAudioState, noStreamFallback)
    }
    val badge = ParcelAudioBarLogic.resolveStatusBadge(parcelAudioState, audioSettings)
    val badgeTone = ParcelAudioBarLogic.resolveBadgeTone(badge, parcelAudioState.meteredPaused)
    val badgeLabel = stringResource(
        when (badge) {
            ParcelAudioBadge.LIVE -> ViewerResourceBridge.stringResByName("parcel_audio_bar_badge_live", "LIVE")
            ParcelAudioBadge.BUFFERING -> ViewerResourceBridge.stringResByName("parcel_audio_bar_badge_buffering", "BUFFERING")
            ParcelAudioBadge.PAUSED -> UiComponentsR.string.parcel_audio_bar_badge_paused
            ParcelAudioBadge.STOPPED -> UiComponentsR.string.parcel_audio_bar_badge_stopped
            ParcelAudioBadge.ERROR -> ViewerResourceBridge.stringResByName("parcel_audio_bar_badge_error", "ERROR")
        },
    )
    val primaryAction = ParcelAudioBarLogic.resolvePrimaryAction(parcelAudioState, audioSettings)
    val primaryEnabled = ParcelAudioBarLogic.isPrimaryActionEnabled(parcelAudioState)
    val primaryActionLabel = stringResource(
        when (primaryAction) {
            ParcelAudioPrimaryAction.PLAY -> ViewerResourceBridge.stringResByName("parcel_audio_play", "Play")
            ParcelAudioPrimaryAction.PAUSE -> ViewerResourceBridge.stringResByName("parcel_audio_stop", "Stop")
            ParcelAudioPrimaryAction.RETRY -> UiComponentsR.string.parcel_audio_bar_retry_cd
            ParcelAudioPrimaryAction.ALLOW_METERED -> UiComponentsR.string.parcel_audio_bar_allow_metered_cd
        },
    )
    val primaryIcon = when (primaryAction) {
        ParcelAudioPrimaryAction.PAUSE -> LinkpointIcons.Media.Pause
        ParcelAudioPrimaryAction.RETRY -> LinkpointIcons.Action.Refresh
        ParcelAudioPrimaryAction.PLAY, ParcelAudioPrimaryAction.ALLOW_METERED -> LinkpointIcons.Media.Play
    }
    val musicMuted = !audioSettings.musicOn

    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(if (scrollable) Modifier.verticalScroll(scrollState) else Modifier),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        // Section 1: Master Audio
        ThemedToolPanel(
            title = viewerStringResource("world_sound_world_audio_master", "World Audio Master"),
            subtitle = if (audioSettings.masterMuted) {
                viewerStringResource("world_sound_world_audio_muted", "WORLD AUDIO MUTED")
            } else {
                viewerStringResource(
                    "world_sound_world_master_percent",
                    "World master %1\$d%%",
                    (audioSettings.masterVolume * 100f).roundToInt(),
                )
            },
            accentColor = if (audioSettings.masterMuted) cs.error else cs.primary,
            embeddedInSheet = true,
            modifier = Modifier.testTag("sound_sheet_master_section"),
        ) {
            ThemedSwitchRow(
                title = viewerStringResource("world_quick_prefs_audio_master_mute", "Mute World Audio"),
                checked = audioSettings.masterMuted,
                onCheckedChange = { muted -> host.setAudio { it.copy(masterMuted = muted) } },
                invertAudioCue = true,
                modifier = Modifier.testTag("sound_sheet_master_mute"),
            )
            ThemedLabeledSlider(
                label = viewerStringResource("world_sound_world_master_volume", "World master volume"),
                value = audioSettings.masterVolume,
                onValueChange = { volume ->
                    host.setAudio { it.copy(masterVolume = volume.coerceIn(0f, 1f), masterMuted = false) }
                },
                enabled = !audioSettings.masterMuted,
                unit = SliderValueUnit.PERCENT,
                sliderModifier = Modifier.testTag("sound_sheet_master_volume"),
            )
            ThemedSwitchRow(
                title = viewerStringResource("settings_audio_voice_mute_when_minimized_title", "Mute audio when minimized"),
                summary = viewerStringResource(
                    "settings_audio_voice_mute_when_minimized_summary",
                    "Mute 3D world audio, parcel music, and parcel media when switching apps",
                ),
                checked = audioSettings.muteWhenMinimized,
                onCheckedChange = { muted -> host.setAudio { it.copy(muteWhenMinimized = muted) } },
                modifier = Modifier.testTag("sound_sheet_mute_when_minimized"),
            )
        }

        // Section 2: Parcel Music
        ThemedToolPanel(
            title = viewerStringResource("parcel_audio_stream_card_title", "Parcel Audio Stream"),
            subtitle = streamTitle,
            accentColor = when (badgeTone) {
                StatusBadgeTone.ERROR -> cs.error
                StatusBadgeTone.POSITIVE -> cs.primary
                else -> cs.outlineVariant
            },
            embeddedInSheet = true,
            modifier = Modifier.testTag("sound_sheet_music_section"),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = parcelAudioState.activeMusicUrl?.takeIf { it.isNotBlank() } ?: noStreamFallback,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = density.listSpacing).testTag("sound_sheet_music_url"),
                )
                ThemedStatusBadge(
                    label = badgeLabel,
                    tone = badgeTone,
                    modifier = Modifier.testTag("sound_sheet_music_badge"),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedButton(
                    onClick = {
                        when (primaryAction) {
                            ParcelAudioPrimaryAction.ALLOW_METERED -> host.parcelAudio.allowPlaybackOnMeteredNetwork()

                            ParcelAudioPrimaryAction.RETRY -> host.parcelAudio.reconnectMusic()

                            ParcelAudioPrimaryAction.PAUSE -> host.parcelAudio.togglePlayPause()

                            ParcelAudioPrimaryAction.PLAY -> {
                                if (!audioSettings.musicOn) {
                                    host.setAudio { it.copy(musicOn = true) }
                                }
                                host.parcelAudio.togglePlayPause()
                            }
                        }
                    },
                    enabled = primaryEnabled,
                    variant = if (primaryAction == ParcelAudioPrimaryAction.PAUSE) {
                        ThemedButtonVariant.TONAL
                    } else {
                        ThemedButtonVariant.PRIMARY
                    },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("sound_sheet_music_play_button"),
                ) {
                    Icon(imageVector = primaryIcon, contentDescription = null)
                    Text(
                        text = primaryActionLabel,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = density.listSpacing),
                    )
                }
                ThemedIconButton(
                    onClick = {
                        LinkpointUiAudio.performToggle(performUiAudio, musicMuted)
                        host.setAudio { it.copy(musicOn = !it.musicOn) }
                    },
                    playInteractionSound = false,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("sound_sheet_music_mute_button"),
                ) {
                    Icon(
                        imageVector = if (musicMuted) LinkpointIcons.Media.VolumeMuted else LinkpointIcons.Media.VolumeOn,
                        contentDescription = stringResource(UiComponentsR.string.parcel_audio_bar_mute_cd),
                        tint = if (musicMuted) cs.error else cs.onSurfaceVariant,
                    )
                }
            }
            ThemedLabeledSlider(
                label = viewerStringResource("parcel_audio_volume_label", "Parcel music volume"),
                value = audioSettings.musicVolume,
                onValueChange = { volume ->
                    host.setAudio { it.copy(musicVolume = volume.coerceIn(0f, 1f), musicOn = true) }
                },
                enabled = !audioSettings.masterMuted && !musicMuted,
                unit = SliderValueUnit.PERCENT,
                sliderModifier = Modifier.testTag("sound_sheet_music_volume"),
            )
        }

        // Section 3: Voice (collapsible section inside UnifiedSoundSheet)
        Box(modifier = Modifier.fillMaxWidth().testTag("sound_sheet_voice_section")) {
            ThemedToolPanel(
                title = viewerStringResource("social_voice_title", "Voice"),
                accentColor = cs.tertiary,
                collapsible = true,
                expanded = voiceExpanded,
                onToggleExpanded = { voiceExpanded = !voiceExpanded },
                collapseToggleTestTag = "sound_sheet_voice_toggle",
                embeddedInSheet = true,
                modifier = Modifier.fillMaxWidth(),
            ) {
                voiceContent()
            }
        }
    }
}
