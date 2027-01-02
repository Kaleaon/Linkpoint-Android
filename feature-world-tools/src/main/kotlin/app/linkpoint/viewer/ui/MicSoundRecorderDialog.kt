package app.linkpoint.viewer.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import androidx.annotation.RequiresPermission
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.audio.FadeCurve
import app.linkpoint.core.audio.MicPcmCaptureBuffer
import app.linkpoint.core.audio.NormalizationMode
import app.linkpoint.core.audio.SoundChunkPlan
import app.linkpoint.core.audio.SoundChunkSplicer
import app.linkpoint.core.audio.SoundStudioDsp
import app.linkpoint.core.audio.SoundStudioEditSpec
import app.linkpoint.core.audio.WavPcmParser
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.AppAudioFocusCoordinator
import app.linkpoint.viewer.audio.SystemAudioPolicyGate
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.ConfirmDiscardChangesDialog
import app.linkpoint.viewer.ui.components.LocalAdaptiveDialogSpec
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.MovableTwoPaneContainer
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAdaptiveKeyValueRow
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLinearTrack
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

interface MicCaptureAudioHandle {
    fun startRecording()
    fun read(
        buffer: ShortArray,
        offsetInShorts: Int,
        sizeInShorts: Int,
    ): Int
    fun stop()
    fun release()
}

interface MicPlaybackAudioHandle {
    val isInitialized: Boolean
        get() = true
    fun play()
    fun write(
        audioData: ShortArray,
        offsetInShorts: Int,
        sizeInShorts: Int,
    ): Int
    fun stop()
    fun release()
}

interface MicRecorderAudioFactory {
    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    fun createRecorder(sampleRateHz: Int): MicCaptureAudioHandle

    fun createPlayer(sampleRateHz: Int): MicPlaybackAudioHandle
}

private object DefaultMicRecorderAudioFactory : MicRecorderAudioFactory {
    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    override fun createRecorder(sampleRateHz: Int): MicCaptureAudioHandle {
        val minBufBytes = AudioRecord.getMinBufferSize(
            sampleRateHz,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBufBytes <= 0) {
            throw IllegalStateException("AudioRecord.getMinBufferSize returned $minBufBytes")
        }
        val bufferBytes = maxOf(minBufBytes * 2, sampleRateHz / 5 * 2)
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            sampleRateHz,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufferBytes,
        )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            throw IllegalStateException("AudioRecord failed to initialize (state=${recorder.state})")
        }
        return object : MicCaptureAudioHandle {
            override fun startRecording() = recorder.startRecording()

            override fun read(
                buffer: ShortArray,
                offsetInShorts: Int,
                sizeInShorts: Int,
            ): Int = recorder.read(buffer, offsetInShorts, sizeInShorts)

            override fun stop() = recorder.stop()

            override fun release() = recorder.release()
        }
    }

    override fun createPlayer(sampleRateHz: Int): MicPlaybackAudioHandle {
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRateHz,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) {
            throw IllegalStateException("AudioTrack.getMinBufferSize returned $minBuf")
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
                    .setSampleRate(sampleRateHz)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(minBuf.coerceAtLeast(4096))
            .build()
        if (track.state != AudioTrack.STATE_INITIALIZED) {
            track.release()
            throw IllegalStateException("AudioTrack failed to initialize (state=${track.state})")
        }
        return object : MicPlaybackAudioHandle {
            override val isInitialized: Boolean
                get() = track.state == AudioTrack.STATE_INITIALIZED

            override fun play() = track.play()

            override fun write(
                audioData: ShortArray,
                offsetInShorts: Int,
                sizeInShorts: Int,
            ): Int = track.write(audioData, offsetInShorts, sizeInShorts)

            override fun stop() = track.stop()

            override fun release() = track.release()
        }
    }
}

private class MicRecorderLocalizedException(
    val localizedReason: String,
) : IllegalStateException(localizedReason)

private fun mapRecorderErrorMessage(
    ctx: Context,
    err: Throwable,
): String = when (err) {
    is SecurityException -> ctx.getString(ViewerResourceBridge.stringResByName("upload_mic_permission_denied", "Microphone permission is required to record a sound clip. You can still choose a .wav or .ogg file without microphone permission."))
    is MicRecorderLocalizedException -> err.localizedReason
    else -> ctx.getString(ViewerResourceBridge.stringResByName("upload_mic_unavailable", "Microphone audio recorder could not be initialized."))
}

const val SOUND_STUDIO_CHUNKS_DIR: String = SoundStudioChunkStager.STAGING_DIR_NAME

internal fun resolveSoundStudioMaxDurationSec(
    host: ViewerHost?,
    multiChunkEnabled: Boolean,
): Float = if (multiChunkEnabled) {
    host?.deviceTierState?.value?.let { DeviceTierDefaults.forTier(it).soundStudioMaxDurationSec }
        ?: MicPcmCaptureBuffer.EXTENDED_MAX_DURATION_SEC
} else {
    WavPcmParser.SL_MAX_SOUND_DURATION_SEC
}

suspend fun captureMicPcmLoop(
    captureBuffer: MicPcmCaptureBuffer,
    isRecordingActive: () -> Boolean,
    readChunk: (ShortArray) -> Int,
    readErrorMessage: (Int) -> String,
    emptyCaptureMessage: String,
    onProgress: suspend (level: Float, elapsedSec: Float, remainingSec: Float) -> Unit,
): Result<ShortArray> {
    val chunk = ShortArray(2048)
    try {
        while (currentCoroutineContext().isActive && isRecordingActive() && !captureBuffer.isFull) {
            val read = readChunk(chunk)
            if (read > 0) {
                val _ = captureBuffer.append(chunk, read)
                val level = MicPcmCaptureBuffer.computeNormalizedLevel(chunk, read)
                val dur = captureBuffer.durationSec
                val rem = captureBuffer.remainingSec
                onProgress(level, dur, rem)
            } else if (read < 0) {
                return Result.failure(MicRecorderLocalizedException(readErrorMessage(read)))
            }
        }
        val pcm = captureBuffer.toPcm16Array()
        if (pcm.isEmpty()) {
            return Result.failure(MicRecorderLocalizedException(emptyCaptureMessage))
        }
        return Result.success(pcm)
    } finally {
        captureBuffer.releaseBackingStorage()
    }
}

suspend fun playMicPcmLoop(
    pcm: ShortArray,
    trackState: Int,
    isPlaybackActive: () -> Boolean,
    startPlay: () -> Unit,
    writeChunk: (ShortArray, Int, Int) -> Int,
    playbackFailedMessage: String,
    onProgress: suspend (Float) -> Unit,
    loop: Boolean = false,
): Result<Unit> {
    if (trackState != AudioTrack.STATE_INITIALIZED) {
        return Result.failure(MicRecorderLocalizedException(playbackFailedMessage))
    }
    return runCatching {
        startPlay()
        val step = 2048
        val totalSamples = pcm.size.coerceAtLeast(1)
        do {
            var offset = 0
            while (currentCoroutineContext().isActive && isPlaybackActive() && offset < pcm.size) {
                val count = minOf(step, pcm.size - offset)
                val written = writeChunk(pcm, offset, count)
                if (written < 0) {
                    throw MicRecorderLocalizedException(playbackFailedMessage)
                }
                if (written == 0) return@runCatching
                offset += written
                val progress = (offset.toFloat() / totalSamples.toFloat()).coerceIn(0f, 1f)
                onProgress(progress)
            }
        } while (loop && pcm.isNotEmpty() && currentCoroutineContext().isActive && isPlaybackActive())
    }.onFailure { err ->
        if (err is CancellationException) throw err
    }
}

/**
 * On-device Waveform Sound Studio dialog capturing 44.1 kHz mono 16-bit PCM up to 300 seconds
 * (10 Second Life chunks) or editing imported WAV clips with interactive waveform trimming,
 * fade-in/fade-out ramps, loudness normalization, loop audition, and automatic 30-second chunk
 * splitting with companion LSL sequential player script generation.
 *
 * Caller MUST verify/request `Manifest.permission.RECORD_AUDIO` on demand before recording.
 */
@Composable
fun MicSoundRecorderDialog(
    onRecorded: (wavBytes: ByteArray, suggestedName: String) -> Unit,
    onDismiss: () -> Unit,
    host: ViewerHost? = null,
    initialRecordedPcm: ShortArray? = null,
    initialClipName: String? = null,
    onMultiChunkExport: ((SoundStudioMultiChunkExport) -> Unit)? = null,
    maxDurationSec: Float = resolveSoundStudioMaxDurationSec(host, onMultiChunkExport != null),
    memoryTrimEvents: StateFlow<ViewerHost.MemoryTrimEvent>? = host?.creativeToolTrimEvent,
    captureRunner: (suspend (MicPcmCaptureBuffer, () -> Boolean, suspend (Float, Float, Float) -> Unit) -> Result<ShortArray>)? = null,
    playbackRunner: (suspend (ShortArray, () -> Boolean, suspend (Float) -> Unit) -> Result<Unit>)? = null,
    wavEncoder: (ShortArray) -> ByteArray = MicPcmCaptureBuffer::encodePcm16MonoToWav,
    audioFocusCoordinator: AppAudioFocusCoordinator? = host?.audioFocusCoordinator,
    systemAudioPolicyGate: SystemAudioPolicyGate? = host?.systemAudioPolicyGate,
    isVoiceOrRingingActive: () -> Boolean = { host?.isVoiceOrRingingActive() == true },
    audioFactory: MicRecorderAudioFactory = DefaultMicRecorderAudioFactory,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val effectiveMaxDurationSec = maxDurationSec.coerceIn(1.0f, MicPcmCaptureBuffer.EXTENDED_MAX_DURATION_SEC)
    val captureBuffer = remember(effectiveMaxDurationSec) {
        MicPcmCaptureBuffer(maxDurationSec = effectiveMaxDurationSec)
    }
    val recordingFlag = remember { AtomicBoolean(false) }
    val playingFlag = remember { AtomicBoolean(false) }
    val activeRecorder = remember { AtomicReference<MicCaptureAudioHandle?>(null) }
    val activePlayer = remember { AtomicReference<MicPlaybackAudioHandle?>(null) }
    val activeRecordFocusOwner = remember { AtomicReference<Any?>(null) }
    val activePlaybackFocusOwner = remember { AtomicReference<Any?>(null) }
    val recordJobRef = remember { AtomicReference<Job?>(null) }
    val playJobRef = remember { AtomicReference<Job?>(null) }

    var isRecording by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(false) }
    var isEncodingWav by remember { mutableStateOf(false) }
    var showDiscardConfirm by remember { mutableStateOf(false) }
    var showLslPreview by remember { mutableStateOf(false) }
    var recordedPcm by remember { mutableStateOf(initialRecordedPcm) }
    var clipBaseName by remember {
        mutableStateOf(
            initialClipName?.let(SoundChunkSplicer::sanitizeBaseName)
                ?: "mic_recording_${System.currentTimeMillis() / 1000L}",
        )
    }
    var elapsedSec by remember {
        mutableFloatStateOf(
            initialRecordedPcm?.let { it.size.toFloat() / WavPcmParser.SL_SAMPLE_RATE_HZ.toFloat() } ?: 0f,
        )
    }
    var remainingSec by remember {
        mutableFloatStateOf(
            (effectiveMaxDurationSec - elapsedSec).coerceAtLeast(0f),
        )
    }
    var liveLevel by remember { mutableFloatStateOf(0f) }
    var playbackProgress by remember { mutableFloatStateOf(0f) }
    var recorderError by remember { mutableStateOf<String?>(null) }

    // Non-destructive Sound Studio edit state
    var trimStartFraction by remember { mutableFloatStateOf(0f) }
    var trimEndFraction by remember { mutableFloatStateOf(1f) }
    var fadeInEnabled by remember { mutableStateOf(false) }
    var fadeOutEnabled by remember { mutableStateOf(false) }
    var normalizeEnabled by remember { mutableStateOf(false) }
    var loopEnabled by remember { mutableStateOf(false) }
    var includeLslScript by remember { mutableStateOf(true) }
    var waveformPeaks by remember { mutableStateOf(FloatArray(0)) }

    LaunchedEffect(recordedPcm) {
        val pcm = recordedPcm
        trimStartFraction = 0f
        trimEndFraction = 1f
        waveformPeaks = if (pcm != null && pcm.isNotEmpty()) {
            withContext(Dispatchers.Default) {
                SoundStudioDsp.downsampleWaveformPeaks(pcm, bucketCount = 48)
            }
        } else {
            FloatArray(0)
        }
    }

    LaunchedEffect(memoryTrimEvents) {
        var firstEmission = true
        memoryTrimEvents?.collect { event ->
            if (firstEmission) {
                firstEmission = false
                return@collect
            }
            if (event.tier.isAggressive && !recordingFlag.get()) {
                captureBuffer.releaseBackingStorage()
            }
        }
    }

    val totalSamples = recordedPcm?.size ?: 0
    val trimStartSample = (totalSamples * trimStartFraction).roundToInt().coerceIn(0, totalSamples)
    val trimEndSample = (totalSamples * trimEndFraction).roundToInt().coerceIn(trimStartSample, totalSamples)
    val selectedSamples = (trimEndSample - trimStartSample).coerceAtLeast(0)
    val chunkPlans = remember(selectedSamples, clipBaseName) {
        if (selectedSamples > 0) {
            SoundChunkSplicer.planChunks(
                totalSamples = selectedSamples,
                baseName = clipBaseName,
                sampleRateHz = WavPcmParser.SL_SAMPLE_RATE_HZ,
            )
        } else {
            emptyList()
        }
    }
    val isMultiChunk = chunkPlans.size > 1 && onMultiChunkExport != null
    val estimatedFeeLinden = chunkPlans.size * SoundChunkSplicer.DEFAULT_UPLOAD_FEE_LINDEN_PER_CHUNK

    fun buildCurrentEditSpec(pcmSize: Int): SoundStudioEditSpec = SoundStudioEditSpec(
        startSample = (pcmSize * trimStartFraction).roundToInt().coerceIn(0, pcmSize),
        endSample = (pcmSize * trimEndFraction).roundToInt().coerceIn(0, pcmSize),
        fadeInSec = if (fadeInEnabled) SoundStudioDsp.DEFAULT_FADE_SEC else 0f,
        fadeOutSec = if (fadeOutEnabled) SoundStudioDsp.DEFAULT_FADE_SEC else 0f,
        fadeCurve = FadeCurve.EQUAL_POWER,
        normalizationMode = if (normalizeEnabled) NormalizationMode.TARGET_RMS else NormalizationMode.NONE,
    )

    fun hasEdits(pcmSize: Int): Boolean = trimStartFraction > 0.0005f ||
        trimEndFraction < 0.9995f ||
        fadeInEnabled ||
        fadeOutEnabled ||
        normalizeEnabled ||
        pcmSize == 0

    fun abandonRecordFocus(
        owner: Any? = null,
        externalLoss: Boolean = false,
        transientExternalLoss: Boolean = false,
    ) {
        val releasedOwner = if (owner != null) {
            if (activeRecordFocusOwner.compareAndSet(owner, null)) owner else null
        } else {
            activeRecordFocusOwner.getAndSet(null)
        }
        if (releasedOwner != null) {
            audioFocusCoordinator?.abandonMicCaptureFocus(
                owner = releasedOwner,
                externalLoss = externalLoss,
                transientExternalLoss = transientExternalLoss,
            )
        }
    }

    fun abandonPlaybackFocus(
        owner: Any? = null,
        externalLoss: Boolean = false,
        transientExternalLoss: Boolean = false,
    ) {
        val releasedOwner = if (owner != null) {
            if (activePlaybackFocusOwner.compareAndSet(owner, null)) owner else null
        } else {
            activePlaybackFocusOwner.getAndSet(null)
        }
        if (releasedOwner != null) {
            audioFocusCoordinator?.abandonTonePreviewFocus(
                owner = releasedOwner,
                externalLoss = externalLoss,
                transientExternalLoss = transientExternalLoss,
            )
        }
    }

    fun stopPlayback(
        owner: Any? = null,
        externalLoss: Boolean = false,
        transientExternalLoss: Boolean = false,
        updateUiState: Boolean = true,
    ) {
        playingFlag.set(false)
        activePlayer.get()?.let { player ->
            val _ = runCatching { player.stop() }
        }
        playJobRef.getAndSet(null)?.cancel()
        if (updateUiState) {
            isPlaying = false
            playbackProgress = 0f
        }
        abandonPlaybackFocus(
            owner = owner,
            externalLoss = externalLoss,
            transientExternalLoss = transientExternalLoss,
        )
    }

    fun stopRecording(
        owner: Any? = null,
        externalLoss: Boolean = false,
        transientExternalLoss: Boolean = false,
    ) {
        recordingFlag.set(false)
        activeRecorder.get()?.let { recorder ->
            val _ = runCatching { recorder.stop() }
        }
        abandonRecordFocus(
            owner = owner,
            externalLoss = externalLoss,
            transientExternalLoss = transientExternalLoss,
        )
    }

    fun requestDismiss() {
        if (isEncodingWav) return
        if (isRecording || recordedPcm != null) {
            stopPlayback()
            showDiscardConfirm = true
        } else {
            stopRecording()
            stopPlayback()
            onDismiss()
        }
    }

    DisposableEffect(lifecycleOwner, audioFocusCoordinator) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                stopPlayback()
                stopRecording()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            stopPlayback()
            stopRecording()
            recordJobRef.getAndSet(null)?.cancel()
        }
    }

    LaunchedEffect(systemAudioPolicyGate) {
        systemAudioPolicyGate?.policyState?.collect {
            if ((playingFlag.get() || isPlaying) && !systemAudioPolicyGate.allowsTonePreview()) {
                stopPlayback()
            }
        }
    }

    fun startRecording() {
        if (isEncodingWav) return
        stopPlayback()
        abandonRecordFocus()
        if (captureRunner == null &&
            ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        ) {
            recorderError = ctx.getString(ViewerResourceBridge.stringResByName("upload_mic_permission_denied", "Microphone permission is required to record a sound clip. You can still choose a .wav or .ogg file without microphone permission."))
            return
        }
        if (isVoiceOrRingingActive() || systemAudioPolicyGate?.isAudioModeNormal() == false) {
            recorderError = ctx.getString(ViewerResourceBridge.stringResByName("inventory_preview_status_voice_or_call_active", "Unavailable during an active voice call"))
            return
        }
        val focusOwner = Any()
        val focusExternalLoss = AtomicBoolean(false)
        val focusTransientLoss = AtomicBoolean(false)
        if (audioFocusCoordinator != null) {
            activeRecordFocusOwner.set(focusOwner)
            val focusResult = audioFocusCoordinator.requestMicCaptureFocus(focusOwner) { change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_LOSS -> {
                        focusExternalLoss.set(true)
                        stopRecording(
                            owner = focusOwner,
                            externalLoss = true,
                            transientExternalLoss = false,
                        )
                    }

                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                        focusTransientLoss.set(true)
                        stopRecording(
                            owner = focusOwner,
                            externalLoss = false,
                            transientExternalLoss = true,
                        )
                    }
                }
            }
            if (focusResult != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                val _ = activeRecordFocusOwner.compareAndSet(focusOwner, null)
                recorderError = ctx.getString(ViewerResourceBridge.stringResByName("inventory_preview_status_audio_focus_denied", "Another app is using device audio"))
                return
            }
        }

        recorderError = null
        recordedPcm = null
        clipBaseName = "mic_recording_${System.currentTimeMillis() / 1000L}"
        captureBuffer.reset()
        elapsedSec = 0f
        remainingSec = effectiveMaxDurationSec
        liveLevel = 0f
        recordingFlag.set(true)
        isRecording = true

        recordJobRef.set(
            scope.launch {
                val result = try {
                    runMicCapture(
                        ctx = ctx,
                        ioDispatcher = ioDispatcher,
                        captureBuffer = captureBuffer,
                        recordingFlag = recordingFlag,
                        activeRecorder = activeRecorder,
                        audioFactory = audioFactory,
                        captureRunner = captureRunner,
                        onProgress = { level, dur, rem ->
                            liveLevel = level
                            elapsedSec = dur
                            remainingSec = rem
                        },
                    )
                } finally {
                    recordingFlag.set(false)
                    isRecording = false
                    liveLevel = 0f
                    abandonRecordFocus(
                        owner = focusOwner,
                        externalLoss = focusExternalLoss.get(),
                        transientExternalLoss = focusTransientLoss.get(),
                    )
                }
                result.onSuccess { pcm ->
                    if (pcm.isNotEmpty()) {
                        recordedPcm = pcm
                        elapsedSec = pcm.size.toFloat() / WavPcmParser.SL_SAMPLE_RATE_HZ.toFloat()
                        remainingSec = (effectiveMaxDurationSec - elapsedSec).coerceAtLeast(0f)
                    } else {
                        recorderError = ctx.getString(FeatureWorldToolsR.string.upload_mic_empty_capture)
                    }
                }.onFailure { err ->
                    recorderError = mapRecorderErrorMessage(ctx, err)
                }
            },
        )
    }

    fun startPlayback(pcm: ShortArray) {
        if (isEncodingWav) return
        stopPlayback()
        if (isVoiceOrRingingActive()) {
            recorderError = ctx.getString(ViewerResourceBridge.stringResByName("inventory_preview_status_voice_or_call_active", "Unavailable during an active voice call"))
            return
        }
        if (systemAudioPolicyGate != null && !systemAudioPolicyGate.allowsTonePreview()) {
            recorderError = if (!systemAudioPolicyGate.isAudioModeNormal()) {
                ctx.getString(ViewerResourceBridge.stringResByName("inventory_preview_status_voice_or_call_active", "Unavailable during an active voice call"))
            } else {
                ctx.getString(ViewerResourceBridge.stringResByName("inventory_preview_status_system_policy_blocked", "Blocked by Silent or Do Not Disturb mode"))
            }
            return
        }
        recorderError = null
        val focusOwner = Any()
        val focusExternalLoss = AtomicBoolean(false)
        val focusTransientLoss = AtomicBoolean(false)
        if (audioFocusCoordinator != null) {
            activePlaybackFocusOwner.set(focusOwner)
            val focusResult = audioFocusCoordinator.requestTonePreviewFocus(
                owner = focusOwner,
                onAudioBecomingNoisy = {
                    stopPlayback(
                        owner = focusOwner,
                        externalLoss = false,
                        transientExternalLoss = false,
                        updateUiState = false,
                    )
                },
            ) { change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_LOSS -> {
                        focusExternalLoss.set(true)
                        stopPlayback(
                            owner = focusOwner,
                            externalLoss = true,
                            transientExternalLoss = false,
                            updateUiState = false,
                        )
                    }

                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                        focusTransientLoss.set(true)
                        stopPlayback(
                            owner = focusOwner,
                            externalLoss = false,
                            transientExternalLoss = true,
                            updateUiState = false,
                        )
                    }
                }
            }
            if (focusResult != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                val _ = activePlaybackFocusOwner.compareAndSet(focusOwner, null)
                recorderError = ctx.getString(ViewerResourceBridge.stringResByName("inventory_preview_status_audio_focus_denied", "Another app is using device audio"))
                return
            }
        }
        playingFlag.set(true)
        isPlaying = true
        playbackProgress = 0f
        val editSpec = buildCurrentEditSpec(pcm.size)
        val applyDsp = hasEdits(pcm.size)
        val loopPlayback = loopEnabled
        playJobRef.set(
            scope.launch {
                var playbackError: Throwable? = null
                try {
                    val playablePcm = if (applyDsp) {
                        withContext(Dispatchers.Default) {
                            SoundStudioDsp.process(pcm, editSpec, WavPcmParser.SL_SAMPLE_RATE_HZ)
                        }
                    } else {
                        pcm
                    }
                    if (playablePcm.isEmpty() || !playingFlag.get()) return@launch
                    playbackError = runMicPlayback(
                        ctx = ctx,
                        ioDispatcher = ioDispatcher,
                        playablePcm = playablePcm,
                        playingFlag = playingFlag,
                        activePlayer = activePlayer,
                        audioFactory = audioFactory,
                        playbackRunner = playbackRunner,
                        loopPlayback = loopPlayback,
                        onProgress = { progress -> playbackProgress = progress },
                    )
                } finally {
                    playingFlag.set(false)
                    isPlaying = false
                    playbackProgress = 0f
                    abandonPlaybackFocus(
                        owner = focusOwner,
                        externalLoss = focusExternalLoss.get(),
                        transientExternalLoss = focusTransientLoss.get(),
                    )
                }
                playbackError?.let { err ->
                    recorderError = mapRecorderErrorMessage(ctx, err)
                }
            },
        )
    }

    ThemedDialog(
        title = stringResource(FeatureWorldToolsR.string.upload_mic_dialog_title),
        onDismissRequest = { requestDismiss() },
        canDismiss = !isEncodingWav,
        properties = micRecorderDialogProperties(isEncodingWav = isEncodingWav),
        archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
        scrollableBody = false,
        dismissButton = {
            MicRecorderDismissButton(
                isEncodingWav = isEncodingWav,
                onDismiss = { requestDismiss() },
            )
        },
        confirmButton = {
            val pcm = recordedPcm
            if (pcm != null && pcm.isNotEmpty() && !isRecording) {
                MicRecorderConfirmButton(
                    pcm = pcm,
                    isEncodingWav = isEncodingWav,
                    selectedSamples = selectedSamples,
                    isMultiChunk = isMultiChunk,
                    includeLslScript = includeLslScript,
                    loopEnabled = loopEnabled,
                    clipBaseName = clipBaseName,
                    chunkCount = chunkPlans.size,
                    editSpec = buildCurrentEditSpec(pcm.size),
                    applyDsp = hasEdits(pcm.size),
                    wavEncoder = wavEncoder,
                    ioDispatcher = ioDispatcher,
                    onStopPlayback = { stopPlayback() },
                    onStartEncoding = {
                        recorderError = null
                        isEncodingWav = true
                    },
                    onFinishEncoding = { isEncodingWav = false },
                    onEncodeError = { recorderError = it },
                    onRecorded = onRecorded,
                    onMultiChunkExport = onMultiChunkExport,
                )
            }
        },
    ) {
        MicSoundRecorderDialogContent(
            isRecording = isRecording,
            isPlaying = isPlaying,
            isEncodingWav = isEncodingWav,
            recordedPcm = recordedPcm,
            elapsedSec = elapsedSec,
            remainingSec = remainingSec,
            maxDurationSec = effectiveMaxDurationSec,
            liveLevel = liveLevel,
            playbackProgress = playbackProgress,
            recorderError = recorderError,
            waveformPeaks = waveformPeaks,
            trimStartFraction = trimStartFraction,
            trimEndFraction = trimEndFraction,
            fadeInEnabled = fadeInEnabled,
            fadeOutEnabled = fadeOutEnabled,
            normalizeEnabled = normalizeEnabled,
            loopEnabled = loopEnabled,
            chunkPlans = chunkPlans,
            estimatedFeeLinden = estimatedFeeLinden,
            includeLslScript = includeLslScript,
            onTrimStartChange = { next ->
                if (isPlaying) stopPlayback()
                trimStartFraction = next
            },
            onTrimEndChange = { next ->
                if (isPlaying) stopPlayback()
                trimEndFraction = next
            },
            onToggleFadeIn = {
                if (isPlaying) stopPlayback()
                fadeInEnabled = !fadeInEnabled
            },
            onToggleFadeOut = {
                if (isPlaying) stopPlayback()
                fadeOutEnabled = !fadeOutEnabled
            },
            onToggleNormalize = {
                if (isPlaying) stopPlayback()
                normalizeEnabled = !normalizeEnabled
            },
            onToggleLoop = {
                if (isPlaying) stopPlayback()
                loopEnabled = !loopEnabled
            },
            onToggleIncludeLsl = { includeLslScript = it },
            onPreviewLsl = { showLslPreview = true },
            onStartRecording = { startRecording() },
            onStopRecording = { stopRecording() },
            onStartPlayback = { pcm -> startPlayback(pcm) },
            onStopPlayback = { stopPlayback() },
        )
    }

    MicRecorderAuxiliaryDialogs(
        showLslPreview = showLslPreview,
        chunkPlans = chunkPlans,
        clipBaseName = clipBaseName,
        loopEnabled = loopEnabled,
        showDiscardConfirm = showDiscardConfirm,
        onDismissLslPreview = { showLslPreview = false },
        onConfirmDiscard = {
            showDiscardConfirm = false
            stopRecording()
            stopPlayback()
            onDismiss()
        },
        onDismissDiscard = { showDiscardConfirm = false },
    )
}

private fun micRecorderDialogProperties(isEncodingWav: Boolean): DialogProperties = DialogProperties(
    dismissOnBackPress = !isEncodingWav,
    dismissOnClickOutside = !isEncodingWav,
    usePlatformDefaultWidth = false,
    decorFitsSystemWindows = false,
)

@Composable
private fun MicRecorderDismissButton(
    isEncodingWav: Boolean,
    onDismiss: () -> Unit,
) {
    ThemedButton(
        enabled = !isEncodingWav,
        onClick = onDismiss,
        variant = ThemedButtonVariant.OUTLINED,
        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("mic_record_cancel_btn"),
    ) {
        Text(stringResource(ViewerResourceBridge.stringResByName("world_build_studio_close", "Close")))
    }
}

private suspend fun runMicCapture(
    ctx: Context,
    ioDispatcher: CoroutineDispatcher,
    captureBuffer: MicPcmCaptureBuffer,
    recordingFlag: AtomicBoolean,
    activeRecorder: AtomicReference<MicCaptureAudioHandle?>,
    audioFactory: MicRecorderAudioFactory,
    captureRunner: (suspend (MicPcmCaptureBuffer, () -> Boolean, suspend (Float, Float, Float) -> Unit) -> Result<ShortArray>)?,
    onProgress: (level: Float, dur: Float, rem: Float) -> Unit,
): Result<ShortArray> = withContext(ioDispatcher) {
    try {
        if (captureRunner != null) {
            try {
                val mainExecutor = ctx.mainExecutor
                captureRunner(captureBuffer, { recordingFlag.get() }) { level, dur, rem ->
                    // Never block the capture loop on the main thread: a stalled UI
                    // (or a test thread parked on a latch) would otherwise wedge
                    // recording past a focus-loss stop.
                    mainExecutor.execute {
                        if (recordingFlag.get()) {
                            onProgress(level, dur, rem)
                        }
                    }
                }.recoverCatching { err ->
                    throw MicRecorderLocalizedException(
                        (err as? MicRecorderLocalizedException)?.localizedReason
                            ?: ctx.getString(ViewerResourceBridge.stringResByName("upload_mic_unavailable", "Microphone audio recorder could not be initialized.")),
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                Result.failure(err)
            }
        } else {
            var recorder: MicCaptureAudioHandle? = null
            var started = false
            try {
                if (!recordingFlag.get()) {
                    return@withContext Result.success(captureBuffer.toPcm16Array())
                }
                if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    throw SecurityException("RECORD_AUDIO permission denied")
                }
                @SuppressLint("MissingPermission")
                val created = audioFactory.createRecorder(WavPcmParser.SL_SAMPLE_RATE_HZ)
                recorder = created
                activeRecorder.set(created)
                created.startRecording()
                started = true
                captureMicPcmLoop(
                    captureBuffer = captureBuffer,
                    isRecordingActive = { recordingFlag.get() },
                    readChunk = { chunk -> created.read(chunk, 0, chunk.size) },
                    readErrorMessage = { code -> ctx.getString(FeatureWorldToolsR.string.upload_mic_read_failed, code) },
                    emptyCaptureMessage = ctx.getString(FeatureWorldToolsR.string.upload_mic_empty_capture),
                    onProgress = { level, dur, rem ->
                        // Post progress without suspending the capture loop on
                        // Dispatchers.Main, as playback already does via mainExecutor.
                        ctx.mainExecutor.execute {
                            if (recordingFlag.get()) {
                                onProgress(level, dur, rem)
                            }
                        }
                    },
                ).recoverCatching { err ->
                    throw MicRecorderLocalizedException(
                        (err as? MicRecorderLocalizedException)?.localizedReason
                            ?: ctx.getString(ViewerResourceBridge.stringResByName("upload_mic_unavailable", "Microphone audio recorder could not be initialized.")),
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                if (!recordingFlag.get()) {
                    Result.success(captureBuffer.toPcm16Array())
                } else {
                    Result.failure(err)
                }
            } finally {
                if (recorder != null) {
                    val _ = activeRecorder.compareAndSet(recorder, null)
                    if (started) {
                        val _ = runCatching { recorder.stop() }
                    }
                    val _ = runCatching { recorder.release() }
                }
            }
        }
    } finally {
        captureBuffer.releaseBackingStorage()
    }
}

private suspend fun runMicPlayback(
    ctx: Context,
    ioDispatcher: CoroutineDispatcher,
    playablePcm: ShortArray,
    playingFlag: AtomicBoolean,
    activePlayer: AtomicReference<MicPlaybackAudioHandle?>,
    audioFactory: MicRecorderAudioFactory,
    playbackRunner: (suspend (ShortArray, () -> Boolean, suspend (Float) -> Unit) -> Result<Unit>)?,
    loopPlayback: Boolean,
    onProgress: (Float) -> Unit,
): Throwable? = withContext(ioDispatcher) {
    var playbackError: Throwable? = null
    val failedMessage = ctx.getString(FeatureWorldToolsR.string.upload_mic_playback_failed)
    if (playbackRunner != null) {
        try {
            do {
                playbackRunner(playablePcm, { playingFlag.get() }) { progress ->
                    ctx.mainExecutor.execute {
                        if (playingFlag.get()) {
                            onProgress(progress)
                        }
                    }
                }.getOrThrow()
            } while (loopPlayback && currentCoroutineContext().isActive && playingFlag.get())
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Exception) {
            if (playingFlag.get()) {
                playbackError = MicRecorderLocalizedException(
                    (err as? MicRecorderLocalizedException)?.localizedReason
                        ?: failedMessage,
                )
            }
        }
    } else {
        var track: MicPlaybackAudioHandle? = null
        var started = false
        try {
            if (!playingFlag.get()) return@withContext null
            val created = audioFactory.createPlayer(WavPcmParser.SL_SAMPLE_RATE_HZ)
            track = created
            if (!created.isInitialized) {
                return@withContext IllegalStateException("AudioTrack failed to initialize")
            }
            activePlayer.set(created)
            var lastReportedProgress = -1f
            val mainExecutor = ctx.mainExecutor
            playMicPcmLoop(
                pcm = playablePcm,
                trackState = AudioTrack.STATE_INITIALIZED,
                isPlaybackActive = { playingFlag.get() },
                startPlay = {
                    created.play()
                    started = true
                },
                writeChunk = { buffer, offset, count -> created.write(buffer, offset, count) },
                playbackFailedMessage = failedMessage,
                loop = loopPlayback,
                onProgress = { progress ->
                    if (progress >= 1f || progress < lastReportedProgress || progress - lastReportedProgress >= 0.05f) {
                        lastReportedProgress = progress
                        mainExecutor.execute {
                            if (playingFlag.get()) {
                                onProgress(progress)
                            }
                        }
                    }
                },
            ).getOrThrow()
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Exception) {
            if (playingFlag.get()) {
                playbackError = err
            }
        } finally {
            if (track != null) {
                val _ = activePlayer.compareAndSet(track, null)
                if (started) {
                    val _ = runCatching { track.stop() }
                }
                val _ = runCatching { track.release() }
            }
        }
    }
    playbackError
}

private suspend fun exportMultiChunkSoundToDisk(
    cacheDir: File,
    pcm: ShortArray,
    editSpec: SoundStudioEditSpec,
    applyDsp: Boolean,
    exportBaseName: String,
    exportIncludeLsl: Boolean,
    exportLoop: Boolean,
    ioDispatcher: CoroutineDispatcher,
): Result<SoundStudioMultiChunkExport> = withContext(ioDispatcher) {
    try {
        val processed = if (applyDsp) {
            SoundStudioDsp.process(pcm, editSpec, WavPcmParser.SL_SAMPLE_RATE_HZ)
        } else {
            pcm
        }
        val coroutineContext = currentCoroutineContext()
        val stagingDir = SoundStudioChunkStager.stagingDir(cacheDir)
        val split = SoundChunkSplicer.splitToWavFilesAndGenerateLsl(
            pcm16Mono = processed,
            baseName = exportBaseName,
            outputDir = stagingDir,
            sampleRateHz = WavPcmParser.SL_SAMPLE_RATE_HZ,
            loopPlayback = exportLoop,
            onBeforeWriteChunk = { coroutineContext.ensureActive() },
        )
        split.chunks.forEach { chunk ->
            SoundStudioChunkStager.registerActivePath(chunk.filePath)
        }
        Result.success(
            SoundStudioMultiChunkExport(
                baseName = exportBaseName,
                chunks = split.chunks,
                includeLslScript = exportIncludeLsl,
                lslScriptSource = if (exportIncludeLsl) split.lslScriptSource else "",
                lslScriptName = split.lslScriptName,
                loopPlayback = exportLoop,
            ),
        )
    } catch (ce: CancellationException) {
        throw ce
    } catch (err: Exception) {
        Result.failure(err)
    }
}

@Composable
private fun MicRecorderConfirmButton(
    pcm: ShortArray,
    isEncodingWav: Boolean,
    selectedSamples: Int,
    isMultiChunk: Boolean,
    includeLslScript: Boolean,
    loopEnabled: Boolean,
    clipBaseName: String,
    chunkCount: Int,
    editSpec: SoundStudioEditSpec,
    applyDsp: Boolean,
    wavEncoder: (ShortArray) -> ByteArray,
    ioDispatcher: CoroutineDispatcher,
    onStopPlayback: () -> Unit,
    onStartEncoding: () -> Unit,
    onFinishEncoding: () -> Unit,
    onEncodeError: (String) -> Unit,
    onRecorded: (wavBytes: ByteArray, suggestedName: String) -> Unit,
    onMultiChunkExport: ((SoundStudioMultiChunkExport) -> Unit)?,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    ThemedButton(
        enabled = !isEncodingWav && selectedSamples > 0,
        onClick = {
            if (isEncodingWav) return@ThemedButton
            onStopPlayback()
            onStartEncoding()
            val exportBaseName = clipBaseName
            val exportIncludeLsl = includeLslScript
            val exportLoop = loopEnabled
            val multiChunkCallback = if (isMultiChunk) onMultiChunkExport else null
            scope.launch {
                if (multiChunkCallback != null) {
                    val splitRes = try {
                        exportMultiChunkSoundToDisk(
                            cacheDir = ctx.cacheDir,
                            pcm = pcm,
                            editSpec = editSpec,
                            applyDsp = applyDsp,
                            exportBaseName = exportBaseName,
                            exportIncludeLsl = exportIncludeLsl,
                            exportLoop = exportLoop,
                            ioDispatcher = ioDispatcher,
                        )
                    } finally {
                        onFinishEncoding()
                    }
                    splitRes.onSuccess { export ->
                        multiChunkCallback(export)
                    }.onFailure {
                        onEncodeError(ctx.getString(FeatureWorldToolsR.string.upload_mic_encode_failed))
                    }
                } else {
                    val encoded = withContext(Dispatchers.Default) {
                        runCatching {
                            val processed = if (applyDsp) {
                                SoundStudioDsp.process(pcm, editSpec, WavPcmParser.SL_SAMPLE_RATE_HZ)
                            } else {
                                pcm
                            }
                            wavEncoder(processed)
                        }
                    }
                    onFinishEncoding()
                    encoded.onSuccess { wavBytes ->
                        onRecorded(wavBytes, "$exportBaseName.wav")
                    }.onFailure {
                        onEncodeError(ctx.getString(FeatureWorldToolsR.string.upload_mic_encode_failed))
                    }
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
            Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
            Text(stringResource(FeatureWorldToolsR.string.upload_mic_encoding))
        } else if (isMultiChunk) {
            Text(
                if (includeLslScript) {
                    pluralStringResource(
                        FeatureWorldToolsR.plurals.upload_mic_studio_queue_chunks_lsl,
                        chunkCount,
                        chunkCount,
                    )
                } else {
                    pluralStringResource(
                        FeatureWorldToolsR.plurals.upload_mic_studio_queue_chunks,
                        chunkCount,
                        chunkCount,
                    )
                },
            )
        } else {
            Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
            Text(stringResource(FeatureWorldToolsR.string.upload_mic_use_clip))
        }
    }
}

@Composable
private fun MicRecorderAuxiliaryDialogs(
    showLslPreview: Boolean,
    chunkPlans: List<SoundChunkPlan>,
    clipBaseName: String,
    loopEnabled: Boolean,
    showDiscardConfirm: Boolean,
    onDismissLslPreview: () -> Unit,
    onConfirmDiscard: () -> Unit,
    onDismissDiscard: () -> Unit,
) {
    val ctx = LocalContext.current
    if (showLslPreview && chunkPlans.size > 1) {
        val previewSource = remember(chunkPlans, clipBaseName, loopEnabled) {
            SoundChunkSplicer.generateLslSequentialPlayerScript(
                soundReferences = chunkPlans.map { it.suggestedName.substringBeforeLast('.') },
                chunkDurationsSec = chunkPlans.map { it.durationSec },
                baseName = clipBaseName,
                loop = loopEnabled,
            )
        }
        SoundStudioLslPreviewDialog(
            scriptSource = previewSource,
            onCopy = {
                val cm = ctx.getSystemService(ClipboardManager::class.java)
                cm?.setPrimaryClip(ClipData.newPlainText(clipBaseName, previewSource))
            },
            onDismiss = onDismissLslPreview,
        )
    }

    if (showDiscardConfirm) {
        ConfirmDiscardChangesDialog(
            title = stringResource(FeatureWorldToolsR.string.upload_mic_discard_title),
            message = stringResource(FeatureWorldToolsR.string.upload_mic_discard_body),
            discardLabel = stringResource(FeatureWorldToolsR.string.upload_mic_discard_confirm),
            keepEditingLabel = stringResource(FeatureWorldToolsR.string.upload_mic_discard_keep),
            discardTestTag = "mic_record_discard_confirm_btn",
            keepEditingTestTag = "mic_record_discard_keep_btn",
            onDiscard = onConfirmDiscard,
            onKeepEditing = onDismissDiscard,
        )
    }
}

@Composable
private fun MicSoundRecorderDialogContent(
    isRecording: Boolean,
    isPlaying: Boolean,
    isEncodingWav: Boolean,
    recordedPcm: ShortArray?,
    elapsedSec: Float,
    remainingSec: Float,
    maxDurationSec: Float,
    liveLevel: Float,
    playbackProgress: Float,
    recorderError: String?,
    waveformPeaks: FloatArray,
    trimStartFraction: Float,
    trimEndFraction: Float,
    fadeInEnabled: Boolean,
    fadeOutEnabled: Boolean,
    normalizeEnabled: Boolean,
    loopEnabled: Boolean,
    chunkPlans: List<SoundChunkPlan>,
    estimatedFeeLinden: Int,
    includeLslScript: Boolean,
    onTrimStartChange: (Float) -> Unit,
    onTrimEndChange: (Float) -> Unit,
    onToggleFadeIn: () -> Unit,
    onToggleFadeOut: () -> Unit,
    onToggleNormalize: () -> Unit,
    onToggleLoop: () -> Unit,
    onToggleIncludeLsl: (Boolean) -> Unit,
    onPreviewLsl: () -> Unit,
    onStartRecording: () -> Unit,
    onStopRecording: () -> Unit,
    onStartPlayback: (ShortArray) -> Unit,
    onStopPlayback: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    var statusAnnouncement by remember { mutableStateOf("") }
    var previousRecording by remember { mutableStateOf(isRecording) }
    var previousPlaying by remember { mutableStateOf(isPlaying) }
    val recordingStartedText = stringResource(FeatureWorldToolsR.string.upload_mic_announce_recording_started)
    val recordingStoppedText = stringResource(FeatureWorldToolsR.string.upload_mic_announce_recording_stopped)
    val playbackStartedText = stringResource(FeatureWorldToolsR.string.upload_mic_announce_playback_started)
    val playbackStoppedText = stringResource(FeatureWorldToolsR.string.upload_mic_announce_playback_stopped)
    LaunchedEffect(isRecording) {
        if (isRecording && !previousRecording) {
            statusAnnouncement = recordingStartedText
        } else if (!isRecording && previousRecording) {
            statusAnnouncement = recordingStoppedText
        }
        previousRecording = isRecording
    }
    LaunchedEffect(isPlaying) {
        if (isPlaying && !previousPlaying) {
            statusAnnouncement = playbackStartedText
        } else if (!isPlaying && previousPlaying) {
            statusAnnouncement = playbackStoppedText
        }
        previousPlaying = isPlaying
    }

    val statusBadgeLabel = stringResource(
        when {
            isRecording -> FeatureWorldToolsR.string.upload_mic_status_recording
            isPlaying -> FeatureWorldToolsR.string.upload_mic_status_playing
            recordedPcm != null -> FeatureWorldToolsR.string.upload_mic_status_recorded
            else -> FeatureWorldToolsR.string.upload_mic_status_ready
        },
    )
    val statusBadgeIcon = when {
        isRecording -> LinkpointIcons.Media.RecordDot
        isPlaying -> LinkpointIcons.Media.Play
        recordedPcm != null -> LinkpointIcons.Status.CheckCircle
        else -> LinkpointIcons.Media.VoiceMic
    }
    val statusBadgeTone = when {
        isRecording -> StatusBadgeTone.ERROR
        isPlaying -> StatusBadgeTone.PRIMARY
        recordedPcm != null -> StatusBadgeTone.POSITIVE
        else -> StatusBadgeTone.NEUTRAL
    }
    val countdownSpoken = stringResource(FeatureWorldToolsR.string.upload_mic_countdown_a11y, remainingSec)
    val twoColumn = LocalAdaptiveDialogSpec.current.twoColumn
    val isUnifiedScroll = LocalCompactChromeUnifiedScroll.current
    val statusScrollState = rememberScrollState()
    val controlsScrollState = rememberScrollState()
    val singleColumnScrollState = rememberScrollState()
    val hasRecordedClip = recordedPcm != null && recordedPcm.isNotEmpty() && !isRecording

    Box(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .size(0.dp)
                .testTag("mic_record_status_announcer")
                .linkpointPoliteStatus(announcement = statusAnnouncement),
        )
        Column(
            modifier = Modifier.fillMaxWidth().testTag("mic_record_dialog"),
            verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
        ) {
            MovableTwoPaneContainer(
                useTwoPane = twoColumn,
                layoutKey = Pair(twoColumn, isUnifiedScroll),
                twoPaneModifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false),
                stackedModifier = if (isUnifiedScroll) {
                    Modifier.fillMaxWidth()
                } else {
                    Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(singleColumnScrollState)
                },
                primaryTwoPaneModifier = {
                    Modifier
                        .weight(1f)
                        .verticalScroll(statusScrollState)
                },
                secondaryTwoPaneModifier = {
                    Modifier
                        .weight(1f)
                        .verticalScroll(controlsScrollState)
                },
                horizontalArrangement = Arrangement.spacedBy(density.sectionSpacing),
                verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
                primaryContent = { paneModifier ->
                    Column(
                        modifier = paneModifier.testTag("mic_record_status_pane"),
                        verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(FeatureWorldToolsR.string.upload_mic_studio_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(density.compactSpacing))
                            ThemedStatusBadge(
                                label = statusBadgeLabel,
                                icon = statusBadgeIcon,
                                tone = statusBadgeTone,
                                modifier = Modifier.testTag("mic_record_status_badge"),
                            )
                        }

                        if (hasRecordedClip) {
                            val totalDurationSec = recordedPcm.size.toFloat() / WavPcmParser.SL_SAMPLE_RATE_HZ.toFloat()
                            SoundStudioWaveformScrubber(
                                waveformPeaks = waveformPeaks,
                                totalDurationSec = totalDurationSec,
                                trimStartFraction = trimStartFraction,
                                trimEndFraction = trimEndFraction,
                                playbackProgress = playbackProgress,
                                isPlaying = isPlaying,
                                chunkPlans = chunkPlans,
                                enabled = !isEncodingWav,
                                onTrimStartChange = onTrimStartChange,
                                onTrimEndChange = onTrimEndChange,
                            )
                        } else {
                            ThemedAdaptiveKeyValueRow(
                                labelWeight = 0.6f,
                                valueWeight = 0.4f,
                                rowVerticalAlignment = Alignment.CenterVertically,
                                label = { labelModifier ->
                                    Text(
                                        text = stringResource(
                                            FeatureWorldToolsR.string.upload_mic_studio_elapsed_max,
                                            elapsedSec,
                                            maxDurationSec,
                                        ),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = if (isRecording) cs.error else cs.onSurface,
                                        modifier = labelModifier.testTag("mic_record_elapsed"),
                                    )
                                },
                                value = { valueModifier ->
                                    Text(
                                        text = stringResource(ViewerResourceBridge.stringResByName("upload_mic_countdown", "-%1\$.1fs"), remainingSec),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = cs.onSurfaceVariant,
                                        modifier = valueModifier
                                            .semantics { contentDescription = countdownSpoken }
                                            .testTag("mic_record_countdown"),
                                    )
                                },
                            )

                            Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2)) {
                                Text(
                                    text = stringResource(FeatureWorldToolsR.string.upload_mic_level_label),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
                                    modifier = Modifier.clearAndSetSemantics {},
                                )
                                ThemedLinearTrack(
                                    progress = liveLevel.coerceIn(0f, 1f),
                                    height = 10.dp,
                                    contentDescription = stringResource(FeatureWorldToolsR.string.upload_mic_level_label),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("mic_record_level_meter"),
                                )
                            }
                        }

                        if (isPlaying) {
                            Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2)) {
                                Text(
                                    text = stringResource(FeatureWorldToolsR.string.upload_mic_playback_progress),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
                                    modifier = Modifier.clearAndSetSemantics {},
                                )
                                ThemedLinearTrack(
                                    progress = playbackProgress.coerceIn(0f, 1f),
                                    height = 8.dp,
                                    contentDescription = stringResource(FeatureWorldToolsR.string.upload_mic_playback_progress),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("mic_record_playback_progress"),
                                )
                            }
                        }
                    }
                },
                secondaryContent = { paneModifier ->
                    Column(
                        modifier = paneModifier.testTag("mic_record_controls_pane"),
                        verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
                    ) {
                        recorderError?.let { err ->
                            ThemedInlineStatusBanner(
                                message = err,
                                modifier = Modifier.testTag("mic_record_error"),
                                tone = StatusBadgeTone.ERROR,
                                textStyle = MaterialTheme.typography.bodySmall,
                                liveRegionMode = LiveRegionMode.Assertive,
                            )
                        }

                        AdaptiveActionButtonGroup(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalSpacing = density.listSpacing,
                        ) { itemModifier ->
                            val recordButtonStateDesc = stringResource(
                                when {
                                    isRecording -> FeatureWorldToolsR.string.upload_mic_status_recording
                                    recordedPcm != null -> FeatureWorldToolsR.string.upload_mic_status_recorded
                                    else -> FeatureWorldToolsR.string.upload_mic_status_ready
                                },
                            )
                            ThemedButton(
                                enabled = isRecording || !isEncodingWav,
                                onClick = {
                                    if (isRecording) onStopRecording() else onStartRecording()
                                },
                                // ui-audio-quiet: microphone record toggle avoids polluting microphone capture
                                playInteractionSound = false,
                                stateDescription = recordButtonStateDesc,
                                modifier = itemModifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag(if (isRecording) "mic_record_stop_btn" else "mic_record_start_btn"),
                            ) {
                                Icon(
                                    when {
                                        isRecording -> LinkpointIcons.Media.Stop
                                        recordedPcm == null -> LinkpointIcons.Media.VoiceMic
                                        else -> LinkpointIcons.Media.VoiceMic
                                    },
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                                Text(
                                    stringResource(
                                        when {
                                            isRecording -> FeatureWorldToolsR.string.upload_mic_stop
                                            recordedPcm == null -> FeatureWorldToolsR.string.upload_mic_start
                                            else -> FeatureWorldToolsR.string.upload_mic_retake
                                        },
                                    ),
                                )
                            }

                            if (hasRecordedClip) {
                                ThemedButton(
                                    enabled = !isEncodingWav,
                                    onClick = {
                                        if (isPlaying) onStopPlayback() else onStartPlayback(recordedPcm)
                                    },
                                    variant = ThemedButtonVariant.OUTLINED,
                                    // ui-audio-quiet: recorded audio playback button avoids masking recorded playback
                                    playInteractionSound = false,
                                    modifier = itemModifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("mic_record_play_btn"),
                                ) {
                                    Icon(
                                        if (isPlaying) LinkpointIcons.Media.Stop else LinkpointIcons.Media.Play,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                                    Text(
                                        stringResource(
                                            if (isPlaying) FeatureWorldToolsR.string.upload_mic_stop_play else FeatureWorldToolsR.string.upload_mic_play,
                                        ),
                                    )
                                }

                                ThemedChip(
                                    onClick = onToggleLoop,
                                    checked = loopEnabled,
                                    enabled = !isEncodingWav,
                                    leadingIcon = {
                                        Icon(LinkpointIcons.Action.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                    },
                                    label = {
                                        Text(stringResource(FeatureWorldToolsR.string.upload_mic_studio_loop))
                                    },
                                    modifier = itemModifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("mic_studio_loop_btn"),
                                )
                            }
                        }

                        if (hasRecordedClip) {
                            SoundStudioDspChipsRow(
                                fadeInEnabled = fadeInEnabled,
                                fadeOutEnabled = fadeOutEnabled,
                                normalizeEnabled = normalizeEnabled,
                                enabled = !isEncodingWav,
                                onToggleFadeIn = onToggleFadeIn,
                                onToggleFadeOut = onToggleFadeOut,
                                onToggleNormalize = onToggleNormalize,
                            )

                            if (chunkPlans.size > 1) {
                                SoundStudioAutoSplitCard(
                                    chunkPlans = chunkPlans,
                                    estimatedFeeLinden = estimatedFeeLinden,
                                    includeLslScript = includeLslScript,
                                    enabled = !isEncodingWav,
                                    onToggleIncludeLsl = onToggleIncludeLsl,
                                    onPreviewLsl = onPreviewLsl,
                                )
                            }
                        }
                    }
                },
            )
        }
    }
}
