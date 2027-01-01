package app.linkpoint.core.diagnostics

import kotlinx.serialization.Serializable

@Serializable
internal data class JsonVec3(
    val x: Float,
    val y: Float,
    val z: Float,
)

@Serializable
internal data class JsonCameraState(
    val mode: String,
    val fovDegrees: Float,
    val drawDistanceMeters: Float,
    val eye: JsonVec3,
    val lookAt: JsonVec3,
)

@Serializable
internal data class JsonSceneCounts(
    val drawn: Int,
    val inSightTotal: Int,
    val regionObjects: Int,
    val avatars: Int,
    val attachments: Int,
    val particles: Int,
    val lights: Int,
)

@Serializable
internal data class JsonEnvironmentLayers(
    val skyEnabled: Boolean,
    val cloudsActive: Boolean,
    val starsActive: Boolean,
    val terrainActive: Boolean,
    val waterActive: Boolean,
)

@Serializable
internal data class JsonRenderPipelineTelemetry(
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
    val pboStagingBytes: Long = 0L,
    val pboUploadCount: Long = 0L,
    val pboCpuFallbackCount: Long = 0L,
)

@Serializable
internal data class JsonFramePercentiles(
    val p50Ms: Float,
    val p95Ms: Float,
    val p99Ms: Float,
)

@Serializable
internal data class JsonFramePhases(
    val syncMs: Float,
    val avatarSkinMs: Float,
    val uiMs: Float,
    val swapMs: Float,
)

@Serializable
internal data class JsonDrawLoad(
    val drawCalls: Int,
    val triangleCount: Int,
    val kTris: Float,
    val mainPassDrawCalls: Int = drawCalls,
    val mainPassTriangleCount: Int = triangleCount,
    val offscreenDrawCalls: Int = 0,
    val offscreenTriangleCount: Int = 0,
    val scope: String? = null,
)

@Serializable
internal data class JsonMemoryAccounting(
    val textureMb: Int,
    val geometryMb: Int,
    val shadowBufferMb: Int,
    val trackedGpuMb: Int,
    val nativePssMb: Int?,
    val graphicsPssMb: Int?,
    val totalPssMb: Int?,
)

@Serializable
internal data class JsonGpuDurationTelemetry(
    val meanMs: Float?,
    val p50Ms: Float?,
    val p95Ms: Float?,
    val sampleCount: Int,
    val source: String?,
)

@Serializable
internal data class JsonNetworkDiagnosticsTelemetry(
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
internal data class JsonTextureDecodeTelemetry(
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
internal data class JsonFramePerformanceTelemetry(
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
internal data class JsonUiFramePerformanceTelemetry(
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
internal data class JsonMaterialStatus(
    val name: String,
    val source: String,
    val sizeBytes: Int,
    val compileMs: Long,
    val error: String?,
)

@Serializable
internal data class JsonLabelCount(
    val tag: String,
    val count: Int,
)

@Serializable
internal data class JsonSceneObject(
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
internal data class JsonAssetFetcherTelemetry(
    val ramHits: Long,
    val diskHits: Long,
    val rawRamHits: Long = 0L,
    val rawDiskHits: Long = 0L,
    val misses: Long,
    val coalescedJoins: Long = 0L,
    val httpErrors: Long,
    val httpErrors429: Long = 0L,
    val httpErrors5xx: Long = 0L,
    val httpErrors4xx: Long = 0L,
    val httpTimeouts: Long = 0L,
    val httpRetries: Long = 0L,
    val windowHttpErrorRate: Float = 0f,
    val activeHttpRequests: Int,
    val pending: Int,
    val decodeCount: Long,
    val decodeAvgMs: Float,
    val decodeP50Ms: Float = 0f,
    val decodeP95Ms: Float = 0f,
    val decodeMaxMs: Float,
    val decodeLastMs: Float,
    val httpFetchCount: Long,
    val httpFetchAvgMs: Float,
    val httpFetchP50Ms: Float = 0f,
    val httpFetchP95Ms: Float = 0f,
    val httpFetchMaxMs: Float,
    val httpFetchLastMs: Float,
    val httpBytesIn: Long = 0L,
    val httpInKbps: Float = 0f,
    val ramHitRate: Float?,
    val diskHitRate: Float?,
)

@Serializable
internal data class JsonAssetPipelineTelemetry(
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
        httpErrors429 = 0L,
        httpErrors5xx = 0L,
        httpErrors4xx = 0L,
        httpTimeouts = 0L,
        httpRetries = 0L,
        windowHttpErrorRate = 0f,
        activeHttpRequests = 0,
        pending = 0,
        decodeCount = 0L,
        decodeAvgMs = 0f,
        decodeP50Ms = 0f,
        decodeP95Ms = 0f,
        decodeMaxMs = 0f,
        decodeLastMs = 0f,
        httpFetchCount = 0L,
        httpFetchAvgMs = 0f,
        httpFetchP50Ms = 0f,
        httpFetchP95Ms = 0f,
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
    val totalHttpErrors429: Long = 0L,
    val totalHttpErrors5xx: Long = 0L,
    val totalHttpErrors4xx: Long = 0L,
    val totalHttpTimeouts: Long = 0L,
    val totalHttpRetries: Long = 0L,
    val totalHttpBytesIn: Long = 0L,
    val totalHttpInKbps: Float = 0f,
    val ramHitRate: Float?,
    val diskHitRate: Float?,
    val overallCacheHitRate: Float?,
    val windowHttpErrorRate: Float = 0f,
)

@Serializable
internal data class JsonTextureStreamerStats(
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
internal data class JsonNetworkTelemetry(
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
internal data class JsonThermalGovernorTelemetry(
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
internal data class JsonAvatarComplexityEntry(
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
internal data class JsonAvatarComplexitySummary(
    val nearbyAvatarCount: Int,
    val totalNearbyArc: Long,
    val selfArc: Int?,
    val jellyDollCount: Int,
    val overLimitCount: Int,
    val maxComplexityLimit: Int,
    val topHeaviestAvatars: List<JsonAvatarComplexityEntry> = emptyList(),
)

@Serializable
internal data class JsonSceneDiagnosticsReport(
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
