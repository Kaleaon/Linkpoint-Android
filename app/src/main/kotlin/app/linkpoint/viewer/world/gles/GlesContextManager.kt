package app.linkpoint.viewer.world.gles

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLES30
import android.view.Surface
import app.linkpoint.core.image.TextureCompressionProfile
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.viewer.world.shared.TextureColorSpace

/** Typed outcome of an EGL make-current or swap-buffers operation. */
internal enum class GlesEglStatus {
    OK,
    CONTEXT_LOST,
    SURFACE_ERROR,
    NOT_READY,
}

/** Pure-JVM helper classifying EGL call results and distinguishing `EGL_CONTEXT_LOST`. */
internal object GlesEglErrorPolicy {
    const val EGL_SUCCESS: Int = 0x3000
    const val EGL_CONTEXT_LOST: Int = 0x300E

    fun classify(succeeded: Boolean, eglError: Int): GlesEglStatus = when {
        succeeded -> GlesEglStatus.OK
        eglError == EGL_CONTEXT_LOST -> GlesEglStatus.CONTEXT_LOST
        else -> GlesEglStatus.SURFACE_ERROR
    }

    /**
     * Pure-JVM coordinator for attaching a window surface and propagating [GlesEglStatus],
     * detaching the newly created surface if `makeCurrentWindow` fails.
     */
    inline fun attachWindowSurface(
        ensureReady: () -> Boolean,
        detachCurrent: () -> Unit,
        createWindowSurface: () -> GlesEglStatus,
        makeCurrentWindow: () -> GlesEglStatus,
        onAttached: () -> Unit,
    ): GlesEglStatus {
        if (!ensureReady()) return GlesEglStatus.NOT_READY
        detachCurrent()
        val createStatus = createWindowSurface()
        if (createStatus != GlesEglStatus.OK) return createStatus
        val makeCurrentStatus = makeCurrentWindow()
        if (makeCurrentStatus != GlesEglStatus.OK) {
            detachCurrent()
            return makeCurrentStatus
        }
        onAttached()
        return GlesEglStatus.OK
    }

    /**
     * Pure-JVM coordinator for recovering from a transient window surface error
     * (`EGL_BAD_SURFACE` / `EGL_BAD_NATIVE_WINDOW`): resets pacing state, detaches the broken
     * window surface while preserving the EGL context on the 1x1 pbuffer, and attempts a single
     * immediate re-attachment when a valid [Surface] is available.
     *
     * If the surface is invalid or immediate re-attachment fails with a non-context-loss error,
     * the window surface stays detached so subsequent frames wait cleanly for `surfaceCreated` /
     * `surfaceChanged` without spinning in a tight retry loop.
     */
    inline fun recoverWindowSurface(
        destroyed: Boolean,
        hasValidSurface: Boolean,
        resetPacing: () -> Unit,
        detachWindowSurface: () -> Unit,
        attachWindowSurface: () -> GlesEglStatus,
        onRecovered: () -> Unit,
        onContextLost: () -> Unit,
        onAttachFailed: (GlesEglStatus) -> Unit = {},
    ): GlesEglStatus {
        if (destroyed) return GlesEglStatus.NOT_READY
        resetPacing()
        detachWindowSurface()
        if (!hasValidSurface) return GlesEglStatus.NOT_READY
        return when (val status = attachWindowSurface()) {
            GlesEglStatus.OK -> {
                onRecovered()
                GlesEglStatus.OK
            }

            GlesEglStatus.CONTEXT_LOST -> {
                onContextLost()
                GlesEglStatus.CONTEXT_LOST
            }

            GlesEglStatus.SURFACE_ERROR, GlesEglStatus.NOT_READY -> {
                onAttachFailed(status)
                status
            }
        }
    }
}

/**
 * Pure-JVM helper for selecting the active OpenGL ES feature tier and reporting the
 * user-facing engine badge label.
 */
internal object GlesVersionPolicy {
    const val EGL_OPENGL_ES3_BIT_KHR: Int = 0x0040
    const val EXT_ELEMENT_INDEX_UINT: String = "GL_OES_element_index_uint"
    const val EXT_DISJOINT_TIMER_QUERY: String = "GL_EXT_disjoint_timer_query"

    fun engineLabel(majorVersion: Int): String = when {
        majorVersion >= 3 -> "GLES 3.0"
        else -> "GLES 2.0"
    }

    fun supportsGpuSkinning(majorVersion: Int, maxVertexUniformVectors: Int): Boolean = majorVersion >= 3 && maxVertexUniformVectors >= 256

    fun supportsGpuTimerQuery(majorVersion: Int, extensions: String?): Boolean = majorVersion >= 3 && hasExtension(extensions, EXT_DISJOINT_TIMER_QUERY)

    fun hasExtension(extensions: String?, extensionName: String): Boolean {
        if (extensions.isNullOrEmpty() || extensionName.isEmpty()) return false
        return extensions
            .split(' ', '\t', '\n', '\r')
            .any { it == extensionName }
    }

    fun supportsUintIndices(majorVersion: Int, extensions: String?): Boolean = majorVersion >= 3 || hasExtension(extensions, EXT_ELEMENT_INDEX_UINT)
}

/**
 * Pure-JVM policy for probing `GL_EXT_texture_filter_anisotropic` and clamping requested
 * anisotropy levels to the device's reported `GL_MAX_TEXTURE_MAX_ANISOTROPY_EXT` ceiling.
 */
internal object GlesAnisotropyPolicy {
    const val EXT_TEXTURE_FILTER_ANISOTROPIC: String = "GL_EXT_texture_filter_anisotropic"
    const val GL_TEXTURE_MAX_ANISOTROPY_EXT: Int = 0x84FE
    const val GL_MAX_TEXTURE_MAX_ANISOTROPY_EXT: Int = 0x84FF
    const val DEFAULT_MAX_ANISOTROPY: Float = 1.0f

    fun supportsAnisotropy(extensions: String?): Boolean = extensions
        ?.split(' ', '\t', '\n', '\r')
        ?.any { it == EXT_TEXTURE_FILTER_ANISOTROPIC } == true

    fun resolveHardwareMaxAnisotropy(
        extensions: String?,
        queryMaxAnisotropy: () -> Float,
    ): Float {
        if (!supportsAnisotropy(extensions)) return DEFAULT_MAX_ANISOTROPY
        val queried = queryMaxAnisotropy()
        if (!queried.isFinite() || queried <= DEFAULT_MAX_ANISOTROPY) return DEFAULT_MAX_ANISOTROPY
        return queried
    }

    /**
     * Clamp [requestedLevel] (e.g. `GraphicsPreset.anisotropyLevel` in `0f..8f`) to a valid
     * `GL_TEXTURE_MAX_ANISOTROPY_EXT` value in `[1.0f, maxHardwareAnisotropy]`.
     */
    fun clampAnisotropy(
        requestedLevel: Float,
        maxHardwareAnisotropy: Float,
    ): Float {
        val hwMax = if (maxHardwareAnisotropy.isFinite() && maxHardwareAnisotropy >= DEFAULT_MAX_ANISOTROPY) {
            maxHardwareAnisotropy
        } else {
            DEFAULT_MAX_ANISOTROPY
        }
        if (!requestedLevel.isFinite() || requestedLevel <= DEFAULT_MAX_ANISOTROPY) {
            return DEFAULT_MAX_ANISOTROPY
        }
        return requestedLevel.coerceIn(DEFAULT_MAX_ANISOTROPY, hwMax)
    }
}

/**
 * Pure-JVM policy for probing OpenGL ES hardware compressed texture support and mapping
 * [TexturePixelFormat] values to their OpenGL ES linear or hardware sRGB internal format enums.
 *
 * Priority order matches Filament (`GpuTextures.selectCompressionProfile`):
 * 1. `GL_KHR_texture_compression_astc_ldr` (`GL_COMPRESSED_RGBA_ASTC_4x4_KHR`, 1.0 B/px)
 * 2. OpenGL ES 3.0 mandatory `ETC2_RGB8` (0.5 B/px) + `ETC2_EAC_RGBA8` (1.0 B/px)
 * 3. `TextureCompressionProfile.UNCOMPRESSED` (`RGBA8`) fallback on legacy ES 2.0 devices.
 */
internal object GlesTextureCompressionPolicy {
    const val EXT_ASTC_LDR: String = "GL_KHR_texture_compression_astc_ldr"
    const val GL_RGBA: Int = 0x1908
    const val GL_RGBA8: Int = 0x8058
    const val GL_RG8: Int = 0x822B
    const val GL_SRGB8_ALPHA8: Int = 0x8C43
    const val GL_COMPRESSED_RGBA_ASTC_4x4_KHR: Int = 0x93B0
    const val GL_COMPRESSED_SRGB8_ALPHA8_ASTC_4x4_KHR: Int = 0x93D0
    const val GL_COMPRESSED_RGB8_ETC2: Int = 0x9274
    const val GL_COMPRESSED_SRGB8_ETC2: Int = 0x9275
    const val GL_COMPRESSED_RGBA8_ETC2_EAC: Int = 0x9278
    const val GL_COMPRESSED_SRGB8_ALPHA8_ETC2_EAC: Int = 0x9279

    fun selectCompressionProfile(
        glMajorVersion: Int,
        extensions: String?,
        compressedFormats: IntArray,
    ): TextureCompressionProfile {
        val hasAstcExt = extensions
            ?.split(' ', '\t', '\n', '\r')
            ?.any { it == EXT_ASTC_LDR } == true
        val hasAstcFmt = compressedFormats.any { it == GL_COMPRESSED_RGBA_ASTC_4x4_KHR }
        if (hasAstcExt || hasAstcFmt) {
            return TextureCompressionProfile(
                opaqueFormat = TexturePixelFormat.ASTC_4X4,
                alphaFormat = TexturePixelFormat.ASTC_4X4,
            )
        }
        val isEs3 = glMajorVersion >= 3
        val hasEtc2Rgb = isEs3 || compressedFormats.any { it == GL_COMPRESSED_RGB8_ETC2 }
        val hasEtc2Rgba = isEs3 || compressedFormats.any { it == GL_COMPRESSED_RGBA8_ETC2_EAC }
        val opaque = when {
            hasEtc2Rgb -> TexturePixelFormat.ETC2_RGB8
            hasEtc2Rgba -> TexturePixelFormat.ETC2_EAC_RGBA8
            else -> TexturePixelFormat.RGBA8
        }
        val alpha = if (hasEtc2Rgba) TexturePixelFormat.ETC2_EAC_RGBA8 else TexturePixelFormat.RGBA8
        return TextureCompressionProfile(opaqueFormat = opaque, alphaFormat = alpha)
    }

    fun glCompressedInternalFormat(
        format: TexturePixelFormat,
        colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
        isEs3: Boolean = true,
    ): Int? {
        val useSrgb = isEs3 && colorSpace == TextureColorSpace.SRGB
        return when (format) {
            TexturePixelFormat.ASTC_4X4 ->
                if (useSrgb) GL_COMPRESSED_SRGB8_ALPHA8_ASTC_4x4_KHR else GL_COMPRESSED_RGBA_ASTC_4x4_KHR

            TexturePixelFormat.ETC2_RGB8 ->
                if (useSrgb) GL_COMPRESSED_SRGB8_ETC2 else GL_COMPRESSED_RGB8_ETC2

            TexturePixelFormat.ETC2_EAC_RGBA8 ->
                if (useSrgb) GL_COMPRESSED_SRGB8_ALPHA8_ETC2_EAC else GL_COMPRESSED_RGBA8_ETC2_EAC

            TexturePixelFormat.RGBA8, TexturePixelFormat.RG8 -> null
        }
    }

    /**
     * Map any [TexturePixelFormat] to its OpenGL ES internal format enum for [colorSpace] and
     * [isEs3]. Hardware sRGB formats are only selected for color formats on OpenGL ES 3.0; `RG8`
     * always stays linear on ES 3.0 and returns `null` on ES 2.0.
     */
    fun glInternalFormat(
        format: TexturePixelFormat,
        colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
        isEs3: Boolean = true,
    ): Int? {
        val useSrgb = isEs3 && colorSpace == TextureColorSpace.SRGB
        return when (format) {
            TexturePixelFormat.ASTC_4X4,
            TexturePixelFormat.ETC2_RGB8,
            TexturePixelFormat.ETC2_EAC_RGBA8,
            -> glCompressedInternalFormat(format, colorSpace, isEs3)

            TexturePixelFormat.RGBA8 -> when {
                useSrgb -> GL_SRGB8_ALPHA8
                isEs3 -> GL_RGBA8
                else -> GL_RGBA
            }

            TexturePixelFormat.RG8 -> if (isEs3) GL_RG8 else null
        }
    }
}

/**
 * Manages an [EGL14] display, OpenGL ES 3.0 (with automatic ES 2.0 fallback) context,
 * a persistent 1x1 offscreen pbuffer surface, and the active [Surface] window surface.
 *
 * Keeping a 1x1 pbuffer surface allows Linkpoint to detach the window [EGLSurface] when
 * [WorldSurfaceView] is hidden in the background (e.g., swapping to Chat/IM with background
 * retention enabled) without losing the [EGLContext], shader programs, VBOs, or GPU textures.
 */
internal class GlesContextManager {
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var config: EGLConfig? = null
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var pbufferSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var windowSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    var glMajorVersion: Int = 2
        private set
    val isEs3: Boolean get() = glMajorVersion >= 3
    val engineLabel: String get() = GlesVersionPolicy.engineLabel(glMajorVersion)

    var glVendor: String = "—"
        private set
    var glRenderer: String = "—"
        private set
    var glVersionString: String = "—"
        private set
    var maxTextureSize: Int = 2048
        private set
    var maxVertexUniformVectors: Int = 128
        private set
    var compressionProfile: TextureCompressionProfile = TextureCompressionProfile.UNCOMPRESSED
        private set
    var supportsUintIndices: Boolean = false
        private set
    var supportsAnisotropicFiltering: Boolean = false
        private set
    var maxTextureAnisotropy: Float = GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY
        private set
    var supportsPresentationTime: Boolean = false
        private set
    var supportsGpuTimerQuery: Boolean = false
        private set
    var appliedSwapInterval: Int = 0
        private set
    var lastError: String? = null
        private set

    val isInitialized: Boolean get() = context != EGL14.EGL_NO_CONTEXT && display != EGL14.EGL_NO_DISPLAY
    val hasWindowSurface: Boolean get() = windowSurface != EGL14.EGL_NO_SURFACE

    val supportsHardwareSkinning: Boolean
        get() = GlesVersionPolicy.supportsGpuSkinning(glMajorVersion, maxVertexUniformVectors)

    /**
     * Initialize EGL display, choose an RGBA8 + Depth24 (fallback Depth16) config, create an
     * OpenGL ES 3.0 context (falling back cleanly to ES 2.0), and bind the persistent 1x1 pbuffer.
     */
    fun initialize(): Boolean {
        if (isInitialized) return true
        lastError = null

        val dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (dpy == EGL14.EGL_NO_DISPLAY) {
            lastError = "eglGetDisplay returned EGL_NO_DISPLAY"
            return false
        }
        val major = IntArray(1)
        val minor = IntArray(1)
        if (!EGL14.eglInitialize(dpy, major, 0, minor, 0)) {
            lastError = "eglInitialize failed (0x${EGL14.eglGetError().toString(16)})"
            return false
        }
        display = dpy

        // Try OpenGL ES 3.0 first, then fall back to OpenGL ES 2.0.
        var chosenConfig = chooseConfig(dpy, preferEs3 = true)
        var ctx = chosenConfig?.let { createContext(dpy, it, clientVersion = 3) } ?: EGL14.EGL_NO_CONTEXT
        var activeMajor = 3
        if (ctx == EGL14.EGL_NO_CONTEXT) {
            chosenConfig = chooseConfig(dpy, preferEs3 = false)
            ctx = chosenConfig?.let { createContext(dpy, it, clientVersion = 2) } ?: EGL14.EGL_NO_CONTEXT
            activeMajor = 2
        }
        if (chosenConfig == null || ctx == EGL14.EGL_NO_CONTEXT) {
            lastError = "Failed to create EGL GLES 3.0 or 2.0 context (0x${EGL14.eglGetError().toString(16)})"
            destroy()
            return false
        }

        val pbufAttribs = intArrayOf(
            EGL14.EGL_WIDTH,
            1,
            EGL14.EGL_HEIGHT,
            1,
            EGL14.EGL_NONE,
        )
        val pbuf = EGL14.eglCreatePbufferSurface(dpy, chosenConfig, pbufAttribs, 0)
        if (pbuf == EGL14.EGL_NO_SURFACE) {
            lastError = "eglCreatePbufferSurface failed (0x${EGL14.eglGetError().toString(16)})"
            EGL14.eglDestroyContext(dpy, ctx)
            destroy()
            return false
        }

        config = chosenConfig
        context = ctx
        pbufferSurface = pbuf
        glMajorVersion = activeMajor

        if (!makeCurrentOffscreen()) {
            lastError = "eglMakeCurrent(pbuffer) failed (0x${EGL14.eglGetError().toString(16)})"
            destroy()
            return false
        }

        queryDriverCaps()
        return true
    }

    /** Attach a [Surface] from [android.view.SurfaceHolder] as the active swap target and return its EGL status. */
    fun attachWindowSurfaceStatus(surface: Surface): GlesEglStatus = GlesEglErrorPolicy.attachWindowSurface(
        ensureReady = { (isInitialized || initialize()) && config != null },
        detachCurrent = ::detachWindowSurface,
        createWindowSurface = {
            val cfg = config
            if (cfg == null) {
                GlesEglStatus.NOT_READY
            } else {
                val surfAttribs = intArrayOf(EGL14.EGL_NONE)
                val win = EGL14.eglCreateWindowSurface(display, cfg, surface, surfAttribs, 0)
                if (win == EGL14.EGL_NO_SURFACE) {
                    val err = EGL14.eglGetError()
                    lastError = "eglCreateWindowSurface failed (0x${err.toString(16)})"
                    GlesEglErrorPolicy.classify(succeeded = false, eglError = err)
                } else {
                    windowSurface = win
                    GlesEglStatus.OK
                }
            }
        },
        makeCurrentWindow = ::makeCurrentWindowStatus,
        onAttached = {
            appliedSwapInterval = 0
            val _ = setSwapInterval(1)
        },
    )

    /** Attach a [Surface] from [android.view.SurfaceHolder] as the active swap target. */
    fun attachWindowSurface(surface: Surface): Boolean = attachWindowSurfaceStatus(surface) == GlesEglStatus.OK

    /**
     * Release the window [EGLSurface] while keeping the [EGLContext] alive on the 1x1 pbuffer so
     * GL shaders, meshes, and textures survive tab switches / background retention.
     */
    fun detachWindowSurface() {
        if (display == EGL14.EGL_NO_DISPLAY) return
        if (pbufferSurface != EGL14.EGL_NO_SURFACE && context != EGL14.EGL_NO_CONTEXT) {
            EGL14.eglMakeCurrent(display, pbufferSurface, pbufferSurface, context)
        } else {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        }
        if (windowSurface != EGL14.EGL_NO_SURFACE) {
            EGL14.eglDestroySurface(display, windowSurface)
            windowSurface = EGL14.EGL_NO_SURFACE
        }
        appliedSwapInterval = 0
    }

    fun makeCurrentWindowStatus(): GlesEglStatus {
        if (!isInitialized || windowSurface == EGL14.EGL_NO_SURFACE) return GlesEglStatus.NOT_READY
        if (EGL14.eglMakeCurrent(display, windowSurface, windowSurface, context)) return GlesEglStatus.OK
        val err = EGL14.eglGetError()
        lastError = "eglMakeCurrent(window) failed (0x${err.toString(16)})"
        return GlesEglErrorPolicy.classify(succeeded = false, eglError = err)
    }

    fun makeCurrentOffscreenStatus(): GlesEglStatus {
        if (!isInitialized || pbufferSurface == EGL14.EGL_NO_SURFACE) return GlesEglStatus.NOT_READY
        if (EGL14.eglMakeCurrent(display, pbufferSurface, pbufferSurface, context)) return GlesEglStatus.OK
        val err = EGL14.eglGetError()
        lastError = "eglMakeCurrent(pbuffer) failed (0x${err.toString(16)})"
        return GlesEglErrorPolicy.classify(succeeded = false, eglError = err)
    }

    /**
     * Updates the active window surface's `EGL14.eglSwapInterval`, caching the last successfully
     * applied interval to avoid redundant EGL calls on every frame.
     */
    fun setSwapInterval(interval: Int): Boolean {
        val clamped = interval.coerceAtLeast(1)
        if (!isInitialized || windowSurface == EGL14.EGL_NO_SURFACE) return false
        if (appliedSwapInterval == clamped) return true
        val succeeded = EGL14.eglSwapInterval(display, clamped)
        if (succeeded) {
            appliedSwapInterval = clamped
        }
        return succeeded
    }

    fun swapBuffersStatus(presentationTimeNanos: Long? = null): GlesEglStatus {
        if (!isInitialized || windowSurface == EGL14.EGL_NO_SURFACE) return GlesEglStatus.NOT_READY
        if (presentationTimeNanos != null && presentationTimeNanos > 0L && supportsPresentationTime) {
            val _ = runCatching {
                EGLExt.eglPresentationTimeANDROID(display, windowSurface, presentationTimeNanos)
            }
        }
        if (EGL14.eglSwapBuffers(display, windowSurface)) return GlesEglStatus.OK
        val err = EGL14.eglGetError()
        lastError = "eglSwapBuffers failed (0x${err.toString(16)})"
        return GlesEglErrorPolicy.classify(succeeded = false, eglError = err)
    }

    fun makeCurrentWindow(): Boolean = makeCurrentWindowStatus() == GlesEglStatus.OK

    fun makeCurrentOffscreen(): Boolean = makeCurrentOffscreenStatus() == GlesEglStatus.OK

    fun swapBuffers(presentationTimeNanos: Long? = null): Boolean = swapBuffersStatus(presentationTimeNanos) == GlesEglStatus.OK

    fun destroy() {
        if (display != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (windowSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(display, windowSurface)
                windowSurface = EGL14.EGL_NO_SURFACE
            }
            if (pbufferSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(display, pbufferSurface)
                pbufferSurface = EGL14.EGL_NO_SURFACE
            }
            if (context != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroyContext(display, context)
                context = EGL14.EGL_NO_CONTEXT
            }
            EGL14.eglTerminate(display)
            display = EGL14.EGL_NO_DISPLAY
        }
        config = null
        compressionProfile = TextureCompressionProfile.UNCOMPRESSED
        supportsUintIndices = false
        supportsAnisotropicFiltering = false
        maxTextureAnisotropy = GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY
        supportsPresentationTime = false
        supportsGpuTimerQuery = false
        appliedSwapInterval = 0
    }

    private fun chooseConfig(dpy: EGLDisplay, preferEs3: Boolean): EGLConfig? {
        val renderableType = if (preferEs3) {
            GlesVersionPolicy.EGL_OPENGL_ES3_BIT_KHR
        } else {
            EGL14.EGL_OPENGL_ES2_BIT
        }
        val depthCandidates = intArrayOf(24, 16)
        for (depthBits in depthCandidates) {
            val attribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_DEPTH_SIZE, depthBits,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RENDERABLE_TYPE, renderableType,
                EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            if (EGL14.eglChooseConfig(dpy, attribs, 0, configs, 0, 1, numConfigs, 0) &&
                numConfigs[0] > 0 && configs[0] != null
            ) {
                return configs[0]
            }
        }
        return null
    }

    private fun createContext(dpy: EGLDisplay, cfg: EGLConfig, clientVersion: Int): EGLContext {
        val attribs = intArrayOf(
            EGL14.EGL_CONTEXT_CLIENT_VERSION,
            clientVersion,
            EGL14.EGL_NONE,
        )
        return EGL14.eglCreateContext(dpy, cfg, EGL14.EGL_NO_CONTEXT, attribs, 0)
    }

    private fun queryDriverCaps() {
        glVendor = GLES20.glGetString(GLES20.GL_VENDOR)?.trim().orEmpty().ifEmpty { "—" }
        glRenderer = GLES20.glGetString(GLES20.GL_RENDERER)?.trim().orEmpty().ifEmpty { "—" }
        glVersionString = GLES20.glGetString(GLES20.GL_VERSION)?.trim().orEmpty().ifEmpty { "—" }
        // Confirm the driver actually returned OpenGL ES 3.x when ES 3.0 was requested.
        if (glMajorVersion >= 3 && !glVersionString.contains("ES 3", ignoreCase = true)) {
            glMajorVersion = 2
        }
        val tmp = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, tmp, 0)
        if (tmp[0] > 0) maxTextureSize = tmp[0]
        GLES20.glGetIntegerv(GLES20.GL_MAX_VERTEX_UNIFORM_VECTORS, tmp, 0)
        if (tmp[0] > 0) maxVertexUniformVectors = tmp[0]
        val extensions = GLES20.glGetString(GLES20.GL_EXTENSIONS)
        supportsUintIndices = GlesVersionPolicy.supportsUintIndices(glMajorVersion, extensions)
        tmp[0] = 0
        GLES20.glGetIntegerv(GLES20.GL_NUM_COMPRESSED_TEXTURE_FORMATS, tmp, 0)
        val numCompressed = tmp[0].coerceAtLeast(0)
        val compressedFormats = if (numCompressed > 0) {
            IntArray(numCompressed).also { formats ->
                GLES20.glGetIntegerv(GLES20.GL_COMPRESSED_TEXTURE_FORMATS, formats, 0)
            }
        } else {
            IntArray(0)
        }
        compressionProfile = GlesTextureCompressionPolicy.selectCompressionProfile(
            glMajorVersion = glMajorVersion,
            extensions = extensions,
            compressedFormats = compressedFormats,
        )
        supportsAnisotropicFiltering = GlesAnisotropyPolicy.supportsAnisotropy(extensions)
        maxTextureAnisotropy = GlesAnisotropyPolicy.resolveHardwareMaxAnisotropy(extensions) {
            val maxAniso = FloatArray(1)
            GLES20.glGetFloatv(GlesAnisotropyPolicy.GL_MAX_TEXTURE_MAX_ANISOTROPY_EXT, maxAniso, 0)
            maxAniso[0]
        }
        val eglExtensions = if (display != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglQueryString(display, EGL14.EGL_EXTENSIONS)
        } else {
            null
        }
        supportsPresentationTime = GlesPresentationPacingPolicy.supportsPresentationTime(eglExtensions)
        supportsGpuTimerQuery = GlesVersionPolicy.supportsGpuTimerQuery(glMajorVersion, extensions)
    }
}

/**
 * Bounded, zero-allocation non-blocking OpenGL ES GPU timer query tracker using
 * `GL_EXT_disjoint_timer_query` (`GL_TIME_ELAPSED_EXT`).
 *
 * Uses a pre-allocated ring of OpenGL query objects (`GLES30.glGenQueries`) and non-blocking
 * `GLES30.glGetQueryObjectuiv(GL_QUERY_RESULT_AVAILABLE_EXT)` polling so the render thread never
 * stalls waiting for GPU completion. Checks `GL_GPU_DISJOINT_EXT` before accepting samples and
 * discards disjoint measurements while still reclaiming completed query slots.
 */
internal class GlesGpuTimerTracker(
    maxSlots: Int = DEFAULT_MAX_SLOTS,
    private val genQueries: (Int, IntArray) -> Unit,
    private val deleteQueries: (Int, IntArray) -> Unit,
    private val beginQuery: (Int) -> Unit,
    private val endQuery: () -> Unit,
    private val isQueryResultAvailable: (Int) -> Boolean,
    private val getQueryResultNanos: (Int) -> Long,
    private val checkAndClearDisjoint: () -> Boolean,
) {
    private val slotCount: Int = maxSlots.coerceIn(2, MAX_SLOTS)
    private val queryIds = IntArray(slotCount)
    private val inFlight = BooleanArray(slotCount)
    private val submittedSeq = LongArray(slotCount)
    private var nextSeq: Long = 1L
    private var latestCompletedSeq: Long = 0L
    private var initialized: Boolean = false
    private var supported: Boolean = false
    private var nextSlot: Int = 0
    private var activeSlot: Int = -1

    val isSupported: Boolean
        get() = supported && initialized

    var lastCompletedGpuDurationNanos: Long = 0L
        private set

    val inFlightQueryCount: Int
        get() {
            var count = 0
            for (i in 0 until slotCount) {
                if (inFlight[i]) count++
            }
            return count
        }

    /**
     * Initializes the bounded query ring when [timerQuerySupported] is `true`, or disables GPU
     * timer tracking cleanly (reporting [isSupported] `== false` and `0L`) when unavailable.
     */
    fun initialize(timerQuerySupported: Boolean) {
        if (!timerQuerySupported) {
            supported = false
            initialized = false
            activeSlot = -1
            lastCompletedGpuDurationNanos = 0L
            return
        }
        if (initialized) return
        try {
            genQueries(slotCount, queryIds)
            var allValid = true
            for (i in 0 until slotCount) {
                if (queryIds[i] == 0) {
                    allValid = false
                    break
                }
            }
            if (!allValid) {
                deleteValidQueries()
                resetAfterContextLoss()
                return
            }
            val _ = checkAndClearDisjoint()
            for (i in 0 until slotCount) {
                inFlight[i] = false
                submittedSeq[i] = 0L
            }
            nextSlot = 0
            activeSlot = -1
            nextSeq = 1L
            latestCompletedSeq = 0L
            lastCompletedGpuDurationNanos = 0L
            supported = true
            initialized = true
        } catch (_: Throwable) {
            resetAfterContextLoss()
        }
    }

    /**
     * Polls all in-flight timer queries non-blockingly, checks `GL_GPU_DISJOINT_EXT`, discards
     * disjoint samples, and returns the latest valid GPU execution duration in nanoseconds (`0L`
     * when unsupported or before any valid sample completes).
     */
    fun pollCompleted(): Long {
        if (!isSupported) return 0L
        val disjoint = try {
            checkAndClearDisjoint()
        } catch (_: Throwable) {
            true
        }
        for (i in 0 until slotCount) {
            if (!inFlight[i] || i == activeSlot) continue
            val queryId = queryIds[i]
            if (queryId == 0) {
                inFlight[i] = false
                submittedSeq[i] = 0L
                continue
            }
            val available = try {
                isQueryResultAvailable(queryId)
            } catch (_: Throwable) {
                false
            }
            if (available) {
                val resultNanos = try {
                    getQueryResultNanos(queryId)
                } catch (_: Throwable) {
                    -1L
                }
                val seq = submittedSeq[i]
                inFlight[i] = false
                submittedSeq[i] = 0L
                if (!disjoint && resultNanos >= 0L && seq >= latestCompletedSeq) {
                    latestCompletedSeq = seq
                    lastCompletedGpuDurationNanos = resultNanos
                }
            }
        }
        return lastCompletedGpuDurationNanos
    }

    /**
     * Begins a `GL_TIME_ELAPSED_EXT` query on the next free ring slot. Returns `true` if started,
     * or `false` when unsupported or all ring slots are still in flight.
     */
    fun beginFrame(): Boolean {
        if (!isSupported || activeSlot >= 0) return false
        var chosen = -1
        for (offset in 0 until slotCount) {
            val idx = (nextSlot + offset) % slotCount
            if (!inFlight[idx] && queryIds[idx] != 0) {
                chosen = idx
                break
            }
        }
        if (chosen < 0) return false
        return try {
            beginQuery(queryIds[chosen])
            activeSlot = chosen
            true
        } catch (_: Throwable) {
            activeSlot = -1
            false
        }
    }

    /** Ends the active `GL_TIME_ELAPSED_EXT` query and marks its ring slot in flight. */
    fun endFrame() {
        val slot = activeSlot
        if (!isSupported || slot < 0) return
        activeSlot = -1
        try {
            endQuery()
            inFlight[slot] = true
            submittedSeq[slot] = nextSeq++
            nextSlot = (slot + 1) % slotCount
        } catch (_: Throwable) {
            inFlight[slot] = false
            submittedSeq[slot] = 0L
        }
    }

    /**
     * Drops all stale query handles on `EGL_CONTEXT_LOST` without issuing `glDeleteQueries`
     * against an invalidated EGL context.
     */
    fun resetAfterContextLoss() {
        for (i in 0 until slotCount) {
            queryIds[i] = 0
            inFlight[i] = false
            submittedSeq[i] = 0L
        }
        nextSlot = 0
        activeSlot = -1
        nextSeq = 1L
        latestCompletedSeq = 0L
        initialized = false
        supported = false
        lastCompletedGpuDurationNanos = 0L
    }

    /** Deletes all allocated query objects while the EGL context is current and resets state. */
    fun destroy() {
        if (activeSlot >= 0 && isSupported) {
            try {
                endQuery()
            } catch (_: Throwable) {
                // Ignore teardown race.
            }
        }
        if (initialized) {
            deleteValidQueries()
        }
        resetAfterContextLoss()
    }

    private fun deleteValidQueries() {
        var hasValid = false
        for (i in 0 until slotCount) {
            if (queryIds[i] != 0) {
                hasValid = true
                break
            }
        }
        if (hasValid) {
            try {
                deleteQueries(slotCount, queryIds)
            } catch (_: Throwable) {
                // Ignore driver teardown errors.
            }
        }
    }

    companion object {
        const val DEFAULT_MAX_SLOTS: Int = 4
        const val GL_TIME_ELAPSED_EXT: Int = 0x88BF
        const val GL_QUERY_RESULT_EXT: Int = 0x8866
        const val GL_QUERY_RESULT_AVAILABLE_EXT: Int = 0x8867
        const val GL_GPU_DISJOINT_EXT: Int = 0x8FBB
        private const val MAX_SLOTS: Int = 8

        fun createAndroid(maxSlots: Int = DEFAULT_MAX_SLOTS): GlesGpuTimerTracker {
            val scratchInt = IntArray(1)
            return GlesGpuTimerTracker(
                maxSlots = maxSlots,
                genQueries = { count, ids -> GLES30.glGenQueries(count, ids, 0) },
                deleteQueries = { count, ids -> GLES30.glDeleteQueries(count, ids, 0) },
                beginQuery = { id -> GLES30.glBeginQuery(GL_TIME_ELAPSED_EXT, id) },
                endQuery = { GLES30.glEndQuery(GL_TIME_ELAPSED_EXT) },
                isQueryResultAvailable = { id ->
                    scratchInt[0] = 0
                    GLES30.glGetQueryObjectuiv(id, GL_QUERY_RESULT_AVAILABLE_EXT, scratchInt, 0)
                    scratchInt[0] != 0
                },
                getQueryResultNanos = { id ->
                    scratchInt[0] = 0
                    GLES30.glGetQueryObjectuiv(id, GL_QUERY_RESULT_EXT, scratchInt, 0)
                    scratchInt[0].toLong() and 0xFFFF_FFFFL
                },
                checkAndClearDisjoint = {
                    scratchInt[0] = 0
                    GLES20.glGetIntegerv(GL_GPU_DISJOINT_EXT, scratchInt, 0)
                    scratchInt[0] != 0
                },
            )
        }
    }
}
