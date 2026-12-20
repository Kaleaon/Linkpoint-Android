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
import app.linkpoint.viewer.ui.components.ConfirmDiscardChangesDialog
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedLinearTrack
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

internal suspend fun captureMicPcmLoop(
    captureBuffer: MicPcmCaptureBuffer,
    isRecordingActive: () -> Boolean,
    readChunk: (ShortArray) -> Int,
    readErrorMessage: (Int) -> String,
    emptyCaptureMessage: String,
    onProgress: suspend (level: Float, elapsedSec: Float, remainingSec: Float) -> Unit,
): Result<ShortArray> {
    val chunk = ShortArray(2048)
    while (currentCoroutineContext().isActive && isRecordingActive() && !captureBuffer.isFull) {
        val read = readChunk(chunk)
        if (read > 0) {
            val _ = captureBuffer.append(chunk, read)
            val level = MicPcmCaptureBuffer.computeNormalizedLevel(chunk, read)
            val dur = captureBuffer.durationSec
            val rem = captureBuffer.remainingSec
            onProgress(level, dur, rem)
        } else if (read < 0) {
            return Result.failure(IllegalStateException(readErrorMessage(read)))
        }
    }
    val pcm = captureBuffer.toPcm16Array()
    if (pcm.isEmpty()) {
        return Result.failure(IllegalStateException(emptyCaptureMessage))
    }
    return Result.success(pcm)
}

internal suspend fun playMicPcmLoop(
    pcm: ShortArray,
    trackState: Int,
    isPlaybackActive: () -> Boolean,
    startPlay: () -> Unit,
    writeChunk: (ShortArray, Int, Int) -> Int,
    playbackFailedMessage: String,
    onProgress: suspend (Float) -> Unit,
): Result<Unit> {
    if (trackState != AudioTrack.STATE_INITIALIZED) {
        return Result.failure(IllegalStateException(playbackFailedMessage))
    }
    return runCatching {
        startPlay()
        var offset = 0
        val step = 2048
        val totalSamples = pcm.size.coerceAtLeast(1)
        while (currentCoroutineContext().isActive && isPlaybackActive() && offset < pcm.size) {
            val count = minOf(step, pcm.size - offset)
            val written = writeChunk(pcm, offset, count)
            if (written < 0) {
                error(playbackFailedMessage)
            }
            if (written == 0) break
            offset += written
            val progress = (offset.toFloat() / totalSamples.toFloat()).coerceIn(0f, 1f)
            onProgress(progress)
        }
    }.onFailure { err ->
        if (err is CancellationException) throw err
    }
}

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
    initialRecordedPcm: ShortArray? = null,
    captureRunner: (suspend (MicPcmCaptureBuffer, () -> Boolean, suspend (Float, Float, Float) -> Unit) -> Result<ShortArray>)? = null,
    playbackRunner: (suspend (ShortArray, () -> Boolean, suspend (Float) -> Unit) -> Result<Unit>)? = null,
    wavEncoder: (ShortArray) -> ByteArray = MicPcmCaptureBuffer::encodePcm16MonoToWav,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()

    val captureBuffer = remember { MicPcmCaptureBuffer() }
    val recordingFlag = remember { AtomicBoolean(false) }
    val playingFlag = remember { AtomicBoolean(false) }

    var isRecording by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(false) }
    var isEncodingWav by remember { mutableStateOf(false) }
    var showDiscardConfirm by remember { mutableStateOf(false) }
    var recordedPcm by remember { mutableStateOf(initialRecordedPcm) }
    var elapsedSec by remember {
        mutableFloatStateOf(
            initialRecordedPcm?.let { it.size.toFloat() / WavPcmParser.SL_SAMPLE_RATE_HZ.toFloat() } ?: 0f,
        )
    }
    var remainingSec by remember {
        mutableFloatStateOf(
            (WavPcmParser.SL_MAX_SOUND_DURATION_SEC - elapsedSec).coerceAtLeast(0f),
        )
    }
    var liveLevel by remember { mutableFloatStateOf(0f) }
    var playbackProgress by remember { mutableFloatStateOf(0f) }
    var recorderError by remember { mutableStateOf<String?>(null) }
    var recordJob by remember { mutableStateOf<Job?>(null) }
    var playJob by remember { mutableStateOf<Job?>(null) }

    fun stopPlayback() {
        playingFlag.set(false)
        playJob?.cancel()
        playJob = null
        isPlaying = false
        playbackProgress = 0f
    }

    fun stopRecording() {
        recordingFlag.set(false)
    }

    fun requestDismiss() {
        if (isEncodingWav) return
        if (recordedPcm != null && !isRecording) {
            stopPlayback()
            showDiscardConfirm = true
        } else {
            stopRecording()
            stopPlayback()
            onDismiss()
        }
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
        if (isEncodingWav) return
        stopPlayback()
        if (captureRunner == null &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        ) {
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
                if (captureRunner != null) {
                    try {
                        captureRunner(captureBuffer, { recordingFlag.get() }) { level, dur, rem ->
                            withContext(Dispatchers.Main) {
                                liveLevel = level
                                elapsedSec = dur
                                remainingSec = rem
                            }
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (err: Exception) {
                        Result.failure(err)
                    }
                } else {
                    if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                        return@withContext Result.failure<ShortArray>(
                            IllegalStateException(ctx.getString(R.string.upload_mic_permission_denied)),
                        )
                    }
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
                    try {
                        recorder.startRecording()
                        captureMicPcmLoop(
                            captureBuffer = captureBuffer,
                            isRecordingActive = { recordingFlag.get() },
                            readChunk = { chunk -> recorder.read(chunk, 0, chunk.size) },
                            readErrorMessage = { code -> ctx.getString(R.string.upload_mic_read_failed, code) },
                            emptyCaptureMessage = ctx.getString(R.string.upload_mic_empty_capture),
                            onProgress = { level, dur, rem ->
                                withContext(Dispatchers.Main) {
                                    liveLevel = level
                                    elapsedSec = dur
                                    remainingSec = rem
                                }
                            },
                        )
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (err: Exception) {
                        Result.failure(err)
                    } finally {
                        val _ = runCatching { recorder.stop() }
                        recorder.release()
                    }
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
                } else {
                    recorderError = ctx.getString(R.string.upload_mic_empty_capture)
                }
            }.onFailure { err ->
                recorderError = err.message ?: ctx.getString(R.string.upload_mic_unavailable)
            }
        }
    }

    fun startPlayback(pcm: ShortArray) {
        if (isEncodingWav) return
        stopPlayback()
        recorderError = null
        playingFlag.set(true)
        isPlaying = true
        playbackProgress = 0f
        playJob = scope.launch {
            val playbackResult = withContext(Dispatchers.IO) {
                val failedMessage = ctx.getString(R.string.upload_mic_playback_failed)
                if (playbackRunner != null) {
                    runCatching {
                        playbackRunner(pcm, { playingFlag.get() }) { progress ->
                            withContext(Dispatchers.Main) {
                                playbackProgress = progress
                            }
                        }.getOrThrow()
                    }.onFailure { err ->
                        if (err is CancellationException) throw err
                    }
                } else {
                    runCatching {
                        val sampleRate = WavPcmParser.SL_SAMPLE_RATE_HZ
                        val minBuf = AudioTrack.getMinBufferSize(
                            sampleRate,
                            AudioFormat.CHANNEL_OUT_MONO,
                            AudioFormat.ENCODING_PCM_16BIT,
                        )
                        if (minBuf <= 0) {
                            error(failedMessage)
                        }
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
                            .setBufferSizeInBytes(minBuf.coerceAtLeast(4096))
                            .build()
                        try {
                            playMicPcmLoop(
                                pcm = pcm,
                                trackState = track.state,
                                isPlaybackActive = { playingFlag.get() },
                                startPlay = { track.play() },
                                writeChunk = { buffer, offset, count -> track.write(buffer, offset, count) },
                                playbackFailedMessage = failedMessage,
                                onProgress = { progress ->
                                    withContext(Dispatchers.Main) {
                                        playbackProgress = progress
                                    }
                                },
                            ).getOrThrow()
                        } finally {
                            if (track.state == AudioTrack.STATE_INITIALIZED) {
                                val _ = runCatching { track.stop() }
                            }
                            track.release()
                        }
                    }.onFailure { err ->
                        if (err is CancellationException) throw err
                    }
                }
            }
            playingFlag.set(false)
            isPlaying = false
            playbackProgress = 0f
            playbackResult.onFailure { err ->
                recorderError = err.message ?: ctx.getString(R.string.upload_mic_playback_failed)
            }
        }
    }

    ThemedDialog(
        title = stringResource(R.string.upload_mic_dialog_title),
        onDismissRequest = { requestDismiss() },
        dismissButton = {
            ThemedButton(
                enabled = !isEncodingWav,
                onClick = { requestDismiss() },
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
                    enabled = !isEncodingWav,
                    onClick = {
                        if (isEncodingWav) return@ThemedButton
                        stopPlayback()
                        recorderError = null
                        isEncodingWav = true
                        scope.launch {
                            val encoded = withContext(Dispatchers.Default) {
                                runCatching {
                                    wavEncoder(pcm)
                                }
                            }
                            isEncodingWav = false
                            encoded.onSuccess { wavBytes ->
                                val stamp = System.currentTimeMillis() / 1000L
                                onRecorded(wavBytes, "mic_recording_$stamp.wav")
                            }.onFailure { err ->
                                recorderError = err.message ?: ctx.getString(R.string.upload_mic_encode_failed)
                            }
                        }
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("mic_record_use_btn"),
                ) {
                    if (isEncodingWav) {
                        CrystalLoader(
                            size = 18.dp,
                            variant = CrystalLoaderVariant.Inline,
                            modifier = Modifier.testTag("mic_record_use_busy"),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.upload_mic_encoding))
                    } else {
                        Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.upload_mic_use_clip))
                    }
                }
            }
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().testTag("mic_record_dialog"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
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

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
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

            if (isPlaying) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(R.string.upload_mic_playback_progress),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                    ThemedLinearTrack(
                        progress = playbackProgress.coerceIn(0f, 1f),
                        height = 8.dp,
                        contentDescription = stringResource(R.string.upload_mic_playback_progress),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("mic_record_playback_progress"),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                        enabled = !isEncodingWav,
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
                        enabled = !isEncodingWav,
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

    if (showDiscardConfirm) {
        ConfirmDiscardChangesDialog(
            title = stringResource(R.string.upload_mic_discard_title),
            message = stringResource(R.string.upload_mic_discard_body),
            discardLabel = stringResource(R.string.upload_mic_discard_confirm),
            keepEditingLabel = stringResource(R.string.upload_mic_discard_keep),
            discardTestTag = "mic_record_discard_confirm_btn",
            keepEditingTestTag = "mic_record_discard_keep_btn",
            onDiscard = {
                showDiscardConfirm = false
                stopRecording()
                stopPlayback()
                onDismiss()
            },
            onKeepEditing = {
                showDiscardConfirm = false
            },
        )
    }
}
