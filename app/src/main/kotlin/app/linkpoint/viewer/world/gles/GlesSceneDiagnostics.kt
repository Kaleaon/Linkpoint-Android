package app.linkpoint.viewer.world.gles

import androidx.tracing.Trace
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.diagnostics.MaterialCompileRecord
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.diagnostics.SceneDiagnosticsSnapshot
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.scene.*
import app.linkpoint.viewer.MemoryTrimTier
import app.linkpoint.viewer.world.DevicePowerState
import app.linkpoint.viewer.world.VirtualWorldNode
import app.linkpoint.viewer.world.WorldStats
import app.linkpoint.viewer.world.shared.DiagnosticDrawnRecord
import app.linkpoint.viewer.world.shared.DiagnosticFaceSnapshot
import app.linkpoint.viewer.world.shared.DiagnosticTextureInfo
import app.linkpoint.viewer.world.shared.FramePacingTelemetry
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.world.shared.SharedPendingRayTarget
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SharedSceneDiagnostics
import java.util.UUID

/** Rendered object record maintained by [GlesWorldRenderer] for draw-list emission and diagnostics. */
internal class GlesDrawnObject(
    val localId: Long,
    val signature: Int,
    val faces: List<GlesMeshBuffer>,
    val apps: List<FaceAppearance?>,
    val ownsFaces: Boolean = false,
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
    var appliedPoseRevision: Long = -1L
    var appliedAttachmentTransformSignature: Long = SharedAvatarPoseCoordinator.INVALID_ATTACHMENT_TRANSFORM_SIGNATURE
    var appliedJellyDoll: Boolean = false
    var boneScratch: FloatArray? = null
    var faceBoneScratch: Array<FloatArray?>? = null
    val appliedShaderPath = Array(faces.size) { "gles_lit" }
    val appliedHidden = BooleanArray(faces.size)
    val appliedIsBom = BooleanArray(faces.size)
    val appliedFaceAlpha = FloatArray(faces.size) { 1f }
    val appliedTextureIds = arrayOfNulls<UUID>(faces.size)
    val appliedNormalIds = arrayOfNulls<UUID>(faces.size)
    val appliedMrIds = arrayOfNulls<UUID>(faces.size)
    val appliedEmissiveIds = arrayOfNulls<UUID>(faces.size)
    val appliedPbrAlphaMode = arrayOfNulls<String>(faces.size)
    var hasTransparentFace: Boolean = false

    fun destroy() {
        if (ownsFaces) {
            for (f in faces) f.destroy()
        }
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
        textures: GlesTextureCache,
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
            textures.peekResident(id)?.let { DiagnosticTextureInfo(it.isPreviewMip, it.isFullyTransparent) }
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
        textures: GlesTextureCache,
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
            textures.peekResident(id)?.let { DiagnosticTextureInfo(it.isPreviewMip, it.isFullyTransparent) }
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
        gpuTextureEvictions = textures.gpuTextureEvictions,
        gpuTextureEvictedBytes = textures.gpuTextureEvictedBytes,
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
    trimTextures: (MemoryTrimTier, Boolean) -> Unit,
    trimAndSweepGeometry: (Boolean) -> Unit,
    releaseParticleBuffers: () -> Unit,
    releaseWeatherBuffers: () -> Unit,
    releaseTerrainStagingBuffers: () -> Unit,
    releaseGeometryScratchBuffers: () -> Unit,
    clearSculptFaceCache: () -> Unit,
    releasePostTargets: () -> Unit,
    releaseShadowTargets: () -> Unit,
    refreshGpuMemoryStats: () -> Unit = {},
) {
    val aggressive = tier.isAggressive
    trimTextures(tier, protectActiveFrame)
    trimAndSweepGeometry(aggressive)
    releaseParticleBuffers()
    releaseWeatherBuffers()
    releaseTerrainStagingBuffers()
    releaseGeometryScratchBuffers()
    if (aggressive) {
        clearSculptFaceCache()
        releasePostTargets()
        releaseShadowTargets()
    }
    refreshGpuMemoryStats()
}

/**
 * Wraps [block] in an Android Perfetto `Trace.beginSection` / `Trace.endSection` pair guaranteed
 * to close in `finally`, keeping OpenGL ES render-phase trace sections in parity with Filament.
 */
internal inline fun <T> glesTraceSection(name: String, block: () -> T): T {
    Trace.beginSection(name)
    return try {
        block()
    } finally {
        Trace.endSection()
    }
}

/**
 * Pure-Kotlin 1 Hz [WorldStats] builder for [GlesWorldRenderer.publishFrameTelemetryStats].
 *
 * Populates 3D frame pacing, `gpuDurationSampleCount`, separated `uiFrameTelemetry`, network/J2K
 * metrics, `thermalGovernor`, and all 8 individual thermal governor fields on [WorldStats] so
 * `WorldPerformanceOverlay` and MCP render-stats exports stay in parity with Filament.
 */
internal fun buildGles1HzWorldStats(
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
    gpuTextureEvictions: Long = 0L,
    gpuTextureEvictedBytes: Long = 0L,
): WorldStats {
    val snap = frameTelemetry.snapshot(nowNanos)
    val sim = session.simTelemetry.value
    val circuit = session.currentCircuit
    val liveRtt = sim.pingRttMs ?: circuit?.lastPingRttMs?.takeIf { it >= 0L }
    val liveLoss = if (sim.hasLiveSample) sim.packetLossRatio else circuit?.telemetrySnapshot()?.windowPacketLossRatio
    val j2k = app.linkpoint.core.image.J2kDecoder.telemetrySnapshot()
    val thermalGov = framePacing.buildThermalGovernorTelemetry(powerState)
    val trackedGpuMb = if (snap.trackedGpuMemoryMb > 0) {
        snap.trackedGpuMemoryMb
    } else {
        (texBytesUsed / (1024L * 1024L)).toInt()
    }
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
        textureMemoryMb = snap.textureMemoryMb,
        geometryMemoryMb = snap.geometryMemoryMb,
        shadowBufferMemoryMb = snap.shadowBufferMemoryMb,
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
    )
}
