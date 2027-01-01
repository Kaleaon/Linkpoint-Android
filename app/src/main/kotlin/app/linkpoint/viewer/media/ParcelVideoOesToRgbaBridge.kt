package app.linkpoint.viewer.media

import android.graphics.PixelFormat
import android.graphics.SurfaceTexture
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.viewer.world.EglBlitResult
import app.linkpoint.viewer.world.EglOesOffscreenBlitter
import kotlinx.coroutines.CancellationException
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Result of attempting to blit and read back the latest video frame from [ParcelVideoOesToRgbaBridge]. */
internal sealed interface ParcelVideoFrameCaptureResult {
    /** No new decoded video frame has been signaled since the previous capture. */
    data object NoNewFrame : ParcelVideoFrameCaptureResult

    /** A newly blitted packed RGBA8 frame ready for renderer texture upload. */
    data class Frame(val frame: ObjectMediaPlayback.MediaFrame) : ParcelVideoFrameCaptureResult

    /** An EGL, GLES, `SurfaceTexture`, or `ImageReader` capture failure with structured diagnostics. */
    data class Error(
        val code: String,
        val detail: String,
        val cause: Throwable? = null,
    ) : ParcelVideoFrameCaptureResult
}

/**
 * Offscreen video surface bridge that converts decoded `GL_TEXTURE_EXTERNAL_OES` frames into
 * packed RGBA8 [ObjectMediaPlayback.MediaFrame] buffers for both Filament and GLES renderers.
 */
internal interface ParcelVideoOesToRgbaBridge {
    /**
     * Initializes the offscreen EGL 1.4 context, `GL_TEXTURE_EXTERNAL_OES` texture,
     * [SurfaceTexture], producer [Surface], and `RGBA_8888` [ImageReader] window surface for
     * [width] x [height] (clamped to `[2, ObjectMediaPlayback.MAX_TEXTURE_SIZE]`).
     *
     * @return the [SurfaceTexture]-backed producer [Surface] to pass to `ExoPlayer.setVideoSurface`.
     * @throws IllegalStateException if EGL, GLES, or surface initialization fails.
     */
    fun initialize(width: Int, height: Int): Surface

    /**
     * Resizes the offscreen [ImageReader] and EGL window surface on the EGL thread, clamping
     * dimensions to `[2, ObjectMediaPlayback.MAX_TEXTURE_SIZE]`. Preserves the existing
     * `SurfaceTexture` and producer [Surface] bound to `ExoPlayer`.
     */
    fun resize(width: Int, height: Int): Boolean

    /**
     * If a new frame has arrived via [SurfaceTexture.OnFrameAvailableListener], updates the OES
     * texture, blits it with `SurfaceTexture.getTransformMatrix` into the `RGBA_8888`
     * [ImageReader] window surface, and reads back a packed RGBA8 [ObjectMediaPlayback.MediaFrame].
     */
    fun captureLatestFrame(): ParcelVideoFrameCaptureResult

    /**
     * Clears idle pooled RGBA8 buffers and scratch arrays (e.g. on MODERATE/NORMAL memory trim).
     */
    fun clearIdleBuffers() = Unit

    /**
     * Deterministically releases the producer [Surface], [SurfaceTexture], EGL window surface,
     * GLES shader program, OES texture, [ImageReader], EGL context, and dedicated EGL thread.
     * Idempotent.
     */
    fun release()
}

internal fun clampParcelVideoDimension(dimension: Int): Int = dimension.coerceIn(2, ObjectMediaPlayback.MAX_TEXTURE_SIZE)

/**
 * Packs an `RGBA_8888` [ByteBuffer] plane (with arbitrary [rowStride] and [pixelStride]) into a
 * tightly packed RGBA8 [ObjectMediaPlayback.MediaFrame], reusing [reusableRgba] and
 * [reusableRowScratch] when sizes match.
 *
 * Returns `null` if dimensions, strides, or buffer limits are invalid.
 */
internal fun packRgbaImagePlane(
    buffer: ByteBuffer,
    width: Int,
    height: Int,
    rowStride: Int,
    pixelStride: Int,
    reusableRgba: ByteArray?,
    reusableRowScratch: ByteArray?,
    onReuseBuffers: (rgba: ByteArray, rowScratch: ByteArray?) -> Unit,
): ObjectMediaPlayback.MediaFrame? {
    if (width <= 0 || height <= 0 || pixelStride < 4 || rowStride < width * 4) return null
    val neededBytes = width * height * 4
    val rgba = reusableRgba?.takeIf { it.size == neededBytes } ?: ByteArray(neededBytes)
    val rowBytes = width * 4
    var rowScratch = reusableRowScratch
    if (pixelStride == 4 && rowStride == rowBytes) {
        if (buffer.limit() < neededBytes) return null
        val _ = buffer.position(0)
        val _ = buffer.get(rgba, 0, neededBytes)
    } else {
        val scratch = rowScratch?.takeIf { it.size >= rowStride } ?: ByteArray(rowStride).also {
            rowScratch = it
        }
        for (row in 0 until height) {
            val rowStart = row * rowStride
            if (rowStart >= buffer.limit()) break
            val toRead = minOf(rowStride, buffer.limit() - rowStart)
            val _ = buffer.position(rowStart)
            val _ = buffer.get(scratch, 0, toRead)
            val dstOffset = row * rowBytes
            if (pixelStride == 4) {
                System.arraycopy(scratch, 0, rgba, dstOffset, minOf(rowBytes, toRead))
            } else {
                for (col in 0 until width) {
                    val srcIdx = col * pixelStride
                    val dstIdx = dstOffset + col * 4
                    if (srcIdx + 3 < toRead) {
                        rgba[dstIdx] = scratch[srcIdx]
                        rgba[dstIdx + 1] = scratch[srcIdx + 1]
                        rgba[dstIdx + 2] = scratch[srcIdx + 2]
                        rgba[dstIdx + 3] = scratch[srcIdx + 3]
                    }
                }
            }
        }
    }
    onReuseBuffers(rgba, rowScratch)
    return ObjectMediaPlayback.MediaFrame(
        textureWidth = width,
        textureHeight = height,
        dirtyX = 0,
        dirtyY = 0,
        dirtyWidth = width,
        dirtyHeight = height,
        rgba = rgba.copyOf(),
    )
}

/**
 * Dedicated offscreen EGL 1.4 `SurfaceTexture` (`GL_TEXTURE_EXTERNAL_OES`) -> GLES shader blit ->
 * `ImageReader(PixelFormat.RGBA_8888)` bridge for [Media3ParcelVideoPlayerBackend].
 *
 * Keeps all EGL, GLES, `SurfaceTexture.updateTexImage()`, and `ImageReader` operations on a
 * dedicated [HandlerThread] (`"LinkpointParcelVideoEgl"`) so Media3 `ExoPlayer` stays on its
 * owning looper and the app's main UI and 3D render GL contexts are never disturbed.
 */
internal class EglParcelVideoOesToRgbaBridge(
    private val initWaitTimeoutMs: Long = DEFAULT_INIT_WAIT_TIMEOUT_MS,
    private val resizeWaitTimeoutMs: Long = DEFAULT_RESIZE_WAIT_TIMEOUT_MS,
    private val captureWaitTimeoutMs: Long = DEFAULT_CAPTURE_WAIT_TIMEOUT_MS,
) : ParcelVideoOesToRgbaBridge {
    private val released = AtomicBoolean(false)
    private val initialized = AtomicBoolean(false)
    private val frameAvailable = AtomicBoolean(false)

    private var workerThread: HandlerThread? = null

    @Volatile
    private var workerHandler: Handler? = null

    // EGL / GLES / SurfaceTexture / ImageReader state — accessed exclusively on workerThread.
    private val blitter = EglOesOffscreenBlitter(useTexMatrix = true)
    private var imageReader: ImageReader? = null
    private var outputWidth: Int = 0
    private var outputHeight: Int = 0
    private var surfaceTexture: SurfaceTexture? = null
    private var producerSurface: Surface? = null
    private val texMatrix = FloatArray(16)
    private val unpacker = ParcelVideoRgbaUnpacker()

    override fun initialize(width: Int, height: Int): Surface {
        check(!released.get()) { "Parcel video EGL bridge has already been released" }
        val safeW = clampParcelVideoDimension(width)
        val safeH = clampParcelVideoDimension(height)

        val thread = HandlerThread(WORKER_THREAD_NAME).apply { start() }
        val looper = thread.looper
        if (looper == null) {
            val _ = runCatching { thread.quitSafely() }
            error("Failed to start $WORKER_THREAD_NAME looper")
        }
        val handler = Handler(looper)
        workerThread = thread
        workerHandler = handler

        val initSurface = AtomicReference<Surface?>(null)
        val initError = AtomicReference<String?>(null)
        val latch = CountDownLatch(1)
        val posted = handler.post {
            try {
                val created = initializeOnEglThread(safeW, safeH, handler)
                if (created != null) {
                    initSurface.set(created)
                    initialized.set(true)
                } else {
                    initError.set("Failed to initialize offscreen EGL OES-to-RGBA bridge (${safeW}x$safeH)")
                    destroyOnEglThread()
                }
            } catch (err: Throwable) {
                if (err is CancellationException) throw err
                val _ = runCatching { Log.w(TAG, "Offscreen parcel video EGL init failed", err) }
                initError.set(err.message ?: err.javaClass.simpleName)
                destroyOnEglThread()
            } finally {
                latch.countDown()
            }
        }
        if (!posted) {
            release()
            error("Failed to schedule offscreen parcel video EGL initialization")
        }
        val completed = try {
            latch.await(initWaitTimeoutMs, TimeUnit.MILLISECONDS)
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        if (!completed) {
            release()
            error("Timed out waiting ${initWaitTimeoutMs}ms for offscreen parcel video EGL initialization")
        }
        val surface = initSurface.get()
        if (surface == null) {
            val reason = initError.get() ?: "Unknown offscreen EGL initialization failure"
            release()
            error(reason)
        }
        return surface
    }

    override fun resize(width: Int, height: Int): Boolean {
        if (released.get() || !initialized.get()) return false
        val handler = workerHandler ?: return false
        val safeW = clampParcelVideoDimension(width)
        val safeH = clampParcelVideoDimension(height)

        val success = AtomicBoolean(false)
        val latch = CountDownLatch(1)
        val posted = handler.post {
            try {
                success.set(resizeOnEglThread(safeW, safeH))
            } catch (err: Throwable) {
                if (err is CancellationException) throw err
                val _ = runCatching {
                    Log.w(TAG, "Offscreen parcel video EGL resize to ${safeW}x$safeH failed", err)
                }
                success.set(false)
            } finally {
                latch.countDown()
            }
        }
        if (!posted) return false
        val completed = try {
            latch.await(resizeWaitTimeoutMs, TimeUnit.MILLISECONDS)
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        if (!completed) {
            val _ = runCatching {
                Log.w(TAG, "Timed out waiting ${resizeWaitTimeoutMs}ms for offscreen parcel video EGL resize")
            }
            return false
        }
        return success.get()
    }

    override fun captureLatestFrame(): ParcelVideoFrameCaptureResult {
        if (released.get() || !initialized.get()) {
            return ParcelVideoFrameCaptureResult.NoNewFrame
        }
        if (!frameAvailable.get()) {
            return ParcelVideoFrameCaptureResult.NoNewFrame
        }
        val handler = workerHandler ?: return ParcelVideoFrameCaptureResult.Error(
            code = "EGL_WORKER_UNAVAILABLE",
            detail = "Offscreen parcel video EGL worker handler is unavailable",
        )

        val resultRef = AtomicReference<ParcelVideoFrameCaptureResult>(ParcelVideoFrameCaptureResult.NoNewFrame)
        val latch = CountDownLatch(1)
        val posted = handler.post {
            try {
                resultRef.set(captureOnEglThread())
            } catch (err: Throwable) {
                if (err is CancellationException) throw err
                val _ = runCatching { Log.w(TAG, "Offscreen parcel video EGL capture threw", err) }
                resultRef.set(
                    ParcelVideoFrameCaptureResult.Error(
                        code = "EGL_CAPTURE_EXCEPTION",
                        detail = err.message ?: err.javaClass.simpleName,
                        cause = err,
                    ),
                )
            } finally {
                latch.countDown()
            }
        }
        if (!posted) {
            return ParcelVideoFrameCaptureResult.Error(
                code = "EGL_CAPTURE_POST_FAILED",
                detail = "Failed to post frame capture onto parcel video EGL worker",
            )
        }
        val completed = try {
            latch.await(captureWaitTimeoutMs, TimeUnit.MILLISECONDS)
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            return ParcelVideoFrameCaptureResult.Error(
                code = "EGL_CAPTURE_INTERRUPTED",
                detail = "Interrupted while waiting for offscreen parcel video EGL capture",
                cause = interrupted,
            )
        }
        if (!completed) {
            return ParcelVideoFrameCaptureResult.Error(
                code = "EGL_CAPTURE_TIMEOUT",
                detail = "Timed out after ${captureWaitTimeoutMs}ms waiting for offscreen parcel video EGL capture",
            )
        }
        return resultRef.get()
    }

    override fun clearIdleBuffers() {
        unpacker.clearIdleBuffers()
    }

    override fun release() {
        if (!released.compareAndSet(false, true)) return
        initialized.set(false)
        frameAvailable.set(false)

        val handler = workerHandler
        val thread = workerThread
        workerHandler = null
        workerThread = null

        if (handler != null) {
            val latch = CountDownLatch(1)
            val posted = handler.post {
                try {
                    destroyOnEglThread()
                } finally {
                    latch.countDown()
                }
            }
            if (posted) {
                val _ = runCatching { latch.await(TEARDOWN_WAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS) }
            }
        }
        if (thread != null) {
            val _ = runCatching { thread.quitSafely() }
            if (Thread.currentThread() !== thread) {
                val _ = runCatching { thread.join(TEARDOWN_JOIN_TIMEOUT_MS) }
            }
        }
    }

    private fun initializeOnEglThread(width: Int, height: Int, handler: Handler): Surface? {
        if (!blitter.createContext()) return null
        if (!blitter.allocateOesTexture()) return null
        if (!blitter.compileBlitProgram()) return null

        val st = SurfaceTexture(blitter.oesTextureId)
        st.setDefaultBufferSize(width, height)
        st.setOnFrameAvailableListener({ frameAvailable.set(true) }, handler)
        val surface = Surface(st)
        surfaceTexture = st
        producerSurface = surface

        if (!recreateImageReaderWindowOnEglThread(width, height)) {
            return null
        }
        return surface
    }

    private fun resizeOnEglThread(width: Int, height: Int): Boolean {
        if (width == outputWidth && height == outputHeight && imageReader != null && blitter.hasWindowSurface) {
            return true
        }
        surfaceTexture?.setDefaultBufferSize(width, height)
        return recreateImageReaderWindowOnEglThread(width, height)
    }

    private fun recreateImageReaderWindowOnEglThread(width: Int, height: Int): Boolean {
        destroyImageReaderWindowOnEglThread()
        val reader = ImageReader.newInstance(
            width,
            height,
            PixelFormat.RGBA_8888,
            IMAGE_READER_MAX_IMAGES,
        )
        if (!blitter.attachWindowSurface(reader.surface)) {
            val _ = runCatching { reader.close() }
            return false
        }
        imageReader = reader
        outputWidth = width
        outputHeight = height
        unpacker.clearIdleBuffers()
        return true
    }

    private fun captureOnEglThread(): ParcelVideoFrameCaptureResult {
        if (!frameAvailable.compareAndSet(true, false)) {
            return ParcelVideoFrameCaptureResult.NoNewFrame
        }
        val st = surfaceTexture ?: return ParcelVideoFrameCaptureResult.Error(
            code = "SURFACE_TEXTURE_MISSING",
            detail = "SurfaceTexture is unavailable during parcel video capture",
        )
        val reader = imageReader ?: return ParcelVideoFrameCaptureResult.Error(
            code = "IMAGE_READER_MISSING",
            detail = "ImageReader is unavailable during parcel video capture",
        )
        if (!blitter.hasQuadVertexBuffer) {
            return ParcelVideoFrameCaptureResult.Error(
                code = EglOesOffscreenBlitter.ERROR_BLIT_QUAD_MISSING,
                detail = "Fullscreen quad vertex buffer is unavailable",
            )
        }
        if (!blitter.isPipelineReady) {
            return ParcelVideoFrameCaptureResult.Error(
                code = EglOesOffscreenBlitter.ERROR_EGL_PIPELINE_NOT_READY,
                detail = "Offscreen EGL blit pipeline is not initialized",
            )
        }
        val current = blitter.makeWindowCurrent()
        if (current is EglBlitResult.Failure) {
            return ParcelVideoFrameCaptureResult.Error(code = current.code, detail = current.detail)
        }

        try {
            st.updateTexImage()
            st.getTransformMatrix(texMatrix)
        } catch (err: Throwable) {
            if (err is CancellationException) throw err
            return ParcelVideoFrameCaptureResult.Error(
                code = "SURFACE_TEXTURE_UPDATE_FAILED",
                detail = err.message ?: err.javaClass.simpleName,
                cause = err,
            )
        }

        val swap = blitter.blitAndSwap(outputWidth, outputHeight, texMatrix)
        if (swap is EglBlitResult.Failure) {
            return ParcelVideoFrameCaptureResult.Error(code = swap.code, detail = swap.detail)
        }

        val image: Image = try {
            reader.acquireLatestImage()
        } catch (err: Throwable) {
            if (err is CancellationException) throw err
            return ParcelVideoFrameCaptureResult.Error(
                code = "IMAGE_READER_ACQUIRE_FAILED",
                detail = err.message ?: err.javaClass.simpleName,
                cause = err,
            )
        } ?: return ParcelVideoFrameCaptureResult.Error(
            code = "IMAGE_READER_EMPTY",
            detail = "ImageReader.acquireLatestImage() returned null after eglSwapBuffers",
        )

        return try {
            val plane = image.planes.firstOrNull()
                ?: return ParcelVideoFrameCaptureResult.Error(
                    code = "IMAGE_PLANE_MISSING",
                    detail = "Acquired RGBA8 image has no planes",
                )
            val buffer = plane.buffer
                ?: return ParcelVideoFrameCaptureResult.Error(
                    code = "IMAGE_BUFFER_MISSING",
                    detail = "Acquired RGBA8 image plane has null buffer",
                )
            val mediaFrame = unpacker.unpackPlane(
                width = image.width,
                height = image.height,
                rowStride = plane.rowStride,
                pixelStride = plane.pixelStride,
                buffer = buffer,
            ) ?: return ParcelVideoFrameCaptureResult.Error(
                code = "IMAGE_FORMAT_INVALID",
                detail = "Invalid RGBA8 image layout (${image.width}x${image.height}, rowStride=${plane.rowStride}, pixelStride=${plane.pixelStride})",
            )
            ParcelVideoFrameCaptureResult.Frame(mediaFrame)
        } finally {
            val _ = runCatching { image.close() }
        }
    }

    private fun destroyImageReaderWindowOnEglThread() {
        blitter.detachWindowSurface()
        val reader = imageReader
        imageReader = null
        outputWidth = 0
        outputHeight = 0
        unpacker.clearIdleBuffers()
        if (reader != null) {
            val _ = runCatching { reader.close() }
        }
    }

    private fun destroyOnEglThread() {
        surfaceTexture?.let { st ->
            val _ = runCatching { st.setOnFrameAvailableListener(null) }
        }
        producerSurface?.let { surf ->
            val _ = runCatching { surf.release() }
        }
        producerSurface = null
        surfaceTexture?.let { st ->
            val _ = runCatching { st.release() }
        }
        surfaceTexture = null

        blitter.destroy()
        destroyImageReaderWindowOnEglThread()
        unpacker.close()
    }

    private companion object {
        const val TAG = "ParcelVideoEglBridge"
        const val WORKER_THREAD_NAME = "LinkpointParcelVideoEgl"
        const val IMAGE_READER_MAX_IMAGES = 2
        const val DEFAULT_INIT_WAIT_TIMEOUT_MS = 2_000L
        const val DEFAULT_RESIZE_WAIT_TIMEOUT_MS = 500L
        const val DEFAULT_CAPTURE_WAIT_TIMEOUT_MS = 50L
        const val TEARDOWN_WAIT_TIMEOUT_MS = 500L
        const val TEARDOWN_JOIN_TIMEOUT_MS = 250L
    }
}
