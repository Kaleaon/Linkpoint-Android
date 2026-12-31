package app.linkpoint.viewer.world

import app.linkpoint.core.scene.ReplayBufferDecision
import app.linkpoint.core.scene.TimelapseConfig
import app.linkpoint.core.scene.TimelapseRecordingDecision
import app.linkpoint.core.scene.VideoCaptureMode
import app.linkpoint.core.scene.VideoRecordingDecision
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

internal fun WorldRenderer.evaluateVideoRecordingPolicy(availableStorageBytes: Long? = null): VideoRecordingDecision {
    val powerState = displayPowerMonitor.telemetry.value.powerState
    return resolveWorldVideoRecordingPolicy(
        deviceTier = deviceTier,
        graphicsPresetLevel = currentGraphicsPreset().level,
        budget = currentBudget,
        powerState = powerState,
        batterySaverEnabled = batterySaverEnabled || effectiveBatterySaver,
        gpuOverloaded = framePacing.isGpuOverloaded,
        availableStorageBytes = availableStorageBytes,
    )
}

internal fun WorldRenderer.evaluateTimelapseRecordingPolicy(availableStorageBytes: Long? = null): TimelapseRecordingDecision {
    val powerState = displayPowerMonitor.telemetry.value.powerState
    return resolveWorldTimelapseRecordingPolicy(
        deviceTier = deviceTier,
        graphicsPresetLevel = currentGraphicsPreset().level,
        budget = currentBudget,
        powerState = powerState,
        batterySaverEnabled = batterySaverEnabled || effectiveBatterySaver,
        gpuOverloaded = framePacing.isGpuOverloaded,
        availableStorageBytes = availableStorageBytes,
    )
}

internal fun WorldRenderer.startVideoRecordingImpl(
    resolution: VideoResolution,
    metadata: SnapshotMetadata?,
    audioMode: VideoAudioMode,
    captureMode: VideoCaptureMode = VideoCaptureMode.VIDEO,
    timelapseConfig: TimelapseConfig? = null,
    onTimelapseFrameEncoded: ((Int) -> Unit)? = null,
): Boolean {
    if (destroyed) return false
    val availableBytes = ViewportVideoRecorder.defaultAvailableDiskBytes(context, context.cacheDir)
    val tierClampedResolution = VideoResolution.clampForTier(resolution, deviceTier)
    val requestedCap = tierClampedResolution.toPolicyCap()
    val effectiveResolution: VideoResolution
    val effectiveBitrateBps: Int
    val maxDurationMs: Long
    val minFreeStorageBytes: Long
    val lowStorageStopFloorBytes: Long
    val maxTempFileBytesOverride: Long?
    if (timelapseConfig != null) {
        val decision = evaluateTimelapseRecordingPolicy(availableStorageBytes = availableBytes)
        if (!decision.allowed) {
            val blockReason = decision.blockReason
            val stopReason = blockReason?.toVideoStopReason() ?: VideoStopReason.POWER_OR_THERMAL_POLICY
            val message = blockReason?.statusMessage ?: "Time-lapse recording is currently unavailable"
            _videoRecordingState.update {
                it.copy(
                    state = VideoRecordingState.ERROR,
                    lastStopReason = stopReason,
                    lastBlockReason = blockReason,
                    errorMessage = message,
                )
            }
            return false
        }
        val policyCap = decision.resolveResolution(requestedCap)
        effectiveResolution = VideoResolution.clampForPolicyCap(tierClampedResolution, policyCap)
        effectiveBitrateBps = minOf(
            decision.resolveBitrateBps(requestedCap),
            effectiveResolution.bitrateBps,
        )
        maxDurationMs = decision.maxEncodedOutputDurationMs
        minFreeStorageBytes = decision.minFreeStorageBytes
        lowStorageStopFloorBytes = decision.lowStorageStopFloorBytes
        maxTempFileBytesOverride = decision.maxTempFileBytes
    } else {
        val decision = evaluateVideoRecordingPolicy(availableStorageBytes = availableBytes)
        if (!decision.allowed) {
            val blockReason = decision.blockReason
            val stopReason = blockReason?.toVideoStopReason() ?: VideoStopReason.POWER_OR_THERMAL_POLICY
            val message = blockReason?.statusMessage ?: "Video recording is currently unavailable"
            _videoRecordingState.update {
                it.copy(
                    state = VideoRecordingState.ERROR,
                    lastStopReason = stopReason,
                    lastBlockReason = blockReason,
                    errorMessage = message,
                )
            }
            return false
        }
        val policyCap = decision.resolveResolution(requestedCap)
        effectiveResolution = VideoResolution.clampForPolicyCap(tierClampedResolution, policyCap)
        effectiveBitrateBps = minOf(
            decision.resolveBitrateBps(requestedCap),
            effectiveResolution.bitrateBps,
        )
        maxDurationMs = decision.maxDurationMs
        minFreeStorageBytes = decision.minFreeStorageBytes
        lowStorageStopFloorBytes = decision.lowStorageStopFloorBytes
        maxTempFileBytesOverride = null
    }
    val recorder = videoRecorder ?: ViewportVideoRecorder(
        context = context,
        engine = engine,
        deviceTier = deviceTier,
        _state = _videoRecordingState,
        audioTapProvider = audioPcmTapProvider,
    ).also { videoRecorder = it }
    val started = recorder.start(
        resolution = effectiveResolution,
        metadata = metadata,
        bitrateBps = effectiveBitrateBps,
        maxDurationMs = maxDurationMs,
        minFreeStorageBytes = minFreeStorageBytes,
        lowStorageStopFloorBytes = lowStorageStopFloorBytes,
        audioMode = audioMode,
        allowRotationFallback = !arCoreSessionActive,
        captureMode = captureMode,
        timelapseConfig = timelapseConfig,
        maxTempFileBytesOverride = maxTempFileBytesOverride,
        onTimelapseFrameEncoded = onTimelapseFrameEncoded,
    )
    if (started && freezeFrameEnabled) {
        freezeFrameEnabled = false
        forceSync = true
    }
    return started
}

internal fun WorldRenderer.evaluateReplayBufferPolicy(availableStorageBytes: Long? = null): ReplayBufferDecision {
    val powerState = displayPowerMonitor.telemetry.value.powerState
    return resolveWorldReplayBufferPolicy(
        deviceTier = deviceTier,
        graphicsPresetLevel = currentGraphicsPreset().level,
        budget = currentBudget,
        powerState = powerState,
        batterySaverEnabled = batterySaverEnabled || effectiveBatterySaver,
        gpuOverloaded = framePacing.isGpuOverloaded,
        availableStorageBytes = availableStorageBytes,
    )
}

internal fun WorldRenderer.armReplayBufferImpl(
    resolution: VideoResolution,
    windowSeconds: Int,
    audioMode: VideoAudioMode,
): Boolean {
    if (destroyed) return false
    val decision = evaluateReplayBufferPolicy(
        availableStorageBytes = ViewportVideoRecorder.defaultAvailableDiskBytes(context, context.cacheDir),
    )
    if (!decision.allowed) {
        val blockReason = decision.blockReason
        val stopReason = blockReason?.toVideoStopReason() ?: VideoStopReason.POWER_OR_THERMAL_POLICY
        val message = blockReason?.statusMessage ?: "Instant Replay is currently unavailable"
        _videoRecordingState.update {
            it.copy(
                state = VideoRecordingState.ERROR,
                lastStopReason = stopReason,
                lastBlockReason = blockReason,
                errorMessage = message,
            )
        }
        return false
    }
    val tierClampedResolution = VideoResolution.clampForTier(resolution, deviceTier)
    val requestedCap = tierClampedResolution.toPolicyCap()
    val policyCap = decision.resolveResolution(requestedCap)
    val effectiveResolution = VideoResolution.clampForPolicyCap(tierClampedResolution, policyCap)
    val effectiveBitrateBps = minOf(
        decision.resolveBitrateBps(requestedCap),
        effectiveResolution.bitrateBps,
    )
    val recorder = videoRecorder ?: ViewportVideoRecorder(
        context = context,
        engine = engine,
        deviceTier = deviceTier,
        _state = _videoRecordingState,
        audioTapProvider = audioPcmTapProvider,
    ).also { videoRecorder = it }
    return recorder.armReplayBuffer(
        resolution = effectiveResolution,
        bitrateBps = effectiveBitrateBps,
        windowSeconds = decision.clampWindowSeconds(windowSeconds),
        maxBufferBytes = decision.maxBufferBytes,
        lowStorageStopFloorBytes = decision.lowStorageStopFloorBytes,
        audioMode = audioMode,
        allowRotationFallback = !arCoreSessionActive,
    )
}

internal fun WorldRenderer.saveReplayClipImpl(metadata: SnapshotMetadata?): Boolean {
    if (destroyed) return false
    val recorder = videoRecorder ?: return false
    val decision = evaluateReplayBufferPolicy()
    return recorder.saveReplayClip(
        metadata = metadata,
        minFreeStorageBytes = decision.minFreeStorageBytes,
    )
}

internal suspend fun WorldRenderer.extractTrailingReplayMp4Impl(trailingDurationMs: Long): ReplayMicroVideoClip? {
    if (destroyed) return null
    val recorder = videoRecorder ?: return null
    return withContext(Dispatchers.IO) {
        recorder.extractTrailingReplayMp4(trailingDurationMs = trailingDurationMs)
    }
}
