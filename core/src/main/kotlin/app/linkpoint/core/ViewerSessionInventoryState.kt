package app.linkpoint.core

import app.linkpoint.core.inventory.DirectDeliverySessionDelegate
import app.linkpoint.core.inventory.MarketplaceListingsState
import app.linkpoint.core.inventory.UdpInventoryDataSource
import app.linkpoint.core.model.*
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.net.*
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.ParsedLandmarkAsset
import app.linkpoint.core.tools.ResolvedFavoritesSnapshot
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.core.tools.RlvaAuditEntry
import app.linkpoint.core.tools.RlvaEffect
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.core.tools.RlvaVisionSphereState
import kotlinx.coroutines.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Semaphore
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

internal data class UdpFolderFetchResult(
    val folders: List<InventoryFolder>,
    val items: List<InventoryItem>,
    val version: Int?,
    val descendents: Int?,
)

internal class PendingUdpFolderFetch {
    val folders = LinkedHashMap<UUID, InventoryFolder>()
    val items = LinkedHashMap<UUID, InventoryItem>()
    var version: Int? = null
    var descendents: Int? = null
    val deferred = CompletableDeferred<UdpFolderFetchResult>()
}

/**
 * Cohesive internal state holder for inventory fetching, mutations, uploads, and RLVa state
 * owned by [ViewerSession].
 */
internal class ViewerSessionInventoryState(
    private val session: ViewerSession,
    confirmedMissingInventoryItemIdsCap: Int,
) {
    val inventoryCrawlQueueRebuildCount = AtomicInteger(0)
    val crawlScopeState = InventoryCrawlScopeState()
    val pendingUdpFolderFetches = ConcurrentHashMap<UUID, PendingUdpFolderFetch>()

    val _inventoryCrawlProgress = MutableStateFlow(InventoryCrawlProgress())
    var inventoryCrawlJob: Job? = null
    val _inventory = MutableStateFlow(InventoryState())
    val _receivedItemsCount = MutableStateFlow(0)
    val _inventoryCreatorNamesRevision = MutableStateFlow(0L)
    val creatorNamesPublishLock = Any()
    val trackedInventoryCreatorIds = HashSet<UUID>()
    val trackedInventoryCreatorNames = HashMap<UUID, String>()
    var inventoryCreatorIdsOverflowed = false
    var lastCreatorNamesItemsRef: Map<UUID, List<InventoryItem>>? = null
    var lastCreatorNamesKnownNamesRef: Map<UUID, String>? = null

    @Volatile var inventoryOriginScope: SessionOriginScope? = null
    val _marketplaceListings = MutableStateFlow(MarketplaceListingsState())
    var directDeliveryFolderFetcherOverride: (suspend (UUID, Boolean) -> Unit)? = null
    val inventoryLock = Any()
    val itemParentIndex = HashMap<UUID, UUID>()
    val folderChildrenIndex = HashMap<UUID, LinkedHashSet<UUID>>()
    val folderParentIndex = HashMap<UUID, UUID>()
    val folderAccessOrder = LinkedHashSet<UUID>()
    val activeInventoryPathsByPane = LinkedHashMap<String, LinkedHashSet<UUID>>()
    val activeInventoryPath = LinkedHashSet<UUID>()
    var lastOpenedFolderId: UUID? = null
    var folderIndexDirty = true

    @Volatile var folderSkeletonVersion = 0L
    val _favoriteLandmarks = MutableStateFlow<List<InventoryItem>>(emptyList())
    val _resolvedFavoriteLandmarks = MutableStateFlow(ResolvedFavoritesSnapshot())
    val _favoriteWearables = MutableStateFlow<List<FavoriteWearableEntry>>(emptyList())
    val _favoriteWearableSubfolders = MutableStateFlow<List<InventoryFolder>>(emptyList())
    val _favoriteWearablesSnapshot = MutableStateFlow(FavoriteWearablesSnapshot())
    val favoriteWearablesPublishLock = Any()
    var lastPublishedFavoriteWearablesState: InventoryState? = null
    val landmarkHttpSemaphore = Semaphore(LANDMARK_FETCH_CONCURRENCY)
    val inFlightLandmarkFetches = ConcurrentHashMap<UUID, CompletableDeferred<ByteArray>>()
    var favoriteResolutionJob: Job? = null
    val _allLandmarks = MutableStateFlow<List<InventoryItem>>(emptyList())
    val _resolvedLandmarks = MutableStateFlow<Map<UUID, ResolvedLandmark>>(emptyMap())
    val resolvedLandmarksLock = Any()
    val landmarksNeedingRegionNameByGrid = HashMap<Pair<Int, Int>, MutableSet<UUID>>()
    val unresolvedLandmarksByRegionName = HashMap<String, MutableSet<UUID>>()
    var indexedResolvedLandmarksSnapshot: Map<UUID, ResolvedLandmark> = emptyMap()
    val _outfitsInventorySnapshot = MutableStateFlow(OutfitsInventorySnapshot())
    val _placesInventorySnapshot = MutableStateFlow(PlacesInventorySnapshot())
    var lastOutfitsFoldersRef: Map<UUID, InventoryFolder>? = null
    var lastOutfitsLibraryRootId: UUID? = null
    val landmarkPublishLock = Any()
    var favoriteLandmarkOrder: List<UUID> = emptyList()
    var lastPublishedFavoriteOrder: List<UUID> = emptyList()
    var lastPublishedLandmarkIndex: InventoryLandmarkIndex? = null
    var lastPublishedFoldersRef: Map<UUID, InventoryFolder>? = null
    var lastPublishedLibraryRootId: UUID? = null
    var lastPublishedLibraryOwnerId: UUID? = null
    var lastPublishedFavoritesFolderId: UUID? = null
    var lastPublishedTrashFolderId: UUID? = null
    var lastPublishedLandmarkFolderIds: List<UUID> = emptyList()
    var lastPublishedLoadedLandmarkFolderIds: Set<UUID> = emptySet()
    val _inventoryDeliveries = MutableSharedFlow<InventoryDeliveryEvent>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val offerProvenanceLock = Any()
    val knownInventoryIds = LinkedHashSet<UUID>()
    val incomingOfferObjectIds = LinkedHashSet<UUID>()
    val pendingDeclinedOfferObjectIds = LinkedHashMap<UUID, PendingDeclinedOffer>()
    val activeOfflineDeclinedOfferLookups = HashSet<UUID>()
    val offlineDeclinedOfferResolveJobs = java.util.concurrent.ConcurrentHashMap<UUID, Job>()
    val offlineDeclinedOfferResolveSemaphore = Semaphore(INVENTORY_FETCH_CONCURRENCY)
    val localInventoryTransactions = LinkedHashSet<UUID>()
    val confirmedMissingInventoryItemIdsBacking =
        BoundedSynchronizedLruSet<UUID>(confirmedMissingInventoryItemIdsCap)
    val confirmedMissingInventoryItemIds: MutableSet<UUID> = confirmedMissingInventoryItemIdsBacking
    val lastAppliedSelfCofVersion = java.util.concurrent.atomic.AtomicInteger(Int.MIN_VALUE)
    val outfitFolderResolver = OutfitFolderResolver(
        inventoryProvider = { _inventory.value },
        fetchFoldersBatch = { folderIds ->
            val _ = session.fetchInventoryFoldersBatchImpl(folderIds, requireAllRequested = false)
        },
        ensureLinkTargetsLoaded = { items -> session.ensureLinkTargetsLoaded(items) },
        resolveWearableSlot = { item, state -> session.resolveWearableSlot(item, state) },
    )

    @Volatile var rlvaSharedEffectsChannel: Channel<RlvaEffect>? = null
    val _offers = MutableStateFlow<List<PendingOffer>>(emptyList())
    var muteXferTimeoutMs: Long = MUTE_XFER_TIMEOUT_MS
    var maxTaskInventoryXferBytes: Int = MAX_TASK_INVENTORY_XFER_BYTES
    var maxMuteListXferBytes: Int = MAX_MUTE_LIST_XFER_BYTES
    val activeMuteXfers = java.util.concurrent.ConcurrentHashMap<Long, PendingMuteXfer>()
    val inFlightLibraryItemCopies = java.util.concurrent.ConcurrentHashMap.newKeySet<UUID>()
    val inFlightLibraryFolderCopies = java.util.concurrent.ConcurrentHashMap.newKeySet<UUID>()
    val _activeOutfitOperationFolderId = MutableStateFlow<UUID?>(null)
    val nextXferId = AtomicLong(0x4D555445_00000001L)
    val _rlvaRestrictions = MutableStateFlow<List<RlvaRestriction>>(emptyList())
    val _rlvaVisionSphere = MutableStateFlow(RlvaVisionSphereState.INACTIVE)
    val _rlvaAuditLog = MutableStateFlow<List<RlvaAuditEntry>>(emptyList())
    val _activeGestures = MutableStateFlow<List<ActiveGesture>>(emptyList())
    val _taskInventories = MutableStateFlow<Map<UUID, List<TaskInventoryItem>>>(emptyMap())
    val _taskInventoryStates = MutableStateFlow<Map<UUID, TaskInventoryLoadState>>(emptyMap())
    val _mapItems = MutableStateFlow<Map<Long, Map<Int, List<MapItemInfo>>>>(emptyMap())
    val mapItemsDirty = java.util.concurrent.atomic.AtomicBoolean(false)
    val mapItemLastRequestedMs = ConcurrentHashMap<Pair<Long, Int>, Long>()
    val landmarkResolutionInFlight = ConcurrentHashMap.newKeySet<UUID>()

    // Track item and asset together: a saved replacement must not wait for a stale asset fetch.
    val gestureFetchInFlight = ConcurrentHashMap.newKeySet<Pair<UUID, UUID>>()
    val mapLandmarkResolutionJobs = ConcurrentHashMap.newKeySet<Job>()
    val gestureFetchJobs = ConcurrentHashMap.newKeySet<Job>()
    val gesturePlaybackJobs = ConcurrentHashMap<UUID, Job>()
    var taskInventoryXferTimeoutMs: Long = TASK_INVENTORY_XFER_TIMEOUT_MS
    val activeTaskInvXfers = java.util.concurrent.ConcurrentHashMap<Long, PendingTaskInvXfer>()
    val taskInventoryRefreshJobs = ConcurrentHashMap<Long, Job>()
    val taskDropFolderRefreshJobs = ConcurrentHashMap<UUID, Job>()
    val activeTerrainDownloadXfers = ConcurrentHashMap<Long, ActiveTerrainDownloadXfer>()
    val pendingTerrainUploads = ConcurrentHashMap<String, PendingTerrainUpload>()
    val activeTerrainUploadXfers = ConcurrentHashMap<Long, ActiveTerrainUploadXfer>()
    var terrainRawXferTimeoutMs: Long = DEFAULT_TERRAIN_RAW_XFER_TIMEOUT_MS
    var udpFolderFetchTimeoutMs: Long = 15_000L
    var folderFetchCapWaitTimeoutMs: Long = 5_000L
    var inventoryHttpFetchMaxAttempts: Int = 3
    var rlvaCofSyncTimeoutMs: Long = 1_000L
    var rlvaLinkFetchTimeoutMs: Long = 5_000L
    var rlvaWearablesSyncTimeoutMs: Long = 3_000L
    var udpInventoryCreateTimeoutMs: Long = 1_500L
    var udpInventoryUpdateTimeoutMs: Long = 1_500L
    var udpInventoryFallbackPollAttempts: Int = 6
    var udpInventoryFallbackPollDelayMs: Long = 400L
    var udpInventoryFallbackPollMaxDelayMs: Long = 2_400L
    var udpInventoryCreateMaxRetries: Int = 1
    var inventoryOfferDeliveryTimeoutMs: Long = 3_500L

    /**
     * Live material-edit in-flight guard (design §6, Phase 4 shell; the
     * viewer's `mOverrideInProgress`, llmaterialeditor.cpp:3354-3406): while a
     * commit is in flight the editor drops selection updates, and a second
     * commit is refused rather than interleaved.
     */
    @Volatile var materialEditInFlight = false

    @Volatile var legacyMaterialEditInFlight = false
    val inventoryCallbackSeq = AtomicLong(1L)
    val pendingInventoryUpdates = java.util.concurrent.CopyOnWriteArrayList<PendingInventoryUpdate>()
    val pendingDeRezFolders = java.util.concurrent.ConcurrentHashMap<UUID, PendingDeRez>()
    val inFlightFolderFetches = java.util.concurrent.ConcurrentHashMap<UUID, CompletableDeferred<Unit>>()
    var gestureAnimStartAckTimeoutMs: Long = 1_500L
    var gestureAnimWaitTimeoutMs: Long = 15_000L
    val udpInventoryPacketSender by lazy { session.createUdpInventoryPacketSender() }
    val inventoryRepoLock = Any()

    val udpInventoryDataSource by lazy {
        UdpInventoryDataSource(packetSender = udpInventoryPacketSender)
    }
    val landmarkAssetCache = SynchronizedLruMap<UUID, ParsedLandmarkAsset>(session.tierDefaults.landmarkAssetCacheCap)

    @Volatile
    var effectiveResolvedLandmarksCap: Int = session.tierDefaults.resolvedLandmarksCacheCap.coerceAtLeast(1)
    var lastOutfitsInventoryState: InventoryState? = null
    var lastPublishedLandmarkState: InventoryState? = null
    val taskInventoriesBacking = SynchronizedLruMap<UUID, List<TaskInventoryItem>>(session.tierDefaults.taskInventoryCacheCap)
    val taskInventoryStatesBacking = SynchronizedLruMap<UUID, TaskInventoryLoadState>(session.tierDefaults.taskInventoryCacheCap)
    val scriptRunningStatesBacking =
        SynchronizedLruMap<Pair<UUID, UUID>, ScriptRunStatus>(session.tierDefaults.scriptRunningStatesCacheCap)
    val udpAssetUploader = UdpAssetUploader(
        scope = session.scope,
        sendPacket = { packet -> session.circuit?.send(packet) },
        uploadTimeoutMs = session.udpUploadTimeoutMs,
        xferRetryIntervalMs = session.udpXferRetryIntervalMs,
        xferMaxRetries = session.udpXferMaxRetries,
    )
    val directDeliveryDelegate: DirectDeliverySessionDelegate by lazy { session.createDirectDeliveryDelegate() }
}

internal var ViewerSession.inventoryCrawlJob: Job?
    get() = inventoryState.inventoryCrawlJob
    set(value) {
        inventoryState.inventoryCrawlJob = value
    }
internal var ViewerSession.directDeliveryFolderFetcherOverride: (suspend (UUID, Boolean) -> Unit)?
    get() = inventoryState.directDeliveryFolderFetcherOverride
    set(value) {
        inventoryState.directDeliveryFolderFetcherOverride = value
    }
internal val ViewerSession.folderChildrenIndex get() = inventoryState.folderChildrenIndex
internal val ViewerSession.folderParentIndex get() = inventoryState.folderParentIndex
internal val ViewerSession.folderAccessOrder get() = inventoryState.folderAccessOrder
internal val ViewerSession.activeInventoryPathsByPane get() = inventoryState.activeInventoryPathsByPane
internal val ViewerSession.activeInventoryPath get() = inventoryState.activeInventoryPath
internal var ViewerSession.lastOpenedFolderId: UUID?
    get() = inventoryState.lastOpenedFolderId
    set(value) {
        inventoryState.lastOpenedFolderId = value
    }
internal var ViewerSession.folderIndexDirty: Boolean
    get() = inventoryState.folderIndexDirty
    set(value) {
        inventoryState.folderIndexDirty = value
    }
internal var ViewerSession.folderSkeletonVersion: Long
    get() = inventoryState.folderSkeletonVersion
    set(value) {
        inventoryState.folderSkeletonVersion = value
    }
internal val ViewerSession._resolvedFavoriteLandmarks get() = inventoryState._resolvedFavoriteLandmarks
internal val ViewerSession.landmarkHttpSemaphore get() = inventoryState.landmarkHttpSemaphore
internal val ViewerSession.inFlightLandmarkFetches get() = inventoryState.inFlightLandmarkFetches
internal var ViewerSession.favoriteResolutionJob: Job?
    get() = inventoryState.favoriteResolutionJob
    set(value) {
        inventoryState.favoriteResolutionJob = value
    }
internal val ViewerSession.resolvedLandmarksLock get() = inventoryState.resolvedLandmarksLock
internal val ViewerSession.landmarksNeedingRegionNameByGrid get() = inventoryState.landmarksNeedingRegionNameByGrid
internal val ViewerSession.unresolvedLandmarksByRegionName get() = inventoryState.unresolvedLandmarksByRegionName
internal var ViewerSession.indexedResolvedLandmarksSnapshot: Map<UUID, ResolvedLandmark>
    get() = inventoryState.indexedResolvedLandmarksSnapshot
    set(value) {
        inventoryState.indexedResolvedLandmarksSnapshot = value
    }
internal val ViewerSession._outfitsInventorySnapshot get() = inventoryState._outfitsInventorySnapshot
internal val ViewerSession._placesInventorySnapshot get() = inventoryState._placesInventorySnapshot
internal val ViewerSession._receivedItemsCount get() = inventoryState._receivedItemsCount
internal val ViewerSession._inventoryCreatorNamesRevision get() = inventoryState._inventoryCreatorNamesRevision
internal val ViewerSession.creatorNamesPublishLock get() = inventoryState.creatorNamesPublishLock
internal val ViewerSession.trackedInventoryCreatorIds get() = inventoryState.trackedInventoryCreatorIds
internal val ViewerSession.trackedInventoryCreatorNames get() = inventoryState.trackedInventoryCreatorNames
internal var ViewerSession.inventoryCreatorIdsOverflowed: Boolean
    get() = inventoryState.inventoryCreatorIdsOverflowed
    set(value) {
        inventoryState.inventoryCreatorIdsOverflowed = value
    }
internal var ViewerSession.lastCreatorNamesItemsRef: Map<UUID, List<InventoryItem>>?
    get() = inventoryState.lastCreatorNamesItemsRef
    set(value) {
        inventoryState.lastCreatorNamesItemsRef = value
    }
internal var ViewerSession.lastCreatorNamesKnownNamesRef: Map<UUID, String>?
    get() = inventoryState.lastCreatorNamesKnownNamesRef
    set(value) {
        inventoryState.lastCreatorNamesKnownNamesRef = value
    }
internal val ViewerSession._favoriteWearables get() = inventoryState._favoriteWearables
internal val ViewerSession._favoriteWearableSubfolders get() = inventoryState._favoriteWearableSubfolders
internal val ViewerSession._favoriteWearablesSnapshot get() = inventoryState._favoriteWearablesSnapshot
internal val ViewerSession.favoriteWearablesPublishLock get() = inventoryState.favoriteWearablesPublishLock
internal var ViewerSession.lastPublishedFavoriteWearablesState: InventoryState?
    get() = inventoryState.lastPublishedFavoriteWearablesState
    set(value) {
        inventoryState.lastPublishedFavoriteWearablesState = value
    }
internal var ViewerSession.lastOutfitsFoldersRef: Map<UUID, InventoryFolder>?
    get() = inventoryState.lastOutfitsFoldersRef
    set(value) {
        inventoryState.lastOutfitsFoldersRef = value
    }
internal var ViewerSession.lastOutfitsLibraryRootId: UUID?
    get() = inventoryState.lastOutfitsLibraryRootId
    set(value) {
        inventoryState.lastOutfitsLibraryRootId = value
    }
internal val ViewerSession.landmarkPublishLock get() = inventoryState.landmarkPublishLock
internal var ViewerSession.favoriteLandmarkOrder: List<UUID>
    get() = inventoryState.favoriteLandmarkOrder
    set(value) {
        inventoryState.favoriteLandmarkOrder = value
    }
internal var ViewerSession.lastPublishedFavoriteOrder: List<UUID>
    get() = inventoryState.lastPublishedFavoriteOrder
    set(value) {
        inventoryState.lastPublishedFavoriteOrder = value
    }
internal var ViewerSession.lastPublishedLandmarkIndex: InventoryLandmarkIndex?
    get() = inventoryState.lastPublishedLandmarkIndex
    set(value) {
        inventoryState.lastPublishedLandmarkIndex = value
    }
internal var ViewerSession.lastPublishedFoldersRef: Map<UUID, InventoryFolder>?
    get() = inventoryState.lastPublishedFoldersRef
    set(value) {
        inventoryState.lastPublishedFoldersRef = value
    }
internal var ViewerSession.lastPublishedLibraryRootId: UUID?
    get() = inventoryState.lastPublishedLibraryRootId
    set(value) {
        inventoryState.lastPublishedLibraryRootId = value
    }
internal var ViewerSession.lastPublishedLibraryOwnerId: UUID?
    get() = inventoryState.lastPublishedLibraryOwnerId
    set(value) {
        inventoryState.lastPublishedLibraryOwnerId = value
    }
internal var ViewerSession.lastPublishedFavoritesFolderId: UUID?
    get() = inventoryState.lastPublishedFavoritesFolderId
    set(value) {
        inventoryState.lastPublishedFavoritesFolderId = value
    }
internal var ViewerSession.lastPublishedLandmarkFolderIds: List<UUID>
    get() = inventoryState.lastPublishedLandmarkFolderIds
    set(value) {
        inventoryState.lastPublishedLandmarkFolderIds = value
    }
internal var ViewerSession.lastPublishedLoadedLandmarkFolderIds: Set<UUID>
    get() = inventoryState.lastPublishedLoadedLandmarkFolderIds
    set(value) {
        inventoryState.lastPublishedLoadedLandmarkFolderIds = value
    }
internal var ViewerSession.lastPublishedTrashFolderId: UUID?
    get() = inventoryState.lastPublishedTrashFolderId
    set(value) {
        inventoryState.lastPublishedTrashFolderId = value
    }
internal val ViewerSession._inventoryDeliveries get() = inventoryState._inventoryDeliveries
internal val ViewerSession.offerProvenanceLock get() = inventoryState.offerProvenanceLock
internal val ViewerSession.incomingOfferObjectIds get() = inventoryState.incomingOfferObjectIds
internal val ViewerSession.pendingDeclinedOfferObjectIds get() = inventoryState.pendingDeclinedOfferObjectIds
internal val ViewerSession.activeOfflineDeclinedOfferLookups get() = inventoryState.activeOfflineDeclinedOfferLookups
internal val ViewerSession.offlineDeclinedOfferResolveJobs get() = inventoryState.offlineDeclinedOfferResolveJobs
internal val ViewerSession.offlineDeclinedOfferResolveSemaphore get() = inventoryState.offlineDeclinedOfferResolveSemaphore
internal val ViewerSession.localInventoryTransactions get() = inventoryState.localInventoryTransactions
internal val ViewerSession.confirmedMissingInventoryItemIdsBacking get() = inventoryState.confirmedMissingInventoryItemIdsBacking
internal val ViewerSession.confirmedMissingInventoryItemIds get() = inventoryState.confirmedMissingInventoryItemIds
internal val ViewerSession.lastAppliedSelfCofVersion get() = inventoryState.lastAppliedSelfCofVersion
internal val ViewerSession.outfitFolderResolver get() = inventoryState.outfitFolderResolver
internal var ViewerSession.rlvaSharedEffectsChannel: Channel<RlvaEffect>?
    get() = inventoryState.rlvaSharedEffectsChannel
    set(value) {
        inventoryState.rlvaSharedEffectsChannel = value
    }
internal var ViewerSession.muteXferTimeoutMs: Long
    get() = inventoryState.muteXferTimeoutMs
    set(value) {
        inventoryState.muteXferTimeoutMs = value
    }
internal var ViewerSession.maxTaskInventoryXferBytes: Int
    get() = inventoryState.maxTaskInventoryXferBytes
    set(value) {
        inventoryState.maxTaskInventoryXferBytes = value
    }
internal var ViewerSession.maxMuteListXferBytes: Int
    get() = inventoryState.maxMuteListXferBytes
    set(value) {
        inventoryState.maxMuteListXferBytes = value
    }
internal val ViewerSession.activeMuteXfers get() = inventoryState.activeMuteXfers
internal val ViewerSession.inFlightLibraryItemCopies get() = inventoryState.inFlightLibraryItemCopies
internal val ViewerSession.inFlightLibraryFolderCopies get() = inventoryState.inFlightLibraryFolderCopies
internal val ViewerSession.nextXferId get() = inventoryState.nextXferId
internal val ViewerSession._rlvaVisionSphere get() = inventoryState._rlvaVisionSphere
internal val ViewerSession._rlvaAuditLog get() = inventoryState._rlvaAuditLog
internal val ViewerSession._mapItems get() = inventoryState._mapItems
internal val ViewerSession.mapItemsDirty get() = inventoryState.mapItemsDirty
internal val ViewerSession.mapItemLastRequestedMs get() = inventoryState.mapItemLastRequestedMs
internal val ViewerSession.landmarkResolutionInFlight get() = inventoryState.landmarkResolutionInFlight
internal val ViewerSession.gestureFetchInFlight get() = inventoryState.gestureFetchInFlight
internal val ViewerSession.mapLandmarkResolutionJobs get() = inventoryState.mapLandmarkResolutionJobs
internal val ViewerSession.gestureFetchJobs get() = inventoryState.gestureFetchJobs
internal val ViewerSession.gesturePlaybackJobs get() = inventoryState.gesturePlaybackJobs
internal var ViewerSession.taskInventoryXferTimeoutMs: Long
    get() = inventoryState.taskInventoryXferTimeoutMs
    set(value) {
        inventoryState.taskInventoryXferTimeoutMs = value
    }
internal val ViewerSession.activeTaskInvXfers get() = inventoryState.activeTaskInvXfers
internal val ViewerSession.taskInventoryRefreshJobs get() = inventoryState.taskInventoryRefreshJobs
internal val ViewerSession.taskDropFolderRefreshJobs get() = inventoryState.taskDropFolderRefreshJobs
internal val ViewerSession.activeTerrainDownloadXfers get() = inventoryState.activeTerrainDownloadXfers
internal val ViewerSession.pendingTerrainUploads get() = inventoryState.pendingTerrainUploads
internal val ViewerSession.activeTerrainUploadXfers get() = inventoryState.activeTerrainUploadXfers
internal var ViewerSession.terrainRawXferTimeoutMs: Long
    get() = inventoryState.terrainRawXferTimeoutMs
    set(value) {
        inventoryState.terrainRawXferTimeoutMs = value
    }
internal var ViewerSession.udpFolderFetchTimeoutMs: Long
    get() = inventoryState.udpFolderFetchTimeoutMs
    set(value) {
        inventoryState.udpFolderFetchTimeoutMs = value
    }
internal var ViewerSession.folderFetchCapWaitTimeoutMs: Long
    get() = inventoryState.folderFetchCapWaitTimeoutMs
    set(value) {
        inventoryState.folderFetchCapWaitTimeoutMs = value
    }
internal var ViewerSession.inventoryHttpFetchMaxAttempts: Int
    get() = inventoryState.inventoryHttpFetchMaxAttempts
    set(value) {
        inventoryState.inventoryHttpFetchMaxAttempts = value
    }
internal var ViewerSession.rlvaCofSyncTimeoutMs: Long
    get() = inventoryState.rlvaCofSyncTimeoutMs
    set(value) {
        inventoryState.rlvaCofSyncTimeoutMs = value
    }
internal var ViewerSession.rlvaLinkFetchTimeoutMs: Long
    get() = inventoryState.rlvaLinkFetchTimeoutMs
    set(value) {
        inventoryState.rlvaLinkFetchTimeoutMs = value
    }
internal var ViewerSession.rlvaWearablesSyncTimeoutMs: Long
    get() = inventoryState.rlvaWearablesSyncTimeoutMs
    set(value) {
        inventoryState.rlvaWearablesSyncTimeoutMs = value
    }
internal var ViewerSession.udpInventoryCreateTimeoutMs: Long
    get() = inventoryState.udpInventoryCreateTimeoutMs
    set(value) {
        inventoryState.udpInventoryCreateTimeoutMs = value
    }
internal var ViewerSession.udpInventoryUpdateTimeoutMs: Long
    get() = inventoryState.udpInventoryUpdateTimeoutMs
    set(value) {
        inventoryState.udpInventoryUpdateTimeoutMs = value
    }
internal var ViewerSession.udpInventoryFallbackPollAttempts: Int
    get() = inventoryState.udpInventoryFallbackPollAttempts
    set(value) {
        inventoryState.udpInventoryFallbackPollAttempts = value
    }
internal var ViewerSession.udpInventoryFallbackPollDelayMs: Long
    get() = inventoryState.udpInventoryFallbackPollDelayMs
    set(value) {
        inventoryState.udpInventoryFallbackPollDelayMs = value
    }
internal var ViewerSession.udpInventoryFallbackPollMaxDelayMs: Long
    get() = inventoryState.udpInventoryFallbackPollMaxDelayMs
    set(value) {
        inventoryState.udpInventoryFallbackPollMaxDelayMs = value
    }
internal var ViewerSession.udpInventoryCreateMaxRetries: Int
    get() = inventoryState.udpInventoryCreateMaxRetries
    set(value) {
        inventoryState.udpInventoryCreateMaxRetries = value
    }
internal var ViewerSession.inventoryOfferDeliveryTimeoutMs: Long
    get() = inventoryState.inventoryOfferDeliveryTimeoutMs
    set(value) {
        inventoryState.inventoryOfferDeliveryTimeoutMs = value
    }
internal var ViewerSession.materialEditInFlight: Boolean
    get() = inventoryState.materialEditInFlight
    set(value) {
        inventoryState.materialEditInFlight = value
    }
internal var ViewerSession.legacyMaterialEditInFlight: Boolean
    get() = inventoryState.legacyMaterialEditInFlight
    set(value) {
        inventoryState.legacyMaterialEditInFlight = value
    }
internal val ViewerSession.inventoryCallbackSeq get() = inventoryState.inventoryCallbackSeq
internal val ViewerSession.pendingInventoryUpdates get() = inventoryState.pendingInventoryUpdates
internal val ViewerSession.pendingDeRezFolders get() = inventoryState.pendingDeRezFolders
internal val ViewerSession.inFlightFolderFetches get() = inventoryState.inFlightFolderFetches
internal var ViewerSession.gestureAnimStartAckTimeoutMs: Long
    get() = inventoryState.gestureAnimStartAckTimeoutMs
    set(value) {
        inventoryState.gestureAnimStartAckTimeoutMs = value
    }
internal var ViewerSession.gestureAnimWaitTimeoutMs: Long
    get() = inventoryState.gestureAnimWaitTimeoutMs
    set(value) {
        inventoryState.gestureAnimWaitTimeoutMs = value
    }
internal val ViewerSession.inventoryRepoLock get() = inventoryState.inventoryRepoLock
internal val ViewerSession.udpInventoryDataSource get() = inventoryState.udpInventoryDataSource
internal val ViewerSession.landmarkAssetCache get() = inventoryState.landmarkAssetCache
internal var ViewerSession.effectiveResolvedLandmarksCap: Int
    get() = inventoryState.effectiveResolvedLandmarksCap
    set(value) {
        inventoryState.effectiveResolvedLandmarksCap = value
    }
internal var ViewerSession.lastOutfitsInventoryState: InventoryState?
    get() = inventoryState.lastOutfitsInventoryState
    set(value) {
        inventoryState.lastOutfitsInventoryState = value
    }
internal var ViewerSession.lastPublishedLandmarkState: InventoryState?
    get() = inventoryState.lastPublishedLandmarkState
    set(value) {
        inventoryState.lastPublishedLandmarkState = value
    }
internal val ViewerSession.taskInventoriesBacking get() = inventoryState.taskInventoriesBacking
internal val ViewerSession.taskInventoryStatesBacking get() = inventoryState.taskInventoryStatesBacking
internal val ViewerSession.scriptRunningStatesBacking get() = inventoryState.scriptRunningStatesBacking
internal val ViewerSession.udpAssetUploader get() = inventoryState.udpAssetUploader
internal val ViewerSession.directDeliveryDelegate get() = inventoryState.directDeliveryDelegate
internal var ViewerSession.inventoryOriginScope: SessionOriginScope?
    get() = inventoryState.inventoryOriginScope
    set(value) {
        inventoryState.inventoryOriginScope = value
    }
