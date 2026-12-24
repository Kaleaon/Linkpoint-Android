package app.linkpoint.core

import app.linkpoint.core.appearance.BakedTextureLayer
import app.linkpoint.core.env.Water
import app.linkpoint.core.inventory.AisLinkRequest
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.ObjectMedia
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID
import kotlin.math.PI

/**
 * A live Second Life session: one UDP circuit, the capability event queue, and the state the UI
 * shows. The UI observes the StateFlows and calls the suspend/plain functions; it never touches
 * packets.
 *
 * Not yet exercised against a live grid (see android-kotlin/README.md): behaviour is covered by
 * unit tests and a loopback fake simulator.
 */
internal const val ARRIVAL_GRACE_MS = 2_500L

/** Delay before re-requesting a teleport after a failed destination arrival handshake. */
internal const val TELEPORT_RETRY_DELAY_MS = 1_000L

/** How long after a re-request a TeleportFailed (before the next TeleportStart) is taken to belong to the replaced attempt. */
internal const val STALE_FAILURE_WINDOW_MS = 45_000L

/** How long to wait for a teleport destination to accept us when the teleport can still be re-requested. */
internal const val TELEPORT_ARRIVAL_TIMEOUT_MS = 12_000L

/** Upper bound for flushing queued arrival updates on departed child circuits before closing them. */
internal const val DEFAULT_CHILD_CIRCUIT_FLUSH_TIMEOUT_MS = 500L

/** Unanswered script dialogs kept in the queue; the oldest are dropped past this (React-Linkpoint's cap). */
internal const val MAX_PENDING_DIALOGS = 25

/** Maximum concurrent active group chat sessions kept joined at once so large group lists never stall mobile networks. */
internal const val MAX_ACTIVE_GROUP_SESSIONS = 16

/** Maximum received group notices retained in session memory. */
internal const val MAX_GROUP_NOTICES = 100

/** ObjectMedia cap fetches launched per object batch; the next batch picks up the rest. */
internal const val MAX_MEDIA_FETCHES_PER_SYNC = 8

/** Water-prim marker fetches launched per object batch; the next batch picks up the rest. */
internal const val MAX_WATER_PRIM_FETCHES_PER_SYNC = 8

/** Cooldown after a failed ObjectMedia cap fetch, so a dead cap does not retry on every object batch. */
internal const val MEDIA_FETCH_COOLDOWN_MS = 30_000L

/** Decoded media frames queued for the render thread; the oldest are dropped past this (like soundEvents' 256). */
internal const val MAX_MEDIA_FRAMES_QUEUED = 256

/** Recent session L$ payment notices retained in memory for the balance & payments dialog. */
internal const val MAX_PAYMENT_NOTICES = 100

/** Recent simulator MeanCollisionAlert events retained in memory. */
internal const val MAX_MEAN_COLLISIONS = 100

/** Default cooldown window for deduplicating repeated collision alerts from the same perpetrator and type. */
internal const val DEFAULT_MEAN_COLLISION_COOLDOWN_MS = 5_000L

/** Coalescing window for high-frequency `ObjectPropertiesFamily` metadata StateFlow snapshots and owner name lookups. */
internal const val OBJECT_METADATA_FLUSH_WINDOW_MS = 75L

/** Coalescing window for high-frequency `MapBlockReply` and `MapItemReply` StateFlow snapshots. */
internal const val MAP_STATE_FLUSH_WINDOW_MS = OBJECT_METADATA_FLUSH_WINDOW_MS

/** Retry interval for re-sending `CompleteAgentMovement` while awaiting `AgentMovementComplete`. */
internal const val DEFAULT_MOVEMENT_RETRY_INTERVAL_MS = 3_000L

internal const val MAX_OBJECT_PROPERTIES_ENTRIES = DeviceTierDefaults.DEFAULT_OBJECT_PROPERTIES_CACHE_CAP
internal const val MAX_OBJECT_OWNERS_ENTRIES = DeviceTierDefaults.DEFAULT_OBJECT_OWNERS_CACHE_CAP
internal const val MAX_GROUP_OWNED_OBJECTS_ENTRIES = DeviceTierDefaults.DEFAULT_GROUP_OWNED_OBJECTS_CACHE_CAP
internal const val MAX_REQUESTED_OBJECT_PROPS_ENTRIES = DeviceTierDefaults.DEFAULT_REQUESTED_OBJECT_PROPS_CACHE_CAP
internal const val MAX_LANDMARK_ASSET_CACHE_ENTRIES = DeviceTierDefaults.DEFAULT_LANDMARK_ASSET_CACHE_CAP
internal const val MAX_KNOWN_NAMES_ENTRIES = DeviceTierDefaults.DEFAULT_KNOWN_NAMES_CACHE_CAP
internal const val MAX_REQUESTED_NAMES_ENTRIES = DeviceTierDefaults.DEFAULT_REQUESTED_NAMES_CACHE_CAP
internal const val MAX_GROUP_NAMES_ENTRIES = DeviceTierDefaults.DEFAULT_GROUP_NAMES_CACHE_CAP
internal const val MAX_REQUESTED_GROUP_NAMES_ENTRIES = DeviceTierDefaults.DEFAULT_REQUESTED_GROUP_NAMES_CACHE_CAP

/**
 * The simulator's time, from SimulatorViewerTimeMessage (design §6). The space-time counter
 * is the message's only effective payload: the official viewer stores it
 * (LLWorld::setSpaceTimeUSec) and dead-reckons it by real elapsed time between messages
 * (llappviewer idle). SunPhase (radians, 0 = 06:00 sunrise) and SunDirection are kept for
 * diagnostics only — the viewer explicitly ignores them; the EEP day cycle comes from
 * wall-clock + day offset, never from this message.
 */
data class ViewerTime(
    val usecSinceStart: Long,
    val secPerDay: Long,
    val secPerYear: Long,
    val sunDirection: FloatArray,
    val sunPhase: Float,
    val sunAngVelocity: FloatArray,
    /** Wall-clock ms when the message arrived, the dead-reckoning anchor. */
    val receivedAtMs: Long,
) {
    /** The space-time counter at [nowMs], dead-reckoned from the last message. */
    fun spaceTimeUsecAt(nowMs: Long): Long = usecSinceStart + (nowMs - receivedAtMs) * 1000

    companion object {
        /** Sun phase (radians) as a clock hour, from the viewer's debug formula (llviewermessage.cpp:3751): 0 rad = 06:00, pi/2 = 12:00, pi = 18:00, 3pi/2 = 00:00. */
        fun sunPhaseToHours(phase: Float): Double {
            val twoPi = 2.0 * PI
            return (((phase / twoPi + 0.25) % 1.0 + 1.0) % 1.0) * 24.0
        }
    }
}

internal data class HeartbeatLoopProgress(
    val completed: Long = 0L,
    val active: Boolean = false,
    val requestedWakeGen: Long = 0L,
    val completedWakeGen: Long = 0L,
)

internal data class PendingDeclinedOffer(
    val assetType: Int,
    val expiresAtMs: Long,
    val allowFetchedInventory: Boolean,
)

internal class PendingUdpTransfer(
    val transferId: UUID,
    val completion: CompletableDeferred<ByteArray?> = CompletableDeferred(),
) {
    var expectedSize: Int? = null
    var finalPacketIndex: Int? = null
    var bufferedBytes: Int = 0

    @Volatile
    var failureStatus: Int? = null
    val packets: MutableMap<Int, ByteArray> = HashMap()
}

internal class PendingUdpImage(
    val imageId: UUID,
    val completion: CompletableDeferred<ByteArray?> = CompletableDeferred(),
) {
    var expectedSize: Int? = null
    var totalPackets: Int? = null
    var bufferedBytes: Int = 0
    val packets: MutableMap<Int, ByteArray> = HashMap()
}

internal class PendingMuteXfer(
    val xferId: Long,
    val filename: String,
    var expectedPacket: Int = 0,
    var declaredSize: Int = -1,
    val buffer: java.io.ByteArrayOutputStream = java.io.ByteArrayOutputStream(),
    var timeoutJob: Job? = null,
)

internal class PendingTaskInvXfer(
    val xferId: Long,
    val taskId: UUID,
    val filename: String,
    var expectedPacket: Int = 0,
    var declaredSize: Int = -1,
    val buffer: java.io.ByteArrayOutputStream = java.io.ByteArrayOutputStream(),
    val futurePackets: MutableMap<Int, Incoming.SendXferPacket> = HashMap(),
    var timeoutJob: Job? = null,
)

internal class PendingTerrainDownload(
    val filename: String,
    val onProgress: (receivedBytes: Int, totalBytes: Int?) -> Unit,
    val completion: CompletableDeferred<ByteArray> = CompletableDeferred(),
) {
    @Volatile var activeXferId: Long? = null
}

internal class ActiveTerrainDownloadXfer(
    val xferId: Long,
    val download: PendingTerrainDownload,
    var expectedPacket: Int = 0,
    var declaredSize: Int = -1,
    val buffer: java.io.ByteArrayOutputStream = java.io.ByteArrayOutputStream(),
    val futurePackets: MutableMap<Int, Incoming.SendXferPacket> = HashMap(),
)

internal class PendingTerrainUpload(
    val filename: String,
    val payload: ByteArray,
    val onProgress: (sentBytes: Int, totalBytes: Int) -> Unit,
    val completion: CompletableDeferred<Unit> = CompletableDeferred(),
) {
    @Volatile var activeXferId: Long? = null
}

internal class ActiveTerrainUploadXfer(
    val xferId: Long,
    val upload: PendingTerrainUpload,
    val chunkSize: Int,
    val totalPackets: Int,
) {
    var currentPacket: Int = 0
    var retryJob: Job? = null
}

internal class MemberRosterBuffer(
    val groupId: UUID,
    val requestId: UUID,
) {
    val entries = LinkedHashMap<UUID, GroupMember>()
    val pendingNameRequests = LinkedHashSet<UUID>()
    var totalCount: Int = 0
    var receivedCount: Int = 0
    var totalContribution: Int = 0
    var truncated: Boolean = false
    var queuedNameRequestCount: Int = 0
}

internal class RoleRosterBuffer(
    val groupId: UUID,
    val requestId: UUID,
) {
    val entries = LinkedHashMap<UUID, GroupRoleData>()
    var totalCount: Int = 0
}

internal sealed interface UdpLinkReply {
    data class Approved(val itemId: UUID?) : UdpLinkReply
    data object Rejected : UdpLinkReply
}

internal data class PendingLinkRequest(
    val callbackId: Long,
    val transactionId: UUID,
    val folderId: UUID,
    val targetId: UUID,
    val deferred: CompletableDeferred<UdpLinkReply>,
)

internal data class PendingOutgoingVoiceCall(
    val sessionId: UUID,
    val label: String,
    val isGroupCall: Boolean,
)

internal data class SessionIdentity(val agentId: UUID, val sessionId: UUID)

internal class RegionNameSearchWait(
    val query: String,
    val results: LinkedHashMap<Pair<Int, Int>, MapBlockInfo> = LinkedHashMap(),
    val done: CompletableDeferred<List<MapBlockInfo>> = CompletableDeferred(),
)

/**
 * Circuits to neighbouring simulators ("child agents"). A grid tells us about them with EnableSimulator and expects
 * us to open a circuit to each (UseCircuitCode) so that a region crossing or teleport can hand our agent over;
 * without them OpenSim answers a crossing with "agent update failed".
 */
internal class Child(
    val circuit: Circuit,
    @Volatile var job: Job? = null,
    val openedAt: Long,
    val circuitCode: Int,
    @Volatile var handshake: Received?,
    @Volatile var handle: Long? = null,
    @Volatile var regionSizeX: Float? = null,
    @Volatile var regionSizeY: Float? = null,
) {
    /** True once the neighbour has sent us anything: its side of the child agent exists. */
    @Volatile var heard = false
}

internal data class PendingChild(
    val circuitCode: Int,
    val handle: Long? = null,
    val regionSizeX: Float? = null,
    val regionSizeY: Float? = null,
)

internal data class PendingInventoryUpdate(
    val callbackId: Long,
    val transactionId: UUID,
    val itemId: UUID,
    val expectedAssetId: UUID,
    val deferred: CompletableDeferred<InventoryItem>,
)

internal data class PendingDeRez(
    val destFolderId: UUID?,
    val destFolderType: Int,
    val refreshLocalFolder: Boolean = true,
)

internal data class PendingNoCopyRez(
    val itemId: UUID,
    val parentId: UUID,
    val reconcileJob: Job,
) {
    @Volatile var inReconcileFetch: Boolean = false
}

internal data class ValidatedBatchCopyRequest(
    val originalIndex: Int,
    val source: InventoryItem,
    val sourceOwnerId: UUID,
    val isLibrarySource: Boolean,
    val cleanName: String,
    val expectedName: String,
)

internal sealed interface BatchCopyWorkerOutcome {
    data class Direct(val copiedId: UUID) : BatchCopyWorkerOutcome
    data object NeedsFolderRefresh : BatchCopyWorkerOutcome
    data class Failed(val error: Exception) : BatchCopyWorkerOutcome
}

internal data class ValidatedBatchLinkEntry(
    val originalIndex: Int,
    val request: InventoryLinkBatchRequest,
    val resolvedTargetId: UUID,
    val source: InventoryItem?,
    val cleanName: String,
    val linkInvType: Int,
    val linkDescription: String,
    val aisRequest: AisLinkRequest,
) {
    val displayName: String get() = source?.name ?: cleanName
}

internal data class PendingSitRequest(
    val targetId: UUID,
    val offset: Vec3,
    val requestedAtMs: Long,
    val deadlineMs: Long,
    val response: Incoming.AvatarSitResponse? = null,
    val awaitingAutoPilotArrival: Boolean = false,
    val rlvaForced: Boolean = false,
    val requiresFreshSitRequest: Boolean = false,
    val reRequestCount: Int = 0,
)

internal data class SitReRequest(
    val targetId: UUID,
    val offset: Vec3,
    val rlvaForced: Boolean,
    val reRequestCount: Int,
)

internal data class ResolvedWorldObjectTarget(
    val localId: Long,
    val obj: SimObject?,
)

internal sealed interface PreparedObjectPurchase {
    data class Rejected(val result: BuyObjectResult) : PreparedObjectPurchase

    data class Ready(
        val targetLocalId: Long,
        val resolvedObjectId: UUID?,
        val resolvedName: String,
        val baseFolder: UUID,
    ) : PreparedObjectPurchase
}

internal data class PendingLegacyBakeLayer(
    val bakeIdx: Int,
    val hashId: UUID,
    val layer: BakedTextureLayer,
)

internal data class LegacyBakeLayerOutcome(
    val bakeIdx: Int,
    val hashId: UUID,
    val layer: BakedTextureLayer,
    val emptyBom: Boolean = false,
    val clearToDefault: Boolean = false,
    val uploadedId: UUID? = null,
)

internal class ActiveBakeTextureEntry(
    val deferred: Deferred<ByteArray?>,
    var activeConsumers: Int = 1,
)

internal sealed interface StreamedLayerCompositeOutcome {
    data class Baked(val j2kBytes: ByteArray) : StreamedLayerCompositeOutcome
    data object Empty : StreamedLayerCompositeOutcome
    data object Failed : StreamedLayerCompositeOutcome
}

internal enum class LayerTexturePresence {
    HAS_TEXTURE,
    NO_TEXTURE,
    FETCH_FAILED,
}

internal sealed interface WearableAssetFetchOutcome {
    data class Success(val wearable: LLWearable) : WearableAssetFetchOutcome
    data class Failure(
        val httpDetail: String?,
        val udpDetail: String,
        val cause: Throwable? = null,
    ) : WearableAssetFetchOutcome
}

internal data class BatchedLinkCreationOutcome(
    val confirmedCount: Int,
    val unconfirmedCount: Int,
    val failedCount: Int,
    val needsFolderRefresh: Boolean,
    val firstError: Throwable?,
) {
    val savedCount: Int get() = confirmedCount + unconfirmedCount
}

/**
 * Wear an outfit folder (fetching contents if needed) and return a typed [OutfitActionResult]
 * that distinguishes disconnected state, RLVa denials, empty folders, pending wearable sync,
 * and folder load failures.
 */
internal sealed interface WearOutfitPhase1Result {
    data class Completed(val result: OutfitActionResult) : WearOutfitPhase1Result
    data class NeedsLibraryMaterialization(
        val sourceFolderName: String,
        val personalParentId: UUID?,
        val wearableEntries: List<Pair<WearableType, InventoryItem>>,
        val attachmentItems: List<InventoryItem>,
        val gestureItems: List<InventoryItem>,
        val totalUnresolved: Int,
        val limitExceeded: Boolean,
        val attachmentsBlockedByRlva: Boolean,
    ) : WearOutfitPhase1Result
}

internal data class MaterializedLibraryOutfit(
    val wearableEntries: List<Pair<WearableType, InventoryItem>>,
    val wearableItems: List<InventoryItem>,
    val attachmentItems: List<InventoryItem>,
    val gestureItems: List<InventoryItem>,
    val failureMessage: String? = null,
)

internal data class LibraryCopyRequest(
    val source: InventoryItem,
    val targetFolderId: UUID,
    val sourceOwnerId: UUID,
)

internal sealed interface LibraryCopyOutcome {
    data class Direct(val copiedId: UUID) : LibraryCopyOutcome
    data object NeedsFolderRefresh : LibraryCopyOutcome
    data class Failed(val error: Throwable) : LibraryCopyOutcome
}

internal data class WearOutfitPlan(
    val updatedWearables: LinkedHashMap<WearableType, MutableList<WornWearable>>,
    val removedWearableIds: HashSet<UUID>,
    val lockedWearableTargetIds: HashSet<UUID>,
    val appliedWearableEntries: List<Pair<WearableType, InventoryItem>>,
    val appliedWearableItems: List<InventoryItem>,
    val validatedAttachmentItems: List<InventoryItem>,
    val validatedGestureItems: List<InventoryItem>,
    val unresolvedWearables: Int,
    val totalUnresolved: Int,
    val limitExceeded: Boolean,
    val rlvaBlockedCount: Int,
    val attachmentsBlockedByRlva: Boolean,
) {
    val totalValidated: Int
        get() = appliedWearableItems.size + validatedAttachmentItems.size + validatedGestureItems.size
}

internal data class AppearanceDirtyState(
    val layers: Set<Pair<WearableType, UUID?>> = emptySet(),
    val allSlotsLegacy: Boolean = false,
) {
    val slots: Set<WearableType> = layers.mapTo(LinkedHashSet()) { it.first }
}

internal sealed interface RezItemValidation {
    data class Valid(val resolved: InventoryItem) : RezItemValidation
    data class Invalid(
        val result: OutfitActionResult,
        val errorMessage: String,
        val typedReason: SessionNoticeReason,
        val emitNoticeInResult: Boolean = false,
    ) : RezItemValidation
}

/**
 * Batch wear/attach all wearable (`assetType` 5, 13) and attachment (`assetType` 6, 49) items inside
 * [folderId] (e.g. a Received Items shopping folder). Wearables are sent via `AgentWearablesUpdate`
 * and `AgentIsNowWearing` + COF link sync; objects/meshes use `RezSingleAttachmentFromInv`.
 * Returns the number of items dispatched.
 */
internal data class PreparedFolderOutfitItems(
    val inv: InventoryState,
    val updatedWearables: LinkedHashMap<WearableType, MutableList<WornWearable>>,
    val appliedWearableEntries: List<Pair<WearableType, InventoryItem>>,
    val appliedWearables: List<InventoryItem>,
    val modifiedStackableSlots: LinkedHashSet<WearableType>,
    val replacedIds: HashSet<UUID>,
    val attachmentRawItems: List<InventoryItem>,
    val attachments: List<InventoryItem>,
    val rlvaBlocked: Boolean,
    val unsyncedWearablesSkipped: Boolean,
    val limitNotified: Boolean,
)

internal sealed interface FolderOutfitPhase1Result {
    data class Completed(val result: OutfitActionResult) : FolderOutfitPhase1Result

    data class NeedsLibraryMaterialization(val prepared: PreparedFolderOutfitItems) : FolderOutfitPhase1Result
}

internal data class OfferNotifParts(
    val title: String,
    val subtitle: String,
    val body: String,
    val senderId: String?,
    val senderName: String?,
    val isObject: Boolean,
    val offerSubtype: NotificationOfferSubtype,
)

internal data class ActiveTouchGrab(
    val localId: Long,
    val objectId: UUID,
    val lastUpdateMs: Long,
    val faceIndex: Int,
    val position: Vec3,
    val uv: Vec3,
    val st: Vec3,
    val normal: Vec3 = Vec3.ZERO,
    val binormal: Vec3 = Vec3.ZERO,
)

internal data class GroupRosterSnapshot(
    val members: List<GroupMember>,
    val totalCount: Int,
    val totalContribution: Int,
    val truncated: Boolean,
    val pendingNames: List<UUID>,
)

internal enum class PendingSitTarget {
    STAND,
    GROUND,
    OBJECT,
}

internal data class PendingObjectSitTransition(
    val targetId: UUID,
    val expectedLinksetRootLocalId: Long?,
    val priorParentLocalId: Long,
    val candidateSitCamera: SitCameraConfig?,
    val previousSitCamera: SitCameraConfig?,
    val staged: Boolean,
)

// The null UUID and the blank/invisible/default-avatar/BoM texture sentinels can never
// name a notecard, landmark, or LSL text asset: a slot carrying one
// (corrupt or hand-edited data) has no asset to fetch, so never serve a
// poisoned disk entry or download ?notecard_id=/landmark_id=/lsltext_id=
// for it. Same sentinel set the mesh/material/anim/settings/sound
// fetchers refuse.
internal fun isSentinelTextAssetId(assetId: UUID): Boolean = assetId == Messages.NULL_UUID ||
    assetId == FaceAppearance.BLANK_ID ||
    AvatarTextureSlots.isInvisibleTexture(assetId) ||
    assetId == AvatarTextureSlots.IMG_DEFAULT_AVATAR ||
    AvatarTextureSlots.isBomSentinel(assetId)
