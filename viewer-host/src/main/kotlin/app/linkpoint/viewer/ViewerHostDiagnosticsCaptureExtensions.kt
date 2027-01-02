package app.linkpoint.viewer

import android.util.Log
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.diagnostics.AssetPipelineTelemetry
import app.linkpoint.core.diagnostics.AvatarComplexitySummary
import app.linkpoint.core.diagnostics.DrawnFaceDiagnostics
import app.linkpoint.core.diagnostics.FramePerformanceTelemetry
import app.linkpoint.core.diagnostics.NetworkDiagnosticsTelemetry
import app.linkpoint.core.diagnostics.NetworkTelemetry
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.diagnostics.RenderPipelineTelemetry
import app.linkpoint.core.diagnostics.SceneDiagnosticsAnalyzer
import app.linkpoint.core.diagnostics.SceneDiagnosticsFormatter
import app.linkpoint.core.diagnostics.SceneDiagnosticsSnapshot
import app.linkpoint.core.diagnostics.SceneObjectCategory
import app.linkpoint.core.diagnostics.SceneObjectDiagnostics
import app.linkpoint.core.diagnostics.TextureDecodeTelemetry
import app.linkpoint.core.diagnostics.TextureStreamerTelemetry
import app.linkpoint.core.diagnostics.ThermalGovernorTelemetry
import app.linkpoint.core.diagnostics.UiFramePerformanceTelemetry
import app.linkpoint.core.env.DynamicCubemap
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldPicker
import app.linkpoint.core.terrain.TerrainComposition
import app.linkpoint.viewer.ViewerHost.CapturedWorldSceneBundle
import app.linkpoint.viewer.ViewerHost.MemoryTrimEvent
import app.linkpoint.viewer.data.LinkpointBackupAgent
import app.linkpoint.viewer.data.ResidentVaultCodec
import app.linkpoint.viewer.data.SafPendingActionStore
import app.linkpoint.viewer.diagnostics.AutoBugReporter
import app.linkpoint.viewer.ui.BulkUploadSpooler
import app.linkpoint.viewer.ui.OfflineColladaExportHelper
import app.linkpoint.viewer.ui.SoundStudioChunkStager
import app.linkpoint.viewer.world.CapturedSnapshot
import app.linkpoint.viewer.world.MobileMaterialCompiler
import app.linkpoint.viewer.world.RenderMemoryTrimmable
import app.linkpoint.viewer.world.ViewportVideoRecorder
import app.linkpoint.viewer.world.WorldRenderEngine
import app.linkpoint.viewer.world.WorldStats
import app.linkpoint.viewer.world.resolveOverlayEngineTrimTier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max

internal suspend fun ViewerHost.captureFullSceneForBugReportImpl(
    includeScene: Boolean = true,
    includeSnapshot: Boolean = true,
    resolveMissingNames: Boolean = true,
    snapshotOverride: CapturedSnapshot? = null,
): CapturedWorldSceneBundle {
    val needLiveSnapshot = includeSnapshot && snapshotOverride == null
    val liveBundle = try {
        activeWorldCaptureHook?.invoke(includeScene, needLiveSnapshot, resolveMissingNames)
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        val _ = runCatching {
            Log.w(
                "ViewerHost",
                "Failed to capture live world scene for bug report (includeScene=$includeScene, includeSnapshot=$needLiveSnapshot); falling back: ${t.message ?: t::class.java.simpleName}",
                t,
            )
        }
        null
    }
    if (liveBundle?.snapshot != null) {
        lastCapturedSnapshot.value = liveBundle.snapshot
    }
    if (liveBundle != null) {
        return liveBundle.copy(
            snapshot = when {
                !includeSnapshot -> null
                snapshotOverride != null -> snapshotOverride
                else -> liveBundle.snapshot ?: lastCapturedSnapshot.value
            },
        )
    }

    val fallbackSnap = if (includeSnapshot) snapshotOverride ?: lastCapturedSnapshot.value else null
    if (!includeScene) {
        return CapturedWorldSceneBundle(snapshot = fallbackSnap)
    }

    val allObjects = session.scene.snapshot()
    if (allObjects.isEmpty()) {
        return CapturedWorldSceneBundle(snapshot = fallbackSnap)
    }

    val rlvaActive = rlvaEnabled.value
    val privacy = RlvaPrivacyRedactor.resolve(rlvaActive, session.rlva)
    val hoverTextPredicate: ((UUID?, Boolean) -> Boolean)? = if (rlvaActive) {
        { objectId, isHud -> session.rlva.canShowHoverTextForObject(objectId, isHud) }
    } else {
        null
    }
    val selfUuid = session.selfId

    if (resolveMissingNames) {
        val skipOtherAvatarNames = privacy.hideNames || privacy.hideNearby
        val missing = allObjects.asSequence()
            .filter { obj ->
                if (skipOtherAvatarNames && obj.isAvatar && obj.fullId != selfUuid) {
                    return@filter false
                }
                val name = session.objectPropertiesFor(obj.localId, obj.fullId)?.name
                    ?: obj.fullId?.let { session.knownName(it) }
                name.isNullOrBlank() && !(obj.isAvatar && obj.fullId == null)
            }
            .map { it.localId to it.fullId }
            .distinctBy { it.first }
            .take(300)
            .toList()
        if (missing.isNotEmpty()) {
            val _ = runCatching { resolveNamesForObjects(missing, maxRequests = 300, timeoutMs = 1200L) }
        }
    }

    val byId = allObjects.associateBy { it.localId }
    val selfAv = selfUuid?.let { id -> allObjects.firstOrNull { it.isAvatar && it.fullId == id } }
    val selfAvPos = selfAv?.position ?: Vec3(128f, 128f, 25f)
    val eye = selfAvPos + Vec3(0f, -3f, 1.5f)
    val forward = Vec3(0f, 1f, 0f)
    var avatarsCount = 0
    var attachmentsCount = 0
    val diagObjects = allObjects.map { o ->
        val attachRoot = if (!o.isAvatar) session.scene.attachmentRoot(o) else null
        val ownerAv = attachRoot?.let { byId[it.parentId]?.takeIf { p -> p.isAvatar } }
        val isHud = attachRoot != null && AttachmentPoint.isHud(attachRoot.attachmentPoint)
        if (o.isAvatar) avatarsCount++
        if (attachRoot != null && !isHud) attachmentsCount++
        val wt = session.scene.worldTransform(o) ?: (o.position to o.rotation)
        val center = wt.first
        val rot = wt.second
        val scale = if (o.isAvatar) Vec3(1f, 1f, 1f) else o.scale
        val halfExtents = Vec3(
            max(0.05f, abs(scale.x) * 0.5f),
            max(0.05f, abs(scale.y) * 0.5f),
            max(0.05f, abs(scale.z) * 0.5f),
        )
        val radius = halfExtents.length().coerceAtLeast(0.05f)
        val coverage = SceneDiagnosticsAnalyzer.estimateScreenCoverage(
            eye = eye,
            forward = forward,
            fovYDegrees = 60f,
            center = center,
            radius = radius,
            halfExtents = halfExtents,
            worldRot = rot,
        )
        val isSelfAv = o.isAvatar && o.localId == selfAv?.localId
        val isSelfAtt = attachRoot != null && ownerAv?.localId == selfAv?.localId
        val category = when {
            o.isAvatar -> if (isSelfAv) SceneObjectCategory.SELF_AVATAR else SceneObjectCategory.OTHER_AVATAR
            attachRoot != null -> if (isSelfAtt || isHud) SceneObjectCategory.SELF_ATTACHMENT else SceneObjectCategory.OTHER_ATTACHMENT
            o.particles != null && o.sculpt == null -> SceneObjectCategory.PARTICLE_EMITTER
            o.sculpt?.kind == SculptKind.SCULPT -> SceneObjectCategory.WORLD_SCULPT
            o.sculpt?.kind == SculptKind.MESH -> SceneObjectCategory.WORLD_MESH
            else -> SceneObjectCategory.WORLD_PRIM
        }
        val attachmentPointName = attachRoot?.let { AttachmentPoint.of(it.attachmentPoint)?.name }
        val geomKind = when {
            o.isAvatar -> "AvatarBody"
            o.sculpt?.kind == SculptKind.MESH -> "LLMesh"
            o.sculpt != null -> "Sculpt"
            else -> "Prim"
        }
        val rawSimName = session.objectPropertiesFor(o.localId, o.fullId)?.name?.takeIf { it.isNotBlank() }
            ?: o.fullId?.let { session.knownName(it) }?.takeIf { it.isNotBlank() }
        val ownerName = ownerAv?.fullId?.let { session.knownName(it) }?.takeIf { it.isNotBlank() }
            ?: o.ownerId?.let { session.knownName(it) }?.takeIf { it.isNotBlank() }
        val displayName = SceneDiagnosticsAnalyzer.buildAutoDisplayName(
            localId = o.localId,
            rawSimName = rawSimName,
            hoverText = o.text,
            category = category,
            attachmentPointName = attachmentPointName,
            ownerName = ownerName,
            geometryKind = geomKind,
            params = o.params,
        )
        val facesDiag = o.textures?.let { te ->
            (listOf(0) + te.explicitFaces.sorted()).distinct().map { fi ->
                val app = te.face(fi)
                val rgba = app.color
                DrawnFaceDiagnostics(
                    faceIndex = fi,
                    shaderPath = "scene_cache",
                    hidden = false,
                    colorR = rgba.getOrElse(0) { 1f },
                    colorG = rgba.getOrElse(1) { 1f },
                    colorB = rgba.getOrElse(2) { 1f },
                    alpha = rgba.getOrElse(3) { 1f },
                    fullbright = app.fullbright,
                    glow = app.glow,
                    repeatU = app.repeatU,
                    repeatV = app.repeatV,
                    textureId = if (app.hasTexture) app.textureId.toString() else null,
                    textureState = if (app.hasTexture) "cached" else "none",
                    isBom = false,
                    pbrAlphaMode = null,
                    isInvisibleTexUuid = false,
                )
            }
        }.orEmpty()
        val renderState = if (isHud) "HUD_ATTACHMENT" else "SCENE_CACHE"
        val (labels, suspectScore) = SceneDiagnosticsAnalyzer.classifyLabels(
            category = category,
            renderState = renderState,
            scale = scale,
            boundingRadius = radius,
            coverage = coverage,
            rawSimName = rawSimName,
            skinningMode = if (o.isAvatar) "Avatar" else "Static",
            geometryKind = geomKind,
            meshAnomalySummary = null,
            faces = facesDiag,
            pcode = o.pcode,
        )
        SceneObjectDiagnostics(
            localId = o.localId,
            fullId = o.fullId?.toString(),
            displayName = displayName,
            rawSimName = rawSimName,
            hoverText = o.text,
            category = category,
            renderState = renderState,
            ownerAvatarId = ownerAv?.localId,
            ownerName = ownerName,
            attachmentPointName = attachmentPointName,
            worldPos = center,
            worldRot = rot,
            scale = scale,
            boundingRadius = radius,
            distanceMeters = coverage.distanceMeters,
            screenFillPercent = coverage.screenFillPercent,
            inFrustum = true,
            cameraInsideBounds = coverage.cameraInsideBounds,
            geometryKind = geomKind,
            assetId = o.sculpt?.assetId?.toString(),
            lod = null,
            skinningMode = if (o.isAvatar) "Avatar" else "Static",
            meshAnomalySummary = null,
            labels = labels,
            suspectScore = suspectScore,
            faces = facesDiag,
        )
    }.sortedWith(
        compareByDescending<SceneObjectDiagnostics> { it.suspectScore }
            .thenBy { it.distanceMeters },
    )

    val region = session.region.value
    val telemetry = captureHostTelemetryBundle()
    val snapshotObj = SceneDiagnosticsSnapshot(
        timestampMs = System.currentTimeMillis(),
        regionName = region?.name ?: "Unknown Region",
        cameraEye = eye,
        cameraLookAt = selfAvPos,
        cameraMode = "Scene Cache",
        fovDegrees = 60f,
        drawDistanceMeters = drawDistanceMeters.value,
        waterHeight = region?.waterHeight ?: 20f,
        filter = RenderDebugFilter(mouselookSelfVisibility = mouselookSelfVisibility.value),
        drawnCount = 0,
        inSightTotalCount = diagObjects.size,
        regionObjectCount = allObjects.size,
        avatarsCount = avatarsCount,
        attachmentsCount = attachmentsCount,
        particlesCount = diagObjects.count { it.category == SceneObjectCategory.PARTICLE_EMITTER },
        lightsCount = 0,
        skyEnabled = true,
        cloudsActive = true,
        starsActive = true,
        terrainActive = true,
        waterActive = true,
        materialStatuses = runCatching { MobileMaterialCompiler.records.value }.getOrDefault(emptyList()),
        objects = diagObjects,
        pipelineTelemetry = telemetry.pipelineTelemetry,
        frameTelemetry = telemetry.frameTelemetry,
        uiFrameTelemetry = telemetry.uiFrameTelemetry,
        assetTelemetry = telemetry.assetTelemetry,
        networkTelemetry = telemetry.networkTelemetry,
        networkDiagnosticsTelemetry = telemetry.networkDiagnosticsTelemetry,
        textureDecodeTelemetry = telemetry.textureDecodeTelemetry,
        streamerStats = telemetry.streamerStats,
        simTelemetry = telemetry.simTelemetry,
        thermalGovernor = telemetry.thermalGovernor,
        avatarComplexity = telemetry.avatarComplexity,
        gpuTextureEvictions = telemetry.gpuTextureEvictions,
        gpuTextureEvictedBytes = telemetry.gpuTextureEvictedBytes,
    )
    val redactedSnapshot = RlvaPrivacyRedactor.redactDiagnosticsSnapshot(
        snapshot = snapshotObj,
        policy = privacy,
        canShowHoverTextForObject = hoverTextPredicate,
    )
    return CapturedWorldSceneBundle(
        sceneReportMarkdown = SceneDiagnosticsFormatter.toFullSceneMarkdown(redactedSnapshot),
        sceneReportJson = SceneDiagnosticsFormatter.toJson(redactedSnapshot),
        sceneObjectCount = redactedSnapshot.regionObjectCount,
        sceneDrawnCount = redactedSnapshot.drawnCount,
        snapshot = fallbackSnap,
    )
}

internal data class HostTelemetryBundle(
    val pipelineTelemetry: RenderPipelineTelemetry,
    val frameTelemetry: FramePerformanceTelemetry,
    val uiFrameTelemetry: UiFramePerformanceTelemetry?,
    val assetTelemetry: AssetPipelineTelemetry,
    val networkTelemetry: NetworkTelemetry?,
    val networkDiagnosticsTelemetry: NetworkDiagnosticsTelemetry,
    val textureDecodeTelemetry: TextureDecodeTelemetry,
    val streamerStats: TextureStreamerTelemetry,
    val simTelemetry: SimTelemetry?,
    val thermalGovernor: ThermalGovernorTelemetry,
    val avatarComplexity: AvatarComplexitySummary?,
    val gpuTextureEvictions: Long,
    val gpuTextureEvictedBytes: Long,
)

internal fun ViewerHost.captureHostTelemetryBundle(
    stats: WorldStats = latestWorldStats.value,
): HostTelemetryBundle {
    val trackedGpuMb = if (stats.trackedGpuMemoryMb > 0) stats.trackedGpuMemoryMb else stats.vramUsedMb
    val frameTelemetry = FramePerformanceTelemetry(
        fps = stats.fps,
        targetFps = stats.targetFps,
        meanFrameMs = stats.frameTimeMs,
        cpuFrameMs = stats.cpuFrameMs,
        gpuFrameMs = stats.gpuFrameMs,
        p50FrameMs = stats.p50FrameMs,
        p95FrameMs = stats.p95FrameMs,
        p99FrameMs = stats.p99FrameMs,
        jankFrames = stats.jankFrames,
        sampleCount = stats.frameSampleCount,
        jankPercent = stats.jankPercent,
        uiToSwapMs = 0f,
        source = FramePerformanceTelemetry.SOURCE_RENDER_LOOP,
        syncPhaseMs = stats.syncPhaseMs,
        avatarSkinPhaseMs = stats.avatarSkinPhaseMs,
        uiPhaseMs = stats.uiPhaseMs,
        swapPhaseMs = stats.swapPhaseMs,
        drawCalls = stats.drawCalls,
        triangleCount = stats.triangleCount,
        mainPassDrawCalls = stats.mainPassDrawCalls,
        mainPassTriangleCount = stats.mainPassTriangleCount,
        offscreenDrawCalls = stats.offscreenDrawCalls,
        offscreenTriangleCount = stats.offscreenTriangleCount,
        drawTelemetryScope = stats.drawTelemetryScope,
        textureMemoryMb = stats.textureMemoryMb,
        geometryMemoryMb = stats.geometryMemoryMb,
        shadowBufferMemoryMb = stats.shadowBufferMemoryMb,
        trackedGpuMemoryMb = trackedGpuMb,
        nativePssMb = stats.nativePssMb,
        graphicsPssMb = stats.graphicsPssMb,
        totalPssMb = stats.totalPssMb,
        gpuDurationMeanMs = stats.gpuDurationMeanMs,
        gpuDurationP50Ms = stats.gpuDurationP50Ms,
        gpuDurationP95Ms = stats.gpuDurationP95Ms,
        gpuDurationSampleCount = stats.gpuDurationSampleCount,
        gpuDurationSource = stats.gpuDurationSource,
    )
    val thermalGovernor = stats.thermalGovernor ?: ThermalGovernorTelemetry(
        budgetTier = stats.budgetTier ?: if (stats.batterySaverActive) "CONSERVE" else "FULL",
        emaFrameTimeMs = if (stats.emaFrameTimeMs > 0f) stats.emaFrameTimeMs else stats.frameTimeMs,
        targetFrameTimeMs = if (stats.targetFps > 0) 1000f / stats.targetFps else 16.67f,
        thermalPressure = stats.thermalPressure ?: "NONE",
        thermalHeadroom = stats.thermalHeadroom,
        thermalHeadroomTier = stats.thermalHeadroomTier ?: "NORMAL",
        effectiveBatterySaver = stats.batterySaverActive,
        androidGameMode = stats.androidGameMode ?: "UNSUPPORTED",
        preferPowerEfficiency = stats.preferPowerEfficiency || stats.batterySaverActive,
        gpuOverloaded = stats.gpuOverloaded ?: false,
    )
    val pipelineTelemetry = RenderPipelineTelemetry(
        backendLabel = stats.engineLabel,
        maxRenderScalePercent = stats.maxRenderScalePercent,
        skipFrameIdleCount = stats.skipFrameIdleCount,
        skipFrameSpuriousCount = stats.skipFrameSpuriousCount,
        skipFrameDisplayStuffedCount = stats.skipFrameDisplayStuffedCount,
        skipFrameReclaimMemoryCount = stats.skipFrameReclaimMemoryCount,
        pboStagingBytes = stats.pboStagingBytes.coerceAtLeast(0L),
        pboUploadCount = stats.pboUploadCount.coerceAtLeast(0L),
        pboCpuFallbackCount = stats.pboCpuFallbackCount.coerceAtLeast(0L),
    )
    return HostTelemetryBundle(
        pipelineTelemetry = pipelineTelemetry,
        frameTelemetry = frameTelemetry,
        uiFrameTelemetry = stats.uiFrameTelemetry,
        assetTelemetry = assetPipelineTelemetrySnapshot(),
        networkTelemetry = networkTelemetrySnapshot(),
        networkDiagnosticsTelemetry = networkDiagnosticsTelemetrySnapshot(),
        textureDecodeTelemetry = textureDecodeTelemetrySnapshot(),
        streamerStats = textureStreamerTelemetrySnapshot(),
        simTelemetry = session.simTelemetry.value.takeIf { it.hasLiveSample },
        thermalGovernor = thermalGovernor,
        avatarComplexity = avatarComplexitySummarySnapshot(),
        gpuTextureEvictions = stats.gpuTextureEvictions,
        gpuTextureEvictedBytes = stats.gpuTextureEvictedBytes,
    )
}

internal fun ViewerHost.assetPipelineTelemetrySnapshotImpl(): AssetPipelineTelemetry = AssetPipelineTelemetry(
    textures = textures.telemetrySnapshot(),
    meshes = meshes.telemetrySnapshot(),
    materials = materials.telemetrySnapshot(),
    sculpts = sculpts.telemetrySnapshot(),
    texturePreloadPending = textures.preloadPending,
)

internal fun ViewerHost.avatarComplexitySummarySnapshotImpl(): AvatarComplexitySummary? = AvatarComplexitySummary.fromReports(
    nearbyReports = _nearbyAvatarComplexity.value,
    selfReport = _selfAvatarComplexity.value,
    maxComplexityLimit = maxAvatarComplexity.value,
)

internal fun ViewerHost.textureStreamerTelemetrySnapshotImpl(): TextureStreamerTelemetry = sharedRenderPool.stats().let { st ->
    TextureStreamerTelemetry(
        queuedCount = st.streamingQueued,
        activeCount = st.streamingActive,
        readyForGpuCount = st.readyForGpuCount,
        readyForGpuBytes = st.readyForGpuBytes,
        asyncStreamsCompleted = st.asyncStreamsCompleted,
        asyncPrefetchesCompleted = st.asyncPrefetchesCompleted,
        failedStreams = st.failedStreams,
        workerPoolCoreSize = st.workerPoolCoreSize,
        workerPoolMaxSize = st.workerPoolMaxSize,
    )
}

internal fun ViewerHost.registerActiveRenderEngineImpl(engine: WorldRenderEngine) {
    activeRenderEngineRegistry.register(
        engine = engine,
        trimPriorEnginesTier = resolveOverlayEngineTrimTier(
            deviceTier = deviceTierState.value,
            memoryBudgetProfile = memoryBudgetProfile,
        ),
    )
}

internal fun ViewerHost.registerActiveRenderEngineImpl(engine: RenderMemoryTrimmable) {
    activeRenderEngineRegistry.register(
        engine = engine,
        trimPriorEnginesTier = resolveOverlayEngineTrimTier(
            deviceTier = deviceTierState.value,
            memoryBudgetProfile = memoryBudgetProfile,
        ),
    )
}

internal fun ViewerHost.prepareForOverlayRenderEngineImpl(
    deviceTier: DeviceTier = deviceTierState.value,
    profile: MemoryBudgetProfile = memoryBudgetProfile,
    exclude: RenderMemoryTrimmable? = null,
): Boolean {
    val tier = resolveOverlayEngineTrimTier(
        deviceTier = deviceTier,
        memoryBudgetProfile = profile,
    )
    return activeRenderEngineRegistry.dispatchTrimMemoryExcept(tier = tier, exclude = exclude)
}

internal fun ViewerHost.trimMemoryImpl(tier: MemoryTrimTier) {
    val aggressive = tier.isAggressive
    if (aggressive && (!_worldTabActive.value || !appInForeground.value)) {
        _releaseParkedWorldSignal.value += 1L
    }
    evictAllHttpIdleConnections()
    prefs.evictBlobMemoryCache()
    streamingCache.trimMemory(tier)
    mapTileLoader.clearMemoryCache()
    textures.trimMemory()
    sculpts.trimMemory()
    animations.trimMemory()
    sharedRenderPool.trimMemory(aggressive)
    TerrainComposition.clearNoiseCache()
    WorldPicker.trimMemory(aggressive)
    DynamicCubemap.trimMemory(aggressive)
    soundController.trimMemory(aggressive)
    lastCapturedSnapshot.value = null
    backgroundCache.trimMemory(aggressive)
    activeRenderEngineRegistry.dispatchTrimMemory(tier)
    activeExoPlayerRegistry.dispatchTrimMemory(tier)
    _dressingRoomTrimEvent.value = MemoryTrimEvent(
        sequence = _dressingRoomTrimEvent.value.sequence + 1L,
        tier = tier,
    )
    _bulkUploadTrimEvent.value = MemoryTrimEvent(
        sequence = _bulkUploadTrimEvent.value.sequence + 1L,
        tier = tier,
    )
    _oxpBackupTrimEvent.value = MemoryTrimEvent(
        sequence = _oxpBackupTrimEvent.value.sequence + 1L,
        tier = tier,
    )
    _poserCaptureTrimEvent.value = MemoryTrimEvent(
        sequence = _poserCaptureTrimEvent.value.sequence + 1L,
        tier = tier,
    )
    _snapshotPreviewTrimEvent.value = MemoryTrimEvent(
        sequence = _snapshotPreviewTrimEvent.value.sequence + 1L,
        tier = tier,
    )
    _creativeToolTrimEvent.value = MemoryTrimEvent(
        sequence = _creativeToolTrimEvent.value.sequence + 1L,
        tier = tier,
    )
    _scriptEditorTrimEvent.value = MemoryTrimEvent(
        sequence = _scriptEditorTrimEvent.value.sequence + 1L,
        tier = tier,
    )
    _notecardEditorTrimEvent.value = MemoryTrimEvent(
        sequence = _notecardEditorTrimEvent.value.sequence + 1L,
        tier = tier,
    )
    notecardEditorSessions.trim(aggressive = aggressive)
    emitSharedMediaTrim(tier)
    _mapTileCacheTrimSignal.value += 1L
    _meshScanTrimSignal.value += 1L
    _hudLoupeTrimSignal.value += 1L
    _cameraPassthroughTrimSignal.value += 1L
    session.trimNavigationCaches(tier)
    val _ = session.trimInventoryMemory(aggressive = aggressive)
    val evictedLocalTextures = session.trimLocalTextures(aggressive = aggressive)
    if (evictedLocalTextures.isNotEmpty()) evictLocalTextureIds(evictedLocalTextures)
    session.trimLegacyBakeCache()
    localMeshController.trimLocalMeshes(aggressive)
    chatTranslationController.trimMemory(tier)
    chatIntelligenceController.trimMemory(tier)
    voiceLiveCaptions.trimMemory(tier)
    voiceEngine.trimMemory(tier)
    bugReporter.trimMemory(tier)
    if (updatesDelegate.isInitialized()) {
        updatesDelegate.value.trimMemory(tier)
    }
    companionSessionManager.trimMemory(tier)
    lindenLedger.trimMemory(tier)
    merchantReplyTemplates.trimMemory(tier)
    imInboxTriage.trimMemory(tier)
    performanceDeckController.trimMemory(tier)
    hopItineraryController.trimMemory(tier)
    regionTrackerController.trimMemory(tier)
    shoppingWishlistControllerIfCreated()?.trimMemory(tier)
    inventoryOrganizationController.trimMemory(tier)
    landWatchdog.trimMemory(tier)
    trimRecentPeopleMemory(tier)
    appearanceBomPreview.trimMemory(tier)
    uiSounds.trimMemory(aggressive = aggressive)
    spokenReadout.trimMemory(tier)
    documentAudioReader.trimMemory(tier)
    meshes.clearPhysicsGeometryCache()
    val _ = scope.launch(Dispatchers.IO) {
        val activeUpload = pendingInboundUpload.value
        val activeStagedPath = (activeUpload as? PendingInboundUpload.StagedImage)?.filePath
        val activeBatchDir = (activeUpload as? PendingInboundUpload.StagedImageBatch)?.batchDirPath
            ?: activeBulkUploadBatchDirPath
        val _ = InboundShareStager.cleanupStaleFiles(
            cacheDir = app.cacheDir,
            keepFilePath = activeStagedPath,
            keepDirPath = activeBatchDir,
        )
        val _ = BulkUploadSpooler.cleanupStaleDirs(
            cacheDir = app.cacheDir,
            keepDirPath = activeBulkUploadSpoolDirPath,
        )
        val _ = SoundStudioChunkStager.cleanupStaleFiles(cacheDir = app.cacheDir)
        val _ = ViewportVideoRecorder.cleanupOrphanClips(cacheDir = app.cacheDir)
        val _ = OfflineColladaExportHelper.cleanupStaleFiles(
            cacheDir = app.cacheDir,
            keepFilePath = activeColladaStagedExportPath,
        )
        val _ = SafPendingActionStore.cleanupStaleFiles(cacheDir = app.cacheDir)
        val _ = ResidentVaultCodec.cleanupStaleFiles(stagingParentDir = app.cacheDir)
        val _ = LinkpointBackupAgent.cleanupStaleFiles(filesDir = app.filesDir)
        val _ = AutoBugReporter.sweepExpiredSharedExports(File(app.cacheDir, "shared"))
        val _ = offlineOutboxStore.sweepOrphanedStagedBuilds()
    }
    if (tier != MemoryTrimTier.MODERATE) {
        meshes.trimMemory(tier)
        materials.trimMemory(tier)
        legacyMaterials.trimMemory(tier)
        sounds.trimMemory(tier)
        session.settingsAssets.trimMemory(tier)
        session.scene.trimRecentAvatarAnimations()
    }
    if (aggressive) {
        terrainTilePipeline.clear()
        clearGridHealthProbeCache()
        cancelAppSearchFriendsSync(resetCache = false)
        scope.launch(Dispatchers.IO) {
            appSearchIndexManager.close()
        }
    }
}
