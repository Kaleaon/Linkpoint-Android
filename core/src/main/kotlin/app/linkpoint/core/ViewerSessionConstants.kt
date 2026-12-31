package app.linkpoint.core

import app.linkpoint.core.appearance.BakedTextureLayer
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.inventory.AisLinkRequest
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LLWearable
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
    val includeOffline: Boolean = false,
    val results: LinkedHashMap<Pair<Int, Int>, MapBlockInfo> = LinkedHashMap(),
    val done: CompletableDeferred<List<MapBlockInfo>> = CompletableDeferred(),
    @Volatile var preempted: Boolean = false,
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

internal class BakedRgbaBuffer(
    val width: Int,
    val height: Int,
    val rgbaTopDown: ByteArray,
)

internal data class LegacyBakeLayerOutcome(
    val bakeIdx: Int,
    val hashId: UUID,
    val layer: BakedTextureLayer,
    val emptyBom: Boolean = false,
    val clearToDefault: Boolean = false,
    val uploadedId: UUID? = null,
    val bakedRgba: BakedRgbaBuffer? = null,
)

internal class ActiveBakeTextureEntry(
    val deferred: Deferred<J2kImage?>,
    var activeConsumers: Int = 1,
)

internal sealed interface StreamedLayerCompositeOutcome {
    data class Baked(val result: app.linkpoint.core.appearance.AvatarLayerCompositor.CompositeBakeResult) : StreamedLayerCompositeOutcome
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

/** Delay (ms) before issuing `RequestTaskInventory` after a task inventory mutation. */
internal const val TASK_INVENTORY_REFRESH_DELAY_MS = 250L

/** Shared disk cache key prefix for LSL script text assets (`lsltext_id_<uuid>`). */
internal const val LSL_SCRIPT_CACHE_KEY_PREFIX = "lsltext_id_"

/**
 * Build a `ViewerAsset` URL for [paramName]=[assetId], replacing any stale
 * same-name query parameter already present in the capability URL instead of
 * appending a duplicate the simulator might resolve to the stale value.
 * Other query parameters and any fragment are preserved.
 */
internal fun viewerAssetUrl(
    cap: String,
    paramName: String,
    assetId: UUID,
): String {
    val fragment = cap.substringAfter('#', "")
    val base = cap.substringBefore('#')
    val path = base.substringBefore('?')
    val kept = base.substringAfter('?', "")
        .split('&')
        .filter { it.isNotEmpty() && it.substringBefore('=') != paramName }
    val query = (kept + "$paramName=$assetId").joinToString("&")
    return if (fragment.isEmpty()) "$path?$query" else "$path?$query#$fragment"
}

/** Resolution summary recorded when a script prompt expires upon leaving a region. */
internal const val REGION_DEPARTURE_EXPIRY_SUMMARY = "Expired (left region)"

/** Resolution summary recorded when a script dialog is replaced by a newer prompt from the same object. */
internal const val SCRIPT_DIALOG_SUPERSEDED_SUMMARY = "Expired (replaced by newer dialog)"

/** Maximum entries per `ActivateGestures` / `DeactivateGestures` UDP packet. */
internal const val GESTURE_BATCH_SIZE = 255

/** Maximum concurrent landmark resolution / `ViewerAsset` landmark HTTP fetches. */
internal const val LANDMARK_FETCH_CONCURRENCY = 6

/** Default timeout for RAW terrain Xfer download/upload operations. */
internal const val DEFAULT_TERRAIN_RAW_XFER_TIMEOUT_MS: Long = 60_000L

/** Maximum recent one-to-one DM threads hydrated automatically on connect on STANDARD/HIGH_END tiers. */
internal const val MAX_INITIAL_SERVER_DM_THREADS = DeviceTierDefaults.STANDARD_SERVER_DM_INITIAL_PREFETCH_THREADS

/** Minimal retained peer floor kept during [MemoryTrimTier.NORMAL] server DM trimming. */
internal const val SERVER_DM_NORMAL_TRIM_PEER_FLOOR = 1

/** Maximum concurrent `PersistentChatHistoryRequest` HTTP POSTs during initial server DM hydration. */
internal const val SERVER_DM_FETCH_CONCURRENCY = 4

/** Maximum concurrent `ViewerAsset` gesture HTTP fetches during batch activation / login refresh. */
internal const val GESTURE_FETCH_CONCURRENCY = 6

/** Maximum concurrent HTTP requests for multi-folder (`FetchInventoryDescendents2` / `FetchLibDescendents2`) and multi-item (`FetchInventory2` / `FetchLib2` / AISv3) fetches. */
internal const val INVENTORY_FETCH_CONCURRENCY = 4

/** Maximum concurrent `GetExperienceInfo` HTTP batch GETs when hydrating uncached Experience summaries. */
internal const val EXPERIENCE_INFO_FETCH_CONCURRENCY = 4

/** Maximum concurrent UDP `CopyInventoryItem` requests when materializing a starter/library outfit into My Inventory. */
internal const val LIBRARY_OUTFIT_COPY_CONCURRENCY = 6

/** Tolerance (meters) for treating incoming `AvatarAppearance.hoverHeight.z` as confirming a pending override. */
internal const val HOVER_CONFIRM_EPSILON = 0.01f

/** Grace window (ms) after which an unconfirmed local hover override expires so server updates apply. */
internal const val HOVER_OVERRIDE_GRACE_MS = 5_000L

/** Window (ms) for deduplicating optimistic outgoing COF link removals against simulator KillObject confirmations. */
internal const val OPTIMISTIC_COF_DEDUP_WINDOW_MS = 15_000L

/** Window (ms) for matching an outgoing attachWorldObject request to its confirmed simulator ObjectUpdate. */
internal const val WORLD_ATTACH_MATCH_WINDOW_MS = 30_000L
internal const val SIT_TRANSITION_GRACE_MS = 3_000L
internal const val SIT_REQUEST_TIMEOUT_MS = 5_000L
internal const val SIT_AUTOPILOT_TIMEOUT_MS = 15_000L
internal const val MAX_SIT_AUTOPILOT_RE_REQUESTS = 2
internal const val FLY_TRANSITION_GRACE_MS = 3_000L
internal const val STAND_UP_LATCH_MS = 600L
internal const val SIT_ON_GROUND_LATCH_MS = 600L
internal const val AGENT_UPDATE_ACTIVE_MS = 100L
internal const val AGENT_UPDATE_IDLE_MS = BackgroundPowerProfile.FOREGROUND_IDLE_AGENT_UPDATE_INTERVAL_MS
internal const val DEFAULT_PING_INTERVAL_MS = 5_000L
internal const val PASSIVE_CONTROL_FLAGS_MASK =
    AgentControl.FLY or AgentControl.MOUSELOOK or AgentControl.AWAY
internal const val FLIGHT_EXIT_CONTROL_FLAGS_MASK =
    AgentControl.FLY or AgentControl.FAST_UP or AgentControl.UP_POS or AgentControl.UP_NEG
internal const val AUTOPILOT_DIRECTIONAL_CONTROL_FLAGS_MASK =
    AgentControl.AT_POS or
        AgentControl.AT_NEG or
        AgentControl.LEFT_POS or
        AgentControl.LEFT_NEG or
        AgentControl.TURN_LEFT or
        AgentControl.TURN_RIGHT or
        AgentControl.YAW_POS or
        AgentControl.YAW_NEG or
        AgentControl.FAST_AT or
        AgentControl.FAST_LEFT
internal const val MAX_CAP_REFRESHES = 4

/** Seed-gone re-probes (1+2+4+8s backoff, ~15s total) before disconnecting for re-login. */
internal const val MAX_SEED_GONE_PROBES = 4
internal const val MAX_SEED_TRANSIENT_RETRIES = 15
internal const val SEED_FETCH_MAX_BACKOFF_MS = 30_000L
internal const val DEFAULT_EVENT_QUEUE_STALE_TIMEOUT_MS = 90_000L
internal const val DEFAULT_MAX_EVENT_QUEUE_WATCHDOG_RECOVERIES = 2

/**
 * Watchdog restart budget before disconnecting for fresh-seed auto-relogin
 * (issue #32, Joe's call Dec 20, 2026). Once the single-use seed is consumed
 * and an EventQueueGet cap exists, a restart only re-polls the same URL with
 * the preserved ack — if that first restart does not restore polling, a
 * second same-URL restart has nothing new to recover with, so escalate after
 * one failed restart instead of sitting deaf-but-connected for another stall
 * window. Seed-not-consumed paths keep the full budget: they can still mint
 * fresh caps in-session. A successful poll resets the attempt count, so a
 * healthy queue never approaches either limit.
 */
internal fun effectiveEventQueueWatchdogRecoveries(
    maxRecoveries: Int,
    seedConsumed: Boolean,
    hasEventQueueCap: Boolean,
): Int = if (seedConsumed && hasEventQueueCap) minOf(maxRecoveries, 1) else maxRecoveries
internal const val DEFAULT_INVENTORY_UPDATE_CONFIRM_TIMEOUT_MS = 5_000L
internal const val MAX_BUFFERED_TASK_XFER_PACKETS = 64
internal const val TASK_INVENTORY_XFER_TIMEOUT_MS = 10_000L
internal const val MAX_AUTO_SCRIPT_RUNNING_QUERIES = 32
internal const val SCRIPT_RUNNING_QUERY_BATCH_SIZE = 8
internal const val SCRIPT_RUNNING_QUERY_BATCH_DELAY_MS = 50L
internal const val MUTE_XFER_TIMEOUT_MS = 10_000L
internal const val MAX_ACTIVE_MUTE_XFERS = 8
internal const val MAX_TASK_INVENTORY_XFER_BYTES = 4 * 1024 * 1024
internal const val MAX_MUTE_LIST_XFER_BYTES = 1 * 1024 * 1024
internal const val AUTOPILOT_ARRIVAL_Z_TOLERANCE = 3.5f
internal const val AUTOPILOT_VERTICAL_THRUST_Z = 1.5f
internal const val AUTOPILOT_YAW_EMIT_THRESHOLD_RAD = 0.01f
internal const val AUTOPILOT_STALL_TIMEOUT_MS = 5_000L
internal const val AUTOPILOT_VERTICAL_STALL_TIMEOUT_MS = 2_500L
internal const val AUTOPILOT_FLIGHT_SUPPRESSION_COOLDOWN_MS = 500L
internal const val AUTOPILOT_STALL_MIN_PROGRESS_METERS = 0.25f

/** Maximum time to wait for `AgentCachedTextureResponse` during legacy baking before falling back to local compositing. */
internal const val LEGACY_CACHE_WAIT_MS = 1_200L
internal const val DEFAULT_UDP_TRANSFER_TIMEOUT_MS = 10_000L
internal const val DEFAULT_UDP_IMAGE_TIMEOUT_MS = 12_000L
internal const val MAX_UDP_ASSET_BYTES = 1 * 1024 * 1024
internal const val MAX_UDP_ASSET_PACKETS = 2_048
internal const val MAX_UDP_IMAGE_BYTES = 4 * 1024 * 1024
internal const val MAX_UDP_IMAGE_PACKETS = 8_192
internal val ZERO_ALPHA_MASK_IMAGE = app.linkpoint.core.image.J2kImage(
    width = 1,
    height = 1,
    components = 1,
    data = byteArrayOf(0),
)
internal const val MAX_INCOMING_OFFER_IDS = 512
internal const val MAX_PENDING_DECLINED_OFFER_IDS = 512
internal const val PENDING_DECLINED_OFFER_TTL_MS = 60_000L
internal const val MAX_LOCAL_INVENTORY_TX_IDS = 128
internal const val MAP_ITEM_REFRESH_COOLDOWN_MS = 15_000L
