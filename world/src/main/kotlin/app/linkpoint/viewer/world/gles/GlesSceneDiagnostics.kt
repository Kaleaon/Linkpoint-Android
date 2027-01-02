package app.linkpoint.viewer.world.gles

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.diagnostics.CoreTrace
import app.linkpoint.core.diagnostics.MaterialCompileRecord
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.diagnostics.RenderPipelineTelemetry
import app.linkpoint.core.diagnostics.SceneDiagnosticsSnapshot
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.scene.*
import app.linkpoint.viewer.world.DevicePowerState
import app.linkpoint.viewer.world.VirtualWorldNode
import app.linkpoint.viewer.world.WorldStats
import app.linkpoint.viewer.world.shared.DiagnosticDrawnRecord
import app.linkpoint.viewer.world.shared.DiagnosticFaceSnapshot
import app.linkpoint.viewer.world.shared.DiagnosticTextureInfo
import app.linkpoint.viewer.world.shared.FramePacingTelemetry
import app.linkpoint.viewer.world.shared.GpuMemoryBreakdown
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.world.shared.SharedPendingRayTarget
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SharedSceneDiagnostics
import app.linkpoint.viewer.world.shared.SplitAvatarBodyOwnership
import java.util.UUID

/** Rendered object record maintained by [GlesWorldRenderer] for draw-list emission and diagnostics. */
internal class GlesDrawnObject(
    val localId: Long,
    val signature: Int,
    val faces: List<GlesMeshBuffer>,
    val apps: List<FaceAppearance?>,
    val ownsFaces: Boolean = false,
    val ownedFaces: BooleanArray? = null,
    val isRiggedAttachment: Boolean = false,
    val isAnimesh: Boolean = false,
    val animeshRootLocalId: Long? = null,
    val ownerAvatarLocalId: Long? = null,
    val riggedSkin: LlMesh.MeshSkin? = null,
    val jointBounds: MeshSkinner.JointBounds? = null,
    val cpuSkinningFaces: List<MeshFace?>? = null,
    val baseFlexMesh: List<MeshFace>? = null,
    val isGpuSkinned: Boolean = false,
    val boneCount: Int = 0,
    val meshActiveJoints: IntArray? = null,
    val faceActiveJoints: List<IntArray?>? = null,
    val faceBoneCounts: IntArray? = null,
    val isSelfAvatar: Boolean = false,
    val isBodyAttachment: Boolean = false,
    val isSelfAttachment: Boolean = false,
    val attachmentPointName: String? = null,
    val meshAssetId: String? = null,
    val meshLod: String? = null,
    val geometryKind: String = "Prim",
    var localHalfExtents: Vec3 = Vec3(0.5f, 0.5f, 0.5f),
) {
    val tx = FloatArray(16)
    var worldCenterPos: Vec3 = Vec3.ZERO
    var worldCenterRot: Quat = Quat.IDENTITY
    var appliedScale: Vec3 = Vec3(1f, 1f, 1f)
    var worldHalfExtents: Vec3 = localHalfExtents
    var posedCullRadius: Float = 0f
    val localPosedCenter = FloatArray(3)
    var hasLocalPosedCenter: Boolean = false
    var appliedPoseRevision: Long = -1L
    var appliedVertexMorphRevision: Long = 0L
    var appliedVertexMorphs: ClassicVertexMorphWeights = ClassicVertexMorphWeights.NEUTRAL
    var appliedAttachmentTransformSignature: Long = SharedAvatarPoseCoordinator.INVALID_ATTACHMENT_TRANSFORM_SIGNATURE
    var appliedJellyDoll: Boolean = false
    var boneScratch: FloatArray? = null
    var fullBoneScratch: FloatArray? = null
    var faceBoneScratch: Array<FloatArray?>? = null
    val appliedShaderPath = Array(faces.size) { "gles_lit" }
    val appliedHidden = BooleanArray(faces.size)
    val appliedIsBom = BooleanArray(faces.size)
    val appliedFaceAlpha = FloatArray(faces.size) { 1f }
    val appliedTextureIds = arrayOfNulls<UUID>(faces.size)
    val appliedNormalIds = arrayOfNulls<UUID>(faces.size)
    val appliedMrIds = arrayOfNulls<UUID>(faces.size)
    val appliedEmissiveIds = arrayOfNulls<UUID>(faces.size)
    val appliedOcclusionIds = arrayOfNulls<UUID>(faces.size)
    val appliedSpecularIds = arrayOfNulls<UUID>(faces.size)
    val appliedSpecularColorIds = arrayOfNulls<UUID>(faces.size)
    val appliedTransmissionIds = arrayOfNulls<UUID>(faces.size)
    val appliedThicknessIds = arrayOfNulls<UUID>(faces.size)
    val appliedClearcoatIds = arrayOfNulls<UUID>(faces.size)
    val appliedClearcoatRoughnessIds = arrayOfNulls<UUID>(faces.size)
    val appliedClearcoatNormalIds = arrayOfNulls<UUID>(faces.size)
    val appliedSheenColorIds = arrayOfNulls<UUID>(faces.size)
    val appliedSheenRoughnessIds = arrayOfNulls<UUID>(faces.size)
    val appliedAnisotropyIds = arrayOfNulls<UUID>(faces.size)
    val appliedDiffuseTransmissionIds = arrayOfNulls<UUID>(faces.size)
    val appliedDiffuseTransmissionColorIds = arrayOfNulls<UUID>(faces.size)
    val appliedPbrAlphaMode = arrayOfNulls<String>(faces.size)

    inline fun forEachAppliedTextureId(action: (UUID) -> Unit) {
        for (id in appliedTextureIds) if (id != null) action(id)
        for (id in appliedNormalIds) if (id != null) action(id)
        for (id in appliedMrIds) if (id != null) action(id)
        for (id in appliedEmissiveIds) if (id != null) action(id)
        for (id in appliedOcclusionIds) if (id != null) action(id)
        for (id in appliedSpecularIds) if (id != null) action(id)
        for (id in appliedSpecularColorIds) if (id != null) action(id)
        for (id in appliedTransmissionIds) if (id != null) action(id)
        for (id in appliedThicknessIds) if (id != null) action(id)
        for (id in appliedClearcoatIds) if (id != null) action(id)
        for (id in appliedClearcoatRoughnessIds) if (id != null) action(id)
        for (id in appliedClearcoatNormalIds) if (id != null) action(id)
        for (id in appliedSheenColorIds) if (id != null) action(id)
        for (id in appliedSheenRoughnessIds) if (id != null) action(id)
        for (id in appliedAnisotropyIds) if (id != null) action(id)
        for (id in appliedDiffuseTransmissionIds) if (id != null) action(id)
        for (id in appliedDiffuseTransmissionColorIds) if (id != null) action(id)
    }
    var hasTransparentFace: Boolean = false
    var hiddenByOcclusion: Boolean = false
    var occludedFramesRetained: Int = 0
    var needsFlexiResync: Boolean = false
    var builtAsShadowOnly: Boolean = false

    fun ownsFace(index: Int): Boolean = SplitAvatarBodyOwnership.ownsFace(index, ownsFaces, ownedFaces)

    val hasOwnedFaces: Boolean =
        SplitAvatarBodyOwnership.hasOwnedFaces(faces.size, ownsFaces, ownedFaces)

    val ownedGeometryBytes: Long
        get() = if (!hasOwnedFaces) {
            0L
        } else {
            SplitAvatarBodyOwnership.computeOwnedGeometryBytes(
                faces = faces,
                ownsFaces = ownsFaces,
                ownedFaces = ownedFaces,
                estimatedBytesOf = { it.estimatedGpuBytes() },
            )
        }

    internal var trackedOwnedGeometryBytes: Long = ownedGeometryBytes

    fun destroy() {
        for (i in faces.indices) {
            if (ownsFace(i)) {
                faces[i].destroy()
            }
        }
    }
}

/**
 * Reusable, zero-allocation per-frame draw-call and triangle accumulator owned by
 * [GlesWorldRenderer] and passed into active render passes.
 */
class GlesFrameCounters {
    var drawCalls: Int = 0
        private set
    var triangleCount: Int = 0
        private set

    fun reset() {
        drawCalls = 0
        triangleCount = 0
    }

    fun recordTriangles(triangles: Int) {
        drawCalls++
        if (triangles > 0) {
            triangleCount += triangles
        }
    }

    fun recordIndexedTriangles(indexCount: Int) {
        drawCalls++
        val tris = indexCount / 3
        if (tris > 0) {
            triangleCount += tris
        }
    }

    fun recordQuad() {
        drawCalls++
        triangleCount += 2
    }
}

/**
 * Zero-allocation, thread-safe counter for OpenGL ES skipped-frame reasons mirroring
 * [app.linkpoint.viewer.world.FilamentSkipFrameStatsTracker] for cross-backend diagnostics parity.
 */
internal class GlesSkipFrameStatsTracker {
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

    fun recordIdle() {
        idleCount++
    }

    fun recordSpurious() {
        spuriousCount++
    }

    fun recordDisplayStuffed() {
        displayStuffedCount++
    }

    fun recordReclaimMemory() {
        reclaimMemoryCount++
    }

    fun reset() {
        idleCount = 0L
        spuriousCount = 0L
        displayStuffedCount = 0L
        reclaimMemoryCount = 0L
    }
}

/**
 * Reusable, zero-allocation holder for the most recent frame's live OpenGL ES post-processing
 * execution state, written on the GL thread at the end of `renderFrame` and read by
 * `captureSceneDiagnostics`.
 */
internal class GlesPostPassTelemetrySnapshot {
    @Volatile
    var postProcessingEnabled: Boolean = false
        private set

    @Volatile
    var toneMapping: String = DIRECT_TONE_MAPPING
        private set

    @Volatile
    var bloomEnabled: Boolean = false
        private set

    @Volatile
    var bloomStrength: Float = 0f
        private set

    @Volatile
    var bloomLevels: Int = 0
        private set

    @Volatile
    var bloomHighlightClamp: Float = 0f
        private set

    @Volatile
    var viewFogEnabled: Boolean = false
        private set

    @Volatile
    var viewFogIblColor: Boolean = false
        private set

    @Volatile
    var godRaysActive: Boolean = false
        private set

    @Volatile
    var godRaysStrength: Float = 0f
        private set

    @Volatile
    var refractionPassActive: Boolean = false
        private set

    fun reset() {
        postProcessingEnabled = false
        toneMapping = DIRECT_TONE_MAPPING
        bloomEnabled = false
        bloomStrength = 0f
        bloomLevels = 0
        bloomHighlightClamp = 0f
        viewFogEnabled = false
        viewFogIblColor = false
        godRaysActive = false
        godRaysStrength = 0f
        refractionPassActive = false
    }

    fun update(
        usePostComposite: Boolean,
        toneMapper: ToneMapperCurve,
        runBloom: Boolean,
        appliedBloomStrength: Float,
        bloomLevels: Int,
        godRaysActive: Boolean,
        godRaysStrength: Float,
        refractionPassActive: Boolean,
        bloomHighlightClamp: Float = if (usePostComposite && runBloom) FilamentRenderPolicy.MAX_BLOOM_HIGHLIGHT_CLAMP else 0f,
        viewFogEnabled: Boolean = false,
        viewFogIblColor: Boolean = false,
    ) {
        postProcessingEnabled = usePostComposite
        toneMapping =
            if (usePostComposite) {
                FilamentRenderPolicy.toneMappingLabel(toneMapper)
            } else {
                DIRECT_TONE_MAPPING
            }
        val activeBloom = usePostComposite && runBloom
        bloomEnabled = activeBloom
        bloomStrength = if (activeBloom) appliedBloomStrength.coerceAtLeast(0f) else 0f
        this.bloomLevels = if (activeBloom) bloomLevels.coerceAtLeast(0) else 0
        this.bloomHighlightClamp = if (activeBloom && bloomHighlightClamp.isFinite()) bloomHighlightClamp.coerceAtLeast(0f) else 0f
        this.viewFogEnabled = viewFogEnabled
        this.viewFogIblColor = viewFogEnabled && viewFogIblColor
        this.godRaysActive = godRaysActive
        this.godRaysStrength = if (godRaysActive) godRaysStrength.coerceAtLeast(0f) else 0f
        this.refractionPassActive = refractionPassActive
    }

    fun toRenderPipelineTelemetry(
        isEs3: Boolean,
        dynamicResolutionEnabled: Boolean,
        maxRenderScalePercent: Int,
        auroraSkyActive: Boolean,
        shaderVariantsWarmed: Int = 0,
        shaderVariantsScheduled: Int = 0,
        skipFrameIdleCount: Long = 0L,
        skipFrameSpuriousCount: Long = 0L,
        skipFrameDisplayStuffedCount: Long = 0L,
        skipFrameReclaimMemoryCount: Long = 0L,
        pboStagingBytes: Long = 0L,
        pboUploadCount: Long = 0L,
        pboCpuFallbackCount: Long = 0L,
    ): RenderPipelineTelemetry = RenderPipelineTelemetry(
        backendLabel = if (isEs3) "OpenGL ES 3.0" else "OpenGL ES 2.0",
        postProcessingEnabled = postProcessingEnabled,
        toneMapping = toneMapping,
        bloomEnabled = bloomEnabled,
        bloomStrength = bloomStrength,
        bloomLevels = bloomLevels,
        bloomHighlightClamp = bloomHighlightClamp,
        viewFogEnabled = viewFogEnabled,
        viewFogIblColor = viewFogIblColor,
        dynamicResolutionEnabled = dynamicResolutionEnabled,
        maxRenderScalePercent = maxRenderScalePercent,
        auroraSkyActive = auroraSkyActive,
        godRaysActive = godRaysActive,
        godRaysStrength = godRaysStrength,
        refractionPassActive = refractionPassActive,
        shaderVariantsWarmed = shaderVariantsWarmed,
        shaderVariantsScheduled = shaderVariantsScheduled,
        skipFrameIdleCount = skipFrameIdleCount.coerceAtLeast(0L),
        skipFrameSpuriousCount = skipFrameSpuriousCount.coerceAtLeast(0L),
        skipFrameDisplayStuffedCount = skipFrameDisplayStuffedCount.coerceAtLeast(0L),
        skipFrameReclaimMemoryCount = skipFrameReclaimMemoryCount.coerceAtLeast(0L),
        pboStagingBytes = pboStagingBytes.coerceAtLeast(0L),
        pboUploadCount = pboUploadCount.coerceAtLeast(0L),
        pboCpuFallbackCount = pboCpuFallbackCount.coerceAtLeast(0L),
    )

    companion object {
        const val DIRECT_TONE_MAPPING: String = "DIRECT"
    }
}

/**
 * Source-compatible alias for the shared [app.linkpoint.viewer.world.shared.GpuMemoryBreakdown]
 * populated by [GlesWorldRenderer.computeGpuMemoryBreakdown].
 */
internal typealias GlesGpuMemoryBreakdown = app.linkpoint.viewer.world.shared.GpuMemoryBreakdown

/**
 * Incremental tracker for unshared GPU face buffers owned by [GlesDrawnObject] entries where
 * `ownsFaces == true`.
 */
internal class GlesOwnedGeometryTracker {
    @Volatile
    var totalBytes: Long = 0L
        private set

    fun onReplace(
        old: GlesDrawnObject?,
        replacement: GlesDrawnObject,
    ) {
        val removed = old?.trackedOwnedGeometryBytes ?: 0L
        if (old != null) {
            old.trackedOwnedGeometryBytes = 0L
        }
        val added = replacement.ownedGeometryBytes
        replacement.trackedOwnedGeometryBytes = added
        totalBytes = (totalBytes - removed + added).coerceAtLeast(0L)
    }

    fun onRemove(removed: GlesDrawnObject?) {
        if (removed == null) return
        val previous = removed.trackedOwnedGeometryBytes
        removed.trackedOwnedGeometryBytes = 0L
        totalBytes = (totalBytes - previous).coerceAtLeast(0L)
    }

    /**
     * Reconcile a single live [GlesDrawnObject]'s current [GlesDrawnObject.ownedGeometryBytes]
     * against its previously tracked contribution (for example after lazy wireframe IBO creation
     * or destruction). Returns the signed byte delta applied to [totalBytes].
     */
    fun reconcile(d: GlesDrawnObject): Long {
        val current = d.ownedGeometryBytes
        val delta = current - d.trackedOwnedGeometryBytes
        if (delta != 0L) {
            d.trackedOwnedGeometryBytes = current
            totalBytes = (totalBytes + delta).coerceAtLeast(0L)
        }
        return delta
    }

    /**
     * Reconcile [totalBytes] across all live [drawn] and [neighborDrawn] objects so lazy
     * wireframe IBO allocations and evictions are reflected accurately without drift.
     * Returns the signed net change applied to [totalBytes].
     */
    fun reconcile(
        drawn: Collection<GlesDrawnObject>,
        neighborDrawn: Collection<GlesDrawnObject> = emptyList(),
    ): Long {
        val previous = totalBytes
        var recomputed = 0L
        for (d in drawn) {
            val current = d.ownedGeometryBytes
            d.trackedOwnedGeometryBytes = current
            recomputed += current
        }
        for (d in neighborDrawn) {
            val current = d.ownedGeometryBytes
            d.trackedOwnedGeometryBytes = current
            recomputed += current
        }
        totalBytes = recomputed
        return recomputed - previous
    }

    fun clear() {
        totalBytes = 0L
    }
}

/**
 * Thin OpenGL ES adapter over [SharedSceneDiagnostics], guaranteeing 100% parity with Filament's
 * full-scene diagnostics, tap-to-inspect ray targets, and TalkBack virtual nodes.
 */
internal object GlesSceneDiagnostics {

    private fun toDiagnosticRecords(drawn: Map<Long, GlesDrawnObject>): Map<Long, DiagnosticDrawnRecord> {
        val out = HashMap<Long, DiagnosticDrawnRecord>(drawn.size)
        for ((localId, d) in drawn.entries) {
            val skinningMode = when {
                d.appliedJellyDoll -> "JellyDoll"
                d.geometryKind == "AvatarBody" && d.isGpuSkinned -> "AvatarGPU"
                d.isGpuSkinned -> "GLES_GPU"
                d.isRiggedAttachment || (d.isAnimesh && d.riggedSkin != null) -> "GLES_CPU"
                d.geometryKind == "AvatarBody" -> "AvatarCPU"
                else -> "Static"
            }
            val faces = ArrayList<DiagnosticFaceSnapshot>(d.faces.size)
            for (i in d.faces.indices) {
                val f = d.faces[i]
                faces += DiagnosticFaceSnapshot(
                    faceIndex = f.faceIndex,
                    appearance = d.apps.getOrNull(i),
                    shaderPath = d.appliedShaderPath.getOrElse(i) { "gles_lit" },
                    hidden = d.appliedHidden.getOrElse(i) { false },
                    alpha = d.appliedFaceAlpha.getOrElse(i) { 1f },
                    textureId = d.appliedTextureIds.getOrNull(i),
                    isBom = d.appliedIsBom.getOrElse(i) { false },
                    pbrAlphaMode = d.appliedPbrAlphaMode.getOrNull(i),
                )
            }
            out[localId] = DiagnosticDrawnRecord(
                localId = localId,
                worldCenterPos = d.worldCenterPos,
                worldCenterRot = d.worldCenterRot,
                appliedScale = d.appliedScale,
                worldHalfExtents = d.worldHalfExtents,
                attachmentPointName = d.attachmentPointName,
                geometryKind = d.geometryKind,
                meshAssetId = d.meshAssetId,
                meshLod = d.meshLod,
                skinningMode = skinningMode,
                faces = faces,
            )
        }
        return out
    }

    fun buildDiagnosticRayTargets(
        session: ViewerSession,
        drawn: Map<Long, GlesDrawnObject>,
        pose: CameraPose,
        fov: Float,
        culler: FrustumCuller?,
        selfLocalId: Long?,
        lodFactor: Float,
        textures: GlesTextureCache?,
        textureFetcher: TextureFetcher,
        waterHiddenLocalIds: Set<Long>,
        meshes: MeshFetcher,
        sculpts: SculptFetcher,
    ): List<SharedPendingRayTarget> = SharedSceneDiagnostics.buildDiagnosticRayTargets(
        session = session,
        drawn = toDiagnosticRecords(drawn),
        pose = pose,
        fov = fov,
        culler = culler,
        selfLocalId = selfLocalId,
        lodFactor = lodFactor,
        waterHiddenLocalIds = waterHiddenLocalIds,
        peekResidentTexture = { id ->
            textures?.peekResident(id)?.let { DiagnosticTextureInfo(it.isPreviewMip, it.isFullyTransparent) }
        },
        textureFetcher = textureFetcher,
        meshes = meshes,
        sculpts = sculpts,
    )

    fun captureSnapshot(
        session: ViewerSession,
        drawn: Map<Long, GlesDrawnObject>,
        avatarTracker: SharedAvatarPoseCoordinator,
        pose: CameraPose,
        cameraModeLabel: String,
        fov: Float,
        drawDist: Float,
        filter: RenderDebugFilter,
        culler: FrustumCuller?,
        selfLocalId: Long?,
        lodFactor: Float,
        textures: GlesTextureCache?,
        textureFetcher: TextureFetcher,
        waterHiddenLocalIds: Set<Long>,
        meshes: MeshFetcher,
        sculpts: SculptFetcher,
        particlesCount: Int,
        lightsCount: Int,
        skyEnabled: Boolean,
        cloudsActive: Boolean,
        starsActive: Boolean,
        terrainActive: Boolean,
        waterActive: Boolean,
        materialStatuses: List<MaterialCompileRecord>,
        includeMeshIntegrityCheck: Boolean,
        includeAllRegionObjects: Boolean,
        pipelineTelemetry: app.linkpoint.core.diagnostics.RenderPipelineTelemetry? = null,
        frameTelemetry: app.linkpoint.core.diagnostics.FramePerformanceTelemetry? = null,
        uiFrameTelemetry: app.linkpoint.core.diagnostics.UiFramePerformanceTelemetry? = null,
        materialFetcher: MaterialFetcher? = null,
        sharedPool: SharedRenderResourcePool? = null,
        thermalGovernor: app.linkpoint.core.diagnostics.ThermalGovernorTelemetry? = null,
    ): SceneDiagnosticsSnapshot = SharedSceneDiagnostics.buildSnapshot(
        session = session,
        drawn = toDiagnosticRecords(drawn),
        pose = pose,
        fov = fov,
        cameraModeLabel = cameraModeLabel,
        drawDist = drawDist,
        culler = culler,
        filter = filter,
        selfLocalId = selfLocalId,
        lodFactor = lodFactor,
        particlesCount = particlesCount,
        lightsCount = lightsCount,
        skyEnabled = skyEnabled,
        cloudsActive = cloudsActive,
        starsActive = starsActive,
        terrainActive = terrainActive,
        waterActive = waterActive,
        materialStatuses = materialStatuses,
        waterHiddenLocalIds = waterHiddenLocalIds,
        isJellyDolled = avatarTracker::isJellyDolled,
        peekResidentTexture = { id ->
            textures?.peekResident(id)?.let { DiagnosticTextureInfo(it.isPreviewMip, it.isFullyTransparent) }
        },
        textureFetcher = textureFetcher,
        meshes = meshes,
        sculpts = sculpts,
        includeMeshIntegrityCheck = includeMeshIntegrityCheck,
        includeAllRegionObjects = includeAllRegionObjects,
        pipelineTelemetry = pipelineTelemetry,
        frameTelemetry = frameTelemetry,
        uiFrameTelemetry = uiFrameTelemetry,
        materialFetcher = materialFetcher,
        sharedPool = sharedPool,
        thermalGovernor = thermalGovernor,
        gpuTextureEvictions = textures?.gpuTextureEvictions ?: 0L,
        gpuTextureEvictedBytes = textures?.gpuTextureEvictedBytes ?: 0L,
    )

    fun projectVirtualWorldNodes(
        session: ViewerSession,
        pose: CameraPose,
        fovDegrees: Float,
        selfLocalId: Long?,
        width: Int,
        height: Int,
        maxNodes: Int = SharedSceneDiagnostics.DEFAULT_MAX_VIRTUAL_SCENE_NODES,
        viewportOffsetX: Int = 0,
        viewportWidth: Int = width,
        nearPlane: Float = 0.1f,
        farPlane: Float = 1000f,
        maxDistanceMeters: Float = SharedSceneDiagnostics.DEFAULT_MAX_A11Y_SCENE_DISTANCE,
        strings: app.linkpoint.viewer.world.shared.VirtualAccessibilityStrings =
            app.linkpoint.viewer.world.shared.VirtualAccessibilityStrings.DEFAULT,
    ): List<VirtualWorldNode> = SharedSceneDiagnostics.buildVirtualAccessibilityNodes(
        session = session,
        pose = pose,
        fovDegrees = fovDegrees,
        nearPlane = nearPlane,
        farPlane = farPlane,
        selfLocalId = selfLocalId,
        width = width,
        height = height,
        maxNodes = maxNodes,
        viewportOffsetX = viewportOffsetX,
        viewportWidth = viewportWidth,
        maxDistanceMeters = maxDistanceMeters,
        strings = strings,
    )
}

/**
 * Pure-Kotlin coordinator for [GlesWorldRenderer.drainPendingTrimWhenStopped].
 *
 * Ensures that when a stopped GLES renderer drains an `onTrimMemory` / `onLowMemory` request on
 * the offscreen EGL context, all queued `glDelete*` commands complete synchronously via
 * [finishGl] (`GLES20.glFinish()`) before returning so software and hardware GL drivers release
 * backing native/GPU allocations promptly.
 */
internal fun runGlesStoppedTrimDrain(
    destroyed: Boolean,
    isPending: Boolean,
    glInitialized: Boolean,
    consumePendingTier: () -> Unit,
    makeCurrentOffscreenStatus: () -> GlesEglStatus,
    drainTrim: () -> Unit,
    finishGl: () -> Unit,
    onContextLost: () -> Unit,
) {
    if (destroyed || !isPending) return
    if (!glInitialized) {
        consumePendingTier()
        return
    }
    when (makeCurrentOffscreenStatus()) {
        GlesEglStatus.OK -> {
            drainTrim()
            finishGl()
        }

        GlesEglStatus.CONTEXT_LOST -> {
            consumePendingTier()
            onContextLost()
        }

        GlesEglStatus.SURFACE_ERROR, GlesEglStatus.NOT_READY -> Unit
    }
}

/**
 * Pure-Kotlin coordinator for [GlesWorldRenderer.drainPendingTrim].
 *
 * Evicts GPU textures, sweeps inactive GPU geometry caches, releases direct native staging
 * buffers (particle, weather, terrain, and geometry scratch pools), and under
 * [MemoryTrimTier.AGGRESSIVE] releases offscreen bloom and shadow targets.
 */
internal fun runGlesMemoryTrim(
    tier: MemoryTrimTier,
    protectActiveFrame: Boolean,
    evictNeighbors: () -> Unit = {},
    clearRetainedDrawCache: () -> Unit = {},
    trimTextures: (MemoryTrimTier, Boolean) -> Unit,
    clearSplitSpecularCache: () -> Unit = {},
    trimAndSweepGeometry: (Boolean) -> Unit,
    releaseParticleBuffers: () -> Unit,
    releaseWeatherBuffers: () -> Unit,
    releaseTerrainStagingBuffers: () -> Unit,
    releaseGeometryScratchBuffers: () -> Unit,
    onScratchLifecycleTrim: (MemoryTrimTier) -> Unit = {},
    clearSculptFaceCache: () -> Unit,
    releasePostTargets: () -> Unit,
    releaseShadowTargets: () -> Unit,
    trimSkyIbl: (Boolean) -> Unit = {},
    trimSplitSpecular: (Boolean) -> Unit = {},
    trimSplitTransmissionThickness: (Boolean) -> Unit = {},
    refreshGpuMemoryStats: () -> Unit = {},
) {
    val aggressive = tier.isAggressive
    if (aggressive) {
        evictNeighbors()
    }
    if (aggressive || !protectActiveFrame) {
        clearRetainedDrawCache()
    }
    trimTextures(tier, protectActiveFrame)
    clearSplitSpecularCache()
    trimSplitSpecular(aggressive)
    trimSplitTransmissionThickness(aggressive)
    trimAndSweepGeometry(aggressive)
    releaseParticleBuffers()
    releaseWeatherBuffers()
    releaseTerrainStagingBuffers()
    releaseGeometryScratchBuffers()
    onScratchLifecycleTrim(tier)
    trimSkyIbl(aggressive)
    if (aggressive) {
        clearSculptFaceCache()
        releasePostTargets()
        releaseShadowTargets()
    }
    refreshGpuMemoryStats()
}

/**
 * Pure-Kotlin coordinator for [GlesWorldRenderer.evictInactiveCachesOnRegionChange].
 *
 * Clears the retained draw cache, sweeps inactive GPU geometry caches, clears sculpt face caches,
 * evicts inactive GPU textures, clears split-specular and split-transmission/thickness GPU caches,
 * and releases particle, weather, and geometry scratch buffers so native and video memory from the
 * previous region are not retained across teleports.
 */
internal fun runGlesRegionChangeCacheEviction(
    clearRetainedDrawCache: () -> Unit = {},
    trimAndSweepGeometry: () -> Unit,
    clearSculptFaceCache: () -> Unit,
    evictInactiveTextures: () -> Unit,
    clearSplitSpecularCache: () -> Unit = {},
    clearSplitTransmissionThicknessCache: () -> Unit = {},
    releaseParticleBuffers: () -> Unit,
    releaseWeatherBuffers: () -> Unit,
    releaseGeometryScratchBuffers: () -> Unit,
    onScratchLifecycleRegionChange: () -> Unit = {},
) {
    clearRetainedDrawCache()
    trimAndSweepGeometry()
    clearSculptFaceCache()
    evictInactiveTextures()
    clearSplitSpecularCache()
    clearSplitTransmissionThicknessCache()
    releaseParticleBuffers()
    releaseWeatherBuffers()
    releaseGeometryScratchBuffers()
    onScratchLifecycleRegionChange()
}

/**
 * Wraps [block] in a [CoreTrace.section] span, keeping OpenGL ES render-phase trace sections in
 * parity with Filament and `WorldFrameTrace` with `Trace.isEnabled()` gating and test-bridge
 * observability.
 */
internal inline fun <T> glesTraceSection(name: String, block: () -> T): T = CoreTrace.section(name, block)

/**
 * Pure-Kotlin 1 Hz [WorldStats] builder for [GlesWorldRenderer.publishFrameTelemetryStats].
 *
 * Expects [frameCount] to be the elapsed-time normalized FPS from `FpsWindowRollover.evaluate`.
 * Populates 3D frame pacing, `gpuDurationSampleCount`, separated `uiFrameTelemetry`, network/J2K
 * metrics, `thermalGovernor`, and all 8 individual thermal governor fields on [WorldStats] so
 * `WorldPerformanceOverlay` and MCP render-stats exports stay in parity with Filament.
 */
fun buildGles1HzWorldStats(
    currentStats: WorldStats,
    frameCount: Int,
    avgFrameMs: Float,
    nowNanos: Long,
    engineLabel: String,
    effectiveBatterySaver: Boolean,
    maxRenderScalePercent: Int,
    vsyncStatus: String,
    targetFps: Int,
    frameTelemetry: FramePacingTelemetry,
    framePacing: SharedFramePacingCoordinator,
    powerState: DevicePowerState,
    session: ViewerSession,
    textureFetcher: TextureFetcher,
    previewMipCount: Int = 0,
    upgradedOnGpuCount: Int = 0,
    texBytesUsed: Long = 0L,
    gpuMemoryBreakdown: GpuMemoryBreakdown? = null,
    gpuTextureEvictions: Long = 0L,
    gpuTextureEvictedBytes: Long = 0L,
    skipFrameIdleCount: Long = 0L,
    skipFrameSpuriousCount: Long = 0L,
    skipFrameDisplayStuffedCount: Long = 0L,
    skipFrameReclaimMemoryCount: Long = 0L,
    pboStagingBytes: Long = 0L,
    pboUploadCount: Long = 0L,
    pboCpuFallbackCount: Long = 0L,
): WorldStats {
    val snap = frameTelemetry.snapshot(nowNanos)
    val sim = session.simTelemetry.value
    val circuit = session.currentCircuit
    val liveRtt = sim.pingRttMs ?: circuit?.lastPingRttMs?.takeIf { it >= 0L }
    val liveLoss = if (sim.hasLiveSample) sim.packetLossRatio else circuit?.telemetrySnapshot()?.windowPacketLossRatio
    val j2k = app.linkpoint.core.image.J2kDecoder.telemetrySnapshot()
    val thermalGov = framePacing.buildThermalGovernorTelemetry(powerState)
    val fallbackMem = if (snap.trackedGpuMemoryMb > 0) null else gpuMemoryBreakdown
    val trackedGpuMb = when {
        snap.trackedGpuMemoryMb > 0 -> snap.trackedGpuMemoryMb
        fallbackMem != null -> FramePacingTelemetry.bytesToMb(fallbackMem.totalBytes)
        else -> FramePacingTelemetry.bytesToMb(texBytesUsed)
    }
    val textureMb = if (fallbackMem == null) snap.textureMemoryMb else FramePacingTelemetry.bytesToMb(fallbackMem.textureBytes)
    val geometryMb = if (fallbackMem == null) snap.geometryMemoryMb else FramePacingTelemetry.bytesToMb(fallbackMem.geometryBytes)
    val shadowMb = if (fallbackMem == null) snap.shadowBufferMemoryMb else FramePacingTelemetry.bytesToMb(fallbackMem.passBufferBytes)
    return currentStats.copy(
        fps = frameCount,
        vramUsedMb = trackedGpuMb,
        frameTimeMs = avgFrameMs,
        engineLabel = engineLabel,
        predictivePreloadedMips = previewMipCount,
        predictiveUpgradedMips = upgradedOnGpuCount,
        batterySaverActive = effectiveBatterySaver,
        maxRenderScalePercent = maxRenderScalePercent,
        vsyncStatus = vsyncStatus,
        targetFps = targetFps,
        p50FrameMs = snap.p50FrameMs,
        p95FrameMs = snap.p95FrameMs,
        p99FrameMs = snap.p99FrameMs,
        cpuFrameMs = snap.cpuFrameMs,
        gpuFrameMs = snap.gpuFrameMs,
        jankFrames = snap.jankFrames,
        frameSampleCount = snap.sampleCount,
        jankPercent = snap.jankPercent,
        uiToSwapMs = snap.uiToSwapMs,
        frameMetricsActive = snap.frameMetricsActive,
        syncPhaseMs = snap.syncPhaseMs,
        avatarSkinPhaseMs = snap.avatarSkinPhaseMs,
        uiPhaseMs = snap.uiPhaseMs,
        swapPhaseMs = snap.swapPhaseMs,
        drawCalls = snap.drawCalls,
        triangleCount = snap.triangleCount,
        mainPassDrawCalls = snap.mainPassDrawCalls,
        mainPassTriangleCount = snap.mainPassTriangleCount,
        offscreenDrawCalls = snap.offscreenDrawCalls,
        offscreenTriangleCount = snap.offscreenTriangleCount,
        drawTelemetryScope = snap.drawTelemetryScope,
        textureMemoryMb = textureMb,
        geometryMemoryMb = geometryMb,
        shadowBufferMemoryMb = shadowMb,
        trackedGpuMemoryMb = trackedGpuMb,
        nativePssMb = snap.nativePssMb,
        graphicsPssMb = snap.graphicsPssMb,
        totalPssMb = snap.totalPssMb,
        gpuDurationMeanMs = snap.gpuDurationMeanMs,
        gpuDurationP50Ms = snap.gpuDurationP50Ms,
        gpuDurationP95Ms = snap.gpuDurationP95Ms,
        gpuDurationSampleCount = snap.gpuDurationSampleCount,
        gpuDurationSource = snap.gpuDurationSource,
        uiFrameTelemetry = frameTelemetry.toUiDiagnosticsTelemetry(snapshot = snap),
        simFps = sim.simFps,
        timeDilation = sim.timeDilation,
        pingRttMs = liveRtt,
        packetLossRatio = liveLoss,
        eventQueueLatencyMs = session.eventQueueLatencyMs,
        j2kMeanDecodeMs = j2k.meanDecodeMs,
        j2kDecodeMegapixelsPerSec = j2k.decodeMegapixelsPerSec,
        j2kDecodeMegabytesPerSec = j2k.decodeMegabytesPerSec,
        textureCacheHitRate = textureFetcher.cacheHitRate,
        gpuTextureEvictions = gpuTextureEvictions,
        gpuTextureEvictedBytes = gpuTextureEvictedBytes,
        thermalGovernor = thermalGov,
        budgetTier = thermalGov.budgetTier,
        thermalPressure = thermalGov.thermalPressure,
        thermalHeadroom = thermalGov.thermalHeadroom,
        thermalHeadroomTier = thermalGov.thermalHeadroomTier,
        androidGameMode = thermalGov.androidGameMode,
        gpuOverloaded = thermalGov.gpuOverloaded,
        preferPowerEfficiency = thermalGov.preferPowerEfficiency,
        emaFrameTimeMs = thermalGov.emaFrameTimeMs,
        skipFrameIdleCount = skipFrameIdleCount,
        skipFrameSpuriousCount = skipFrameSpuriousCount,
        skipFrameDisplayStuffedCount = skipFrameDisplayStuffedCount,
        skipFrameReclaimMemoryCount = skipFrameReclaimMemoryCount,
        pboStagingBytes = pboStagingBytes.coerceAtLeast(0L),
        pboUploadCount = pboUploadCount.coerceAtLeast(0L),
        pboCpuFallbackCount = pboCpuFallbackCount.coerceAtLeast(0L),
    )
}
