package app.linkpoint.viewer.ui

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.linkpoint.core.audio.MicPcmCaptureBuffer
import app.linkpoint.core.audio.WavPcmParser
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedLinearTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * On-device microphone sound recorder dialog capturing 44.1 kHz mono 16-bit PCM up to 30 seconds
 * with live input level meter, countdown timer, and AudioTrack playback preview.
 *
 * Caller MUST verify/request `Manifest.permission.RECORD_AUDIO` on demand before showing this dialog.
 */
@Composable
internal fun MicSoundRecorderDialog(
    onRecorded: (wavBytes: ByteArray, suggestedName: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val scope = rememberCoroutineScope()

    val captureBuffer = remember { MicPcmCaptureBuffer() }
    val recordingFlag = remember { AtomicBoolean(false) }
    val playingFlag = remember { AtomicBoolean(false) }

    var isRecording by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(false) }
    var recordedPcm by remember { mutableStateOf<ShortArray?>(null) }
    var elapsedSec by remember { mutableFloatStateOf(0f) }
    var remainingSec by remember { mutableFloatStateOf(WavPcmParser.SL_MAX_SOUND_DURATION_SEC) }
    var liveLevel by remember { mutableFloatStateOf(0f) }
    var recorderError by remember { mutableStateOf<String?>(null) }
    var recordJob by remember { mutableStateOf<Job?>(null) }
    var playJob by remember { mutableStateOf<Job?>(null) }

    fun stopPlayback() {
        playingFlag.set(false)
        playJob?.cancel()
        playJob = null
        isPlaying = false
    }

    fun stopRecording() {
        recordingFlag.set(false)
    }

    DisposableEffect(Unit) {
        onDispose {
            recordingFlag.set(false)
            playingFlag.set(false)
            recordJob?.cancel()
            playJob?.cancel()
        }
    }

    fun startRecording() {
        stopPlayback()
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            recorderError = ctx.getString(R.string.upload_mic_permission_denied)
            return
        }
        recorderError = null
        recordedPcm = null
        captureBuffer.reset()
        elapsedSec = 0f
        remainingSec = WavPcmParser.SL_MAX_SOUND_DURATION_SEC
        liveLevel = 0f
        recordingFlag.set(true)
        isRecording = true

        recordJob = scope.launch {
            val result = withContext(Dispatchers.IO) {
                val sampleRate = WavPcmParser.SL_SAMPLE_RATE_HZ
                val minBufBytes = AudioRecord.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                )
                if (minBufBytes <= 0) {
                    return@withContext Result.failure<ShortArray>(
                        IllegalStateException(ctx.getString(R.string.upload_mic_unavailable)),
                    )
                }
                val bufferBytes = maxOf(minBufBytes * 2, sampleRate / 5 * 2)
                val recorder = AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferBytes,
                )
                if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                    recorder.release()
                    return@withContext Result.failure<ShortArray>(
                        IllegalStateException(ctx.getString(R.string.upload_mic_unavailable)),
                    )
                }
                val chunk = ShortArray(2048)
                try {
                    recorder.startRecording()
                    while (isActive && recordingFlag.get() && !captureBuffer.isFull) {
                        val read = recorder.read(chunk, 0, chunk.size)
                        if (read > 0) {
                            val _ = captureBuffer.append(chunk, read)
                            val level = MicPcmCaptureBuffer.computeNormalizedLevel(chunk, read)
                            val dur = captureBuffer.durationSec
                            val rem = captureBuffer.remainingSec
                            withContext(Dispatchers.Main) {
                                liveLevel = level
                                elapsedSec = dur
                                remainingSec = rem
                            }
                        } else if (read < 0) {
                            break
                        }
                    }
                    Result.success(captureBuffer.toPcm16Array())
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Exception) {
                    Result.failure(err)
                } finally {
                    val _ = runCatching { recorder.stop() }
                    recorder.release()
                }
            }
            recordingFlag.set(false)
            isRecording = false
            liveLevel = 0f
            result.onSuccess { pcm ->
                if (pcm.isNotEmpty()) {
                    recordedPcm = pcm
                    elapsedSec = pcm.size.toFloat() / WavPcmParser.SL_SAMPLE_RATE_HZ.toFloat()
                    remainingSec = (WavPcmParser.SL_MAX_SOUND_DURATION_SEC - elapsedSec).coerceAtLeast(0f)
                }
            }.onFailure { err ->
                recorderError = err.message ?: ctx.getString(R.string.upload_mic_unavailable)
            }
        }
    }

    fun startPlayback(pcm: ShortArray) {
        stopPlayback()
        playingFlag.set(true)
        isPlaying = true
        playJob = scope.launch {
            withContext(Dispatchers.IO) {
                val sampleRate = WavPcmParser.SL_SAMPLE_RATE_HZ
                val minBuf = AudioTrack.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                ).coerceAtLeast(4096)
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build(),
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build(),
                    )
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setBufferSizeInBytes(minBuf)
                    .build()
                try {
                    track.play()
                    var offset = 0
                    val step = 2048
                    while (isActive && playingFlag.get() && offset < pcm.size) {
                        val count = minOf(step, pcm.size - offset)
                        val written = track.write(pcm, offset, count)
                        if (written <= 0) break
                        offset += written
                    }
                } finally {
                    val _ = runCatching { track.stop() }
                    track.release()
                }
            }
            playingFlag.set(false)
            isPlaying = false
        }
    }

    ThemedDialog(
        title = stringResource(R.string.upload_mic_dialog_title),
        onDismissRequest = {
            stopRecording()
            stopPlayback()
            onDismiss()
        },
        dismissButton = {
            ThemedButton(
                onClick = {
                    stopRecording()
                    stopPlayback()
                    onDismiss()
                },
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("mic_record_cancel_btn"),
            ) {
                Text(stringResource(R.string.world_build_studio_close))
            }
        },
        confirmButton = {
            val pcm = recordedPcm
            if (pcm != null && pcm.isNotEmpty() && !isRecording) {
                ThemedButton(
                    onClick = {
                        stopPlayback()
                        val wavBytes = MicPcmCaptureBuffer.encodePcm16MonoToWav(pcm)
                        val stamp = System.currentTimeMillis() / 1000L
                        onRecorded(wavBytes, "mic_recording_$stamp.wav")
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("mic_record_use_btn"),
                ) {
                    Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.upload_mic_use_clip))
                }
            }
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().testTag("mic_record_dialog"),
            verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
        ) {
            Text(
                text = stringResource(R.string.upload_mic_hint),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.upload_mic_elapsed, elapsedSec),
                    style = MaterialTheme.typography.titleMedium,
                    color = if (isRecording) cs.error else cs.onSurface,
                    modifier = Modifier.testTag("mic_record_elapsed"),
                )
                Text(
                    text = stringResource(R.string.upload_mic_countdown, remainingSec),
                    style = MaterialTheme.typography.labelLarge,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("mic_record_countdown"),
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2)) {
                Text(
                    text = stringResource(R.string.upload_mic_level_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
                ThemedLinearTrack(
                    progress = liveLevel.coerceIn(0f, 1f),
                    height = 10.dp,
                    contentDescription = stringResource(R.string.upload_mic_level_label),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("mic_record_level_meter"),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                if (isRecording) {
                    ThemedButton(
                        onClick = { stopRecording() },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("mic_record_stop_btn"),
                    ) {
                        Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.upload_mic_stop))
                    }
                } else {
                    ThemedButton(
                        onClick = { startRecording() },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("mic_record_start_btn"),
                    ) {
                        Icon(
                            if (recordedPcm == null) Icons.Filled.Mic else Icons.Filled.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            stringResource(
                                if (recordedPcm == null) R.string.upload_mic_start else R.string.upload_mic_retake,
                            ),
                        )
                    }
                }

                val pcm = recordedPcm
                if (pcm != null && pcm.isNotEmpty() && !isRecording) {
                    ThemedButton(
                        onClick = {
                            if (isPlaying) stopPlayback() else startPlayback(pcm)
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("mic_record_play_btn"),
                    ) {
                        Icon(
                            if (isPlaying) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            stringResource(
                                if (isPlaying) R.string.upload_mic_stop_play else R.string.upload_mic_play,
                            ),
                        )
                    }
                }
            }

            recorderError?.let { err ->
                Text(
                    text = err,
                    color = cs.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag("mic_record_error"),
                )
            }
        }
    }
}
