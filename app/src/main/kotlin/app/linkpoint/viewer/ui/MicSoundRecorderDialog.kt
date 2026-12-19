package app.linkpoint.viewer.ui

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.linkpoint.core.audio.MicPcmCaptureBuffer
import app.linkpoint.core.audio.WavPcmParser
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.AppAudioFocusCoordinator
import app.linkpoint.viewer.audio.SystemAudioPolicyGate
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedLinearTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

internal interface MicAudioRecordHandle {
    val isInitialized: Boolean
    fun startRecording()
    fun read(buffer: ShortArray, offset: Int, size: Int): Int
    fun stop()
    fun release()
}

internal interface MicAudioTrackHandle {
    val isInitialized: Boolean
    fun play()
    fun write(buffer: ShortArray, offset: Int, size: Int): Int
    fun stop()
    fun release()
}

internal interface MicRecorderAudioBackend {
    fun createAudioRecord(sampleRateHz: Int): MicAudioRecordHandle?
    fun createAudioTrack(sampleRateHz: Int): MicAudioTrackHandle
}

internal object AndroidMicRecorderAudioBackend : MicRecorderAudioBackend {
    override fun createAudioRecord(sampleRateHz: Int): MicAudioRecordHandle? {
        val minBufBytes = AudioRecord.getMinBufferSize(
            sampleRateHz,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBufBytes <= 0) return null
        val bufferBytes = maxOf(minBufBytes * 2, sampleRateHz / 5 * 2)
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            sampleRateHz,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufferBytes,
        )
        return object : MicAudioRecordHandle {
            override val isInitialized: Boolean
                get() = recorder.state == AudioRecord.STATE_INITIALIZED

            override fun startRecording() = recorder.startRecording()

            override fun read(buffer: ShortArray, offset: Int, size: Int): Int = recorder.read(buffer, offset, size)

            override fun stop() = recorder.stop()

            override fun release() = recorder.release()
        }
    }

    override fun createAudioTrack(sampleRateHz: Int): MicAudioTrackHandle {
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRateHz,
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
                    .setSampleRate(sampleRateHz)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(minBuf)
            .build()
        return object : MicAudioTrackHandle {
            override val isInitialized: Boolean
                get() = track.state == AudioTrack.STATE_INITIALIZED

            override fun play() = track.play()

            override fun write(buffer: ShortArray, offset: Int, size: Int): Int = track.write(buffer, offset, size)

            override fun stop() = track.stop()

            override fun release() = track.release()
        }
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
    host: ViewerHost,
    onRecorded: (wavBytes: ByteArray, suggestedName: String) -> Unit,
    onDismiss: () -> Unit,
    audioFocusCoordinator: AppAudioFocusCoordinator = host.audioFocusCoordinator,
    systemAudioPolicyGate: SystemAudioPolicyGate = host.systemAudioPolicyGate,
    isVoiceOrRingingActive: () -> Boolean = host::isVoiceOrRingingActive,
    audioBackend: MicRecorderAudioBackend = AndroidMicRecorderAudioBackend,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val cs = MaterialTheme.colorScheme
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

    fun stopAllAudioImmediately() {
        recordingFlag.set(false)
        playingFlag.set(false)
        recordJob?.cancel()
        recordJob = null
        playJob?.cancel()
        playJob = null
        isRecording = false
        isPlaying = false
        liveLevel = 0f
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                stopAllAudioImmediately()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            stopAllAudioImmediately()
        }
    }

    fun startRecording() {
        stopPlayback()
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            recorderError = ctx.getString(R.string.upload_mic_permission_denied)
            return
        }
        if (isVoiceOrRingingActive() || !systemAudioPolicyGate.isAudioModeNormal()) {
            recorderError = ctx.getString(R.string.inventory_preview_status_voice_or_call_active)
            return
        }

        val focusOwner = Any()
        val focusAbandoned = AtomicBoolean(false)
        val focusLost = AtomicBoolean(false)
        val activeJobRef = AtomicReference<Job?>(null)

        fun abandonFocusOnce(
            externalLoss: Boolean = false,
            transientExternalLoss: Boolean = false,
        ) {
            if (!focusAbandoned.compareAndSet(false, true)) return
            audioFocusCoordinator.abandonTonePreviewFocus(
                owner = focusOwner,
                externalLoss = externalLoss,
                transientExternalLoss = transientExternalLoss,
            )
        }

        val focusResult = audioFocusCoordinator.requestTonePreviewFocus(focusOwner) { change ->
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS -> {
                    focusLost.set(true)
                    recordingFlag.set(false)
                    activeJobRef.get()?.cancel()
                    abandonFocusOnce(externalLoss = true)
                }

                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    focusLost.set(true)
                    recordingFlag.set(false)
                    activeJobRef.get()?.cancel()
                    abandonFocusOnce(externalLoss = false, transientExternalLoss = true)
                }
            }
        }
        if (focusResult != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            recorderError = ctx.getString(R.string.inventory_preview_status_audio_focus_denied)
            return
        }
        if (focusLost.get()) {
            abandonFocusOnce()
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

        val job = scope.launch {
            try {
                val result = withContext(ioDispatcher) {
                    val sampleRate = WavPcmParser.SL_SAMPLE_RATE_HZ
                    var recorder: MicAudioRecordHandle? = null
                    var started = false
                    try {
                        val created = audioBackend.createAudioRecord(sampleRate)
                        if (created == null) {
                            return@withContext Result.failure<ShortArray>(
                                IllegalStateException(ctx.getString(R.string.upload_mic_unavailable)),
                            )
                        }
                        recorder = created
                        if (!created.isInitialized) {
                            return@withContext Result.failure<ShortArray>(
                                IllegalStateException(ctx.getString(R.string.upload_mic_unavailable)),
                            )
                        }
                        val chunk = ShortArray(2048)
                        created.startRecording()
                        started = true
                        while (isActive && recordingFlag.get() && !captureBuffer.isFull) {
                            val read = created.read(chunk, 0, chunk.size)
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
                        recorder?.let { activeRecorder ->
                            if (started) {
                                val _ = runCatching { activeRecorder.stop() }
                            }
                            val _ = runCatching { activeRecorder.release() }
                        }
                    }
                }
                result.onSuccess { pcm ->
                    if (pcm.isNotEmpty()) {
                        recordedPcm = pcm
                        elapsedSec = pcm.size.toFloat() / WavPcmParser.SL_SAMPLE_RATE_HZ.toFloat()
                        remainingSec = (WavPcmParser.SL_MAX_SOUND_DURATION_SEC - elapsedSec).coerceAtLeast(0f)
                    }
                }.onFailure { err ->
                    recorderError = err.message?.takeIf { it.isNotBlank() }
                        ?: ctx.getString(R.string.upload_mic_unavailable)
                }
            } finally {
                recordingFlag.set(false)
                isRecording = false
                liveLevel = 0f
                if (recordJob === activeJobRef.get()) {
                    recordJob = null
                }
                abandonFocusOnce()
            }
        }
        activeJobRef.set(job)
        recordJob = job
        val _ = job.invokeOnCompletion {
            abandonFocusOnce()
        }
        if (focusLost.get()) {
            job.cancel()
            abandonFocusOnce()
        }
    }

    fun startPlayback(pcm: ShortArray) {
        stopPlayback()
        if (isVoiceOrRingingActive()) {
            recorderError = ctx.getString(R.string.inventory_preview_status_voice_or_call_active)
            return
        }
        if (!systemAudioPolicyGate.allowsTonePreview()) {
            recorderError = if (!systemAudioPolicyGate.isAudioModeNormal()) {
                ctx.getString(R.string.inventory_preview_status_voice_or_call_active)
            } else {
                ctx.getString(R.string.inventory_preview_status_system_policy_blocked)
            }
            return
        }

        val focusOwner = Any()
        val focusAbandoned = AtomicBoolean(false)
        val focusLost = AtomicBoolean(false)
        val activeJobRef = AtomicReference<Job?>(null)

        fun abandonFocusOnce(
            externalLoss: Boolean = false,
            transientExternalLoss: Boolean = false,
        ) {
            if (!focusAbandoned.compareAndSet(false, true)) return
            audioFocusCoordinator.abandonTonePreviewFocus(
                owner = focusOwner,
                externalLoss = externalLoss,
                transientExternalLoss = transientExternalLoss,
            )
        }

        val focusResult = audioFocusCoordinator.requestTonePreviewFocus(focusOwner) { change ->
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS -> {
                    focusLost.set(true)
                    playingFlag.set(false)
                    activeJobRef.get()?.cancel()
                    abandonFocusOnce(externalLoss = true)
                }

                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    focusLost.set(true)
                    playingFlag.set(false)
                    activeJobRef.get()?.cancel()
                    abandonFocusOnce(externalLoss = false, transientExternalLoss = true)
                }
            }
        }
        if (focusResult != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            recorderError = ctx.getString(R.string.inventory_preview_status_audio_focus_denied)
            return
        }
        if (focusLost.get()) {
            abandonFocusOnce()
            return
        }

        recorderError = null
        playingFlag.set(true)
        isPlaying = true
        val job = scope.launch {
            try {
                val result = withContext(ioDispatcher) {
                    var track: MicAudioTrackHandle? = null
                    var started = false
                    try {
                        val created = audioBackend.createAudioTrack(WavPcmParser.SL_SAMPLE_RATE_HZ)
                        track = created
                        if (!created.isInitialized) {
                            return@withContext Result.failure<Unit>(
                                IllegalStateException(ctx.getString(R.string.inventory_preview_status_playback_failed)),
                            )
                        }
                        created.play()
                        started = true
                        var offset = 0
                        val step = 2048
                        while (isActive && playingFlag.get() && offset < pcm.size) {
                            val count = minOf(step, pcm.size - offset)
                            val written = created.write(pcm, offset, count)
                            if (written < 0) {
                                return@withContext Result.failure<Unit>(
                                    IllegalStateException(ctx.getString(R.string.inventory_preview_status_playback_failed)),
                                )
                            }
                            if (written == 0) break
                            offset += written
                        }
                        Result.success(Unit)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (err: Exception) {
                        Result.failure(err)
                    } finally {
                        track?.let { activeTrack ->
                            if (started) {
                                val _ = runCatching { activeTrack.stop() }
                            }
                            val _ = runCatching { activeTrack.release() }
                        }
                    }
                }
                result.onFailure { err ->
                    recorderError = err.message?.takeIf { it.isNotBlank() }
                        ?: ctx.getString(R.string.inventory_preview_status_playback_failed)
                }
            } finally {
                playingFlag.set(false)
                isPlaying = false
                if (playJob === activeJobRef.get()) {
                    playJob = null
                }
                abandonFocusOnce()
            }
        }
        activeJobRef.set(job)
        playJob = job
        val _ = job.invokeOnCompletion {
            abandonFocusOnce()
        }
        if (focusLost.get()) {
            job.cancel()
            abandonFocusOnce()
        }
    }

    ThemedDialog(
        title = stringResource(R.string.upload_mic_dialog_title),
        onDismissRequest = {
            stopAllAudioImmediately()
            onDismiss()
        },
        dismissButton = {
            ThemedButton(
                onClick = {
                    stopAllAudioImmediately()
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

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (isRecording) {
                    ThemedButton(
                        onClick = { stopRecording() },
                        playInteractionSound = false,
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
                        playInteractionSound = false,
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
                        playInteractionSound = false,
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
