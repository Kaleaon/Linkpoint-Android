package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.voice.LocalMicMeterState
import app.linkpoint.core.voice.VoiceProcessingSettings
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import kotlin.math.roundToInt

/**
 * Shared Microphone Input card rendered in both [VoiceControlsSheet] and
 * [AudioAndVoiceSettingsPanel].
 *
 * Exposes:
 * - A five-segment live microphone level meter (segments 1–3 primary accent, segments 4–5
 *   overdriven warning color matching Firestorm `bar0..bar4`).
 * - A non-disruptive `Start Mic Check` / `Stop Mic Check` toggle button wired through
 *   [rememberMicrophonePermissionRequester].
 * - A `0%`–`200%` Microphone Gain slider (default `100%`) backed by [VoiceProcessingSettings.micGain].
 * - A concise helper note when Automatic Gain Control (AGC) is enabled alongside manual gain.
 *
 * Automatically stops standalone Mic Check via [DisposableEffect] when the hosting sheet or
 * settings screen is dismissed so the microphone resource is never leaked.
 */
@Composable
internal fun VoiceMicrophoneInputCard(
    host: ViewerHost,
    modifier: Modifier = Modifier,
    showSectionTitle: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val voice = host.session.voice
    val processing by host.session.voiceProcessingSettings.collectAsStateWithLifecycle()
    val meterState by voice.localMicMeter.collectAsStateWithLifecycle()

    val micPermRequester = rememberMicrophonePermissionRequester(
        host = host,
        reason = MicrophonePermissionReason.VOICE,
    )
    val hasMicPermission = micPermRequester.hasPermission()

    DisposableEffect(voice) {
        onDispose {
            voice.stopMicCheck()
        }
    }

    val activeSegments = rememberMicMeterSegments(
        meterState = meterState,
        hasMicPermission = hasMicPermission,
    )
    val levelPercent = (meterState.level.coerceIn(0f, 1f) * 100f).roundToInt()
    val meterCd = stringResource(R.string.social_voice_mic_meter_cd)
    val meterStateDesc = when {
        !hasMicPermission -> stringResource(R.string.social_voice_mic_meter_state_permission)
        meterState.clipping -> stringResource(R.string.social_voice_mic_meter_state_clipping, levelPercent)
        meterState.tuningActive || meterState.capturing -> stringResource(R.string.social_voice_mic_meter_state_active, levelPercent)
        else -> stringResource(R.string.social_voice_mic_meter_state_idle)
    }
    val meterCaption = when {
        !hasMicPermission -> stringResource(R.string.social_voice_mic_meter_caption_permission)
        meterState.clipping -> stringResource(R.string.social_voice_mic_meter_caption_clipping)
        meterState.tuningActive -> stringResource(R.string.social_voice_mic_meter_caption_active)
        meterState.capturing -> stringResource(R.string.social_voice_mic_meter_caption_live)
        else -> stringResource(R.string.social_voice_mic_meter_caption_paused)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("voice_mic_input_section"),
        verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
    ) {
        if (showSectionTitle) {
            ThemedSectionTitle(stringResource(R.string.social_voice_mic_input_title))
        }

        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            containerColor = cs.surfaceContainer,
            borderColor = if (meterState.clipping) cs.error else cs.outlineVariant,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("voice_mic_input_card"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(density.cardPadding),
                verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
            ) {
                // Top row: Input Level label + Start/Stop Mic Check toggle button.
                // At large font scales the unweighted button's intrinsic width
                // would starve the weighted label to 0dp, so cap it at half
                // the row and let its own label wrap instead.
                val capMicCheckButton = currentEffectiveFontScale() >= 1.5f
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.social_voice_mic_input_level_label),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        color = cs.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(density.itemSpacing))
                    val checkActive = meterState.tuningActive
                    ThemedButton(
                        onClick = {
                            if (checkActive) {
                                voice.stopMicCheck()
                            } else if (micPermRequester.hasPermission()) {
                                val _ = voice.startMicCheck()
                            } else {
                                micPermRequester.request(
                                    onGranted = { val _ = voice.startMicCheck() },
                                    onDenied = {},
                                )
                            }
                        },
                        variant = if (checkActive) ThemedButtonVariant.TONAL else ThemedButtonVariant.OUTLINED,
                        colors = if (checkActive) {
                            ButtonDefaults.filledTonalButtonColors(
                                containerColor = cs.themedSubtleContainerTint(ContainerTone.PRIMARY),
                                contentColor = cs.primary,
                            )
                        } else {
                            ButtonDefaults.outlinedButtonColors(
                                containerColor = cs.surfaceContainerHigh,
                                contentColor = cs.onSurfaceVariant,
                            )
                        },
                        border = look.borderStroke(
                            color = if (checkActive) cs.primary else cs.outlineVariant,
                        ),
                        modifier = Modifier
                            .then(
                                if (capMicCheckButton) {
                                    Modifier.weight(1f, fill = false)
                                } else {
                                    Modifier
                                },
                            )
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("voice_mic_check_toggle"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Media.VoiceMic,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(look.densityTokens.compactSpacing))
                        Text(
                            text = stringResource(
                                if (checkActive) {
                                    R.string.social_voice_mic_check_stop
                                } else {
                                    R.string.social_voice_mic_check_start
                                },
                            ),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }

                // Middle row: Five-segment live microphone level meter + caption
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics(mergeDescendants = true) {
                                contentDescription = meterCd
                                stateDescription = meterStateDesc
                            }
                            .testTag("voice_mic_level_meter"),
                        horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                    ) {
                        for (segmentIndex in 0 until MIC_METER_SEGMENT_COUNT) {
                            val lit = segmentIndex < activeSegments
                            val segmentColor = when {
                                !lit -> cs.surfaceVariant
                                segmentIndex >= OVERDRIVEN_FIRST_SEGMENT_INDEX -> cs.error
                                else -> cs.primary
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(14.dp)
                                    .clip(MaterialTheme.shapes.extraSmall)
                                    .background(segmentColor)
                                    .testTag("voice_mic_meter_segment_$segmentIndex"),
                            )
                        }
                    }
                    Text(
                        text = meterCaption,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (meterState.clipping) cs.error else cs.onSurfaceVariant,
                        modifier = Modifier.testTag("voice_mic_meter_caption"),
                    )
                }

                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

                // Bottom row: Microphone Gain slider (0%..200%, default 100%) + helper note
                val clampedGain = processing.clampedMicGain()
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
                ) {
                    ThemedLabeledSlider(
                        label = stringResource(R.string.social_voice_mic_gain_label),
                        value = clampedGain,
                        onValueChange = { nextGain ->
                            val normalized = (nextGain * 20f).roundToInt() / 20f
                            val clamped = normalized.coerceIn(
                                VoiceProcessingSettings.MIN_MIC_GAIN,
                                VoiceProcessingSettings.MAX_MIC_GAIN,
                            )
                            host.updateVoiceProcessingSettings(processing.copy(micGain = clamped))
                        },
                        valueRange = VoiceProcessingSettings.MIN_MIC_GAIN..VoiceProcessingSettings.MAX_MIC_GAIN,
                        unit = SliderValueUnit.PERCENT,
                        valueFormatter = { v -> "${(v * 100f).roundToInt()}%" },
                        sliderModifier = Modifier.testTag("voice_mic_gain_slider"),
                    )
                    if (processing.automaticGainControl) {
                        Text(
                            text = stringResource(R.string.social_voice_mic_agc_helper_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.testTag("voice_mic_agc_helper_note"),
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.social_voice_mic_gain_helper_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.testTag("voice_mic_gain_helper_note"),
                        )
                    }
                }
            }
        }
    }
}

internal const val MIC_METER_SEGMENT_COUNT: Int = 5
internal const val OVERDRIVEN_FIRST_SEGMENT_INDEX: Int = 3

/**
 * Maps [LocalMicMeterState] to the count of lit segments in `0..5` matching Firestorm's
 * five-segment meter (`bar0..bar4`, with `bar3`/`bar4` indicating overdriven/clipping input).
 */
internal fun rememberMicMeterSegments(
    meterState: LocalMicMeterState,
    hasMicPermission: Boolean,
): Int {
    if (!hasMicPermission) return 0
    if (!meterState.capturing && !meterState.tuningActive) return 0
    val level = meterState.level.coerceIn(0f, 1f)
    val byLevel = when {
        level >= 0.88f -> 5
        level >= 0.68f -> 4
        level >= 0.45f -> 3
        level >= 0.25f -> 2
        level >= 0.05f -> 1
        else -> 0
    }
    return if (meterState.clipping) maxOf(byLevel, OVERDRIVEN_FIRST_SEGMENT_INDEX + 1) else byLevel
}
