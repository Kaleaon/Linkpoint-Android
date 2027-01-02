package app.linkpoint.viewer

import android.graphics.Bitmap
import app.linkpoint.core.diagnostics.AssetPipelineTelemetry
import app.linkpoint.core.diagnostics.AvatarComplexitySummary
import app.linkpoint.core.diagnostics.NetworkTelemetry
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.diagnostics.SceneMeshScanSummary
import app.linkpoint.core.diagnostics.TextureStreamerTelemetry
import app.linkpoint.core.image.LocalTextureEntry
import app.linkpoint.core.image.PromotionDispatchStatus
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.model.LandResourcesReport
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.scene.AssetBlacklistEntry
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.core.scene.LegacyMaterialFetcher
import app.linkpoint.core.scene.MaterialFetcher
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.ParcelBudgetMetric
import app.linkpoint.core.scene.PredictivePreloadTelemetry
import app.linkpoint.core.scene.PredictiveTexturePreloader
import app.linkpoint.viewer.ViewerHost.CapturedWorldSceneBundle
import app.linkpoint.viewer.ViewerHost.MemoryTrimEvent
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.handoff.HandoffPayload
import app.linkpoint.viewer.handoff.PendingHandoffSession
import app.linkpoint.viewer.ui.InventoryUndoCommand
import app.linkpoint.viewer.ui.UiText
import app.linkpoint.viewer.world.ActiveRenderEngineRegistry
import app.linkpoint.viewer.world.AntiAliasingMode
import app.linkpoint.viewer.world.AvatarPbrMaterialsMode
import app.linkpoint.viewer.world.CapturedSnapshot
import app.linkpoint.viewer.world.EffectsBudgetTier
import app.linkpoint.viewer.world.FilamentBackendApi
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.GraphicsPresetApplyScope
import app.linkpoint.viewer.world.GraphicsQualitySnapshot
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.RenderMemoryTrimmable
import app.linkpoint.viewer.world.SsaoQuality
import app.linkpoint.viewer.world.VSyncMode
import app.linkpoint.viewer.world.WorldRenderEngine
import app.linkpoint.viewer.world.WorldStats
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
    val virtualTourStore: app.linkpoint.viewer.data.VirtualTourStore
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
    fun clearParcelLandResourcesReport()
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
    data class CapturedAbuseScreenshot(
        val j2kBytes: ByteArray,
        val thumbnailJpegBytes: ByteArray? = null,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is CapturedAbuseScreenshot) return false
            return j2kBytes.contentEquals(other.j2kBytes) &&
                (
                    (thumbnailJpegBytes == null && other.thumbnailJpegBytes == null) ||
                        (thumbnailJpegBytes != null && other.thumbnailJpegBytes != null && thumbnailJpegBytes.contentEquals(other.thumbnailJpegBytes))
                    )
        }

        override fun hashCode(): Int {
            var result = j2kBytes.contentHashCode()
            result = 31 * result + (thumbnailJpegBytes?.contentHashCode() ?: 0)
            return result
        }
    }

    suspend fun captureAbuseReportScreenshotBundle(maxDimension: Int = 512): CapturedAbuseScreenshot?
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
