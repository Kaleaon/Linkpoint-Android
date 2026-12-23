package app.linkpoint.viewer.world

import android.graphics.PixelFormat
import android.hardware.HardwareBuffer
import android.media.ImageReader
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.util.Log

/**
 * Context-scoped offscreen OpenGL ES bridge for ARCore camera texture ownership and cross-backend
 * frame transfer into Filament (`VULKAN` and `OPENGL_ES`).
 */
internal interface ArCoreGlContextScope {
    /** Non-zero `GL_TEXTURE_EXTERNAL_OES` handle owned by the offscreen EGL context, or 0 if not ready. */
    val oesTextureId: Int

    /** True once the offscreen EGL context, pbuffer, and OES texture are allocated and ready. */
    val isReady: Boolean

    /** Initialize the offscreen EGL context, pbuffer surface, OES texture, and blit program. */
    fun ensureInitialized(): Boolean

    /**
     * Execute [block] while the offscreen EGL context is current on the calling thread,
     * restoring/unbinding the EGL context in `finally`.
     */
    fun <T> withContextCurrent(block: () -> T): T

    /**
     * Blit the current ARCore OES texture into a GPU-sampled [HardwareBuffer] and deliver it to
     * [onHardwareBuffer] along with a release [Runnable] that must be invoked once Filament's GPU
     * backend finishes reading the buffer.
     */
    fun transferFrameToFilament(
        width: Int,
        height: Int,
        onHardwareBuffer: (buffer: HardwareBuffer, releaseCallback: Runnable) -> Unit,
    ): Boolean

    /** Release all GL, EGL, and [ImageReader] resources while the offscreen EGL context is current. */
    fun destroy()
}

/**
 * Pure-Kotlin lifecycle state machine for [ArCoreOffscreenEglBridge] that enforces context-current
 * scoping invariants for OES texture allocation, ARCore calls, frame transfer, and teardown.
 *
 * Extracted so unit tests can deterministically exercise the state machine without a hardware EGL driver.
 */
internal class ArCoreEglLifecycleStateMachine(
    private val createEglResources: () -> Boolean,
    private val makePbufferCurrent: () -> Boolean,
    private val restoreOrClearCurrent: () -> Unit,
    private val allocateOesTexture: () -> Int,
    private val deleteOesTexture: (Int) -> Unit,
    private val destroyEglResources: () -> Unit,
) {
    private val lock = Any()
    private var initialized = false
    private var destroyed = false
    private var textureId = 0

    val oesTextureId: Int
        get() = synchronized(lock) { textureId }

    val isReady: Boolean
        get() = synchronized(lock) { initialized && !destroyed && textureId != 0 }

    fun ensureInitialized(): Boolean = synchronized(lock) {
        if (initialized && !destroyed && textureId != 0) return true
        if (destroyed) return false
        if (!createEglResources()) {
            cleanupLocked()
            return false
        }
        val allocatedId = try {
            if (!makePbufferCurrent()) {
                0
            } else {
                try {
                    allocateOesTexture()
                } finally {
                    restoreOrClearCurrent()
                }
            }
        } catch (_: Throwable) {
            0
        }
        if (allocatedId == 0) {
            cleanupLocked()
            return false
        }
        textureId = allocatedId
        initialized = true
        true
    }

    fun <T> withContextCurrent(block: () -> T): T = synchronized(lock) {
        check(initialized && !destroyed && textureId != 0) {
            "ARCore offscreen EGL bridge is not initialized"
        }
        check(makePbufferCurrent()) {
            "Failed to make ARCore offscreen EGL context current"
        }
        try {
            block()
        } finally {
            restoreOrClearCurrent()
        }
    }

    fun destroy() {
        synchronized(lock) {
            if (destroyed && !initialized && textureId == 0) return
            cleanupLocked()
            destroyed = true
        }
    }

    private fun cleanupLocked() {
        val currentTexId = textureId
        if (currentTexId != 0) {
            try {
                if (makePbufferCurrent()) {
                    try {
                        deleteOesTexture(currentTexId)
                    } finally {
                        restoreOrClearCurrent()
                    }
                }
            } catch (_: Throwable) {
                // Best-effort GL cleanup during teardown.
            }
            textureId = 0
        }
        try {
            destroyEglResources()
        } catch (_: Throwable) {
            // Best-effort EGL teardown.
        }
        initialized = false
    }
}

/**
 * Dedicated offscreen OpenGL ES 3.0 EGL context and pbuffer bridge for ARCore camera frames.
 *
 * ARCore requires a current OpenGL ES context owning a `GL_TEXTURE_EXTERNAL_OES` texture when
 * calling `Session.setCameraTextureName` and `Session.update`. Because Linkpoint's Filament
 * [com.google.android.filament.Engine] runs on Vulkan or its own private GL thread without a
 * shared EGL context on the main Choreographer thread, this bridge isolates all ARCore GL calls
 * inside a strictly scoped offscreen EGL context and blits each updated OES camera frame into an
 * `ImageReader` backed by `HardwareBuffer` (`USAGE_GPU_SAMPLED_IMAGE | USAGE_GPU_COLOR_OUTPUT`)
 * for cross-backend consumption by Filament's external [com.google.android.filament.Stream].
 */
internal class ArCoreOffscreenEglBridge : ArCoreGlContextScope {
    private val eglLock = Any()

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglConfig: EGLConfig? = null
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var pbufferSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    private var blitProgram: Int = 0
    private var blitVao: Int = 0
    private var blitSamplerLocation: Int = -1

    private var imageReader: ImageReader? = null
    private var blitSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var blitWidth: Int = 0
    private var blitHeight: Int = 0

    private var savedDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var savedDrawSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var savedReadSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var savedContext: EGLContext = EGL14.EGL_NO_CONTEXT

    private val stateMachine = ArCoreEglLifecycleStateMachine(
        createEglResources = ::createEglResourcesLocked,
        makePbufferCurrent = ::makePbufferCurrentLocked,
        restoreOrClearCurrent = ::restoreOrClearCurrentLocked,
        allocateOesTexture = ::allocateOesTextureAndBlitProgramLocked,
        deleteOesTexture = ::deleteOesTextureAndBlitProgramLocked,
        destroyEglResources = ::destroyEglResourcesLocked,
    )

    override val oesTextureId: Int
        get() = stateMachine.oesTextureId

    override val isReady: Boolean
        get() = stateMachine.isReady

    override fun ensureInitialized(): Boolean = synchronized(eglLock) {
        stateMachine.ensureInitialized()
    }

    override fun <T> withContextCurrent(block: () -> T): T = synchronized(eglLock) {
        stateMachine.withContextCurrent(block)
    }

    override fun transferFrameToFilament(
        width: Int,
        height: Int,
        onHardwareBuffer: (buffer: HardwareBuffer, releaseCallback: Runnable) -> Unit,
    ): Boolean = synchronized(eglLock) {
        val texId = stateMachine.oesTextureId
        if (!stateMachine.isReady || texId == 0 || blitProgram == 0 || blitVao == 0) {
            return false
        }
        val targetWidth = width.takeIf { it > 0 } ?: DEFAULT_BLIT_WIDTH
        val targetHeight = height.takeIf { it > 0 } ?: DEFAULT_BLIT_HEIGHT
        val reader = ensureBlitTargetLocked(targetWidth, targetHeight) ?: return false
        val targetSurface = blitSurface
        if (targetSurface == EGL14.EGL_NO_SURFACE) return false

        val swapped = makeSurfaceCurrentLocked(targetSurface) {
            GLES30.glViewport(0, 0, targetWidth, targetHeight)
            GLES30.glDisable(GLES30.GL_DEPTH_TEST)
            GLES30.glDisable(GLES30.GL_BLEND)
            GLES30.glDisable(GLES30.GL_CULL_FACE)
            GLES30.glUseProgram(blitProgram)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
            if (blitSamplerLocation >= 0) {
                GLES30.glUniform1i(blitSamplerLocation, 0)
            }
            GLES30.glBindVertexArray(blitVao)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
            GLES30.glBindVertexArray(0)
            GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
            GLES30.glUseProgram(0)
            EGL14.eglSwapBuffers(eglDisplay, targetSurface)
        }
        if (!swapped) {
            Log.w(TAG, "eglSwapBuffers failed during ARCore frame blit (0x${EGL14.eglGetError().toString(16)})")
            return false
        }

        val image = try {
            reader.acquireLatestImage()
        } catch (err: Throwable) {
            Log.w(TAG, "ImageReader.acquireLatestImage failed during ARCore frame transfer", err)
            null
        } ?: return false

        val hardwareBuffer = image.hardwareBuffer
        if (hardwareBuffer == null) {
            closeQuietly(image)
            return false
        }

        val releaseCallback = Runnable {
            closeQuietly(hardwareBuffer)
            closeQuietly(image)
        }
        return try {
            onHardwareBuffer(hardwareBuffer, releaseCallback)
            true
        } catch (err: Throwable) {
            releaseCallback.run()
            Log.w(TAG, "Failed to hand off ARCore HardwareBuffer to Filament stream", err)
            false
        }
    }

    override fun destroy() = synchronized(eglLock) {
        destroyBlitTargetLocked()
        stateMachine.destroy()
    }

    private fun createEglResourcesLocked(): Boolean {
        val dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (dpy == EGL14.EGL_NO_DISPLAY) {
            Log.w(TAG, "eglGetDisplay failed for ARCore offscreen bridge")
            return false
        }
        val version = IntArray(2)
        if (!EGL14.eglInitialize(dpy, version, 0, version, 1)) {
            Log.w(TAG, "eglInitialize failed (0x${EGL14.eglGetError().toString(16)})")
            return false
        }
        eglDisplay = dpy

        val cfg = chooseConfigLocked(dpy) ?: run {
            Log.w(TAG, "eglChooseConfig failed for ARCore offscreen bridge")
            return false
        }
        eglConfig = cfg

        val ctxAttribs = intArrayOf(
            EGL14.EGL_CONTEXT_CLIENT_VERSION,
            3,
            EGL14.EGL_NONE,
        )
        val ctx = EGL14.eglCreateContext(dpy, cfg, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
        if (ctx == EGL14.EGL_NO_CONTEXT) {
            Log.w(TAG, "eglCreateContext(ES3) failed (0x${EGL14.eglGetError().toString(16)})")
            return false
        }
        eglContext = ctx

        val pbufferAttribs = intArrayOf(
            EGL14.EGL_WIDTH,
            1,
            EGL14.EGL_HEIGHT,
            1,
            EGL14.EGL_NONE,
        )
        val pbuf = EGL14.eglCreatePbufferSurface(dpy, cfg, pbufferAttribs, 0)
        if (pbuf == EGL14.EGL_NO_SURFACE) {
            Log.w(TAG, "eglCreatePbufferSurface failed (0x${EGL14.eglGetError().toString(16)})")
            return false
        }
        pbufferSurface = pbuf
        return true
    }

    private fun chooseConfigLocked(dpy: EGLDisplay): EGLConfig? {
        val renderableTypes = intArrayOf(
            EGLExt.EGL_OPENGL_ES3_BIT_KHR,
            EGL14.EGL_OPENGL_ES2_BIT,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        for (renderableType in renderableTypes) {
            val attribs = intArrayOf(
                EGL14.EGL_RED_SIZE,
                8,
                EGL14.EGL_GREEN_SIZE,
                8,
                EGL14.EGL_BLUE_SIZE,
                8,
                EGL14.EGL_ALPHA_SIZE,
                8,
                EGL14.EGL_SURFACE_TYPE,
                EGL14.EGL_PBUFFER_BIT or EGL14.EGL_WINDOW_BIT,
                EGL14.EGL_RENDERABLE_TYPE,
                renderableType,
                EGL14.EGL_NONE,
            )
            if (EGL14.eglChooseConfig(dpy, attribs, 0, configs, 0, 1, numConfigs, 0) &&
                numConfigs[0] > 0 &&
                configs[0] != null
            ) {
                return configs[0]
            }
        }
        return null
    }

    private fun makePbufferCurrentLocked(): Boolean {
        if (eglDisplay == EGL14.EGL_NO_DISPLAY ||
            eglContext == EGL14.EGL_NO_CONTEXT ||
            pbufferSurface == EGL14.EGL_NO_SURFACE
        ) {
            return false
        }
        saveCurrentEglStateLocked()
        if (!EGL14.eglMakeCurrent(eglDisplay, pbufferSurface, pbufferSurface, eglContext)) {
            Log.w(TAG, "eglMakeCurrent(pbuffer) failed (0x${EGL14.eglGetError().toString(16)})")
            clearSavedEglStateLocked()
            return false
        }
        return true
    }

    private fun <T> makeSurfaceCurrentLocked(surface: EGLSurface, block: () -> T): T {
        saveCurrentEglStateLocked()
        check(EGL14.eglMakeCurrent(eglDisplay, surface, surface, eglContext)) {
            clearSavedEglStateLocked()
            "eglMakeCurrent(blitSurface) failed (0x${EGL14.eglGetError().toString(16)})"
        }
        return try {
            block()
        } finally {
            restoreOrClearCurrentLocked()
        }
    }

    private fun saveCurrentEglStateLocked() {
        savedDisplay = EGL14.eglGetCurrentDisplay()
        savedDrawSurface = EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW)
        savedReadSurface = EGL14.eglGetCurrentSurface(EGL14.EGL_READ)
        savedContext = EGL14.eglGetCurrentContext()
    }

    private fun clearSavedEglStateLocked() {
        savedDisplay = EGL14.EGL_NO_DISPLAY
        savedDrawSurface = EGL14.EGL_NO_SURFACE
        savedReadSurface = EGL14.EGL_NO_SURFACE
        savedContext = EGL14.EGL_NO_CONTEXT
    }

    private fun restoreOrClearCurrentLocked() {
        val prevDpy = savedDisplay
        val prevDraw = savedDrawSurface
        val prevRead = savedReadSurface
        val prevCtx = savedContext
        clearSavedEglStateLocked()

        if (prevDpy != EGL14.EGL_NO_DISPLAY && prevCtx != EGL14.EGL_NO_CONTEXT && prevCtx != eglContext) {
            val _ = EGL14.eglMakeCurrent(prevDpy, prevDraw, prevRead, prevCtx)
        } else if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            val _ = EGL14.eglMakeCurrent(
                eglDisplay,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_CONTEXT,
            )
        }
    }

    private fun allocateOesTextureAndBlitProgramLocked(): Int {
        val texIds = IntArray(1)
        GLES30.glGenTextures(1, texIds, 0)
        val oesId = texIds[0]
        if (oesId == 0) {
            Log.w(TAG, "glGenTextures returned 0 inside ARCore offscreen EGL context")
            return 0
        }
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesId)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)

        val program = createBlitProgramLocked()
        if (program == 0) {
            GLES30.glDeleteTextures(1, intArrayOf(oesId), 0)
            return 0
        }
        val vaoIds = IntArray(1)
        GLES30.glGenVertexArrays(1, vaoIds, 0)
        if (vaoIds[0] == 0) {
            GLES30.glDeleteProgram(program)
            GLES30.glDeleteTextures(1, intArrayOf(oesId), 0)
            return 0
        }
        blitProgram = program
        blitVao = vaoIds[0]
        blitSamplerLocation = GLES30.glGetUniformLocation(program, "uOesTexture")
        return oesId
    }

    private fun deleteOesTextureAndBlitProgramLocked(texId: Int) {
        if (blitVao != 0) {
            GLES30.glDeleteVertexArrays(1, intArrayOf(blitVao), 0)
            blitVao = 0
        }
        if (blitProgram != 0) {
            GLES30.glDeleteProgram(blitProgram)
            blitProgram = 0
        }
        blitSamplerLocation = -1
        if (texId != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(texId), 0)
        }
    }

    private fun createBlitProgramLocked(): Int {
        val vs = compileShaderLocked(GLES30.GL_VERTEX_SHADER, BLIT_VERTEX_SHADER)
        if (vs == 0) return 0
        val fs = compileShaderLocked(GLES30.GL_FRAGMENT_SHADER, BLIT_FRAGMENT_SHADER)
        if (fs == 0) {
            GLES30.glDeleteShader(vs)
            return 0
        }
        val program = GLES30.glCreateProgram()
        if (program == 0) {
            GLES30.glDeleteShader(vs)
            GLES30.glDeleteShader(fs)
            return 0
        }
        GLES30.glAttachShader(program, vs)
        GLES30.glAttachShader(program, fs)
        GLES30.glLinkProgram(program)
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)

        val status = IntArray(1)
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            Log.w(TAG, "ARCore blit program link failed: ${GLES30.glGetProgramInfoLog(program)}")
            GLES30.glDeleteProgram(program)
            return 0
        }
        return program
    }

    private fun compileShaderLocked(type: Int, source: String): Int {
        val shader = GLES30.glCreateShader(type)
        if (shader == 0) return 0
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            Log.w(TAG, "ARCore blit shader compile failed: ${GLES30.glGetShaderInfoLog(shader)}")
            GLES30.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    private fun ensureBlitTargetLocked(width: Int, height: Int): ImageReader? {
        val existingReader = imageReader
        if (existingReader != null &&
            blitSurface != EGL14.EGL_NO_SURFACE &&
            blitWidth == width &&
            blitHeight == height
        ) {
            return existingReader
        }
        destroyBlitTargetLocked()
        val cfg = eglConfig ?: return null
        if (eglDisplay == EGL14.EGL_NO_DISPLAY) return null

        val newReader = try {
            ImageReader.newInstance(
                width,
                height,
                PixelFormat.RGBA_8888,
                MAX_BUFFERED_IMAGES,
                HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_GPU_COLOR_OUTPUT,
            )
        } catch (err: Throwable) {
            Log.w(TAG, "ImageReader.newInstance(${width}x$height) failed for ARCore bridge", err)
            return null
        }

        val surfAttribs = intArrayOf(EGL14.EGL_NONE)
        val newSurface = EGL14.eglCreateWindowSurface(eglDisplay, cfg, newReader.surface, surfAttribs, 0)
        if (newSurface == EGL14.EGL_NO_SURFACE) {
            Log.w(TAG, "eglCreateWindowSurface failed for ARCore ImageReader (0x${EGL14.eglGetError().toString(16)})")
            closeQuietly(newReader)
            return null
        }

        imageReader = newReader
        blitSurface = newSurface
        blitWidth = width
        blitHeight = height
        return newReader
    }

    private fun destroyBlitTargetLocked() {
        if (blitSurface != EGL14.EGL_NO_SURFACE && eglDisplay != EGL14.EGL_NO_DISPLAY) {
            val _ = EGL14.eglDestroySurface(eglDisplay, blitSurface)
        }
        blitSurface = EGL14.EGL_NO_SURFACE
        imageReader?.let { closeQuietly(it) }
        imageReader = null
        blitWidth = 0
        blitHeight = 0
    }

    private fun destroyEglResourcesLocked() {
        destroyBlitTargetLocked()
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
            val _ = EGL14.eglTerminate(eglDisplay)
            eglDisplay = EGL14.EGL_NO_DISPLAY
        }
        eglConfig = null
        clearSavedEglStateLocked()
    }

    private fun closeQuietly(closeable: AutoCloseable) {
        try {
            closeable.close()
        } catch (_: Throwable) {
            // Resource may already be closed during teardown.
        }
    }

    companion object {
        private const val TAG = "ArCoreOffscreenEgl"
        private const val MAX_BUFFERED_IMAGES = 3
        internal const val DEFAULT_BLIT_WIDTH = 1280
        internal const val DEFAULT_BLIT_HEIGHT = 720

        private const val BLIT_VERTEX_SHADER = """#version 300 es
out vec2 vUv;
void main() {
    vec2 pos = vec2((gl_VertexID == 1) ? 3.0 : -1.0, (gl_VertexID == 2) ? 3.0 : -1.0);
    vUv = pos * 0.5 + 0.5;
    gl_Position = vec4(pos, 0.0, 1.0);
}
"""

        private const val BLIT_FRAGMENT_SHADER = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision mediump float;
in vec2 vUv;
uniform samplerExternalOES uOesTexture;
out vec4 fragColor;
void main() {
    fragColor = texture(uOesTexture, vUv);
}
"""
    }
}
