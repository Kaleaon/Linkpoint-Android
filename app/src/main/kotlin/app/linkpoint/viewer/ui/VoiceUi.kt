package app.linkpoint.viewer.ui

import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.R

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.linkpoint.core.voice.VoiceAvailability
import app.linkpoint.core.voice.VoiceParticipant
import app.linkpoint.core.voice.VoiceProcessingSettings
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import kotlinx.coroutines.launch

/**
 * Compact theme-adapted WebRTC voice pill for the 3D HUD cockpit.
 * Requests `RECORD_AUDIO` gracefully on first join; falls back to listen-only if denied.
 */
@Composable
fun VoiceCockpitPill(
    host: ViewerHost,
    onOpenControls: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val voice = host.session.voice
    val voiceState by voice.state.collectAsState()
    val participants by voice.participants.collectAsState()
    val micMuted by voice.microphoneMuted.collectAsState()
    val hasMicCapture by voice.hasMicrophoneCapture.collectAsState()
    val selfModeratorMuted by voice.selfModeratorMuted.collectAsState()
    val cs = MaterialTheme.colorScheme

    fun joinVoice(listenOnly: Boolean, rejoinIfConnected: Boolean = false) {
        scope.launch {
            val currentState = voice.state.value
            if (rejoinIfConnected && (currentState == VoiceSessionState.CONNECTED || currentState == VoiceSessionState.CONNECTING)) {
                voice.leave()
            }
            voice.setMicrophoneMuted(listenOnly)
            runCatching { voice.joinLocal() }
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val currentState = voice.state.value
        if (granted) {
            joinVoice(listenOnly = false, rejoinIfConnected = true)
        } else if (currentState != VoiceSessionState.CONNECTED && currentState != VoiceSessionState.CONNECTING) {
            joinVoice(listenOnly = true)
        } else {
            voice.setMicrophoneMuted(true)
        }
    }

    val activeSpeakers = participants.values.count { it.speaking }
    val label = when (voiceState) {
        VoiceSessionState.IDLE, VoiceSessionState.CLOSED -> "Voice"
        VoiceSessionState.CONNECTING -> "Joining…"
        VoiceSessionState.CLOSING -> "Leaving…"
        VoiceSessionState.FAILED -> "Voice Err"
        VoiceSessionState.CONNECTED -> when {
            !hasMicCapture -> if (activeSpeakers > 0) "Listen ($activeSpeakers)" else "Listen-Only"
            selfModeratorMuted -> "Mod Muted"
            activeSpeakers > 0 -> "Live ($activeSpeakers)"
            micMuted -> "Muted"
            else -> "Live"
        }
    }
    val icon = when (voiceState) {
        VoiceSessionState.CONNECTED -> if (!hasMicCapture || micMuted || selfModeratorMuted) Icons.Filled.MicOff else Icons.Filled.Mic
        VoiceSessionState.CONNECTING -> Icons.Filled.GraphicEq
        else -> Icons.Filled.RecordVoiceOver
    }

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ThemedHudChip(
            label = label,
            icon = icon,
            active = voiceState == VoiceSessionState.CONNECTED,
            accent = if (voiceState == VoiceSessionState.FAILED) cs.error else cs.primary,
            onClick = {
                when (voiceState) {
                    VoiceSessionState.CONNECTED -> {
                        when {
                            !hasMicCapture -> {
                                val hasMic = ContextCompat.checkSelfPermission(
                                    ctx,
                                    Manifest.permission.RECORD_AUDIO,
                                ) == PackageManager.PERMISSION_GRANTED
                                if (hasMic) {
                                    joinVoice(listenOnly = false, rejoinIfConnected = true)
                                } else {
                                    micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            }
                            selfModeratorMuted -> Unit
                            else -> voice.setMicrophoneMuted(!micMuted)
                        }
                    }
                    VoiceSessionState.CONNECTING -> Unit
                    else -> {
                        val hasMic = ContextCompat.checkSelfPermission(
                            ctx,
                            Manifest.permission.RECORD_AUDIO,
                        ) == PackageManager.PERMISSION_GRANTED
                        if (hasMic) {
                            joinVoice(listenOnly = false)
                        } else {
                            micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    }
                }
            },
            modifier = Modifier.testTag("voice_cockpit_pill"),
        )
        if (voiceState == VoiceSessionState.CONNECTED || voiceState == VoiceSessionState.FAILED) {
            ThemedHudChip(
                label = "Mixer",
                icon = Icons.Filled.Tune,
                onClick = onOpenControls,
                modifier = Modifier.testTag("voice_mixer_open"),
            )
        }
    }
}

/**
 * Full WebRTC Voice Controls & Participant Mixer sheet styled with [ThemedToolPanel].
 * Can be shown as an overlay in `WorldScreen` or embedded inside `SoundScreen`.
 */
@Composable
fun VoiceControlsSheet(
    host: ViewerHost,
    onClose: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val voice = host.session.voice
    val state by voice.state.collectAsState()
    val availability by voice.availability.collectAsState()
    val failure by voice.failure.collectAsState()
    val participants by voice.participants.collectAsState()
    val processing by host.session.voiceProcessingSettings.collectAsState()
    val micMuted by voice.microphoneMuted.collectAsState()
    val hasMicCapture by voice.hasMicrophoneCapture.collectAsState()
    val selfModeratorMuted by voice.selfModeratorMuted.collectAsState()
    val cs = MaterialTheme.colorScheme

    val micPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        scope.launch {
            val currentState = voice.state.value
            if (granted) {
                if (currentState == VoiceSessionState.CONNECTED || currentState == VoiceSessionState.CONNECTING) {
                    voice.leave()
                }
                voice.setMicrophoneMuted(false)
                runCatching { voice.joinLocal() }
            } else {
                voice.setMicrophoneMuted(true)
                if (currentState != VoiceSessionState.CONNECTED && currentState != VoiceSessionState.CONNECTING) {
                    runCatching { voice.joinLocal() }
                }
            }
        }
    }

    val statusSubtitle = when (state) {
        VoiceSessionState.CONNECTED -> when {
            !hasMicCapture -> "Listen-only (microphone permission required) · ${participants.size} active"
            selfModeratorMuted -> "Muted by moderator · ${participants.size} active"
            else -> "WebRTC Spatial Voice Connected · ${participants.size} active"
        }
        VoiceSessionState.CONNECTING -> "Negotiating WebRTC SDP & ICE…"
        VoiceSessionState.FAILED -> failure ?: "Voice connection failed"
        else -> when (val av = availability) {
            is VoiceAvailability.WebRtc -> "Region supports WebRTC Voice"
            is VoiceAvailability.Unavailable -> "Voice unavailable: ${av.reason}"
            VoiceAvailability.Unknown -> "Voice ready (spatial parcel channel)"
        }
    }

    ThemedToolPanel(
        title = "WebRTC Voice",
        subtitle = statusSubtitle,
        accentColor = if (state == VoiceSessionState.CONNECTED) cs.primary else cs.secondary,
        onClose = onClose,
        modifier = modifier.testTag("voice_controls_sheet"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (state == VoiceSessionState.CONNECTED || state == VoiceSessionState.CONNECTING) {
                val micLabel = when {
                    state == VoiceSessionState.CONNECTED && !hasMicCapture -> "Enable Mic"
                    selfModeratorMuted -> "Mod Muted"
                    micMuted -> "Unmute Mic"
                    else -> "Mute Mic"
                }
                ThemedHudChip(
                    label = micLabel,
                    icon = if ((state == VoiceSessionState.CONNECTED && !hasMicCapture) || micMuted || selfModeratorMuted) {
                        Icons.Filled.MicOff
                    } else {
                        Icons.Filled.Mic
                    },
                    active = hasMicCapture && !micMuted && !selfModeratorMuted,
                    onClick = {
                        when {
                            state == VoiceSessionState.CONNECTED && !hasMicCapture -> {
                                val hasMic = ContextCompat.checkSelfPermission(
                                    ctx,
                                    Manifest.permission.RECORD_AUDIO,
                                ) == PackageManager.PERMISSION_GRANTED
                                if (hasMic) {
                                    scope.launch {
                                        voice.leave()
                                        voice.setMicrophoneMuted(false)
                                        runCatching { voice.joinLocal() }
                                    }
                                } else {
                                    micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            }
                            selfModeratorMuted -> Unit
                            else -> voice.setMicrophoneMuted(!micMuted)
                        }
                    },
                    modifier = Modifier.weight(1f).testTag("voice_toggle_mic_button"),
                )
                ThemedHudChip(
                    label = "Leave",
                    icon = Icons.Filled.CallEnd,
                    accent = cs.error,
                    onClick = { scope.launch { voice.leave() } },
                    modifier = Modifier.testTag("voice_leave_button"),
                )
            } else {
                ThemedHudChip(
                    label = "Join Spatial Voice",
                    icon = Icons.Filled.RecordVoiceOver,
                    active = true,
                    onClick = {
                        val hasMic = ContextCompat.checkSelfPermission(
                            ctx,
                            Manifest.permission.RECORD_AUDIO,
                        ) == PackageManager.PERMISSION_GRANTED
                        if (hasMic) {
                            scope.launch { runCatching { voice.joinLocal() } }
                        } else {
                            micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("voice_join_button"),
                )
            }
        }

        if (state == VoiceSessionState.CONNECTING || state == VoiceSessionState.CONNECTED || state == VoiceSessionState.CLOSING) {
            Text(
                text = statusSubtitle,
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.linkpointPoliteStatus(),
            )
        }

        if (!failure.isNullOrBlank()) {
            Text(
                text = failure.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = cs.error,
                modifier = Modifier.linkpointPoliteStatus(),
            )
        }

        HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
        ThemedSectionTitle("Active Speakers (${participants.size})")

        if (participants.isEmpty()) {
            Text(
                text = if (state == VoiceSessionState.CONNECTED) "No nearby speakers yet." else "Join voice to see live speakers and individual volume sliders.",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 220.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(participants.values.sortedByDescending { it.speaking }, key = { it.agentId }) { p ->
                    ParticipantMixerRow(
                        participant = p,
                        displayName = host.session.knownName(p.agentId) ?: p.agentId.toString().take(8),
                        onVolumeChange = { vol -> voice.setPeerVolume(p.agentId, vol) },
                        onToggleMute = { muted -> voice.setPeerMuted(p.agentId, muted) },
                    )
                }
            }
        }

        HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
        ThemedSectionTitle("Audio Processing")

        ThemedSwitchRow(
            title = "Echo Cancellation (AEC)",
            checked = processing.echoCancellation,
            onCheckedChange = { host.setVoiceProcessingSettings(processing.copy(echoCancellation = it)) },
            modifier = Modifier.testTag("voice_aec_toggle"),
        )
        ThemedSwitchRow(
            title = "Automatic Gain Control (AGC)",
            checked = processing.automaticGainControl,
            onCheckedChange = { host.setVoiceProcessingSettings(processing.copy(automaticGainControl = it)) },
            modifier = Modifier.testTag("voice_agc_toggle"),
        )
        ThemedSwitchRow(
            title = stringResource(R.string.social_voice_noise_suppression),
            checked = processing.noiseSuppressionLevel > VoiceProcessingSettings.NS_NONE,
            onCheckedChange = { enabled ->
                host.setVoiceProcessingSettings(
                    processing.copy(
                        noiseSuppressionLevel = if (enabled) {
                            VoiceProcessingSettings.NS_VERY_HIGH
                        } else {
                            VoiceProcessingSettings.NS_NONE
                        },
                    ),
                )
            },
            modifier = Modifier.testTag("voice_ns_toggle"),
        )
    }
}

@Composable
private fun ParticipantMixerRow(
    participant: VoiceParticipant,
    displayName: String,
    onVolumeChange: (Float) -> Unit,
    onToggleMute: (Boolean) -> Unit,
) {
    var vol by remember(participant.agentId) { mutableFloatStateOf(0.5f) }
    var muted by remember(participant.agentId, participant.muted) { mutableStateOf(participant.muted) }
    val cs = MaterialTheme.colorScheme

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (participant.speaking) cs.primary else cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                LinearProgressIndicator(
                    progress = { participant.level.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .padding(top = 2.dp)
                        .semantics { contentDescription = "$displayName audio level" },
                    color = if (participant.speaking) cs.primary else cs.outlineVariant,
                )
            }
            IconButton(
                onClick = {
                    muted = !muted
                    onToggleMute(muted)
                },
                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
            ) {
                Icon(
                    imageVector = if (muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                    contentDescription = if (muted) "Unmute $displayName" else "Mute $displayName",
                    tint = if (muted) cs.error else cs.onSurface,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        ThemedLabeledSlider(
            label = "$displayName volume",
            value = vol,
            onValueChange = {
                vol = it
                onVolumeChange(it)
            },
            valueRange = 0f..1f,
            unit = SliderValueUnit.PERCENT,
            showHeader = false,
        )
    }
}
