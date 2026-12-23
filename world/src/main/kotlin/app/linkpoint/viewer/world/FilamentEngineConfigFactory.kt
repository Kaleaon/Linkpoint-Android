package app.linkpoint.viewer.world

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.util.Log
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.FilamentAsynchronousMode
import app.linkpoint.core.scene.FilamentEngineArenaBudget
import app.linkpoint.core.scene.FilamentEngineAsyncTuning
import app.linkpoint.core.scene.FilamentEngineWorkload
import app.linkpoint.viewer.MemoryBudgetProfile
import com.google.android.filament.Engine
import com.google.android.filament.Renderer

/**
 * Shared tier- and memory-aware Filament [Engine] factory used by both [WorldRenderer] and
 * [PlanetRenderer].
 *
 * Maps the pure-JVM [FilamentEngineArenaBudget] and [MemoryBudgetProfile] into a Filament
 * [Engine.Config] and constructs the native engine through `Engine.Builder().backend(...).config(...).build()`.
 * If custom config construction or `Engine.Builder.build()` throws, falls back cleanly to
 * `Engine.create(backend)` while preserving upstream Vulkan -> OpenGL ES fallback and
 * [RenderFallbackReason.VulkanInitFailed] reporting.
 */
object FilamentEngineConfigFactory {
    private const val TAG = "FilamentEngineConfig"

    /**
     * Filament 1.82.0 `Engine.Builder.feature(...)` flags applied exclusively on software OpenGL ES
     * renderers (SwiftShader / llvmpipe / Android emulator).
     *
     * On SwiftShader OpenGL ES 3.0, Filament's default parallel GL shader compiler
     * (`CompilerThreadPool` with shared EGL contexts), amortized GL shader compilation, and
     * 4-slot `FrameInfo::gpuFrameComplete` fence tracking deadlock `FEngine::loop` on Frame 4.
     * Real GPUs and Vulkan never receive these flags.
     */
    val SOFTWARE_GLES_ENGINE_FEATURES: List<Pair<String, Boolean>> = listOf(
        "backend.disable_parallel_shader_compile" to true,
        "backend.disable_amortized_shader_compile" to true,
        "engine.frame_info.disable_gpu_complete_metric" to true,
    )

    /**
     * Returns the Filament `Engine.Builder.feature(name, value)` overrides to apply for [api].
     * Empty for all hardware OpenGL ES GPUs and Vulkan.
     */
    fun resolveEngineFeatures(
        api: FilamentBackendApi,
        isSoftwareOpenGlEs: Boolean,
    ): List<Pair<String, Boolean>> = if (api == FilamentBackendApi.OPENGL_ES && isSoftwareOpenGlEs) {
        SOFTWARE_GLES_ENGINE_FEATURES
    } else {
        emptyList()
    }

    /**
     * Resolves the pure-JVM [FilamentEngineArenaBudget] from [deviceTier], [memoryBudgetProfile],
     * and renderer [workload].
     */
    fun resolveArenaBudget(
        deviceTier: DeviceTier,
        memoryBudgetProfile: MemoryBudgetProfile,
        workload: FilamentEngineWorkload,
    ): FilamentEngineArenaBudget = FilamentEngineArenaBudget.resolve(
        deviceTier = deviceTier,
        workload = workload,
        isLowRamDevice = memoryBudgetProfile.isLowRamDevice,
        totalDeviceRamBytes = memoryBudgetProfile.totalDeviceRamBytes,
        maxHeapBytes = memoryBudgetProfile.maxHeapBytes,
    )

    /**
     * Resolves the pure-JVM [FilamentEngineAsyncTuning] from [deviceTier], [memoryBudgetProfile],
     * and renderer [workload].
     */
    fun resolveAsyncTuning(
        deviceTier: DeviceTier,
        memoryBudgetProfile: MemoryBudgetProfile,
        workload: FilamentEngineWorkload,
    ): FilamentEngineAsyncTuning = FilamentEngineAsyncTuning.resolve(
        deviceTier = deviceTier,
        workload = workload,
        isLowRamDevice = memoryBudgetProfile.isLowRamDevice,
        totalDeviceRamBytes = memoryBudgetProfile.totalDeviceRamBytes,
        maxHeapBytes = memoryBudgetProfile.maxHeapBytes,
    )

    /** Maps Linkpoint's pure-JVM [FilamentAsynchronousMode] to Filament's [Engine.AsynchronousMode]. */
    fun toFilamentAsynchronousMode(mode: FilamentAsynchronousMode): Engine.AsynchronousMode = when (mode) {
        FilamentAsynchronousMode.NONE -> Engine.AsynchronousMode.NONE
        FilamentAsynchronousMode.THREAD_PREFERRED -> Engine.AsynchronousMode.THREAD_PREFERRED
        FilamentAsynchronousMode.AMORTIZATION -> Engine.AsynchronousMode.AMORTIZATION
    }

    /**
     * Maps a pure-JVM [FilamentEngineArenaBudget] and [FilamentEngineAsyncTuning] onto a Filament
     * [Engine.Config].
     */
    fun createEngineConfig(
        budget: FilamentEngineArenaBudget,
        asyncTuning: FilamentEngineAsyncTuning,
    ): Engine.Config = Engine.Config().apply {
        resourceAllocatorCacheSizeMB = budget.resourceAllocatorCacheSizeMB
        driverHandleArenaSizeMB = budget.driverHandleArenaSizeMB
        commandBufferSizeMB = budget.commandBufferSizeMB
        perRenderPassArenaSizeMB = budget.perRenderPassArenaSizeMB
        perFrameCommandsSizeMB = budget.perFrameCommandsSizeMB
        asynchronousMode = toFilamentAsynchronousMode(asyncTuning.asynchronousMode)
        asynchronousFrameBudget = asyncTuning.asynchronousFrameBudgetNanos
        jobSystemThreadCount = asyncTuning.jobSystemThreadCount
    }

    /**
     * Maps a pure-JVM [FilamentEngineArenaBudget] onto a Filament [Engine.Config], inferring
     * default async/worker tuning from [budget].
     */
    fun createEngineConfig(budget: FilamentEngineArenaBudget): Engine.Config {
        val inferredAsyncTuning = when (budget) {
            FilamentEngineArenaBudget.CONSTRAINED_PLANET,
            FilamentEngineArenaBudget.CONSTRAINED_DRESSING_ROOM,
            FilamentEngineArenaBudget.CONSTRAINED_BUILD_STUDIO,
            -> FilamentEngineAsyncTuning.LIGHTWEIGHT_WORKLOAD

            FilamentEngineArenaBudget.CONSTRAINED_WORLD -> FilamentEngineAsyncTuning.CONSTRAINED_WORLD

            else -> if (budget.useFilamentDefaults) {
                FilamentEngineAsyncTuning.STANDARD_WORLD
            } else {
                FilamentEngineAsyncTuning.CONSTRAINED_WORLD
            }
        }
        return createEngineConfig(budget = budget, asyncTuning = inferredAsyncTuning)
    }

    /**
     * Resolves both [FilamentEngineArenaBudget] and [FilamentEngineAsyncTuning] for [deviceTier],
     * [memoryBudgetProfile], and [workload], returning a fully populated Filament [Engine.Config].
     */
    fun createEngineConfig(
        deviceTier: DeviceTier,
        memoryBudgetProfile: MemoryBudgetProfile,
        workload: FilamentEngineWorkload,
    ): Engine.Config = createEngineConfig(
        budget = resolveArenaBudget(
            deviceTier = deviceTier,
            memoryBudgetProfile = memoryBudgetProfile,
            workload = workload,
        ),
        asyncTuning = resolveAsyncTuning(
            deviceTier = deviceTier,
            memoryBudgetProfile = memoryBudgetProfile,
            workload = workload,
        ),
    )

    /** Maps Linkpoint's [FilamentBackendApi] to Filament's native [Engine.Backend]. */
    fun toFilamentBackend(api: FilamentBackendApi): Engine.Backend = when (api) {
        FilamentBackendApi.VULKAN -> Engine.Backend.VULKAN
        FilamentBackendApi.OPENGL_ES -> Engine.Backend.OPENGL
    }

    /**
     * Builds a Filament [Engine] for [api] with a tier- and workload-aware [Engine.Config],
     * applying software-GLES hardening flags when [isSoftwareOpenGlEs] is `true`, optionally
     * sharing [sharedEglContext] on OpenGL ES for ARCore external OES textures, and falling
     * back to `Engine.create(...)` if configured creation throws.
     */
    fun createEngine(
        api: FilamentBackendApi,
        deviceTier: DeviceTier,
        memoryBudgetProfile: MemoryBudgetProfile,
        workload: FilamentEngineWorkload,
        isSoftwareOpenGlEs: Boolean = false,
        sharedEglContext: EGLContext? = null,
        onConfigFallback: (Throwable) -> Unit = { t ->
            Log.w(
                TAG,
                "Configured Filament Engine.Builder failed for $api/$workload; falling back to default Engine.create",
                t,
            )
        },
    ): Engine {
        var resolvedFeatures: List<Pair<String, Boolean>> = emptyList()
        return createEngineInternal(
            api = api,
            deviceTier = deviceTier,
            memoryBudgetProfile = memoryBudgetProfile,
            workload = workload,
            isSoftwareOpenGlEs = isSoftwareOpenGlEs,
            onFeaturesResolved = { resolvedFeatures = it },
            buildConfiguredEngine = { requestedApi, config ->
                var builder = Engine.Builder()
                    .backend(toFilamentBackend(requestedApi))
                    .config(config)
                if (requestedApi == FilamentBackendApi.OPENGL_ES && sharedEglContext != null) {
                    builder = builder.sharedContext(sharedEglContext)
                }
                for ((featureName, enabled) in resolvedFeatures) {
                    builder = builder.feature(featureName, enabled)
                }
                if (resolvedFeatures.isNotEmpty()) {
                    Log.i(
                        TAG,
                        "Building software OpenGL ES Filament Engine ($workload): " +
                            "features=${resolvedFeatures.joinToString { "${it.first}=${it.second}" }}",
                    )
                }
                builder.build()
            },
            createDefaultEngine = { requestedApi ->
                if (requestedApi == FilamentBackendApi.OPENGL_ES && sharedEglContext != null) {
                    Engine.create(sharedEglContext)
                } else {
                    Engine.create(toFilamentBackend(requestedApi))
                }
            },
            onConfigFallback = onConfigFallback,
        )
    }

    /**
     * Pure-JVM testable core for [createEngine]: resolves [FilamentEngineArenaBudget] and
     * [FilamentEngineAsyncTuning], constructs [Engine.Config], resolves any software-GLES feature
     * flags, invokes [buildConfiguredEngine], and falls back to [createDefaultEngine] if config
     * creation or configured engine building throws.
     */
    fun <E> createEngineInternal(
        api: FilamentBackendApi,
        deviceTier: DeviceTier,
        memoryBudgetProfile: MemoryBudgetProfile,
        workload: FilamentEngineWorkload,
        isSoftwareOpenGlEs: Boolean = false,
        buildConfig: ((FilamentEngineArenaBudget) -> Engine.Config)? = null,
        buildConfiguredEngine: (FilamentBackendApi, Engine.Config) -> E,
        createDefaultEngine: (FilamentBackendApi) -> E,
        onConfigFallback: (Throwable) -> Unit = {},
        onFeaturesResolved: (List<Pair<String, Boolean>>) -> Unit = {},
    ): E {
        val budget = resolveArenaBudget(
            deviceTier = deviceTier,
            memoryBudgetProfile = memoryBudgetProfile,
            workload = workload,
        )
        val asyncTuning = resolveAsyncTuning(
            deviceTier = deviceTier,
            memoryBudgetProfile = memoryBudgetProfile,
            workload = workload,
        )
        val features = resolveEngineFeatures(
            api = api,
            isSoftwareOpenGlEs = isSoftwareOpenGlEs,
        )
        onFeaturesResolved(features)
        return try {
            val config = buildConfig?.invoke(budget) ?: createEngineConfig(
                budget = budget,
                asyncTuning = asyncTuning,
            )
            buildConfiguredEngine(api, config)
        } catch (t: Throwable) {
            onConfigFallback(t)
            createDefaultEngine(api)
        }
    }

    /**
     * Pure-JVM testable composition of [createFilamentEngineWithFallback] and
     * [createEngineInternal], verifying that configured engine creation and config-fallback
     * preserve Vulkan -> OpenGL ES fallback and [RenderFallbackReason.VulkanInitFailed].
     */
    fun <E> createConfiguredEngineWithFallbackInternal(
        requestedApi: FilamentBackendApi,
        deviceTier: DeviceTier,
        memoryBudgetProfile: MemoryBudgetProfile,
        workload: FilamentEngineWorkload,
        isSoftwareOpenGlEs: Boolean = false,
        buildConfig: ((FilamentEngineArenaBudget) -> Engine.Config)? = null,
        buildConfiguredEngine: (FilamentBackendApi, Engine.Config) -> E,
        createDefaultEngine: (FilamentBackendApi) -> E,
        onConfigFallback: (Throwable) -> Unit = {},
        onVulkanInitFailed: (Throwable) -> Unit = {},
        onFeaturesResolved: (FilamentBackendApi, List<Pair<String, Boolean>>) -> Unit = { _, _ -> },
        isAsynchronousModeEnabled: (E) -> Boolean = { false },
    ): FilamentEngineInitResult<E> = createFilamentEngineWithFallback(
        requestedApi = requestedApi,
        createEngine = { api ->
            createEngineInternal(
                api = api,
                deviceTier = deviceTier,
                memoryBudgetProfile = memoryBudgetProfile,
                workload = workload,
                isSoftwareOpenGlEs = isSoftwareOpenGlEs,
                buildConfig = buildConfig,
                buildConfiguredEngine = buildConfiguredEngine,
                createDefaultEngine = createDefaultEngine,
                onConfigFallback = onConfigFallback,
                onFeaturesResolved = { features -> onFeaturesResolved(api, features) },
            )
        },
        onVulkanInitFailed = onVulkanInitFailed,
        isAsynchronousModeEnabled = isAsynchronousModeEnabled,
    )
}

/**
 * High-level skip reason mapped to Filament 1.82's [Renderer.SkipFrameHint].
 *
 * Keeping the policy enum pure-Kotlin lets unit tests verify every frame-skip and memory-trim
 * classification without instantiating native Filament handles.
 */
enum class FilamentSkipFrameReason {
    /** `Renderer.beginFrame()` backoff cooldown active because the GPU/swapchain is backed up. */
    BEGIN_FRAME_BACKOFF,

    /** App-level frame-rate cap (30 FPS, battery saver, adaptive V-Sync) or duplicate VSync tick. */
    RATE_CAP_OR_DUPLICATE_VSYNC,

    /** Intentional idle frame with no scene work to submit. */
    IDLE_NO_WORK,

    /** Aggressive or stopped-lifecycle memory trim reclaiming transient FrameGraph attachments. */
    MEMORY_TRIM,
}

/**
 * Pure-Kotlin policy helper mapping [FilamentSkipFrameReason] to Filament 1.82's
 * [Renderer.SkipFrameHint].
 */
fun resolveSkipFrameHint(reason: FilamentSkipFrameReason): Renderer.SkipFrameHint = when (reason) {
    FilamentSkipFrameReason.BEGIN_FRAME_BACKOFF -> Renderer.SkipFrameHint.DISPLAY_STUFFED
    FilamentSkipFrameReason.RATE_CAP_OR_DUPLICATE_VSYNC -> Renderer.SkipFrameHint.SPURIOUS
    FilamentSkipFrameReason.IDLE_NO_WORK -> Renderer.SkipFrameHint.IDLE
    FilamentSkipFrameReason.MEMORY_TRIM -> Renderer.SkipFrameHint.RECLAIM_MEMORY
}

/**
 * Zero-allocation, thread-safe counter for Filament [Renderer.SkipFrameHint] invocations recorded
 * on the render thread and read by diagnostics/telemetry snapshots.
 */
class FilamentSkipFrameStatsTracker {
    @Volatile var idleCount: Long = 0L
        private set

    @Volatile var spuriousCount: Long = 0L
        private set

    @Volatile var displayStuffedCount: Long = 0L
        private set

    @Volatile var reclaimMemoryCount: Long = 0L
        private set

    val totalCount: Long
        get() = idleCount + spuriousCount + displayStuffedCount + reclaimMemoryCount

    fun record(hint: Renderer.SkipFrameHint) {
        when (hint) {
            Renderer.SkipFrameHint.IDLE -> idleCount++
            Renderer.SkipFrameHint.SPURIOUS -> spuriousCount++
            Renderer.SkipFrameHint.DISPLAY_STUFFED -> displayStuffedCount++
            Renderer.SkipFrameHint.RECLAIM_MEMORY -> reclaimMemoryCount++
        }
    }

    fun countFor(hint: Renderer.SkipFrameHint): Long = when (hint) {
        Renderer.SkipFrameHint.IDLE -> idleCount
        Renderer.SkipFrameHint.SPURIOUS -> spuriousCount
        Renderer.SkipFrameHint.DISPLAY_STUFFED -> displayStuffedCount
        Renderer.SkipFrameHint.RECLAIM_MEMORY -> reclaimMemoryCount
    }

    fun reset() {
        idleCount = 0L
        spuriousCount = 0L
        displayStuffedCount = 0L
        reclaimMemoryCount = 0L
    }
}

/**
 * Zero-allocation frame-pacing gate shared by [WorldRenderer] and [PlanetRenderer].
 *
 * When a Choreographer frame is skipped by app-level frame pacing (30 FPS cap, battery saver, or
 * adaptive V-Sync), invokes [onSkipFrame] with the resolved [Renderer.SkipFrameHint] (typically
 * `renderer.skipFrame(frameTimeNanos, hint)`) so Filament handles pacing skips with exact
 * 1.82+ semantics.
 *
 * Never invokes [onSkipFrame] when [destroyed] is `true`, when [hasRenderer] is `false`, or when
 * [shouldRender] is `true` (so callers never call `skipFrame` inside `beginFrame`/`endFrame` or
 * when `beginFrame` returns `false`).
 */
inline fun shouldRenderOrSkipFilamentFrame(
    destroyed: Boolean,
    hasRenderer: Boolean,
    shouldRender: Boolean,
    frameTimeNanos: Long,
    skipReason: FilamentSkipFrameReason = FilamentSkipFrameReason.RATE_CAP_OR_DUPLICATE_VSYNC,
    onSkipFrame: (Long, Renderer.SkipFrameHint) -> Unit,
): Boolean {
    if (destroyed || !hasRenderer) return false
    if (!shouldRender) {
        onSkipFrame(frameTimeNanos, resolveSkipFrameHint(skipReason))
        return false
    }
    return true
}

/**
 * Guarded zero-allocation helper for explicit non-pacing skip paths (such as
 * `beginFrameBackoff` cooldown deferrals). Never invokes [onSkipFrame] when [destroyed] is `true`
 * or [hasRenderer] is `false`.
 */
inline fun skipFilamentFrameIfAlive(
    destroyed: Boolean,
    hasRenderer: Boolean,
    frameTimeNanos: Long,
    reason: FilamentSkipFrameReason,
    onSkipFrame: (Long, Renderer.SkipFrameHint) -> Unit,
): Boolean {
    if (destroyed || !hasRenderer) return false
    onSkipFrame(frameTimeNanos, resolveSkipFrameHint(reason))
    return true
}

/**
 * Guarded memory-trim reclaim helper invoked during `drainPendingTrim` (outside any active
 * `beginFrame`/`endFrame` pair) before bounded texture flushing, or immediately after `endFrame()`
 * when an aggressive trim drained inside `update()`.
 *
 * Signals `Renderer.SkipFrameHint.RECLAIM_MEMORY` with `vsyncTimeNanos = 0L` once per trim cycle
 * only when [aggressive] or [fromStoppedHandler] is `true`, the renderer is alive, and [inFrame]
 * is `false` (Filament enforces a precondition that `skipFrame` is never called between
 * `beginFrame` and `endFrame`). Light and moderate foreground trims intentionally skip
 * `RECLAIM_MEMORY` so FrameGraph transient attachments are reused across active frames without
 * reallocation hitching.
 */
inline fun reclaimFilamentMemoryOnTrimIfNeeded(
    destroyed: Boolean,
    hasRenderer: Boolean,
    aggressive: Boolean,
    fromStoppedHandler: Boolean,
    inFrame: Boolean = false,
    onSkipFrame: (Long, Renderer.SkipFrameHint) -> Unit,
): Boolean {
    if (destroyed || !hasRenderer || inFrame) return false
    if (!aggressive && !fromStoppedHandler) return false
    onSkipFrame(0L, resolveSkipFrameHint(FilamentSkipFrameReason.MEMORY_TRIM))
    return true
}

/**
 * Result of initializing Filament's native [Engine] with automatic Vulkan -> OpenGL ES fallback.
 */
data class FilamentEngineInitResult<E>(
    val engine: E,
    val activeApi: FilamentBackendApi,
    val fallbackReason: RenderFallbackReason? = null,
    val asynchronousModeEnabled: Boolean = false,
)

/**
 * Pure-Kotlin guarded factory that attempts [FilamentBackendApi.VULKAN] when requested and falls
 * back cleanly to [FilamentBackendApi.OPENGL_ES] with a structured [RenderFallbackReason.VulkanInitFailed]
 * if native Vulkan initialization throws.
 */
fun <E> createFilamentEngineWithFallback(
    requestedApi: FilamentBackendApi,
    createEngine: (FilamentBackendApi) -> E,
    onVulkanInitFailed: (Throwable) -> Unit = {},
    isAsynchronousModeEnabled: (E) -> Boolean = { false },
): FilamentEngineInitResult<E> {
    if (requestedApi == FilamentBackendApi.VULKAN) {
        return try {
            val engine = createEngine(FilamentBackendApi.VULKAN)
            FilamentEngineInitResult(
                engine = engine,
                activeApi = FilamentBackendApi.VULKAN,
                fallbackReason = null,
                asynchronousModeEnabled = isAsynchronousModeEnabled(engine),
            )
        } catch (t: Throwable) {
            onVulkanInitFailed(t)
            val detail = t.message?.trim()?.takeIf { it.isNotEmpty() }?.take(120)
                ?: t::class.java.simpleName
            val fallbackEngine = createEngine(FilamentBackendApi.OPENGL_ES)
            FilamentEngineInitResult(
                engine = fallbackEngine,
                activeApi = FilamentBackendApi.OPENGL_ES,
                fallbackReason = RenderFallbackReason.VulkanInitFailed(detail),
                asynchronousModeEnabled = isAsynchronousModeEnabled(fallbackEngine),
            )
        }
    }
    val engine = createEngine(FilamentBackendApi.OPENGL_ES)
    return FilamentEngineInitResult(
        engine = engine,
        activeApi = FilamentBackendApi.OPENGL_ES,
        fallbackReason = null,
        asynchronousModeEnabled = isAsynchronousModeEnabled(engine),
    )
}

/**
 * Owns a lightweight OpenGL ES 3.0 [EGLContext] and 1x1 pbuffer [EGLSurface] shared with an
 * OpenGL ES Filament [Engine] via `Engine.Builder.sharedContext(...)`.
 *
 * Allows ARCore external OES textures (`GLES30.glGenTextures` + `Texture.setExternalImage` +
 * `Session.update`) to be created and updated on the render thread in the same GL share group
 * that Filament's OpenGL backend samples from.
 */
internal class FilamentSharedEglContext private constructor(
    private val eglDisplay: EGLDisplay,
    val eglContext: EGLContext,
    private val eglSurface: EGLSurface,
) {
    @Volatile
    private var destroyed: Boolean = false

    /**
     * Temporarily binds [eglContext] and [eglSurface] as current on the calling thread, executes
     * [block], and restores the previously current EGL context in `finally`. Returns `null` if
     * this context is already destroyed or `eglMakeCurrent` fails.
     */
    fun <T> withCurrentContext(block: () -> T): T? {
        if (destroyed) return null
        val prevDisplay = EGL14.eglGetCurrentDisplay()
        val prevDrawSurface = EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW)
        val prevReadSurface = EGL14.eglGetCurrentSurface(EGL14.EGL_READ)
        val prevContext = EGL14.eglGetCurrentContext()
        val alreadyCurrent =
            prevDisplay == eglDisplay &&
                prevContext == eglContext &&
                prevDrawSurface == eglSurface &&
                prevReadSurface == eglSurface
        if (!alreadyCurrent && !EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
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

    /** Release the pbuffer surface and shared EGL context. Does not terminate the process-shared display. */
    fun destroy() {
        if (destroyed) return
        destroyed = true
        val _ = runCatching {
            if (EGL14.eglGetCurrentContext() == eglContext) {
                val _ = EGL14.eglMakeCurrent(
                    eglDisplay,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_CONTEXT,
                )
            }
            val _ = EGL14.eglDestroySurface(eglDisplay, eglSurface)
            val _ = EGL14.eglDestroyContext(eglDisplay, eglContext)
        }
    }

    companion object {
        private const val TAG = "FilamentSharedEgl"

        /**
         * Create a shared OpenGL ES 3.0 [EGLContext] + 1x1 pbuffer [EGLSurface] on the default
         * EGL display, or return `null` cleanly if EGL is unavailable (e.g., Robolectric/headless).
         */
        fun createOrNull(): FilamentSharedEglContext? = runCatching {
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
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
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
            val surface = EGL14.eglCreatePbufferSurface(display, config, pbufferAttribs, 0)
            if (surface == null || surface == EGL14.EGL_NO_SURFACE) {
                val _ = EGL14.eglDestroyContext(display, context)
                return null
            }
            FilamentSharedEglContext(
                eglDisplay = display,
                eglContext = context,
                eglSurface = surface,
            )
        }.getOrElse { err ->
            val _ = runCatching { Log.w(TAG, "Unable to create shared OpenGL ES EGL context for ARCore", err) }
            null
        }
    }
}
