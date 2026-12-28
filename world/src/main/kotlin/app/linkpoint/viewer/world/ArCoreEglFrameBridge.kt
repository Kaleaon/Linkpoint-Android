package app.linkpoint.viewer.world

import android.content.Context
import android.graphics.PixelFormat
import android.hardware.HardwareBuffer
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
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Reference-counted ownership handle for a single [ImageReader] generation.
 *
 * Tracks in-flight [AcquiredArCoreHardwareBuffer] leases belonging to this generation so that
 * mid-session camera resizes, EGL failures, and bridge teardown never call `ImageReader.close()`
 * while Filament is still sampling an acquired [HardwareBuffer]. Once [retire] is called,
 * [closeReader] runs immediately if zero buffers are in flight, or is deferred until the final
 * in-flight buffer invokes [onBufferReleased].
 *
 * Thread-safe and idempotent across the ARCore EGL worker thread, Filament render thread, and
 * Filament's asynchronous buffer-release callback thread.
 */
internal class ArCoreImageReaderGeneration<R : Any>(
    val reader: R,
    private val closeReader: (R) -> Unit,
) {
    private val lock = Any()
    private var inFlightBuffers: Int = 0
    private var retired: Boolean = false
    private var closed: Boolean = false

    val isClosed: Boolean
        get() = synchronized(lock) { closed }

    val isRetired: Boolean
        get() = synchronized(lock) { retired }

    val inFlightCount: Int
        get() = synchronized(lock) { inFlightBuffers }

    /**
     * Acquire an in-flight buffer lease on this generation.
     * Returns `false` if this generation has already been retired or closed.
     */
    fun tryAcquireBuffer(): Boolean = synchronized(lock) {
        if (retired || closed) return false
        inFlightBuffers++
        true
    }

    /**
     * Release one in-flight buffer lease. If this generation is already retired and the in-flight
     * count reaches zero, closes [reader] exactly once outside the lock.
     */
    fun onBufferReleased() {
        val shouldClose = synchronized(lock) {
            if (inFlightBuffers > 0) {
                inFlightBuffers--
            }
            if (retired && !closed && inFlightBuffers == 0) {
                closed = true
                true
            } else {
                false
            }
        }
        if (shouldClose) {
            val _ = runCatching { closeReader(reader) }
        }
    }

    /**
     * Retire this generation. Closes [reader] immediately when no buffers are in flight; otherwise
     * defers closing until the last in-flight buffer releases. Idempotent.
     */
    fun retire() {
        val shouldClose = synchronized(lock) {
            retired = true
            if (!closed && inFlightBuffers == 0) {
                closed = true
                true
            } else {
                false
            }
        }
        if (shouldClose) {
            val _ = runCatching { closeReader(reader) }
        }
    }
}

/**
 * Ownership handle for a GPU-backed [HardwareBuffer] acquired from an [ImageReader] ring on the
 * dedicated ARCore EGL thread. Calling [release] is idempotent and closes both the [HardwareBuffer]
 * and its backing [Image] exactly once before notifying [onReleased].
 */
internal class AcquiredArCoreHardwareBuffer(
    private val image: Image,
    val hardwareBuffer: HardwareBuffer,
    val width: Int,
    val height: Int,
    private val onReleased: (() -> Unit)? = null,
) {
    private val released = AtomicBoolean(false)

    /** Release both the [HardwareBuffer] and backing [Image] back to the [ImageReader] ring. */
    fun release() {
        if (!released.compareAndSet(false, true)) return
        val _ = runCatching { hardwareBuffer.close() }
        val _ = runCatching { image.close() }
        onReleased?.invoke()
    }
}

/**
 * Combined per-frame handoff payload produced on the dedicated ARCore EGL thread and consumed on
 * the Filament/main render thread.
 */
internal data class ArCoreBridgeFramePayload(
    val snapshot: ArCoreFrameSnapshot,
    val acquiredBuffer: AcquiredArCoreHardwareBuffer?,
)

/**
 * Result of polling or stepping [ArCoreEglFrameBridge] from the main render thread.
 */
internal sealed interface ArCoreBridgeStepResult {
    /** Bridge is initializing or paused; caller should wait for the next frame without failing. */
    data object NotReady : ArCoreBridgeStepResult

    /** ARCore reported a transient camera-not-ready frame; keep displaying the previous frame. */
    data class TransientSkip(val reason: String) : ArCoreBridgeStepResult

    /** A fresh ARCore camera pose + optional GPU [HardwareBuffer] is ready for Filament. */
    data class Frame(val payload: ArCoreBridgeFramePayload) : ArCoreBridgeStepResult

    /** Fatal EGL, texture, or ARCore failure; caller must tear down and fall back to CameraX 2D. */
    data class Failed(
        val message: String,
        val cause: Throwable? = null,
    ) : ArCoreBridgeStepResult
}

/**
 * Pure-JVM testable lock-free handoff slot for bounded main-thread consumption of frames produced
 * on the ARCore EGL thread. Replacing an unconsumed frame automatically invokes [onEvict] so
 * native [HardwareBuffer]/[Image] handles never leak when the producer outpaces the consumer.
 */
internal class ArCoreFrameHandoffSlot<T>(
    private val onEvict: (T) -> Unit,
) {
    private val latest = AtomicReference<T?>(null)
    private val closed = AtomicBoolean(false)

    /** Publish [item], evicting any unconsumed older item (or immediately evicting [item] if closed). */
    fun publish(item: T) {
        if (closed.get()) {
            onEvict(item)
            return
        }
        val previous = latest.getAndSet(item)
        if (previous != null) {
            onEvict(previous)
        }
        if (closed.get()) {
            val raced = latest.getAndSet(null)
            if (raced != null) {
                onEvict(raced)
            }
        }
    }

    /** Atomically take the latest published item, or `null` if none is available. */
    fun takeLatest(): T? = latest.getAndSet(null)

    /** Close the slot and evict any currently buffered item. Idempotent. */
    fun closeAndClear() {
        closed.set(true)
        val pending = latest.getAndSet(null)
        if (pending != null) {
            onEvict(pending)
        }
    }
}

/**
 * Dedicated offscreen EGL 1.4 context and [ImageReader] [HardwareBuffer] ring owner for ARCore
 * 6DoF camera passthrough.
 *
 * Design guarantees:
 * - **Lazily allocated**: only created when ARCore 6DoF passthrough is actively requested, adding
 *   zero EGL, thread, or [HardwareBuffer] overhead to standard 3D world rendering.
 * - **Zero main-thread GL calls**: `GLES30.glGenTextures`, `GLES30.glDeleteTextures`,
 *   `Session.setCameraTextureName`, `Session.update()`, and the OES-to-RGBA blit run exclusively
 *   on [HandlerThread] `"LinkpointArCoreEgl"` with its own offscreen EGL 1.4 context current.
 * - **Backend-agnostic**: produces GPU-only `HardwareBuffer` frames (`USAGE_GPU_SAMPLED_IMAGE |
 *   USAGE_GPU_COLOR_OUTPUT`) imported into Filament via `StreamHelper.setAcquiredImage`, working
 *   identically on both [FilamentBackendApi.VULKAN] and [FilamentBackendApi.OPENGL_ES] on
 *   Android 10 to 17 (API 29+).
 * - **Non-blocking main thread**: [stepFrameBounded] waits at most [frameWaitTimeoutMs] ms for
 *   the EGL worker thread so camera HAL stalls never freeze the render loop or trigger ANRs.
 * - **Deterministic teardown**: [release] tears down the ARCore session, `HardwareBuffer` ring,
 *   GL blit program, OES texture, EGL surfaces, and EGL context on the owning EGL thread.
 */
internal class ArCoreEglFrameBridge(
    private val context: Context,
    private val frameWaitTimeoutMs: Long = DEFAULT_FRAME_WAIT_TIMEOUT_MS,
    private val minScale: Float = ArCoreCoordinateBridge.MIN_AVATAR_SCALE,
    private val maxScale: Float = ArCoreCoordinateBridge.MAX_AVATAR_SCALE,
    private val defaultAnchorDistanceMeters: Float = ArCoreCoordinateBridge.DEFAULT_ANCHOR_DISTANCE_METERS,
) {
    private val released = AtomicBoolean(false)
    private val initialized = AtomicBoolean(false)
    private val initInFlight = AtomicBoolean(false)
    private val updateInFlight = AtomicBoolean(false)
    private val fatalFailure = AtomicReference<ArCoreBridgeStepResult.Failed?>(null)
    private val transientSkip = AtomicReference<ArCoreBridgeStepResult.TransientSkip?>(null)
    private val frameSlot = ArCoreFrameHandoffSlot<ArCoreBridgeFramePayload> { evicted ->
        evicted.acquiredBuffer?.release()
    }

    @Volatile
    private var desiredSubjectScale: Float = Float.NaN

    private var workerThread: HandlerThread? = null

    @Volatile
    private var workerHandler: Handler? = null

    /**
     * Executor that posts Filament's [HardwareBuffer] release callbacks onto the owning EGL thread
     * while falling back to direct execution if the worker thread has already been torn down.
     */
    val bufferReleaseExecutor: Executor = Executor { command ->
        val handler = workerHandler
        if (handler == null || released.get() || !handler.post(command)) {
            command.run()
        }
    }

    // EGL / GL / ImageReader / ARCore state — accessed exclusively on workerThread.
    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglConfig: EGLConfig? = null
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var pbufferSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var windowSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var imageReaderGeneration: ArCoreImageReaderGeneration<ImageReader>? = null
    private var ringWidth: Int = 0
    private var ringHeight: Int = 0
    private var oesTextureId: Int = 0
    private var blitProgram: Int = 0
    private var blitPositionLoc: Int = -1
    private var blitTexLoc: Int = -1
    private var quadVertexBuffer: FloatBuffer? = null
    private var arCoreSession: ArCorePassthroughSession? = null

    @Volatile
    var cameraTextureId: Int = 0
        private set

    @Volatile
    var activeStreamWidth: Int = DEFAULT_STREAM_WIDTH
        private set

    @Volatile
    var activeStreamHeight: Int = DEFAULT_STREAM_HEIGHT
        private set

    /** True once the offscreen EGL context, OES texture, and ARCore session have initialized. */
    val isReady: Boolean
        get() = initialized.get() && !released.get() && fatalFailure.get() == null

    /**
     * Lazily start the EGL worker thread and initialize the offscreen EGL 1.4 context, OES
     * texture, [ImageReader] ring, and ARCore session. Waits up to [initTimeoutMs] ms without
     * blocking the main thread indefinitely.
     */
    fun ensureStartedBounded(
        initialWidth: Int,
        initialHeight: Int,
        lightEstimationEnabled: Boolean = true,
        initTimeoutMs: Long = DEFAULT_INIT_WAIT_TIMEOUT_MS,
    ): ArCoreBridgeStepResult {
        if (released.get()) {
            return ArCoreBridgeStepResult.Failed("ARCore EGL bridge has been released")
        }
        fatalFailure.get()?.let { return it }
        if (initialized.get()) {
            return ArCoreBridgeStepResult.NotReady
        }

        val handler = ensureWorkerHandler() ?: return ArCoreBridgeStepResult.Failed(
            "Unable to start ARCore EGL worker thread",
        )
        if (initInFlight.compareAndSet(false, true)) {
            val targetW = normalizeRingDimension(initialWidth, DEFAULT_STREAM_WIDTH)
            val targetH = normalizeRingDimension(initialHeight, DEFAULT_STREAM_HEIGHT)
            val latch = CountDownLatch(1)
            val posted = handler.post {
                try {
                    initializeOnEglThread(targetW, targetH, lightEstimationEnabled)
                } finally {
                    initInFlight.set(false)
                    latch.countDown()
                }
            }
            if (!posted) {
                initInFlight.set(false)
                val fail = ArCoreBridgeStepResult.Failed("Failed to schedule ARCore EGL initialization")
                fatalFailure.compareAndSet(null, fail)
                return fail
            }
            if (initTimeoutMs > 0L) {
                val _ = runCatching { latch.await(initTimeoutMs, TimeUnit.MILLISECONDS) }
            }
        }
        fatalFailure.get()?.let { return it }
        return ArCoreBridgeStepResult.NotReady
    }

    /**
     * Schedule a frame update on the dedicated ARCore EGL thread (if none is already in flight),
     * wait at most [frameWaitTimeoutMs] ms for completion, and return the latest [ArCoreBridgeStepResult].
     */
    fun stepFrameBounded(
        displayRotation: Int,
        viewportWidth: Int,
        viewportHeight: Int,
        near: Float,
        far: Float,
        dtSeconds: Float,
        extractLightEstimate: Boolean,
        resetAnchor: Boolean,
        tapX: Float,
        tapY: Float,
        resetScale: Float = 1.0f,
    ): ArCoreBridgeStepResult {
        if (released.get()) {
            return ArCoreBridgeStepResult.Failed("ARCore EGL bridge has been released")
        }
        fatalFailure.get()?.let { return it }
        if (!initialized.get()) {
            return ensureStartedBounded(
                initialWidth = viewportWidth,
                initialHeight = viewportHeight,
                lightEstimationEnabled = extractLightEstimate,
            )
        }
        val handler = workerHandler ?: return ArCoreBridgeStepResult.Failed("ARCore EGL worker unavailable")

        var stepLatch: CountDownLatch? = null
        if (updateInFlight.compareAndSet(false, true)) {
            val latch = CountDownLatch(1)
            stepLatch = latch
            val posted = handler.post {
                try {
                    stepOnEglThread(
                        displayRotation = displayRotation,
                        viewportWidth = viewportWidth,
                        viewportHeight = viewportHeight,
                        near = near,
                        far = far,
                        dtSeconds = dtSeconds,
                        extractLightEstimate = extractLightEstimate,
                        resetAnchor = resetAnchor,
                        tapX = tapX,
                        tapY = tapY,
                        resetScale = resetScale,
                    )
                } finally {
                    updateInFlight.set(false)
                    latch.countDown()
                }
            }
            if (!posted) {
                updateInFlight.set(false)
                val fail = ArCoreBridgeStepResult.Failed("Failed to post ARCore frame update to EGL thread")
                fatalFailure.compareAndSet(null, fail)
                return fail
            }
        }

        if (stepLatch != null && frameWaitTimeoutMs > 0L) {
            val _ = runCatching { stepLatch.await(frameWaitTimeoutMs, TimeUnit.MILLISECONDS) }
        }

        fatalFailure.get()?.let { return it }
        frameSlot.takeLatest()?.let { payload ->
            transientSkip.set(null)
            return ArCoreBridgeStepResult.Frame(payload)
        }
        transientSkip.getAndSet(null)?.let { skip ->
            return skip
        }
        return ArCoreBridgeStepResult.NotReady
    }

    /** Forward single-finger anchor yaw rotation to the ARCore session on its owning EGL thread. */
    fun adjustAnchorYaw(deltaYawRad: Float) {
        if (released.get() || !deltaYawRad.isFinite()) return
        val _ = workerHandler?.post { arCoreSession?.adjustAnchorYaw(deltaYawRad) }
    }

    /** Forward two-finger pinch anchor scale to the ARCore session on its owning EGL thread. */
    fun scaleAnchor(pinchRatio: Float) {
        if (released.get() || !pinchRatio.isFinite() || pinchRatio <= 0f) return
        val _ = workerHandler?.post { arCoreSession?.scaleAnchor(pinchRatio) }
    }

    /** Set an absolute subject scale on the ARCore session on its owning EGL thread. */
    fun setSubjectScale(scale: Float) {
        if (released.get() || !scale.isFinite()) return
        desiredSubjectScale = scale
        val _ = workerHandler?.post { arCoreSession?.setSubjectScale(scale) }
    }

    /** Reset HDR light smoother on the owning EGL thread when Live Light Match is toggled off. */
    fun resetLightSmoother() {
        if (released.get()) return
        val _ = workerHandler?.post { arCoreSession?.resetLightSmoother() }
    }

    /**
     * Tear down the ARCore session, [ImageReader] [HardwareBuffer] ring, GLES blit program and
     * OES texture, EGL surfaces, EGL context, and worker thread cleanly on the owning EGL thread.
     * Safe to call multiple times from any thread.
     */
    fun release() {
        if (!released.compareAndSet(false, true)) return
        initialized.set(false)
        frameSlot.closeAndClear()

        val thread = workerThread
        val handler = workerHandler
        workerThread = null
        workerHandler = null

        if (handler != null && thread != null && thread.isAlive) {
            if (Thread.currentThread() === thread) {
                destroyOnEglThread()
                val _ = thread.quitSafely()
            } else {
                val teardownLatch = CountDownLatch(1)
                val posted = handler.post {
                    try {
                        destroyOnEglThread()
                    } finally {
                        teardownLatch.countDown()
                    }
                }
                if (posted) {
                    val _ = runCatching {
                        teardownLatch.await(TEARDOWN_WAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                    }
                }
                val _ = thread.quitSafely()
                val _ = runCatching { thread.join(TEARDOWN_JOIN_TIMEOUT_MS) }
            }
        }
        cameraTextureId = 0
    }

    @Synchronized
    private fun ensureWorkerHandler(): Handler? {
        if (released.get()) return null
        workerHandler?.let { return it }
        return runCatching {
            val thread = HandlerThread(WORKER_THREAD_NAME).apply { start() }
            val handler = Handler(thread.looper)
            workerThread = thread
            workerHandler = handler
            handler
        }.getOrNull()
    }

    private fun initializeOnEglThread(
        initialWidth: Int,
        initialHeight: Int,
        lightEstimationEnabled: Boolean,
    ) {
        if (released.get()) return
        try {
            if (!createEglContextOnEglThread()) {
                failAndTeardownOnEglThread("Unable to initialize offscreen EGL 1.4 context for ARCore")
                return
            }
            if (!allocateOesTextureOnEglThread() || oesTextureId <= 0) {
                failAndTeardownOnEglThread("Unable to allocate external OES camera texture on ARCore EGL thread")
                return
            }
            if (!compileBlitProgramOnEglThread()) {
                failAndTeardownOnEglThread("Unable to compile ARCore OES-to-HardwareBuffer blit shader")
                return
            }
            if (!recreateImageReaderRingOnEglThread(initialWidth, initialHeight)) {
                failAndTeardownOnEglThread("Unable to allocate HardwareBuffer ring for ARCore passthrough")
                return
            }

            val session = ArCorePassthroughSession(
                context = context,
                minScale = minScale,
                maxScale = maxScale,
                defaultAnchorDistanceMeters = defaultAnchorDistanceMeters,
            )
            val initialScale = desiredSubjectScale
            if (initialScale.isFinite()) {
                session.setSubjectScale(initialScale)
            }
            val resumeErr = session.resume(
                cameraTextureId = oesTextureId,
                lightEstimationEnabled = lightEstimationEnabled,
            )
            if (resumeErr != null) {
                session.close()
                failAndTeardownOnEglThread(resumeErr)
                return
            }
            arCoreSession = session
            cameraTextureId = oesTextureId
            activeStreamWidth = ringWidth
            activeStreamHeight = ringHeight
            initialized.set(true)
        } catch (t: Throwable) {
            val msg = t.message?.takeIf { it.isNotBlank() } ?: "ARCore EGL bridge initialization failed"
            failAndTeardownOnEglThread(msg, t)
        }
    }

    private fun stepOnEglThread(
        displayRotation: Int,
        viewportWidth: Int,
        viewportHeight: Int,
        near: Float,
        far: Float,
        dtSeconds: Float,
        extractLightEstimate: Boolean,
        resetAnchor: Boolean,
        tapX: Float,
        tapY: Float,
        resetScale: Float = 1.0f,
    ) {
        if (released.get() || !initialized.get()) return
        val session = arCoreSession ?: return
        if (!makeSurfaceCurrentOnEglThread(windowSurface.takeIf { it != EGL14.EGL_NO_SURFACE } ?: pbufferSurface)) {
            failAndTeardownOnEglThread("Failed to bind ARCore EGL context during frame update")
            return
        }

        if (viewportWidth > 0 && viewportHeight > 0) {
            session.setDisplayGeometry(displayRotation, viewportWidth, viewportHeight)
        }
        if (resetAnchor) {
            session.resetAnchor(defaultScale = resetScale)
        }
        if (tapX.isFinite() && tapY.isFinite()) {
            val _ = session.hitTestAndAnchor(tapX, tapY)
        }
        session.setLightEstimationEnabled(extractLightEstimate)

        when (
            val result = session.updateFrame(
                near = near,
                far = far,
                dtSeconds = dtSeconds,
                extractLightEstimate = extractLightEstimate,
            )
        ) {
            ArCoreFrameUpdateResult.NotReady -> return

            is ArCoreFrameUpdateResult.TransientSkip -> {
                transientSkip.set(ArCoreBridgeStepResult.TransientSkip(result.reason))
                return
            }

            is ArCoreFrameUpdateResult.Failed -> {
                failAndTeardownOnEglThread(result.message, result.cause)
                return
            }

            is ArCoreFrameUpdateResult.Frame -> {
                val snapshot = result.snapshot
                val desiredW = normalizeRingDimension(
                    if (snapshot.cameraTextureWidth > 0) snapshot.cameraTextureWidth else viewportWidth,
                    ringWidth.takeIf { it > 0 } ?: DEFAULT_STREAM_WIDTH,
                )
                val desiredH = normalizeRingDimension(
                    if (snapshot.cameraTextureHeight > 0) snapshot.cameraTextureHeight else viewportHeight,
                    ringHeight.takeIf { it > 0 } ?: DEFAULT_STREAM_HEIGHT,
                )
                if (desiredW != ringWidth || desiredH != ringHeight) {
                    if (!recreateImageReaderRingOnEglThread(desiredW, desiredH)) {
                        failAndTeardownOnEglThread("Failed to resize ARCore HardwareBuffer ring to ${desiredW}x$desiredH")
                        return
                    }
                    activeStreamWidth = ringWidth
                    activeStreamHeight = ringHeight
                }

                val acquired = blitOesToHardwareBufferOnEglThread()
                frameSlot.publish(
                    ArCoreBridgeFramePayload(
                        snapshot = snapshot,
                        acquiredBuffer = acquired,
                    ),
                )
            }
        }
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
        blitTexLoc = GLES20.glGetUniformLocation(program, "uCameraOes")
        quadVertexBuffer = ByteBuffer
            .allocateDirect(FULLSCREEN_QUAD_POSITIONS.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(FULLSCREEN_QUAD_POSITIONS)
                position(0)
            }
        return blitPositionLoc >= 0 && blitTexLoc >= 0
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

    private fun recreateImageReaderRingOnEglThread(width: Int, height: Int): Boolean {
        destroyImageReaderRingOnEglThread()
        val config = eglConfig ?: return false
        val reader = ImageReader.newInstance(
            width,
            height,
            PixelFormat.RGBA_8888,
            HARDWARE_BUFFER_RING_CAPACITY,
            HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_GPU_COLOR_OUTPUT,
        )
        val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
        val winSurf = EGL14.eglCreateWindowSurface(eglDisplay, config, reader.surface, surfaceAttribs, 0)
        if (winSurf == null || winSurf == EGL14.EGL_NO_SURFACE) {
            reader.close()
            return false
        }
        if (!makeSurfaceCurrentOnEglThread(winSurf)) {
            val _ = EGL14.eglDestroySurface(eglDisplay, winSurf)
            reader.close()
            return false
        }
        imageReaderGeneration = ArCoreImageReaderGeneration(
            reader = reader,
            closeReader = { retiredReader -> retiredReader.close() },
        )
        windowSurface = winSurf
        ringWidth = width
        ringHeight = height
        return true
    }

    private fun blitOesToHardwareBufferOnEglThread(): AcquiredArCoreHardwareBuffer? {
        val generation = imageReaderGeneration ?: return null
        val quad = quadVertexBuffer ?: return null
        if (windowSurface == EGL14.EGL_NO_SURFACE || blitProgram == 0 || oesTextureId <= 0) return null
        if (!makeSurfaceCurrentOnEglThread(windowSurface)) return null

        GLES20.glViewport(0, 0, ringWidth, ringHeight)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glUseProgram(blitProgram)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
        GLES20.glUniform1i(blitTexLoc, 0)
        quad.position(0)
        GLES20.glEnableVertexAttribArray(blitPositionLoc)
        GLES20.glVertexAttribPointer(blitPositionLoc, 2, GLES20.GL_FLOAT, false, 0, quad)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(blitPositionLoc)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
        GLES20.glUseProgram(0)

        if (!EGL14.eglSwapBuffers(eglDisplay, windowSurface)) {
            return null
        }

        val image = runCatching { generation.reader.acquireLatestImage() }.getOrNull() ?: return null
        val hb = image.hardwareBuffer
        if (hb == null) {
            val _ = runCatching { image.close() }
            return null
        }
        if (!generation.tryAcquireBuffer()) {
            val _ = runCatching { hb.close() }
            val _ = runCatching { image.close() }
            return null
        }
        return AcquiredArCoreHardwareBuffer(
            image = image,
            hardwareBuffer = hb,
            width = ringWidth,
            height = ringHeight,
            onReleased = generation::onBufferReleased,
        )
    }

    private fun failAndTeardownOnEglThread(message: String, cause: Throwable? = null) {
        val _ = runCatching { Log.w(TAG, "ARCore EGL bridge failed: $message", cause) }
        val _ = fatalFailure.compareAndSet(null, ArCoreBridgeStepResult.Failed(message, cause))
        initialized.set(false)
        destroyOnEglThread()
    }

    private fun destroyImageReaderRingOnEglThread() {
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
        imageReaderGeneration?.retire()
        imageReaderGeneration = null
        ringWidth = 0
        ringHeight = 0
    }

    private fun destroyOnEglThread() {
        frameSlot.closeAndClear()
        arCoreSession?.let { session ->
            val _ = runCatching { session.pause() }
            val _ = runCatching { session.close() }
        }
        arCoreSession = null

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
        if (oesTextureId != 0) {
            val texId = oesTextureId
            oesTextureId = 0
            cameraTextureId = 0
            if (hasContext) {
                val _ = runCatching { GLES30.glDeleteTextures(1, intArrayOf(texId), 0) }
            }
        }
        destroyImageReaderRingOnEglThread()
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
            eglDisplay = EGL14.EGL_NO_DISPLAY
        }
        eglConfig = null
        quadVertexBuffer = null
    }

    companion object {
        private const val TAG = "ArCoreEglBridge"
        private const val WORKER_THREAD_NAME = "LinkpointArCoreEgl"
        private const val HARDWARE_BUFFER_RING_CAPACITY = 3
        internal const val DEFAULT_STREAM_WIDTH = 1280
        internal const val DEFAULT_STREAM_HEIGHT = 720
        internal const val MAX_RING_DIMENSION = 1920
        internal const val DEFAULT_INIT_WAIT_TIMEOUT_MS = 16L
        internal const val DEFAULT_FRAME_WAIT_TIMEOUT_MS = 8L
        private const val TEARDOWN_WAIT_TIMEOUT_MS = 500L
        private const val TEARDOWN_JOIN_TIMEOUT_MS = 250L

        private val FULLSCREEN_QUAD_POSITIONS = floatArrayOf(
            -1f,
            -1f,
            1f,
            -1f,
            -1f,
            1f,
            1f,
            1f,
        )

        private const val BLIT_VERTEX_SHADER =
            """
            attribute vec2 aPosition;
            varying vec2 vUv;
            void main() {
                vUv = aPosition * 0.5 + 0.5;
                gl_Position = vec4(aPosition, 0.0, 1.0);
            }
            """

        private const val BLIT_FRAGMENT_SHADER =
            """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            uniform samplerExternalOES uCameraOes;
            varying vec2 vUv;
            void main() {
                gl_FragColor = texture2D(uCameraOes, vUv);
            }
            """

        internal fun normalizeRingDimension(requested: Int, fallback: Int): Int {
            val base = if (requested > 0) requested else fallback
            return base.coerceIn(64, MAX_RING_DIMENSION)
        }
    }
}
