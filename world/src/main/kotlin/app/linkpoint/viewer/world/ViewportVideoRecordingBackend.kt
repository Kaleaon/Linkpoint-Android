package app.linkpoint.viewer.world

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import android.view.Surface
import com.google.android.filament.Camera
import com.google.android.filament.Engine
import com.google.android.filament.Renderer
import com.google.android.filament.SwapChain
import com.google.android.filament.SwapChainFlags
import com.google.android.filament.View
import java.io.File
import java.nio.ByteBuffer
import java.time.Instant
import kotlin.math.atan
import kotlin.math.tan

/**
 * Build a column-major 4x4 OpenGL/Filament perspective projection matrix for vertical [fovDegrees]
 * and [aspect] (`width / height`).
 */
internal fun buildPerspectiveProjectionMatrix(
    fovDegrees: Double,
    aspect: Double,
    near: Double,
    far: Double,
): DoubleArray {
    val safeAspect = aspect.takeIf { it.isFinite() && it > 1e-4 } ?: 1.0
    val safeNear = near.takeIf { it.isFinite() && it > 1e-5 } ?: 0.1
    val safeFar = far.takeIf { it.isFinite() && it > safeNear + 1e-4 } ?: (safeNear + 100.0)
    val f = 1.0 / tan(Math.toRadians(fovDegrees.coerceIn(1.0, 179.0)) * 0.5)
    val nf = 1.0 / (safeNear - safeFar)
    return doubleArrayOf(
        f / safeAspect,
        0.0,
        0.0,
        0.0,
        0.0,
        f,
        0.0,
        0.0,
        0.0,
        0.0,
        (safeFar + safeNear) * nf,
        -1.0,
        0.0,
        0.0,
        2.0 * safeFar * safeNear * nf,
        0.0,
    )
}

/**
 * Rotate a column-major 4x4 clip-space projection matrix 90° counter-clockwise (`x' = -y, y' = x`)
 * so a portrait frame rendered into a swapped landscape `(height, width)` buffer displays upright
 * without stretching when players apply `MediaMuxer.setOrientationHint(90)` (90° clockwise).
 */
internal fun rotateProjectionMatrix90Ccw(projection: DoubleArray): DoubleArray {
    val out = DoubleArray(16)
    for (col in 0 until 4) {
        val base = col * 4
        out[base + 0] = -projection[base + 1]
        out[base + 1] = projection[base + 0]
        out[base + 2] = projection[base + 2]
        out[base + 3] = projection[base + 3]
    }
    return out
}

/**
 * Compute the vertical FOV (in degrees) for the video swap-chain camera so recorded frames match
 * the center-crop framing shown by `computeCompositionOverlayCropRect` / `SnapshotCapture.computeCenterCropRect`.
 *
 * - When `videoAspect > displayAspect` (e.g. 16:9 or 1:1 video on a portrait viewport), the overlay
 *   crops top and bottom while keeping the full display width; reducing the vertical FOV to
 *   `2 * atan(tan(fov / 2) * (displayAspect / videoAspect))` preserves the display horizontal FOV
 *   and prevents regions hidden under the top/bottom mask scrim from entering the recording.
 * - When `videoAspect <= displayAspect`, the overlay crops left and right while keeping the full
 *   display height, which already matches `Camera.Fov.VERTICAL` with [displayFovDegrees].
 */
internal fun computeCenterCropVideoVerticalFovDegrees(
    displayFovDegrees: Double,
    displayAspect: Double,
    videoAspect: Double,
): Double {
    if (!displayFovDegrees.isFinite() ||
        !displayAspect.isFinite() ||
        !videoAspect.isFinite() ||
        displayAspect <= 0.0 ||
        videoAspect <= 0.0 ||
        videoAspect <= displayAspect
    ) {
        return displayFovDegrees
    }
    val safeFov = displayFovDegrees.coerceIn(1.0, 179.0)
    val halfFovRad = Math.toRadians(safeFov) * 0.5
    val adjustedFovRad = 2.0 * atan(tan(halfFovRad) * (displayAspect / videoAspect))
    return Math.toDegrees(adjustedFovRad)
}

/**
 * Pure-JVM frame-rendering helper used by [VideoSwapChainHandle.renderFrame] so rotated projection
 * setup and `finally`-block display viewport/camera restoration are directly unit-testable.
 */
internal inline fun renderVideoSwapChainFrame(
    fovDegrees: Float,
    displayWidth: Int,
    displayHeight: Int,
    displayAspect: Double,
    near: Float,
    far: Float,
    encodedWidth: Int,
    encodedHeight: Int,
    orientationHintDegrees: Int,
    customProjectionMatrix: DoubleArray?,
    noinline onPrepareVideoAspect: ((videoAspect: Double) -> Unit)?,
    noinline onRestoreDisplayAspect: (() -> Unit)?,
    setViewport: (width: Int, height: Int) -> Unit,
    setVerticalProjection: (fovDegrees: Double, aspect: Double, near: Double, far: Double) -> Unit,
    setCustomProjection: (matrix: DoubleArray, near: Double, far: Double) -> Unit,
    beginFrame: () -> Boolean,
    render: () -> Unit,
    endFrame: () -> Unit,
    restoreViewportInFinally: Boolean = true,
): Boolean {
    val normalizedOrientation = normalizeOrientationHintDegrees(orientationHintDegrees)
    val isRotated90 = normalizedOrientation == 90
    val displayVideoWidth = if (isRotated90) encodedHeight else encodedWidth
    val displayVideoHeight = if (isRotated90) encodedWidth else encodedHeight
    val videoAspect = displayVideoWidth.toDouble() / displayVideoHeight.coerceAtLeast(1).toDouble()
    val videoFovDegrees = computeCenterCropVideoVerticalFovDegrees(
        displayFovDegrees = fovDegrees.toDouble(),
        displayAspect = displayAspect,
        videoAspect = videoAspect,
    )
    var rendered = false
    var preparedVideoAspect = false
    try {
        setViewport(encodedWidth, encodedHeight)
        if (customProjectionMatrix != null && customProjectionMatrix.size >= 16) {
            val adaptedProj = ArCoreCoordinateBridge.adaptProjectionForAspect(
                arProjection = customProjectionMatrix,
                displayAspect = displayAspect,
                targetAspect = videoAspect,
            )
            val finalProj = if (isRotated90) rotateProjectionMatrix90Ccw(adaptedProj) else adaptedProj
            setCustomProjection(finalProj, near.toDouble(), far.toDouble())
            onPrepareVideoAspect?.let { prepare ->
                prepare(videoAspect)
                preparedVideoAspect = true
            }
        } else if (isRotated90) {
            val uprightProj = buildPerspectiveProjectionMatrix(
                fovDegrees = videoFovDegrees,
                aspect = videoAspect,
                near = near.toDouble(),
                far = far.toDouble(),
            )
            setCustomProjection(rotateProjectionMatrix90Ccw(uprightProj), near.toDouble(), far.toDouble())
        } else {
            setVerticalProjection(
                videoFovDegrees,
                videoAspect,
                near.toDouble(),
                far.toDouble(),
            )
        }
        if (beginFrame()) {
            try {
                render()
                rendered = true
            } finally {
                endFrame()
            }
        }
    } finally {
        if (restoreViewportInFinally) {
            setViewport(displayWidth, displayHeight)
        }
        if (customProjectionMatrix != null && customProjectionMatrix.size >= 16) {
            setCustomProjection(customProjectionMatrix, near.toDouble(), far.toDouble())
        } else {
            setVerticalProjection(
                fovDegrees.toDouble(),
                displayAspect,
                near.toDouble(),
                far.toDouble(),
            )
        }
        if (preparedVideoAspect) {
            onRestoreDisplayAspect?.invoke()
        }
    }
    return rendered
}

interface VideoSwapChainHandle {
    val filamentSwapChain: SwapChain?

    fun renderFrame(
        renderer: Renderer?,
        view: View?,
        camera: Camera?,
        fovDegrees: Float,
        displayWidth: Int,
        displayHeight: Int,
        displayAspect: Double,
        near: Float,
        far: Float,
        frameTimeNanos: Long,
        resolution: VideoResolution,
        customProjectionMatrix: DoubleArray? = null,
        onPrepareVideoAspect: ((videoAspect: Double) -> Unit)? = null,
        onRestoreDisplayAspect: (() -> Unit)? = null,
        onRenderBackgroundPass: ((Renderer, Int, Int) -> Unit)? = null,
    ): Boolean = renderFrameWithOrientation(
        renderer = renderer,
        view = view,
        camera = camera,
        fovDegrees = fovDegrees,
        displayWidth = displayWidth,
        displayHeight = displayHeight,
        displayAspect = displayAspect,
        near = near,
        far = far,
        frameTimeNanos = frameTimeNanos,
        encodedWidth = resolution.width,
        encodedHeight = resolution.height,
        orientationHintDegrees = 0,
        customProjectionMatrix = customProjectionMatrix,
        onPrepareVideoAspect = onPrepareVideoAspect,
        onRestoreDisplayAspect = onRestoreDisplayAspect,
        onRenderBackgroundPass = onRenderBackgroundPass,
    )

    fun renderFrame(
        renderer: Renderer?,
        view: View?,
        camera: Camera?,
        fovDegrees: Float,
        displayWidth: Int,
        displayHeight: Int,
        displayAspect: Double,
        near: Float,
        far: Float,
        frameTimeNanos: Long,
        resolution: VideoResolution,
        encodedWidth: Int,
        encodedHeight: Int,
        orientationHintDegrees: Int,
        customProjectionMatrix: DoubleArray? = null,
        onPrepareVideoAspect: ((videoAspect: Double) -> Unit)? = null,
        onRestoreDisplayAspect: (() -> Unit)? = null,
        onRenderBackgroundPass: ((Renderer, Int, Int) -> Unit)? = null,
    ): Boolean = renderFrameWithOrientation(
        renderer = renderer,
        view = view,
        camera = camera,
        fovDegrees = fovDegrees,
        displayWidth = displayWidth,
        displayHeight = displayHeight,
        displayAspect = displayAspect,
        near = near,
        far = far,
        frameTimeNanos = frameTimeNanos,
        encodedWidth = encodedWidth,
        encodedHeight = encodedHeight,
        orientationHintDegrees = orientationHintDegrees,
        customProjectionMatrix = customProjectionMatrix,
        onPrepareVideoAspect = onPrepareVideoAspect,
        onRestoreDisplayAspect = onRestoreDisplayAspect,
        onRenderBackgroundPass = onRenderBackgroundPass,
    )

    private fun renderFrameWithOrientation(
        renderer: Renderer?,
        view: View?,
        camera: Camera?,
        fovDegrees: Float,
        displayWidth: Int,
        displayHeight: Int,
        displayAspect: Double,
        near: Float,
        far: Float,
        frameTimeNanos: Long,
        encodedWidth: Int,
        encodedHeight: Int,
        orientationHintDegrees: Int,
        customProjectionMatrix: DoubleArray?,
        onPrepareVideoAspect: ((videoAspect: Double) -> Unit)?,
        onRestoreDisplayAspect: (() -> Unit)?,
        onRenderBackgroundPass: ((Renderer, Int, Int) -> Unit)?,
    ): Boolean {
        val sc = filamentSwapChain ?: return false
        val activeRenderer = renderer ?: return false
        val activeView = view ?: return false
        val activeCamera = camera ?: return false
        return renderVideoSwapChainFrame(
            fovDegrees = fovDegrees,
            displayWidth = displayWidth,
            displayHeight = displayHeight,
            displayAspect = displayAspect,
            near = near,
            far = far,
            encodedWidth = encodedWidth,
            encodedHeight = encodedHeight,
            orientationHintDegrees = orientationHintDegrees,
            customProjectionMatrix = customProjectionMatrix,
            onPrepareVideoAspect = onPrepareVideoAspect,
            onRestoreDisplayAspect = onRestoreDisplayAspect,
            setViewport = { width, height -> activeView.setViewportIfChanged(0, 0, width, height) },
            setVerticalProjection = { fov, aspect, n, f ->
                activeCamera.setProjection(fov, aspect, n, f, Camera.Fov.VERTICAL)
            },
            setCustomProjection = { matrix, n, f ->
                activeCamera.setCustomProjection(matrix, n, f)
            },
            beginFrame = { activeRenderer.beginFrame(sc, frameTimeNanos) },
            render = {
                onRenderBackgroundPass?.invoke(activeRenderer, encodedWidth, encodedHeight)
                activeRenderer.render(activeView)
            },
            endFrame = { activeRenderer.endFrame() },
            restoreViewportInFinally = false,
        )
    }

    fun destroy(flushAfter: Boolean): Boolean
}

/**
 * Bounded teardown helper for a video encoder Filament [SwapChain].
 *
 * Probes the Filament backend with [flushAndWait] before invoking [destroySwapChain], and
 * optionally again afterward when [flushAfter] is `true`. Returns `true` only when every required
 * flush and [destroySwapChain] completed without timing out or throwing; callers MUST skip
 * `Surface.release()` when this returns `false` so Filament's backend thread never dereferences a
 * freed `ANativeWindow`.
 */
inline fun destroyVideoSwapChainBounded(
    timeoutNanos: Long,
    flushAfter: Boolean,
    flushAndWait: (Long) -> Boolean,
    destroySwapChain: () -> Unit,
    onTimeout: (stage: String) -> Unit = {},
): Boolean {
    val preFlushed = runCatching { flushAndWait(timeoutNanos) }.getOrDefault(false)
    if (!preFlushed) {
        onTimeout("pre-destroy")
        return false
    }
    val destroyed = runCatching { destroySwapChain() }.isSuccess
    if (!destroyed) {
        return false
    }
    if (flushAfter) {
        val postFlushed = runCatching { flushAndWait(timeoutNanos) }.getOrDefault(false)
        if (!postFlushed) {
            onTimeout("post-destroy")
            return false
        }
    }
    return true
}

data class VideoEncoderSession(
    val codec: VideoCodecHandle,
    val surface: VideoSurfaceHandle,
    val swapChain: VideoSwapChainHandle,
    val muxer: VideoMuxerHandle? = null,
    val tempFile: File? = null,
    val audioCodec: AudioCodecHandle? = null,
    val negotiatedResolution: VideoResolution? = null,
    val encodedWidth: Int = 0,
    val encodedHeight: Int = 0,
    val orientationHintDegrees: Int = 0,
    val bitrateBps: Int = 0,
)

interface VideoRecordingBackend {
    fun buildEncoderCandidates(
        resolution: VideoResolution,
        targetFps: Int,
        bitrateBps: Int = resolution.bitrateBps,
        allowRotationFallback: Boolean = true,
    ): List<VideoEncoderCandidate> = VideoEncoderCapabilityNegotiator.buildFallbackCandidates(
        requestedResolution = resolution,
        requestedBitrateBps = bitrateBps,
        targetFps = targetFps,
        allowRotationFallback = allowRotationFallback,
    )

    fun createSession(
        resolution: VideoResolution,
        targetFps: Int,
        cacheDir: File,
        bitrateBps: Int = resolution.bitrateBps,
    ): VideoEncoderSession

    fun createSession(
        resolution: VideoResolution,
        targetFps: Int,
        cacheDir: File,
        bitrateBps: Int = resolution.bitrateBps,
        includeAudio: Boolean,
    ): VideoEncoderSession = createSession(resolution, targetFps, cacheDir, bitrateBps)

    fun createSession(
        candidate: VideoEncoderCandidate,
        cacheDir: File,
        includeAudio: Boolean,
    ): VideoEncoderSession = createSession(
        resolution = candidate.resolution,
        targetFps = candidate.targetFps,
        cacheDir = cacheDir,
        bitrateBps = candidate.bitrateBps,
        includeAudio = includeAudio,
    )

    /**
     * Create an in-memory replay encoder session without opening a [MediaMuxer] or touching disk.
     */
    fun createReplaySession(
        resolution: VideoResolution,
        targetFps: Int,
        bitrateBps: Int = resolution.bitrateBps,
        includeAudio: Boolean = false,
    ): VideoEncoderSession = throw UnsupportedOperationException("Replay session not supported by backend")

    fun createReplaySession(
        candidate: VideoEncoderCandidate,
        includeAudio: Boolean = false,
    ): VideoEncoderSession = createReplaySession(
        resolution = candidate.resolution,
        targetFps = candidate.targetFps,
        bitrateBps = candidate.bitrateBps,
        includeAudio = includeAudio,
    )

    /**
     * Open a [VideoMuxerHandle] targeting [file] when flushing an Instant Replay snapshot to MP4.
     */
    fun createMuxerForFile(file: File): VideoMuxerHandle = throw UnsupportedOperationException("Muxer creation not supported by backend")
}

internal class AndroidVideoRecordingBackend(
    private val engine: Engine,
    private val iFrameIntervalSeconds: Int,
    private val swapChainFlushTimeoutNs: Long,
    private val capabilityProfilesProvider: () -> List<VideoEncoderCapabilityProfile> =
        VideoEncoderCapabilityNegotiator::queryAvcEncoderProfiles,
) : VideoRecordingBackend {
    override fun buildEncoderCandidates(
        resolution: VideoResolution,
        targetFps: Int,
        bitrateBps: Int,
        allowRotationFallback: Boolean,
    ): List<VideoEncoderCandidate> = VideoEncoderCapabilityNegotiator.buildCandidates(
        requestedResolution = resolution,
        requestedBitrateBps = bitrateBps,
        targetFps = targetFps,
        profiles = capabilityProfilesProvider(),
        allowRotationFallback = allowRotationFallback,
    )

    override fun createSession(
        resolution: VideoResolution,
        targetFps: Int,
        cacheDir: File,
        bitrateBps: Int,
    ): VideoEncoderSession = createSession(
        resolution = resolution,
        targetFps = targetFps,
        cacheDir = cacheDir,
        bitrateBps = bitrateBps,
        includeAudio = false,
    )

    override fun createSession(
        resolution: VideoResolution,
        targetFps: Int,
        cacheDir: File,
        bitrateBps: Int,
        includeAudio: Boolean,
    ): VideoEncoderSession = createEncoderSession(
        resolution = resolution,
        targetFps = targetFps,
        bitrateBps = bitrateBps,
        includeAudio = includeAudio,
        cacheDir = cacheDir,
    )

    override fun createSession(
        candidate: VideoEncoderCandidate,
        cacheDir: File,
        includeAudio: Boolean,
    ): VideoEncoderSession = createEncoderSessionForCandidate(
        candidate = candidate,
        includeAudio = includeAudio,
        cacheDir = cacheDir,
    )

    override fun createReplaySession(
        resolution: VideoResolution,
        targetFps: Int,
        bitrateBps: Int,
        includeAudio: Boolean,
    ): VideoEncoderSession = createEncoderSession(
        resolution = resolution,
        targetFps = targetFps,
        bitrateBps = bitrateBps,
        includeAudio = includeAudio,
        cacheDir = null,
    )

    override fun createReplaySession(
        candidate: VideoEncoderCandidate,
        includeAudio: Boolean,
    ): VideoEncoderSession = createEncoderSessionForCandidate(
        candidate = candidate,
        includeAudio = includeAudio,
        cacheDir = null,
    )

    override fun createMuxerForFile(file: File): VideoMuxerHandle = wrapMuxer(
        MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4),
    )

    private fun createEncoderSession(
        resolution: VideoResolution,
        targetFps: Int,
        bitrateBps: Int,
        includeAudio: Boolean,
        cacheDir: File?,
    ): VideoEncoderSession {
        val candidates = buildEncoderCandidates(
            resolution = resolution,
            targetFps = targetFps,
            bitrateBps = bitrateBps,
            allowRotationFallback = true,
        )
        var lastError: Exception? = null
        for ((index, candidate) in candidates.withIndex()) {
            try {
                return createEncoderSessionForCandidate(
                    candidate = candidate,
                    includeAudio = includeAudio,
                    cacheDir = cacheDir,
                )
            } catch (e: MediaCodec.CodecException) {
                lastError = e
                val _ = Log.w(
                    TAG,
                    "AVC encoder candidate ${index + 1}/${candidates.size} (${candidate.encodedWidth}x${candidate.encodedHeight} rot=${candidate.orientationHintDegrees} codec=${candidate.codecName ?: "default"}) failed with CodecException; trying next fallback: ${e.message}",
                )
            } catch (e: IllegalArgumentException) {
                lastError = e
                val _ = Log.w(
                    TAG,
                    "AVC encoder candidate ${index + 1}/${candidates.size} (${candidate.encodedWidth}x${candidate.encodedHeight} rot=${candidate.orientationHintDegrees} codec=${candidate.codecName ?: "default"}) rejected with IllegalArgumentException; trying next fallback: ${e.message}",
                )
            }
        }
        throw lastError ?: IllegalStateException("No supported AVC encoder candidate for ${resolution.key}")
    }

    private fun createEncoderSessionForCandidate(
        candidate: VideoEncoderCandidate,
        includeAudio: Boolean,
        cacheDir: File?,
    ): VideoEncoderSession {
        var codec: MediaCodec? = null
        var audioCodec: MediaCodec? = null
        var inputSurface: Surface? = null
        var swapChain: SwapChain? = null
        var muxer: MediaMuxer? = null
        var tempFile: File? = null
        try {
            val orientationHint = normalizeOrientationHintDegrees(candidate.orientationHintDegrees)
            val format = MediaFormat.createVideoFormat(
                MediaFormat.MIMETYPE_VIDEO_AVC,
                candidate.encodedWidth,
                candidate.encodedHeight,
            ).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, candidate.bitrateBps)
                setInteger(MediaFormat.KEY_FRAME_RATE, candidate.targetFps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, iFrameIntervalSeconds)
            }
            codec = if (candidate.codecName != null) {
                MediaCodec.createByCodecName(candidate.codecName)
            } else {
                MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            }
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            inputSurface = codec.createInputSurface()
            codec.start()

            if (includeAudio) {
                audioCodec = tryCreateAacAudioEncoder()
            }

            if (cacheDir != null) {
                tempFile = File.createTempFile(
                    ViewportVideoRecorder.TEMP_CLIP_PREFIX,
                    ViewportVideoRecorder.TEMP_CLIP_SUFFIX,
                    cacheDir,
                )
                ViewportVideoRecorder.registerActiveTempFile(tempFile)
                muxer = MediaMuxer(tempFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).apply {
                    setOrientationHint(orientationHint)
                }
            }
            swapChain = engine.createSwapChain(inputSurface, SwapChainFlags.CONFIG_DEFAULT)

            val createdCodec = codec
            val createdAudioCodec = audioCodec
            val createdSurface = inputSurface
            val createdSwapChain = swapChain
            val createdMuxer = muxer
            val createdTempFile = tempFile
            return VideoEncoderSession(
                codec = object : VideoCodecHandle {
                    override fun dequeueOutputBuffer(
                        bufferInfo: MediaCodec.BufferInfo,
                        timeoutUs: Long,
                    ): Int = createdCodec.dequeueOutputBuffer(bufferInfo, timeoutUs)

                    override val outputFormat: MediaFormat
                        get() = createdCodec.outputFormat

                    override fun getOutputBuffer(index: Int): ByteBuffer? = createdCodec.getOutputBuffer(index)

                    override fun releaseOutputBuffer(
                        index: Int,
                        render: Boolean,
                    ) {
                        createdCodec.releaseOutputBuffer(index, render)
                    }

                    override fun signalEndOfInputStream() {
                        createdCodec.signalEndOfInputStream()
                    }

                    override fun stop() {
                        createdCodec.stop()
                    }

                    override fun release() {
                        createdCodec.release()
                    }
                },
                surface = object : VideoSurfaceHandle {
                    override fun release() {
                        createdSurface.release()
                    }
                },
                swapChain = object : VideoSwapChainHandle {
                    override val filamentSwapChain: SwapChain = createdSwapChain

                    override fun destroy(flushAfter: Boolean): Boolean = destroyVideoSwapChainBounded(
                        timeoutNanos = swapChainFlushTimeoutNs,
                        flushAfter = flushAfter,
                        flushAndWait = { ns -> engine.flushAndWait(ns) },
                        destroySwapChain = { engine.destroySwapChain(createdSwapChain) },
                        onTimeout = { stage ->
                            val _ = Log.w(
                                TAG,
                                "Filament engine.flushAndWait($swapChainFlushTimeoutNs ns) timed out during video SwapChain destroy ($stage); abandoning SwapChain and retaining input Surface",
                            )
                        },
                    )
                },
                muxer = createdMuxer?.let(::wrapMuxer),
                tempFile = createdTempFile,
                audioCodec = createdAudioCodec?.let { ac ->
                    object : AudioCodecHandle {
                        override fun dequeueInputBuffer(timeoutUs: Long): Int = ac.dequeueInputBuffer(timeoutUs)

                        override fun getInputBuffer(index: Int): ByteBuffer? = ac.getInputBuffer(index)

                        override fun queueInputBuffer(
                            index: Int,
                            offset: Int,
                            size: Int,
                            presentationTimeUs: Long,
                            flags: Int,
                        ) {
                            ac.queueInputBuffer(index, offset, size, presentationTimeUs, flags)
                        }

                        override fun dequeueOutputBuffer(
                            bufferInfo: MediaCodec.BufferInfo,
                            timeoutUs: Long,
                        ): Int = ac.dequeueOutputBuffer(bufferInfo, timeoutUs)

                        override val outputFormat: MediaFormat
                            get() = ac.outputFormat

                        override fun getOutputBuffer(index: Int): ByteBuffer? = ac.getOutputBuffer(index)

                        override fun releaseOutputBuffer(
                            index: Int,
                            render: Boolean,
                        ) {
                            ac.releaseOutputBuffer(index, render)
                        }

                        override fun stop() {
                            ac.stop()
                        }

                        override fun release() {
                            ac.release()
                        }
                    }
                },
                negotiatedResolution = candidate.resolution,
                encodedWidth = candidate.encodedWidth,
                encodedHeight = candidate.encodedHeight,
                orientationHintDegrees = orientationHint,
                bitrateBps = candidate.bitrateBps,
            )
        } catch (e: Exception) {
            val createdSwapChain = swapChain
            val canReleaseSurface = if (createdSwapChain != null) {
                destroyVideoSwapChainBounded(
                    timeoutNanos = swapChainFlushTimeoutNs,
                    flushAfter = true,
                    flushAndWait = { ns -> engine.flushAndWait(ns) },
                    destroySwapChain = { engine.destroySwapChain(createdSwapChain) },
                    onTimeout = { stage ->
                        val _ = Log.w(
                            TAG,
                            "Filament engine.flushAndWait($swapChainFlushTimeoutNs ns) timed out during video setup cleanup ($stage); abandoning SwapChain and retaining input Surface",
                        )
                    },
                )
            } else {
                true
            }
            codec?.let { c ->
                val _ = runCatching { c.stop() }
                val _ = runCatching { c.release() }
            }
            audioCodec?.let { ac ->
                val _ = runCatching { ac.stop() }
                val _ = runCatching { ac.release() }
            }
            if (canReleaseSurface) {
                inputSurface?.let { s -> val _ = runCatching { s.release() } }
            }
            muxer?.let { m -> val _ = runCatching { m.release() } }
            tempFile?.let { f ->
                ViewportVideoRecorder.unregisterActiveTempFile(f)
                val _ = runCatching { f.delete() }
            }
            throw e
        }
    }

    private fun wrapMuxer(muxer: MediaMuxer): VideoMuxerHandle = object : VideoMuxerHandle {
        override fun setOrientationHint(degrees: Int) {
            muxer.setOrientationHint(normalizeOrientationHintDegrees(degrees))
        }

        override fun addTrack(format: MediaFormat): Int = muxer.addTrack(format)

        override fun start() {
            muxer.start()
        }

        override fun writeSampleData(
            trackIndex: Int,
            byteBuf: ByteBuffer,
            bufferInfo: MediaCodec.BufferInfo,
        ) {
            muxer.writeSampleData(trackIndex, byteBuf, bufferInfo)
        }

        override fun stop() {
            muxer.stop()
        }

        override fun release() {
            muxer.release()
        }
    }

    private fun tryCreateAacAudioEncoder(): MediaCodec? {
        var ac: MediaCodec? = null
        return try {
            val audioFormat = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC,
                ViewportVideoRecorder.AUDIO_SAMPLE_RATE_HZ,
                ViewportVideoRecorder.AUDIO_CHANNEL_COUNT,
            ).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, ViewportVideoRecorder.AUDIO_BITRATE_BPS)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, ViewportVideoRecorder.AUDIO_MAX_INPUT_BYTES)
            }
            ac = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            ac.configure(audioFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            ac.start()
            ac
        } catch (e: Exception) {
            val _ = Log.w(
                TAG,
                "AAC audio encoder init failed; falling back to video-only recording: ${e.message}",
                e,
            )
            ac?.let { failed ->
                val _ = runCatching { failed.stop() }
                val _ = runCatching { failed.release() }
            }
            null
        }
    }

    companion object {
        private const val TAG = "ViewportVideoRecorder"
    }
}
