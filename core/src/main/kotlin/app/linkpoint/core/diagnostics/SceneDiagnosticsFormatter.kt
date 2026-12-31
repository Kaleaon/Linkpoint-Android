package app.linkpoint.core.diagnostics

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Instant
import java.util.Locale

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

    internal fun f2(v: Float): String = String.format(Locale.US, "%.2f", v)
    private fun f3(v: Float): String = String.format(Locale.US, "%.3f", v)
    internal fun cleanFloat(v: Float): Float = if (v.isFinite()) v else 0f
    internal fun cleanNullableFloat(v: Float?): Float? = v?.takeIf { it.isFinite() }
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
                    pboStagingBytes = pt.pboStagingBytes.coerceAtLeast(0L),
                    pboUploadCount = pt.pboUploadCount.coerceAtLeast(0L),
                    pboCpuFallbackCount = pt.pboCpuFallbackCount.coerceAtLeast(0L),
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
                        drawCalls = ft.drawCalls.coerceAtLeast(0),
                        triangleCount = ft.triangleCount.coerceAtLeast(0),
                        kTris = cleanFloat(ft.kTris),
                        mainPassDrawCalls = ft.mainPassDrawCalls.coerceAtLeast(0),
                        mainPassTriangleCount = ft.mainPassTriangleCount.coerceAtLeast(0),
                        offscreenDrawCalls = ft.offscreenDrawCalls.coerceAtLeast(0),
                        offscreenTriangleCount = ft.offscreenTriangleCount.coerceAtLeast(0),
                        scope = cleanNullableStr(ft.drawTelemetryScope),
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
                    httpErrors429 = f.httpErrors429,
                    httpErrors5xx = f.httpErrors5xx,
                    httpErrors4xx = f.httpErrors4xx,
                    httpTimeouts = f.httpTimeouts,
                    httpRetries = f.httpRetries,
                    windowHttpErrorRate = cleanFloat(f.windowHttpErrorRate).coerceIn(0f, 1f),
                    activeHttpRequests = f.activeHttpRequests,
                    pending = f.pending,
                    decodeCount = f.decodeCount,
                    decodeAvgMs = cleanFloat(f.decodeAvgMs),
                    decodeP50Ms = cleanFloat(f.decodeP50Ms),
                    decodeP95Ms = cleanFloat(f.decodeP95Ms),
                    decodeMaxMs = cleanFloat(f.decodeMaxMs),
                    decodeLastMs = cleanFloat(f.decodeLastMs),
                    httpFetchCount = f.httpFetchCount,
                    httpFetchAvgMs = cleanFloat(f.httpFetchAvgMs),
                    httpFetchP50Ms = cleanFloat(f.httpFetchP50Ms),
                    httpFetchP95Ms = cleanFloat(f.httpFetchP95Ms),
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
                    totalHttpErrors429 = at.totalHttpErrors429,
                    totalHttpErrors5xx = at.totalHttpErrors5xx,
                    totalHttpErrors4xx = at.totalHttpErrors4xx,
                    totalHttpTimeouts = at.totalHttpTimeouts,
                    totalHttpRetries = at.totalHttpRetries,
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
            simTelemetry = snapshot.simTelemetry?.toJsonSimTelemetry(),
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
                appendLine(
                    "- **GLES PBO Staging:** stagingBytes=`${pt.pboStagingBytes.coerceAtLeast(0L)}`, " +
                        "uploads=`${pt.pboUploadCount.coerceAtLeast(0L)}`, cpuFallbacks=`${pt.pboCpuFallbackCount.coerceAtLeast(0L)}`",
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
                    val drawScope = ft.drawTelemetryScope?.takeIf { it.isNotBlank() } ?: "—"
                    val mainKTris = f2(cleanFloat(ft.mainPassTriangleCount.coerceAtLeast(0) / 1000f))
                    val offscreenKTris = f2(cleanFloat(ft.offscreenTriangleCount.coerceAtLeast(0) / 1000f))
                    appendLine(
                        "- **Draw Load:** drawCalls=`${ft.drawCalls}`, triangles=`${ft.triangleCount}` (`${f2(ft.kTris)} KTris`) · " +
                            "main=`${ft.mainPassDrawCalls}` calls / `${ft.mainPassTriangleCount}` tris (`$mainKTris KTris`), " +
                            "offscreen=`${ft.offscreenDrawCalls}` calls / `${ft.offscreenTriangleCount}` tris (`$offscreenKTris KTris`), " +
                            "scope=`$drawScope`",
                    )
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
                            "httpErrors=`${at.totalHttpErrors}` (429=${at.totalHttpErrors429}, 5xx=${at.totalHttpErrors5xx}, 4xx=${at.totalHttpErrors4xx}, timeouts=${at.totalHttpTimeouts}, retries=${at.totalHttpRetries}, windowErrRate=`${f2(at.windowHttpErrorRate * 100f)}%`), activeHttp=`${at.totalActiveHttp}`",
                    )
                    appendLine(
                        "- **Decode Latency:** tex=`avg ${f2(at.textures.decodeAvgMs)} ms / max ${f2(at.textures.decodeMaxMs)} ms` (n=${at.textures.decodeCount}) [p50 ${f2(at.textures.decodeP50Ms)} ms / p95 ${f2(at.textures.decodeP95Ms)} ms], " +
                            "mesh=`avg ${f2(at.meshes.decodeAvgMs)} ms / max ${f2(at.meshes.decodeMaxMs)} ms` (n=${at.meshes.decodeCount}) [p50 ${f2(at.meshes.decodeP50Ms)} ms / p95 ${f2(at.meshes.decodeP95Ms)} ms], " +
                            "mat=`avg ${f2(at.materials.decodeAvgMs)} ms / max ${f2(at.materials.decodeMaxMs)} ms` (n=${at.materials.decodeCount}) [p50 ${f2(at.materials.decodeP50Ms)} ms / p95 ${f2(at.materials.decodeP95Ms)} ms], " +
                            "sculpt=`avg ${f2(at.sculpts.decodeAvgMs)} ms / max ${f2(at.sculpts.decodeMaxMs)} ms` (n=${at.sculpts.decodeCount}) [p50 ${f2(at.sculpts.decodeP50Ms)} ms / p95 ${f2(at.sculpts.decodeP95Ms)} ms]",
                    )
                    appendLine(
                        "- **HTTP Fetch Latency:** tex=`avg ${f2(at.textures.httpFetchAvgMs)} ms / max ${f2(at.textures.httpFetchMaxMs)} ms / last ${f2(at.textures.httpFetchLastMs)} ms` (n=${at.textures.httpFetchCount}) [p50 ${f2(at.textures.httpFetchP50Ms)} ms / p95 ${f2(at.textures.httpFetchP95Ms)} ms], " +
                            "mesh=`avg ${f2(at.meshes.httpFetchAvgMs)} ms / max ${f2(at.meshes.httpFetchMaxMs)} ms / last ${f2(at.meshes.httpFetchLastMs)} ms` (n=${at.meshes.httpFetchCount}) [p50 ${f2(at.meshes.httpFetchP50Ms)} ms / p95 ${f2(at.meshes.httpFetchP95Ms)} ms], " +
                            "mat=`avg ${f2(at.materials.httpFetchAvgMs)} ms / max ${f2(at.materials.httpFetchMaxMs)} ms / last ${f2(at.materials.httpFetchLastMs)} ms` (n=${at.materials.httpFetchCount}) [p50 ${f2(at.materials.httpFetchP50Ms)} ms / p95 ${f2(at.materials.httpFetchP95Ms)} ms], " +
                            "sculpt=`avg ${f2(at.sculpts.httpFetchAvgMs)} ms / max ${f2(at.sculpts.httpFetchMaxMs)} ms / last ${f2(at.sculpts.httpFetchLastMs)} ms` (n=${at.sculpts.httpFetchCount}) [p50 ${f2(at.sculpts.httpFetchP50Ms)} ms / p95 ${f2(at.sculpts.httpFetchP95Ms)} ms]",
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
                snapshot.simTelemetry?.let(::appendSimTelemetryMarkdown)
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
}
