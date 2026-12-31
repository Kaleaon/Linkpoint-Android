package app.linkpoint.viewer.media

import android.graphics.PixelFormat
import android.graphics.SurfaceTexture
import android.media.Image
import android.media.ImageReader
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import app.linkpoint.core.scene.ObjectMediaPlayback
import kotlinx.coroutines.CancellationException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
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
    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglConfig: EGLConfig? = null
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var pbufferSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var windowSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var imageReader: ImageReader? = null
    private var outputWidth: Int = 0
    private var outputHeight: Int = 0
    private var oesTextureId: Int = 0
    private var surfaceTexture: SurfaceTexture? = null
    private var producerSurface: Surface? = null
    private var blitProgram: Int = 0
    private var blitPositionLoc: Int = -1
    private var blitTexLoc: Int = -1
    private var blitTexMatrixLoc: Int = -1
    private var quadVertexBuffer: FloatBuffer? = null
    private val texMatrix = FloatArray(16)
    private var reusableRgba: ByteArray? = null
    private var reusableRowScratch: ByteArray? = null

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
        if (!createEglContextOnEglThread()) return null
        if (!allocateOesTextureOnEglThread()) return null
        if (!compileBlitProgramOnEglThread()) return null

        val st = SurfaceTexture(oesTextureId)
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

    private fun createEglContextOnEglThread(): Boolean {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display == null || display == EGL14.EGL_NO_DISPLAY) return false
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) return false
        eglDisplay = display

        val configAttribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        if (!EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0) ||
            numConfigs[0] <= 0
        ) {
            return false
        }
        val chosenConfig = configs[0] ?: return false
        eglConfig = chosenConfig

        val gles3Attribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
        var ctx = EGL14.eglCreateContext(display, chosenConfig, EGL14.EGL_NO_CONTEXT, gles3Attribs, 0)
        if (ctx == null || ctx == EGL14.EGL_NO_CONTEXT) {
            val gles2Attribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            ctx = EGL14.eglCreateContext(display, chosenConfig, EGL14.EGL_NO_CONTEXT, gles2Attribs, 0)
        }
        if (ctx == null || ctx == EGL14.EGL_NO_CONTEXT) return false
        eglContext = ctx

        val pbufferAttribs = intArrayOf(
            EGL14.EGL_WIDTH,
            1,
            EGL14.EGL_HEIGHT,
            1,
            EGL14.EGL_NONE,
        )
        val pbuf = EGL14.eglCreatePbufferSurface(display, chosenConfig, pbufferAttribs, 0)
        if (pbuf == null || pbuf == EGL14.EGL_NO_SURFACE) return false
        pbufferSurface = pbuf

        return makeSurfaceCurrentOnEglThread(pbuf)
    }

    private fun makeSurfaceCurrentOnEglThread(surface: EGLSurface): Boolean {
        if (eglDisplay == EGL14.EGL_NO_DISPLAY || eglContext == EGL14.EGL_NO_CONTEXT || surface == EGL14.EGL_NO_SURFACE) {
            return false
        }
        return EGL14.eglMakeCurrent(eglDisplay, surface, surface, eglContext)
    }

    private fun allocateOesTextureOnEglThread(): Boolean {
        val texIds = IntArray(1)
        GLES30.glGenTextures(1, texIds, 0)
        val id = texIds[0]
        if (id <= 0) return false
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, id)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
        oesTextureId = id
        return true
    }

    private fun compileBlitProgramOnEglThread(): Boolean {
        val vertexShader = compileShader(GLES20.GL_VERTEX_SHADER, BLIT_VERTEX_SHADER)
        if (vertexShader == 0) return false
        val fragmentShader = compileShader(GLES20.GL_FRAGMENT_SHADER, BLIT_FRAGMENT_SHADER)
        if (fragmentShader == 0) {
            GLES20.glDeleteShader(vertexShader)
            return false
        }
        val program = GLES20.glCreateProgram()
        if (program == 0) {
            GLES20.glDeleteShader(vertexShader)
            GLES20.glDeleteShader(fragmentShader)
            return false
        }
        GLES20.glAttachShader(program, vertexShader)
        GLES20.glAttachShader(program, fragmentShader)
        GLES20.glLinkProgram(program)
        val linkStatus = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linkStatus, 0)
        GLES20.glDeleteShader(vertexShader)
        GLES20.glDeleteShader(fragmentShader)
        if (linkStatus[0] == 0) {
            GLES20.glDeleteProgram(program)
            return false
        }
        blitProgram = program
        blitPositionLoc = GLES20.glGetAttribLocation(program, "aPosition")
        blitTexLoc = GLES20.glGetUniformLocation(program, "uVideoOes")
        blitTexMatrixLoc = GLES20.glGetUniformLocation(program, "uTexMatrix")
        quadVertexBuffer = ByteBuffer
            .allocateDirect(FULLSCREEN_QUAD_POSITIONS.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                val _ = put(FULLSCREEN_QUAD_POSITIONS)
                val _ = position(0)
            }
        return blitPositionLoc >= 0 && blitTexLoc >= 0 && blitTexMatrixLoc >= 0
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        if (shader == 0) return 0
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            GLES20.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    private fun resizeOnEglThread(width: Int, height: Int): Boolean {
        if (width == outputWidth && height == outputHeight && imageReader != null && windowSurface != EGL14.EGL_NO_SURFACE) {
            return true
        }
        surfaceTexture?.setDefaultBufferSize(width, height)
        return recreateImageReaderWindowOnEglThread(width, height)
    }

    private fun recreateImageReaderWindowOnEglThread(width: Int, height: Int): Boolean {
        destroyImageReaderWindowOnEglThread()
        val config = eglConfig ?: return false
        val reader = ImageReader.newInstance(
            width,
            height,
            PixelFormat.RGBA_8888,
            IMAGE_READER_MAX_IMAGES,
        )
        val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
        val winSurf = EGL14.eglCreateWindowSurface(eglDisplay, config, reader.surface, surfaceAttribs, 0)
        if (winSurf == null || winSurf == EGL14.EGL_NO_SURFACE) {
            val _ = runCatching { reader.close() }
            return false
        }
        if (!makeSurfaceCurrentOnEglThread(winSurf)) {
            val _ = EGL14.eglDestroySurface(eglDisplay, winSurf)
            val _ = runCatching { reader.close() }
            return false
        }
        imageReader = reader
        windowSurface = winSurf
        outputWidth = width
        outputHeight = height
        reusableRgba = null
        reusableRowScratch = null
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
        val quad = quadVertexBuffer ?: return ParcelVideoFrameCaptureResult.Error(
            code = "BLIT_QUAD_MISSING",
            detail = "Fullscreen quad vertex buffer is unavailable",
        )
        if (windowSurface == EGL14.EGL_NO_SURFACE || blitProgram == 0 || oesTextureId <= 0) {
            return ParcelVideoFrameCaptureResult.Error(
                code = "EGL_PIPELINE_NOT_READY",
                detail = "Offscreen EGL blit pipeline is not initialized",
            )
        }
        if (!makeSurfaceCurrentOnEglThread(windowSurface)) {
            return ParcelVideoFrameCaptureResult.Error(
                code = "EGL_MAKE_CURRENT_FAILED",
                detail = "eglMakeCurrent failed (eglError=0x${Integer.toHexString(EGL14.eglGetError())})",
            )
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

        GLES20.glViewport(0, 0, outputWidth, outputHeight)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glUseProgram(blitProgram)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
        GLES20.glUniform1i(blitTexLoc, 0)
        GLES20.glUniformMatrix4fv(blitTexMatrixLoc, 1, false, texMatrix, 0)
        val _ = quad.position(0)
        GLES20.glEnableVertexAttribArray(blitPositionLoc)
        GLES20.glVertexAttribPointer(blitPositionLoc, 2, GLES20.GL_FLOAT, false, 0, quad)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(blitPositionLoc)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
        GLES20.glUseProgram(0)

        if (!EGL14.eglSwapBuffers(eglDisplay, windowSurface)) {
            return ParcelVideoFrameCaptureResult.Error(
                code = "EGL_SWAP_BUFFERS_FAILED",
                detail = "eglSwapBuffers failed (eglError=0x${Integer.toHexString(EGL14.eglGetError())})",
            )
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
            val mediaFrame = packRgbaImagePlane(
                buffer = buffer,
                width = image.width,
                height = image.height,
                rowStride = plane.rowStride,
                pixelStride = plane.pixelStride,
                reusableRgba = reusableRgba,
                reusableRowScratch = reusableRowScratch,
                onReuseBuffers = { rgba, scratch ->
                    reusableRgba = rgba
                    reusableRowScratch = scratch
                },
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
        if (windowSurface != EGL14.EGL_NO_SURFACE && eglDisplay != EGL14.EGL_NO_DISPLAY) {
            if (pbufferSurface != EGL14.EGL_NO_SURFACE && eglContext != EGL14.EGL_NO_CONTEXT) {
                val _ = EGL14.eglMakeCurrent(eglDisplay, pbufferSurface, pbufferSurface, eglContext)
            } else {
                val _ = EGL14.eglMakeCurrent(
                    eglDisplay,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_CONTEXT,
                )
            }
            val _ = EGL14.eglDestroySurface(eglDisplay, windowSurface)
            windowSurface = EGL14.EGL_NO_SURFACE
        }
        val reader = imageReader
        imageReader = null
        outputWidth = 0
        outputHeight = 0
        reusableRgba = null
        reusableRowScratch = null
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

        val hasContext = eglDisplay != EGL14.EGL_NO_DISPLAY && eglContext != EGL14.EGL_NO_CONTEXT
        if (hasContext && pbufferSurface != EGL14.EGL_NO_SURFACE) {
            val _ = EGL14.eglMakeCurrent(eglDisplay, pbufferSurface, pbufferSurface, eglContext)
        }
        if (blitProgram != 0) {
            if (hasContext) {
                val _ = runCatching { GLES20.glDeleteProgram(blitProgram) }
            }
            blitProgram = 0
        }
        blitPositionLoc = -1
        blitTexLoc = -1
        blitTexMatrixLoc = -1
        if (oesTextureId != 0) {
            val texId = oesTextureId
            oesTextureId = 0
            if (hasContext) {
                val _ = runCatching { GLES30.glDeleteTextures(1, intArrayOf(texId), 0) }
            }
        }
        destroyImageReaderWindowOnEglThread()
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            val _ = EGL14.eglMakeCurrent(
                eglDisplay,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_CONTEXT,
            )
            if (pbufferSurface != EGL14.EGL_NO_SURFACE) {
                val _ = EGL14.eglDestroySurface(eglDisplay, pbufferSurface)
                pbufferSurface = EGL14.EGL_NO_SURFACE
            }
            if (eglContext != EGL14.EGL_NO_CONTEXT) {
                val _ = EGL14.eglDestroyContext(eglDisplay, eglContext)
                eglContext = EGL14.EGL_NO_CONTEXT
            }
            // Do not call eglTerminate on EGL_DEFAULT_DISPLAY because it is process-shared.
            eglDisplay = EGL14.EGL_NO_DISPLAY
        }
        eglConfig = null
        quadVertexBuffer = null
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

        val FULLSCREEN_QUAD_POSITIONS = floatArrayOf(
            -1f,
            -1f,
            1f,
            -1f,
            -1f,
            1f,
            1f,
            1f,
        )

        const val BLIT_VERTEX_SHADER =
            """
            attribute vec2 aPosition;
            uniform mat4 uTexMatrix;
            varying vec2 vUv;
            void main() {
                vec4 baseUv = vec4(aPosition * 0.5 + 0.5, 0.0, 1.0);
                vUv = (uTexMatrix * baseUv).xy;
                gl_Position = vec4(aPosition, 0.0, 1.0);
            }
            """

        const val BLIT_FRAGMENT_SHADER =
            """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            uniform samplerExternalOES uVideoOes;
            varying vec2 vUv;
            void main() {
                gl_FragColor = texture2D(uVideoOes, vUv);
            }
            """
    }
}
