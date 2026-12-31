package app.linkpoint.viewer.world

import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.util.Log
import androidx.core.graphics.createBitmap
import app.linkpoint.core.DeviceTier
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.RenderTarget
import com.google.android.filament.Texture
import com.google.android.filament.View
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.roundToInt

/** Reason why a snapshot capture routed to the `PixelCopy` fallback instead of offscreen Filament rendering. */
enum class OffscreenSnapshotFallbackReason {
    UI_OVERLAY_REQUESTED,
    PASSTHROUGH_ACTIVE,
    RENDERER_UNSUPPORTED,
    INVALID_DIMENSIONS,
    WITHIN_VIEWPORT_DIMENSIONS,
}

/**
 * Pure-Kotlin routing and dimension-clamping plan for high-resolution offscreen Filament snapshots.
 */
data class OffscreenSnapshotCapturePlan(
    val useOffscreen: Boolean,
    val renderWidth: Int,
    val renderHeight: Int,
    val clampedTargetWidth: Int,
    val clampedTargetHeight: Int,
    val requestedWidth: Int,
    val requestedHeight: Int,
    val clampedByDeviceLimit: Boolean,
    val effectiveMaxDimensionPx: Int,
    val fallbackReason: OffscreenSnapshotFallbackReason?,
)

/**
 * Pure-Kotlin policy helpers for high-resolution offscreen Filament snapshot routing,
 * GPU/memory dimension clamping, and bottom-up RGBA8 readback decoding.
 */
object OffscreenHiResSnapshotPolicy {

    /** Safe offscreen render ceiling on low-RAM / constrained devices (<= 4 GiB or `isLowRamDevice`). */
    const val LOW_RAM_OFFSCREEN_MAX_DIMENSION_PX: Int = 2048

    /** Safe offscreen render ceiling on standard / high-RAM devices (> 4 GiB). */
    const val HIGH_RAM_OFFSCREEN_MAX_DIMENSION_PX: Int = SnapshotCapture.MAX_CUSTOM_DIMENSION_STANDARD_PX

    /** Physical RAM threshold (4 GiB) below/at which offscreen snapshots clamp to 2048px. */
    const val LOW_RAM_THRESHOLD_BYTES: Long = 4L * 1024L * 1024L * 1024L

    /** Aspect-ratio difference tolerance below which live offscreen maps can be reused safely. */
    const val ASPECT_MISMATCH_TOLERANCE: Double = 0.005

    /**
     * Pixel-count threshold (1920x1080) above which memory-amplifying post-processing attachments
     * (MSAA, SSAO, SSR, DoF, Bloom) are stripped on the offscreen snapshot [View] while preserving
     * color grading and tone mapping.
     */
    const val STRIP_HEAVY_POST_FX_PIXEL_THRESHOLD: Long = 1920L * 1080L

    /**
     * Returns `true` when memory-amplifying post-processing attachments (MSAA, SSAO, SSR, DoF,
     * Bloom) should be stripped on the offscreen snapshot [View] to prevent GPU/RAM spikes while
     * preserving color grading and tone mapping.
     */
    fun shouldStripHeavyPostProcessingForOffscreenView(
        width: Int,
        height: Int,
        deviceTier: DeviceTier,
        totalPhysicalRamBytes: Long,
        isLowRamDevice: Boolean,
        pixelCountThreshold: Long = STRIP_HEAVY_POST_FX_PIXEL_THRESHOLD,
    ): Boolean {
        val isMemoryConstrained = isLowRamDevice ||
            deviceTier == DeviceTier.CONSTRAINED ||
            (totalPhysicalRamBytes in 1L..LOW_RAM_THRESHOLD_BYTES)
        if (isMemoryConstrained) return true
        if (width <= 0 || height <= 0) return true
        return width.toLong() * height.toLong() > pixelCountThreshold
    }

    /**
     * Resolve the maximum safe offscreen snapshot edge dimension in pixels from the GPU's
     * maximum supported 2D texture dimension (`GL_MAX_TEXTURE_SIZE`) and device RAM/tier limits.
     */
    fun resolveMaxOffscreenDimensionPx(
        gpuMaxTextureSizePx: Int,
        deviceTier: DeviceTier,
        totalPhysicalRamBytes: Long,
        isLowRamDevice: Boolean,
    ): Int {
        val isMemoryConstrained = isLowRamDevice ||
            deviceTier == DeviceTier.CONSTRAINED ||
            (totalPhysicalRamBytes in 1L..LOW_RAM_THRESHOLD_BYTES)
        val memoryCeiling = if (isMemoryConstrained) {
            LOW_RAM_OFFSCREEN_MAX_DIMENSION_PX
        } else {
            HIGH_RAM_OFFSCREEN_MAX_DIMENSION_PX
        }
        val gpuCeiling = if (gpuMaxTextureSizePx > 0) {
            gpuMaxTextureSizePx
        } else {
            HIGH_RAM_OFFSCREEN_MAX_DIMENSION_PX
        }
        return minOf(memoryCeiling, gpuCeiling).coerceAtLeast(SnapshotCapture.MIN_CUSTOM_DIMENSION_PX)
    }

    /**
     * Clamp `[requestedWidth] x [requestedHeight]` so its longest edge does not exceed
     * [maxDimensionPx] while preserving the exact aspect ratio.
     *
     * Returns `(clampedWidth, clampedHeight, wasClamped)`.
     */
    fun clampDimensionsPreservingAspect(
        requestedWidth: Int,
        requestedHeight: Int,
        maxDimensionPx: Int,
    ): Triple<Int, Int, Boolean> {
        if (requestedWidth <= 0 || requestedHeight <= 0) {
            return Triple(0, 0, false)
        }
        val limit = maxDimensionPx.coerceAtLeast(SnapshotCapture.MIN_CUSTOM_DIMENSION_PX)
        val longest = maxOf(requestedWidth, requestedHeight)
        if (longest <= limit) {
            return Triple(requestedWidth, requestedHeight, false)
        }
        val scale = limit.toDouble() / longest.toDouble()
        val clampedW = (requestedWidth * scale).roundToInt().coerceIn(1, limit)
        val clampedH = (requestedHeight * scale).roundToInt().coerceIn(1, limit)
        return Triple(clampedW, clampedH, true)
    }

    /**
     * Decide whether a 2D snapshot should render through a dedicated offscreen Filament
     * `RenderTarget` pass or fall back to live-surface `PixelCopy`.
     */
    fun planCapture(
        liveViewportWidth: Int,
        liveViewportHeight: Int,
        resolution: SnapshotResolution,
        customSize: CustomSnapshotSize? = null,
        framingMode: SnapshotFramingMode = SnapshotFramingMode.CROP,
        showUiInSnapshot: Boolean = false,
        passthroughActive: Boolean = false,
        offscreenCaptureSupported: Boolean = true,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        maxOffscreenDimensionPx: Int = HIGH_RAM_OFFSCREEN_MAX_DIMENSION_PX,
    ): OffscreenSnapshotCapturePlan {
        val safeMax = maxOffscreenDimensionPx.coerceAtLeast(SnapshotCapture.MIN_CUSTOM_DIMENSION_PX)
        if (liveViewportWidth <= 0 || liveViewportHeight <= 0) {
            return OffscreenSnapshotCapturePlan(
                useOffscreen = false,
                renderWidth = 0,
                renderHeight = 0,
                clampedTargetWidth = 0,
                clampedTargetHeight = 0,
                requestedWidth = 0,
                requestedHeight = 0,
                clampedByDeviceLimit = false,
                effectiveMaxDimensionPx = safeMax,
                fallbackReason = OffscreenSnapshotFallbackReason.INVALID_DIMENSIONS,
            )
        }
        val (requestedW, requestedH) = SnapshotImageProcessing.computeTargetDimensions(
            srcWidth = liveViewportWidth,
            srcHeight = liveViewportHeight,
            resolution = resolution,
            deviceTier = deviceTier,
            customSize = customSize,
        )
        fun fallback(reason: OffscreenSnapshotFallbackReason): OffscreenSnapshotCapturePlan = OffscreenSnapshotCapturePlan(
            useOffscreen = false,
            renderWidth = liveViewportWidth,
            renderHeight = liveViewportHeight,
            clampedTargetWidth = requestedW,
            clampedTargetHeight = requestedH,
            requestedWidth = requestedW,
            requestedHeight = requestedH,
            clampedByDeviceLimit = false,
            effectiveMaxDimensionPx = safeMax,
            fallbackReason = reason,
        )
        if (showUiInSnapshot) return fallback(OffscreenSnapshotFallbackReason.UI_OVERLAY_REQUESTED)
        if (passthroughActive) return fallback(OffscreenSnapshotFallbackReason.PASSTHROUGH_ACTIVE)
        if (!offscreenCaptureSupported) return fallback(OffscreenSnapshotFallbackReason.RENDERER_UNSUPPORTED)
        if (requestedW <= liveViewportWidth && requestedH <= liveViewportHeight) {
            return fallback(OffscreenSnapshotFallbackReason.WITHIN_VIEWPORT_DIMENSIONS)
        }

        val (clampedW, clampedH, wasClamped) = clampDimensionsPreservingAspect(
            requestedWidth = requestedW,
            requestedHeight = requestedH,
            maxDimensionPx = safeMax,
        )
        val (renderW, renderH) = when (framingMode) {
            SnapshotFramingMode.CROP -> clampedW to clampedH

            SnapshotFramingMode.FIT -> {
                val fit = SnapshotImageProcessing.computeFitPlacement(
                    srcWidth = liveViewportWidth,
                    srcHeight = liveViewportHeight,
                    targetWidth = clampedW,
                    targetHeight = clampedH,
                )
                fit.width to fit.height
            }
        }
        if (renderW <= liveViewportWidth && renderH <= liveViewportHeight) {
            return fallback(OffscreenSnapshotFallbackReason.WITHIN_VIEWPORT_DIMENSIONS)
        }
        return OffscreenSnapshotCapturePlan(
            useOffscreen = true,
            renderWidth = renderW,
            renderHeight = renderH,
            clampedTargetWidth = clampedW,
            clampedTargetHeight = clampedH,
            requestedWidth = requestedW,
            requestedHeight = requestedH,
            clampedByDeviceLimit = wasClamped,
            effectiveMaxDimensionPx = safeMax,
            fallbackReason = null,
        )
    }

    /**
     * Decide whether an offscreen hi-res snapshot at `[snapshotWidth] x [snapshotHeight]` differs
     * in aspect ratio from the live viewport `[liveViewportWidth] x [liveViewportHeight]` beyond
     * [tolerance] and therefore requires refreshing view-dependent offscreen passes and god-ray
     * screen uniforms.
     *
     * Returns `false` when [arCoreCustomProjectionActive] is `true` (snapshot reuses the ARCore
     * custom projection matrix), when any dimension is non-positive, or when
     * `|snapshotAspect - liveAspect| <= tolerance`.
     */
    fun requiresAspectOffscreenRefresh(
        liveViewportWidth: Int,
        liveViewportHeight: Int,
        snapshotWidth: Int,
        snapshotHeight: Int,
        arCoreCustomProjectionActive: Boolean = false,
        tolerance: Double = ASPECT_MISMATCH_TOLERANCE,
    ): Boolean {
        if (arCoreCustomProjectionActive) return false
        if (liveViewportWidth <= 0 || liveViewportHeight <= 0) return false
        if (snapshotWidth <= 0 || snapshotHeight <= 0) return false
        val liveAspect = liveViewportWidth.toDouble() / liveViewportHeight.toDouble()
        val snapshotAspect = snapshotWidth.toDouble() / snapshotHeight.toDouble()
        val effectiveTolerance = if (tolerance.isFinite() && tolerance >= 0.0) {
            tolerance
        } else {
            ASPECT_MISMATCH_TOLERANCE
        }
        return abs(snapshotAspect - liveAspect) > effectiveTolerance
    }

    /**
     * Pure-Kotlin Filament renderer state check for on-demand offscreen high-resolution capture.
     */
    fun isRenderStateEligible(
        started: Boolean,
        destroyed: Boolean,
        teardownAbandoned: Boolean,
        viewportWidth: Int,
        viewportHeight: Int,
        stereoPreviewEnabled: Boolean,
        cubemapCaptureActive: Boolean,
        externalDisplayOnlyMode: Boolean,
        externalViewportWidth: Int = viewportWidth,
        externalViewportHeight: Int = viewportHeight,
        isSoftwareGlRenderer: Boolean = false,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        batterySaverActive: Boolean = false,
        thermalProtectionActive: Boolean = false,
    ): Boolean {
        if (deviceTier == DeviceTier.CONSTRAINED || batterySaverActive || thermalProtectionActive) {
            return false
        }
        val activeW = if (externalDisplayOnlyMode) externalViewportWidth else viewportWidth
        val activeH = if (externalDisplayOnlyMode) externalViewportHeight else viewportHeight
        if (!started || destroyed || teardownAbandoned || isSoftwareGlRenderer) return false
        if (activeW <= 0 || activeH <= 0) return false
        if (stereoPreviewEnabled || cubemapCaptureActive) return false
        return true
    }

    /**
     * Resolve the Depth of Field focus distance in meters to apply to an offscreen snapshot
     * Filament `Camera`. Returns `null` when DoF is disabled or when [appliedFocusDistanceMeters]
     * is uninitialized (`Float.NaN`), non-finite, or non-positive.
     */
    fun resolveOffscreenFocusDistanceMeters(
        dofEnabled: Boolean,
        appliedFocusDistanceMeters: Float,
    ): Float? {
        if (!dofEnabled) return null
        if (!appliedFocusDistanceMeters.isFinite() || appliedFocusDistanceMeters <= 0f) return null
        return appliedFocusDistanceMeters
    }

    /**
     * Convert tightly packed RGBA8 bytes returned by Filament `Renderer.readPixels` into Android
     * `ARGB_8888` pixel ints. Flips rows vertically when [isBottomUp] is `true` (Filament
     * `readPixels` bottom-left origin convention).
     */
    fun decodeRgba8ToArgbPixels(
        rgbaBytes: ByteArray,
        width: Int,
        height: Int,
        isBottomUp: Boolean = true,
    ): IntArray {
        require(width > 0 && height > 0) { "Dimensions must be positive (${width}x$height)" }
        val expectedBytes = width * height * 4
        require(rgbaBytes.size >= expectedBytes) {
            "RGBA8 buffer too small: ${rgbaBytes.size} < $expectedBytes"
        }
        val argb = IntArray(width * height)
        val rowStride = width * 4
        for (dstY in 0 until height) {
            val srcY = if (isBottomUp) height - 1 - dstY else dstY
            var srcOffset = srcY * rowStride
            var dstOffset = dstY * width
            for (x in 0 until width) {
                val r = rgbaBytes[srcOffset].toInt() and 0xFF
                val g = rgbaBytes[srcOffset + 1].toInt() and 0xFF
                val b = rgbaBytes[srcOffset + 2].toInt() and 0xFF
                val a = rgbaBytes[srcOffset + 3].toInt() and 0xFF
                argb[dstOffset] = (a shl 24) or (r shl 16) or (g shl 8) or b
                srcOffset += 4
                dstOffset++
            }
        }
        return argb
    }

    /**
     * Stream tightly packed RGBA8 bytes from [rgbaBuffer] one scanline at a time into Android
     * `ARGB_8888` pixel ints without allocating full-frame intermediate arrays.
     *
     * Uses reusable `O(width)` scratch buffers (`ByteArray(width * 4)` and `IntArray(width)`)
     * and bulk row reads (`ByteBuffer.get(rowBytes)`), preserves the caller's [rgbaBuffer]
     * position/limit via [ByteBuffer.duplicate], and flips rows vertically when [isBottomUp]
     * is `true` (Filament `readPixels` bottom-left origin convention).
     */
    inline fun decodeRgba8BufferRowsToArgb(
        rgbaBuffer: ByteBuffer,
        width: Int,
        height: Int,
        isBottomUp: Boolean = true,
        onRowArgb: (dstY: Int, rowArgb: IntArray) -> Unit,
    ) {
        validateRgba8Buffer(rgbaBuffer, width, height)
        val view = rgbaBuffer.duplicate()
        val basePosition = view.position()
        val rowStride = width * 4
        val rowBytes = ByteArray(rowStride)
        val rowArgb = IntArray(width)
        for (dstY in 0 until height) {
            val srcY = if (isBottomUp) height - 1 - dstY else dstY
            if (isBottomUp) {
                view.position(basePosition + srcY * rowStride)
            }
            view.get(rowBytes)
            var srcOffset = 0
            for (x in 0 until width) {
                val r = rowBytes[srcOffset].toInt() and 0xFF
                val g = rowBytes[srcOffset + 1].toInt() and 0xFF
                val b = rowBytes[srcOffset + 2].toInt() and 0xFF
                val a = rowBytes[srcOffset + 3].toInt() and 0xFF
                rowArgb[x] = (a shl 24) or (r shl 16) or (g shl 8) or b
                srcOffset += 4
            }
            onRowArgb(dstY, rowArgb)
        }
    }

    /**
     * Build an Android [Bitmap] (`ARGB_8888`, preserving [preferredColorSpace] when supplied)
     * by streaming single scanlines directly from [rgbaBuffer] into [Bitmap.setPixels].
     *
     * Allocates only `O(width)` transient JVM scratch buffers instead of full-frame intermediate
     * arrays, and recycles any partially populated [Bitmap] if decoding fails mid-loop.
     */
    fun decodeRgba8BufferToBitmap(
        rgbaBuffer: ByteBuffer,
        width: Int,
        height: Int,
        preferredColorSpace: ColorSpace? = null,
        isBottomUp: Boolean = true,
    ): Bitmap = decodeRgba8BufferToBitmap(
        rgbaBuffer = rgbaBuffer,
        width = width,
        height = height,
        preferredColorSpace = preferredColorSpace,
        isBottomUp = isBottomUp,
        writeRow = { bitmap, dstY, rowArgb ->
            bitmap.setPixels(rowArgb, 0, width, 0, dstY, width, 1)
        },
    )

    internal inline fun decodeRgba8BufferToBitmap(
        rgbaBuffer: ByteBuffer,
        width: Int,
        height: Int,
        preferredColorSpace: ColorSpace? = null,
        isBottomUp: Boolean = true,
        writeRow: (bitmap: Bitmap, dstY: Int, rowArgb: IntArray) -> Unit,
    ): Bitmap {
        validateRgba8Buffer(rgbaBuffer, width, height)
        val bitmap = if (preferredColorSpace != null) {
            createBitmap(width, height, Bitmap.Config.ARGB_8888, hasAlpha = true, colorSpace = preferredColorSpace)
        } else {
            createBitmap(width, height, Bitmap.Config.ARGB_8888)
        }
        try {
            decodeRgba8BufferRowsToArgb(
                rgbaBuffer = rgbaBuffer,
                width = width,
                height = height,
                isBottomUp = isBottomUp,
            ) { dstY, rowArgb ->
                writeRow(bitmap, dstY, rowArgb)
            }
            return bitmap
        } catch (t: Throwable) {
            if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
            throw t
        }
    }

    /**
     * Build an Android [Bitmap] (`ARGB_8888`, preserving [preferredColorSpace] when supplied)
     * from tightly packed Filament RGBA8 readback bytes using `O(width)` scanline streaming.
     */
    fun decodeRgba8ToBitmap(
        rgbaBytes: ByteArray,
        width: Int,
        height: Int,
        preferredColorSpace: ColorSpace? = null,
        isBottomUp: Boolean = true,
    ): Bitmap = decodeRgba8BufferToBitmap(
        rgbaBuffer = ByteBuffer.wrap(rgbaBytes),
        width = width,
        height = height,
        preferredColorSpace = preferredColorSpace,
        isBottomUp = isBottomUp,
    )

    @PublishedApi
    internal fun validateRgba8Buffer(
        rgbaBuffer: ByteBuffer,
        width: Int,
        height: Int,
    ) {
        require(width > 0 && height > 0) { "Dimensions must be positive (${width}x$height)" }
        val expectedBytesLong = width.toLong() * height.toLong() * 4L
        require(expectedBytesLong <= Int.MAX_VALUE.toLong()) {
            "RGBA8 image too large (${width}x$height)"
        }
        val expectedBytes = expectedBytesLong.toInt()
        require(rgbaBuffer.remaining() >= expectedBytes) {
            "RGBA8 buffer too small: ${rgbaBuffer.remaining()} < $expectedBytes"
        }
    }

    /**
     * Decode tightly packed Filament RGBA8 pixels directly from [rgbaBuffer] into an Android
     * `ARGB_8888` [Bitmap] (preserving [preferredColorSpace] when supplied) without allocating
     * full-frame JVM `ByteArray` or `IntArray` intermediates.
     *
     * Decodes one scanline at a time into a single-row `IntArray(width)` (`width * 4` bytes),
     * flipping rows vertically when [isBottomUp] is `true`, and writes each row into the output
     * [Bitmap] via `Bitmap.setPixels`.
     */
    fun decodeRgba8ToBitmap(
        rgbaBuffer: ByteBuffer,
        width: Int,
        height: Int,
        preferredColorSpace: ColorSpace? = null,
        isBottomUp: Boolean = true,
    ): Bitmap = decodeRgba8BufferToBitmap(
        rgbaBuffer = rgbaBuffer,
        width = width,
        height = height,
        preferredColorSpace = preferredColorSpace,
        isBottomUp = isBottomUp,
    )
}

/**
 * Pure-Kotlin lifecycle coordinator for refreshing view-dependent offscreen passes and god-ray
 * screen uniforms to match a custom-aspect offscreen snapshot, then unconditionally restoring live
 * camera projection, live god-ray uniforms, live offscreen target sizes, and cache invalidation
 * flags in `finally` after [endSnapshotFrame] completes.
 */
internal object OffscreenSnapshotAspectRefreshScope {
    inline fun execute(
        refreshForSnapshotAspect: Boolean,
        applySnapshotCameraProjection: () -> Unit,
        applySnapshotAuroraUniforms: () -> Unit,
        refreshSnapshotOffscreenPasses: () -> Unit,
        renderSnapshotView: () -> Unit,
        endSnapshotFrame: () -> Unit = {},
        restoreLiveCameraProjection: () -> Unit,
        restoreLiveAuroraUniforms: () -> Unit,
        restoreLiveOffscreenTargetsAndInvalidateCaches: () -> Unit,
    ) {
        if (!refreshForSnapshotAspect) {
            renderSnapshotView()
            return
        }
        try {
            try {
                applySnapshotCameraProjection()
                applySnapshotAuroraUniforms()
                refreshSnapshotOffscreenPasses()
                renderSnapshotView()
            } finally {
                endSnapshotFrame()
            }
        } finally {
            restoreLiveCameraProjection()
            restoreLiveAuroraUniforms()
            restoreLiveOffscreenTargetsAndInvalidateCaches()
        }
    }
}

internal class OffscreenSnapshotGpuResources(
    val colorTexture: Texture,
    val depthTexture: Texture,
    val renderTarget: RenderTarget,
    val offscreenView: View,
    val cameraEntity: Int,
) : HdrCaptureResourceHandle {
    private val releaseGuard = HdrCaptureReleaseGuard()

    override val isReleased: Boolean
        get() = releaseGuard.isReleased

    override fun markAbandoned() {
        releaseGuard.markAbandoned()
    }

    fun release(engine: Engine, textureDestroyer: FilamentTextureDestroyer) {
        val _ = releaseGuard.releaseOnce {
            val _ = runCatching {
                offscreenView.colorGrading = null
                offscreenView.scene = null
                offscreenView.camera = null
                offscreenView.renderTarget = null
                engine.destroyView(offscreenView)
            }
            val _ = runCatching { engine.destroyRenderTarget(renderTarget) }
            val _ = runCatching { engine.destroyCameraComponent(cameraEntity) }
            val _ = runCatching { EntityManager.get().destroy(cameraEntity) }
            textureDestroyer.enqueue(colorTexture)
            textureDestroyer.enqueue(depthTexture)
        }
    }
}

internal class PendingHiResSnapshotRequest(
    val width: Int,
    val height: Int,
    val preferredColorSpace: ColorSpace?,
    private val onComplete: (Bitmap?) -> Unit,
) {
    val cancelled = AtomicBoolean(false)
    private val completed = AtomicBoolean(false)

    fun finish(bitmap: Bitmap?) {
        if (completed.compareAndSet(false, true)) {
            onComplete(bitmap)
        } else if (bitmap != null && !bitmap.isRecycled) {
            bitmap.recycle()
        }
    }
}

private const val OFFSCREEN_SNAPSHOT_LOG_TAG = "OffscreenHiResSnapshot"

/**
 * Atomically removes, marks cancelled, and completes any queued [PendingHiResSnapshotRequest]
 * with `null` so aggressive memory trims prevent offscreen render-target allocations on the next
 * frame. Returns `true` if a queued request was cancelled.
 */
internal fun cancelPendingHiResSnapshotRequest(
    pending: AtomicReference<PendingHiResSnapshotRequest?>,
): Boolean {
    val req = pending.getAndSet(null) ?: return false
    req.cancelled.set(true)
    req.finish(null)
    return true
}

/**
 * Executes the completion and cleanup lifecycle for an asynchronous offscreen high-resolution
 * snapshot `readRenderTargetPixels` callback. Always clears the direct readback buffer in
 * `finally` before delivering the result to [finishRequest], schedules native Filament cleanup on
 * the engine thread via [scheduleNativeCleanup], and skips native Filament destruction whenever
 * [teardownAbandoned] is `true`.
 */
internal fun <T : HdrCaptureResourceHandle, B> finishOffscreenSnapshotReadbackCallback(
    cancelled: Boolean,
    destroyed: Boolean,
    teardownAbandoned: () -> Boolean,
    hasBuffer: Boolean,
    decodeBitmap: () -> B?,
    finishRequest: (B?) -> Unit,
    clearBuffer: () -> Unit,
    tracker: HdrCaptureResourceTracker<T>,
    handle: T,
    scheduleNativeCleanup: (() -> Unit) -> Unit,
    releaseNative: (T) -> Unit,
    onOutOfMemory: (OutOfMemoryError) -> Unit = { err ->
        val _ = runCatching {
            Log.e(
                OFFSCREEN_SNAPSHOT_LOG_TAG,
                "Out of memory decoding offscreen high-resolution snapshot; falling back to PixelCopy",
                err,
            )
        }
    },
) {
    var decoded: B? = null
    try {
        if (!cancelled && !destroyed && !teardownAbandoned() && hasBuffer) {
            decoded = decodeBitmap()
        }
    } catch (oom: OutOfMemoryError) {
        onOutOfMemory(oom)
        decoded = null
    } catch (_: Throwable) {
        decoded = null
    } finally {
        clearBuffer()
        if (teardownAbandoned()) {
            tracker.finishHandle(handle, teardownAbandoned = true, releaseNative = releaseNative)
        } else {
            scheduleNativeCleanup {
                tracker.finishHandle(handle, teardownAbandoned(), releaseNative)
            }
        }
    }
    finishRequest(decoded)
}
