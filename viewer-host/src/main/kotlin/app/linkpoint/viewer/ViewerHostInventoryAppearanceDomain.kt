package app.linkpoint.viewer

import android.graphics.Bitmap
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.cancelAllGesturePlayback
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.diagnostics.RenderMetadataOverlay
import app.linkpoint.core.inventory.BrokenLinkScope
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarPoseState
import app.linkpoint.core.scene.GriefGuardIncident
import app.linkpoint.core.scene.MultiAvatarPoseState
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.tools.AoProfile
import app.linkpoint.core.tools.AoSitOverrideMode
import app.linkpoint.core.tools.AoSlot
import app.linkpoint.core.tools.AoStepDirection
import app.linkpoint.core.tools.ClientAoController
import app.linkpoint.core.tools.LslBridgeStatusSnapshot
import app.linkpoint.core.tools.PoseStandController
import app.linkpoint.core.tools.PoseStandStance
import app.linkpoint.core.tools.PoseStandState
import app.linkpoint.core.tools.RlvaCommandCategory
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.core.tools.RlvaOwnerVerificationMode
import app.linkpoint.core.tools.RlvaTrustPolicy
import app.linkpoint.viewer.ViewerHost.AbuseReportTarget
import app.linkpoint.viewer.ViewerHost.InventoryShareFeedback
import app.linkpoint.viewer.ViewerHost.InventoryShareTarget
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.ui.AppearanceBomPreviewCoordinator
import app.linkpoint.viewer.ui.InventoryClipboardItem
import app.linkpoint.viewer.ui.InventoryMultiPaneCoordinator
import app.linkpoint.viewer.ui.InventoryNavigationController
import app.linkpoint.viewer.ui.InventoryNavigationHistoryState
import app.linkpoint.viewer.ui.InventoryUndoCoordinator
import app.linkpoint.viewer.ui.LinkManagerLaunchRequest
import app.linkpoint.viewer.ui.LinkManagerTab
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID

interface ViewerHostInventoryAppearanceDomain {
    fun setGesturesEnabled(enabled: Boolean)
    var activeBulkUploadSpoolDirPath: String?
    var activeBulkUploadBatchDirPath: String?
    val appearanceBomPreview: AppearanceBomPreviewCoordinator
    val scriptDebugClearOnClose: MutableStateFlow<Boolean>
    fun setScriptDebugClearOnClose(enabled: Boolean)
    val outfitLookbookStore: app.linkpoint.viewer.data.OutfitLookbookStore
    val attachmentFitPresetStore: app.linkpoint.viewer.data.AttachmentFitPresetStore
    val pinnedOutfitIds: MutableStateFlow<Set<UUID>>
    val outfitTagsByFolder: MutableStateFlow<Map<UUID, List<app.linkpoint.viewer.data.OutfitTag>>>
    val outfitColorsByFolder: MutableStateFlow<Map<UUID, List<Int>>>
    val outfitThumbnailRevision: MutableStateFlow<Long>
    val aoProfile: MutableStateFlow<AoProfile>
    val poseStandState: StateFlow<PoseStandState>
    val tryOnSession: StateFlow<TryOnSessionState?>
    val crowdDietState: StateFlow<CrowdDietSessionState>
    val unpackProgress: StateFlow<UnpackProgressState>
    val activeAssetUpload: StateFlow<BackgroundTaskLiveUpdateState.AssetUpload?>
    fun reportAssetUploadQuoteState(
        quoteState: app.linkpoint.viewer.ui.UploadQuoteState,
        stage: AssetUploadLiveUpdateStage = AssetUploadLiveUpdateStage.UPLOADING,
    )
    val rlvaEnabled: MutableStateFlow<Boolean>
    val lslBridgeConfig: MutableStateFlow<app.linkpoint.core.tools.LslBridgeConfig>
    val lslBridgeStatus: StateFlow<LslBridgeStatusSnapshot>
    val rlvaOwnerVerificationMode: MutableStateFlow<RlvaOwnerVerificationMode>
    val rlvaTrustedOwners: MutableStateFlow<Set<UUID>>
    val rlvaTrustPolicy: MutableStateFlow<RlvaTrustPolicy>
    val gpuSkinningEnabled: MutableStateFlow<Boolean>
    val localAttachmentObjectProperties: Flow<Map<UUID, ObjectPropertiesInfo>>
    val inventoryShareTarget: MutableStateFlow<InventoryShareTarget?>
    val inventoryShareFeedback: MutableStateFlow<InventoryShareFeedback?>
    val abuseReportTarget: MutableStateFlow<AbuseReportTarget?>
    val avatarPoseState: MutableStateFlow<AvatarPoseState>
    val multiAvatarPoseState: MutableStateFlow<MultiAvatarPoseState>
    val buildShapeClipboard: MutableStateFlow<BuildShapeClipboard>
    val lslPreprocessorConfig: StateFlow<app.linkpoint.core.lsl.LslPreprocessorConfig>
    val scriptEditorFontSizeSp: StateFlow<Int>
    fun setScriptEditorFontSizeSp(sizeSp: Int)
    fun updateLslPreprocessorConfig(
        transform: (app.linkpoint.core.lsl.LslPreprocessorConfig) -> app.linkpoint.core.lsl.LslPreprocessorConfig,
    )
    fun clearLslLocalIncludeFolder(): Result<Unit>
    val inventoryClipboard: MutableStateFlow<List<InventoryClipboardItem>>
    val inventoryNavigation: InventoryNavigationController
    val inventoryNavigationHistory: MutableStateFlow<InventoryNavigationHistoryState>
    val inventoryUndoCoordinator: InventoryUndoCoordinator
    val inventoryPaneCoordinator: InventoryMultiPaneCoordinator
    val pendingInventoryReveal: MutableStateFlow<PendingInventoryRevealRequest?>
    fun retryActiveRecovery()
    fun trackLookbookWriteJob(
        accountScope: String,
        block: suspend (OutfitLookbookStore.WriteEpoch) -> Unit,
    ): Job
    fun openInventorySharePicker(
        recipientId: UUID,
        recipientName: String,
        initialFolderId: UUID? = null,
        matchedListingFolderIds: List<UUID> = emptyList(),
    )
    fun dismissInventorySharePicker()
    fun reportInventoryShareFeedback(
        recipientId: UUID,
        message: String,
        isError: Boolean = false,
    )
    fun dismissAbuseReport()
    fun handleScriptTeleportRequest(request: app.linkpoint.core.model.ScriptTeleportRequestEvent)
    fun handleExternalSlurl(rawUri: String): Boolean
    fun applyLocalBomOverride(
        bakedSlot: Int,
        localTextureId: UUID,
    ): Boolean
    fun clearLocalBomOverride(bakedSlot: Int): Boolean
    fun routePendingShareToNotecard()
    fun openNewInventoryWindow(): String?
    fun closeAllInventoryWindows()
    fun setRlvaEnabled(on: Boolean)
    fun setLslBridgeEnabled(enabled: Boolean)
    fun setLslBridgeMoveLock(enabled: Boolean)
    fun setLslBridgeMoveLockAutoRelease(enabled: Boolean)
    fun reconnectLslBridge(): Boolean
    fun setRlvaOwnerVerificationMode(mode: RlvaOwnerVerificationMode)
    fun addRlvaTrustedOwner(ownerId: UUID): Boolean
    fun removeRlvaTrustedOwner(ownerId: UUID)
    fun setRlvaTrustPolicy(policy: RlvaTrustPolicy)
    fun setRlvaCategoryAllowed(category: RlvaCommandCategory, allowed: Boolean)
    fun trustRlvaOwnerFromLog(ownerId: UUID): Boolean
    fun releaseRlvaObject(objectId: UUID)
    fun clearAllRlvaRestrictions()
    fun clearRlvaAuditLog()
    suspend fun restoreCrowdDietOutfit(): app.linkpoint.core.TryOnRevertResult
    fun openAbuseReportForIncident(incident: GriefGuardIncident)
    fun setGpuSkinningEnabled(on: Boolean)
    val pendingOpenLinkManager: MutableStateFlow<LinkManagerLaunchRequest?>
    fun openLinkManagerBrokenLinks(scope: BrokenLinkScope = BrokenLinkScope.MY_OUTFITS)
    fun consumePendingOpenLinkManager(): LinkManagerLaunchRequest?
    fun activeScriptDialogAccountScope(): String
    fun requestInventoryReveal(
        itemId: UUID,
        fallbackName: String? = null,
        isFolder: Boolean = false,
        followLinks: Boolean = true,
    )
    fun consumeInventoryReveal(requestId: Long)
    fun setShowPhysicsShapes(enabled: Boolean)
    fun setShowObjectUpdates(enabled: Boolean)
    fun setRenderMetadataOverlayEnabled(
        overlay: app.linkpoint.core.diagnostics.RenderMetadataOverlay,
        enabled: Boolean,
    )
    fun setRenderMetadataRangeMeters(rangeMeters: Float)
    fun syncUserProtectedFoldersFromPrefs()
    fun setFolderProtected(folderId: UUID, protected: Boolean): Boolean
    fun togglePinnedOutfit(folderId: UUID): Boolean
    fun saveOutfitTags(
        folderId: UUID,
        tags: List<OutfitTag>,
        fallbackName: String? = null,
    )
    fun updateOutfitDominantColorsInMemory(
        folderId: UUID,
        colors: List<Int>,
    )
    fun saveOutfitThumbnail(
        folderId: UUID,
        bitmap: android.graphics.Bitmap,
        overriddenRemoteAssetId: UUID? = null,
    ): Boolean
    fun saveSyncedOutfitThumbnail(
        folderId: UUID,
        assetId: UUID,
        bitmap: android.graphics.Bitmap,
    ): Boolean
    fun deleteOutfitThumbnail(folderId: UUID): Boolean
    fun deleteOutfitLookbookEntry(folderId: UUID)
    suspend fun deleteOutfitLookbookEntriesAsync(folderIds: Collection<UUID>)
    fun setAoEnabled(enabled: Boolean)
    fun setPoseStandEnabled(enabled: Boolean)
    fun togglePoseStand()
    fun selectPoseStandStance(stance: PoseStandStance)
    fun setPoseStandAutoStand(enabled: Boolean)
    fun onBodyShapeStudioOpened()
    fun onBodyShapeStudioClosed()
    fun refreshAttachmentsForRecovery(): app.linkpoint.core.AvatarHealthActionResult
    fun forceAppearanceUpdateForRecovery(): app.linkpoint.core.AvatarHealthActionResult
    fun fullAvatarResetForRecovery(onResetSkeleton: () -> Unit): app.linkpoint.core.AvatarHealthActionResult
    suspend fun runCharacterTestForRecovery(
        gender: app.linkpoint.core.model.CharacterTestGender,
        saveBackup: Boolean = true,
        onResetSkeleton: () -> Unit = {},
    ): app.linkpoint.core.AvatarHealthActionResult
    fun selectAoSet(setId: String)
    fun createAoSet(name: String)
    fun renameAoSet(setId: String, newName: String)
    fun deleteAoSet(setId: String)
    fun updateAoSetOptions(
        setId: String,
        standCycleSeconds: Int? = null,
        randomizeStands: Boolean? = null,
        sitOverrideMode: AoSitOverrideMode? = null,
        yieldToHudAo: Boolean? = null,
        mouselookStandDisable: Boolean? = null,
    )
    fun updateAoSlotConfig(
        setId: String,
        slot: AoSlot,
        cycleEnabled: Boolean? = null,
        randomize: Boolean? = null,
        cycleSeconds: Int? = null,
    )
    fun stepAoSlotNow(direction: AoStepDirection)
    fun selectedAoIndexForSlot(slot: AoSlot): Int
    fun dismissUnpackProgress()
    fun takeUnpackedBox(expected: UnpackProgressState.Unconfirmed)
    fun deleteUnpackedBox(expected: UnpackProgressState.Unconfirmed)
    fun unpackBoxItem(
        item: InventoryItem,
        alsoTryOn: Boolean = false,
    )
    fun unpackRezzedObject(
        obj: SimObject,
        displayName: String? = null,
        alsoWear: Boolean = false,
        tryOn: Boolean = false,
    )
    suspend fun tryOnOutfitFolderResult(
        folderId: UUID,
        demoName: String,
        replace: Boolean = false,
    ): OutfitActionResult
    fun refreshTryOnDiff()
    suspend fun revertTryOnSession(): app.linkpoint.core.TryOnRevertResult
    suspend fun toggleTryOnAttachmentDiff(
        entry: app.linkpoint.core.TryOnAttachmentDiffEntry,
    ): OutfitActionResult
    suspend fun copyTaskItemToInventory(
        obj: SimObject,
        item: TaskInventoryItem,
    ): TaskItemCopyResult
}

internal class ViewerHostInventoryAppearanceDomainImpl(
    private val runtime: ViewerHostRuntime,
) : ViewerHostInventoryAppearanceDomain {
    private val host: ViewerHost get() = runtime.host
    private val app get() = runtime.app
    private val bugReporter get() = runtime.bugReporter
    private val caches get() = runtime.caches
    private val gesturesEnabled get() = runtime.gesturesEnabled
    private val lslFolders get() = runtime.lslFolders
    private var outfitLookbookStoreRef get() = runtime.outfitLookbookStoreRef
        set(value) {
            runtime.outfitLookbookStoreRef = value
        }
    private val prefs get() = runtime.prefs
    private val scope get() = runtime.scope
    private val session get() = runtime.session
    private val subViews get() = runtime.subViews
    private val textures get() = runtime.textures
    private val tryOnSandboxController get() = runtime.tryOnSandboxController
    override fun setGesturesEnabled(enabled: Boolean) {
        with(host) {
            prefs.gesturesEnabled = enabled
            gesturesEnabled.value = enabled
            if (!enabled) {
                session.cancelAllGesturePlayback()
            }
        }
    }

    /** Active session spool directory protected from background stale-file sweeps. */
    @Volatile
    override var activeBulkUploadSpoolDirPath: String? = null

    /** Active inbound-share batch directory protected from background stale-file sweeps. */
    @Volatile
    override var activeBulkUploadBatchDirPath: String? = null

    /** Coordinates client-only BoM compositing previews while editing wearable textures. */
    override val appearanceBomPreview = AppearanceBomPreviewCoordinator(
        scope = scope,
        localTextures = session.localTextures,
        applyLocalBomOverride = ::applyLocalBomOverride,
        clearLocalBomOverride = ::clearLocalBomOverride,
        hotReloadLocalTexture = { id, width, height, rgbaBottomUp, hasAlpha ->
            with(host) {
                hotReloadLocalTexture(
                    localTextureId = id,
                    width = width,
                    height = height,
                    rgbaBottomUp = rgbaBottomUp,
                    hasAlpha = hasAlpha,
                )
            }
        },
        removeLocalTexture = { id -> host.removeLocalTexture(id) },
        evictLocalTextureIds = { ids -> host.evictLocalTextureIds(ids) },
        wornWearablesProvider = { with(host) { session.wornWearables.value } },
        editorStateProvider = { with(host) { appearanceDraft.state.value } },
        fetchWornWearable = { type, itemId -> with(host) { session.fetchWornWearable(type, itemId) } },
        awaitTexture = { id, maxDim -> with(host) { textures.awaitTexture(id, targetMaxDimension = maxDim) } },
    )

    /** Persistent toggle controlling whether closing the Script Debug console clears stored entries. */
    override val scriptDebugClearOnClose = MutableStateFlow(prefs.scriptDebugClearOnClose)

    override fun setScriptDebugClearOnClose(enabled: Boolean) {
        with(host) {
            prefs.scriptDebugClearOnClose = enabled
            scriptDebugClearOnClose.value = enabled
        }
    }

    override val outfitLookbookStore = OutfitLookbookStore(
        rootDir = File(app.filesDir, "outfit_lookbook"),
        prefs = prefs,
        maxTotalBytes = prefs.deviceTierDefaults.outfitLookbookMaxBytes,
        maxFilesPerAccount = prefs.deviceTierDefaults.outfitLookbookMaxFilesPerAccount,
    ).also { outfitLookbookStoreRef = it }

    override val attachmentFitPresetStore = AttachmentFitPresetStore(app)

    override val pinnedOutfitIds = MutableStateFlow<Set<UUID>>(emptySet())

    override val outfitTagsByFolder = MutableStateFlow<Map<UUID, List<OutfitTag>>>(emptyMap())

    override val outfitColorsByFolder = MutableStateFlow<Map<UUID, List<Int>>>(emptyMap())

    override val outfitThumbnailRevision = MutableStateFlow(0L)

    internal val aoLock = Any()

    internal val aoController = ClientAoController()

    override val aoProfile = MutableStateFlow(AoProfile())

    internal val poseStandLock = Any()

    internal val poseStandController = PoseStandController(
        initialStance = PoseStandStance.fromId(prefs.poseStandSelectedStance),
        initialAutoStand = prefs.poseStandAutoStand,
    )

    internal val _poseStandState = MutableStateFlow(poseStandController.state)

    override val poseStandState: StateFlow<PoseStandState> = _poseStandState.asStateFlow()

    /** Live in-memory Try-On Sandbox session state, or null when no try-on session is active. */
    override val tryOnSession: StateFlow<TryOnSessionState?> = tryOnSandboxController.session

    internal val crowdDietController = CrowdDietController(
        gateway = object : CrowdDietGateway {
            override fun isConnected(): Boolean = session.state.value == ConnectionState.CONNECTED

            override fun isTryOnSessionActive(): Boolean = tryOnSandboxController.session.value != null

            override fun captureSnapshot(
                complexityReport: AvatarComplexityReport?,
            ): app.linkpoint.core.TryOnOutfitSnapshot = session.captureTryOnSnapshot(complexityReport ?: host.resolveSelfAvatarComplexity())

            override fun resolveComplexity(): AvatarComplexityReport? = host.resolveSelfAvatarComplexity()

            override fun isDetachBlockedByRlva(
                itemId: UUID?,
                localId: Long?,
                pointId: Int,
            ): String? = session.checkCrowdDietDetachRlva(itemId = itemId, localId = localId, pointId = pointId)

            override suspend fun shedAttachments(
                targets: List<app.linkpoint.core.CrowdDietDetachTarget>,
            ): app.linkpoint.core.CrowdDietDetachBatchResult = session.shedAttachmentsForCrowdDietResult(targets)

            override suspend fun restoreShedAttachments(
                snapshot: app.linkpoint.core.TryOnOutfitSnapshot,
                shedItemIds: Set<UUID>,
            ): app.linkpoint.core.TryOnRevertResult = session.revertToTryOnSnapshotResult(
                snapshot = snapshot,
                onlyRestoreAttachmentIds = shedItemIds,
            )
        },
    )

    /** Live strictly-in-memory Crowd Diet session state. */
    override val crowdDietState: StateFlow<CrowdDietSessionState> = crowdDietController.state

    internal val boxUnpackCoordinator = createViewerHostBoxUnpackCoordinator(runtime, this)

    override val unpackProgress: StateFlow<UnpackProgressState> = boxUnpackCoordinator.unpackProgress

    internal val _activeAssetUpload = MutableStateFlow<BackgroundTaskLiveUpdateState.AssetUpload?>(null)

    override val activeAssetUpload: StateFlow<BackgroundTaskLiveUpdateState.AssetUpload?> = _activeAssetUpload.asStateFlow()

    override fun reportAssetUploadQuoteState(
        quoteState: app.linkpoint.viewer.ui.UploadQuoteState,
        stage: AssetUploadLiveUpdateStage,
    ) {
        with(host) {
            _activeAssetUpload.value = BackgroundTaskLiveUpdateState.fromUploadQuoteState(quoteState, stage)
        }
    }

    /** Firestorm-compatible RLVa toggle — strictly OFF by default. */
    override val rlvaEnabled = MutableStateFlow(prefs.rlvaEnabled)

    /** Firestorm-compatible LSL Client Bridge configuration and live connection status. */
    override val lslBridgeConfig = MutableStateFlow(prefs.loadLslBridgeConfig())

    override val lslBridgeStatus: StateFlow<LslBridgeStatusSnapshot> get() = with(host) { session.lslBridgeStatus }

    /** Policy controlling which object owners may issue RLVa `@commands` — defaults to [RlvaOwnerVerificationMode.OWNER_ONLY]. */
    override val rlvaOwnerVerificationMode = MutableStateFlow(prefs.rlvaOwnerVerificationMode)

    /** User-configured allowlist of trusted foreign owner UUIDs for [RlvaOwnerVerificationMode.TRUSTED_OWNERS]. */
    override val rlvaTrustedOwners = MutableStateFlow(prefs.loadRlvaTrustedOwnersForAccount(prefs.defaultAccountScope()))

    /** Grid-scoped RLVa command category trust policy and preset profile. */
    override val rlvaTrustPolicy = MutableStateFlow(prefs.loadRlvaTrustPolicy())

    /** Hardware GPU bone skinning toggle (default on). */
    override val gpuSkinningEnabled = MutableStateFlow(prefs.gpuSkinningEnabled)

    /**
     * Extracts only the [ObjectPropertiesInfo] entries belonging to the local avatar's currently
     * attached body and HUD objects from [allProperties]. Used to scope UI observation and
     * complexity evaluation so unrelated region object metadata flushes do not trigger work.
     */
    internal fun filterLocalAttachmentObjectProperties(
        allProperties: Map<UUID, ObjectPropertiesInfo>,
    ): Map<UUID, ObjectPropertiesInfo> = with(host) {
        filterLocalAttachmentObjectPropertiesImpl(allProperties)
    }

    /**
     * Scoped flow of [ObjectPropertiesInfo] containing only entries for the local avatar's live
     * body and HUD attachments. Emits only when the local avatar's attachments or their metadata
     * actually change, ignoring unrelated region object metadata flushes.
     */
    override val localAttachmentObjectProperties: Flow<Map<UUID, ObjectPropertiesInfo>> by lazy {
        with(host) {
            combine(
                session.scene.selfAttachmentRevision,
                session.objectProperties,
            ) { _, allProps ->
                filterLocalAttachmentObjectProperties(allProps)
            }.distinctUntilChanged()
        }
    }

    /** Active inventory share picker modal target (recipient resident), or null when closed. */
    override val inventoryShareTarget = MutableStateFlow<InventoryShareTarget?>(null)

    /** Latest inventory share outcome reported to the originating social surface. */
    override val inventoryShareFeedback = MutableStateFlow<InventoryShareFeedback?>(null)

    private var inventoryShareFeedbackSeq = 0L

    /** Active Report Abuse modal target (resident, object, or general region report), or null when closed. */
    override val abuseReportTarget = MutableStateFlow<AbuseReportTarget?>(null)

    /** Black Dragon–inspired local Avatar Poser state and saved user presets. */
    override val avatarPoseState = MutableStateFlow(AvatarPoseState.INACTIVE)

    override val multiAvatarPoseState = MutableStateFlow(MultiAvatarPoseState.EMPTY)

    override val buildShapeClipboard = MutableStateFlow(BuildShapeClipboard())

    override val lslPreprocessorConfig = lslFolders.lslPreprocessorConfig

    override val scriptEditorFontSizeSp = lslFolders.scriptEditorFontSizeSp

    override fun setScriptEditorFontSizeSp(sizeSp: Int) = with(host) {
        lslFolders.setScriptEditorFontSizeSp(sizeSp)
    }

    override fun updateLslPreprocessorConfig(
        transform: (app.linkpoint.core.lsl.LslPreprocessorConfig) -> app.linkpoint.core.lsl.LslPreprocessorConfig,
    ) = with(host) {
        lslFolders.updateLslPreprocessorConfig(transform)
    }

    internal fun reloadLslPreprocessorConfigFromPrefs() = with(host) {
        lslFolders.reloadLslPreprocessorConfigFromPrefs()
    }

    internal fun setLslLocalIncludeFolder(
        treeUri: android.net.Uri,
        expectedSelectionVersion: Long,
        expectedFolderUri: String?,
    ): Result<Unit> = with(host) {
        lslFolders.setLslLocalIncludeFolder(treeUri, expectedSelectionVersion, expectedFolderUri)
    }

    override fun clearLslLocalIncludeFolder(): Result<Unit> = with(host) {
        lslFolders.clearLslLocalIncludeFolder()
    }

    internal fun hasPersistedLslIncludeFolderPermission(
        uriString: String?,
    ): Boolean = with(host) {
        lslFolders.hasPersistedLslIncludeFolderPermission(uriString)
    }

    /** Session-scoped inventory clipboard (Copy/Paste/Paste as Link); never persisted. */
    override val inventoryClipboard = MutableStateFlow<List<InventoryClipboardItem>>(emptyList())

    /** Session-scoped inventory folder paths and tab-aware Back/Forward navigation controller; never persisted. */
    override val inventoryNavigation = InventoryNavigationController(subViews = subViews)

    /** Session-scoped inventory Back/Forward folder navigation history; backed by [inventoryNavigation]. */
    override val inventoryNavigationHistory: MutableStateFlow<InventoryNavigationHistoryState>
        get() = with(host) { inventoryNavigation.history }

    /** Session-scoped bounded inventory Undo/Redo coordinator; never persisted. */
    override val inventoryUndoCoordinator = InventoryUndoCoordinator()

    /** Session-scoped per-instance inventory pane state and dual-pane coordinator; never persisted. */
    override val inventoryPaneCoordinator = InventoryMultiPaneCoordinator()

    override val pendingInventoryReveal = MutableStateFlow<PendingInventoryRevealRequest?>(null)

    /** Manually retries pending recovery tasks and requests coordinated transport recovery if active. */
    override fun retryActiveRecovery() = with(host) {
        retryActiveRecoveryImpl()
    }

    internal fun resolveActiveLookbookScopeOrNull(): Pair<String, String>? {
        with(host) {
            val (gridKey, residentName) = resolveEffectiveGridAndResidentOrNull() ?: return null
            val customGrids = prefs.loadCustomGrids()
            val accountScope = prefs.canonicalAccountScope(gridKey, residentName, customGrids)
            val canonicalGridKey = prefs.canonicalGridCacheKey(gridKey, customGrids)
            return accountScope to canonicalGridKey
        }
    }

    private val lookbookWriteJobsLock = Any()

    private val pendingLookbookWriteJobsByAccount = HashMap<String, MutableSet<Job>>()

    override fun trackLookbookWriteJob(
        accountScope: String,
        block: suspend (OutfitLookbookStore.WriteEpoch) -> Unit,
    ): Job = trackLookbookWriteJobInternal(
        accountScope = accountScope,
        trackWithGridCache = false,
        block = block,
    )

    private fun trackLookbookWriteJobInternal(
        accountScope: String,
        trackWithGridCache: Boolean,
        block: suspend (OutfitLookbookStore.WriteEpoch) -> Unit,
    ): Job {
        with(host) {
            val normalizedScope = accountScope.trim()
            val epoch = outfitLookbookStore.currentWriteEpoch(normalizedScope)
            val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
                block(epoch)
            }
            synchronized(lookbookWriteJobsLock) {
                val _ = pendingLookbookWriteJobsByAccount
                    .getOrPut(normalizedScope) { LinkedHashSet() }
                    .add(job)
            }
            val _ = job.invokeOnCompletion {
                synchronized(lookbookWriteJobsLock) {
                    val jobs = pendingLookbookWriteJobsByAccount[normalizedScope]
                    if (jobs != null) {
                        val _ = jobs.remove(job)
                        if (jobs.isEmpty()) {
                            val _ = pendingLookbookWriteJobsByAccount.remove(normalizedScope)
                        }
                    }
                }
            }
            if (trackWithGridCache) {
                trackGridCacheJob(job)
            }
            val _ = job.start()
            return job
        }
    }

    @androidx.annotation.VisibleForTesting
    internal suspend fun awaitPendingLookbookWriteJobsForTesting() {
        val snapshot = synchronized(lookbookWriteJobsLock) {
            pendingLookbookWriteJobsByAccount.values.flatten()
        }
        for (job in snapshot) {
            job.join()
        }
    }

    internal fun cancelPendingLookbookWritesForAccount(accountScope: String) {
        with(host) {
            val normalizedScope = accountScope.trim()
            if (normalizedScope.isEmpty()) return
            val jobsToCancel = synchronized(lookbookWriteJobsLock) {
                pendingLookbookWriteJobsByAccount.remove(normalizedScope)?.toList().orEmpty()
            }
            for (job in jobsToCancel) {
                job.cancel()
            }
        }
    }

    internal fun cancelPendingLookbookWritesForGrid(gridCacheKey: String) {
        with(host) {
            val safeGrid = GridCacheKey.sanitize(gridCacheKey)
            val jobsToCancel = synchronized(lookbookWriteJobsLock) {
                val matchingScopes = pendingLookbookWriteJobsByAccount.keys.filter { scopeKey ->
                    OutfitLookbookStore.matchesGrid(scopeKey, safeGrid)
                }
                val collected = ArrayList<Job>()
                for (scopeKey in matchingScopes) {
                    pendingLookbookWriteJobsByAccount.remove(scopeKey)?.let { collected.addAll(it) }
                }
                collected
            }
            for (job in jobsToCancel) {
                job.cancel()
            }
        }
    }

    internal fun cancelAllPendingLookbookWrites() {
        with(host) {
            val jobsToCancel = synchronized(lookbookWriteJobsLock) {
                val collected = ArrayList<Job>()
                for (jobs in pendingLookbookWriteJobsByAccount.values) {
                    collected.addAll(jobs)
                }
                pendingLookbookWriteJobsByAccount.clear()
                collected
            }
            for (job in jobsToCancel) {
                job.cancel()
            }
        }
    }

    internal fun syncOutfitMetadataAsync(
        entries: List<CachedOutfitMetadata>,
        accountScope: String?,
        persistenceScope: SessionPersistenceScope?,
        pruneMissing: Boolean,
        excludedFolderIds: Set<UUID>,
    ): Job? {
        with(host) {
            val targetScope = (persistenceScope?.accountKey ?: accountScope)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            if (persistenceScope != null && !isPersistenceScopeActive(persistenceScope)) return null
            val capturedTopologyEpoch = currentCacheTopologyEpoch()
            return trackLookbookWriteJobInternal(
                accountScope = targetScope,
                trackWithGridCache = true,
            ) { epoch ->
                if (persistenceScope != null && !isPersistenceScopeActive(persistenceScope)) return@trackLookbookWriteJobInternal
                if (currentCacheTopologyEpoch() != capturedTopologyEpoch) return@trackLookbookWriteJobInternal
                val merged = gridCacheMutex.withLock {
                    if (persistenceScope != null && !isPersistenceScopeActive(persistenceScope)) return@withLock null
                    if (currentCacheTopologyEpoch() != capturedTopologyEpoch) return@withLock null
                    outfitLookbookStore.syncOutfitMetadataPreservingTagsOrNull(
                        accountScope = targetScope,
                        entries = entries,
                        expectedEpoch = epoch,
                        pruneMissing = pruneMissing,
                        excludedFolderIds = excludedFolderIds,
                    )
                } ?: return@trackLookbookWriteJobInternal
                if (!currentCoroutineContext().isActive) return@trackLookbookWriteJobInternal
                if (persistenceScope != null && !isPersistenceScopeActive(persistenceScope)) return@trackLookbookWriteJobInternal
                if (currentCacheTopologyEpoch() != capturedTopologyEpoch) return@trackLookbookWriteJobInternal
                if (outfitLookbookStore.currentWriteEpoch(targetScope) != epoch) return@trackLookbookWriteJobInternal
                outfitTagsByFolder.value = merged
                    .asSequence()
                    .filter { it.tags.isNotEmpty() }
                    .associate { it.folderId to it.tags }
                outfitColorsByFolder.value = merged
                    .asSequence()
                    .filter { it.dominantColors.isNotEmpty() }
                    .associate { it.folderId to it.dominantColors }
                outfitWearHistoryByFolder.value = merged
                    .asSequence()
                    .filter { it.wearCount > 0 || (it.lastWornAtMs ?: 0L) > 0L }
                    .associate {
                        it.folderId to OutfitWearHistory(
                            wearCount = it.wearCount,
                            lastWornAtMs = it.lastWornAtMs,
                        )
                    }
                outfitThumbnailRevision.value += 1L
                scheduleAppSearchOutfitsSync(targetScope)
            }
        }
    }

    internal fun recordCachedNotecardAsync(
        assetId: UUID,
        accountScope: String?,
        persistenceScope: SessionPersistenceScope? = null,
        requireActiveCacheGridMatch: Boolean = false,
    ): Job? {
        with(host) {
            val targetScope = (persistenceScope?.accountKey ?: accountScope)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            if (persistenceScope != null && !isPersistenceScopeActive(persistenceScope)) return null
            if (requireActiveCacheGridMatch && !OfflineInventorySnapshotStore.matchesGrid(targetScope, GridCacheKey.sanitize(caches.activeGridKey()))) {
                return null
            }
            val capturedTopologyEpoch = currentCacheTopologyEpoch()
            val inv = session.inventory.value
            val matchingItem = inv.items.values
                .asSequence()
                .flatten()
                .firstOrNull { it.assetType == 7 && it.assetId == assetId }
            val folderPath = matchingItem?.let { item ->
                OfflineInventorySnapshotStore.resolveFolderPath(inv, item.parentId)
            }.orEmpty()
            val entry = CachedNotecardIndexEntry(
                itemId = matchingItem?.id?.toString(),
                assetId = assetId.toString(),
                title = matchingItem?.name?.takeIf { it.isNotBlank() } ?: "Notecard",
                folderPath = folderPath,
                lastReadAtMs = System.currentTimeMillis(),
            )
            return trackInventorySnapshotWriteJob(targetScope) { epoch ->
                if (currentCacheTopologyEpoch() != capturedTopologyEpoch) return@trackInventorySnapshotWriteJob
                if (persistenceScope != null && !isPersistenceScopeActive(persistenceScope)) return@trackInventorySnapshotWriteJob
                if (requireActiveCacheGridMatch && !OfflineInventorySnapshotStore.matchesGrid(targetScope, GridCacheKey.sanitize(caches.activeGridKey()))) {
                    return@trackInventorySnapshotWriteJob
                }
                gridCacheMutex.withLock {
                    if (currentCacheTopologyEpoch() != capturedTopologyEpoch) return@withLock
                    if (persistenceScope != null && !isPersistenceScopeActive(persistenceScope)) return@withLock
                    if (requireActiveCacheGridMatch && !OfflineInventorySnapshotStore.matchesGrid(targetScope, GridCacheKey.sanitize(caches.activeGridKey()))) {
                        return@withLock
                    }
                    val _ = offlineInventorySnapshotStore.recordCachedNotecard(
                        accountScope = targetScope,
                        entry = entry,
                        expectedEpoch = epoch,
                    )
                }
            }
        }
    }

    /**
     * Open the shared inventory share picker sheet targeting [recipientId] when connected to a
     * simulator and targeting another resident (never self or `NULL_UUID`).
     */
    override fun openInventorySharePicker(
        recipientId: UUID,
        recipientName: String,
        initialFolderId: UUID?,
        matchedListingFolderIds: List<UUID>,
    ) {
        with(host) {
            if (session.state.value != ConnectionState.CONNECTED) return
            if (recipientId == Messages.NULL_UUID || recipientId == session.selfId) return
            if (rlvaEnabled.value && !session.rlva.canOpenInventory()) {
                reportInventoryShareFeedback(
                    recipientId = recipientId,
                    message = LocalizedContextProvider.wrap(app).getString(ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_RLVA_INVENTORY_LOCKED_MESSAGE)),
                    isError = true,
                )
                return
            }
            if (rlvaEnabled.value && !session.rlva.canShare(recipientId)) {
                reportInventoryShareFeedback(
                    recipientId = recipientId,
                    message = LocalizedContextProvider.wrap(app).getString(ViewerHostBridge.stringRes(ViewerHostStringKey.CORE_NOTICE_RLVA_SHARE_RESTRICTED)),
                    isError = true,
                )
                return
            }
            val resolvedName = recipientName.ifBlank { session.knownName(recipientId) ?: "Resident" }
            inventoryShareTarget.value = InventoryShareTarget(
                recipientId = recipientId,
                recipientName = resolvedName,
                initialFolderId = initialFolderId,
                matchedListingFolderIds = matchedListingFolderIds,
            )
        }
    }

    override fun dismissInventorySharePicker() {
        with(host) {
            inventoryShareTarget.value = null
        }
    }

    override fun reportInventoryShareFeedback(
        recipientId: UUID,
        message: String,
        isError: Boolean,
    ) {
        with(host) {
            inventoryShareFeedbackSeq += 1L
            inventoryShareFeedback.value = InventoryShareFeedback(
                recipientId = recipientId,
                message = message,
                isError = isError,
                seq = inventoryShareFeedbackSeq,
            )
        }
    }

    /** Open the Report Abuse dialog with optional pre-populated offender, object, and location metadata. */
    internal fun openAbuseReport(target: AbuseReportTarget) {
        with(host) {
            val currentRegion = session.region.value
            val resolvedPos = target.position ?: session.agentPosition.value
            val resolvedRegionName = target.regionName?.takeIf { it.isNotBlank() } ?: currentRegion?.name
            val resolvedRegionId = target.regionId ?: currentRegion?.regionId
            abuseReportTarget.value = target.copy(
                position = resolvedPos,
                regionName = resolvedRegionName,
                regionId = resolvedRegionId,
            )
        }
    }

    override fun dismissAbuseReport() {
        with(host) {
            abuseReportTarget.value = null
        }
    }

    /** Route a decoded `ScriptTeleportRequest` (`Low 195`) event to the World Map without auto-teleporting. */
    override fun handleScriptTeleportRequest(request: app.linkpoint.core.model.ScriptTeleportRequestEvent) {
        with(host) {
            openLocationOnMap(request.toSlurlDestination())
        }
    }

    /**
     * Handles an external `ACTION_VIEW` deep link (`secondlife://`, `sl://`, `hop://`,
     * `maps.secondlife.com/secondlife/`, or `secondlife:///app/...`).
     */
    override fun handleExternalSlurl(rawUri: String): Boolean = with(host) {
        if (isGuestHandoffActive) return@with false
        uriRouter.route(rawUri, sourceLabel = null)
    }

    override fun applyLocalBomOverride(
        bakedSlot: Int,
        localTextureId: UUID,
    ): Boolean = with(host) {
        localTextureController.applyLocalBomOverride(bakedSlot, localTextureId)
    }

    override fun clearLocalBomOverride(bakedSlot: Int): Boolean = with(host) {
        localTextureController.clearLocalBomOverride(bakedSlot)
    }

    override fun routePendingShareToNotecard() = with(host) {
        routePendingShareToNotecardImpl()
    }

    /**
     * Opens a new desktop inventory floating window (`inventory`, then `inventory#2..#4`),
     * automatically enabling desktop floaters mode when needed. Returns the opened panel id,
     * or `null` if the maximum number of concurrent inventory floaters is already open.
     */
    override fun openNewInventoryWindow(): String? {
        with(host) {
            if (!desktopFloatersEnabled.value) {
                setDesktopFloatersEnabled(true)
            }
            return layoutPackController.openNewInventoryFloater()
        }
    }

    /**
     * Closes every open desktop inventory floating window and clears secondary pane state
     * while preserving the primary inventory path.
     */
    override fun closeAllInventoryWindows() {
        with(host) {
            layoutPackController.closeAllInventoryFloaters()
            inventoryPaneCoordinator.disposeAllSecondaryPanes()
        }
    }

    override fun setRlvaEnabled(on: Boolean) {
        with(host) {
            prefs.setRlvaEnabledForAccount(activeAccountKey(), on)
            rlvaEnabled.value = on
            session.setRlvaEnabled(on)
        }
    }

    override fun setLslBridgeEnabled(enabled: Boolean) {
        with(host) {
            prefs.lslBridgeEnabled = enabled
            val updated = lslBridgeConfig.value.copy(enabled = enabled).normalized()
            lslBridgeConfig.value = updated
            session.configureLslBridge(updated)
        }
    }

    override fun setLslBridgeMoveLock(enabled: Boolean) {
        with(host) {
            prefs.lslBridgeMoveLockEnabled = enabled
            val updated = lslBridgeConfig.value.copy(moveLockEnabled = enabled).normalized()
            lslBridgeConfig.value = updated
            session.configureLslBridge(updated)
        }
    }

    override fun setLslBridgeMoveLockAutoRelease(enabled: Boolean) {
        with(host) {
            prefs.lslBridgeMoveLockAutoRelease = enabled
            val updated = lslBridgeConfig.value.copy(moveLockAutoRelease = enabled).normalized()
            lslBridgeConfig.value = updated
            session.configureLslBridge(updated)
        }
    }

    override fun reconnectLslBridge(): Boolean = with(host) {
        session.reconnectLslBridge()
    }

    override fun setRlvaOwnerVerificationMode(mode: RlvaOwnerVerificationMode) {
        with(host) {
            prefs.setRlvaOwnerVerificationModeForAccount(activeAccountKey(), mode)
            rlvaOwnerVerificationMode.value = mode
            session.setRlvaOwnerVerificationMode(mode)
        }
    }

    override fun addRlvaTrustedOwner(ownerId: UUID): Boolean {
        with(host) {
            if (ownerId == RlvaEngine.NULL_UUID) return false
            val updated = rlvaTrustedOwners.value + ownerId
            prefs.saveRlvaTrustedOwnersForAccount(activeAccountKey(), updated)
            rlvaTrustedOwners.value = updated
            session.setRlvaTrustedOwners(updated)
            return true
        }
    }

    override fun removeRlvaTrustedOwner(ownerId: UUID) {
        with(host) {
            val updated = rlvaTrustedOwners.value - ownerId
            prefs.saveRlvaTrustedOwnersForAccount(activeAccountKey(), updated)
            rlvaTrustedOwners.value = updated
            session.setRlvaTrustedOwners(updated)
        }
    }

    override fun setRlvaTrustPolicy(policy: RlvaTrustPolicy) {
        with(host) {
            prefs.saveRlvaTrustPolicy(policy)
            rlvaTrustPolicy.value = policy
            session.setRlvaTrustPolicy(policy)
        }
    }

    override fun setRlvaCategoryAllowed(category: RlvaCommandCategory, allowed: Boolean) {
        with(host) {
            val updated = rlvaTrustPolicy.value.withCategoryAllowed(category, allowed)
            setRlvaTrustPolicy(updated)
        }
    }

    override fun trustRlvaOwnerFromLog(ownerId: UUID): Boolean {
        with(host) {
            if (!addRlvaTrustedOwner(ownerId)) return false
            if (rlvaOwnerVerificationMode.value == RlvaOwnerVerificationMode.OWNER_ONLY) {
                setRlvaOwnerVerificationMode(RlvaOwnerVerificationMode.TRUSTED_OWNERS)
            }
            return true
        }
    }

    override fun releaseRlvaObject(objectId: UUID) {
        with(host) {
            session.releaseRlvaObject(objectId)
        }
    }

    override fun clearAllRlvaRestrictions() {
        with(host) {
            session.clearRlvaRestrictions()
        }
    }

    override fun clearRlvaAuditLog() {
        with(host) {
            session.clearRlvaAuditLog()
        }
    }

    internal fun computeCrowdDietPlan(
        preset: CrowdDietPreset,
        complexityReport: AvatarComplexityReport?,
        scriptReport: app.linkpoint.core.model.AttachmentResourcesReport?,
    ): CrowdDietPlan = with(host) {
        crowdDietController.buildPlan(
            preset = preset,
            complexityReport = complexityReport,
            scriptReport = scriptReport,
        )
    }

    internal suspend fun startCrowdDiet(
        preset: CrowdDietPreset,
        complexityReport: AvatarComplexityReport?,
        scriptReport: app.linkpoint.core.model.AttachmentResourcesReport?,
    ): CrowdDietStartResult = with(host) {
        crowdDietController.startCrowdDiet(
            preset = preset,
            complexityReport = complexityReport,
            scriptReport = scriptReport,
        )
    }

    override suspend fun restoreCrowdDietOutfit(): app.linkpoint.core.TryOnRevertResult = with(host) {
        crowdDietController.restoreOutfit()
    }

    /**
     * Launch `ReportAbuseDialog` pre-populated with offender, object, and region coordinate
     * metadata from a staged [GriefGuardIncident]. Never submits automatically.
     */
    override fun openAbuseReportForIncident(incident: GriefGuardIncident) {
        with(host) {
            openAbuseReport(
                AbuseReportTarget(
                    abuserId = incident.offenderId,
                    abuserName = incident.offenderName,
                    objectId = incident.objectId,
                    objectName = incident.objectName,
                    position = incident.position,
                    regionName = incident.regionName.takeIf { it.isNotBlank() && it != "—" },
                    regionId = incident.regionId,
                ),
            )
        }
    }

    override fun setGpuSkinningEnabled(on: Boolean) {
        with(host) {
            prefs.gpuSkinningEnabled = on
            gpuSkinningEnabled.value = on
        }
    }

    override val pendingOpenLinkManager = MutableStateFlow<LinkManagerLaunchRequest?>(null)

    override fun openLinkManagerBrokenLinks(scope: BrokenLinkScope) {
        with(host) {
            pendingOpenLinkManager.value = LinkManagerLaunchRequest(
                initialTab = LinkManagerTab.BROKEN_LINKS,
                source = null,
                initialBrokenScope = scope,
            )
        }
    }

    override fun consumePendingOpenLinkManager(): LinkManagerLaunchRequest? {
        with(host) {
            val current = pendingOpenLinkManager.value
            if (current != null) {
                pendingOpenLinkManager.value = null
            }
            return current
        }
    }

    override fun activeScriptDialogAccountScope(): String = with(host) {
        activeSpatialPinAccountScope()
    }

    /**
     * Queues a one-shot request to reveal [itemId] in `InventoryScreen` (resolving links to their
     * original item when [followLinks] is true, or revealing the folder/item directly otherwise)
     * and switches the app destination to `INVENTORY`.
     */
    override fun requestInventoryReveal(
        itemId: UUID,
        fallbackName: String?,
        isFolder: Boolean,
        followLinks: Boolean,
    ) {
        with(host) {
            val stamp = System.nanoTime()
            pendingInventoryReveal.value = PendingInventoryRevealRequest(
                requestId = stamp,
                itemId = itemId,
                fallbackName = fallbackName,
                isFolder = isFolder,
                followLinks = followLinks,
            )
            requestAppNavigation(tab = "INVENTORY", clearMoreScreen = true)
        }
    }

    override fun consumeInventoryReveal(requestId: Long) {
        with(host) {
            if (pendingInventoryReveal.value?.requestId == requestId) pendingInventoryReveal.value = null
        }
    }

    override fun setShowPhysicsShapes(enabled: Boolean) {
        with(host) {
            renderDebugFilter.value = renderDebugFilter.value.copy(showPhysicsShapes = enabled)
        }
    }

    override fun setShowObjectUpdates(enabled: Boolean) {
        with(host) {
            renderDebugFilter.value = renderDebugFilter.value.copy(showObjectUpdates = enabled)
        }
    }

    override fun setRenderMetadataOverlayEnabled(
        overlay: RenderMetadataOverlay,
        enabled: Boolean,
    ) {
        with(host) {
            renderDebugFilter.value = renderDebugFilter.value.withRenderMetadataOverlay(overlay, enabled)
        }
    }

    override fun setRenderMetadataRangeMeters(rangeMeters: Float) {
        with(host) {
            val clamped = rangeMeters.coerceIn(
                RenderDebugFilter.MIN_RENDER_METADATA_RANGE_METERS,
                RenderDebugFilter.MAX_RENDER_METADATA_RANGE_METERS,
            )
            renderDebugFilter.value = renderDebugFilter.value.copy(renderMetadataRangeMeters = clamped)
        }
    }

    /** Load and apply the persisted user-protected inventory folders for the active account. */
    override fun syncUserProtectedFoldersFromPrefs() = with(host) {
        syncUserProtectedFoldersFromPrefsImpl()
    }

    /**
     * Protect or unprotect a personal custom inventory folder for the active account,
     * persisting immediately and updating [ViewerSession.inventory] in real time.
     * Returns `true` when [folderId] is protected after the update.
     */
    override fun setFolderProtected(folderId: UUID, protected: Boolean): Boolean = with(host) {
        setFolderProtectedImpl(folderId, protected)
    }

    override fun togglePinnedOutfit(folderId: UUID): Boolean = with(host) {
        togglePinnedOutfitImpl(folderId)
    }

    override fun saveOutfitTags(
        folderId: UUID,
        tags: List<OutfitTag>,
        fallbackName: String?,
    ) = with(host) {
        saveOutfitTagsImpl(folderId, tags, fallbackName)
    }

    override fun updateOutfitDominantColorsInMemory(
        folderId: UUID,
        colors: List<Int>,
    ) = with(host) {
        updateOutfitDominantColorsInMemoryImpl(folderId, colors)
    }

    override fun saveOutfitThumbnail(
        folderId: UUID,
        bitmap: android.graphics.Bitmap,
        overriddenRemoteAssetId: UUID?,
    ): Boolean = with(host) {
        saveOutfitThumbnailImpl(folderId, bitmap, overriddenRemoteAssetId)
    }

    override fun saveSyncedOutfitThumbnail(
        folderId: UUID,
        assetId: UUID,
        bitmap: android.graphics.Bitmap,
    ): Boolean = with(host) {
        saveSyncedOutfitThumbnailImpl(folderId, assetId, bitmap)
    }

    override fun deleteOutfitThumbnail(folderId: UUID): Boolean = with(host) {
        deleteOutfitThumbnailImpl(folderId)
    }

    override fun deleteOutfitLookbookEntry(folderId: UUID) = with(host) {
        deleteOutfitLookbookEntryImpl(folderId)
    }

    override suspend fun deleteOutfitLookbookEntriesAsync(folderIds: Collection<UUID>) = with(host) {
        deleteOutfitLookbookEntriesAsyncImpl(folderIds)
    }

    override fun setAoEnabled(enabled: Boolean) = with(host) {
        setAoEnabledImpl(enabled)

        // ---- Built-in Client-Side Pose Stand -------------------------------------------------------
    }

    /** Enable or disable the built-in client-side Pose Stand (requires zero parcel rez permissions). */
    override fun setPoseStandEnabled(enabled: Boolean) = with(host) {
        setPoseStandEnabledImpl(enabled)
    }

    /** Toggle the built-in client-side Pose Stand on or off. */
    override fun togglePoseStand() = with(host) {
        togglePoseStandImpl()
    }

    /** Select a neutral Pose Stand stance, switching live if the Pose Stand is active. */
    override fun selectPoseStandStance(stance: PoseStandStance) = with(host) {
        selectPoseStandStanceImpl(stance)
    }

    /** Persist and update the Auto-Stand on Body Shape Studio open preference. */
    override fun setPoseStandAutoStand(enabled: Boolean) = with(host) {
        setPoseStandAutoStandImpl(enabled)
    }

    /** Activate Pose Stand automatically when Body Shape Studio opens if Auto-Stand is enabled. */
    override fun onBodyShapeStudioOpened() = with(host) {
        onBodyShapeStudioOpenedImpl()
    }

    /** Release an Auto-Stand Pose Stand when Body Shape Studio closes. */
    override fun onBodyShapeStudioClosed() = with(host) {
        onBodyShapeStudioClosedImpl()

        // ---- Avatar Health Recovery ----------------------------------------------------------------
    }

    /** Resync worn mesh and scripted attachments with the region. */
    override fun refreshAttachmentsForRecovery(): app.linkpoint.core.AvatarHealthActionResult = with(host) {
        session.refreshWornAttachments()
    }

    /** Force a full Bakes on Mesh and classic wearable appearance rebake. */
    override fun forceAppearanceUpdateForRecovery(): app.linkpoint.core.AvatarHealthActionResult = with(host) {
        session.forceAvatarAppearanceUpdate()
    }

    /** Run full one-tap avatar recovery: pause AO, stop & revoke, reset skeleton, refresh attachments, and rebake. */
    override fun fullAvatarResetForRecovery(onResetSkeleton: () -> Unit): app.linkpoint.core.AvatarHealthActionResult = with(host) {
        fullAvatarResetForRecoveryImpl(onResetSkeleton)
    }

    /** Run Character Test avatar reset: pause AO, stop & revoke, optional backup, wear starter avatar, reset skeleton, and rebake. */
    override suspend fun runCharacterTestForRecovery(
        gender: app.linkpoint.core.model.CharacterTestGender,
        saveBackup: Boolean,
        onResetSkeleton: () -> Unit,
    ): app.linkpoint.core.AvatarHealthActionResult = with(host) {
        runCharacterTestForRecoveryImpl(
            gender = gender,
            saveBackup = saveBackup,
            onResetSkeleton = onResetSkeleton,
        )

        // ---- Animation Explorer --------------------------------------------------------------------
    }

    override fun selectAoSet(setId: String) = with(host) {
        selectAoSetImpl(setId)
    }

    override fun createAoSet(name: String) = with(host) {
        createAoSetImpl(name)
    }

    override fun renameAoSet(setId: String, newName: String) = with(host) {
        renameAoSetImpl(setId, newName)
    }

    override fun deleteAoSet(setId: String) = with(host) {
        deleteAoSetImpl(setId)
    }

    override fun updateAoSetOptions(
        setId: String,
        standCycleSeconds: Int?,
        randomizeStands: Boolean?,
        sitOverrideMode: AoSitOverrideMode?,
        yieldToHudAo: Boolean?,
        mouselookStandDisable: Boolean?,
    ) = with(host) {
        updateAoSetOptionsImpl(setId, standCycleSeconds, randomizeStands, sitOverrideMode, yieldToHudAo, mouselookStandDisable)
    }

    override fun updateAoSlotConfig(
        setId: String,
        slot: AoSlot,
        cycleEnabled: Boolean?,
        randomize: Boolean?,
        cycleSeconds: Int?,
    ) = with(host) {
        updateAoSlotConfigImpl(setId, slot, cycleEnabled, randomize, cycleSeconds)
    }

    override fun stepAoSlotNow(direction: AoStepDirection) = with(host) {
        stepAoSlotNowImpl(direction)
    }

    override fun selectedAoIndexForSlot(slot: AoSlot): Int = with(host) {
        selectedAoIndexForSlotImpl(slot)

        // ---- DJ Booth & Club Host Performance Deck -------------------------------------------------
    }

    // ---- Shopping Tools: Guided Boxed-Object Quick Unpacker ----
    override fun dismissUnpackProgress() = with(host) {
        dismissUnpackProgressImpl()
    }

    /** Manual safe recovery invoked when the resident taps Take Box on the unconfirmed banner. */
    override fun takeUnpackedBox(expected: UnpackProgressState.Unconfirmed) = with(host) {
        takeUnpackedBoxImpl(expected)
    }

    /** Manual cleanup invoked only when the resident explicitly confirms box deletion. */
    override fun deleteUnpackedBox(expected: UnpackProgressState.Unconfirmed) = with(host) {
        deleteUnpackedBoxImpl(expected)
    }

    /**
     * Unpacks a boxed Inventory object (`assetType == 6`) via [BoxUnpackCoordinator].
     * Never calls `deleteObject`.
     */
    override fun unpackBoxItem(
        item: InventoryItem,
        alsoTryOn: Boolean,
    ) = with(host) {
        unpackBoxItemImpl(item, alsoTryOn)
    }

    /**
     * Non-destructive in-world unpack helper for already-rezzed boxes (`WorldActionSheet` and
     * `BuildStudioSheet`) via [BoxUnpackCoordinator].
     */
    override fun unpackRezzedObject(
        obj: SimObject,
        displayName: String?,
        alsoWear: Boolean,
        tryOn: Boolean,
    ) = with(host) {
        unpackRezzedObjectImpl(obj, displayName, alsoWear, tryOn)
    }

    /**
     * Start or chain an in-memory Try-On Sandbox session for [folderId] without creating any
     * temporary inventory folders or links.
     */
    override suspend fun tryOnOutfitFolderResult(
        folderId: UUID,
        demoName: String,
        replace: Boolean,
    ): OutfitActionResult = with(host) {
        tryOnOutfitFolderResultImpl(folderId, demoName, replace)
    }

    /** Refresh the active try-on diff against the latest appearance and ARC state. */
    override fun refreshTryOnDiff() = with(host) {
        refreshTryOnDiffImpl()
    }

    /** Revert the avatar back to the original pre-try-on baseline snapshot (RLVa-gated per slot). */
    override suspend fun revertTryOnSession(): app.linkpoint.core.TryOnRevertResult = with(host) {
        tryOnSandboxController.revert()
    }

    /** Toggle a single attachment diff entry (remove added or restore displaced item). */
    override suspend fun toggleTryOnAttachmentDiff(
        entry: app.linkpoint.core.TryOnAttachmentDiffEntry,
    ): OutfitActionResult = with(host) {
        tryOnSandboxController.toggleAttachmentDiff(entry)
    }

    /** Copy a single item from an in-world object's task inventory into the resident's Inventory. */
    override suspend fun copyTaskItemToInventory(
        obj: SimObject,
        item: TaskInventoryItem,
    ): TaskItemCopyResult = with(host) {
        copyTaskItemToInventoryImpl(obj, item)
    }
}
