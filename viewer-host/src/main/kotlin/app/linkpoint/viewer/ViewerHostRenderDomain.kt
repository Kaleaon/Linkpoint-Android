package app.linkpoint.viewer

import android.graphics.Bitmap
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.classifyDeviceTier
import app.linkpoint.core.diagnostics.AssetPipelineTelemetry
import app.linkpoint.core.diagnostics.AvatarComplexitySummary
import app.linkpoint.core.diagnostics.MeshAssetDiagnostics
import app.linkpoint.core.diagnostics.NetworkTelemetry
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.diagnostics.SceneMeshScanSummary
import app.linkpoint.core.diagnostics.TextureStreamerTelemetry
import app.linkpoint.core.griefGuard
import app.linkpoint.core.image.LocalTextureEntry
import app.linkpoint.core.image.PromotionDispatchStatus
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.LandResourcesReport
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.scene.AssetBlacklistEntry
import app.linkpoint.core.scene.AssetBlacklistStore
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.AvatarComplexity
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.core.scene.LegacyMaterialFetcher
import app.linkpoint.core.scene.MaterialFetcher
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.ParcelBudgetMetric
import app.linkpoint.core.scene.PredictivePreloadTelemetry
import app.linkpoint.core.scene.PredictiveTexturePreloader
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.ViewerHost.CapturedWorldSceneBundle
import app.linkpoint.viewer.ViewerHost.Companion.MESH_SCAN_MAX_PRIMS_CONSTRAINED
import app.linkpoint.viewer.ViewerHost.Companion.MESH_SCAN_MAX_REPORTS_CONSTRAINED
import app.linkpoint.viewer.ViewerHost.MemoryTrimEvent
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.handoff.AndroidNsdHandoffAdvertiser
import app.linkpoint.viewer.handoff.AndroidNsdHandoffDiscoverer
import app.linkpoint.viewer.handoff.HandoffPayload
import app.linkpoint.viewer.handoff.LocalHandoffCoordinator
import app.linkpoint.viewer.handoff.LocalHandoffSourceServer
import app.linkpoint.viewer.handoff.PendingHandoffSession
import app.linkpoint.viewer.ui.InventoryUndoCommand
import app.linkpoint.viewer.ui.UiText
import app.linkpoint.viewer.world.ActiveRenderEngineRegistry
import app.linkpoint.viewer.world.AntiAliasingMode
import app.linkpoint.viewer.world.AvatarPbrMaterialsMode
import app.linkpoint.viewer.world.CapturedSnapshot
import app.linkpoint.viewer.world.EffectsBudgetTier
import app.linkpoint.viewer.world.ExternalPresentationPolicy
import app.linkpoint.viewer.world.FilamentBackendApi
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.GraphicsPresetApplyScope
import app.linkpoint.viewer.world.GraphicsQualitySnapshot
import app.linkpoint.viewer.world.RenderBackendProbe
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.RenderMemoryTrimmable
import app.linkpoint.viewer.world.RenderSettingBounds
import app.linkpoint.viewer.world.SnapshotCapture
import app.linkpoint.viewer.world.SsaoQuality
import app.linkpoint.viewer.world.VSyncMode
import app.linkpoint.viewer.world.WorldRenderEngine
import app.linkpoint.viewer.world.WorldStats
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

interface ViewerHostRenderDomain {
    val meshScanTrimSignal: StateFlow<Long>
    val poserCaptureTrimEvent: StateFlow<MemoryTrimEvent>
    val snapshotPreviewTrimEvent: StateFlow<MemoryTrimEvent>
    val terrainTileBitmap: StateFlow<Bitmap?>
    val meshes: MeshFetcher
    val materials: MaterialFetcher
    val legacyMaterials: LegacyMaterialFetcher
    val showHudInSnapshot: StateFlow<Boolean>
    val showUiInSnapshot: StateFlow<Boolean>
    val offlineInventorySnapshotStore: app.linkpoint.viewer.data.OfflineInventorySnapshotStore
    val snapshotJournalStore: app.linkpoint.viewer.data.SnapshotJournalStore
    val tryOnHandoff: StateFlow<TryOnPostSessionHandoff?>
    val shadowDetail: MutableStateFlow<Int>
    val antiAliasingMode: MutableStateFlow<AntiAliasingMode>
    val ssaoQuality: MutableStateFlow<SsaoQuality>
    val ssrEnabled: MutableStateFlow<Boolean>
    val basePresetLevel: MutableStateFlow<Int>
    val anisotropyLevel: MutableStateFlow<Float>
    val terrainTriplanarEnabled: MutableStateFlow<Boolean>
    val volumetricCloudsEnabled: MutableStateFlow<Boolean>
    val softShadowPcssEnabled: MutableStateFlow<Boolean>
    val effectsBudgetTier: MutableStateFlow<EffectsBudgetTier>
    val renderAttachedLights: MutableStateFlow<Boolean>
    val maxLocalLights: MutableStateFlow<Int>
    val pbrMaterialsEnabled: MutableStateFlow<Boolean>
    val bounceLightLevel: MutableStateFlow<Int>
    val maxTextureDimension: MutableStateFlow<Int>
    val maxAvatarComplexity: MutableStateFlow<Int>
    val maxNonImpostorAvatars: MutableStateFlow<Int>
    val avatarLodFactor: MutableStateFlow<Float>
    val avatarPbrMaterialsMode: MutableStateFlow<AvatarPbrMaterialsMode>
    val avatarDrawDistanceMeters: MutableStateFlow<Float>
    val maxAttachmentsPerAvatar: MutableStateFlow<Int>
    val renderFriendsOnly: MutableStateFlow<Boolean>
    val shadowResolutionScale: MutableStateFlow<Float>
    val lodFactor: MutableStateFlow<Float>
    val ignoreFovZoomForLods: MutableStateFlow<Boolean>
    val vsyncMode: MutableStateFlow<VSyncMode>
    val _frameRateCap: MutableStateFlow<FrameRateCap>
    val frameRateCap: StateFlow<FrameRateCap>
    val governorDegradationPriority: MutableStateFlow<app.linkpoint.core.scene.GovernorDegradationPriority>
    val predictiveTexturePreloading: MutableStateFlow<Boolean>
    val worldTabActive: StateFlow<Boolean>
    fun setWorldTabActive(active: Boolean)
    val releaseParkedWorldSignal: StateFlow<Long>
    val androidHandoffEnabled: MutableStateFlow<Boolean>
    val localHandoffReleaseEnabled: MutableStateFlow<Boolean>
    val pendingHandoffSession: StateFlow<PendingHandoffSession?>
    val activeWorldRenderEngine: StateFlow<WorldRenderEngine?>
    val selfAvatarComplexity: StateFlow<AvatarComplexityReport?>
    val nearbyAvatarComplexity: StateFlow<Map<UUID, AvatarComplexityReport>>
    val complexityXRayEnabled: StateFlow<Boolean>
    fun setComplexityXRayEnabled(enabled: Boolean)
    val objectBudgetXRayEnabled: StateFlow<Boolean>
    fun setObjectBudgetXRayEnabled(enabled: Boolean)
    val objectBudgetMetric: StateFlow<ParcelBudgetMetric>
    fun setObjectBudgetMetric(metric: ParcelBudgetMetric)
    fun cycleObjectBudgetMetric()
    val parcelLandResourcesReport: StateFlow<Pair<app.linkpoint.core.model.ParcelBudgetScope, LandResourcesReport>?>
    fun updateParcelLandResourcesReport(scope: app.linkpoint.core.model.ParcelBudgetScope, report: LandResourcesReport?)
    val parcelBudgetSnapshotState: StateFlow<ParcelBudgetSnapshotState>
    fun requestParcelBudgetRefresh()
    var residentTextureBytesProvider: ((UUID) -> Long?)?
    fun residentBytesForTexture(id: UUID): Long?
    fun updateSelfAvatarComplexity(report: AvatarComplexityReport?)
    fun updateNearbyAvatarComplexity(reports: Map<UUID, AvatarComplexityReport>)
    fun registerActiveWorldRenderEngine(engine: WorldRenderEngine?)
    fun unregisterActiveWorldRenderEngine(engine: WorldRenderEngine)
    val renderEngineBackend: MutableStateFlow<RenderEngineBackend>
    val filamentGraphicsApi: MutableStateFlow<FilamentGraphicsApi>
    val renderEngineRetryNonce: MutableStateFlow<Int>
    val renderBackendStatus: MutableStateFlow<RenderBackendStatus>
    val showRenderStats: MutableStateFlow<Boolean>
    val effectivePredictivePreloading: StateFlow<Boolean>
    val avatarPrefetchMaxAvatars: StateFlow<Int>
    val predictivePreloader: PredictiveTexturePreloader
    val sharedRenderPool: SharedRenderResourcePool
    val activeRenderEngineRegistry: ActiveRenderEngineRegistry
    val predictivePreloadTelemetry: StateFlow<PredictivePreloadTelemetry>
    val renderDebugFilter: MutableStateFlow<RenderDebugFilter>
    fun captureLslFolderSelectionVersion(): Long
    val latestWorldStats: MutableStateFlow<WorldStats>
    fun scheduleOutfitAppearanceSnapshotCapture(
        folderId: UUID,
        accountScope: String,
        canonicalGridKey: String,
        delayMs: Long = 750L,
    ): Job
    suspend fun logoutForHandoff(timeoutMs: Long = 4_500L): Boolean
    suspend fun captureAbuseReportScreenshotJ2k(maxDimension: Int = 512): ByteArray?
    fun clearRecentTeleportLocationsWithSnapshot(): Pair<String, List<TeleportHistoryEntry>>
    fun resolveLocalTextureData(localTextureId: UUID): TextureData?
    fun resolveLocalTextureEntry(localTextureId: UUID): LocalTextureEntry?
    fun readLocalTexturePngBytes(localTextureId: UUID): ByteArray?
    fun promoteLocalTextureToUpload(localTextureId: UUID): Boolean
    fun completeLocalTexturePromotion(localTextureId: UUID, serverAssetId: UUID): PromotionDispatchStatus
    fun promoteLocalPbrMaterialToUpload(localMaterialId: UUID): Boolean
    fun completeLocalPbrMaterialPromotion(localMaterialId: UUID, serverMaterialAssetId: UUID): List<app.linkpoint.core.image.LocalPbrFacePromotion>
    fun hotReloadLocalTexture(
        localTextureId: UUID,
        width: Int,
        height: Int,
        rgbaBottomUp: ByteArray,
        hasAlpha: Boolean,
        pngBytes: ByteArray = ByteArray(0),
    ): LocalTextureEntry?
    fun removeLocalPbrMaterial(localMaterialId: UUID)
    fun removeLocalTexture(localTextureId: UUID)
    fun evictLocalTextureIds(ids: Collection<UUID>)
    fun clearSessionLocalTextureBindings()
    fun clearAllLocalTextures()
    fun setShadowDetail(v: Int)
    fun setBounceLightLevel(v: Int)
    fun onScreenCaptured()
    fun setAntiAliasingMode(mode: AntiAliasingMode)
    fun setSsaoQuality(quality: SsaoQuality)
    fun setSsrEnabled(enabled: Boolean)
    fun setBasePresetLevel(level: Int)
    fun setAnisotropyLevel(level: Float)
    fun setTerrainTriplanarEnabled(enabled: Boolean)
    fun setVolumetricCloudsEnabled(enabled: Boolean)
    fun setSoftShadowPcssEnabled(enabled: Boolean)
    fun setEffectsBudgetTier(tier: EffectsBudgetTier)
    fun setRenderAttachedLights(enabled: Boolean)
    fun setMaxLocalLights(limit: Int)
    fun setPbrMaterialsEnabled(enabled: Boolean)
    fun setLslBridgeFlightAssist(enabled: Boolean)
    fun applyRenderMemoryBudget(requestedVramMb: Int)
    fun setVramBudgetMb(mb: Int)
    fun applyRuntimeMaxTextureDimension(dimension: Int)
    fun applyMaxTextureDimension(dimension: Int)
    fun setMaxTextureDimension(dimension: Int)
    fun setMaxAvatarComplexity(arc: Int)
    fun setMaxNonImpostorAvatars(limit: Int)
    fun setAvatarLodFactor(factor: Float)
    fun setAvatarPbrMaterialsMode(mode: AvatarPbrMaterialsMode)
    fun setAvatarDrawDistanceMeters(meters: Float)
    fun setMaxAttachmentsPerAvatar(limit: Int)
    fun setRenderFriendsOnly(enabled: Boolean)
    fun toggleRenderFriendsOnly()
    fun derenderTemporary(
        id: UUID,
        name: String,
        type: AssetBlacklistType = AssetBlacklistType.OBJECT,
    ): Boolean
    fun derenderPermanent(
        id: UUID,
        name: String,
        type: AssetBlacklistType = AssetBlacklistType.OBJECT,
    ): Boolean
    fun clearTemporaryDerenders(): Boolean
    fun restoreTemporaryDerenders(entries: List<AssetBlacklistEntry>): Int
    fun setShadowResolutionScale(scale: Float)
    fun setLodFactor(factor: Float)
    fun setIgnoreFovZoomForLods(ignore: Boolean)
    fun setVSyncMode(mode: VSyncMode)
    fun setFrameRateCap(cap: FrameRateCap)
    fun setGovernorDegradationPriority(priority: app.linkpoint.core.scene.GovernorDegradationPriority)
    fun setPredictiveTexturePreloading(enabled: Boolean)
    fun setAndroidHandoffEnabled(on: Boolean)
    fun setLocalHandoffReleaseEnabled(on: Boolean)
    fun shutdownLocalHandoffSourceServer()
    fun buildHandoffPayload(includeLocalRelease: Boolean = true): HandoffPayload?
    fun handleIncomingHandoff(payload: HandoffPayload)
    fun setKeywordAlertsHighlightStyle(style: KeywordHighlightStyle)
    fun updateLatestWorldStats(stats: WorldStats)
    fun setAuroraBloomStrength(strength: Float)
    fun beginRenderAttempt(resolvedApi: FilamentBackendApi? = null)
    fun completeRenderAttempt()
    fun setRenderEngineBackend(backend: RenderEngineBackend)
    fun setFilamentGraphicsApi(api: FilamentGraphicsApi)
    fun updateRenderBackendStatus(status: RenderBackendStatus)
    fun refreshRenderBackendCapabilityAsync(): kotlinx.coroutines.Job
    fun dismissRenderFallbackNotice()
    fun dismissPersistedRenderFallbackNotice()
    fun retryFilamentOrVulkanRenderer()
    val graphicsQualitySnapshot: StateFlow<GraphicsQualitySnapshot>
    fun currentGraphicsSnapshot(): GraphicsQualitySnapshot
    fun applyGraphicsSnapshot(
        snapshot: GraphicsQualitySnapshot,
        scope: GraphicsPresetApplyScope = GraphicsPresetApplyScope.ALL,
    )
    fun updateRenderDebugFilter(transform: (RenderDebugFilter) -> RenderDebugFilter)
    fun setHighlightTransparent(enabled: Boolean)
    fun setShowRenderStats(enabled: Boolean)
    fun scanLoaded3DMeshes(
        includePrimsAndAvatar: Boolean = true,
        isCancelled: () -> Boolean = { false },
    ): SceneMeshScanSummary
    var activeWorldCaptureHook: (suspend (includeScene: Boolean, includeSnapshot: Boolean, resolveMissingNames: Boolean) -> CapturedWorldSceneBundle?)?
    val lastCapturedSnapshot: MutableStateFlow<CapturedSnapshot?>
    fun updateCachedViewportSnapshot(snapshot: CapturedSnapshot?)
    suspend fun captureFullSceneForBugReport(
        includeScene: Boolean = true,
        includeSnapshot: Boolean = true,
        resolveMissingNames: Boolean = true,
        snapshotOverride: CapturedSnapshot? = null,
    ): CapturedWorldSceneBundle
    fun assetPipelineTelemetrySnapshot(): AssetPipelineTelemetry
    fun avatarComplexitySummarySnapshot(): AvatarComplexitySummary?
    fun textureStreamerTelemetrySnapshot(): TextureStreamerTelemetry
    fun networkTelemetrySnapshot(): NetworkTelemetry?
    fun registerActiveRenderEngine(engine: WorldRenderEngine)
    fun registerActiveRenderEngine(engine: RenderMemoryTrimmable)
    fun unregisterActiveRenderEngine(engine: WorldRenderEngine)
    fun unregisterActiveRenderEngine(engine: RenderMemoryTrimmable)
    fun currentActiveWorldRenderEngine(): WorldRenderEngine?
    fun setShowHudInSnapshot(show: Boolean)
    fun setShowUiInSnapshot(show: Boolean)
    fun captureOutfitAppearanceSnapshot(
        folderId: UUID,
        accountScope: String? = null,
        canonicalGridKey: String? = null,
        expectedEpoch: OutfitLookbookStore.WriteEpoch? = null,
    ): Boolean
    suspend fun captureOutfitCandidateBitmap(): android.graphics.Bitmap?
    fun reportTryOnHandoffResult(
        demoName: String,
        folderIds: List<UUID>,
        summary: UiText,
        undoCommand: InventoryUndoCommand?,
        errorMessage: UiText? = null,
    )
    fun reportTryOnHandoffError(errorMessage: UiText)
    fun dismissTryOnHandoff()
}

internal class ViewerHostRenderDomainImpl(
    private val runtime: ViewerHostRuntime,
) : ViewerHostRenderDomain {
    private val host: ViewerHost get() = runtime.host
    private val _deviceHardwareProfile get() = runtime._deviceHardwareProfile
    private val app get() = runtime.app
    private val assetBlacklistStore get() = runtime.assetBlacklistStore
    private val assetHttp get() = runtime.assetHttp
    private val assetStreamingTier get() = runtime.assetStreamingTier
    private val banLineMode get() = runtime.banLineMode
    private val bugReporter get() = runtime.bugReporter
    private val caches get() = runtime.caches
    private val capabilityHttp get() = runtime.capabilityHttp
    private val deviceTier get() = runtime.deviceTier
    private val deviceTierState get() = runtime.deviceTierState
    private val inventorySnapshotJobsLock get() = runtime.inventorySnapshotJobsLock
    private var lastKnownRegionName get() = runtime.lastKnownRegionName
        set(value) {
            runtime.lastKnownRegionName = value
        }
    private val lslFolders get() = runtime.lslFolders
    private var memoryBudgetProfile get() = runtime.memoryBudgetProfile
        set(value) {
            runtime.memoryBudgetProfile = value
        }
    private val mouselookSelfVisibility get() = runtime.mouselookSelfVisibility
    private var offlineInventorySnapshotStoreRef get() = runtime.offlineInventorySnapshotStoreRef
        set(value) {
            runtime.offlineInventorySnapshotStoreRef = value
        }
    private val pendingInventorySnapshotJobsByAccount get() = runtime.pendingInventorySnapshotJobsByAccount
    private val prefs get() = runtime.prefs
    private val renderBackendProbeDispatcher get() = runtime.renderBackendProbeDispatcher
    private var renderBackendProbeFailure get() = runtime.renderBackendProbeFailure
        set(value) {
            runtime.renderBackendProbeFailure = value
        }
    private var retainedGrid get() = runtime.retainedGrid
        set(value) {
            runtime.retainedGrid = value
        }
    private val scope get() = runtime.scope
    private val session get() = runtime.session
    private val showLandOwners get() = runtime.showLandOwners
    private val showPropertyLines get() = runtime.showPropertyLines
    private var snapshotJournalStoreRef get() = runtime.snapshotJournalStoreRef
        set(value) {
            runtime.snapshotJournalStoreRef = value
        }
    private val textures get() = runtime.textures
    private val tryOnSandboxController get() = runtime.tryOnSandboxController
    private val vramBudgetMb get() = runtime.vramBudgetMb
    internal val _meshScanTrimSignal = MutableStateFlow(0L)

    /** Monotonic signal incremented on `trimMemory` so active mesh integrity scanner panels release cached scan results. */
    override val meshScanTrimSignal: StateFlow<Long> = _meshScanTrimSignal.asStateFlow()

    internal val _poserCaptureTrimEvent = MutableStateFlow(MemoryTrimEvent())

    /**
     * Monotonic memory trim signal emitted on [trimMemory] so active live face puppeteering and
     * Poser Studio camera capture sessions release CameraX pipelines and native ML detectors under
     * memory pressure.
     */
    override val poserCaptureTrimEvent: StateFlow<MemoryTrimEvent> = _poserCaptureTrimEvent.asStateFlow()

    internal val _snapshotPreviewTrimEvent = MutableStateFlow(MemoryTrimEvent())

    /**
     * Monotonic memory trim signal emitted on [trimMemory] so open snapshot preview sheets can
     * drop before-frame bitmaps on moderate/normal trim and release idle preview bitmaps on
     * aggressive trim.
     */
    override val snapshotPreviewTrimEvent: StateFlow<MemoryTrimEvent> = _snapshotPreviewTrimEvent.asStateFlow()

    internal val terrainTilePipeline = TerrainTileBitmapPipeline(
        regionFlow = session.region,
        terrainVersionFlow = session.terrainVersion,
        heightmap = session.heightmap,
        scope = scope,
    )

    /** Shared background-rasterized 128x128 procedural terrain tile bitmap for minimap, world map, and radar. */
    override val terrainTileBitmap: StateFlow<Bitmap?> = terrainTilePipeline.terrainTileBitmap

    override val meshes = MeshFetcher.forStreamingTier(
        tier = assetStreamingTier,
        http = assetHttp,
        scope = scope,
        capability = { with(host) { resolveMeshCapability(session.capabilities.value) } },
        diskCache = caches.meshesAssets,
        maxRawCacheBytes = memoryBudgetProfile.meshRawCacheBytes,
        maxDecodedEntries = memoryBudgetProfile.meshDecodedCacheEntries,
        maxDecodedCacheBytes = memoryBudgetProfile.meshDecodedCacheBytes,
        maxPhysicsEntries = memoryBudgetProfile.meshPhysicsCacheEntries,
        maxPhysicsCacheBytes = memoryBudgetProfile.meshPhysicsCacheBytes,
        localMeshResolver = session.localMeshes::resolveDecodedMesh,
    )

    /** PBR glTF 2.0 material assets (design §6, step 3b): cached in dedicated glTF disk bucket. */
    override val materials = MaterialFetcher.forStreamingTier(
        tier = assetStreamingTier,
        http = assetHttp,
        scope = scope,
        capability = { with(host) { session.capabilities.value["ViewerAsset"] } },
        diskCache = caches.gltfAssets,
        maxCachedBytes = memoryBudgetProfile.materialCacheBytes,
        localMaterialResolver = session.localTextures::resolvePbrMaterial,
    )

    /** Legacy Blinn-Phong material alpha modes & cutoffs fetched from the RenderMaterials capability. */
    override val legacyMaterials = LegacyMaterialFetcher.forStreamingTier(
        tier = assetStreamingTier,
        http = capabilityHttp,
        scope = scope,
        capability = { with(host) { session.capabilities.value["RenderMaterials"] } },
        maxEntries = memoryBudgetProfile.legacyMaterialCacheEntries,
    )

    private val _showHudInSnapshot = MutableStateFlow(prefs.showHudInSnapshot)

    override val showHudInSnapshot: StateFlow<Boolean> = _showHudInSnapshot.asStateFlow()

    private val _showUiInSnapshot = MutableStateFlow(prefs.showUiInSnapshot)

    override val showUiInSnapshot: StateFlow<Boolean> = _showUiInSnapshot.asStateFlow()

    override val offlineInventorySnapshotStore = OfflineInventorySnapshotStore(
        rootDir = File(app.filesDir, OfflineInventorySnapshotStore.DIRECTORY_NAME),
        maxBytesPerAccount = prefs.deviceTierDefaults.inventorySnapshotMaxBytesPerAccount,
        maxTotalBytes = prefs.deviceTierDefaults.inventorySnapshotMaxTotalBytes,
        maxItemsPerAccount = prefs.deviceTierDefaults.inventorySnapshotMaxItemsPerAccount,
    ).also { offlineInventorySnapshotStoreRef = it }

    override val snapshotJournalStore = SnapshotJournalStore(
        rootDir = File(app.filesDir, "snapshot_journal"),
        maxTotalBytes = prefs.deviceTierDefaults.snapshotJournalMaxBytes,
        maxEntriesPerAccount = prefs.deviceTierDefaults.snapshotJournalMaxEntriesPerAccount,
    ).also { snapshotJournalStoreRef = it }

    /** Post-session filing or trash-demo handoff state emitted after Keep & File or full Revert. */
    override val tryOnHandoff: StateFlow<TryOnPostSessionHandoff?> = tryOnSandboxController.handoff

    /** Shadow detail (design §6, E-3 spot shadows): 0 None, 1 Sun/Moon, 2 Sun/Moon + Projectors. */
    override val shadowDetail = MutableStateFlow(prefs.shadowDetail)

    /** Filament anti-aliasing mode (`Off`, `FXAA`, `TAA`, `MSAA 4x`). */
    override val antiAliasingMode = MutableStateFlow(prefs.antiAliasingMode)

    /** Filament Screen-Space Ambient Occlusion quality (`Off`, `Low`, `Medium`, `High`). */
    override val ssaoQuality = MutableStateFlow(prefs.ssaoQuality)

    /** Filament Screen-Space Reflections toggle (active when Dynamic Sky IBL is also on). */
    override val ssrEnabled = MutableStateFlow(prefs.ssrEnabled)

    /** Explicit pinned base graphics preset tier (`0..6`) anchoring internal shader knobs. */
    override val basePresetLevel = MutableStateFlow(prefs.basePresetLevel)

    /** Hardware anisotropic filtering level (`0f`, `2f`, `4f`, `8f`). */
    override val anisotropyLevel = MutableStateFlow(prefs.anisotropyLevel)

    /** Slope-gated triplanar cliff projection on PBR terrain. */
    override val terrainTriplanarEnabled = MutableStateFlow(prefs.terrainTriplanarEnabled)

    /** Volumetric cloud self-shadowing and cirrus parallax deck (Filament). */
    override val volumetricCloudsEnabled = MutableStateFlow(prefs.volumetricCloudsEnabled)

    /** Percentage-Closer Soft Shadows (PCSS) filtering (Filament). */
    override val softShadowPcssEnabled = MutableStateFlow(prefs.softShadowPcssEnabled)

    /** Explicit effects budget tier controlling local light, particle, and weather drop ceilings. */
    override val effectsBudgetTier = MutableStateFlow(prefs.effectsBudgetTier)

    /** Whether body-attached avatar point/spot lights (e.g. face lights) are rendered. */
    override val renderAttachedLights = MutableStateFlow(prefs.renderAttachedLights)

    /** User local light cap (`-1` = Auto, `0` = Off, `1..24` = explicit cap). */
    override val maxLocalLights = MutableStateFlow(prefs.maxLocalLights)

    /** User preference for glTF 2.0 PBR materials and PBR terrain (auto-disabled on Vulkan < 1.2). */
    override val pbrMaterialsEnabled = MutableStateFlow(prefs.pbrMaterialsEnabled)

    /** Interior bounce-light level 0..2 (Afterlight study; preset-driven). */
    override val bounceLightLevel = MutableStateFlow(prefs.bounceLightLevel)

    /** Maximum decoded texture dimension in pixels ({128, 256, 512, 1024}, capped by memory tier). */
    override val maxTextureDimension = MutableStateFlow(textures.maxDimension)

    /** Max Avatar Complexity (ARC) before JellyDoll silhouette fallback (default 120,000). */
    override val maxAvatarComplexity = MutableStateFlow(prefs.maxAvatarComplexity)

    /** Max nearby full-detail non-impostor avatars (`-1` = Auto, `0` = Unlimited, `1..65` = numeric cap). */
    override val maxNonImpostorAvatars = MutableStateFlow(prefs.maxNonImpostorAvatars)

    /** Independent avatar attachment mesh LOD factor (`0f` = Match World, `0.5f..4.0f` = override). */
    override val avatarLodFactor = MutableStateFlow(prefs.avatarLodFactor)

    /** Per-avatar PBR material policy (`MATCH_WORLD`, `FULL`, `BASE_COLOR_ONLY`, `OFF`). */
    override val avatarPbrMaterialsMode = MutableStateFlow(prefs.avatarPbrMaterialsMode)

    /** Remote avatar draw distance in meters (`0f` = Match World, `16f..512f` = cap). */
    override val avatarDrawDistanceMeters = MutableStateFlow(prefs.avatarDrawDistanceMeters)

    /** Max rendered body attachments per remote avatar (`-1` = Auto, `0` = Unlimited, `1..64` = cap). */
    override val maxAttachmentsPerAvatar = MutableStateFlow(prefs.maxAttachmentsPerAvatar)

    /** Hide all non-self, non-friend avatars and their non-HUD body attachments locally (default false). */
    override val renderFriendsOnly = MutableStateFlow(prefs.renderFriendsOnly)

    /** Sun/Moon shadow map resolution multiplier (0.5x..1.5x). */
    override val shadowResolutionScale = MutableStateFlow(prefs.shadowResolutionScale)

    /** Mesh Level-of-Detail bias factor (0.5x..2.0x). */
    override val lodFactor = MutableStateFlow(prefs.lodFactor)

    /** Mirror of Second Life's `IgnoreFOVZoomForLODs` (false = scale mesh LOD by camera FOV zoom). */
    override val ignoreFovZoomForLods = MutableStateFlow(prefs.ignoreFovZoomForLods)

    /** V-Sync & frame pacing mode (Adaptive, Strict, Low Latency). */
    override val vsyncMode = MutableStateFlow(VSyncMode.byKey(prefs.vsyncModeKey))

    override val _frameRateCap = MutableStateFlow(FrameRateCap.byKey(prefs.frameRateCapKey))

    /** Decoupled user frame-rate cap (Auto, 24, 30, 45, 60 FPS). */
    override val frameRateCap: StateFlow<FrameRateCap> = _frameRateCap.asStateFlow()

    /** Adaptive frame governor degradation priority (Balanced, Protect avatars, Protect world). */
    override val governorDegradationPriority = MutableStateFlow(
        GovernorDegradationPriority.byKey(prefs.governorDegradationPriorityKey),
    )

    /** Predictive frustum mipmap preloading toggle (preloads low-res mipmaps before viewport entry). */
    override val predictiveTexturePreloading = MutableStateFlow(prefs.predictiveTexturePreloading)

    internal val _worldTabActive = MutableStateFlow(false)

    /** True while the user is actively viewing the 3D World tab (including Split Cockpit). */
    override val worldTabActive: StateFlow<Boolean> = _worldTabActive.asStateFlow()

    override fun setWorldTabActive(active: Boolean) {
        with(host) {
            _worldTabActive.value = active
        }
    }

    internal val _releaseParkedWorldSignal = MutableStateFlow(0L)

    /** Monotonic signal incremented when aggressive memory pressure should unmount a parked World viewport. */
    override val releaseParkedWorldSignal: StateFlow<Long> = _releaseParkedWorldSignal.asStateFlow()

    /** Android 17 Handoff (Continue On) toggle (`android_handoff_enabled`, default on). */
    override val androidHandoffEnabled = MutableStateFlow(prefs.androidHandoffEnabled)

    /** Opt-in local-network session release during Android 17 Handoff (default off). */
    override val localHandoffReleaseEnabled = MutableStateFlow(prefs.localHandoffReleaseEnabled)

    internal val _pendingHandoffSession = MutableStateFlow<PendingHandoffSession?>(null)

    /** Incoming Android 17 Handoff context awaiting login completion on the receiving device. */
    override val pendingHandoffSession: StateFlow<PendingHandoffSession?> = _pendingHandoffSession.asStateFlow()

    private val handoffServerLock = Any()

    private var activeLocalHandoffServer: LocalHandoffSourceServer? = null

    internal val localHandoffCoordinator: LocalHandoffCoordinator by lazy {
        with(host) {
            LocalHandoffCoordinator(discoverer = AndroidNsdHandoffDiscoverer(app))
        }
    }

    private val _activeWorldRenderEngine = MutableStateFlow<WorldRenderEngine?>(null)

    /** Active 3D [WorldRenderEngine] currently mounted by WorldScreen, or null when unmounted. */
    override val activeWorldRenderEngine: StateFlow<WorldRenderEngine?> = _activeWorldRenderEngine.asStateFlow()

    internal val _selfAvatarComplexity = MutableStateFlow<AvatarComplexityReport?>(null)

    /**
     * Live evaluated Avatar Rendering Cost (ARC) report for the local resident published by the
     * active 3D renderer (Filament or GLES), or null when no renderer is actively publishing.
     */
    override val selfAvatarComplexity: StateFlow<AvatarComplexityReport?> = _selfAvatarComplexity.asStateFlow()

    internal val _nearbyAvatarComplexity = MutableStateFlow<Map<UUID, AvatarComplexityReport>>(emptyMap())

    /**
     * Throttled read-only snapshot of evaluated Avatar Rendering Cost (ARC) reports for nearby
     * avatars published by the active 3D renderer (Filament or GLES), keyed by avatar UUID.
     */
    override val nearbyAvatarComplexity: StateFlow<Map<UUID, AvatarComplexityReport>> = _nearbyAvatarComplexity.asStateFlow()

    private val _complexityXRayEnabled = MutableStateFlow(false)

    /** Live viewport Complexity X-Ray toggle showing ARC badges and one-tap triage over nearby avatars. */
    override val complexityXRayEnabled: StateFlow<Boolean> = _complexityXRayEnabled.asStateFlow()

    override fun setComplexityXRayEnabled(enabled: Boolean) {
        with(host) {
            _complexityXRayEnabled.value = enabled
        }
    }

    private val _objectBudgetXRayEnabled = MutableStateFlow(false)

    /** Live viewport 3D Parcel Budget X-Ray toggle showing color+numeric badges over parcel objects. */
    override val objectBudgetXRayEnabled: StateFlow<Boolean> = _objectBudgetXRayEnabled.asStateFlow()

    override fun setObjectBudgetXRayEnabled(enabled: Boolean) {
        with(host) {
            _objectBudgetXRayEnabled.value = enabled
        }
    }

    private val _objectBudgetMetric = MutableStateFlow(ParcelBudgetMetric.LAND_IMPACT)

    /** Active heatmap/ranking metric for Parcel Budget Inspector and 3D Budget X-Ray overlay. */
    override val objectBudgetMetric: StateFlow<ParcelBudgetMetric> = _objectBudgetMetric.asStateFlow()

    override fun setObjectBudgetMetric(metric: ParcelBudgetMetric) {
        with(host) {
            _objectBudgetMetric.value = metric
        }
    }

    override fun cycleObjectBudgetMetric() {
        with(host) {
            val entries = ParcelBudgetMetric.entries
            val nextIndex = (entries.indexOf(_objectBudgetMetric.value) + 1) % entries.size
            _objectBudgetMetric.value = entries[nextIndex]
        }
    }

    private val _parcelLandResourcesReport =
        MutableStateFlow<Pair<app.linkpoint.core.model.ParcelBudgetScope, LandResourcesReport>?>(null)

    /** Latest fetched LandResourcesReport shared between Parcel Budget Inspector and 3D X-Ray badges. */
    override val parcelLandResourcesReport: StateFlow<Pair<app.linkpoint.core.model.ParcelBudgetScope, LandResourcesReport>?> =
        _parcelLandResourcesReport.asStateFlow()

    override fun updateParcelLandResourcesReport(
        scope: app.linkpoint.core.model.ParcelBudgetScope,
        report: LandResourcesReport?,
    ) {
        with(host) {
            if (session.currentParcelBudgetScope() == scope) {
                _parcelLandResourcesReport.value = report?.let { scope to it }
            }
        }
    }

    private val parcelBudgetSnapshotCoordinator: ParcelBudgetSnapshotCoordinator by lazy {
        with(host) {
            ParcelBudgetSnapshotCoordinator(
                scope = scope,
                sceneProvider = { session.scene },
                connectionStateFlow = session.state,
                regionFlow = session.region,
                parcelFlow = session.parcel,
                agentPositionFlow = session.agentPosition,
                parcelPropertiesRevisionFlow = session.parcelPropertiesRevision,
                landResourcesReportFlow = _parcelLandResourcesReport,
                currentScopeProvider = session::currentParcelBudgetScope,
                referencePosProvider = { session.agentPosition.value },
                residentTextureBytesLookup = ::residentBytesForTexture,
                computeDispatcher = Dispatchers.Default,
            )
        }
    }

    /** Shared active-subscriber parcel budget snapshot stream computed off the main thread. */
    override val parcelBudgetSnapshotState: StateFlow<ParcelBudgetSnapshotState>
        get() = parcelBudgetSnapshotCoordinator.snapshotState

    /** Requests an immediate background parcel budget snapshot rebuild for active subscribers. */
    override fun requestParcelBudgetRefresh() {
        parcelBudgetSnapshotCoordinator.requestRefresh()
    }

    @Volatile
    override var residentTextureBytesProvider: ((UUID) -> Long?)? = null

    /** Lock-free lookup of resident GPU texture bytes from the active renderer cache, if attached. */
    override fun residentBytesForTexture(id: UUID): Long? = with(host) {
        residentTextureBytesProvider?.invoke(id)
    }

    override fun updateSelfAvatarComplexity(report: AvatarComplexityReport?) {
        with(host) {
            _selfAvatarComplexity.value = report
            if (tryOnSandboxController.session.value != null) {
                tryOnSandboxController.refreshDiff()
            }
        }
    }

    override fun updateNearbyAvatarComplexity(reports: Map<UUID, AvatarComplexityReport>) {
        with(host) {
            _nearbyAvatarComplexity.value = reports
        }
    }

    /**
     * Resolves the local resident's [AvatarComplexityReport], preferring the live renderer report
     * when it matches the current scene's body attachments and falling back to evaluating
     * [AvatarComplexity.evaluate] directly against `session.scene` (using any cached decoded mesh
     * triangle counts from [meshes]) when no 3D renderer is actively publishing or when attachments
     * changed while the 3D view was paused.
     */
    internal fun resolveSelfAvatarComplexity(
        rendererReport: AvatarComplexityReport?,
        localAttachmentProps: Map<UUID, ObjectPropertiesInfo>?,
    ): AvatarComplexityReport? = with(host) {
        resolveSelfAvatarComplexityImpl(rendererReport, localAttachmentProps)
    }

    override fun registerActiveWorldRenderEngine(engine: WorldRenderEngine?) {
        with(host) {
            val previous = _activeWorldRenderEngine.value
            if (previous != null && previous !== engine) {
                previous.onSelfComplexityUpdated = null
                previous.onNearbyComplexityUpdated = null
            }
            engine?.pocketModeEnabled = _pocketModeEnabled.value
            _activeWorldRenderEngine.value = engine
            if (engine != null) {
                engine.onSelfComplexityUpdated = ::updateSelfAvatarComplexity
                _selfAvatarComplexity.value = engine.selfComplexityReport()
                engine.onNearbyComplexityUpdated = ::updateNearbyAvatarComplexity
                @Suppress("USELESS_ELVIS")
                _nearbyAvatarComplexity.value = engine.nearbyComplexityReports() ?: emptyMap()
            } else {
                _selfAvatarComplexity.value = null
                _nearbyAvatarComplexity.value = emptyMap()
            }
            if (engine == null || !engine.supportsExternalPresentationDisplay) {
                _externalPresentationState.update { current ->
                    if (current.theaterModeEnabled) {
                        ExternalPresentationPolicy.setTheaterModeEnabled(current, enabled = false)
                    } else {
                        current
                    }
                }
            }
        }
    }

    override fun unregisterActiveWorldRenderEngine(engine: WorldRenderEngine) {
        with(host) {
            if (_activeWorldRenderEngine.value === engine) {
                registerActiveWorldRenderEngine(null)
            }
        }
    }

    /**
     * Non-null when a previous process died mid-Filament-OpenGL-ES-attempt (or
     * with a legacy 2-part non-Vulkan marker): the persisted backend is reverted
     * to Lumiya GLES and a persistent crash-recovery notice is recorded in
     * [Prefs.renderCrashRecoveryNotice]. When the interrupted attempt used
     * Vulkan, [recoverInterruptedRenderAttempt] instead latches Auto mode to
     * Filament OpenGL ES first and returns `null`.
     */
    private val interruptedRenderAttemptApi: FilamentGraphicsApi? =
        ViewerHost.recoverInterruptedRenderAttempt(
            prefs = prefs,
            currentAppVersion = RenderBackendProbe.currentAppVersionToken(app),
        )

    /** Active 3D rendering backend (Filament PBR or Lumiya-inspired OpenGL ES 3.0/2.0). */
    override val renderEngineBackend = MutableStateFlow(
        RenderEngineBackend.byKey(prefs.renderEngineBackendKey).also { backend ->
            if (backend == RenderEngineBackend.FILAMENT && prefs.renderCrashRecoveryNotice.isNotEmpty()) {
                prefs.renderCrashRecoveryNotice = ""
            }
        },
    )

    /** Selected Filament graphics API preference (Auto, Vulkan, or OpenGL ES). */
    override val filamentGraphicsApi = MutableStateFlow(
        FilamentGraphicsApi.byKey(prefs.filamentGraphicsApiKey),
    )

    /** Monotonic nonce incremented when the user explicitly retries Filament/Vulkan after a latch or revert. */
    override val renderEngineRetryNonce = MutableStateFlow(0)

    /** Live 3D render engine capability probe & Filament -> OpenGL ES auto-fallback state. */
    override val renderBackendStatus = MutableStateFlow(
        RenderBackendProbe.detectDeviceGlEsVersion(app).let { (major, minor) ->
            val capability = RenderBackendProbe.detectDeviceVulkanCapability(app, allowEglProbe = false)
            val recoveredApi = interruptedRenderAttemptApi ?: if (renderEngineBackend.value == RenderEngineBackend.OPENGL_ES) {
                RenderBackendProbe.decodeCrashRecoveryNotice(prefs.renderCrashRecoveryNotice)
            } else {
                null
            }
            if (recoveredApi != null) {
                RenderBackendProbe.buildCrashRecoveryFallback(
                    apiPreference = recoveredApi,
                    glesMajor = major,
                    glesMinor = minor,
                    vulkanCapability = capability,
                )
            } else {
                RenderBackendProbe.evaluatePreFlight(
                    requested = renderEngineBackend.value,
                    glesMajor = major,
                    glesMinor = minor,
                    filamentApiPreference = filamentGraphicsApi.value,
                    vulkanCapability = capability,
                    vulkanRuntimeFallbackLatch = RenderBackendProbe.resolveVulkanAutoFallbackLatch(prefs, app),
                )
            }
        },
    )

    /** Compact render stats HUD strip toggle on WorldScreen (Filament/GLES FPS, avatars, meshes). */
    override val showRenderStats = MutableStateFlow(prefs.showRenderStats)

    /** Effective predictive preloading policy gated on tier, battery saver, thermal, and cellular data saver. */
    override val effectivePredictivePreloading: StateFlow<Boolean> by lazy {
        ReactivePreloadingPolicy.effectivePredictivePreloadingFlow(host)
    }

    /** Reactive per-pass avatar prefetch cap derived from live [deviceTierState]. */
    override val avatarPrefetchMaxAvatars: StateFlow<Int> = ReactivePreloadingPolicy.avatarPrefetchMaxAvatarsFlow(scope, deviceTierState)

    /** Shared predictive frustum texture preloader synced by [effectivePredictivePreloading] and observed in Settings. */
    override val predictivePreloader: PredictiveTexturePreloader by lazy {
        PredictiveTexturePreloader().apply { enabled = effectivePredictivePreloading.value }
    }

    /** Session-scoped texture, geometry, and pre-packed vertex/index pool preserved across backend swaps. */
    override val sharedRenderPool = SharedRenderResourcePool().also { pool ->
        pool.configureDeviceMemory(
            totalMemBytes = _deviceHardwareProfile.value.totalRamBytes,
            isLowRamDevice = _deviceHardwareProfile.value.isLowRamDevice,
        )
        pool.applyBudgetProfile(memoryBudgetProfile)
        materials.updateCacheLimits(memoryBudgetProfile.materialCacheBytes)
    }

    /** Registry of active 3D render engines; initialized before `init` so async GPU reclassification can dispatch cache invalidation safely. */
    override val activeRenderEngineRegistry = ActiveRenderEngineRegistry()

    /** Live predictive mipmap preloading telemetry for Settings and diagnostics. */
    override val predictivePreloadTelemetry: StateFlow<PredictivePreloadTelemetry> get() = with(host) { predictivePreloader.telemetry }

    /** Live non-destructive 3D diagnostic filter (category beacons, Highlight Transparent, and visibility overrides). */
    override val renderDebugFilter = MutableStateFlow(
        prefs.loadBuildGridSettings().let { buildGrid ->
            RenderDebugFilter(
                mouselookSelfVisibility = prefs.mouselookSelfVisibility,
                renderFriendsOnly = prefs.renderFriendsOnly,
                showPropertyLines = prefs.showPropertyLines,
                showLandOwners = prefs.showLandOwners,
                banLineMode = prefs.banLineMode,
                showLightRadius = buildGrid.showLightRadius,
                showHiddenSelection = buildGrid.showHiddenSelection,
            )
        },
    )

    override fun captureLslFolderSelectionVersion(): Long = with(host) {
        lslFolders.captureLslFolderSelectionVersion()
    }

    override val latestWorldStats = MutableStateFlow(WorldStats())

    override fun scheduleOutfitAppearanceSnapshotCapture(
        folderId: UUID,
        accountScope: String,
        canonicalGridKey: String,
        delayMs: Long,
    ): Job {
        with(host) {
            val targetScope = accountScope.trim()
            val targetGridKey = canonicalGridKey.trim()
            return trackLookbookWriteJob(targetScope) { epoch ->
                if (delayMs > 0L) {
                    delay(delayMs)
                }
                if (!currentCoroutineContext().isActive) return@trackLookbookWriteJob
                if (session.state.value != ConnectionState.CONNECTED) return@trackLookbookWriteJob
                val currentScope = resolveActiveLookbookScopeOrNull()
                if (currentScope != null && (currentScope.first != targetScope || currentScope.second != targetGridKey)) {
                    return@trackLookbookWriteJob
                }
                val _ = captureOutfitAppearanceSnapshot(
                    folderId = folderId,
                    accountScope = targetScope,
                    canonicalGridKey = targetGridKey,
                    expectedEpoch = epoch,
                )
            }
        }
    }

    internal fun cancelPendingInventorySnapshotWritesForAccount(accountScope: String) {
        with(host) {
            val normalizedScope = accountScope.trim()
            if (normalizedScope.isEmpty()) return
            val jobsToCancel = synchronized(inventorySnapshotJobsLock) {
                pendingInventorySnapshotJobsByAccount.remove(normalizedScope)?.map { it.job }.orEmpty()
            }
            for (job in jobsToCancel) {
                job.cancel()
            }
        }
    }

    internal fun cancelPendingInventorySnapshotWritesForGrid(
        gridCacheKey: String,
        includeClosingSnapshots: Boolean = true,
    ) {
        with(host) {
            val safeGrid = GridCacheKey.sanitize(gridCacheKey)
            val jobsToCancel = synchronized(inventorySnapshotJobsLock) {
                val matchingScopes = pendingInventorySnapshotJobsByAccount.keys.filter { scopeKey ->
                    OfflineInventorySnapshotStore.matchesGrid(scopeKey, safeGrid)
                }
                val collected = ArrayList<Job>()
                for (scopeKey in matchingScopes) {
                    val entries = pendingInventorySnapshotJobsByAccount[scopeKey] ?: continue
                    if (includeClosingSnapshots) {
                        val _ = pendingInventorySnapshotJobsByAccount.remove(scopeKey)
                        for (entry in entries) {
                            val _ = collected.add(entry.job)
                        }
                    } else {
                        val iterator = entries.iterator()
                        while (iterator.hasNext()) {
                            val entry = iterator.next()
                            if (!entry.isClosingSnapshot) {
                                iterator.remove()
                                val _ = collected.add(entry.job)
                            }
                        }
                        if (entries.isEmpty()) {
                            val _ = pendingInventorySnapshotJobsByAccount.remove(scopeKey)
                        }
                    }
                }
                collected
            }
            for (job in jobsToCancel) {
                job.cancel()
            }
        }
    }

    internal fun cancelAllPendingInventorySnapshotWrites() {
        with(host) {
            val jobsToCancel = synchronized(inventorySnapshotJobsLock) {
                val collected = ArrayList<Job>()
                for (jobs in pendingInventorySnapshotJobsByAccount.values) {
                    for (entry in jobs) {
                        val _ = collected.add(entry.job)
                    }
                }
                pendingInventorySnapshotJobsByAccount.clear()
                collected
            }
            for (job in jobsToCancel) {
                job.cancel()
            }
        }
    }

    internal fun persistInventorySnapshotAsync(
        state: InventoryState,
        accountScope: String?,
        persistenceScope: SessionPersistenceScope? = null,
        isClosingSnapshot: Boolean = false,
    ): Job? = with(host) {
        persistInventorySnapshotGuardedAsync(
            state = state,
            accountScope = accountScope,
            persistenceScope = persistenceScope,
            isClosingSnapshot = isClosingSnapshot,
        )
    }

    /**
     * Triggers graceful [logout] for an authenticated local-network handoff release request and
     * suspends until [ViewerSession.logout] finishes (awaiting `Incoming.LogoutReply`) or
     * [timeoutMs] elapses.
     */
    override suspend fun logoutForHandoff(timeoutMs: Long): Boolean = with(host) {
        logoutForHandoffImpl(timeoutMs)
    }

    /**
     * Capture the current 3D viewport (or reuse the latest cached viewport snapshot) and encode it
     * to JPEG2000 (`.j2c`) via [SnapshotCapture] and [app.linkpoint.core.image.J2kEncoder].
     */
    override suspend fun captureAbuseReportScreenshotJ2k(maxDimension: Int): ByteArray? {
        with(host) {
            val bundle = captureFullSceneForBugReport(
                includeScene = false,
                includeSnapshot = true,
                resolveMissingNames = false,
            )
            val snap = bundle.snapshot ?: return null
            return SnapshotCapture.encodeJpegBytesToJ2c(snap.jpegBytes, maxDimension = maxDimension)?.bytes
        }
    }

    /**
     * Clear persisted recent teleport locations for the active grid and return the captured
     * `(gridKey, snapshot)` pair so callers can restore them via [restoreRecentTeleportLocations].
     */
    override fun clearRecentTeleportLocationsWithSnapshot(): Pair<String, List<TeleportHistoryEntry>> {
        with(host) {
            val activeGrid = prefs.gridKey
            val snapshot = recentTeleportLocations.value.ifEmpty {
                prefs.loadRecentTeleportLocations(activeGrid)
            }
            prefs.clearRecentTeleportLocations(activeGrid)
            recentTeleportLocations.value = emptyList()
            return activeGrid to snapshot
        }
    }

    override fun resolveLocalTextureData(localTextureId: UUID): TextureData? = with(host) {
        localTextureController.resolveLocalTextureData(localTextureId)
    }

    override fun resolveLocalTextureEntry(localTextureId: UUID): LocalTextureEntry? = with(host) {
        localTextureController.resolveLocalTextureEntry(localTextureId)
    }

    override fun readLocalTexturePngBytes(localTextureId: UUID): ByteArray? = with(host) {
        localTextureController.readLocalTexturePngBytes(localTextureId)
    }

    override fun promoteLocalTextureToUpload(localTextureId: UUID): Boolean = with(host) {
        localTextureController.promoteLocalTextureToUpload(localTextureId)
    }

    override fun completeLocalTexturePromotion(localTextureId: UUID, serverAssetId: UUID): PromotionDispatchStatus = with(host) {
        localTextureController.completeLocalTexturePromotion(localTextureId, serverAssetId)
    }

    override fun promoteLocalPbrMaterialToUpload(localMaterialId: UUID): Boolean = with(host) {
        localTextureController.promoteLocalPbrMaterialToUpload(localMaterialId)
    }

    override fun completeLocalPbrMaterialPromotion(localMaterialId: UUID, serverMaterialAssetId: UUID): List<app.linkpoint.core.image.LocalPbrFacePromotion> = with(host) {
        localTextureController.completeLocalPbrMaterialPromotion(localMaterialId, serverMaterialAssetId)
    }

    override fun hotReloadLocalTexture(
        localTextureId: UUID,
        width: Int,
        height: Int,
        rgbaBottomUp: ByteArray,
        hasAlpha: Boolean,
        pngBytes: ByteArray,
    ): LocalTextureEntry? = with(host) {
        localTextureController.hotReloadLocalTexture(
            localTextureId = localTextureId,
            width = width,
            height = height,
            rgbaBottomUp = rgbaBottomUp,
            hasAlpha = hasAlpha,
            pngBytes = pngBytes,
        )
    }

    override fun removeLocalPbrMaterial(localMaterialId: UUID) = with(host) {
        localTextureController.removeLocalPbrMaterial(localMaterialId)
    }

    override fun removeLocalTexture(localTextureId: UUID) = with(host) {
        localTextureController.removeLocalTexture(localTextureId)
    }

    override fun evictLocalTextureIds(ids: Collection<UUID>) = with(host) {
        localTextureController.evictLocalTextureIds(ids)
    }

    override fun clearSessionLocalTextureBindings() = with(host) {
        localTextureController.clearSessionLocalTextureBindings()
    }

    override fun clearAllLocalTextures() = with(host) {
        localTextureController.clearAllLocalTextures()
    }

    override fun setShadowDetail(v: Int) {
        with(host) {
            prefs.shadowDetail = v
            shadowDetail.value = prefs.shadowDetail
        }
    }

    override fun setBounceLightLevel(v: Int) {
        with(host) {
            prefs.bounceLightLevel = v
            bounceLightLevel.value = prefs.bounceLightLevel
        }
    }

    override fun onScreenCaptured() {
        with(host) {
            privacyShieldController.onScreenCaptured()
        }
    }

    override fun setAntiAliasingMode(mode: AntiAliasingMode) {
        with(host) {
            prefs.antiAliasingMode = mode
            antiAliasingMode.value = mode
        }
    }

    override fun setSsaoQuality(quality: SsaoQuality) {
        with(host) {
            prefs.ssaoQuality = quality
            ssaoQuality.value = quality
        }
    }

    override fun setSsrEnabled(enabled: Boolean) {
        with(host) {
            prefs.ssrEnabled = enabled
            ssrEnabled.value = enabled
        }
    }

    override fun setBasePresetLevel(level: Int) {
        with(host) {
            prefs.basePresetLevel = level
            basePresetLevel.value = prefs.basePresetLevel
        }
    }

    override fun setAnisotropyLevel(level: Float) {
        with(host) {
            prefs.anisotropyLevel = level
            anisotropyLevel.value = prefs.anisotropyLevel
        }
    }

    override fun setTerrainTriplanarEnabled(enabled: Boolean) {
        with(host) {
            prefs.terrainTriplanarEnabled = enabled
            terrainTriplanarEnabled.value = enabled
        }
    }

    override fun setVolumetricCloudsEnabled(enabled: Boolean) {
        with(host) {
            prefs.volumetricCloudsEnabled = enabled
            volumetricCloudsEnabled.value = enabled
        }
    }

    override fun setSoftShadowPcssEnabled(enabled: Boolean) {
        with(host) {
            prefs.softShadowPcssEnabled = enabled
            softShadowPcssEnabled.value = enabled
        }
    }

    override fun setEffectsBudgetTier(tier: EffectsBudgetTier) {
        with(host) {
            prefs.effectsBudgetTier = tier
            effectsBudgetTier.value = tier
        }
    }

    override fun setRenderAttachedLights(enabled: Boolean) {
        with(host) {
            prefs.renderAttachedLights = enabled
            renderAttachedLights.value = enabled
        }
    }

    override fun setMaxLocalLights(limit: Int) {
        with(host) {
            val clamped = RenderSettingBounds.clampMaxLocalLights(limit)
            prefs.maxLocalLights = clamped
            maxLocalLights.value = clamped
        }
    }

    override fun setPbrMaterialsEnabled(enabled: Boolean) {
        with(host) {
            prefs.pbrMaterialsEnabled = enabled
            pbrMaterialsEnabled.value = enabled
        }
    }

    override fun setLslBridgeFlightAssist(enabled: Boolean) {
        with(host) {
            prefs.lslBridgeFlightAssistEnabled = enabled
            val updated = lslBridgeConfig.value.copy(flightAssistEnabled = enabled).normalized()
            lslBridgeConfig.value = updated
            session.configureLslBridge(updated)
        }
    }

    override fun applyRenderMemoryBudget(requestedVramMb: Int) = with(host) {
        applyRenderMemoryBudgetImpl(requestedVramMb)
    }

    override fun setVramBudgetMb(mb: Int) {
        with(host) {
            prefs.vramBudgetMb = mb
            vramBudgetMb.value = prefs.vramBudgetMb
            applyRenderMemoryBudget(prefs.vramBudgetMb)
        }
    }

    override fun applyRuntimeMaxTextureDimension(dimension: Int) = with(host) {
        applyRuntimeMaxTextureDimensionImpl(dimension)
    }

    override fun applyMaxTextureDimension(dimension: Int) = with(host) {
        applyMaxTextureDimensionImpl(dimension)
    }

    override fun setMaxTextureDimension(dimension: Int) {
        with(host) {
            prefs.maxTextureDimension = dimension
            applyMaxTextureDimension(prefs.maxTextureDimension)
        }
    }

    override fun setMaxAvatarComplexity(arc: Int) {
        with(host) {
            prefs.maxAvatarComplexity = arc
            maxAvatarComplexity.value = prefs.maxAvatarComplexity
        }
    }

    override fun setMaxNonImpostorAvatars(limit: Int) {
        with(host) {
            prefs.maxNonImpostorAvatars = limit
            maxNonImpostorAvatars.value = prefs.maxNonImpostorAvatars
        }
    }

    override fun setAvatarLodFactor(factor: Float) {
        with(host) {
            prefs.avatarLodFactor = factor
            avatarLodFactor.value = prefs.avatarLodFactor
        }
    }

    override fun setAvatarPbrMaterialsMode(mode: AvatarPbrMaterialsMode) {
        with(host) {
            prefs.avatarPbrMaterialsMode = mode
            avatarPbrMaterialsMode.value = prefs.avatarPbrMaterialsMode
        }
    }

    override fun setAvatarDrawDistanceMeters(meters: Float) {
        with(host) {
            prefs.avatarDrawDistanceMeters = meters
            avatarDrawDistanceMeters.value = prefs.avatarDrawDistanceMeters
        }
    }

    override fun setMaxAttachmentsPerAvatar(limit: Int) {
        with(host) {
            prefs.maxAttachmentsPerAvatar = limit
            maxAttachmentsPerAvatar.value = prefs.maxAttachmentsPerAvatar
        }
    }

    override fun setRenderFriendsOnly(enabled: Boolean) {
        with(host) {
            prefs.renderFriendsOnly = enabled
            val effective = prefs.renderFriendsOnly
            renderFriendsOnly.value = effective
            renderDebugFilter.value = renderDebugFilter.value.copy(renderFriendsOnly = effective)
        }
    }

    override fun toggleRenderFriendsOnly() {
        with(host) {
            setRenderFriendsOnly(!renderFriendsOnly.value)
        }
    }

    /** Temporarily derender an object, avatar, texture, or sound until logout or region change. */
    override fun derenderTemporary(
        id: UUID,
        name: String,
        type: AssetBlacklistType,
    ): Boolean {
        with(host) {
            val selfId = session.selfId
            if (!AssetBlacklistStore.isValidTarget(id, selfId)) return false
            val regionName = session.region.value?.name?.takeIf { it.isNotBlank() } ?: lastKnownRegionName ?: "—"
            return assetBlacklistStore.addTemporary(
                entry = AssetBlacklistEntry(
                    id = id,
                    name = name.trim(),
                    type = type,
                    regionName = regionName,
                    timestampMs = System.currentTimeMillis(),
                ),
                selfAvatarId = selfId,
            )
        }
    }

    /** Permanently blacklist an object, avatar, texture, or sound and persist it for the active account/grid. */
    override fun derenderPermanent(
        id: UUID,
        name: String,
        type: AssetBlacklistType,
    ): Boolean {
        with(host) {
            val selfId = session.selfId
            if (!AssetBlacklistStore.isValidTarget(id, selfId)) return false
            val regionName = session.region.value?.name?.takeIf { it.isNotBlank() } ?: lastKnownRegionName ?: "—"
            val added = assetBlacklistStore.addPermanent(
                entry = AssetBlacklistEntry(
                    id = id,
                    name = name.trim(),
                    type = type,
                    regionName = regionName,
                    timestampMs = System.currentTimeMillis(),
                ),
                selfAvatarId = selfId,
            )
            if (added) {
                prefs.saveAssetBlacklist(
                    activeAccountKey(),
                    assetBlacklistStore.state.value.permanentEntries,
                    legacyActiveAccountKey(),
                )
            }
            return added
        }
    }

    /** Clear all temporary session-only derenders immediately. */
    override fun clearTemporaryDerenders(): Boolean {
        with(host) {
            val cleared = assetBlacklistStore.clearTemporary()
            griefGuard.onSessionOrRegionReset()
            return cleared
        }
    }

    /**
     * Re-inserts previously cleared temporary derenders preserving original timestamps and region
     * names without overwriting newer permanent entries or derendering the local avatar.
     */
    override fun restoreTemporaryDerenders(entries: List<AssetBlacklistEntry>): Int {
        with(host) {
            val restored = assetBlacklistStore.restoreTemporary(
                entries = entries,
                selfAvatarId = session.selfId,
            )
            if (restored > 0) {
                for (entry in entries) {
                    val _ = griefGuard.revokeSessionExempt(entry.id)
                }
            }
            return restored
        }
    }

    override fun setShadowResolutionScale(scale: Float) {
        with(host) {
            prefs.shadowResolutionScale = scale
            shadowResolutionScale.value = prefs.shadowResolutionScale
        }
    }

    override fun setLodFactor(factor: Float) {
        with(host) {
            prefs.lodFactor = factor
            lodFactor.value = prefs.lodFactor
        }
    }

    override fun setIgnoreFovZoomForLods(ignore: Boolean) {
        with(host) {
            prefs.ignoreFovZoomForLods = ignore
            ignoreFovZoomForLods.value = prefs.ignoreFovZoomForLods
        }
    }

    override fun setVSyncMode(mode: VSyncMode) {
        with(host) {
            prefs.vsyncModeKey = mode.key
            vsyncMode.value = mode
        }
    }

    override fun setFrameRateCap(cap: FrameRateCap) {
        with(host) {
            prefs.frameRateCapKey = cap.key
            _frameRateCap.value = cap
        }
    }

    override fun setGovernorDegradationPriority(priority: app.linkpoint.core.scene.GovernorDegradationPriority) {
        with(host) {
            prefs.governorDegradationPriorityKey = priority.key
            governorDegradationPriority.value = priority
        }
    }

    override fun setPredictiveTexturePreloading(enabled: Boolean) {
        with(host) {
            prefs.predictiveTexturePreloading = enabled
            predictiveTexturePreloading.value = enabled
            syncCellularDataSaverRuntime()
        }
    }

    override fun setAndroidHandoffEnabled(on: Boolean) {
        with(host) {
            prefs.androidHandoffEnabled = on
            androidHandoffEnabled.value = on
            if (!on) {
                shutdownLocalHandoffSourceServer()
            }
        }
    }

    override fun setLocalHandoffReleaseEnabled(on: Boolean) {
        with(host) {
            prefs.localHandoffReleaseEnabled = on
            localHandoffReleaseEnabled.value = on
            if (!on) {
                shutdownLocalHandoffSourceServer()
            }
        }
    }

    override fun shutdownLocalHandoffSourceServer() {
        with(host) {
            val toClose = synchronized(handoffServerLock) {
                val current = activeLocalHandoffServer
                activeLocalHandoffServer = null
                current
            }
            toClose?.shutdown()
        }
    }

    /**
     * Builds the non-PII [HandoffPayload] snapshot for Android 17 `onHandoffActivityDataRequested`.
     * When [includeLocalRelease] and [localHandoffReleaseEnabled] are both true and a session is
     * currently connected, starts (or reuses) a short-lived 60-second [LocalHandoffSourceServer]
     * advertising a single-use release nonce over NsdManager.
     */
    override fun buildHandoffPayload(includeLocalRelease: Boolean): HandoffPayload? {
        with(host) {
            if (!androidHandoffEnabled.value || isGuestHandoffActive) return null
            val regionName = session.region.value?.name?.takeIf { it.isNotBlank() }
                ?: lastKnownRegionName?.takeIf { it.isNotBlank() }
            val pos = session.agentPosition.value
            val x = kotlin.math.round(pos?.x ?: 128f).toInt().coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY)
            val y = kotlin.math.round(pos?.y ?: 128f).toInt().coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY)
            val z = kotlin.math.round(pos?.z ?: 25f).toInt().coerceIn(SlurlParser.MIN_Z, SlurlParser.MAX_Z)
            val gridKey = resolveHandoffGridKey()
            val token = if (includeLocalRelease &&
                localHandoffReleaseEnabled.value &&
                session.state.value == ConnectionState.CONNECTED
            ) {
                ensureLocalHandoffToken()
            } else {
                null
            }
            return HandoffPayload(
                tab = activeAppTab.value,
                moreScreen = activeMoreSubscreen.value,
                gridKey = gridKey,
                regionName = regionName,
                x = x,
                y = y,
                z = z,
                localServiceId = token?.serviceId,
                localNonce = token?.nonce,
                localCertPin = token?.certPin,
            )
        }
    }

    private fun ensureLocalHandoffToken() = with(host) {
        synchronized(handoffServerLock) {
            val existing = activeLocalHandoffServer?.activeToken(minRemainingMs = 15_000L)
            if (existing != null) {
                existing
            } else {
                activeLocalHandoffServer?.shutdown()
                val bindAddress = LocalHandoffSourceServer.resolvePrivateLanIpv4Address()
                if (bindAddress == null) {
                    activeLocalHandoffServer = null
                    null
                } else {
                    val server = LocalHandoffSourceServer(
                        advertiser = AndroidNsdHandoffAdvertiser(app),
                        onReleaseRequested = { logoutForHandoff() },
                        bindAddress = bindAddress,
                    )
                    activeLocalHandoffServer = server
                    runCatching { server.start() }.getOrElse {
                        server.shutdown()
                        if (activeLocalHandoffServer === server) {
                            activeLocalHandoffServer = null
                        }
                        null
                    }
                }
            }
        }
    }

    /**
     * Restores navigation state and preloads login destination / local release token received from
     * an Android 17 Handoff launch intent.
     */
    override fun handleIncomingHandoff(payload: HandoffPayload) {
        with(host) {
            if (isGuestHandoffActive) return
            bugReporter.recordBreadcrumb(
                "handoff",
                "Received handoff intent (tab=${payload.tab}, hasRegion=${payload.regionName != null}, hasLocalToken=${payload.hasLocalReleaseToken})",
            )
            requestAppNavigation(
                tab = payload.tab,
                moreScreen = payload.moreScreen,
                clearMoreScreen = payload.moreScreen == null,
            )
            val destination = payload.toSlurlDestination()
            val connected = session.state.value != ConnectionState.DISCONNECTED
            if (!connected) {
                val matchedGrid = payload.gridKey?.takeIf { it.isNotBlank() }?.let { key ->
                    val known = Grid.ALL.any { it.key == key } || customGrids.value.any { it.key == key }
                    if (known) key else null
                }
                if (matchedGrid != null) {
                    retainedGrid = null
                    selectActiveGrid(matchedGrid)
                }
                if (destination != null) {
                    prefs.startLocation = destination.toStartLocationUri()
                    pendingLoginDestination.value = destination
                }
                _pendingHandoffSession.value = PendingHandoffSession(
                    tab = payload.tab,
                    moreScreen = payload.moreScreen,
                    gridKey = matchedGrid ?: payload.gridKey,
                    regionName = destination?.region,
                    localServiceId = payload.localServiceId,
                    localNonce = payload.localNonce,
                    localCertPin = payload.localCertPin,
                )
            } else if (destination != null) {
                val currentRegion = session.region.value?.name
                if (currentRegion == null || !currentRegion.equals(destination.region, ignoreCase = true)) {
                    pendingTeleportPrompt.value = destination
                }
            }
        }
    }

    override fun setKeywordAlertsHighlightStyle(style: KeywordHighlightStyle) {
        with(host) {
            prefs.setKeywordAlertsHighlightStyleForAccount(activeAccountKey(), style)
            keywordAlertConfig.update { it.copy(highlightStyle = style) }
        }
    }

    override fun updateLatestWorldStats(stats: WorldStats) {
        with(host) {
            latestWorldStats.value = stats
        }
    }

    override fun setAuroraBloomStrength(strength: Float) {
        with(host) {
            if (rlvaEnabled.value && !session.rlva.canSetEnvironment()) return
            val clamped = strength.coerceIn(0f, 1.5f)
            prefs.auroraBloomStrength = clamped
            auroraSettings.update { it.copy(bloomStrength = clamped).normalized() }
        }
    }

    /**
     * Record that a Filament engine attempt is starting, synchronously, so a
     * native crash during engine creation is detected at next launch and either
     * steps Vulkan down to Filament OpenGL ES with a fallback latch or
     * auto-reverts to Lumiya GLES (see [interruptedRenderAttemptApi]).
     */
    override fun beginRenderAttempt(resolvedApi: FilamentBackendApi?) {
        with(host) {
            if (renderEngineBackend.value == RenderEngineBackend.FILAMENT) {
                prefs.renderAttemptMarker = RenderBackendProbe.encodeRenderAttemptMarker(
                    apiPreference = filamentGraphicsApi.value,
                    resolvedApi = resolvedApi,
                )
            }
        }
    }

    /** Clear the render-attempt marker once any engine is ready (success or fallback). */
    override fun completeRenderAttempt() {
        with(host) {
            if (prefs.renderAttemptMarker.isNotEmpty()) {
                prefs.renderAttemptMarker = ""
            }
        }
    }

    override fun setRenderEngineBackend(backend: RenderEngineBackend) {
        with(host) {
            if (backend != RenderEngineBackend.FILAMENT) {
                completeRenderAttempt()
            }
            if (prefs.renderCrashRecoveryNotice.isNotEmpty()) {
                prefs.renderCrashRecoveryNotice = ""
            }
            prefs.renderEngineBackendKey = backend.key
            renderEngineBackend.value = backend
            val cur = renderBackendStatus.value
            renderBackendStatus.value = RenderBackendProbe.evaluatePreFlight(
                requested = backend,
                glesMajor = cur.detectedGlesMajor,
                glesMinor = cur.detectedGlesMinor,
                filamentApiPreference = filamentGraphicsApi.value,
                vulkanCapability = cur.vulkanCapability,
                vulkanRuntimeFallbackLatch = RenderBackendProbe.resolveVulkanAutoFallbackLatch(prefs, app),
            )
        }
    }

    override fun setFilamentGraphicsApi(api: FilamentGraphicsApi) {
        with(host) {
            if (prefs.renderCrashRecoveryNotice.isNotEmpty()) {
                prefs.renderCrashRecoveryNotice = ""
            }
            prefs.filamentGraphicsApiKey = api.key
            filamentGraphicsApi.value = api
            val cur = renderBackendStatus.value
            renderBackendStatus.value = RenderBackendProbe.evaluatePreFlight(
                requested = renderEngineBackend.value,
                glesMajor = cur.detectedGlesMajor,
                glesMinor = cur.detectedGlesMinor,
                filamentApiPreference = api,
                vulkanCapability = cur.vulkanCapability,
                vulkanRuntimeFallbackLatch = RenderBackendProbe.resolveVulkanAutoFallbackLatch(prefs, app),
            )
        }
    }

    override fun updateRenderBackendStatus(status: RenderBackendStatus) {
        with(host) {
            renderBackendStatus.update { current ->
                RenderBackendProbe.mergeRenderBackendStatus(
                    current = current,
                    incoming = status,
                )
            }
        }
    }

    override fun refreshRenderBackendCapabilityAsync(): kotlinx.coroutines.Job = with(host) {
        scope.launch(
            renderBackendProbeDispatcher,
        ) {
            try {
                refreshRenderBackendCapability()
            } catch (t: CancellationException) {
                throw t
            } catch (t: Throwable) {
                runtime.renderBackendProbeFailure = t
                throw t
            }
        }
    }

    private fun refreshRenderBackendCapability() {
        with(host) {
            val (major, minor) = RenderBackendProbe.detectDeviceGlEsVersion(app)
            val vulkanCapability = RenderBackendProbe.detectDeviceVulkanCapability(
                context = app,
                allowEglProbe = true,
                prefs = prefs,
            )
            renderBackendStatus.update { current ->
                RenderBackendProbe.mergeAsyncCapabilityRefresh(
                    current = current,
                    requestedBackend = renderEngineBackend.value,
                    filamentApiPreference = filamentGraphicsApi.value,
                    glesMajor = major,
                    glesMinor = minor,
                    vulkanCapability = vulkanCapability,
                    vulkanRuntimeFallbackLatch = RenderBackendProbe.resolveVulkanAutoFallbackLatch(prefs, app),
                )
            }
            val probedRenderer = vulkanCapability.gpuRenderer.trim()
            val updatedProfile = _deviceHardwareProfile.updateAndGet { current ->
                current.copy(
                    glesMajor = if (major > 0) major else current.glesMajor,
                    glesMinor = if (major > 0) minor else current.glesMinor,
                    vulkanSupported = vulkanCapability.supported || current.vulkanSupported,
                    vulkanMajor = if (vulkanCapability.major > 0) vulkanCapability.major else current.vulkanMajor,
                    vulkanMinor = if (vulkanCapability.minor > 0) vulkanCapability.minor else current.vulkanMinor,
                    gpuRenderer = probedRenderer.ifBlank { current.gpuRenderer },
                )
            }
            if (probedRenderer.isNotBlank()) {
                val resolvedTier = classifyDeviceTier(updatedProfile)
                if (resolvedTier != deviceTier) {
                    applyRuntimeDeviceTierReclassification(resolvedTier, updatedProfile)
                }
            }
        }
    }

    override fun dismissRenderFallbackNotice() {
        with(host) {
            val cur = renderBackendStatus.value
            if (!cur.noticeDismissed) {
                renderBackendStatus.value = cur.copy(noticeDismissed = true)
            }
        }
    }

    /**
     * Dismiss the fallback or crash-recovery notice from Graphics Settings, clearing any
     * persisted crash-recovery revert notice so it does not reappear after restart/reboot.
     */
    override fun dismissPersistedRenderFallbackNotice() = with(host) {
        dismissPersistedRenderFallbackNoticeImpl()
    }

    /**
     * Explicitly retry Filament / Vulkan from Graphics Settings: clears any persisted
     * crash-recovery revert notice and any per-fingerprint Vulkan Auto-mode crash latch,
     * restores Filament (and the interrupted API preference when recovering from crash-revert),
     * re-evaluates pre-flight status, and increments [renderEngineRetryNonce].
     */
    override fun retryFilamentOrVulkanRenderer() = with(host) {
        retryFilamentOrVulkanRendererImpl()
    }

    override val graphicsQualitySnapshot: StateFlow<GraphicsQualitySnapshot> by lazy {
        with(host) {
            createGraphicsQualitySnapshotFlow()
        }
    }

    override fun currentGraphicsSnapshot(): GraphicsQualitySnapshot = with(host) {
        currentGraphicsSnapshotImpl()
    }

    override fun applyGraphicsSnapshot(
        snapshot: GraphicsQualitySnapshot,
        scope: GraphicsPresetApplyScope,
    ) = with(host) {
        applyGraphicsSnapshotImpl(snapshot, scope = scope)
    }

    override fun updateRenderDebugFilter(transform: (RenderDebugFilter) -> RenderDebugFilter) {
        with(host) {
            renderDebugFilter.value = transform(renderDebugFilter.value)
        }
    }

    override fun setHighlightTransparent(enabled: Boolean) {
        with(host) {
            renderDebugFilter.value = renderDebugFilter.value.copy(highlightTransparent = enabled)
        }
    }

    override fun setShowRenderStats(enabled: Boolean) {
        with(host) {
            prefs.showRenderStats = enabled
            showRenderStats.value = enabled
            _hudClusterVisibility.update { it.copy(showRenderStats = enabled) }
            bugReporter.recordBreadcrumb("settings", "Render stats HUD ${if (enabled) "shown" else "hidden"}")
        }
    }

    /**
     * Scans all currently loaded 3D meshes, sculpts, and scene objects for reversed normals,
     * inverted UV coordinates, and negative scaling issues.
     */
    override fun scanLoaded3DMeshes(
        includePrimsAndAvatar: Boolean,
        isCancelled: () -> Boolean,
    ): SceneMeshScanSummary {
        with(host) {
            if (isCancelled()) throw CancellationException("Mesh asset scan cancelled")
            val propsByUuid = session.objectProperties.value
            val sceneObjects = session.scene.snapshot()
            val namesByLocalId = HashMap<Long, String>()
            for (obj in sceneObjects) {
                if (isCancelled()) throw CancellationException("Mesh asset scan cancelled")
                val name = obj.fullId?.let { propsByUuid[it]?.name }?.takeIf { it.isNotBlank() }
                if (name != null) {
                    namesByLocalId[obj.localId] = name
                }
            }
            val constrained = deviceTier == DeviceTier.CONSTRAINED
            val summary = MeshAssetDiagnostics.scanSceneAndLoadedAssets(
                scene = session.scene,
                meshFetcher = meshes,
                sculptFetcher = sculpts,
                objectNames = namesByLocalId,
                includePrimsAndAvatar = includePrimsAndAvatar,
                sceneObjects = sceneObjects,
                maxPrimScans = if (constrained) MESH_SCAN_MAX_PRIMS_CONSTRAINED else Int.MAX_VALUE,
                maxReports = if (constrained) MESH_SCAN_MAX_REPORTS_CONSTRAINED else Int.MAX_VALUE,
                isCancelled = isCancelled,
            )
            bugReporter.recordBreadcrumb(
                "mesh_scan",
                "Scanned ${summary.totalAssetsScanned} 3D assets: ${summary.flaggedCount} flagged " +
                    "(revNormals=${summary.reversedNormalsCount}, invUV=${summary.invertedUvsCount}, negScale=${summary.negativeScalingCount})",
            )
            return summary
        }
    }

    /** Live hook registered by [WorldScreen] while mounted to capture the active Filament scene + SurfaceView snapshot. */
    @Volatile
    override var activeWorldCaptureHook: (suspend (includeScene: Boolean, includeSnapshot: Boolean, resolveMissingNames: Boolean) -> CapturedWorldSceneBundle?)? = null

    /** Most recently captured live viewport snapshot from Phototools or 3D Diagnostics, reusable across tabs. */
    override val lastCapturedSnapshot = MutableStateFlow<CapturedSnapshot?>(null)

    override fun updateCachedViewportSnapshot(snapshot: CapturedSnapshot?) {
        with(host) {
            if (snapshot != null) {
                lastCapturedSnapshot.value = snapshot
            }
        }
    }

    /**
     * Captures the full 3D scene report (every object/avatar/attachment/shader/filter in the active
     * region) and, if requested, the current 2D viewport snapshot for inclusion in a bug report.
     * Falls back gracefully to [session.scene] when called from `More -> Diagnostics` while logged in.
     */
    override suspend fun captureFullSceneForBugReport(
        includeScene: Boolean,
        includeSnapshot: Boolean,
        resolveMissingNames: Boolean,
        snapshotOverride: CapturedSnapshot?,
    ): CapturedWorldSceneBundle = with(host) {
        captureFullSceneForBugReportImpl(
            includeScene = includeScene,
            includeSnapshot = includeSnapshot,
            resolveMissingNames = resolveMissingNames,
            snapshotOverride = snapshotOverride,
        )
    }

    /** Compute an on-demand snapshot of texture, mesh, material, and sculpt cache/HTTP/decode telemetry. */
    override fun assetPipelineTelemetrySnapshot(): AssetPipelineTelemetry = with(host) {
        assetPipelineTelemetrySnapshotImpl()
    }

    /** Compute an immutable snapshot of nearby and self Avatar Rendering Cost (ARC) telemetry. */
    override fun avatarComplexitySummarySnapshot(): AvatarComplexitySummary? = with(host) {
        avatarComplexitySummarySnapshotImpl()
    }

    /** Compute an on-demand snapshot of shared texture streamer queue depth and GPU staging counts. */
    override fun textureStreamerTelemetrySnapshot(): TextureStreamerTelemetry = with(host) {
        textureStreamerTelemetrySnapshotImpl()
    }

    /** Compute an on-demand snapshot of UDP circuit bandwidth, loss, and EventQueue poll latency. */
    override fun networkTelemetrySnapshot(): NetworkTelemetry? = with(host) {
        session.networkTelemetrySnapshot()
    }

    override fun registerActiveRenderEngine(engine: WorldRenderEngine) = with(host) {
        registerActiveRenderEngineImpl(engine)
    }

    override fun registerActiveRenderEngine(engine: RenderMemoryTrimmable) = with(host) {
        registerActiveRenderEngineImpl(engine)
    }

    /**
     * Proactively trims currently registered host renderers (such as a parked `WorldRenderer` or
     * paused `OfflineBuildStudioRenderer`) before an overlapping overlay engine constructs its own
     * native Filament `Engine`.
     *
     * Dispatches only to registered renderers via [activeRenderEngineRegistry]; does not destroy
     * parked host engines, clear on-disk [caches], or trim [exclude].
     */
    internal fun prepareForOverlayRenderEngine(
        deviceTier: DeviceTier,
        profile: MemoryBudgetProfile,
        exclude: RenderMemoryTrimmable?,
    ): Boolean = with(host) {
        prepareForOverlayRenderEngineImpl(
            deviceTier = deviceTier,
            profile = profile,
            exclude = exclude,
        )
    }

    override fun unregisterActiveRenderEngine(engine: WorldRenderEngine) {
        with(host) {
            activeRenderEngineRegistry.unregister(engine)
        }
    }

    override fun unregisterActiveRenderEngine(engine: RenderMemoryTrimmable) {
        with(host) {
            activeRenderEngineRegistry.unregister(engine)
        }
    }

    /** Returns the active mounted [WorldRenderEngine] if any, for live diagnostics capture. */
    override fun currentActiveWorldRenderEngine(): WorldRenderEngine? = with(host) {
        _activeWorldRenderEngine.value ?: activeRenderEngineRegistry.currentWorldRenderEngine()
    }

    override fun setShowHudInSnapshot(show: Boolean) {
        with(host) {
            if (_showHudInSnapshot.value == show) return
            prefs.showHudInSnapshot = show
            _showHudInSnapshot.value = show
        }
    }

    override fun setShowUiInSnapshot(show: Boolean) {
        with(host) {
            if (_showUiInSnapshot.value == show) return
            prefs.showUiInSnapshot = show
            _showUiInSnapshot.value = show
        }
    }

    /**
     * Captures the local avatar's current shape parameters, Bakes on Mesh textures, and worn
     * non-HUD attachments from [session.scene] and persists them for [folderId] under the active
     * canonical account scope so the offline 3D dressing room can reconstruct this outfit later.
     */
    override fun captureOutfitAppearanceSnapshot(
        folderId: UUID,
        accountScope: String?,
        canonicalGridKey: String?,
        expectedEpoch: OutfitLookbookStore.WriteEpoch?,
    ): Boolean = with(host) {
        captureOutfitAppearanceSnapshotImpl(folderId, accountScope, canonicalGridKey, expectedEpoch)
    }

    /**
     * Captures a downscaled (`<= 256x320`) candidate outfit thumbnail bitmap from the live 3D
     * viewport hook if active, falling back to [lastCapturedSnapshot].
     */
    override suspend fun captureOutfitCandidateBitmap(): android.graphics.Bitmap? = with(host) {
        captureOutfitCandidateBitmapImpl()
    }

    /** Surface a reversible completion notice after filing or trashing try-on folders. */
    override fun reportTryOnHandoffResult(
        demoName: String,
        folderIds: List<UUID>,
        summary: UiText,
        undoCommand: InventoryUndoCommand?,
        errorMessage: UiText?,
    ) = with(host) {
        reportTryOnHandoffResultImpl(demoName, folderIds, summary, undoCommand, errorMessage)
    }

    /** Keep the active try-on handoff open and surface an error notice. */
    override fun reportTryOnHandoffError(errorMessage: UiText) = with(host) {
        reportTryOnHandoffErrorImpl(errorMessage)
    }

    /** Dismiss any post-session filing or trash-demo handoff prompt. */
    override fun dismissTryOnHandoff() = with(host) {
        dismissTryOnHandoffImpl()
    }
}
