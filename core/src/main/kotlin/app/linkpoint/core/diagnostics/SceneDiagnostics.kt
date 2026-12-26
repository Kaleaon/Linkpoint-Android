package app.linkpoint.core.diagnostics

import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.parcel.BanLineMode
import app.linkpoint.core.scene.AvatarComplexity
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.BeaconCategory
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MouselookSelfVisibilitySnapshot
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Ray3
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldPicker
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Instant
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.max
import kotlin.math.sqrt

/** Controls which parts of the self avatar and self attachments remain visible in Mouselook. */
enum class MouselookSelfVisibility(val storageKey: String) {
    /** Hide the self avatar and all self body attachments in Mouselook. */
    HIDE_ALL("hide_all"),

    /** Hide the classic head/eyes and the 14 head-region attachment slots while keeping body and held attachments visible. */
    HIDE_HEAD_ONLY("hide_head_only"),

    /** Render the entire self avatar and all self body attachments in Mouselook. */
    SHOW_ALL("show_all"),
    ;

    companion object {
        fun fromKey(key: String?): MouselookSelfVisibility = entries.firstOrNull {
            it.storageKey.equals(key, ignoreCase = true) || it.name.equals(key, ignoreCase = true)
        } ?: HIDE_ALL
    }
}

/** Live non-destructive layer and per-object visibility filter controlled by the 3D Diagnostics Inspector. */
data class RenderDebugFilter(
    val showSelfAvatar: Boolean = true,
    val mouselookSelfVisibility: MouselookSelfVisibility = MouselookSelfVisibility.HIDE_ALL,
    val showSelfAttachments: Boolean = true,
    val showOtherAvatars: Boolean = true,
    val showOtherAttachments: Boolean = true,
    val showMeshes: Boolean = true,
    val showSculpts: Boolean = true,
    val showPrims: Boolean = true,
    /** Reflection probe volumes (`PARAMS_REFLECTION_PROBE`, 0x90) stay hidden in normal mode; enable in build/debug mode to inspect bounds. */
    val showReflectionProbes: Boolean = false,
    val showParticles: Boolean = true,
    val showTerrain: Boolean = true,
    val showWater: Boolean = true,
    val showSky: Boolean = true,
    val showCloudsAndStars: Boolean = true,
    val showSkyAurora: Boolean = true,
    val showGodRays: Boolean = true,
    val showFilamentBloom: Boolean = true,
    /** Filament built-in View.FogOptions configured for Z-up-safe flat distance fog (enabled by default). */
    val showFilamentViewFog: Boolean = true,
    val enableDynamicResolution: Boolean = true,
    /** CPU software Hi-Z occlusion culling (disabled automatically on DeviceTier.CONSTRAINED). */
    val enableOcclusionCulling: Boolean = true,
    val hiddenLocalIds: Set<Long> = emptySet(),
    val isolatedLocalId: Long? = null,
    val showScriptedBeacons: Boolean = false,
    val showTouchScriptedBeacons: Boolean = false,
    val showPhysicalBeacons: Boolean = false,
    val showSoundBeacons: Boolean = false,
    val showParticleBeacons: Boolean = false,
    val showMediaBeacons: Boolean = false,
    val highlightTransparent: Boolean = false,
    val showWireframe: Boolean = false,
    val showPhysicsShapes: Boolean = false,
    val showPropertyLines: Boolean = false,
    val showLandOwners: Boolean = false,
    val banLineMode: BanLineMode = BanLineMode.HIDE,
    val beaconWidthMeters: Float = DEFAULT_BEACON_WIDTH_METERS,
    val beaconRangeMeters: Float = DEFAULT_BEACON_RANGE_METERS,
    val physicsOverlayRangeMeters: Float = DEFAULT_PHYSICS_OVERLAY_RANGE_METERS,
    val physicsOverlayOpacity: Float = DEFAULT_PHYSICS_OVERLAY_OPACITY,
) {
    /** Backward-compatible boolean accessor: true when Mouselook hides all or head-only self geometry. */
    val hideSelfInMouselook: Boolean
        get() = mouselookSelfVisibility != MouselookSelfVisibility.SHOW_ALL

    /** Compact bitmask of enabled [BeaconCategory] flags (zero allocation on access). */
    val enabledBeaconCategoryMask: Int =
        (if (showScriptedBeacons) BeaconCategory.SCRIPTED.bit else 0) or
            (if (showTouchScriptedBeacons) BeaconCategory.TOUCH_SCRIPTED.bit else 0) or
            (if (showPhysicalBeacons) BeaconCategory.PHYSICAL.bit else 0) or
            (if (showSoundBeacons) BeaconCategory.SOUND.bit else 0) or
            (if (showParticleBeacons) BeaconCategory.PARTICLE.bit else 0) or
            (if (showMediaBeacons) BeaconCategory.MEDIA.bit else 0)

    /** Cached unmodifiable set of enabled [BeaconCategory] values (zero allocation on access). */
    val enabledBeaconCategories: Set<BeaconCategory>
        get() = BeaconCategory.categorySetForMask(enabledBeaconCategoryMask)

    val hasActiveCategoryBeacons: Boolean
        get() = enabledBeaconCategoryMask != 0

    val hasActiveDiagnosticOverlays: Boolean
        get() = hasActiveCategoryBeacons || highlightTransparent || showWireframe || showPhysicsShapes

    fun isBeaconCategoryEnabled(category: BeaconCategory): Boolean = when (category) {
        BeaconCategory.SCRIPTED -> showScriptedBeacons
        BeaconCategory.TOUCH_SCRIPTED -> showTouchScriptedBeacons
        BeaconCategory.PHYSICAL -> showPhysicalBeacons
        BeaconCategory.SOUND -> showSoundBeacons
        BeaconCategory.PARTICLE -> showParticleBeacons
        BeaconCategory.MEDIA -> showMediaBeacons
    }

    fun withBeaconCategory(category: BeaconCategory, enabled: Boolean): RenderDebugFilter = when (category) {
        BeaconCategory.SCRIPTED -> copy(showScriptedBeacons = enabled)
        BeaconCategory.TOUCH_SCRIPTED -> copy(showTouchScriptedBeacons = enabled)
        BeaconCategory.PHYSICAL -> copy(showPhysicalBeacons = enabled)
        BeaconCategory.SOUND -> copy(showSoundBeacons = enabled)
        BeaconCategory.PARTICLE -> copy(showParticleBeacons = enabled)
        BeaconCategory.MEDIA -> copy(showMediaBeacons = enabled)
    }

    fun clearDiagnosticOverlays(): RenderDebugFilter = copy(
        showScriptedBeacons = false,
        showTouchScriptedBeacons = false,
        showPhysicalBeacons = false,
        showSoundBeacons = false,
        showParticleBeacons = false,
        showMediaBeacons = false,
        highlightTransparent = false,
        showWireframe = false,
        showPhysicsShapes = false,
    )

    val hasActiveOverrides: Boolean
        get() = !showSelfAvatar ||
            !showSelfAttachments ||
            !showOtherAvatars ||
            !showOtherAttachments ||
            !showMeshes ||
            !showSculpts ||
            !showPrims ||
            showReflectionProbes ||
            !showParticles ||
            !showTerrain ||
            !showWater ||
            !showSky ||
            !showCloudsAndStars ||
            !showSkyAurora ||
            !showGodRays ||
            !showFilamentBloom ||
            !showFilamentViewFog ||
            !enableDynamicResolution ||
            !enableOcclusionCulling ||
            hiddenLocalIds.isNotEmpty() ||
            isolatedLocalId != null ||
            hasActiveCategoryBeacons ||
            highlightTransparent ||
            showWireframe ||
            showPhysicsShapes

    companion object {
        const val DEFAULT_BEACON_WIDTH_METERS: Float = 0.22f
        const val MIN_BEACON_WIDTH_METERS: Float = 0.08f
        const val MAX_BEACON_WIDTH_METERS: Float = 1.0f
        const val DEFAULT_BEACON_RANGE_METERS: Float = 128f
        const val MIN_BEACON_RANGE_METERS: Float = 16f
        const val MAX_BEACON_RANGE_METERS: Float = 256f
        const val DEFAULT_PHYSICS_OVERLAY_RANGE_METERS: Float = 64f
        const val MIN_PHYSICS_OVERLAY_RANGE_METERS: Float = 8f
        const val MAX_PHYSICS_OVERLAY_RANGE_METERS: Float = 128f
        const val DEFAULT_PHYSICS_OVERLAY_OPACITY: Float = 0.35f
        const val MIN_PHYSICS_OVERLAY_OPACITY: Float = 0.10f
        const val MAX_PHYSICS_OVERLAY_OPACITY: Float = 0.85f
    }

    /**
     * Returns true when a classic system avatar baked face ([AvatarTextureSlots.HEAD_BAKED] or
     * [AvatarTextureSlots.EYES_BAKED]) should be hidden for the self avatar during Mouselook
     * under [MouselookSelfVisibility.HIDE_HEAD_ONLY].
     */
    fun shouldHideClassicAvatarSlotInMouselook(
        isSelfAvatar: Boolean,
        bakedSlot: Int,
        isMouselook: Boolean,
    ): Boolean = isSelfAvatar &&
        isMouselook &&
        isolatedLocalId == null &&
        mouselookSelfVisibility == MouselookSelfVisibility.HIDE_HEAD_ONLY &&
        (bakedSlot == AvatarTextureSlots.HEAD_BAKED || bakedSlot == AvatarTextureSlots.EYES_BAKED)

    fun shouldDrawObject(
        localId: Long,
        isAvatar: Boolean,
        isSelfAvatar: Boolean,
        isAttachment: Boolean,
        isSelfAttachment: Boolean,
        isMesh: Boolean,
        isSculpt: Boolean,
        isPrim: Boolean,
        isMouselook: Boolean,
        isReflectionProbe: Boolean = false,
        attachmentPoint: Int = 0,
        isRiggedHeadAttachment: Boolean = false,
    ): Boolean {
        val isolated = isolatedLocalId
        if (isolated != null) return localId == isolated
        if (localId in hiddenLocalIds) return false
        if (isReflectionProbe && !showReflectionProbes) return false
        if (isAvatar) {
            if (isSelfAvatar) {
                if (!showSelfAvatar) return false
                if (MouselookSelfVisibilitySnapshot.shouldHideSelfAvatarForRender(isMouselook, mouselookSelfVisibility)) {
                    return false
                }
            } else if (!showOtherAvatars) {
                return false
            }
            return true
        }
        if (isAttachment) {
            if (isSelfAttachment) {
                if (!showSelfAttachments) return false
                if (MouselookSelfVisibilitySnapshot.shouldHideSelfAttachment(
                        isMouselook = isMouselook,
                        visibility = mouselookSelfVisibility,
                        attachmentPoint = attachmentPoint,
                        isRiggedHeadAttachment = isRiggedHeadAttachment,
                    )
                ) {
                    return false
                }
            } else if (!showOtherAttachments) {
                return false
            }
        }
        if (isMesh && !showMeshes) return false
        if (isSculpt && !showSculpts) return false
        if (isPrim && !showPrims) return false
        return true
    }
}

enum class SceneObjectCategory(val label: String) {
    SELF_AVATAR("Self Avatar"),
    SELF_ATTACHMENT("Self Attachment"),
    OTHER_AVATAR("Other Avatar"),
    OTHER_ATTACHMENT("Other Attachment"),
    WORLD_MESH("World Mesh"),
    WORLD_SCULPT("Sculpt Prim"),
    WORLD_PRIM("World Prim"),
    WATER_PRIM("Water Prim"),
    PARTICLE_EMITTER("Particle Emitter"),
}

enum class SceneDiagnosticLabel(
    val tag: String,
    val title: String,
    val isSuspect: Boolean,
    val weight: Int,
) {
    CAMERA_INSIDE_BOUNDS("CAMERA_INSIDE_BOUNDS", "Camera Inside Bounds", true, 1000),
    SCREEN_FILL_DOMINANT("SCREEN_FILL_DOMINANT", "Dominates Viewport (>=40%)", true, 650),
    CAMERA_PROXIMATE_BLOCKER("CAMERA_PROXIMATE_BLOCKER", "Near-Camera Blocker (<2.5m)", true, 450),
    NEGATIVE_SCALE("NEGATIVE_SCALE", "Negative/Zero Scale", true, 260),
    MESH_ANOMALY("MESH_ANOMALY", "Geometry Anomaly", true, 240),
    UNLIT_WHITE_UNTEXTURED("UNLIT_WHITE_UNTEXTURED", "Unlit White/Untextured Face", true, 220),
    ZERO_ALPHA_NOT_HIDDEN("ZERO_ALPHA_NOT_HIDDEN", "Zero-Alpha Face Not Hidden", true, 200),
    LARGE_WORLD_SCALE("LARGE_WORLD_SCALE", "Oversized Scale (>=15m)", true, 180),
    UNLIT_ALPHA_BLEND("UNLIT_ALPHA_BLEND", "prim_blend Alpha Shader", true, 120),
    FAILED_ASSET("FAILED_ASSET", "Failed Mesh/Sculpt Asset", true, 90),
    SELF_AVATAR_OR_ATTACHMENT("SELF_PART", "Self Avatar/Attachment", false, 80),
    PARTICLE_EMITTER("PARTICLE_EMITTER", "Particle Emitter", true, 70),
    SCULPT_PRIM("SCULPT_PRIM", "Sculpted Prim", true, 60),
    PENDING_ASSET("PENDING_ASSET", "Pending Asset/Texture", false, 35),
    JELLY_DOLL("JELLY_DOLL", "JellyDoll Avatar", false, 35),
    OTHER_AVATAR_OR_ATTACHMENT("OTHER_AVATAR_PART", "Other Avatar/Attachment", false, 25),
    RIGGED_ATTACHMENT("RIGGED_ATTACHMENT", "Rigged Attachment", false, 20),
    STATIC_ATTACHMENT("STATIC_ATTACHMENT", "Rigid Attachment", false, 15),
    GPU_SKINNED("GPU_SKINNED", "GPU Skinned", false, 15),
    CPU_SKINNED("CPU_SKINNED", "CPU Skinned", false, 15),
    PBR_MATERIAL("PBR_MATERIAL", "glTF PBR Material", false, 10),
    PROCEDURAL_PRIM("PROCEDURAL_PRIM", "Procedural Prim", false, 10),
    MESH_ASSET("MESH_ASSET", "LLMesh Asset", false, 10),
    WATER_PRIM_SURFACE("WATER_PRIM", "Water Prim", false, 10),
    INVISIBLE_TEX_UUID("INVISIBLE_TEX_UUID", "Invisible Texture UUID", false, 5),
    FRUSTUM_CULLED_OR_FILTERED("CULLED_OR_FILTERED", "Culled / Filtered", false, 5),
    UNRESOLVED_NAME("UNRESOLVED_NAME", "Unnamed in Cache", false, 5),
}

data class ScreenCoverageMetrics(
    val distanceMeters: Float,
    val inFront: Boolean,
    val cameraInsideBounds: Boolean,
    val screenFillPercent: Float,
)

data class DrawnFaceDiagnostics(
    val faceIndex: Int,
    val shaderPath: String,
    val hidden: Boolean,
    val colorR: Float,
    val colorG: Float,
    val colorB: Float,
    val alpha: Float,
    val fullbright: Boolean,
    val glow: Float,
    val repeatU: Float,
    val repeatV: Float,
    val textureId: String?,
    val textureState: String,
    val isBom: Boolean,
    val pbrAlphaMode: String?,
    val isInvisibleTexUuid: Boolean,
)

data class SceneObjectDiagnostics(
    val localId: Long,
    val fullId: String?,
    val displayName: String,
    val rawSimName: String?,
    val hoverText: String?,
    val category: SceneObjectCategory,
    val renderState: String,
    val ownerAvatarId: Long?,
    val ownerName: String?,
    val attachmentPointName: String?,
    val worldPos: Vec3,
    val worldRot: Quat,
    val scale: Vec3,
    val boundingRadius: Float,
    val distanceMeters: Float,
    val screenFillPercent: Float,
    val inFrustum: Boolean,
    val cameraInsideBounds: Boolean,
    val geometryKind: String,
    val assetId: String?,
    val lod: String?,
    val skinningMode: String,
    val meshAnomalySummary: String?,
    val labels: List<SceneDiagnosticLabel>,
    val suspectScore: Int,
    val faces: List<DrawnFaceDiagnostics>,
)

data class DiagnosticPickHit(
    val obj: SceneObjectDiagnostics,
    val hitDistanceMeters: Float,
    val hitPoint: Vec3,
    val faceIndex: Int,
    val hitSource: String,
)

data class RenderPipelineTelemetry(
    val backendLabel: String,
    val postProcessingEnabled: Boolean? = null,
    val toneMapping: String? = null,
    val bloomEnabled: Boolean? = null,
    val bloomStrength: Float? = null,
    val bloomLevels: Int? = null,
    val bloomHighlightClamp: Float? = null,
    val viewFogEnabled: Boolean? = null,
    val viewFogIblColor: Boolean? = null,
    val dynamicResolutionEnabled: Boolean? = null,
    val maxRenderScalePercent: Int? = null,
    val auroraSkyActive: Boolean? = null,
    val godRaysActive: Boolean? = null,
    val godRaysStrength: Float? = null,
    val refractionPassActive: Boolean? = null,
    val shaderVariantsWarmed: Int? = null,
    val shaderVariantsScheduled: Int? = null,
    val skipFrameIdleCount: Long = 0L,
    val skipFrameSpuriousCount: Long = 0L,
    val skipFrameDisplayStuffedCount: Long = 0L,
    val skipFrameReclaimMemoryCount: Long = 0L,
)

data class FramePerformanceTelemetry(
    val fps: Int = 0,
    val targetFps: Int = 60,
    val meanFrameMs: Float = 0f,
    val cpuFrameMs: Float = 0f,
    val gpuFrameMs: Float = 0f,
    val p50FrameMs: Float = 0f,
    val p95FrameMs: Float = 0f,
    val p99FrameMs: Float = 0f,
    val jankFrames: Int = 0,
    val sampleCount: Int = 0,
    val jankPercent: Float = if (sampleCount > 0) (jankFrames * 100f) / sampleCount else 0f,
    val uiToSwapMs: Float = 0f,
    val source: String = SOURCE_RENDER_LOOP,
    val syncPhaseMs: Float = 0f,
    val avatarSkinPhaseMs: Float = 0f,
    val uiPhaseMs: Float = 0f,
    val swapPhaseMs: Float = 0f,
    val drawCalls: Int = 0,
    val triangleCount: Int = 0,
    val kTris: Float = triangleCount / 1000f,
    val textureMemoryMb: Int = 0,
    val geometryMemoryMb: Int = 0,
    val shadowBufferMemoryMb: Int = 0,
    val trackedGpuMemoryMb: Int = textureMemoryMb + geometryMemoryMb + shadowBufferMemoryMb,
    /** Native heap PSS in MB, or `-1` when unmeasured. */
    val nativePssMb: Int = UNMEASURED_PSS_MB,
    /** Graphics PSS in MB, or `-1` when unmeasured. */
    val graphicsPssMb: Int = UNMEASURED_PSS_MB,
    /** Total process PSS in MB, or `-1` when unmeasured. */
    val totalPssMb: Int = UNMEASURED_PSS_MB,
    /** Rolling mean GPU duration in milliseconds (`null` when unmeasured). */
    val gpuDurationMeanMs: Float? = null,
    /** Rolling median (p50) GPU duration in milliseconds (`null` when unmeasured). */
    val gpuDurationP50Ms: Float? = null,
    /** Rolling 95th-percentile (p95) GPU duration in milliseconds (`null` when unmeasured). */
    val gpuDurationP95Ms: Float? = null,
    /** Number of GPU duration samples in the active rolling telemetry window. */
    val gpuDurationSampleCount: Int = 0,
    /** Explicit measurement source distinguishing Activity Window `FrameMetrics`, Filament swapchain completion wall time, OpenGL ES `GL_TIME_ELAPSED_EXT`, and legacy 3D render-loop GPU wait. */
    val gpuDurationSource: String? = null,
) {
    companion object {
        const val UNMEASURED_PSS_MB: Int = -1
        const val SOURCE_RENDER_LOOP: String = "render_loop"
        const val SOURCE_FRAME_METRICS: String = "frame_metrics"
        const val SOURCE_RENDER_LOOP_FALLBACK: String = "render_loop_fallback"
        const val GPU_SOURCE_WINDOW_FRAME_METRICS: String = "activity_window_frame_metrics"
        const val GPU_SOURCE_SURFACE_VIEW_RENDER_LOOP: String = "surface_view_render_loop_gpu_wait"
        const val GPU_SOURCE_FILAMENT_SWAPCHAIN_COMPLETION_WALL_TIME: String = "filament_swapchain_completion_wall_time"
        const val GPU_SOURCE_FILAMENT_SWAP_PHASE_WALL_FALLBACK: String = "filament_swap_phase_wall_fallback"
        const val GPU_SOURCE_GLES_EXT_TIMER_QUERY_GPU_ELAPSED: String = "gles_ext_timer_query_gpu_elapsed"
    }
}

/**
 * Optional Compose/Activity HWUI window frame telemetry sourced from Android
 * `Window.OnFrameMetricsAvailableListener`, reported separately from 3D `SurfaceView`
 * render-loop [FramePerformanceTelemetry].
 */
data class UiFramePerformanceTelemetry(
    val cpuFrameMs: Float = 0f,
    val gpuFrameMs: Float = 0f,
    val p50FrameMs: Float = 0f,
    val p95FrameMs: Float = 0f,
    val p99FrameMs: Float = 0f,
    val uiToSwapMs: Float = 0f,
    val jankFrames: Int = 0,
    val sampleCount: Int = 0,
    val jankPercent: Float = if (sampleCount > 0) (jankFrames * 100f) / sampleCount else 0f,
    val source: String = FramePerformanceTelemetry.SOURCE_FRAME_METRICS,
    /** Rolling mean HWUI GPU duration in milliseconds (`null` when unmeasured, e.g. API < 31). */
    val gpuDurationMeanMs: Float? = null,
    /** Rolling median (p50) HWUI GPU duration in milliseconds (`null` when unmeasured). */
    val gpuDurationP50Ms: Float? = null,
    /** Rolling 95th-percentile (p95) HWUI GPU duration in milliseconds (`null` when unmeasured). */
    val gpuDurationP95Ms: Float? = null,
    /** Number of HWUI GPU duration samples in the active rolling telemetry window. */
    val gpuDurationSampleCount: Int = 0,
    /** Measurement source for HWUI GPU duration (`null` when unmeasured). */
    val gpuDurationSource: String? = null,
)

/**
 * Second Life simulator, UDP circuit, and EventQueueGet telemetry for reproducible performance
 * baselines. All fields default to `null` when unmeasured and omit PII or raw IP addresses.
 */
data class NetworkDiagnosticsTelemetry(
    val simFps: Float? = null,
    val timeDilation: Float? = null,
    val physicsFps: Float? = null,
    val pingRttMs: Long? = null,
    val packetLossRatio: Float? = null,
    val packetsSentCount: Long? = null,
    val packetsResentCount: Long? = null,
    val packetsLostCount: Long? = null,
    val activeAgents: Int? = null,
    val activeScripts: Int? = null,
    val eventQueueLatencyMs: Long? = null,
)

/**
 * Rolling JPEG 2000 decode latency and texture cache hit/miss counters for asset pipeline diagnostics.
 */
data class TextureDecodeTelemetry(
    val j2kDecodeCount: Long = 0L,
    val j2kMeanDecodeMs: Float? = null,
    val j2kP95DecodeMs: Float? = null,
    val j2kLastDecodeMs: Float? = null,
    val j2kNativeDecodeCount: Long = 0L,
    val j2kDecodeMegapixelsPerSec: Float? = null,
    val j2kDecodeMegabytesPerSec: Float? = null,
    val textureCacheHits: Long = 0L,
    val textureCacheMisses: Long = 0L,
    val textureCacheHitRate: Float? = null,
)

/**
 * Lightweight Perfetto/systrace hook for `:core` (pure JVM) so asset decode stages emit
 * `androidx.tracing.Trace` sections when wired by `:app` while remaining a safe no-op in
 * headless JVM unit tests.
 */
object DiagnosticsTrace {
    @Volatile
    var isEnabled: () -> Boolean = { true }

    @Volatile
    var beginSection: (String) -> Unit = {}

    @Volatile
    var endSection: () -> Unit = {}

    inline fun <T> section(label: String, block: () -> T): T {
        if (!isEnabled()) return block()
        val begin = beginSection
        val end = endSection
        begin(label)
        return try {
            block()
        } finally {
            end()
        }
    }
}

/**
 * Immutable snapshot of cache, HTTP, and decode latency metrics for a single asset fetcher
 * (textures, meshes, or materials). Computed on demand from primitive atomics.
 */
data class AssetFetcherTelemetry(
    val ramHits: Long = 0L,
    val diskHits: Long = 0L,
    val rawRamHits: Long = 0L,
    val rawDiskHits: Long = 0L,
    val misses: Long = 0L,
    val coalescedJoins: Long = 0L,
    val httpErrors: Long = 0L,
    val windowHttpErrorRate: Float = 0f,
    val windowHttpRequests: Long = 0L,
    val windowHttpErrors: Long = 0L,
    val activeHttpRequests: Int = 0,
    val pending: Int = 0,
    val decodeCount: Long = 0L,
    val decodeAvgMs: Float = 0f,
    val decodeMaxMs: Float = 0f,
    val decodeLastMs: Float = 0f,
    val httpFetchCount: Long = 0L,
    val httpFetchAvgMs: Float = 0f,
    val httpFetchMaxMs: Float = 0f,
    val httpFetchLastMs: Float = 0f,
    val httpBytesIn: Long = 0L,
    val httpInKbps: Float = 0f,
) {
    /** Fraction of lookups resolved from in-memory cache in `[0f, 1f]`, or `null` when unmeasured. */
    val ramHitRate: Float?
        get() {
            val effectiveRamHits = ramHits + rawRamHits
            val total = effectiveRamHits + diskHits + rawDiskHits + misses
            return if (total > 0L) (effectiveRamHits.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
        }

    /** Fraction of RAM-missed lookups resolved from disk cache in `[0f, 1f]`, or `null` when unmeasured. */
    val diskHitRate: Float?
        get() {
            val effectiveDiskHits = diskHits + rawDiskHits
            val total = effectiveDiskHits + misses
            return if (total > 0L) (effectiveDiskHits.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
        }

    /** Combined RAM + disk cache hit ratio in `[0f, 1f]`, or `null` when unmeasured. */
    val overallCacheHitRate: Float?
        get() {
            val hits = ramHits + rawRamHits + diskHits + rawDiskHits
            val total = hits + misses
            return if (total > 0L) (hits.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
        }
}

/**
 * Lightweight, allocation-free tracing bridge so pure-JVM `:core` hot paths can emit Perfetto /
 * `androidx.tracing` spans when `:app` registers an Android `Trace` implementation at startup.
 */
interface TraceBridge {
    fun isEnabled(): Boolean
    fun beginSection(label: String)
    fun endSection()
}

object CoreTrace {
    @Volatile
    var bridge: TraceBridge? = null

    inline fun <T> section(label: String, block: () -> T): T {
        val activeBridge = bridge
        if (activeBridge == null || !activeBridge.isEnabled()) return block()
        activeBridge.beginSection(label)
        return try {
            block()
        } finally {
            activeBridge.endSection()
        }
    }
}

/**
 * Unified immutable snapshot of texture, mesh, material, and sculpt streaming/decoding telemetry.
 */
data class AssetPipelineTelemetry(
    val textures: AssetFetcherTelemetry = AssetFetcherTelemetry(),
    val meshes: AssetFetcherTelemetry = AssetFetcherTelemetry(),
    val materials: AssetFetcherTelemetry = AssetFetcherTelemetry(),
    val sculpts: AssetFetcherTelemetry = AssetFetcherTelemetry(),
    val texturePreloadPending: Int = 0,
) {
    val totalRamHits: Long get() = textures.ramHits + meshes.ramHits + materials.ramHits + sculpts.ramHits
    val totalDiskHits: Long get() = textures.diskHits + meshes.diskHits + materials.diskHits + sculpts.diskHits
    val totalMisses: Long get() = textures.misses + meshes.misses + materials.misses + sculpts.misses
    val totalCoalescedJoins: Long get() = textures.coalescedJoins + meshes.coalescedJoins + materials.coalescedJoins + sculpts.coalescedJoins
    val totalHttpErrors: Long get() = textures.httpErrors + meshes.httpErrors + materials.httpErrors + sculpts.httpErrors
    val totalActiveHttp: Int get() = textures.activeHttpRequests + meshes.activeHttpRequests + materials.activeHttpRequests + sculpts.activeHttpRequests
    val totalHttpBytesIn: Long get() = textures.httpBytesIn + meshes.httpBytesIn + materials.httpBytesIn + sculpts.httpBytesIn
    val totalHttpInKbps: Float get() = textures.httpInKbps + meshes.httpInKbps + materials.httpInKbps + sculpts.httpInKbps
    val hasHttpBandwidthActivity: Boolean
        get() = totalHttpBytesIn > 0L ||
            totalHttpInKbps > 0f ||
            totalActiveHttp > 0 ||
            textures.httpFetchCount > 0L ||
            meshes.httpFetchCount > 0L ||
            materials.httpFetchCount > 0L ||
            sculpts.httpFetchCount > 0L

    /** Aggregate sliding-window HTTP error rate across all asset fetchers in `[0f, 1f]`. */
    val windowHttpErrorRate: Float
        get() {
            val reqs = textures.windowHttpRequests + meshes.windowHttpRequests + materials.windowHttpRequests + sculpts.windowHttpRequests
            val errs = textures.windowHttpErrors + meshes.windowHttpErrors + materials.windowHttpErrors + sculpts.windowHttpErrors
            if (reqs > 0L) return (errs.toFloat() / reqs.toFloat()).coerceIn(0f, 1f)
            if (errs > 0L) return 1f
            return maxOf(
                textures.windowHttpErrorRate,
                meshes.windowHttpErrorRate,
                materials.windowHttpErrorRate,
                sculpts.windowHttpErrorRate,
            ).coerceIn(0f, 1f)
        }

    private val totalRawRamHits: Long get() = textures.rawRamHits + meshes.rawRamHits + materials.rawRamHits + sculpts.rawRamHits
    private val totalRawDiskHits: Long get() = textures.rawDiskHits + meshes.rawDiskHits + materials.rawDiskHits + sculpts.rawDiskHits

    /** Aggregate RAM hit ratio in `[0f, 1f]`, or `null` when no lookups have been recorded. */
    val ramHitRate: Float?
        get() {
            val effectiveRamHits = totalRamHits + totalRawRamHits
            val total = effectiveRamHits + totalDiskHits + totalRawDiskHits + totalMisses
            return if (total > 0L) (effectiveRamHits.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
        }

    /** Aggregate disk hit ratio on RAM misses in `[0f, 1f]`, or `null` when unmeasured. */
    val diskHitRate: Float?
        get() {
            val effectiveDiskHits = totalDiskHits + totalRawDiskHits
            val total = effectiveDiskHits + totalMisses
            return if (total > 0L) (effectiveDiskHits.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
        }

    /** Combined RAM + disk cache hit ratio in `[0f, 1f]`, or `null` when unmeasured. */
    val overallCacheHitRate: Float?
        get() {
            val hits = totalRamHits + totalRawRamHits + totalDiskHits + totalRawDiskHits
            val total = hits + totalMisses
            return if (total > 0L) (hits.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
        }

    val hasAnyActivity: Boolean
        get() = totalRamHits > 0L ||
            totalDiskHits > 0L ||
            textures.rawRamHits > 0L ||
            textures.rawDiskHits > 0L ||
            totalMisses > 0L ||
            totalCoalescedJoins > 0L ||
            totalHttpErrors > 0L ||
            totalActiveHttp > 0 ||
            totalHttpBytesIn > 0L ||
            textures.decodeCount > 0L ||
            meshes.decodeCount > 0L ||
            materials.decodeCount > 0L ||
            sculpts.decodeCount > 0L ||
            textures.httpFetchCount > 0L ||
            meshes.httpFetchCount > 0L ||
            materials.httpFetchCount > 0L ||
            sculpts.httpFetchCount > 0L ||
            textures.pending > 0 ||
            meshes.pending > 0 ||
            materials.pending > 0 ||
            sculpts.pending > 0 ||
            texturePreloadPending > 0
}

/**
 * Immutable snapshot of async texture streaming queue depth and GPU staging counts,
 * mirrored from `SharedTextureStreamerStats` for `:core` diagnostics exports.
 */
data class TextureStreamerTelemetry(
    val queuedCount: Int = 0,
    val activeCount: Int = 0,
    val readyForGpuCount: Int = 0,
    val readyForGpuBytes: Long = 0L,
    val asyncStreamsCompleted: Long = 0L,
    val asyncPrefetchesCompleted: Long = 0L,
    val failedStreams: Long = 0L,
    val workerPoolCoreSize: Int = 0,
    val workerPoolMaxSize: Int = 0,
)

/**
 * Unified immutable snapshot of UDP circuit bandwidth, packet loss, and EventQueue poll latency.
 */
data class NetworkTelemetry(
    val udpInKbps: Float = 0f,
    val udpOutKbps: Float = 0f,
    val bytesIn: Long = 0L,
    val bytesOut: Long = 0L,
    val packetsSent: Long = 0L,
    val packetsReceived: Long = 0L,
    val packetsResent: Long = 0L,
    val packetsLost: Long = 0L,
    val packetLossRatio: Float = 0f,
    val windowPacketLossRatio: Float = 0f,
    val windowResendRate: Float = 0f,
    val windowSeconds: Float = 0f,
    val pingRttMs: Long? = null,
    val eventQueuePollCount: Long = 0L,
    val eventQueueLastPollMs: Long? = null,
    val eventQueueAvgPollMs: Float? = null,
    val eventQueueMaxPollMs: Long? = null,
    val eventQueueIdleTimeouts: Long = 0L,
    val eventQueueErrorPollCount: Long = 0L,
) {
    val hasUdpActivity: Boolean get() = packetsSent > 0L || packetsReceived > 0L || bytesIn > 0L || bytesOut > 0L
    val hasEventQueueSamples: Boolean get() = eventQueuePollCount > 0L

    /** Alias for [eventQueueIdleTimeouts] (held HTTP 499/502 idle long-poll expirations). */
    val eventQueueIdleHoldCount: Long get() = eventQueueIdleTimeouts
}

data class ThermalGovernorTelemetry(
    val budgetTier: String,
    val emaFrameTimeMs: Float,
    val targetFrameTimeMs: Float,
    val thermalPressure: String,
    val thermalHeadroom: Float? = null,
    val thermalHeadroomTier: String,
    val effectiveBatterySaver: Boolean,
    val androidGameMode: String,
    val preferPowerEfficiency: Boolean,
    val gpuOverloaded: Boolean,
)

/** Immutable summary entry for one heavy avatar in [AvatarComplexitySummary]. */
data class AvatarComplexityEntry(
    val avatarId: UUID,
    val score: Int,
    val attachmentCount: Int,
    val triangleEstimate: Int,
    val isJellyDoll: Boolean,
    val isOverLimit: Boolean,
    val isCrasherSpike: Boolean = false,
    val isSelf: Boolean = false,
)

/**
 * Immutable snapshot of nearby and self Avatar Rendering Cost (ARC) telemetry,
 * including capped/JellyDoll counts and a bounded list of the heaviest avatars.
 */
data class AvatarComplexitySummary(
    val nearbyAvatarCount: Int = 0,
    val totalNearbyArc: Long = 0L,
    val selfArc: Int? = null,
    val jellyDollCount: Int = 0,
    val overLimitCount: Int = 0,
    val maxComplexityLimit: Int = AvatarComplexity.DEFAULT_MAX_COMPLEXITY,
    val topHeaviestAvatars: List<AvatarComplexityEntry> = emptyList(),
) {
    val hasAnyData: Boolean
        get() = nearbyAvatarCount > 0 || selfArc != null || topHeaviestAvatars.isNotEmpty()

    companion object {
        const val DEFAULT_TOP_HEAVIEST_LIMIT: Int = 5

        /**
         * Builds an immutable [AvatarComplexitySummary] from evaluated [nearbyReports] and
         * optional [selfReport]. Returns `null` when neither nearby nor self reports exist.
         */
        fun fromReports(
            nearbyReports: Map<UUID, AvatarComplexityReport>,
            selfReport: AvatarComplexityReport?,
            maxComplexityLimit: Int = AvatarComplexity.DEFAULT_MAX_COMPLEXITY,
            topLimit: Int = DEFAULT_TOP_HEAVIEST_LIMIT,
        ): AvatarComplexitySummary? {
            if (nearbyReports.isEmpty() && selfReport == null) return null
            var totalNearbyArc = 0L
            var jellyDollCount = 0
            var overLimitCount = 0
            for (report in nearbyReports.values) {
                totalNearbyArc += report.score.coerceAtLeast(0).toLong()
                if (report.isJellyDoll) jellyDollCount++
                if (AvatarComplexity.isHeavy(report, maxComplexityLimit)) overLimitCount++
            }
            val safeLimit = topLimit.coerceAtLeast(0)
            val topHeaviest = if (safeLimit == 0 || nearbyReports.isEmpty()) {
                emptyList()
            } else {
                nearbyReports.values
                    .sortedWith(
                        compareByDescending<AvatarComplexityReport> { it.score }
                            .thenBy { it.avatarId.toString() },
                    )
                    .take(safeLimit)
                    .map { report ->
                        AvatarComplexityEntry(
                            avatarId = report.avatarId,
                            score = report.score,
                            attachmentCount = report.attachmentCount,
                            triangleEstimate = report.triangleEstimate,
                            isJellyDoll = report.isJellyDoll,
                            isOverLimit = AvatarComplexity.isHeavy(report, maxComplexityLimit),
                            isCrasherSpike = report.isCrasherSpike,
                            isSelf = selfReport != null && report.avatarId == selfReport.avatarId,
                        )
                    }
            }
            return AvatarComplexitySummary(
                nearbyAvatarCount = nearbyReports.size,
                totalNearbyArc = totalNearbyArc,
                selfArc = selfReport?.score,
                jellyDollCount = jellyDollCount,
                overLimitCount = overLimitCount,
                maxComplexityLimit = maxComplexityLimit,
                topHeaviestAvatars = topHeaviest,
            )
        }
    }
}

data class SceneDiagnosticsSnapshot(
    val timestampMs: Long = System.currentTimeMillis(),
    val regionName: String,
    val cameraEye: Vec3,
    val cameraLookAt: Vec3,
    val cameraMode: String,
    val fovDegrees: Float,
    val drawDistanceMeters: Float,
    val waterHeight: Float,
    val filter: RenderDebugFilter,
    val drawnCount: Int,
    val inSightTotalCount: Int,
    val regionObjectCount: Int,
    val avatarsCount: Int,
    val attachmentsCount: Int,
    val particlesCount: Int,
    val lightsCount: Int,
    val skyEnabled: Boolean,
    val cloudsActive: Boolean,
    val starsActive: Boolean,
    val terrainActive: Boolean,
    val waterActive: Boolean,
    val materialStatuses: List<MaterialCompileRecord>,
    val objects: List<SceneObjectDiagnostics>,
    val missingNameRequests: List<Pair<Long, UUID?>> = emptyList(),
    val pipelineTelemetry: RenderPipelineTelemetry? = null,
    val frameTelemetry: FramePerformanceTelemetry? = null,
    val uiFrameTelemetry: UiFramePerformanceTelemetry? = null,
    val assetTelemetry: AssetPipelineTelemetry? = null,
    val networkTelemetry: NetworkTelemetry? = null,
    val networkDiagnosticsTelemetry: NetworkDiagnosticsTelemetry? = null,
    val textureDecodeTelemetry: TextureDecodeTelemetry? = null,
    val streamerStats: TextureStreamerTelemetry? = null,
    val simTelemetry: SimTelemetry? = null,
    val thermalGovernor: ThermalGovernorTelemetry? = null,
    val avatarComplexity: AvatarComplexitySummary? = null,
    val gpuTextureEvictions: Long = 0L,
    val gpuTextureEvictedBytes: Long = 0L,
)

data class RayTestableEntity(
    val diagnostics: SceneObjectDiagnostics,
    val worldCenter: Vec3,
    val worldRot: Quat,
    val scale: Vec3,
    val boundingHalfExtents: Vec3,
    val faces: List<MeshFace>? = null,
)

object SceneDiagnosticsAnalyzer {
    private const val DIAGNOSTIC_MIN_PICK_DIST = 0.01f

    fun estimateScreenCoverage(
        eye: Vec3,
        forward: Vec3,
        fovYDegrees: Float,
        center: Vec3,
        radius: Float,
        halfExtents: Vec3? = null,
        worldRot: Quat? = null,
    ): ScreenCoverageMetrics {
        val toCenter = center - eye
        val dist = toCenter.length()
        val fwdDist = toCenter.dot(forward)
        val safeRadius = radius.coerceAtLeast(0.02f)

        val insideBox = if (halfExtents != null && worldRot != null) {
            val invRot = worldRot.inverse()
            val local = invRot.rotate(eye - center)
            abs(local.x) <= halfExtents.x + 0.05f &&
                abs(local.y) <= halfExtents.y + 0.05f &&
                abs(local.z) <= halfExtents.z + 0.05f
        } else {
            dist <= safeRadius
        }

        if (insideBox || dist <= safeRadius * 0.92f) {
            return ScreenCoverageMetrics(
                distanceMeters = dist,
                inFront = true,
                cameraInsideBounds = true,
                screenFillPercent = 100f,
            )
        }

        val inFront = fwdDist + safeRadius > 0.05f
        if (!inFront) {
            return ScreenCoverageMetrics(
                distanceMeters = dist,
                inFront = false,
                cameraInsideBounds = false,
                screenFillPercent = 0f,
            )
        }

        val sinHalf = (safeRadius / dist.coerceAtLeast(0.05f)).coerceIn(0f, 1f)
        val objHalfAngle = asin(sinHalf)
        val halfFovRad = Math.toRadians((fovYDegrees * 0.5).coerceIn(5.0, 85.0)).toFloat()
        val angularFraction = (objHalfAngle / halfFovRad).coerceIn(0f, 1f)
        val alignmentPenalty = if (fwdDist > 0f) {
            (fwdDist / dist.coerceAtLeast(1e-4f)).coerceIn(0.25f, 1f)
        } else {
            0.35f
        }
        val fillPct = (angularFraction * angularFraction * 100f * alignmentPenalty).coerceIn(0f, 100f)
        return ScreenCoverageMetrics(
            distanceMeters = dist,
            inFront = true,
            cameraInsideBounds = false,
            screenFillPercent = fillPct,
        )
    }

    fun buildAutoDisplayName(
        localId: Long,
        rawSimName: String?,
        hoverText: String?,
        category: SceneObjectCategory,
        attachmentPointName: String?,
        ownerName: String?,
        geometryKind: String,
        params: PrimParams?,
    ): String {
        val cleanName = rawSimName?.trim()?.takeIf { it.isNotEmpty() }
        val cleanHover = hoverText?.lineSequence()?.map { it.trim() }?.firstOrNull { it.isNotEmpty() }?.take(36)
        val labelCore = cleanName ?: cleanHover
        return when (category) {
            SceneObjectCategory.SELF_AVATAR ->
                "You (${labelCore ?: "Avatar #$localId"})"

            SceneObjectCategory.OTHER_AVATAR ->
                "Avatar: ${labelCore ?: "#$localId"}"

            SceneObjectCategory.SELF_ATTACHMENT -> {
                val pt = attachmentPointName ?: "Body"
                if (labelCore != null) "Worn [$pt]: $labelCore" else "Worn [$pt] #$localId"
            }

            SceneObjectCategory.OTHER_ATTACHMENT -> {
                val pt = attachmentPointName ?: "Body"
                val owner = ownerName?.let { "$it · " } ?: ""
                if (labelCore != null) "$owner[$pt]: $labelCore" else "${owner}Att [$pt] #$localId"
            }

            SceneObjectCategory.PARTICLE_EMITTER ->
                if (labelCore != null) "Particles: $labelCore" else "Particle Emitter #$localId"

            SceneObjectCategory.WATER_PRIM ->
                if (labelCore != null) "Water Prim: $labelCore" else "Water Prim #$localId"

            SceneObjectCategory.WORLD_SCULPT ->
                if (labelCore != null) "Sculpt: $labelCore" else "Sculpt Prim #$localId"

            SceneObjectCategory.WORLD_MESH ->
                if (labelCore != null) "Mesh: $labelCore" else "Mesh Obj #$localId"

            SceneObjectCategory.WORLD_PRIM -> {
                val shapeHint = if (labelCore == null && params != null) {
                    " (c=${params.pathCurve}/p=${params.profileCurve})"
                } else {
                    ""
                }
                if (labelCore != null) labelCore else "$geometryKind #$localId$shapeHint"
            }
        }
    }

    fun classifyLabels(
        category: SceneObjectCategory,
        renderState: String,
        scale: Vec3,
        boundingRadius: Float,
        coverage: ScreenCoverageMetrics,
        rawSimName: String?,
        skinningMode: String,
        geometryKind: String,
        meshAnomalySummary: String?,
        faces: List<DrawnFaceDiagnostics>,
        pcode: Int = PCode.PRIM,
    ): Pair<List<SceneDiagnosticLabel>, Int> {
        val labels = LinkedHashSet<SceneDiagnosticLabel>()

        if (coverage.cameraInsideBounds) {
            labels += SceneDiagnosticLabel.CAMERA_INSIDE_BOUNDS
        }
        if (coverage.screenFillPercent >= 40f) {
            labels += SceneDiagnosticLabel.SCREEN_FILL_DOMINANT
        } else if (coverage.distanceMeters <= 2.5f && boundingRadius >= 0.45f) {
            labels += SceneDiagnosticLabel.CAMERA_PROXIMATE_BLOCKER
        }

        if (scale.x <= 0f || scale.y <= 0f || scale.z <= 0f) {
            labels += SceneDiagnosticLabel.NEGATIVE_SCALE
        }
        if (pcode != PCode.AVATAR && (maxOf(abs(scale.x), abs(scale.y), abs(scale.z)) >= 15f || boundingRadius >= 12f)) {
            labels += SceneDiagnosticLabel.LARGE_WORLD_SCALE
        }
        if (!meshAnomalySummary.isNullOrBlank()) {
            labels += SceneDiagnosticLabel.MESH_ANOMALY
        }

        when (category) {
            SceneObjectCategory.SELF_AVATAR -> labels += SceneDiagnosticLabel.SELF_AVATAR_OR_ATTACHMENT

            SceneObjectCategory.SELF_ATTACHMENT -> {
                labels += SceneDiagnosticLabel.SELF_AVATAR_OR_ATTACHMENT
                labels += if (skinningMode == "GPU" || skinningMode == "CPU") {
                    SceneDiagnosticLabel.RIGGED_ATTACHMENT
                } else {
                    SceneDiagnosticLabel.STATIC_ATTACHMENT
                }
            }

            SceneObjectCategory.OTHER_AVATAR -> labels += SceneDiagnosticLabel.OTHER_AVATAR_OR_ATTACHMENT

            SceneObjectCategory.OTHER_ATTACHMENT -> {
                labels += SceneDiagnosticLabel.OTHER_AVATAR_OR_ATTACHMENT
                labels += if (skinningMode == "GPU" || skinningMode == "CPU") {
                    SceneDiagnosticLabel.RIGGED_ATTACHMENT
                } else {
                    SceneDiagnosticLabel.STATIC_ATTACHMENT
                }
            }

            SceneObjectCategory.PARTICLE_EMITTER -> labels += SceneDiagnosticLabel.PARTICLE_EMITTER

            SceneObjectCategory.WATER_PRIM -> labels += SceneDiagnosticLabel.WATER_PRIM_SURFACE

            SceneObjectCategory.WORLD_SCULPT -> labels += SceneDiagnosticLabel.SCULPT_PRIM

            SceneObjectCategory.WORLD_MESH -> labels += SceneDiagnosticLabel.MESH_ASSET

            SceneObjectCategory.WORLD_PRIM -> labels += SceneDiagnosticLabel.PROCEDURAL_PRIM
        }

        when (geometryKind) {
            "Sculpt" -> labels += SceneDiagnosticLabel.SCULPT_PRIM
            "LLMesh" -> labels += SceneDiagnosticLabel.MESH_ASSET
            "Prim" -> labels += SceneDiagnosticLabel.PROCEDURAL_PRIM
        }

        when (skinningMode) {
            "GPU" -> labels += SceneDiagnosticLabel.GPU_SKINNED
            "CPU" -> labels += SceneDiagnosticLabel.CPU_SKINNED
            "JellyDoll" -> labels += SceneDiagnosticLabel.JELLY_DOLL
        }

        if (renderState.startsWith("PENDING")) labels += SceneDiagnosticLabel.PENDING_ASSET
        if (renderState.startsWith("FAILED")) labels += SceneDiagnosticLabel.FAILED_ASSET
        if (renderState == "FRUSTUM_CULLED" || renderState == "HIDDEN_BY_FILTER") {
            labels += SceneDiagnosticLabel.FRUSTUM_CULLED_OR_FILTERED
        }
        if (rawSimName.isNullOrBlank()) labels += SceneDiagnosticLabel.UNRESOLVED_NAME

        for (f in faces) {
            val isDrawnFace = !f.hidden && f.shaderPath != "not_drawn"
            if (isDrawnFace && (f.shaderPath == "prim_blend" || f.shaderPath == "prim_blend_2pass")) {
                labels += SceneDiagnosticLabel.UNLIT_ALPHA_BLEND
            }
            if (isDrawnFace && f.alpha <= 0.01f && f.pbrAlphaMode != "OPAQUE") {
                labels += SceneDiagnosticLabel.ZERO_ALPHA_NOT_HIDDEN
            }
            if (f.pbrAlphaMode != null) labels += SceneDiagnosticLabel.PBR_MATERIAL
            if (f.isInvisibleTexUuid) labels += SceneDiagnosticLabel.INVISIBLE_TEX_UUID
            if (isDrawnFace &&
                (
                    f.shaderPath == "prim" ||
                        f.shaderPath == "prim_blend" ||
                        f.shaderPath == "prim_blend_2pass" ||
                        f.shaderPath == "prim_lit" ||
                        f.shaderPath == "prim_lit_blend" ||
                        f.shaderPath == "prim_lit_blend_2pass"
                    ) &&
                f.textureId == null &&
                f.colorR > 0.90f && f.colorG > 0.90f && f.colorB > 0.90f && f.alpha > 0.25f
            ) {
                labels += SceneDiagnosticLabel.UNLIT_WHITE_UNTEXTURED
            }
            if (f.textureState == "pending") {
                labels += SceneDiagnosticLabel.PENDING_ASSET
            }
        }

        val ordered = labels.sortedWith(compareByDescending<SceneDiagnosticLabel> { it.isSuspect }.thenByDescending { it.weight })
        val maxAxisScale = maxOf(abs(scale.x), abs(scale.y), abs(scale.z))
        val isDistantMegaShell = pcode != PCode.AVATAR && coverage.distanceMeters > 50f && maxAxisScale >= 100f
        val rawScore = ordered.sumOf { it.weight } + coverage.screenFillPercent.toInt()
        val nearBonus = when {
            coverage.distanceMeters <= 25f && (coverage.inFront || coverage.cameraInsideBounds) -> 250
            coverage.distanceMeters <= 25f -> 100
            else -> 0
        }
        val score = if (isDistantMegaShell) maxOf(50, rawScore - 1650) else rawScore + nearBonus
        return ordered to score
    }

    /**
     * Cast a multi-hit diagnostic ray against all rendered entities (including self avatar and worn
     * attachments) returning hits sorted front-to-back. Also matches entities whose bounds enclose
     * the ray origin so an inside-the-camera shell is always surfaced as Hit #1.
     */
    fun intersectDiagnosticEntities(
        ray: Ray3,
        entities: List<RayTestableEntity>,
        maxDistance: Float = 256f,
    ): List<DiagnosticPickHit> {
        val hits = ArrayList<DiagnosticPickHit>()
        for (entity in entities) {
            val half = entity.boundingHalfExtents
            val radiusSq = half.x * half.x + half.y * half.y + half.z * half.z
            val radius = sqrt(radiusSq)
            val toCenter = entity.worldCenter - ray.origin
            val proj = toCenter.dot(ray.dir)
            if (proj + radius < 0f || proj - radius > maxDistance) continue
            val perpSq = toCenter.dot(toCenter) - proj * proj
            if (perpSq > radiusSq * 1.15f + 0.01f) continue

            val invRot = entity.worldRot.inverse()
            val localOrigin = invRot.rotate(ray.origin - entity.worldCenter)
            val localDir = invRot.rotate(ray.dir)

            val boxRange = intersectBoxRange(localOrigin, localDir, half)
            val diag = entity.diagnostics
            if (boxRange == null && !diag.cameraInsideBounds) continue

            val faces = entity.faces
            if (!faces.isNullOrEmpty()) {
                val triHit = WorldPicker.intersectMeshFaces(
                    localOrigin = localOrigin,
                    localDir = localDir,
                    scale = entity.scale,
                    faces = faces,
                    maxT = maxDistance,
                    minDist = DIAGNOSTIC_MIN_PICK_DIST,
                )
                if (triHit != null) {
                    hits += DiagnosticPickHit(
                        obj = diag,
                        hitDistanceMeters = triHit.t,
                        hitPoint = ray.pointAt(triHit.t),
                        faceIndex = triHit.faceIndex,
                        hitSource = if (diag.cameraInsideBounds) "Triangle (Inside Bounds)" else "Triangle",
                    )
                    continue
                }
            }

            if (boxRange != null) {
                val hitDist = if (boxRange.first >= 0.02f) boxRange.first else max(0f, boxRange.second)
                hits += DiagnosticPickHit(
                    obj = diag,
                    hitDistanceMeters = hitDist,
                    hitPoint = ray.pointAt(hitDist),
                    faceIndex = 0,
                    hitSource = if (diag.cameraInsideBounds) "Bounds-Enclosing" else "OBB",
                )
            } else if (diag.cameraInsideBounds) {
                hits += DiagnosticPickHit(
                    obj = diag,
                    hitDistanceMeters = 0f,
                    hitPoint = ray.origin,
                    faceIndex = 0,
                    hitSource = "Camera-Inside Sphere",
                )
            }
        }
        hits.sortWith(compareBy<DiagnosticPickHit> { !it.obj.cameraInsideBounds }.thenBy { it.hitDistanceMeters })
        return hits
    }

    private fun intersectBoxRange(origin: Vec3, dir: Vec3, half: Vec3): Pair<Float, Float>? {
        var tMin = -Float.MAX_VALUE
        var tMax = Float.MAX_VALUE
        fun slab(o: Float, d: Float, h: Float): Boolean {
            if (abs(d) < 1e-7f) return o >= -h && o <= h
            val invD = 1f / d
            var t1 = (-h - o) * invD
            var t2 = (h - o) * invD
            if (t1 > t2) {
                val tmp = t1
                t1 = t2
                t2 = tmp
            }
            if (t1 > tMin) tMin = t1
            if (t2 < tMax) tMax = t2
            return tMin <= tMax
        }
        if (!slab(origin.x, dir.x, half.x)) return null
        if (!slab(origin.y, dir.y, half.y)) return null
        if (!slab(origin.z, dir.z, half.z)) return null
        if (tMax < 0f) return null
        return tMin to tMax
    }
}

object SceneDiagnosticsFormatter {
    const val JSON_SCHEMA_VERSION: Int = 1

    private val prettyJson = Json {
        prettyPrint = true
        encodeDefaults = true
        explicitNulls = true
    }

    private val compactJson = Json {
        prettyPrint = false
        encodeDefaults = true
        explicitNulls = true
    }

    private fun f2(v: Float): String = String.format(Locale.US, "%.2f", v)
    private fun f3(v: Float): String = String.format(Locale.US, "%.3f", v)
    private fun cleanFloat(v: Float): Float = if (v.isFinite()) v else 0f
    private fun cleanNullableFloat(v: Float?): Float? = v?.takeIf { it.isFinite() }
    private fun cleanStr(s: String): String = BugReportSanitizer.sanitize(s)
    private fun cleanNullableStr(s: String?): String? = s?.let(BugReportSanitizer::sanitize)

    /**
     * Serializes [snapshot] into deterministic, versioned JSON suitable for automated
     * performance regression harnesses without Markdown scraping.
     *
     * Never emits device-identifying strings or unsanitized secrets/PII. Unmeasured PSS values
     * (`< 0`) are serialized as `null`.
     */
    fun toJson(
        snapshot: SceneDiagnosticsSnapshot,
        prettyPrint: Boolean = true,
    ): String {
        val labelCounts = LinkedHashMap<String, Int>()
        for (obj in snapshot.objects) {
            for (lbl in obj.labels) {
                labelCounts[lbl.tag] = (labelCounts[lbl.tag] ?: 0) + 1
            }
        }
        val sortedLabels = labelCounts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { JsonLabelCount(tag = it.key, count = it.value) }

        val dto = JsonSceneDiagnosticsReport(
            schemaVersion = JSON_SCHEMA_VERSION,
            timestampMs = snapshot.timestampMs,
            timestampUtc = Instant.ofEpochMilli(snapshot.timestampMs).toString(),
            regionName = cleanStr(snapshot.regionName),
            waterHeight = cleanFloat(snapshot.waterHeight),
            camera = JsonCameraState(
                mode = cleanStr(snapshot.cameraMode),
                fovDegrees = cleanFloat(snapshot.fovDegrees),
                drawDistanceMeters = cleanFloat(snapshot.drawDistanceMeters),
                eye = JsonVec3(
                    x = cleanFloat(snapshot.cameraEye.x),
                    y = cleanFloat(snapshot.cameraEye.y),
                    z = cleanFloat(snapshot.cameraEye.z),
                ),
                lookAt = JsonVec3(
                    x = cleanFloat(snapshot.cameraLookAt.x),
                    y = cleanFloat(snapshot.cameraLookAt.y),
                    z = cleanFloat(snapshot.cameraLookAt.z),
                ),
            ),
            counts = JsonSceneCounts(
                drawn = snapshot.drawnCount,
                inSightTotal = snapshot.inSightTotalCount,
                regionObjects = snapshot.regionObjectCount,
                avatars = snapshot.avatarsCount,
                attachments = snapshot.attachmentsCount,
                particles = snapshot.particlesCount,
                lights = snapshot.lightsCount,
            ),
            environment = JsonEnvironmentLayers(
                skyEnabled = snapshot.skyEnabled,
                cloudsActive = snapshot.cloudsActive,
                starsActive = snapshot.starsActive,
                terrainActive = snapshot.terrainActive,
                waterActive = snapshot.waterActive,
            ),
            pipeline = snapshot.pipelineTelemetry?.let { pt ->
                JsonRenderPipelineTelemetry(
                    backendLabel = cleanStr(pt.backendLabel),
                    postProcessingEnabled = pt.postProcessingEnabled,
                    toneMapping = cleanNullableStr(pt.toneMapping),
                    bloomEnabled = pt.bloomEnabled,
                    bloomStrength = cleanNullableFloat(pt.bloomStrength),
                    bloomLevels = pt.bloomLevels,
                    bloomHighlightClamp = cleanNullableFloat(pt.bloomHighlightClamp),
                    viewFogEnabled = pt.viewFogEnabled,
                    viewFogIblColor = pt.viewFogIblColor,
                    dynamicResolutionEnabled = pt.dynamicResolutionEnabled,
                    maxRenderScalePercent = pt.maxRenderScalePercent,
                    auroraSkyActive = pt.auroraSkyActive,
                    godRaysActive = pt.godRaysActive,
                    godRaysStrength = cleanNullableFloat(pt.godRaysStrength),
                    refractionPassActive = pt.refractionPassActive,
                    shaderVariantsWarmed = pt.shaderVariantsWarmed,
                    shaderVariantsScheduled = pt.shaderVariantsScheduled,
                    skipFrameIdleCount = pt.skipFrameIdleCount,
                    skipFrameSpuriousCount = pt.skipFrameSpuriousCount,
                    skipFrameDisplayStuffedCount = pt.skipFrameDisplayStuffedCount,
                    skipFrameReclaimMemoryCount = pt.skipFrameReclaimMemoryCount,
                )
            },
            frameTelemetry = snapshot.frameTelemetry?.let { ft ->
                JsonFramePerformanceTelemetry(
                    fps = ft.fps,
                    targetFps = ft.targetFps,
                    meanFrameMs = cleanFloat(ft.meanFrameMs),
                    cpuFrameMs = cleanFloat(ft.cpuFrameMs),
                    gpuFrameMs = cleanFloat(ft.gpuFrameMs),
                    percentiles = JsonFramePercentiles(
                        p50Ms = cleanFloat(ft.p50FrameMs),
                        p95Ms = cleanFloat(ft.p95FrameMs),
                        p99Ms = cleanFloat(ft.p99FrameMs),
                    ),
                    jankFrames = ft.jankFrames,
                    sampleCount = ft.sampleCount,
                    jankPercent = cleanFloat(ft.jankPercent),
                    uiToSwapMs = cleanFloat(ft.uiToSwapMs),
                    source = cleanStr(ft.source),
                    phases = JsonFramePhases(
                        syncMs = cleanFloat(ft.syncPhaseMs),
                        avatarSkinMs = cleanFloat(ft.avatarSkinPhaseMs),
                        uiMs = cleanFloat(ft.uiPhaseMs),
                        swapMs = cleanFloat(ft.swapPhaseMs),
                    ),
                    drawLoad = JsonDrawLoad(
                        drawCalls = ft.drawCalls,
                        triangleCount = ft.triangleCount,
                        kTris = cleanFloat(ft.kTris),
                    ),
                    memory = JsonMemoryAccounting(
                        textureMb = ft.textureMemoryMb,
                        geometryMb = ft.geometryMemoryMb,
                        shadowBufferMb = ft.shadowBufferMemoryMb,
                        trackedGpuMb = ft.trackedGpuMemoryMb,
                        nativePssMb = ft.nativePssMb.takeIf { it >= 0 },
                        graphicsPssMb = ft.graphicsPssMb.takeIf { it >= 0 },
                        totalPssMb = ft.totalPssMb.takeIf { it >= 0 },
                    ),
                    gpu = JsonGpuDurationTelemetry(
                        meanMs = cleanNullableFloat(ft.gpuDurationMeanMs),
                        p50Ms = cleanNullableFloat(ft.gpuDurationP50Ms),
                        p95Ms = cleanNullableFloat(ft.gpuDurationP95Ms),
                        sampleCount = ft.gpuDurationSampleCount,
                        source = cleanNullableStr(ft.gpuDurationSource),
                    ),
                )
            },
            uiFrameTelemetry = snapshot.uiFrameTelemetry?.let { ui ->
                JsonUiFramePerformanceTelemetry(
                    cpuFrameMs = cleanFloat(ui.cpuFrameMs),
                    gpuFrameMs = cleanFloat(ui.gpuFrameMs),
                    percentiles = JsonFramePercentiles(
                        p50Ms = cleanFloat(ui.p50FrameMs),
                        p95Ms = cleanFloat(ui.p95FrameMs),
                        p99Ms = cleanFloat(ui.p99FrameMs),
                    ),
                    uiToSwapMs = cleanFloat(ui.uiToSwapMs),
                    jankFrames = ui.jankFrames,
                    sampleCount = ui.sampleCount,
                    jankPercent = cleanFloat(ui.jankPercent),
                    source = cleanStr(ui.source),
                    gpu = JsonGpuDurationTelemetry(
                        meanMs = cleanNullableFloat(ui.gpuDurationMeanMs),
                        p50Ms = cleanNullableFloat(ui.gpuDurationP50Ms),
                        p95Ms = cleanNullableFloat(ui.gpuDurationP95Ms),
                        sampleCount = ui.gpuDurationSampleCount,
                        source = cleanNullableStr(ui.gpuDurationSource),
                    ),
                )
            },
            networkDiagnosticsTelemetry = snapshot.networkDiagnosticsTelemetry?.let { nt ->
                JsonNetworkDiagnosticsTelemetry(
                    simFps = cleanNullableFloat(nt.simFps),
                    timeDilation = cleanNullableFloat(nt.timeDilation),
                    physicsFps = cleanNullableFloat(nt.physicsFps),
                    pingRttMs = nt.pingRttMs?.takeIf { it >= 0L },
                    packetLossRatio = cleanNullableFloat(nt.packetLossRatio),
                    packetsSentCount = nt.packetsSentCount?.takeIf { it >= 0L },
                    packetsResentCount = nt.packetsResentCount?.takeIf { it >= 0L },
                    packetsLostCount = nt.packetsLostCount?.takeIf { it >= 0L },
                    activeAgents = nt.activeAgents?.takeIf { it >= 0 },
                    activeScripts = nt.activeScripts?.takeIf { it >= 0 },
                    eventQueueLatencyMs = nt.eventQueueLatencyMs?.takeIf { it >= 0L },
                )
            },
            textureDecodeTelemetry = snapshot.textureDecodeTelemetry?.let { td ->
                JsonTextureDecodeTelemetry(
                    j2kDecodeCount = td.j2kDecodeCount.coerceAtLeast(0L),
                    j2kMeanDecodeMs = cleanNullableFloat(td.j2kMeanDecodeMs),
                    j2kP95DecodeMs = cleanNullableFloat(td.j2kP95DecodeMs),
                    j2kLastDecodeMs = cleanNullableFloat(td.j2kLastDecodeMs),
                    j2kNativeDecodeCount = td.j2kNativeDecodeCount.coerceAtLeast(0L),
                    j2kDecodeMegapixelsPerSec = cleanNullableFloat(td.j2kDecodeMegapixelsPerSec)?.coerceAtLeast(0f),
                    j2kDecodeMegabytesPerSec = cleanNullableFloat(td.j2kDecodeMegabytesPerSec)?.coerceAtLeast(0f),
                    textureCacheHits = td.textureCacheHits.coerceAtLeast(0L),
                    textureCacheMisses = td.textureCacheMisses.coerceAtLeast(0L),
                    textureCacheHitRate = cleanNullableFloat(td.textureCacheHitRate),
                )
            },
            assetTelemetry = snapshot.assetTelemetry?.let { at ->
                fun mapFetcher(f: AssetFetcherTelemetry) = JsonAssetFetcherTelemetry(
                    ramHits = f.ramHits,
                    diskHits = f.diskHits,
                    rawRamHits = f.rawRamHits,
                    rawDiskHits = f.rawDiskHits,
                    misses = f.misses,
                    coalescedJoins = f.coalescedJoins,
                    httpErrors = f.httpErrors,
                    windowHttpErrorRate = cleanFloat(f.windowHttpErrorRate).coerceIn(0f, 1f),
                    activeHttpRequests = f.activeHttpRequests,
                    pending = f.pending,
                    decodeCount = f.decodeCount,
                    decodeAvgMs = cleanFloat(f.decodeAvgMs),
                    decodeMaxMs = cleanFloat(f.decodeMaxMs),
                    decodeLastMs = cleanFloat(f.decodeLastMs),
                    httpFetchCount = f.httpFetchCount,
                    httpFetchAvgMs = cleanFloat(f.httpFetchAvgMs),
                    httpFetchMaxMs = cleanFloat(f.httpFetchMaxMs),
                    httpFetchLastMs = cleanFloat(f.httpFetchLastMs),
                    httpBytesIn = f.httpBytesIn.coerceAtLeast(0L),
                    httpInKbps = cleanFloat(f.httpInKbps).coerceAtLeast(0f),
                    ramHitRate = f.ramHitRate?.let(::cleanFloat),
                    diskHitRate = f.diskHitRate?.let(::cleanFloat),
                )
                JsonAssetPipelineTelemetry(
                    textures = mapFetcher(at.textures),
                    meshes = mapFetcher(at.meshes),
                    materials = mapFetcher(at.materials),
                    sculpts = mapFetcher(at.sculpts),
                    texturePreloadPending = at.texturePreloadPending,
                    totalRamHits = at.totalRamHits,
                    totalDiskHits = at.totalDiskHits,
                    totalMisses = at.totalMisses,
                    totalCoalescedJoins = at.totalCoalescedJoins,
                    totalHttpErrors = at.totalHttpErrors,
                    totalHttpBytesIn = at.totalHttpBytesIn.coerceAtLeast(0L),
                    totalHttpInKbps = cleanFloat(at.totalHttpInKbps).coerceAtLeast(0f),
                    ramHitRate = at.ramHitRate?.let(::cleanFloat),
                    diskHitRate = at.diskHitRate?.let(::cleanFloat),
                    overallCacheHitRate = at.overallCacheHitRate?.let(::cleanFloat),
                    windowHttpErrorRate = cleanFloat(at.windowHttpErrorRate).coerceIn(0f, 1f),
                )
            },
            networkTelemetry = snapshot.networkTelemetry?.let { nt ->
                JsonNetworkTelemetry(
                    udpInKbps = cleanFloat(nt.udpInKbps),
                    udpOutKbps = cleanFloat(nt.udpOutKbps),
                    bytesIn = nt.bytesIn,
                    bytesOut = nt.bytesOut,
                    packetsSent = nt.packetsSent,
                    packetsReceived = nt.packetsReceived,
                    packetsResent = nt.packetsResent,
                    packetsLost = nt.packetsLost,
                    packetLossRatio = cleanFloat(nt.packetLossRatio),
                    windowPacketLossRatio = cleanFloat(nt.windowPacketLossRatio),
                    windowResendRate = cleanFloat(nt.windowResendRate).coerceIn(0f, 1f),
                    windowSeconds = cleanFloat(nt.windowSeconds),
                    pingRttMs = nt.pingRttMs,
                    eventQueuePollCount = nt.eventQueuePollCount,
                    eventQueueLastPollMs = nt.eventQueueLastPollMs,
                    eventQueueAvgPollMs = nt.eventQueueAvgPollMs?.let(::cleanFloat),
                    eventQueueMaxPollMs = nt.eventQueueMaxPollMs,
                    eventQueueIdleTimeouts = nt.eventQueueIdleTimeouts,
                    eventQueueErrorPollCount = nt.eventQueueErrorPollCount,
                )
            },
            streamerStats = snapshot.streamerStats?.let { st ->
                JsonTextureStreamerStats(
                    queuedCount = st.queuedCount,
                    activeCount = st.activeCount,
                    readyForGpuCount = st.readyForGpuCount,
                    readyForGpuBytes = st.readyForGpuBytes,
                    asyncStreamsCompleted = st.asyncStreamsCompleted,
                    asyncPrefetchesCompleted = st.asyncPrefetchesCompleted,
                    failedStreams = st.failedStreams,
                    workerPoolCoreSize = st.workerPoolCoreSize,
                    workerPoolMaxSize = st.workerPoolMaxSize,
                )
            },
            simTelemetry = snapshot.simTelemetry?.let { sim ->
                JsonSimTelemetry(
                    simFps = sim.simFps?.let(::cleanFloat),
                    timeDilation = sim.timeDilation?.let(::cleanFloat),
                    physicsFps = sim.physicsFps?.let(::cleanFloat),
                    pingRttMs = sim.pingRttMs,
                    packetLossRatio = cleanFloat(sim.packetLossRatio),
                    activeAgents = sim.activeAgents,
                    activeScripts = sim.activeScripts,
                    updatedAtMs = sim.updatedAtMs,
                    frameTimeMs = sim.frameTimeMs?.let(::cleanFloat),
                    netTimeMs = sim.netTimeMs?.let(::cleanFloat),
                    physicsTimeMs = sim.physicsTimeMs?.let(::cleanFloat),
                    scriptsTimeMs = sim.scriptsTimeMs?.let(::cleanFloat),
                    agentTimeMs = sim.agentTimeMs?.let(::cleanFloat),
                    imageTimeMs = sim.imageTimeMs?.let(::cleanFloat),
                )
            },
            thermalGovernor = snapshot.thermalGovernor?.let { tg ->
                JsonThermalGovernorTelemetry(
                    budgetTier = cleanStr(tg.budgetTier),
                    emaFrameTimeMs = cleanFloat(tg.emaFrameTimeMs),
                    targetFrameTimeMs = cleanFloat(tg.targetFrameTimeMs),
                    thermalPressure = cleanStr(tg.thermalPressure),
                    thermalHeadroom = tg.thermalHeadroom?.takeIf { it.isFinite() && it >= 0f }?.let(::cleanFloat),
                    thermalHeadroomTier = cleanStr(tg.thermalHeadroomTier),
                    effectiveBatterySaver = tg.effectiveBatterySaver,
                    androidGameMode = cleanStr(tg.androidGameMode),
                    preferPowerEfficiency = tg.preferPowerEfficiency,
                    gpuOverloaded = tg.gpuOverloaded,
                )
            },
            avatarComplexity = snapshot.avatarComplexity?.let { arc ->
                JsonAvatarComplexitySummary(
                    nearbyAvatarCount = arc.nearbyAvatarCount.coerceAtLeast(0),
                    totalNearbyArc = arc.totalNearbyArc.coerceAtLeast(0L),
                    selfArc = arc.selfArc?.coerceAtLeast(0),
                    jellyDollCount = arc.jellyDollCount.coerceAtLeast(0),
                    overLimitCount = arc.overLimitCount.coerceAtLeast(0),
                    maxComplexityLimit = arc.maxComplexityLimit.coerceAtLeast(0),
                    topHeaviestAvatars = arc.topHeaviestAvatars.take(AvatarComplexitySummary.DEFAULT_TOP_HEAVIEST_LIMIT).map { entry ->
                        JsonAvatarComplexityEntry(
                            avatarId = entry.avatarId.toString(),
                            score = entry.score.coerceAtLeast(0),
                            attachmentCount = entry.attachmentCount.coerceAtLeast(0),
                            triangleEstimate = entry.triangleEstimate.coerceAtLeast(0),
                            isJellyDoll = entry.isJellyDoll,
                            isOverLimit = entry.isOverLimit,
                            isCrasherSpike = entry.isCrasherSpike,
                            isSelf = entry.isSelf,
                        )
                    },
                )
            },
            gpuTextureEvictions = snapshot.gpuTextureEvictions,
            gpuTextureEvictedBytes = snapshot.gpuTextureEvictedBytes,
            materialStatuses = snapshot.materialStatuses
                .sortedBy { it.name }
                .map { m ->
                    JsonMaterialStatus(
                        name = cleanStr(m.name),
                        source = cleanStr(m.source),
                        sizeBytes = m.sizeBytes,
                        compileMs = m.compileMs,
                        error = cleanNullableStr(m.error),
                    )
                },
            labelSummary = sortedLabels,
            objects = snapshot.objects.map { obj ->
                JsonSceneObject(
                    localId = obj.localId,
                    fullId = cleanNullableStr(obj.fullId),
                    displayName = cleanStr(obj.displayName),
                    category = obj.category.name,
                    renderState = cleanStr(obj.renderState),
                    distanceMeters = cleanFloat(obj.distanceMeters),
                    screenFillPercent = cleanFloat(obj.screenFillPercent),
                    inFrustum = obj.inFrustum,
                    cameraInsideBounds = obj.cameraInsideBounds,
                    geometryKind = cleanStr(obj.geometryKind),
                    lod = cleanNullableStr(obj.lod),
                    skinningMode = cleanStr(obj.skinningMode),
                    suspectScore = obj.suspectScore,
                    labels = obj.labels.map { it.tag }.sorted(),
                    faceCount = obj.faces.size,
                )
            },
        )
        return (if (prettyPrint) prettyJson else compactJson).encodeToString(dto)
    }

    fun toFullSceneMarkdown(snapshot: SceneDiagnosticsSnapshot): String = toMarkdown(snapshot = snapshot, maxDetailedObjects = Int.MAX_VALUE, fullScene = true)

    fun toMarkdown(
        snapshot: SceneDiagnosticsSnapshot,
        maxDetailedObjects: Int = 150,
        fullScene: Boolean = false,
    ): String {
        val nearLimit = if (fullScene) Int.MAX_VALUE else 60
        val anomalyLimit = if (fullScene) Int.MAX_VALUE else 60
        val emitterLimit = if (fullScene) Int.MAX_VALUE else 40
        val suspectLimit = if (fullScene) Int.MAX_VALUE else 25
        val detailLimit = if (fullScene) Int.MAX_VALUE else maxDetailedObjects.coerceAtLeast(0)
        val faceLimit = if (fullScene) Int.MAX_VALUE else 16

        val raw = buildString {
            appendLine(
                if (fullScene) {
                    "# Linkpoint Full 3D Scene Diagnostic Report"
                } else {
                    "# Linkpoint 3D In-Sight Self-Diagnostic Report"
                },
            )
            appendLine()
            appendLine("- **Timestamp (UTC):** `${Instant.ofEpochMilli(snapshot.timestampMs)}`")
            appendLine("- **Capture Scope:** ${if (fullScene) "Full 3D Region Scene (${snapshot.objects.size} of ${snapshot.regionObjectCount} scene objects)" else "In-Sight & Proximate Scene"}")
            appendLine("- **Region:** `${snapshot.regionName}` · **Water Height:** `${f2(snapshot.waterHeight)} m`")
            appendLine("- **Camera Mode:** `${snapshot.cameraMode}` · **FOV:** `${f2(snapshot.fovDegrees)}°` · **Draw Distance:** `${f2(snapshot.drawDistanceMeters)} m`")
            appendLine("- **Camera Eye:** `(${f2(snapshot.cameraEye.x)}, ${f2(snapshot.cameraEye.y)}, ${f2(snapshot.cameraEye.z)})` → **LookAt:** `(${f2(snapshot.cameraLookAt.x)}, ${f2(snapshot.cameraLookAt.y)}, ${f2(snapshot.cameraLookAt.z)})`")
            appendLine("- **Counts:** Drawn=${snapshot.drawnCount}, Captured Objects=${snapshot.inSightTotalCount}, Total Region Objects=${snapshot.regionObjectCount} · Avatars=${snapshot.avatarsCount}, Attachments=${snapshot.attachmentsCount}, Particles=${snapshot.particlesCount}, Lights=${snapshot.lightsCount}")
            appendLine("- **Environment Layers:** Sky=${snapshot.skyEnabled}, Clouds=${snapshot.cloudsActive}, Stars=${snapshot.starsActive}, Terrain=${snapshot.terrainActive}, Water=${snapshot.waterActive}")

            val f = snapshot.filter
            appendLine(
                "- **Active Layer Filters:** SelfAv=${f.showSelfAvatar}, HideSelfMouselook=${f.hideSelfInMouselook}, " +
                    "MouselookSelfVis=${f.mouselookSelfVisibility.name}, SelfAtt=${f.showSelfAttachments}, " +
                    "OtherAv=${f.showOtherAvatars}, OtherAtt=${f.showOtherAttachments}, Meshes=${f.showMeshes}, Sculpts=${f.showSculpts}, " +
                    "Prims=${f.showPrims}, ReflectionProbes=${f.showReflectionProbes}, Particles=${f.showParticles}, Terrain=${f.showTerrain}, Water=${f.showWater}, Sky=${f.showSky}, " +
                    "CloudsStars=${f.showCloudsAndStars}, Aurora=${f.showSkyAurora}, GodRays=${f.showGodRays}, " +
                    "FilamentBloom=${f.showFilamentBloom}, FilamentViewFog=${f.showFilamentViewFog}, DynRes=${f.enableDynamicResolution}, " +
                    "HiddenIDs=${f.hiddenLocalIds.size}, Isolated=${f.isolatedLocalId ?: "none"}",
            )
            snapshot.pipelineTelemetry?.let { pt ->
                appendLine()
                appendLine("## Render Pipeline & Post-Processing Telemetry")
                val postProc = pt.postProcessingEnabled?.toString() ?: "—"
                val toneMap = pt.toneMapping ?: "—"
                val bloomOn = pt.bloomEnabled?.toString() ?: "—"
                val bloomStr = pt.bloomStrength?.let { f3(it) } ?: "—"
                val bloomLvls = pt.bloomLevels?.toString() ?: "—"
                val bloomClamp = pt.bloomHighlightClamp?.let { f2(it) } ?: "—"
                val fogOn = pt.viewFogEnabled?.toString() ?: "—"
                val fogIbl = pt.viewFogIblColor?.toString() ?: "—"
                val dynRes = pt.dynamicResolutionEnabled?.toString() ?: "—"
                val maxScale = pt.maxRenderScalePercent?.let { "$it%" } ?: "—"
                val aurora = pt.auroraSkyActive?.toString() ?: "—"
                val godRays = pt.godRaysActive?.toString() ?: "—"
                val godRaysStr = pt.godRaysStrength?.let { f3(it) } ?: "—"
                val refraction = pt.refractionPassActive?.toString() ?: "—"
                val warmed = pt.shaderVariantsWarmed?.toString() ?: "—"
                val scheduled = pt.shaderVariantsScheduled?.toString() ?: "—"
                appendLine("- **Backend:** `${pt.backendLabel}` · **Post-Processing:** `$postProc` · **Tone Mapping:** `$toneMap`")
                appendLine("- **Bloom:** enabled=`$bloomOn`, strength=`$bloomStr`, levels=`$bloomLvls`, highlightClamp=`$bloomClamp`")
                appendLine("- **Filament View Fog:** enabled=`$fogOn`, iblColor=`$fogIbl`")
                appendLine("- **Dynamic Resolution:** enabled=`$dynRes`, maxScale=`$maxScale`")
                appendLine("- **Atmosphere & Offscreen Passes:** auroraSky=`$aurora`, godRays=`$godRays` (strength=`$godRaysStr`), refractionPass=`$refraction`")
                appendLine("- **Shader Variant Warmup:** warmed=`$warmed/$scheduled`")
                appendLine(
                    "- **Skip Frame Hints:** idle=`${pt.skipFrameIdleCount}`, spurious=`${pt.skipFrameSpuriousCount}`, " +
                        "displayStuffed=`${pt.skipFrameDisplayStuffedCount}`, reclaimMemory=`${pt.skipFrameReclaimMemoryCount}`",
                )
            }
            if (snapshot.frameTelemetry != null || snapshot.uiFrameTelemetry != null) {
                appendLine()
                appendLine("## Frame Pacing, Phase Splits & Memory Telemetry")
                snapshot.frameTelemetry?.let { ft ->
                    appendLine(
                        "- **Frame Pacing:** fps=`${ft.fps}/${ft.targetFps}`, mean=`${f2(cleanFloat(ft.meanFrameMs))} ms`, " +
                            "cpu=`${f2(cleanFloat(ft.cpuFrameMs))} ms`, gpu=`${f2(cleanFloat(ft.gpuFrameMs))} ms`, " +
                            "p50=`${f2(cleanFloat(ft.p50FrameMs))} ms`, p95=`${f2(cleanFloat(ft.p95FrameMs))} ms`, p99=`${f2(cleanFloat(ft.p99FrameMs))} ms`, " +
                            "jank=`${ft.jankFrames}/${ft.sampleCount}` (`${f2(cleanFloat(ft.jankPercent))}%`), " +
                            "uiToSwap=`${f2(cleanFloat(ft.uiToSwapMs))} ms`, source=`${ft.source}`",
                    )
                    appendLine(
                        "- **Phase Splits:** sync=`${f2(ft.syncPhaseMs)} ms`, avatarSkin=`${f2(ft.avatarSkinPhaseMs)} ms`, " +
                            "ui=`${f2(ft.uiPhaseMs)} ms`, swap=`${f2(ft.swapPhaseMs)} ms`",
                    )
                    appendLine("- **Draw Load:** drawCalls=`${ft.drawCalls}`, triangles=`${ft.triangleCount}` (`${f2(ft.kTris)} KTris`)")
                    val nativePss = if (ft.nativePssMb >= 0) "${ft.nativePssMb} MB" else "—"
                    val gfxPss = if (ft.graphicsPssMb >= 0) "${ft.graphicsPssMb} MB" else "—"
                    val totalPss = if (ft.totalPssMb >= 0) "${ft.totalPssMb} MB" else "—"
                    appendLine(
                        "- **Unified Memory:** trackedGpu=`${ft.trackedGpuMemoryMb} MB` " +
                            "(tex=`${ft.textureMemoryMb} MB`, geom=`${ft.geometryMemoryMb} MB`, shadow=`${ft.shadowBufferMemoryMb} MB`) · " +
                            "PSS: native=`$nativePss`, graphics=`$gfxPss`, total=`$totalPss`",
                    )
                    val gpuMean = ft.gpuDurationMeanMs?.let { "${f2(it)} ms" } ?: "—"
                    val gpuP50 = ft.gpuDurationP50Ms?.let { "${f2(it)} ms" } ?: "—"
                    val gpuP95 = ft.gpuDurationP95Ms?.let { "${f2(it)} ms" } ?: "—"
                    val gpuSrc = ft.gpuDurationSource ?: "—"
                    appendLine(
                        "- **GPU Duration:** mean=`$gpuMean`, p50=`$gpuP50`, p95=`$gpuP95`, " +
                            "samples=`${ft.gpuDurationSampleCount}`, source=`$gpuSrc`",
                    )
                }
                snapshot.uiFrameTelemetry?.let { ui ->
                    val uiGpuMean = ui.gpuDurationMeanMs?.let { "${f2(it)} ms" } ?: "—"
                    val uiGpuP50 = ui.gpuDurationP50Ms?.let { "${f2(it)} ms" } ?: "—"
                    val uiGpuP95 = ui.gpuDurationP95Ms?.let { "${f2(it)} ms" } ?: "—"
                    val uiGpuSrc = ui.gpuDurationSource ?: "—"
                    appendLine(
                        "- **Compose UI Frame Pacing:** cpu=`${f2(cleanFloat(ui.cpuFrameMs))} ms`, " +
                            "gpu=`${f2(cleanFloat(ui.gpuFrameMs))} ms`, " +
                            "p50=`${f2(cleanFloat(ui.p50FrameMs))} ms`, p95=`${f2(cleanFloat(ui.p95FrameMs))} ms`, p99=`${f2(cleanFloat(ui.p99FrameMs))} ms`, " +
                            "jank=`${ui.jankFrames}/${ui.sampleCount}` (`${f2(cleanFloat(ui.jankPercent))}%`), " +
                            "uiToSwap=`${f2(cleanFloat(ui.uiToSwapMs))} ms`, " +
                            "gpuDuration=`mean $uiGpuMean / p50 $uiGpuP50 / p95 $uiGpuP95` (samples=`${ui.gpuDurationSampleCount}`, source=`$uiGpuSrc`), " +
                            "source=`${ui.source}`",
                    )
                }
            }
            snapshot.networkDiagnosticsTelemetry?.let { nt ->
                appendLine()
                appendLine("## Simulator & Network Telemetry")
                val simFps = nt.simFps?.let { f2(it) } ?: "—"
                val dilation = nt.timeDilation?.let { f2(it) } ?: "—"
                val physFps = nt.physicsFps?.let { f2(it) } ?: "—"
                val rtt = nt.pingRttMs?.let { "$it ms" } ?: "—"
                val loss = nt.packetLossRatio?.let { "${f2(it * 100f)}%" } ?: "—"
                val eqMs = nt.eventQueueLatencyMs?.let { "$it ms" } ?: "—"
                appendLine(
                    "- **Simulator:** simFps=`$simFps`, timeDilation=`$dilation`, physicsFps=`$physFps`, " +
                        "agents=`${nt.activeAgents ?: "—"}`, scripts=`${nt.activeScripts ?: "—"}`",
                )
                appendLine(
                    "- **UDP & EventQueue:** pingRtt=`$rtt`, packetLoss=`$loss`, " +
                        "sent=`${nt.packetsSentCount ?: "—"}`, resent=`${nt.packetsResentCount ?: "—"}`, " +
                        "lost=`${nt.packetsLostCount ?: "—"}`, eventQueueLatency=`$eqMs`",
                )
            }
            snapshot.textureDecodeTelemetry?.let { td ->
                appendLine()
                appendLine("## JPEG 2000 Decode & Texture Cache Telemetry")
                val j2kMean = td.j2kMeanDecodeMs?.let { "${f2(it)} ms" } ?: "—"
                val j2kP95 = td.j2kP95DecodeMs?.let { "${f2(it)} ms" } ?: "—"
                val j2kMpx = td.j2kDecodeMegapixelsPerSec?.let { "${f2(it)} MP/s" } ?: "—"
                val j2kMb = td.j2kDecodeMegabytesPerSec?.let { "${f2(it)} MB/s" } ?: "—"
                val hitRate = td.textureCacheHitRate?.let { "${f2(it * 100f)}%" } ?: "—"
                appendLine(
                    "- **J2K Decode:** count=`${td.j2kDecodeCount}` (native=`${td.j2kNativeDecodeCount}`), " +
                        "mean=`$j2kMean`, p95=`$j2kP95`, throughput=`$j2kMpx / $j2kMb` · **Texture Cache:** hits=`${td.textureCacheHits}`, " +
                        "misses=`${td.textureCacheMisses}`, hitRate=`$hitRate`",
                )
            }
            if (snapshot.assetTelemetry != null || snapshot.streamerStats != null) {
                appendLine()
                appendLine("## Asset Pipeline & Texture Streamer Telemetry")
                snapshot.assetTelemetry?.let { at ->
                    val ramPct = at.ramHitRate?.let { "${f2(it * 100f)}%" } ?: "—"
                    val diskPct = at.diskHitRate?.let { "${f2(it * 100f)}%" } ?: "—"
                    appendLine(
                        "- **Cache & HTTP:** ramHits=`${at.totalRamHits}` ($ramPct), diskHits=`${at.totalDiskHits}` ($diskPct), " +
                            "misses=`${at.totalMisses}`, coalescedJoins=`${at.totalCoalescedJoins}` " +
                            "(tex=${at.textures.coalescedJoins}, mesh=${at.meshes.coalescedJoins}, mat=${at.materials.coalescedJoins}, sculpt=${at.sculpts.coalescedJoins}), " +
                            "httpErrors=`${at.totalHttpErrors}` (windowErrRate=`${f2(at.windowHttpErrorRate * 100f)}%`), activeHttp=`${at.totalActiveHttp}`",
                    )
                    appendLine(
                        "- **Decode Latency:** tex=`avg ${f2(at.textures.decodeAvgMs)} ms / max ${f2(at.textures.decodeMaxMs)} ms` (n=${at.textures.decodeCount}), " +
                            "mesh=`avg ${f2(at.meshes.decodeAvgMs)} ms / max ${f2(at.meshes.decodeMaxMs)} ms` (n=${at.meshes.decodeCount}), " +
                            "mat=`avg ${f2(at.materials.decodeAvgMs)} ms / max ${f2(at.materials.decodeMaxMs)} ms` (n=${at.materials.decodeCount}), " +
                            "sculpt=`avg ${f2(at.sculpts.decodeAvgMs)} ms / max ${f2(at.sculpts.decodeMaxMs)} ms` (n=${at.sculpts.decodeCount})",
                    )
                    appendLine(
                        "- **HTTP Fetch Latency:** tex=`avg ${f2(at.textures.httpFetchAvgMs)} ms / max ${f2(at.textures.httpFetchMaxMs)} ms / last ${f2(at.textures.httpFetchLastMs)} ms` (n=${at.textures.httpFetchCount}), " +
                            "mesh=`avg ${f2(at.meshes.httpFetchAvgMs)} ms / max ${f2(at.meshes.httpFetchMaxMs)} ms / last ${f2(at.meshes.httpFetchLastMs)} ms` (n=${at.meshes.httpFetchCount}), " +
                            "mat=`avg ${f2(at.materials.httpFetchAvgMs)} ms / max ${f2(at.materials.httpFetchMaxMs)} ms / last ${f2(at.materials.httpFetchLastMs)} ms` (n=${at.materials.httpFetchCount}), " +
                            "sculpt=`avg ${f2(at.sculpts.httpFetchAvgMs)} ms / max ${f2(at.sculpts.httpFetchMaxMs)} ms / last ${f2(at.sculpts.httpFetchLastMs)} ms` (n=${at.sculpts.httpFetchCount})",
                    )
                    appendLine(
                        "- **HTTP Asset Bandwidth:** total=`${f2(at.totalHttpInKbps)} kbps` (`${at.totalHttpBytesIn}` bytes) · " +
                            "tex=`${f2(at.textures.httpInKbps)} kbps` (`${at.textures.httpBytesIn}` B), " +
                            "mesh=`${f2(at.meshes.httpInKbps)} kbps` (`${at.meshes.httpBytesIn}` B), " +
                            "mat=`${f2(at.materials.httpInKbps)} kbps` (`${at.materials.httpBytesIn}` B), " +
                            "sculpt=`${f2(at.sculpts.httpInKbps)} kbps` (`${at.sculpts.httpBytesIn}` B)",
                    )
                    if (at.textures.rawRamHits > 0L || at.textures.rawDiskHits > 0L) {
                        appendLine(
                            "- **Raw J2K Byte Cache Hits:** ram=`${at.textures.rawRamHits}`, disk=`${at.textures.rawDiskHits}`",
                        )
                    }
                }
                if (snapshot.gpuTextureEvictions > 0L || snapshot.gpuTextureEvictedBytes > 0L) {
                    val evictedMb = f2(snapshot.gpuTextureEvictedBytes / (1024f * 1024f))
                    appendLine(
                        "- **GPU Texture Evictions:** count=`${snapshot.gpuTextureEvictions}`, evictedBytes=`${snapshot.gpuTextureEvictedBytes}` ($evictedMb MB)",
                    )
                }
                snapshot.streamerStats?.let { st ->
                    appendLine(
                        "- **Texture Streamer:** queued=`${st.queuedCount}`, active=`${st.activeCount}`, " +
                            "readyForGpu=`${st.readyForGpuCount}` (${st.readyForGpuBytes / (1024L * 1024L)} MB), " +
                            "completed=`${st.asyncStreamsCompleted}`, prefetches=`${st.asyncPrefetchesCompleted}`, failed=`${st.failedStreams}`",
                    )
                }
            }
            if (snapshot.networkTelemetry != null || snapshot.simTelemetry != null) {
                appendLine()
                appendLine("## Network & Simulator Telemetry")
                snapshot.networkTelemetry?.let { nt ->
                    val ping = nt.pingRttMs?.let { "$it ms" } ?: "—"
                    val eqLast = nt.eventQueueLastPollMs?.let { "$it ms" } ?: "—"
                    val eqAvg = nt.eventQueueAvgPollMs?.let { "${f2(it)} ms" } ?: "—"
                    val eqMax = nt.eventQueueMaxPollMs?.let { "$it ms" } ?: "—"
                    appendLine(
                        "- **UDP Circuit:** in=`${f2(nt.udpInKbps)} kbps`, out=`${f2(nt.udpOutKbps)} kbps`, " +
                            "lossWindow=`${f2(nt.windowPacketLossRatio * 100f)}%`, resendRateWindow=`${f2(nt.windowResendRate * 100f)}%`, lossLifetime=`${f2(nt.packetLossRatio * 100f)}%`, " +
                            "resent=`${nt.packetsResent}`, lost=`${nt.packetsLost}`, ping=`$ping`",
                    )
                    appendLine(
                        "- **EventQueue:** polls=`${nt.eventQueuePollCount}`, last=`$eqLast`, avg=`$eqAvg`, max=`$eqMax`, " +
                            "idleTimeouts=`${nt.eventQueueIdleTimeouts}`, errorPolls=`${nt.eventQueueErrorPollCount}`",
                    )
                }
                snapshot.simTelemetry?.let { sim ->
                    val simFps = sim.simFps?.let(::f2) ?: "—"
                    val td = sim.timeDilation?.let(::f2) ?: "—"
                    val physFps = sim.physicsFps?.let(::f2) ?: "—"
                    appendLine(
                        "- **Simulator:** simFps=`$simFps`, timeDilation=`$td`, physicsFps=`$physFps`, " +
                            "agents=`${sim.activeAgents?.toString() ?: "—"}`, scripts=`${sim.activeScripts?.toString() ?: "—"}`",
                    )
                    val simFrameMs = sim.frameTimeMs?.let { "${f2(it)} ms" } ?: "—"
                    val simNetMs = sim.netTimeMs?.let { "${f2(it)} ms" } ?: "—"
                    val simPhysicsMs = sim.physicsTimeMs?.let { "${f2(it)} ms" } ?: "—"
                    val simScriptsMs = sim.scriptsTimeMs?.let { "${f2(it)} ms" } ?: "—"
                    val simAgentMs = sim.agentTimeMs?.let { "${f2(it)} ms" } ?: "—"
                    val simImageMs = sim.imageTimeMs?.let { "${f2(it)} ms" } ?: "—"
                    appendLine(
                        "- **Simulator Times:** frame=`$simFrameMs`, net=`$simNetMs`, physics=`$simPhysicsMs`, " +
                            "scripts=`$simScriptsMs`, agent=`$simAgentMs`, image=`$simImageMs`",
                    )
                }
            }
            snapshot.thermalGovernor?.let { tg ->
                appendLine()
                appendLine("## Thermal, Power & Frame Governor Telemetry")
                val headroomLabel = tg.thermalHeadroom?.takeIf { it.isFinite() && it >= 0f }?.let { f3(it) } ?: "—"
                appendLine(
                    "- **Governor:** budgetTier=`${tg.budgetTier}`, emaFrameMs=`${f2(tg.emaFrameTimeMs)} ms`, " +
                        "targetFrameMs=`${f2(tg.targetFrameTimeMs)} ms`, gpuOverloaded=`${tg.gpuOverloaded}`",
                )
                appendLine(
                    "- **Thermal & Power:** pressure=`${tg.thermalPressure}`, headroom=`$headroomLabel` " +
                        "(tier=`${tg.thermalHeadroomTier}`), batterySaver=`${tg.effectiveBatterySaver}`, " +
                        "gameMode=`${tg.androidGameMode}`, preferPowerEfficiency=`${tg.preferPowerEfficiency}`",
                )
            }
            snapshot.avatarComplexity?.let { arc ->
                appendLine()
                appendLine("## Avatar Complexity (ARC) Telemetry")
                val selfArcLabel = arc.selfArc?.toString() ?: "—"
                val limitLabel = if (arc.maxComplexityLimit > 0) arc.maxComplexityLimit.toString() else "unlimited"
                appendLine(
                    "- **Summary:** nearbyAvatars=`${arc.nearbyAvatarCount}`, totalNearbyArc=`${arc.totalNearbyArc}`, " +
                        "selfArc=`$selfArcLabel`, overLimit=`${arc.overLimitCount}`, jellyDolls=`${arc.jellyDollCount}`, " +
                        "maxComplexityLimit=`$limitLabel`",
                )
                if (arc.topHeaviestAvatars.isNotEmpty()) {
                    val topSummary = arc.topHeaviestAvatars.joinToString(", ") { entry ->
                        val flags = buildList {
                            if (entry.isSelf) add("self")
                            if (entry.isJellyDoll) add("jelly")
                            if (entry.isOverLimit) add("over")
                        }.joinToString("/").let { if (it.isNotEmpty()) " [$it]" else "" }
                        "${entry.avatarId}=${entry.score} (att=${entry.attachmentCount}, tris=${entry.triangleEstimate})$flags"
                    }
                    appendLine("- **Top Heaviest Avatars:** $topSummary")
                }
            }
            appendLine()

            if (snapshot.materialStatuses.isNotEmpty()) {
                appendLine("## Compiled Filament Shaders (.filamat)")
                for (m in snapshot.materialStatuses) {
                    val err = m.error?.let { " — ERROR: $it" } ?: ""
                    appendLine("- `${m.name}`: ${m.source} (${m.sizeBytes} bytes, ${m.compileMs} ms)$err")
                }
                appendLine()
            }

            // Label summary across all captured objects
            val labelCounts = LinkedHashMap<SceneDiagnosticLabel, Int>()
            for (obj in snapshot.objects) {
                for (lbl in obj.labels) {
                    labelCounts[lbl] = (labelCounts[lbl] ?: 0) + 1
                }
            }
            if (labelCounts.isNotEmpty()) {
                appendLine("## Auto-Labeled Diagnostic Breakdown (All ${snapshot.objects.size} Captured Objects)")
                for ((lbl, count) in labelCounts.entries.sortedByDescending { it.value }) {
                    val prefix = if (lbl.isSuspect) "[SUSPECT]" else "[INFO]"
                    appendLine("- $prefix `${lbl.tag}` (${lbl.title}): **$count**")
                }
                appendLine()
            }

            val selfParts = snapshot.objects
                .filter { it.category == SceneObjectCategory.SELF_AVATAR || it.category == SceneObjectCategory.SELF_ATTACHMENT }
                .sortedWith(compareBy<SceneObjectDiagnostics> { it.category != SceneObjectCategory.SELF_AVATAR }.thenBy { it.distanceMeters })
            appendLine("## Self Avatar & Worn Attachments (${selfParts.size})")
            if (selfParts.isEmpty()) {
                appendLine("_No self avatar or worn attachments captured._")
            } else {
                for ((idx, obj) in selfParts.withIndex()) {
                    val shaders = obj.faces.map { it.shaderPath }.distinct().joinToString(", ").ifEmpty { "none" }
                    val tagStr = obj.labels.joinToString(", ") { it.tag }
                    appendLine(
                        "${idx + 1}. **${obj.displayName}** (`localId=${obj.localId}`, point=`${obj.attachmentPointName ?: "Body"}`, " +
                            "state=`${obj.renderState}`, skin=`${obj.skinningMode}`) · dist=`${f2(obj.distanceMeters)}m`, " +
                            "scale=`(${f2(obj.scale.x)}, ${f2(obj.scale.y)}, ${f2(obj.scale.z)})`, shaders=`[$shaders]` · Labels: `[$tagStr]`",
                    )
                }
            }
            appendLine()

            val allSuspects = snapshot.objects.filter { obj -> obj.labels.any { it.isSuspect } }
            val topSuspects = allSuspects.take(suspectLimit)
            appendLine("## Top Viewport-Blocker & Anomaly Suspects (${topSuspects.size})")
            if (topSuspects.isEmpty()) {
                appendLine("_No suspect blockers detected in sight._")
            } else {
                for ((idx, obj) in topSuspects.withIndex()) {
                    val tagStr = obj.labels.joinToString(", ") { it.tag }
                    appendLine(
                        "${idx + 1}. **${obj.displayName}** (`localId=${obj.localId}`, `${obj.category.label}`, `${obj.renderState}`) · " +
                            "fill=`${f2(obj.screenFillPercent)}%`, dist=`${f2(obj.distanceMeters)}m`, scale=`(${f2(obj.scale.x)}, ${f2(obj.scale.y)}, ${f2(obj.scale.z)})`, " +
                            "score=`${obj.suspectScore}` · Labels: `[$tagStr]`",
                    )
                }
                if (allSuspects.size > topSuspects.size) {
                    appendLine("_… ${allSuspects.size - topSuspects.size} more suspects omitted_")
                }
            }
            appendLine()

            val nearCamera = snapshot.objects
                .filter { it.distanceMeters <= 25f }
                .sortedBy { it.distanceMeters }
            appendLine("## Near-Camera Objects (<= 25m) (${nearCamera.size})")
            if (nearCamera.isEmpty()) {
                appendLine("_No objects captured within 25m of camera._")
            } else {
                val visibleNear = nearCamera.take(nearLimit)
                for ((idx, obj) in visibleNear.withIndex()) {
                    val tagStr = obj.labels.joinToString(", ") { it.tag }
                    appendLine(
                        "${idx + 1}. **${obj.displayName}** (`localId=${obj.localId}`, `${obj.category.label}`, `${obj.renderState}`) · " +
                            "dist=`${f2(obj.distanceMeters)}m`, fill=`${f2(obj.screenFillPercent)}%`, " +
                            "pos=`(${f2(obj.worldPos.x)}, ${f2(obj.worldPos.y)}, ${f2(obj.worldPos.z)})`, " +
                            "scale=`(${f2(obj.scale.x)}, ${f2(obj.scale.y)}, ${f2(obj.scale.z)})`, " +
                            "rot=`(${f3(obj.worldRot.x)}, ${f3(obj.worldRot.y)}, ${f3(obj.worldRot.z)}, ${f3(obj.worldRot.w)})` · Labels: `[$tagStr]`",
                    )
                }
                if (nearCamera.size > visibleNear.size) {
                    appendLine("_… ${nearCamera.size - visibleNear.size} more near-camera objects omitted_")
                }
            }
            appendLine()

            val anomalyLabels = setOf(
                SceneDiagnosticLabel.NEGATIVE_SCALE,
                SceneDiagnosticLabel.MESH_ANOMALY,
                SceneDiagnosticLabel.UNLIT_WHITE_UNTEXTURED,
                SceneDiagnosticLabel.ZERO_ALPHA_NOT_HIDDEN,
                SceneDiagnosticLabel.FAILED_ASSET,
            )
            val anomalies = snapshot.objects.filter { obj -> obj.labels.any { it in anomalyLabels } }
            appendLine("## Geometry, Winding, Scale & Shader Anomalies (${anomalies.size})")
            if (anomalies.isEmpty()) {
                appendLine("_No geometry, scale, shader, or failed-asset anomalies detected._")
            } else {
                val visibleAnomalies = anomalies.take(anomalyLimit)
                for ((idx, obj) in visibleAnomalies.withIndex()) {
                    val matchingTags = obj.labels.filter { it in anomalyLabels }.joinToString(", ") { it.tag }
                    val meshNote = obj.meshAnomalySummary?.let { " · Mesh: `$it`" } ?: ""
                    appendLine(
                        "${idx + 1}. **${obj.displayName}** (`localId=${obj.localId}`, `${obj.category.label}`, `${obj.renderState}`) · " +
                            "dist=`${f2(obj.distanceMeters)}m`, fill=`${f2(obj.screenFillPercent)}%`, " +
                            "scale=`(${f2(obj.scale.x)}, ${f2(obj.scale.y)}, ${f2(obj.scale.z)})` · Flags: `[$matchingTags]`$meshNote",
                    )
                }
                if (anomalies.size > visibleAnomalies.size) {
                    appendLine("_… ${anomalies.size - visibleAnomalies.size} more anomalous objects omitted_")
                }
            }
            appendLine()

            val emitterObjects = snapshot.objects
                .filter { it.category == SceneObjectCategory.PARTICLE_EMITTER || SceneDiagnosticLabel.PARTICLE_EMITTER in it.labels }
                .sortedBy { it.distanceMeters }
            appendLine("## Particle Emitters (${emitterObjects.size})")
            if (emitterObjects.isEmpty()) {
                appendLine("_No active particle emitters captured._")
            } else {
                val visibleEmitters = emitterObjects.take(emitterLimit)
                for ((idx, obj) in visibleEmitters.withIndex()) {
                    val tagStr = obj.labels.joinToString(", ") { it.tag }
                    appendLine(
                        "${idx + 1}. **${obj.displayName}** (`localId=${obj.localId}`, `${obj.category.label}`, `${obj.renderState}`) · " +
                            "dist=`${f2(obj.distanceMeters)}m`, owner=`${obj.ownerName ?: obj.ownerAvatarId?.toString() ?: "—"}`, " +
                            "scale=`(${f2(obj.scale.x)}, ${f2(obj.scale.y)}, ${f2(obj.scale.z)})` · Labels: `[$tagStr]`",
                    )
                }
                if (emitterObjects.size > visibleEmitters.size) {
                    appendLine("_… ${emitterObjects.size - visibleEmitters.size} more particle emitters omitted_")
                }
            }
            appendLine()

            val detailList = snapshot.objects.take(detailLimit)
            val inventoryHeading = if (fullScene) {
                "## Full 3D Scene Inventory (All Objects: ${snapshot.objects.size})"
            } else {
                "## Detailed In-Sight Scene Inventory (Top ${detailList.size} of ${snapshot.objects.size})"
            }
            appendLine(inventoryHeading)
            appendLine()
            for (obj in detailList) {
                appendLine("### ${obj.displayName}")
                appendLine("- **IDs:** localId=`${obj.localId}` · fullId=`${obj.fullId ?: "—"}` · State=`${obj.renderState}` · Category=`${obj.category.label}`")
                appendLine("- **Labels:** `${obj.labels.joinToString(", ") { it.tag }}` (suspectScore=${obj.suspectScore})")
                if (obj.attachmentPointName != null || obj.ownerAvatarId != null) {
                    appendLine("- **Attachment:** Point=`${obj.attachmentPointName ?: "—"}` · Owner=`${obj.ownerName ?: "—"}` (`localId=${obj.ownerAvatarId ?: "—"}`)")
                }
                appendLine(
                    "- **Transform & Coverage:** pos=`(${f2(obj.worldPos.x)}, ${f2(obj.worldPos.y)}, ${f2(obj.worldPos.z)})` · " +
                        "rot=`(${f3(obj.worldRot.x)}, ${f3(obj.worldRot.y)}, ${f3(obj.worldRot.z)}, ${f3(obj.worldRot.w)})` · " +
                        "scale=`(${f2(obj.scale.x)}, ${f2(obj.scale.y)}, ${f2(obj.scale.z)})` · radius=`${f2(obj.boundingRadius)}m` · " +
                        "dist=`${f2(obj.distanceMeters)}m` · screenFill=`${f2(obj.screenFillPercent)}%` · inFrustum=${obj.inFrustum} · cameraInside=${obj.cameraInsideBounds}",
                )
                appendLine(
                    "- **Geometry:** kind=`${obj.geometryKind}` · assetId=`${obj.assetId ?: "—"}` · lod=`${obj.lod ?: "—"}` · " +
                        "skinning=`${obj.skinningMode}`" +
                        (obj.meshAnomalySummary?.let { " · **MeshAnomalies:** `$it`" } ?: ""),
                )
                if (!obj.hoverText.isNullOrBlank()) {
                    appendLine("- **HoverText:** `${obj.hoverText.replace('\n', ' ').take(120)}`")
                }
                if (obj.faces.isNotEmpty()) {
                    appendLine("- **Faces (${obj.faces.size}):**")
                    val visibleFaces = obj.faces.take(faceLimit)
                    for (face in visibleFaces) {
                        appendLine(
                            "  - Face ${face.faceIndex}: shader=`${face.shaderPath}` hidden=${face.hidden} " +
                                "rgba=`(${f2(face.colorR)},${f2(face.colorG)},${f2(face.colorB)},a=${f3(face.alpha)})` " +
                                "fb=${face.fullbright} glow=${f2(face.glow)} tex=`${face.textureId ?: "none"}` " +
                                "(${face.textureState}) pbrAlpha=${face.pbrAlphaMode ?: "none"} bom=${face.isBom}",
                        )
                    }
                    if (obj.faces.size > visibleFaces.size) {
                        appendLine("  - _… ${obj.faces.size - visibleFaces.size} more faces omitted_")
                    }
                }
                appendLine()
            }
        }
        return BugReportSanitizer.sanitize(raw)
    }

    @Serializable
    private data class JsonVec3(
        val x: Float,
        val y: Float,
        val z: Float,
    )

    @Serializable
    private data class JsonCameraState(
        val mode: String,
        val fovDegrees: Float,
        val drawDistanceMeters: Float,
        val eye: JsonVec3,
        val lookAt: JsonVec3,
    )

    @Serializable
    private data class JsonSceneCounts(
        val drawn: Int,
        val inSightTotal: Int,
        val regionObjects: Int,
        val avatars: Int,
        val attachments: Int,
        val particles: Int,
        val lights: Int,
    )

    @Serializable
    private data class JsonEnvironmentLayers(
        val skyEnabled: Boolean,
        val cloudsActive: Boolean,
        val starsActive: Boolean,
        val terrainActive: Boolean,
        val waterActive: Boolean,
    )

    @Serializable
    private data class JsonRenderPipelineTelemetry(
        val backendLabel: String,
        val postProcessingEnabled: Boolean?,
        val toneMapping: String?,
        val bloomEnabled: Boolean?,
        val bloomStrength: Float?,
        val bloomLevels: Int?,
        val bloomHighlightClamp: Float?,
        val viewFogEnabled: Boolean?,
        val viewFogIblColor: Boolean?,
        val dynamicResolutionEnabled: Boolean?,
        val maxRenderScalePercent: Int?,
        val auroraSkyActive: Boolean?,
        val godRaysActive: Boolean?,
        val godRaysStrength: Float?,
        val refractionPassActive: Boolean?,
        val shaderVariantsWarmed: Int?,
        val shaderVariantsScheduled: Int?,
        val skipFrameIdleCount: Long = 0L,
        val skipFrameSpuriousCount: Long = 0L,
        val skipFrameDisplayStuffedCount: Long = 0L,
        val skipFrameReclaimMemoryCount: Long = 0L,
    )

    @Serializable
    private data class JsonFramePercentiles(
        val p50Ms: Float,
        val p95Ms: Float,
        val p99Ms: Float,
    )

    @Serializable
    private data class JsonFramePhases(
        val syncMs: Float,
        val avatarSkinMs: Float,
        val uiMs: Float,
        val swapMs: Float,
    )

    @Serializable
    private data class JsonDrawLoad(
        val drawCalls: Int,
        val triangleCount: Int,
        val kTris: Float,
    )

    @Serializable
    private data class JsonMemoryAccounting(
        val textureMb: Int,
        val geometryMb: Int,
        val shadowBufferMb: Int,
        val trackedGpuMb: Int,
        val nativePssMb: Int?,
        val graphicsPssMb: Int?,
        val totalPssMb: Int?,
    )

    @Serializable
    private data class JsonGpuDurationTelemetry(
        val meanMs: Float?,
        val p50Ms: Float?,
        val p95Ms: Float?,
        val sampleCount: Int,
        val source: String?,
    )

    @Serializable
    private data class JsonNetworkDiagnosticsTelemetry(
        val simFps: Float?,
        val timeDilation: Float?,
        val physicsFps: Float?,
        val pingRttMs: Long?,
        val packetLossRatio: Float?,
        val packetsSentCount: Long?,
        val packetsResentCount: Long?,
        val packetsLostCount: Long?,
        val activeAgents: Int?,
        val activeScripts: Int?,
        val eventQueueLatencyMs: Long?,
    )

    @Serializable
    private data class JsonTextureDecodeTelemetry(
        val j2kDecodeCount: Long,
        val j2kMeanDecodeMs: Float?,
        val j2kP95DecodeMs: Float?,
        val j2kLastDecodeMs: Float?,
        val j2kNativeDecodeCount: Long,
        val j2kDecodeMegapixelsPerSec: Float? = null,
        val j2kDecodeMegabytesPerSec: Float? = null,
        val textureCacheHits: Long,
        val textureCacheMisses: Long,
        val textureCacheHitRate: Float?,
    )

    @Serializable
    private data class JsonFramePerformanceTelemetry(
        val fps: Int,
        val targetFps: Int,
        val meanFrameMs: Float,
        val cpuFrameMs: Float,
        val gpuFrameMs: Float,
        val percentiles: JsonFramePercentiles,
        val jankFrames: Int,
        val sampleCount: Int,
        val jankPercent: Float,
        val uiToSwapMs: Float,
        val source: String,
        val phases: JsonFramePhases,
        val drawLoad: JsonDrawLoad,
        val memory: JsonMemoryAccounting,
        val gpu: JsonGpuDurationTelemetry,
    )

    @Serializable
    private data class JsonUiFramePerformanceTelemetry(
        val cpuFrameMs: Float,
        val gpuFrameMs: Float,
        val percentiles: JsonFramePercentiles,
        val uiToSwapMs: Float,
        val jankFrames: Int,
        val sampleCount: Int,
        val jankPercent: Float,
        val source: String,
        val gpu: JsonGpuDurationTelemetry,
    )

    @Serializable
    private data class JsonMaterialStatus(
        val name: String,
        val source: String,
        val sizeBytes: Int,
        val compileMs: Long,
        val error: String?,
    )

    @Serializable
    private data class JsonLabelCount(
        val tag: String,
        val count: Int,
    )

    @Serializable
    private data class JsonSceneObject(
        val localId: Long,
        val fullId: String?,
        val displayName: String,
        val category: String,
        val renderState: String,
        val distanceMeters: Float,
        val screenFillPercent: Float,
        val inFrustum: Boolean,
        val cameraInsideBounds: Boolean,
        val geometryKind: String,
        val lod: String?,
        val skinningMode: String,
        val suspectScore: Int,
        val labels: List<String>,
        val faceCount: Int,
    )

    @Serializable
    private data class JsonAssetFetcherTelemetry(
        val ramHits: Long,
        val diskHits: Long,
        val rawRamHits: Long = 0L,
        val rawDiskHits: Long = 0L,
        val misses: Long,
        val coalescedJoins: Long = 0L,
        val httpErrors: Long,
        val windowHttpErrorRate: Float = 0f,
        val activeHttpRequests: Int,
        val pending: Int,
        val decodeCount: Long,
        val decodeAvgMs: Float,
        val decodeMaxMs: Float,
        val decodeLastMs: Float,
        val httpFetchCount: Long,
        val httpFetchAvgMs: Float,
        val httpFetchMaxMs: Float,
        val httpFetchLastMs: Float,
        val httpBytesIn: Long = 0L,
        val httpInKbps: Float = 0f,
        val ramHitRate: Float?,
        val diskHitRate: Float?,
    )

    @Serializable
    private data class JsonAssetPipelineTelemetry(
        val textures: JsonAssetFetcherTelemetry,
        val meshes: JsonAssetFetcherTelemetry,
        val materials: JsonAssetFetcherTelemetry,
        val sculpts: JsonAssetFetcherTelemetry = JsonAssetFetcherTelemetry(
            ramHits = 0L,
            diskHits = 0L,
            rawRamHits = 0L,
            rawDiskHits = 0L,
            misses = 0L,
            coalescedJoins = 0L,
            httpErrors = 0L,
            windowHttpErrorRate = 0f,
            activeHttpRequests = 0,
            pending = 0,
            decodeCount = 0L,
            decodeAvgMs = 0f,
            decodeMaxMs = 0f,
            decodeLastMs = 0f,
            httpFetchCount = 0L,
            httpFetchAvgMs = 0f,
            httpFetchMaxMs = 0f,
            httpFetchLastMs = 0f,
            httpBytesIn = 0L,
            httpInKbps = 0f,
            ramHitRate = null,
            diskHitRate = null,
        ),
        val texturePreloadPending: Int,
        val totalRamHits: Long = 0L,
        val totalDiskHits: Long = 0L,
        val totalMisses: Long = 0L,
        val totalCoalescedJoins: Long = 0L,
        val totalHttpErrors: Long = 0L,
        val totalHttpBytesIn: Long = 0L,
        val totalHttpInKbps: Float = 0f,
        val ramHitRate: Float?,
        val diskHitRate: Float?,
        val overallCacheHitRate: Float?,
        val windowHttpErrorRate: Float = 0f,
    )

    @Serializable
    private data class JsonTextureStreamerStats(
        val queuedCount: Int,
        val activeCount: Int,
        val readyForGpuCount: Int,
        val readyForGpuBytes: Long,
        val asyncStreamsCompleted: Long,
        val asyncPrefetchesCompleted: Long,
        val failedStreams: Long,
        val workerPoolCoreSize: Int = 0,
        val workerPoolMaxSize: Int = 0,
    )

    @Serializable
    private data class JsonNetworkTelemetry(
        val udpInKbps: Float,
        val udpOutKbps: Float,
        val bytesIn: Long,
        val bytesOut: Long,
        val packetsSent: Long,
        val packetsReceived: Long,
        val packetsResent: Long,
        val packetsLost: Long,
        val packetLossRatio: Float,
        val windowPacketLossRatio: Float,
        val windowResendRate: Float = 0f,
        val windowSeconds: Float,
        val pingRttMs: Long?,
        val eventQueuePollCount: Long,
        val eventQueueLastPollMs: Long?,
        val eventQueueAvgPollMs: Float?,
        val eventQueueMaxPollMs: Long?,
        val eventQueueIdleTimeouts: Long = 0L,
        val eventQueueErrorPollCount: Long = 0L,
    )

    @Serializable
    private data class JsonSimTelemetry(
        val simFps: Float?,
        val timeDilation: Float?,
        val physicsFps: Float?,
        val pingRttMs: Long?,
        val packetLossRatio: Float,
        val activeAgents: Int?,
        val activeScripts: Int?,
        val updatedAtMs: Long,
        val frameTimeMs: Float?,
        val netTimeMs: Float?,
        val physicsTimeMs: Float?,
        val scriptsTimeMs: Float?,
        val agentTimeMs: Float?,
        val imageTimeMs: Float?,
    )

    @Serializable
    private data class JsonThermalGovernorTelemetry(
        val budgetTier: String,
        val emaFrameTimeMs: Float,
        val targetFrameTimeMs: Float,
        val thermalPressure: String,
        val thermalHeadroom: Float?,
        val thermalHeadroomTier: String,
        val effectiveBatterySaver: Boolean,
        val androidGameMode: String,
        val preferPowerEfficiency: Boolean,
        val gpuOverloaded: Boolean,
    )

    @Serializable
    private data class JsonAvatarComplexityEntry(
        val avatarId: String,
        val score: Int,
        val attachmentCount: Int,
        val triangleEstimate: Int,
        val isJellyDoll: Boolean,
        val isOverLimit: Boolean,
        val isCrasherSpike: Boolean = false,
        val isSelf: Boolean = false,
    )

    @Serializable
    private data class JsonAvatarComplexitySummary(
        val nearbyAvatarCount: Int,
        val totalNearbyArc: Long,
        val selfArc: Int?,
        val jellyDollCount: Int,
        val overLimitCount: Int,
        val maxComplexityLimit: Int,
        val topHeaviestAvatars: List<JsonAvatarComplexityEntry> = emptyList(),
    )

    @Serializable
    private data class JsonSceneDiagnosticsReport(
        val schemaVersion: Int,
        val timestampMs: Long,
        val timestampUtc: String,
        val regionName: String,
        val waterHeight: Float,
        val camera: JsonCameraState,
        val counts: JsonSceneCounts,
        val environment: JsonEnvironmentLayers,
        val pipeline: JsonRenderPipelineTelemetry?,
        val frameTelemetry: JsonFramePerformanceTelemetry?,
        val uiFrameTelemetry: JsonUiFramePerformanceTelemetry? = null,
        val assetTelemetry: JsonAssetPipelineTelemetry? = null,
        val networkTelemetry: JsonNetworkTelemetry? = null,
        val networkDiagnosticsTelemetry: JsonNetworkDiagnosticsTelemetry? = null,
        val textureDecodeTelemetry: JsonTextureDecodeTelemetry? = null,
        val streamerStats: JsonTextureStreamerStats? = null,
        val simTelemetry: JsonSimTelemetry? = null,
        val thermalGovernor: JsonThermalGovernorTelemetry? = null,
        val avatarComplexity: JsonAvatarComplexitySummary? = null,
        val gpuTextureEvictions: Long = 0L,
        val gpuTextureEvictedBytes: Long = 0L,
        val materialStatuses: List<JsonMaterialStatus>,
        val labelSummary: List<JsonLabelCount>,
        val objects: List<JsonSceneObject>,
    )
}
