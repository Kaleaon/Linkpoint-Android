package app.linkpoint.core.diagnostics

import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.parcel.BanLineMode
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.AvatarComplexity
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.BeaconCategory
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MouselookSelfVisibilitySnapshot
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import java.util.UUID

/** Logical UI grouping for 3D Render Metadata diagnostic overlays. */
enum class RenderMetadataOverlayGroup {
    GEOMETRY,
    AVATAR_RIGGING,
    LIGHTING_AND_PROBES,
    PERFORMANCE_AND_TEXTURES,
}

/**
 * Second Life / Firestorm–style 3D Render Metadata diagnostic overlays, backed by a compact
 * bitmask on [RenderDebugFilter.renderMetadataMask] for zero-allocation hot-path checks.
 */
enum class RenderMetadataOverlay(
    val bit: Int,
    val group: RenderMetadataOverlayGroup,
    val isProjectedLabel: Boolean = false,
) {
    BOUNDING_BOXES(1 shl 0, RenderMetadataOverlayGroup.GEOMETRY),
    SURFACE_NORMALS(1 shl 1, RenderMetadataOverlayGroup.GEOMETRY),
    AVATAR_JOINTS(1 shl 2, RenderMetadataOverlayGroup.AVATAR_RIGGING),
    COLLISION_SKELETON(1 shl 3, RenderMetadataOverlayGroup.AVATAR_RIGGING),
    LIGHTS(1 shl 4, RenderMetadataOverlayGroup.LIGHTING_AND_PROBES),
    REFLECTION_PROBES(1 shl 5, RenderMetadataOverlayGroup.LIGHTING_AND_PROBES),
    RAYCAST(1 shl 6, RenderMetadataOverlayGroup.GEOMETRY),
    LOD_INFO(1 shl 7, RenderMetadataOverlayGroup.PERFORMANCE_AND_TEXTURES, isProjectedLabel = true),
    TRIANGLE_COUNT(1 shl 8, RenderMetadataOverlayGroup.PERFORMANCE_AND_TEXTURES, isProjectedLabel = true),
    TEXTURE_DENSITY(1 shl 9, RenderMetadataOverlayGroup.PERFORMANCE_AND_TEXTURES, isProjectedLabel = true),
    ;

    companion object {
        val ALL_MASK: Int = entries.fold(0) { acc, entry -> acc or entry.bit }
        val GEOMETRY_3D_MASK: Int = entries.filterNot { it.isProjectedLabel }.fold(0) { acc, entry -> acc or entry.bit }
        val PROJECTED_LABEL_MASK: Int = entries.filter { it.isProjectedLabel }.fold(0) { acc, entry -> acc or entry.bit }
    }
}

/** Live non-destructive layer and per-object visibility filter controlled by the 3D Diagnostics Inspector. */
data class RenderDebugFilter(
    val showSelfAvatar: Boolean = true,
    val mouselookSelfVisibility: MouselookSelfVisibility = MouselookSelfVisibility.HIDE_ALL,
    val showSelfAttachments: Boolean = true,
    val showOtherAvatars: Boolean = true,
    val showOtherAttachments: Boolean = true,
    /** Hide all non-self, non-friend avatars and their non-HUD body attachments locally. */
    val renderFriendsOnly: Boolean = false,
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
    val showLightRadius: Boolean = false,
    val showSoundRadius: Boolean = false,
    val showHiddenSelection: Boolean = false,
    val showObjectUpdates: Boolean = false,
    /** Bitmask of active [RenderMetadataOverlay] flags (0 = all Render Metadata overlays disabled). */
    val renderMetadataMask: Int = 0,
    val renderMetadataRangeMeters: Float = DEFAULT_RENDER_METADATA_RANGE_METERS,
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

    /** Effective [RenderMetadataOverlay] bitmask including legacy [showReflectionProbes] wiring. */
    val effectiveRenderMetadataMask: Int
        get() = (renderMetadataMask and RenderMetadataOverlay.ALL_MASK) or
            (if (showReflectionProbes) RenderMetadataOverlay.REFLECTION_PROBES.bit else 0)

    val hasActiveRenderMetadataOverlays: Boolean
        get() = effectiveRenderMetadataMask != 0

    val hasActiveRenderMetadataGeometry: Boolean
        get() = (effectiveRenderMetadataMask and RenderMetadataOverlay.GEOMETRY_3D_MASK) != 0

    val hasActiveRenderMetadataLabels: Boolean
        get() = (effectiveRenderMetadataMask and RenderMetadataOverlay.PROJECTED_LABEL_MASK) != 0

    val activeRenderMetadataCount: Int
        get() = Integer.bitCount(effectiveRenderMetadataMask)

    fun isRenderMetadataEnabled(overlay: RenderMetadataOverlay): Boolean = (effectiveRenderMetadataMask and overlay.bit) != 0

    fun withRenderMetadataOverlay(
        overlay: RenderMetadataOverlay,
        enabled: Boolean,
    ): RenderDebugFilter {
        val nextMask = if (enabled) {
            (renderMetadataMask and RenderMetadataOverlay.ALL_MASK) or overlay.bit
        } else {
            (renderMetadataMask and RenderMetadataOverlay.ALL_MASK) and overlay.bit.inv()
        }
        return if (overlay == RenderMetadataOverlay.REFLECTION_PROBES) {
            copy(renderMetadataMask = nextMask, showReflectionProbes = enabled)
        } else {
            copy(renderMetadataMask = nextMask)
        }
    }

    val hasActiveDiagnosticOverlays: Boolean
        get() = hasActiveCategoryBeacons ||
            highlightTransparent ||
            showWireframe ||
            showPhysicsShapes ||
            showLightRadius ||
            showSoundRadius ||
            showHiddenSelection ||
            showObjectUpdates ||
            hasActiveRenderMetadataOverlays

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
        showLightRadius = false,
        showSoundRadius = false,
        showHiddenSelection = false,
        showObjectUpdates = false,
        renderMetadataMask = 0,
        showReflectionProbes = false,
    )

    val hasActiveOverrides: Boolean
        get() = !showSelfAvatar ||
            !showSelfAttachments ||
            !showOtherAvatars ||
            !showOtherAttachments ||
            renderFriendsOnly ||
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
            showPhysicsShapes ||
            showLightRadius ||
            showSoundRadius ||
            showHiddenSelection ||
            showObjectUpdates ||
            hasActiveRenderMetadataOverlays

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
        const val DEFAULT_RENDER_METADATA_RANGE_METERS: Float = 64f
        const val MIN_RENDER_METADATA_RANGE_METERS: Float = 8f
        const val MAX_RENDER_METADATA_RANGE_METERS: Float = 128f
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
        isFriendAvatar: Boolean = false,
        isAlwaysRenderAvatar: Boolean = false,
    ): Boolean {
        val isolated = isolatedLocalId
        if (isolated != null) return localId == isolated
        if (localId in hiddenLocalIds) return false
        if (isReflectionProbe && !isRenderMetadataEnabled(RenderMetadataOverlay.REFLECTION_PROBES)) return false
        if (isAvatar) {
            if (isSelfAvatar) {
                if (!showSelfAvatar) return false
                if (MouselookSelfVisibilitySnapshot.shouldHideSelfAvatarForRender(isMouselook, mouselookSelfVisibility)) {
                    return false
                }
            } else if (!showOtherAvatars || (renderFriendsOnly && !isFriendAvatar && !isAlwaysRenderAvatar)) {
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
            } else if (
                !showOtherAttachments ||
                (renderFriendsOnly && !isFriendAvatar && !isAlwaysRenderAvatar && !AttachmentPoint.isHud(attachmentPoint))
            ) {
                return false
            }
        }
        if (isMesh && !showMeshes) return false
        if (isSculpt && !showSculpts) return false
        if (isPrim && !showPrims) return false
        return true
    }

    /**
     * Evaluates whether an object is eligible to draw in reflection/probe passes, bypassing only
     * mouselook self-hiding while still enforcing explicit debug overrides (`showSelfAvatar`,
     * `showSelfAttachments`, `hiddenLocalIds`, `isolatedLocalId`, and geometry-type toggles).
     */
    fun shouldDrawObjectForReflection(
        localId: Long,
        isAvatar: Boolean,
        isSelfAvatar: Boolean,
        isAttachment: Boolean,
        isSelfAttachment: Boolean,
        isMesh: Boolean,
        isSculpt: Boolean,
        isPrim: Boolean,
        isReflectionProbe: Boolean = false,
        attachmentPoint: Int = 0,
        isFriendAvatar: Boolean = false,
        isAlwaysRenderAvatar: Boolean = false,
    ): Boolean = shouldDrawObject(
        localId = localId,
        isAvatar = isAvatar,
        isSelfAvatar = isSelfAvatar,
        isAttachment = isAttachment,
        isSelfAttachment = isSelfAttachment,
        isMesh = isMesh,
        isSculpt = isSculpt,
        isPrim = isPrim,
        isMouselook = false,
        isReflectionProbe = isReflectionProbe,
        attachmentPoint = attachmentPoint,
        isRiggedHeadAttachment = false,
        isFriendAvatar = isFriendAvatar,
        isAlwaysRenderAvatar = isAlwaysRenderAvatar,
    )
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
    val pboStagingBytes: Long = 0L,
    val pboUploadCount: Long = 0L,
    val pboCpuFallbackCount: Long = 0L,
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
    val mainPassDrawCalls: Int = drawCalls.coerceAtLeast(0),
    val mainPassTriangleCount: Int = triangleCount.coerceAtLeast(0),
    val offscreenDrawCalls: Int = 0,
    val offscreenTriangleCount: Int = 0,
    /** Explicit draw-load measurement scope (e.g., `culled_exact` for GLES, `culled_cpu_estimate` for Filament). */
    val drawTelemetryScope: String? = null,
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
        const val DRAW_SCOPE_CULLED_EXACT: String = "culled_exact"
        const val DRAW_SCOPE_CULLED_CPU_ESTIMATE: String = "culled_cpu_estimate"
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
    val httpErrors429: Long = 0L,
    val httpErrors5xx: Long = 0L,
    val httpErrors4xx: Long = 0L,
    val httpTimeouts: Long = 0L,
    val httpRetries: Long = 0L,
    val windowHttpErrorRate: Float = 0f,
    val windowHttpRequests: Long = 0L,
    val windowHttpErrors: Long = 0L,
    val activeHttpRequests: Int = 0,
    val pending: Int = 0,
    val decodeCount: Long = 0L,
    val decodeAvgMs: Float = 0f,
    val decodeP50Ms: Float = 0f,
    val decodeP95Ms: Float = 0f,
    val decodeMaxMs: Float = 0f,
    val decodeLastMs: Float = 0f,
    val httpFetchCount: Long = 0L,
    val httpFetchAvgMs: Float = 0f,
    val httpFetchP50Ms: Float = 0f,
    val httpFetchP95Ms: Float = 0f,
    val httpFetchMaxMs: Float = 0f,
    val httpFetchLastMs: Float = 0f,
    val httpBytesIn: Long = 0L,
    val httpInKbps: Float = 0f,
    val rangeRequests: Long = 0L,
    val partialCacheHits: Long = 0L,
    val continuationFetches: Long = 0L,
    val fullBodyFallbacks: Long = 0L,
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
    val totalHttpErrors429: Long get() = textures.httpErrors429 + meshes.httpErrors429 + materials.httpErrors429 + sculpts.httpErrors429
    val totalHttpErrors5xx: Long get() = textures.httpErrors5xx + meshes.httpErrors5xx + materials.httpErrors5xx + sculpts.httpErrors5xx
    val totalHttpErrors4xx: Long get() = textures.httpErrors4xx + meshes.httpErrors4xx + materials.httpErrors4xx + sculpts.httpErrors4xx
    val totalHttpTimeouts: Long get() = textures.httpTimeouts + meshes.httpTimeouts + materials.httpTimeouts + sculpts.httpTimeouts
    val totalHttpRetries: Long get() = textures.httpRetries + meshes.httpRetries + materials.httpRetries + sculpts.httpRetries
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
