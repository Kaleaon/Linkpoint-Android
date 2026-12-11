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
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import app.linkpoint.viewer.ui.components.ThemedLinearTrack
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import kotlinx.coroutines.launch
import app.linkpoint.viewer.ui.components.ThemedChip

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
    val voiceState by host.session.voice.state.collectAsState()
    val participants by host.session.voice.participants.collectAsState()
    val micMuted by host.session.voice.microphoneMuted.collectAsState()
    val listenOnly by host.session.voice.listenOnly.collectAsState()
    val moderatorMuted by host.session.voice.moderatorMuted.collectAsState()
    val cs = MaterialTheme.colorScheme

    fun joinVoice(listenOnlyJoin: Boolean) {
        host.session.voice.setMicrophoneMuted(listenOnlyJoin)
        scope.launch {
            runCatching { host.session.voice.joinLocal() }
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (voiceState == VoiceSessionState.CONNECTED || voiceState == VoiceSessionState.CONNECTING) {
            if (granted) {
                scope.launch { runCatching { host.session.voice.rejoinActiveWithMicrophone() } }
            }
        } else {
            joinVoice(listenOnlyJoin = !granted)
        }
    }

    val activeSpeakers = participants.values.count { it.speaking }
    val label = when (voiceState) {
        VoiceSessionState.IDLE, VoiceSessionState.CLOSED -> "Voice"
        VoiceSessionState.CONNECTING -> "Joining…"
        VoiceSessionState.CLOSING -> "Leaving…"
        VoiceSessionState.FAILED -> "Voice Err"
        VoiceSessionState.CONNECTED -> when {
            moderatorMuted -> "Mod Muted"
            listenOnly -> "Listen"
            activeSpeakers > 0 -> "Live ($activeSpeakers)"
            micMuted -> "Muted"
            else -> "Live"
        }
    }
    val icon = when (voiceState) {
        VoiceSessionState.CONNECTED -> if (micMuted || listenOnly || moderatorMuted) Icons.Filled.MicOff else Icons.Filled.Mic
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
                        if (listenOnly) {
                            val hasMic = ContextCompat.checkSelfPermission(
                                ctx,
                                Manifest.permission.RECORD_AUDIO,
                            ) == PackageManager.PERMISSION_GRANTED
                            if (hasMic) {
                                scope.launch { runCatching { host.session.voice.rejoinActiveWithMicrophone() } }
                            } else {
                                micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        } else {
                            host.session.voice.setMicrophoneMuted(!micMuted)
                        }
                    }
                    VoiceSessionState.CONNECTING -> Unit
                    else -> {
                        val hasMic = ContextCompat.checkSelfPermission(
                            ctx,
                            Manifest.permission.RECORD_AUDIO,
                        ) == PackageManager.PERMISSION_GRANTED
                        if (hasMic) {
                            joinVoice(listenOnlyJoin = false)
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
    val incomingCall by voice.incomingCall.collectAsState()
    val listenOnly by voice.listenOnly.collectAsState()
    val moderatorMuted by voice.moderatorMuted.collectAsState()
    val cs = MaterialTheme.colorScheme

    val micPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (state == VoiceSessionState.CONNECTED || state == VoiceSessionState.CONNECTING) {
            if (granted) {
                scope.launch { runCatching { voice.rejoinActiveWithMicrophone() } }
            }
        } else {
            voice.setMicrophoneMuted(!granted)
            scope.launch { runCatching { voice.joinLocal() } }
        }
    }

    val statusSubtitle = when (state) {
        VoiceSessionState.CONNECTED -> buildString {
            append("WebRTC Spatial Voice Connected · ${participants.size} active")
            if (listenOnly) append(" · Listen-only")
            if (moderatorMuted) append(" · Moderator muted")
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
        incomingCall?.let { call ->
            val callLabel = if (call.isGroupCall && call.sessionName.isNotBlank()) {
                call.sessionName
            } else {
                call.callerName.ifBlank { call.sessionName.ifBlank { stringResource(R.string.voice_incoming_call_title) } }
            }
            Column(
                modifier = Modifier.fillMaxWidth().testTag("voice_incoming_call_card"),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = if (call.isGroupCall) {
                        "${stringResource(R.string.voice_incoming_group_call_title)}: $callLabel"
                    } else {
                        "${stringResource(R.string.voice_incoming_call_title)}: $callLabel"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    color = cs.primary,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ThemedHudChip(
                        label = stringResource(R.string.voice_action_accept),
                        icon = Icons.Filled.Call,
                        active = true,
                        onClick = { host.acceptIncomingVoiceCall(call.callId) },
                        modifier = Modifier.weight(1f).testTag("voice_incoming_accept_button"),
                    )
                    ThemedHudChip(
                        label = stringResource(R.string.voice_action_reject),
                        icon = Icons.Filled.CallEnd,
                        accent = cs.error,
                        onClick = { host.rejectIncomingVoiceCall(call.callId) },
                        modifier = Modifier.weight(1f).testTag("voice_incoming_reject_button"),
                    )
                }
                HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (state == VoiceSessionState.CONNECTED || state == VoiceSessionState.CONNECTING) {
                val micButtonLabel = when {
                    listenOnly -> "Enable Mic"
                    moderatorMuted -> "Mod Muted"
                    micMuted -> "Unmute Mic"
                    else -> "Mute Mic"
                }
                ThemedHudChip(
                    label = micButtonLabel,
                    icon = if (micMuted || listenOnly || moderatorMuted) Icons.Filled.MicOff else Icons.Filled.Mic,
                    active = !micMuted && !listenOnly && !moderatorMuted,
                    onClick = {
                        if (listenOnly) {
                            val hasMic = ContextCompat.checkSelfPermission(
                                ctx,
                                Manifest.permission.RECORD_AUDIO,
                            ) == PackageManager.PERMISSION_GRANTED
                            if (hasMic) {
                                scope.launch { runCatching { voice.rejoinActiveWithMicrophone() } }
                            } else {
                                micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        } else {
                            voice.setMicrophoneMuted(!micMuted)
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
            onCheckedChange = { host.updateVoiceProcessingSettings(processing.copy(echoCancellation = it)) },
            modifier = Modifier.testTag("voice_aec_toggle"),
        )
        ThemedSwitchRow(
            title = "Automatic Gain Control (AGC)",
            checked = processing.automaticGainControl,
            onCheckedChange = { host.updateVoiceProcessingSettings(processing.copy(automaticGainControl = it)) },
            modifier = Modifier.testTag("voice_agc_toggle"),
        )
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.social_voice_noise_suppression), style = MaterialTheme.typography.labelMedium)
            Row(
                modifier = Modifier.selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for ((lvl, lbl) in listOf(
                    VoiceProcessingSettings.NS_NONE to "Off",
                    VoiceProcessingSettings.NS_LOW to "Low",
                    VoiceProcessingSettings.NS_MODERATE to "Med",
                    VoiceProcessingSettings.NS_HIGH to "High",
                    VoiceProcessingSettings.NS_VERY_HIGH to "Max",
                )) {
                    ThemedChip(
                        selected = processing.noiseSuppressionLevel == lvl,
                        onClick = { host.updateVoiceProcessingSettings(processing.copy(noiseSuppressionLevel = lvl)) },
                        label = { Text(lbl) },
                    )
                }
            }
        }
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
                ThemedLinearTrack(
                    progress = participant.level.coerceIn(0f, 1f),
                    fillColor = if (participant.speaking) cs.primary else cs.outlineVariant,
                    height = 6.dp,
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .semantics { contentDescription = "$displayName audio level" },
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
