package app.linkpoint.core.scene

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierThresholds

/**
 * Renderer workload profile used to size Filament native arenas.
 */
enum class FilamentEngineWorkload {
    /** Full 3D Second Life region renderer (`WorldRenderer`). */
    WORLD,

    /** Lightweight single-sphere planet view renderer (`PlanetRenderer`). */
    PLANET,

    /** Lightweight embedded offline 3D avatar dressing room (`OfflineDressingRoomRenderer`). */
    DRESSING_ROOM,

    /** Lightweight standalone offline 3D build studio (`OfflineBuildStudioRenderer`). */
    BUILD_STUDIO,
}

/**
 * Pure-JVM Filament `Engine.Config` native arena budget in megabytes.
 *
 * Verified against `com.google.android.filament:filament-android:1.81.1`, whose default
 * `Engine.Config` reserves ~80 MiB of native arenas outside JVM heap and GPU texture tracking:
 * - `resourceAllocatorCacheSizeMB = 64`
 * - `driverHandleArenaSizeMB = 0` (Filament native default = 8 MiB)
 * - `commandBufferSizeMB = 3` (`minCommandBufferSizeMB = 1`)
 * - `perRenderPassArenaSizeMB = 3`
 * - `perFrameCommandsSizeMB = 2`
 *
 * `STANDARD` and `HIGH_END` non-constrained profiles preserve Filament's exact defaults.
 * `CONSTRAINED` devices and low-RAM / `<= 4 GiB` / `< 512 MiB` heap profiles reduce native arena
 * headroom by >= 50% for [FilamentEngineWorkload.WORLD] (25 MiB) and >= 75% for
 * [FilamentEngineWorkload.PLANET] (15 MiB) while staying safely above Filament's minimum
 * command-buffer and render-pass requirements.
 */
data class FilamentEngineArenaBudget(
    val resourceAllocatorCacheSizeMB: Long,
    val driverHandleArenaSizeMB: Long,
    val commandBufferSizeMB: Long,
    val perRenderPassArenaSizeMB: Long,
    val perFrameCommandsSizeMB: Long,
    val useFilamentDefaults: Boolean = false,
) {
    init {
        require(resourceAllocatorCacheSizeMB >= MIN_RESOURCE_ALLOCATOR_CACHE_MB) {
            "resourceAllocatorCacheSizeMB ($resourceAllocatorCacheSizeMB) must be >= $MIN_RESOURCE_ALLOCATOR_CACHE_MB"
        }
        require(driverHandleArenaSizeMB >= 0L) {
            "driverHandleArenaSizeMB ($driverHandleArenaSizeMB) must be >= 0"
        }
        require(commandBufferSizeMB >= MIN_COMMAND_BUFFER_MB) {
            "commandBufferSizeMB ($commandBufferSizeMB) must be >= $MIN_COMMAND_BUFFER_MB"
        }
        require(perFrameCommandsSizeMB >= MIN_PER_FRAME_COMMANDS_MB) {
            "perFrameCommandsSizeMB ($perFrameCommandsSizeMB) must be >= $MIN_PER_FRAME_COMMANDS_MB"
        }
        require(perRenderPassArenaSizeMB >= perFrameCommandsSizeMB) {
            "perRenderPassArenaSizeMB ($perRenderPassArenaSizeMB) must be >= perFrameCommandsSizeMB ($perFrameCommandsSizeMB)"
        }
    }

    /**
     * Effective driver handle arena size in MiB (`0L` in `Engine.Config` delegates to Filament's
     * built-in 8 MiB native default).
     */
    val effectiveDriverHandleArenaSizeMB: Long
        get() = if (driverHandleArenaSizeMB == 0L) {
            DEFAULT_EFFECTIVE_DRIVER_HANDLE_ARENA_MB
        } else {
            driverHandleArenaSizeMB
        }

    /** Estimated total Filament native arena reservation in MiB across all five arenas. */
    val estimatedTotalArenaMB: Long
        get() = resourceAllocatorCacheSizeMB +
            effectiveDriverHandleArenaSizeMB +
            commandBufferSizeMB +
            perRenderPassArenaSizeMB +
            perFrameCommandsSizeMB

    companion object {
        const val DEFAULT_RESOURCE_ALLOCATOR_CACHE_MB: Long = 64L
        const val DEFAULT_DRIVER_HANDLE_ARENA_CONFIG_MB: Long = 0L
        const val DEFAULT_EFFECTIVE_DRIVER_HANDLE_ARENA_MB: Long = 8L
        const val DEFAULT_COMMAND_BUFFER_MB: Long = 3L
        const val DEFAULT_PER_RENDER_PASS_ARENA_MB: Long = 3L
        const val DEFAULT_PER_FRAME_COMMANDS_MB: Long = 2L

        const val MIN_RESOURCE_ALLOCATOR_CACHE_MB: Long = 4L
        const val MIN_COMMAND_BUFFER_MB: Long = 1L
        const val MIN_PER_FRAME_COMMANDS_MB: Long = 1L

        const val CONSTRAINED_HEAP_THRESHOLD_BYTES: Long = 512L * 1024L * 1024L

        /** Exact Filament 1.81.1 default arena sizes (~80 MiB total effective headroom). */
        val DEFAULT: FilamentEngineArenaBudget = FilamentEngineArenaBudget(
            resourceAllocatorCacheSizeMB = DEFAULT_RESOURCE_ALLOCATOR_CACHE_MB,
            driverHandleArenaSizeMB = DEFAULT_DRIVER_HANDLE_ARENA_CONFIG_MB,
            commandBufferSizeMB = DEFAULT_COMMAND_BUFFER_MB,
            perRenderPassArenaSizeMB = DEFAULT_PER_RENDER_PASS_ARENA_MB,
            perFrameCommandsSizeMB = DEFAULT_PER_FRAME_COMMANDS_MB,
            useFilamentDefaults = true,
        )

        /** Compact world-renderer arena ceilings for constrained devices (25 MiB; 68.75% reduction). */
        val CONSTRAINED_WORLD: FilamentEngineArenaBudget = FilamentEngineArenaBudget(
            resourceAllocatorCacheSizeMB = 16L,
            driverHandleArenaSizeMB = 4L,
            commandBufferSizeMB = 2L,
            perRenderPassArenaSizeMB = 2L,
            perFrameCommandsSizeMB = 1L,
            useFilamentDefaults = false,
        )

        /** Compact planet-renderer arena ceilings for constrained devices (15 MiB; 81.25% reduction). */
        val CONSTRAINED_PLANET: FilamentEngineArenaBudget = FilamentEngineArenaBudget(
            resourceAllocatorCacheSizeMB = 8L,
            driverHandleArenaSizeMB = 2L,
            commandBufferSizeMB = 2L,
            perRenderPassArenaSizeMB = 2L,
            perFrameCommandsSizeMB = 1L,
            useFilamentDefaults = false,
        )

        /** Compact dressing-room arena ceilings for constrained devices (20 MiB; 75% reduction). */
        val CONSTRAINED_DRESSING_ROOM: FilamentEngineArenaBudget = FilamentEngineArenaBudget(
            resourceAllocatorCacheSizeMB = 12L,
            driverHandleArenaSizeMB = 3L,
            commandBufferSizeMB = 2L,
            perRenderPassArenaSizeMB = 2L,
            perFrameCommandsSizeMB = 1L,
            useFilamentDefaults = false,
        )

        /** Compact offline build-studio arena ceilings for constrained devices (20 MiB; 75% reduction). */
        val CONSTRAINED_BUILD_STUDIO: FilamentEngineArenaBudget = FilamentEngineArenaBudget(
            resourceAllocatorCacheSizeMB = 12L,
            driverHandleArenaSizeMB = 3L,
            commandBufferSizeMB = 2L,
            perRenderPassArenaSizeMB = 2L,
            perFrameCommandsSizeMB = 1L,
            useFilamentDefaults = false,
        )

        /**
         * Returns true when physical RAM, low-RAM flag, or JVM heap cap indicates a constrained
         * memory environment matching `MemoryBudgetProfile`'s constrained branch.
         */
        fun isConstrainedMemory(
            isLowRamDevice: Boolean = false,
            totalDeviceRamBytes: Long = 0L,
            maxHeapBytes: Long = 0L,
        ): Boolean = isLowRamDevice ||
            (totalDeviceRamBytes in 1L..DeviceTierThresholds.CONSTRAINED_MAX_RAM_BYTES) ||
            (maxHeapBytes in 1L until CONSTRAINED_HEAP_THRESHOLD_BYTES)

        /**
         * Resolves the Filament native arena budget for [deviceTier], [workload], and optional
         * runtime memory signals.
         *
         * When [isSoftwareOpenGlEs] is `true`, routes to the compact constrained arena profile
         * for [workload] so software OpenGL ES renderers (SwiftShader / llvmpipe) do not reserve
         * ~80 MiB default native arenas. Hardware OpenGL ES and Vulkan callers pass `false`.
         */
        fun resolve(
            deviceTier: DeviceTier,
            workload: FilamentEngineWorkload,
            isLowRamDevice: Boolean = false,
            totalDeviceRamBytes: Long = 0L,
            maxHeapBytes: Long = 0L,
            isSoftwareOpenGlEs: Boolean = false,
        ): FilamentEngineArenaBudget {
            val constrained = isSoftwareOpenGlEs ||
                deviceTier == DeviceTier.CONSTRAINED ||
                isConstrainedMemory(
                    isLowRamDevice = isLowRamDevice,
                    totalDeviceRamBytes = totalDeviceRamBytes,
                    maxHeapBytes = maxHeapBytes,
                )
            if (!constrained) {
                return DEFAULT
            }
            return when (workload) {
                FilamentEngineWorkload.WORLD -> CONSTRAINED_WORLD
                FilamentEngineWorkload.PLANET -> CONSTRAINED_PLANET
                FilamentEngineWorkload.DRESSING_ROOM -> CONSTRAINED_DRESSING_ROOM
                FilamentEngineWorkload.BUILD_STUDIO -> CONSTRAINED_BUILD_STUDIO
            }
        }
    }
}

/**
 * Pure-JVM representation of Filament's `Engine.AsynchronousMode`.
 */
enum class FilamentAsynchronousMode {
    /** Asynchronous engine execution disabled (Filament default). */
    NONE,

    /** Prefer a dedicated async worker thread when supported by the backend. */
    THREAD_PREFERRED,

    /** Amortize async work on the engine thread within `asynchronousFrameBudget`. */
    AMORTIZATION,
}

/**
 * Pure-JVM Filament `Engine.Config` async execution and job-system worker tuning.
 *
 * Keeps `CONSTRAINED` devices, constrained-memory profiles, and lightweight workloads
 * (`PLANET`, `DRESSING_ROOM`, `BUILD_STUDIO`) in [FilamentAsynchronousMode.AMORTIZATION] with a 1 ms frame
 * budget and capped `jobSystemThreadCount` to avoid worker thread contention. Non-constrained
 * `STANDARD` and `HIGH_END` `WORLD` scenes use [FilamentAsynchronousMode.THREAD_PREFERRED]
 * with tier-scaled frame budgets (2 ms / 3 ms) and Filament's default `0` thread heuristic.
 */
data class FilamentEngineAsyncTuning(
    val asynchronousMode: FilamentAsynchronousMode,
    val asynchronousFrameBudgetNanos: Long,
    val jobSystemThreadCount: Long,
) {
    init {
        require(asynchronousFrameBudgetNanos > 0L) {
            "asynchronousFrameBudgetNanos ($asynchronousFrameBudgetNanos) must be > 0"
        }
        require(jobSystemThreadCount >= 0L) {
            "jobSystemThreadCount ($jobSystemThreadCount) must be >= 0"
        }
    }

    companion object {
        /** 1 ms amortized async frame budget for constrained devices and lightweight workloads. */
        const val BUDGET_CONSTRAINED_OR_PLANET_NS: Long = 1_000_000L

        /** 2 ms async frame budget for non-constrained STANDARD world scenes (Filament default). */
        const val BUDGET_STANDARD_WORLD_NS: Long = 2_000_000L

        /** 3 ms async frame budget for non-constrained HIGH_END world scenes. */
        const val BUDGET_HIGH_END_WORLD_NS: Long = 3_000_000L

        /** Delegates JobSystem worker thread count to Filament's built-in CPU heuristic. */
        const val JOB_SYSTEM_THREADS_HEURISTIC: Long = 0L

        /** Capped JobSystem worker count for constrained WORLD scenes to avoid CPU contention. */
        const val JOB_SYSTEM_THREADS_CONSTRAINED_WORLD: Long = 2L

        /** Capped JobSystem worker count for lightweight PLANET, DRESSING_ROOM, and BUILD_STUDIO scenes. */
        const val JOB_SYSTEM_THREADS_LIGHTWEIGHT_WORKLOAD: Long = 1L

        /** Async tuning for constrained WORLD scenes. */
        val CONSTRAINED_WORLD: FilamentEngineAsyncTuning = FilamentEngineAsyncTuning(
            asynchronousMode = FilamentAsynchronousMode.AMORTIZATION,
            asynchronousFrameBudgetNanos = BUDGET_CONSTRAINED_OR_PLANET_NS,
            jobSystemThreadCount = JOB_SYSTEM_THREADS_CONSTRAINED_WORLD,
        )

        /** Async tuning for lightweight PLANET, DRESSING_ROOM, and BUILD_STUDIO workloads across all tiers. */
        val LIGHTWEIGHT_WORKLOAD: FilamentEngineAsyncTuning = FilamentEngineAsyncTuning(
            asynchronousMode = FilamentAsynchronousMode.AMORTIZATION,
            asynchronousFrameBudgetNanos = BUDGET_CONSTRAINED_OR_PLANET_NS,
            jobSystemThreadCount = JOB_SYSTEM_THREADS_LIGHTWEIGHT_WORKLOAD,
        )

        /** Async tuning for non-constrained STANDARD WORLD scenes. */
        val STANDARD_WORLD: FilamentEngineAsyncTuning = FilamentEngineAsyncTuning(
            asynchronousMode = FilamentAsynchronousMode.THREAD_PREFERRED,
            asynchronousFrameBudgetNanos = BUDGET_STANDARD_WORLD_NS,
            jobSystemThreadCount = JOB_SYSTEM_THREADS_HEURISTIC,
        )

        /** Async tuning for non-constrained HIGH_END WORLD scenes. */
        val HIGH_END_WORLD: FilamentEngineAsyncTuning = FilamentEngineAsyncTuning(
            asynchronousMode = FilamentAsynchronousMode.THREAD_PREFERRED,
            asynchronousFrameBudgetNanos = BUDGET_HIGH_END_WORLD_NS,
            jobSystemThreadCount = JOB_SYSTEM_THREADS_HEURISTIC,
        )

        /**
         * Async tuning for software OpenGL ES renderers (SwiftShader / llvmpipe / Android emulator).
         * Disables Filament's async resource-creation thread pool and caps the JobSystem to a
         * single worker thread to prevent concurrent native/ART memory spikes.
         */
        val SOFTWARE_GLES: FilamentEngineAsyncTuning = FilamentEngineAsyncTuning(
            asynchronousMode = FilamentAsynchronousMode.NONE,
            asynchronousFrameBudgetNanos = BUDGET_CONSTRAINED_OR_PLANET_NS,
            jobSystemThreadCount = JOB_SYSTEM_THREADS_LIGHTWEIGHT_WORKLOAD,
        )

        /**
         * Resolves tier-, memory-, and workload-aware async and JobSystem tuning for
         * Filament `Engine.Config`.
         *
         * When [isSoftwareOpenGlEs] is `true`, returns [SOFTWARE_GLES] regardless of tier or
         * workload. Hardware OpenGL ES and Vulkan callers pass `false`.
         */
        fun resolve(
            deviceTier: DeviceTier,
            workload: FilamentEngineWorkload,
            isLowRamDevice: Boolean = false,
            totalDeviceRamBytes: Long = 0L,
            maxHeapBytes: Long = 0L,
            isSoftwareOpenGlEs: Boolean = false,
        ): FilamentEngineAsyncTuning {
            if (isSoftwareOpenGlEs) {
                return SOFTWARE_GLES
            }
            val constrained = deviceTier == DeviceTier.CONSTRAINED ||
                FilamentEngineArenaBudget.isConstrainedMemory(
                    isLowRamDevice = isLowRamDevice,
                    totalDeviceRamBytes = totalDeviceRamBytes,
                    maxHeapBytes = maxHeapBytes,
                )
            return when (workload) {
                FilamentEngineWorkload.PLANET,
                FilamentEngineWorkload.DRESSING_ROOM,
                FilamentEngineWorkload.BUILD_STUDIO,
                -> LIGHTWEIGHT_WORKLOAD

                FilamentEngineWorkload.WORLD -> when {
                    constrained -> CONSTRAINED_WORLD
                    deviceTier == DeviceTier.HIGH_END -> HIGH_END_WORLD
                    else -> STANDARD_WORLD
                }
            }
        }
    }
}
