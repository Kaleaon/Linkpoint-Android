package app.linkpoint.viewer.world

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLES30
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/** Result of an offscreen EGL/GLES operation performed by [EglOesOffscreenBlitter]. */
sealed interface EglBlitResult {
    data object Success : EglBlitResult

    data class Failure(
        val code: String,
        val detail: String,
        val eglError: Int = EGL14.EGL_SUCCESS,
    ) : EglBlitResult

    val isSuccess: Boolean get() = this is Success
}

/**
 * Shared offscreen EGL 1.4 and GLES 2.0/3.0 external-OES fullscreen-quad blitter.
 *
 * All methods must run exclusively on the caller's dedicated EGL `HandlerThread` (no internal
 * locking). When [useTexMatrix] is `true`, the vertex shader applies `uniform mat4 uTexMatrix`;
 * otherwise it samples directly with `vUv = aPosition * 0.5 + 0.5`.
 */
class EglOesOffscreenBlitter(
    val useTexMatrix: Boolean,
) {
    private var eglDisplay: EGLDisplay? = EGL14.EGL_NO_DISPLAY
    private var eglConfig: EGLConfig? = null
    private var eglContext: EGLContext? = EGL14.EGL_NO_CONTEXT
    private var pbufferSurface: EGLSurface? = EGL14.EGL_NO_SURFACE
    private var windowSurface: EGLSurface? = EGL14.EGL_NO_SURFACE
    private var quadVertexBuffer: FloatBuffer? = null

    /** Allocated `GL_TEXTURE_EXTERNAL_OES` texture ID, or `0` when unallocated or destroyed. */
    var oesTextureId: Int = 0
        private set

    internal var blitProgram: Int = 0
        private set
    internal var blitPositionLoc: Int = -1
        private set
    internal var blitTexLoc: Int = -1
        private set
    internal var blitTexMatrixLoc: Int = -1
        private set

    val hasWindowSurface: Boolean get() = isValidSurface(windowSurface)
    val hasQuadVertexBuffer: Boolean get() = quadVertexBuffer != null
    val isPipelineReady: Boolean get() = isValidSurface(windowSurface) && blitProgram != 0 && oesTextureId > 0 && quadVertexBuffer != null
    internal val hasEglDisplay: Boolean get() = isValidDisplay(eglDisplay)
    internal val hasEglContext: Boolean get() = isValidContext(eglContext)
    internal val hasPbufferSurface: Boolean get() = isValidSurface(pbufferSurface)

    /** Initializes `EGL_DEFAULT_DISPLAY`, creates a GLES 3 (or GLES 2 fallback) context and 1x1 pbuffer. */
    fun createContext(): Boolean {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (!isValidDisplay(display)) return false
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) return false
        eglDisplay = display

        val configAttribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        if (!EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0) || numConfigs[0] <= 0) {
            return false
        }
        val chosenConfig = configs[0] ?: return false
        eglConfig = chosenConfig

        val gles3Attribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
        var ctx = EGL14.eglCreateContext(display, chosenConfig, EGL14.EGL_NO_CONTEXT, gles3Attribs, 0)
        if (!isValidContext(ctx)) {
            val gles2Attribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            ctx = EGL14.eglCreateContext(display, chosenConfig, EGL14.EGL_NO_CONTEXT, gles2Attribs, 0)
        }
        if (!isValidContext(ctx)) return false
        eglContext = ctx

        val pbufferAttribs = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
        val pbuf = EGL14.eglCreatePbufferSurface(display, chosenConfig, pbufferAttribs, 0)
        if (!isValidSurface(pbuf)) return false
        pbufferSurface = pbuf
        return makeSurfaceCurrent(pbuf)
    }

    /** Allocates and configures the `GL_TEXTURE_EXTERNAL_OES` texture on the active EGL context. */
    fun allocateOesTexture(): Boolean {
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

    /** Compiles and links the GLES 2.0 OES blit program and allocates the fullscreen-quad buffer. */
    fun compileBlitProgram(): Boolean {
        val vertexShader = compileShader(GLES20.GL_VERTEX_SHADER, vertexShaderSource(useTexMatrix))
        if (vertexShader == 0) return false
        val fragmentShader = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentShaderSource())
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
        blitTexLoc = GLES20.glGetUniformLocation(program, "uExternalOes")
        blitTexMatrixLoc = if (useTexMatrix) GLES20.glGetUniformLocation(program, "uTexMatrix") else -1
        quadVertexBuffer = ByteBuffer.allocateDirect(FULLSCREEN_QUAD_POSITIONS.size * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
                val _ = put(FULLSCREEN_QUAD_POSITIONS)
                val _ = position(0)
            }
        return blitPositionLoc >= 0 && blitTexLoc >= 0 && (!useTexMatrix || blitTexMatrixLoc >= 0)
    }

    /** Detaches any prior window surface, creates a window surface for [surface], and makes it current. */
    fun attachWindowSurface(surface: Surface): Boolean {
        detachWindowSurface()
        val display = eglDisplay
        val config = eglConfig ?: return false
        if (!isValidDisplay(display)) return false
        val winSurf = EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
        if (!isValidSurface(winSurf)) return false
        if (!makeSurfaceCurrent(winSurf)) {
            val _ = EGL14.eglDestroySurface(display, winSurf)
            return false
        }
        windowSurface = winSurf
        return true
    }

    /** Switches context off the active window surface and destroys it. Safe when detached. */
    fun detachWindowSurface() {
        val display = eglDisplay
        val winSurf = windowSurface
        if (isValidSurface(winSurf) && isValidDisplay(display)) {
            val pbuf = pbufferSurface
            val ctx = eglContext
            if (isValidSurface(pbuf) && isValidContext(ctx)) {
                val _ = EGL14.eglMakeCurrent(display, pbuf, pbuf, ctx)
            } else {
                unbindCurrent(display)
            }
            val _ = EGL14.eglDestroySurface(display, winSurf)
            windowSurface = EGL14.EGL_NO_SURFACE
        }
    }

    /** Makes the active window surface current if attached, otherwise the 1x1 pbuffer surface. */
    fun makeCurrent(): Boolean = makeSurfaceCurrent(windowSurface.takeIf { isValidSurface(it) } ?: pbufferSurface)

    /** Makes the attached window surface current, returning structured EGL error details on failure. */
    fun makeWindowCurrent(): EglBlitResult {
        if (makeSurfaceCurrent(windowSurface)) return EglBlitResult.Success
        val err = EGL14.eglGetError()
        return EglBlitResult.Failure(ERROR_EGL_MAKE_CURRENT_FAILED, "eglMakeCurrent failed (eglError=0x${Integer.toHexString(err)})", err)
    }

    /** Draws the fullscreen OES quad at `[width] x [height]` and calls `eglSwapBuffers`. */
    fun blitAndSwap(width: Int, height: Int, texMatrix: FloatArray? = null): EglBlitResult {
        val quad = quadVertexBuffer ?: return EglBlitResult.Failure(ERROR_BLIT_QUAD_MISSING, "Fullscreen quad vertex buffer is unavailable")
        val display = eglDisplay
        val winSurf = windowSurface
        if (!isValidDisplay(display) || !isValidSurface(winSurf) || blitProgram == 0 || oesTextureId <= 0) {
            return EglBlitResult.Failure(ERROR_EGL_PIPELINE_NOT_READY, "Offscreen EGL blit pipeline is not initialized")
        }
        validateBlitParameters(width, height, useTexMatrix, texMatrix)?.let {
            return EglBlitResult.Failure(ERROR_BLIT_INVALID_PARAMETERS, it)
        }

        GLES20.glViewport(0, 0, width, height)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glUseProgram(blitProgram)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
        GLES20.glUniform1i(blitTexLoc, 0)
        if (useTexMatrix && texMatrix != null) GLES20.glUniformMatrix4fv(blitTexMatrixLoc, 1, false, texMatrix, 0)
        val _ = quad.position(0)
        GLES20.glEnableVertexAttribArray(blitPositionLoc)
        GLES20.glVertexAttribPointer(blitPositionLoc, 2, GLES20.GL_FLOAT, false, 0, quad)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(blitPositionLoc)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
        GLES20.glUseProgram(0)

        if (!EGL14.eglSwapBuffers(display, winSurf)) {
            val err = EGL14.eglGetError()
            return EglBlitResult.Failure(ERROR_EGL_SWAP_BUFFERS_FAILED, "eglSwapBuffers failed (eglError=0x${Integer.toHexString(err)})", err)
        }
        return EglBlitResult.Success
    }

    /** Deterministically releases GL and EGL resources without terminating `EGL_DEFAULT_DISPLAY`. Idempotent. */
    fun destroy() {
        val display = eglDisplay
        val ctx = eglContext
        val pbuf = pbufferSurface
        val hasContext = isValidDisplay(display) && isValidContext(ctx)
        if (hasContext && isValidSurface(pbuf)) {
            val _ = EGL14.eglMakeCurrent(display, pbuf, pbuf, ctx)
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
        detachWindowSurface()
        if (isValidDisplay(display)) {
            unbindCurrent(display)
            if (isValidSurface(pbuf)) {
                val _ = EGL14.eglDestroySurface(display, pbuf)
                pbufferSurface = EGL14.EGL_NO_SURFACE
            }
            if (isValidContext(ctx)) {
                val _ = EGL14.eglDestroyContext(display, ctx)
                eglContext = EGL14.EGL_NO_CONTEXT
            }
            // Do not call eglTerminate on EGL_DEFAULT_DISPLAY because it is process-shared.
            eglDisplay = EGL14.EGL_NO_DISPLAY
        }
        eglConfig = null
        quadVertexBuffer = null
    }

    private fun makeSurfaceCurrent(surface: EGLSurface?): Boolean {
        val display = eglDisplay
        val ctx = eglContext
        if (!isValidDisplay(display) || !isValidContext(ctx) || !isValidSurface(surface)) return false
        return EGL14.eglMakeCurrent(display, surface, surface, ctx)
    }

    private fun unbindCurrent(display: EGLDisplay?) {
        val _ = EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
    }

    private fun isValidDisplay(display: EGLDisplay?): Boolean = display != null && display != EGL14.EGL_NO_DISPLAY

    private fun isValidContext(context: EGLContext?): Boolean = context != null && context != EGL14.EGL_NO_CONTEXT

    private fun isValidSurface(surface: EGLSurface?): Boolean = surface != null && surface != EGL14.EGL_NO_SURFACE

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

    companion object {
        const val ERROR_BLIT_QUAD_MISSING = "BLIT_QUAD_MISSING"
        const val ERROR_EGL_PIPELINE_NOT_READY = "EGL_PIPELINE_NOT_READY"
        const val ERROR_EGL_MAKE_CURRENT_FAILED = "EGL_MAKE_CURRENT_FAILED"
        const val ERROR_EGL_SWAP_BUFFERS_FAILED = "EGL_SWAP_BUFFERS_FAILED"
        const val ERROR_BLIT_INVALID_PARAMETERS = "BLIT_INVALID_PARAMETERS"

        private val FULLSCREEN_QUAD_POSITIONS = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)

        private const val BLIT_VERTEX_SHADER_WITH_MATRIX =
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

        private const val BLIT_VERTEX_SHADER_DIRECT =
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
            uniform samplerExternalOES uExternalOes;
            varying vec2 vUv;
            void main() {
                gl_FragColor = texture2D(uExternalOes, vUv);
            }
            """

        /** Returns the GLES 2.0 vertex shader source for [useTexMatrix]. */
        fun vertexShaderSource(useTexMatrix: Boolean): String = if (useTexMatrix) BLIT_VERTEX_SHADER_WITH_MATRIX else BLIT_VERTEX_SHADER_DIRECT

        /** Returns the GLES 2.0 external-OES fragment shader source. */
        fun fragmentShaderSource(): String = BLIT_FRAGMENT_SHADER

        /** Validates viewport dimensions and transform matrix requirements for [blitAndSwap]. */
        fun validateBlitParameters(
            width: Int,
            height: Int,
            useTexMatrix: Boolean,
            texMatrix: FloatArray?,
        ): String? = when {
            width <= 0 || height <= 0 -> "Blit viewport dimensions must be positive (${width}x$height)"

            useTexMatrix && texMatrix == null -> "4x4 texture transform matrix is required when useTexMatrix=true"

            useTexMatrix && texMatrix != null && texMatrix.size < 16 ->
                "Texture transform matrix must have at least 16 elements (got ${texMatrix.size})"

            else -> null
        }
    }
}
