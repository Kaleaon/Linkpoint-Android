package app.linkpoint.viewer.world

import android.util.Log
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.FilamentAsynchronousMode
import app.linkpoint.core.scene.FilamentEngineArenaBudget
import app.linkpoint.core.scene.FilamentEngineAsyncTuning
import app.linkpoint.core.scene.FilamentEngineWorkload
import app.linkpoint.viewer.MemoryBudgetProfile
import com.google.android.filament.Engine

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
    internal val SOFTWARE_GLES_ENGINE_FEATURES: List<Pair<String, Boolean>> = listOf(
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
     * applying software-GLES hardening flags when [isSoftwareOpenGlEs] is `true` and falling
     * back to `Engine.create(backend)` if configured creation throws.
     */
    fun createEngine(
        api: FilamentBackendApi,
        deviceTier: DeviceTier,
        memoryBudgetProfile: MemoryBudgetProfile,
        workload: FilamentEngineWorkload,
        isSoftwareOpenGlEs: Boolean = false,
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
                Engine.create(toFilamentBackend(requestedApi))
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
    internal fun <E> createEngineInternal(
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
    internal fun <E> createConfiguredEngineWithFallbackInternal(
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
 * Zero-allocation frame-pacing gate shared by [WorldRenderer] and [PlanetRenderer].
 *
 * When a Choreographer frame is skipped by app-level frame pacing (30 FPS cap, battery saver, or
 * adaptive V-Sync), invokes [onSkipFrame] (typically `renderer.skipFrame(frameTimeNanos)`) so
 * Filament continues running transform maintenance, resource GC, and amortized async tasks.
 *
 * Never invokes [onSkipFrame] when [destroyed] is `true`, when [hasRenderer] is `false`, or when
 * [shouldRender] is `true` (so callers never call `skipFrame` inside `beginFrame`/`endFrame` or
 * when `beginFrame` returns `false`).
 */
internal inline fun shouldRenderOrSkipFilamentFrame(
    destroyed: Boolean,
    hasRenderer: Boolean,
    shouldRender: Boolean,
    frameTimeNanos: Long,
    onSkipFrame: (Long) -> Unit,
): Boolean {
    if (destroyed || !hasRenderer) return false
    if (!shouldRender) {
        onSkipFrame(frameTimeNanos)
        return false
    }
    return true
}

/**
 * Result of initializing Filament's native [Engine] with automatic Vulkan -> OpenGL ES fallback.
 */
internal data class FilamentEngineInitResult<E>(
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
internal fun <E> createFilamentEngineWithFallback(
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
