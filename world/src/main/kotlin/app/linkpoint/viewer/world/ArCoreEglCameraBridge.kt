package app.linkpoint.viewer.world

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
import android.opengl.GLES30
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Ownership handle for a GPU-backed camera frame acquired from [ArCoreEglCameraBridge]'s
 * [ImageReader]. Calling [release] closes both [hardwareBuffer] and [image] exactly once and
 * is safe to invoke from Filament's `StreamHelper.setAcquiredImage` release callback.
 */
internal class AcquiredCameraFrame(
    private val image: Image,
    val hardwareBuffer: HardwareBuffer,
    val width: Int,
    val height: Int,
) {
    private val released = AtomicBoolean(false)

    /** Idempotently release both the [HardwareBuffer] and owning [Image]. */
    fun release() {
        if (!released.compareAndSet(false, true)) return
        val _ = runCatching { hardwareBuffer.close() }
        val _ = runCatching { image.close() }
    }
}

/**
 * Offscreen EGL14 camera bridge for ARCore 6DoF passthrough that works identically on both
 * Filament Vulkan and Filament OpenGL ES backends without CPU readback or EGL context contention:
 *
 * 1. Owns a standalone OpenGL ES 3.0 [EGLContext] + 1x1 pbuffer [EGLSurface] (unshared with
 *    Filament) that is only bound inside [withPbufferContext] and always unbound/restored in
 *    `finally` so Filament's own driver thread never encounters context contention.
 * 2. Allocates the `GL_TEXTURE_EXTERNAL_OES` texture (`cameraTextureId`) inside the pbuffer
 *    context for ARCore `Session.setCameraTextureName` and `Session.update`.
 * 3. Blits the updated OES texture into a 3-buffer [ImageReader] configured with
 *    `HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE | HardwareBuffer.USAGE_GPU_COLOR_OUTPUT` via an
 *    [EGLSurface] window surface, then acquires the resulting GPU [HardwareBuffer] for
 *    zero-copy import into Filament via `StreamHelper.setAcquiredImage`.
 */
internal class ArCoreEglCameraBridge private constructor(
    private val eglDisplay: EGLDisplay,
    private val eglConfig: EGLConfig,
    private val eglContext: EGLContext,
    private val pbufferSurface: EGLSurface,
    val cameraTextureId: Int,
    private val blitProgram: Int,
    private val posAttribLoc: Int,
    private val uvAttribLoc: Int,
    private val texUniformLoc: Int,
) {
    @Volatile
    private var destroyed: Boolean = false

    private var imageReader: ImageReader? = null
    private var readerEglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var readerWidth: Int = 0
    private var readerHeight: Int = 0

    private val quadPosBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(QUAD_POSITIONS.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(QUAD_POSITIONS)
            position(0)
        }
    private val quadUvBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(QUAD_UVS.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(QUAD_UVS)
            position(0)
        }

    /**
     * Temporarily binds the bridge's 1x1 pbuffer EGL14 context as current on the calling thread,
     * executes [block], and restores the previous EGL context (or `EGL_NO_CONTEXT`) in `finally`.
     * Returns `null` if the bridge is destroyed or `eglMakeCurrent` fails.
     */
    fun <T> withPbufferContext(block: () -> T): T? = withSurfaceContext(pbufferSurface, block)

    /**
     * Blit the current ARCore external OES camera texture into the 3-buffer [ImageReader] and
     * acquire the latest GPU-backed [AcquiredCameraFrame]. Returns `null` if no new image was
     * available or if the bridge has been destroyed.
     */
    fun blitAndAcquireFrame(width: Int, height: Int): AcquiredCameraFrame? {
        if (destroyed) return null
        val safeW = width.coerceIn(MIN_READER_DIM, MAX_READER_DIM)
        val safeH = height.coerceIn(MIN_READER_DIM, MAX_READER_DIM)
        if (!ensureImageReader(safeW, safeH)) return null
        val targetSurface = readerEglSurface
        if (targetSurface == EGL14.EGL_NO_SURFACE) return null

        val swapped = withSurfaceContext(targetSurface) {
            GLES30.glViewport(0, 0, safeW, safeH)
            GLES30.glDisable(GLES30.GL_DEPTH_TEST)
            GLES30.glDisable(GLES30.GL_BLEND)
            GLES30.glDisable(GLES30.GL_CULL_FACE)
            GLES30.glUseProgram(blitProgram)

            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTextureId)
            if (texUniformLoc >= 0) {
                GLES30.glUniform1i(texUniformLoc, 0)
            }

            quadPosBuffer.position(0)
            GLES30.glEnableVertexAttribArray(posAttribLoc)
            GLES30.glVertexAttribPointer(posAttribLoc, 2, GLES30.GL_FLOAT, false, 0, quadPosBuffer)

            quadUvBuffer.position(0)
            GLES30.glEnableVertexAttribArray(uvAttribLoc)
            GLES30.glVertexAttribPointer(uvAttribLoc, 2, GLES30.GL_FLOAT, false, 0, quadUvBuffer)

            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)

            GLES30.glDisableVertexAttribArray(posAttribLoc)
            GLES30.glDisableVertexAttribArray(uvAttribLoc)
            GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
            GLES30.glUseProgram(0)

            EGL14.eglSwapBuffers(eglDisplay, targetSurface)
        } ?: false
        if (!swapped) return null

        val reader = imageReader ?: return null
        val image = runCatching { reader.acquireLatestImage() }.getOrNull() ?: return null
        val hwBuffer = image.hardwareBuffer
        if (hwBuffer == null) {
            val _ = runCatching { image.close() }
            return null
        }
        return AcquiredCameraFrame(
            image = image,
            hardwareBuffer = hwBuffer,
            width = safeW,
            height = safeH,
        )
    }

    /** Cleanly release the [ImageReader], GL resources, pbuffer surface, and EGL14 context. */
    fun destroy() {
        if (destroyed) return
        destroyed = true
        destroyImageReader()
        val _ = runCatching {
            val _ = withSurfaceContextUnchecked(pbufferSurface) {
                if (blitProgram != 0) {
                    GLES30.glDeleteProgram(blitProgram)
                }
                if (cameraTextureId != 0) {
                    GLES30.glDeleteTextures(1, intArrayOf(cameraTextureId), 0)
                }
            }
            if (EGL14.eglGetCurrentContext() == eglContext) {
                val _ = EGL14.eglMakeCurrent(
                    eglDisplay,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_CONTEXT,
                )
            }
            val _ = EGL14.eglDestroySurface(eglDisplay, pbufferSurface)
            val _ = EGL14.eglDestroyContext(eglDisplay, eglContext)
        }
    }

    private fun ensureImageReader(width: Int, height: Int): Boolean {
        if (imageReader != null &&
            readerEglSurface != EGL14.EGL_NO_SURFACE &&
            readerWidth == width &&
            readerHeight == height
        ) {
            return true
        }
        destroyImageReader()
        return runCatching {
            val reader = ImageReader.newInstance(
                width,
                height,
                PixelFormat.RGBA_8888,
                IMAGE_READER_MAX_IMAGES,
                HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_GPU_COLOR_OUTPUT,
            )
            val windowSurfaceAttribs = intArrayOf(EGL14.EGL_NONE)
            val eglSurf = EGL14.eglCreateWindowSurface(
                eglDisplay,
                eglConfig,
                reader.surface,
                windowSurfaceAttribs,
                0,
            )
            if (eglSurf == null || eglSurf == EGL14.EGL_NO_SURFACE) {
                reader.close()
                return@runCatching false
            }
            imageReader = reader
            readerEglSurface = eglSurf
            readerWidth = width
            readerHeight = height
            true
        }.getOrElse { err ->
            val _ = runCatching {
                Log.w(TAG, "Failed to allocate ARCore ImageReader (${width}x$height)", err)
            }
            destroyImageReader()
            false
        }
    }

    private fun destroyImageReader() {
        if (readerEglSurface != EGL14.EGL_NO_SURFACE) {
            val surfaceToDestroy = readerEglSurface
            readerEglSurface = EGL14.EGL_NO_SURFACE
            val _ = runCatching {
                if (EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW) == surfaceToDestroy ||
                    EGL14.eglGetCurrentSurface(EGL14.EGL_READ) == surfaceToDestroy
                ) {
                    val _ = EGL14.eglMakeCurrent(
                        eglDisplay,
                        EGL14.EGL_NO_SURFACE,
                        EGL14.EGL_NO_SURFACE,
                        EGL14.EGL_NO_CONTEXT,
                    )
                }
                val _ = EGL14.eglDestroySurface(eglDisplay, surfaceToDestroy)
            }
        }
        imageReader?.let { reader ->
            val _ = runCatching { reader.close() }
        }
        imageReader = null
        readerWidth = 0
        readerHeight = 0
    }

    private fun <T> withSurfaceContext(surface: EGLSurface, block: () -> T): T? {
        if (destroyed) return null
        return withSurfaceContextUnchecked(surface, block)
    }

    private fun <T> withSurfaceContextUnchecked(surface: EGLSurface, block: () -> T): T? {
        val prevDisplay = EGL14.eglGetCurrentDisplay()
        val prevDrawSurface = EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW)
        val prevReadSurface = EGL14.eglGetCurrentSurface(EGL14.EGL_READ)
        val prevContext = EGL14.eglGetCurrentContext()
        val alreadyCurrent =
            prevDisplay == eglDisplay &&
                prevContext == eglContext &&
                prevDrawSurface == surface &&
                prevReadSurface == surface
        if (!alreadyCurrent && !EGL14.eglMakeCurrent(eglDisplay, surface, surface, eglContext)) {
            return null
        }
        return try {
            block()
        } finally {
            if (!alreadyCurrent) {
                val restoreDisplay = if (prevDisplay != null && prevDisplay != EGL14.EGL_NO_DISPLAY) {
                    prevDisplay
                } else {
                    eglDisplay
                }
                if (prevContext != null && prevContext != EGL14.EGL_NO_CONTEXT) {
                    val _ = EGL14.eglMakeCurrent(restoreDisplay, prevDrawSurface, prevReadSurface, prevContext)
                } else {
                    val _ = EGL14.eglMakeCurrent(
                        eglDisplay,
                        EGL14.EGL_NO_SURFACE,
                        EGL14.EGL_NO_SURFACE,
                        EGL14.EGL_NO_CONTEXT,
                    )
                }
            }
        }
    }

    companion object {
        private const val TAG = "ArCoreEglCameraBridge"
        private const val IMAGE_READER_MAX_IMAGES = 3
        private const val MIN_READER_DIM = 64
        private const val MAX_READER_DIM = 2048

        private val QUAD_POSITIONS = floatArrayOf(
            -1f,
            -1f,
            1f,
            -1f,
            -1f,
            1f,
            1f,
            1f,
        )
        private val QUAD_UVS = floatArrayOf(
            0f,
            0f,
            1f,
            0f,
            0f,
            1f,
            1f,
            1f,
        )

        private const val VERTEX_SHADER_ESSL3 = """#version 300 es
in vec2 aPosition;
in vec2 aTexCoord;
out vec2 vTexCoord;
void main() {
    vTexCoord = aTexCoord;
    gl_Position = vec4(aPosition, 0.0, 1.0);
}
"""

        private const val FRAGMENT_SHADER_ESSL3 = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision mediump float;
uniform samplerExternalOES uCameraTex;
in vec2 vTexCoord;
out vec4 fragColor;
void main() {
    fragColor = vec4(texture(uCameraTex, vTexCoord).rgb, 1.0);
}
"""

        private const val VERTEX_SHADER_ESSL1 = """
attribute vec2 aPosition;
attribute vec2 aTexCoord;
varying vec2 vTexCoord;
void main() {
    vTexCoord = aTexCoord;
    gl_Position = vec4(aPosition, 0.0, 1.0);
}
"""

        private const val FRAGMENT_SHADER_ESSL1 = """
#extension GL_OES_EGL_image_external : require
precision mediump float;
uniform samplerExternalOES uCameraTex;
varying vec2 vTexCoord;
void main() {
    gl_FragColor = vec4(texture2D(uCameraTex, vTexCoord).rgb, 1.0);
}
"""

        /**
         * Create a standalone offscreen EGL14 OpenGL ES 3.0 bridge with a 1x1 pbuffer surface,
         * allocated external OES camera texture, and compiled OES blit program. Returns `null`
         * cleanly if EGL14 or GLES30 is unavailable (e.g., headless tests or unsupported drivers).
         */
        fun createOrNull(): ArCoreEglCameraBridge? = runCatching {
            val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (display == null || display == EGL14.EGL_NO_DISPLAY) return null
            val version = IntArray(2)
            if (!EGL14.eglInitialize(display, version, 0, version, 1)) return null

            val configAttribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT or EGL14.EGL_WINDOW_BIT,
                EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            if (!EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0) ||
                numConfigs[0] <= 0
            ) {
                return null
            }
            val config = configs[0] ?: return null

            val contextAttribs = intArrayOf(
                EGL14.EGL_CONTEXT_CLIENT_VERSION,
                3,
                EGL14.EGL_NONE,
            )
            val context = EGL14.eglCreateContext(
                display,
                config,
                EGL14.EGL_NO_CONTEXT,
                contextAttribs,
                0,
            )
            if (context == null || context == EGL14.EGL_NO_CONTEXT) return null

            val pbufferAttribs = intArrayOf(
                EGL14.EGL_WIDTH,
                1,
                EGL14.EGL_HEIGHT,
                1,
                EGL14.EGL_NONE,
            )
            val pbuffer = EGL14.eglCreatePbufferSurface(display, config, pbufferAttribs, 0)
            if (pbuffer == null || pbuffer == EGL14.EGL_NO_SURFACE) {
                val _ = EGL14.eglDestroyContext(display, context)
                return null
            }

            val prevDisplay = EGL14.eglGetCurrentDisplay()
            val prevDraw = EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW)
            val prevRead = EGL14.eglGetCurrentSurface(EGL14.EGL_READ)
            val prevCtx = EGL14.eglGetCurrentContext()
            if (!EGL14.eglMakeCurrent(display, pbuffer, pbuffer, context)) {
                val _ = EGL14.eglDestroySurface(display, pbuffer)
                val _ = EGL14.eglDestroyContext(display, context)
                return null
            }

            var texId = 0
            var program = 0
            var posLoc = -1
            var uvLoc = -1
            var texLoc = -1
            try {
                val texIds = IntArray(1)
                GLES30.glGenTextures(1, texIds, 0)
                texId = texIds[0]
                if (texId != 0) {
                    GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
                    GLES30.glTexParameteri(
                        GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                        GLES30.GL_TEXTURE_MIN_FILTER,
                        GLES30.GL_LINEAR,
                    )
                    GLES30.glTexParameteri(
                        GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                        GLES30.GL_TEXTURE_MAG_FILTER,
                        GLES30.GL_LINEAR,
                    )
                    GLES30.glTexParameteri(
                        GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                        GLES30.GL_TEXTURE_WRAP_S,
                        GLES30.GL_CLAMP_TO_EDGE,
                    )
                    GLES30.glTexParameteri(
                        GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                        GLES30.GL_TEXTURE_WRAP_T,
                        GLES30.GL_CLAMP_TO_EDGE,
                    )
                    GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)

                    program = linkBlitProgram(VERTEX_SHADER_ESSL3, FRAGMENT_SHADER_ESSL3)
                    if (program == 0) {
                        program = linkBlitProgram(VERTEX_SHADER_ESSL1, FRAGMENT_SHADER_ESSL1)
                    }
                    if (program != 0) {
                        posLoc = GLES30.glGetAttribLocation(program, "aPosition")
                        uvLoc = GLES30.glGetAttribLocation(program, "aTexCoord")
                        texLoc = GLES30.glGetUniformLocation(program, "uCameraTex")
                    }
                }
            } finally {
                val restoreDisplay = if (prevDisplay != null && prevDisplay != EGL14.EGL_NO_DISPLAY) {
                    prevDisplay
                } else {
                    display
                }
                if (prevCtx != null && prevCtx != EGL14.EGL_NO_CONTEXT) {
                    val _ = EGL14.eglMakeCurrent(restoreDisplay, prevDraw, prevRead, prevCtx)
                } else {
                    val _ = EGL14.eglMakeCurrent(
                        display,
                        EGL14.EGL_NO_SURFACE,
                        EGL14.EGL_NO_SURFACE,
                        EGL14.EGL_NO_CONTEXT,
                    )
                }
            }

            if (texId == 0 || program == 0 || posLoc < 0 || uvLoc < 0) {
                val _ = runCatching {
                    if (EGL14.eglMakeCurrent(display, pbuffer, pbuffer, context)) {
                        if (program != 0) GLES30.glDeleteProgram(program)
                        if (texId != 0) GLES30.glDeleteTextures(1, intArrayOf(texId), 0)
                        val _ = EGL14.eglMakeCurrent(
                            display,
                            EGL14.EGL_NO_SURFACE,
                            EGL14.EGL_NO_SURFACE,
                            EGL14.EGL_NO_CONTEXT,
                        )
                    }
                    val _ = EGL14.eglDestroySurface(display, pbuffer)
                    val _ = EGL14.eglDestroyContext(display, context)
                }
                return null
            }

            ArCoreEglCameraBridge(
                eglDisplay = display,
                eglConfig = config,
                eglContext = context,
                pbufferSurface = pbuffer,
                cameraTextureId = texId,
                blitProgram = program,
                posAttribLoc = posLoc,
                uvAttribLoc = uvLoc,
                texUniformLoc = texLoc,
            )
        }.getOrElse { err ->
            val _ = runCatching { Log.w(TAG, "Unable to initialize offscreen EGL14 ARCore camera bridge", err) }
            null
        }

        private fun linkBlitProgram(vertexSrc: String, fragmentSrc: String): Int {
            val vs = compileShader(GLES30.GL_VERTEX_SHADER, vertexSrc)
            if (vs == 0) return 0
            val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fragmentSrc)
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
                GLES30.glDeleteProgram(program)
                return 0
            }
            return program
        }

        private fun compileShader(type: Int, src: String): Int {
            val shader = GLES30.glCreateShader(type)
            if (shader == 0) return 0
            GLES30.glShaderSource(shader, src)
            GLES30.glCompileShader(shader)
            val status = IntArray(1)
            GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
            if (status[0] == 0) {
                GLES30.glDeleteShader(shader)
                return 0
            }
            return shader
        }
    }
}
