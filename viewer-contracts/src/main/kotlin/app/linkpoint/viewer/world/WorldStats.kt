package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.FramePerformanceTelemetry
import app.linkpoint.core.diagnostics.ThermalGovernorTelemetry
import app.linkpoint.core.diagnostics.UiFramePerformanceTelemetry

/** What the 3D view reports about itself, for the overlay and diagnostics. */
data class WorldStats(
    val objectsInRegion: Int = 0,
    val drawn: Int = 0,
    val meshesPending: Int = 0,
    val meshesFailed: Int = 0,
    val sculptsSkipped: Int = 0,
    val texturesPending: Int = 0,
    val avatars: Int = 0,
    val attachments: Int = 0,
    val particles: Int = 0,
    val fps: Int = 0,
    /** IndirectLight rebuilds since the renderer started (IndirectLightManager). */
    val iblRebuilds: Int = 0,
    /** Reflections cubemap rebuilds since the renderer started (ReflectionsManager). */
    val reflectionsRebuilds: Int = 0,
    /** The dynamic-sky IBL flag as the renderer last applied it (design §6). */
    val dynamicSkyIbl: Boolean = true,
    /** Punctual light entities currently synced (design §6, E-3). */
    val lights: Int = 0,
    /** Objects frustum-culled during the latest sync. */
    val culled: Int = 0,
    /** Objects hidden by CPU software Hi-Z occlusion culling during the latest sync. */
    val occluded: Int = 0,
    /** Avatars currently simplified to JellyDoll silhouettes. */
    val jellyDolls: Int = 0,
    /** Current GPU texture memory in MB. */
    val vramUsedMb: Int = 0,
    /** Rigged meshes currently accelerated with GPU hardware bone skinning. */
    val gpuSkinned: Int = 0,
    /** Marked water prims currently drawn (studio-plan water prims, Phase 5 track). */
    val waterPrims: Int = 0,
    /** True when directional Sun/Moon cascaded shadow maps are active. */
    val sunShadowsActive: Boolean = false,
    /** True when Battery Saver mode (reduced resolution + 30 FPS cap) is active. */
    val batterySaverActive: Boolean = false,
    /** Effective upper bound on 3D render scale percentage (e.g., 72% in Battery Saver, 100% normal). */
    val maxRenderScalePercent: Int = 100,
    /** Active V-Sync pacing status (e.g., `Adapt 60Hz`, `Strict 120Hz`, `Eco 30Hz`). */
    val vsyncStatus: String = "",
    /** Effective presentation frame rate target in FPS. */
    val targetFps: Int = 60,
    /** Predictive low-res mipmaps decoded ahead of viewport entry. */
    val predictivePreloadedMips: Int = 0,
    /** Predictive preview mipmaps seamlessly upgraded to full resolution on GPU. */
    val predictiveUpgradedMips: Int = 0,
    /** Average measured frame interval in milliseconds across the latest FPS window. */
    val frameTimeMs: Float = 0f,
    /** Human-readable active 3D backend badge (e.g., `Filament (Vulkan)`, `Filament (OpenGL ES)`, `GLES 3.0`, `GLES 2.0`). */
    val engineLabel: String = FilamentBackendApi.OPENGL_ES.engineLabel,
    /** Background Filament shader variant warmups completed via `Material.compile`. */
    val shaderVariantsWarmed: Int = 0,
    /** Background Filament shader variant warmups scheduled via `Material.compile`. */
    val shaderVariantsScheduled: Int = 0,
    /** Rolling median (p50) 3D render-loop frame duration in milliseconds (`0f` when unmeasured). */
    val p50FrameMs: Float = 0f,
    /** Rolling 95th-percentile (p95) 3D render-loop frame duration in milliseconds (`0f` when unmeasured). */
    val p95FrameMs: Float = 0f,
    /** Rolling 99th-percentile (p99) 3D render-loop frame duration in milliseconds (`0f` when unmeasured). */
    val p99FrameMs: Float = 0f,
    /** Rolling mean 3D render-loop CPU frame duration in milliseconds (`0f` when unmeasured). */
    val cpuFrameMs: Float = 0f,
    /** Rolling mean 3D render-loop GPU wait duration in milliseconds (`0f` when unmeasured). */
    val gpuFrameMs: Float = 0f,
    /** Dropped/jank 3D render-loop frame count in the rolling telemetry window. */
    val jankFrames: Int = 0,
    /** Number of 3D render-loop frames in the active rolling telemetry window. */
    val frameSampleCount: Int = 0,
    /** Percentage of jank 3D render-loop frames in the rolling telemetry window (`0f` when no samples). */
    val jankPercent: Float = 0f,
    /** Rolling mean Compose/Activity HWUI HUD UI-to-swap latency in milliseconds from Android `FrameMetrics` (`0f` when unavailable). */
    val uiToSwapMs: Float = 0f,
    /** True when optional Compose/Activity HWUI `FrameMetrics` HUD samples have been recorded. */
    val frameMetricsActive: Boolean = false,
    /** Rolling mean scene-sync phase time in milliseconds. */
    val syncPhaseMs: Float = 0f,
    /** Rolling mean avatar pose & skinning phase time in milliseconds. */
    val avatarSkinPhaseMs: Float = 0f,
    /** Rolling mean UI/HUD & projected-label phase time in milliseconds. */
    val uiPhaseMs: Float = 0f,
    /** Rolling mean GPU submit/swap phase time in milliseconds. */
    val swapPhaseMs: Float = 0f,
    /** Combined per-frame draw calls submitted by the active renderer (main + offscreen passes). */
    val drawCalls: Int = 0,
    /** Combined per-frame triangle count submitted by the active renderer (main + offscreen passes). */
    val triangleCount: Int = 0,
    /** Main-pass per-frame draw calls submitted by the active renderer. */
    val mainPassDrawCalls: Int = drawCalls,
    /** Main-pass per-frame triangle count submitted by the active renderer. */
    val mainPassTriangleCount: Int = triangleCount,
    /** Offscreen-pass per-frame draw calls (shadows, reflections, mirrors, local probes, depth). */
    val offscreenDrawCalls: Int = 0,
    /** Offscreen-pass per-frame triangle count (shadows, reflections, mirrors, local probes, depth). */
    val offscreenTriangleCount: Int = 0,
    /** Explicit draw-load measurement scope (`culled_exact` for GLES, `culled_cpu_estimate` for Filament, or `null` when unmeasured). */
    val drawTelemetryScope: String? = null,
    /** Tracked GPU texture + media texture memory in MB. */
    val textureMemoryMb: Int = 0,
    /** Tracked GPU geometry vertex/index buffer memory in MB. */
    val geometryMemoryMb: Int = 0,
    /** Estimated GPU shadow map and offscreen pass buffer memory in MB. */
    val shadowBufferMemoryMb: Int = 0,
    /** Unified tracked GPU memory in MB (textures + geometry + shadow/offscreen buffers). */
    val trackedGpuMemoryMb: Int = 0,
    /** Throttled off-thread `Debug.MemoryInfo` native PSS in MB (`-1` when unmeasured). */
    val nativePssMb: Int = FramePerformanceTelemetry.UNMEASURED_PSS_MB,
    /** Throttled off-thread `Debug.MemoryInfo` graphics PSS in MB (`-1` when unmeasured). */
    val graphicsPssMb: Int = FramePerformanceTelemetry.UNMEASURED_PSS_MB,
    /** Throttled off-thread `Debug.MemoryInfo` total process PSS in MB (`-1` when unmeasured). */
    val totalPssMb: Int = FramePerformanceTelemetry.UNMEASURED_PSS_MB,
    /** Rolling mean GPU duration in milliseconds (`null` when unmeasured). */
    val gpuDurationMeanMs: Float? = null,
    /** Rolling median (p50) GPU duration in milliseconds (`null` when unmeasured). */
    val gpuDurationP50Ms: Float? = null,
    /** Rolling 95th-percentile (p95) GPU duration in milliseconds (`null` when unmeasured). */
    val gpuDurationP95Ms: Float? = null,
    /** Number of GPU duration samples in the active rolling telemetry window. */
    val gpuDurationSampleCount: Int = 0,
    /** Explicit GPU duration measurement source (`null` when unmeasured). */
    val gpuDurationSource: String? = null,
    /** Separated Compose/Activity HWUI `FrameMetrics` telemetry snapshot (`null` when unmeasured). */
    val uiFrameTelemetry: UiFramePerformanceTelemetry? = null,
    /** Live simulator FPS (`null` when unmeasured). */
    val simFps: Float? = null,
    /** Live simulator time dilation in `[0f, 1f]` (`null` when unmeasured). */
    val timeDilation: Float? = null,
    /** Live UDP ping RTT in milliseconds (`null` when unmeasured). */
    val pingRttMs: Long? = null,
    /** Live UDP packet loss ratio in `[0f, 1f]` (`null` when unmeasured). */
    val packetLossRatio: Float? = null,
    /** Latest EventQueueGet poll latency in milliseconds (`null` when unmeasured). */
    val eventQueueLatencyMs: Long? = null,
    /** Rolling mean JPEG 2000 decode latency in milliseconds (`null` when unmeasured). */
    val j2kMeanDecodeMs: Float? = null,
    /** Rolling JPEG 2000 decode throughput in megapixels per second (`null` when unmeasured). */
    val j2kDecodeMegapixelsPerSec: Float? = null,
    /** Rolling JPEG 2000 decode throughput in megabytes per second (`null` when unmeasured). */
    val j2kDecodeMegabytesPerSec: Float? = null,
    /** Texture cache hit rate in `[0f, 1f]` (`null` when unmeasured). */
    val textureCacheHitRate: Float? = null,
    /** Cumulative GPU textures evicted across LRU, trim, explicit eviction, and flush paths. */
    val gpuTextureEvictions: Long = 0L,
    /** Cumulative estimated GPU texture bytes evicted across eviction, trim, and flush paths. */
    val gpuTextureEvictedBytes: Long = 0L,
    /** Latest thermal / adaptive frame governor telemetry snapshot (`null` when unmeasured). */
    val thermalGovernor: ThermalGovernorTelemetry? = null,
    /** Active thermal/frame governor budget tier (`FULL`, `BALANCED`, `CONSERVE`, or `null` when unmeasured). */
    val budgetTier: String? = null,
    /** Current device thermal pressure (`NONE`, `ELEVATED`, `THROTTLING`, or `null` when unmeasured). */
    val thermalPressure: String? = null,
    /** Android PowerManager thermal headroom forecast (`null` when unavailable). */
    val thermalHeadroom: Float? = null,
    /** Thermal headroom tier (`NORMAL`, `PRE_THROTTLE`, `THROTTLED`, or `null` when unmeasured). */
    val thermalHeadroomTier: String? = null,
    /** Android GameManager game mode (`STANDARD`, `PERFORMANCE`, `BATTERY`, etc., or `null` when unmeasured). */
    val androidGameMode: String? = null,
    /** True when the GPU frame budget is overloaded (`null` when unmeasured). */
    val gpuOverloaded: Boolean? = null,
    /** True when the governor prefers power efficiency over peak throughput. */
    val preferPowerEfficiency: Boolean = false,
    /** Exponential moving average frame time in milliseconds used by the adaptive governor. */
    val emaFrameTimeMs: Float = 0f,
    /** Cumulative Filament `skipFrame` invocations with `Renderer.SkipFrameHint.IDLE`. */
    val skipFrameIdleCount: Long = 0L,
    /** Cumulative Filament `skipFrame` invocations with `Renderer.SkipFrameHint.SPURIOUS`. */
    val skipFrameSpuriousCount: Long = 0L,
    /** Cumulative Filament `skipFrame` invocations with `Renderer.SkipFrameHint.DISPLAY_STUFFED`. */
    val skipFrameDisplayStuffedCount: Long = 0L,
    /** Cumulative Filament `skipFrame` invocations with `Renderer.SkipFrameHint.RECLAIM_MEMORY`. */
    val skipFrameReclaimMemoryCount: Long = 0L,
    /** Total GPU bytes currently retained across active OpenGL ES 3.0 PBO staging slots. */
    val pboStagingBytes: Long = 0L,
    /** Cumulative OpenGL ES 3.0 texture sub-image uploads staged through the PBO ring. */
    val pboUploadCount: Long = 0L,
    /** Cumulative OpenGL ES 3.0 PBO staging failures that fell back to direct CPU uploads. */
    val pboCpuFallbackCount: Long = 0L,
)
