package app.linkpoint.core

import app.linkpoint.core.chat.TypingPeerTracker
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** Cohesive internal appearance state holder owned by [ViewerSession]. */
internal class ViewerSessionAppearanceState(
    private val session: ViewerSession,
) {
    val _avatarNames = MutableStateFlow<Map<UUID, AvatarName>>(emptyMap())
    val avatarGroupsLock = Any()
    val _avatarGroups = MutableStateFlow<Map<UUID, List<AvatarGroupEntry>>>(emptyMap())
    val outfitsPublishLock = Any()
    var lastOutfitsLinkTargetMap: Map<UUID, TrackedOutfitsLinkTarget> = emptyMap()
    val wornWearablesStore = WornWearablesStore()
    val _appearanceSaveActive = MutableStateFlow(false)
    val wearablesSynced: StateFlow<Boolean> = wornWearablesStore.wearablesSynced
    val wearablesRequestSent = AtomicBoolean(false)
    val wornAttachmentTracker = WornAttachmentTracker()
    val legacyBakeTracker = LegacyBakeTracker()
    val legacyBakeMutex = kotlinx.coroutines.sync.Mutex()
    val appearanceSaveJob = java.util.concurrent.atomic.AtomicReference<Job?>(null)
    val uiAppearanceSaveJob = java.util.concurrent.atomic.AtomicReference<Job?>(null)
    val appearanceSaveMutex = kotlinx.coroutines.sync.Mutex()
    val cachedTextureSerial = AtomicInteger(1)
    val cachedTextureWaits = ConcurrentHashMap<Int, CompletableDeferred<Incoming.AgentCachedTextureResponse>>()
    val legacyBakeCache = LegacyBakeCache()
    val lastBakedTextures: ConcurrentHashMap<Int, UUID>
        get() = legacyBakeCache.bakedTextures
    val lastBakeCacheHashes: ConcurrentHashMap<Int, UUID>
        get() = legacyBakeCache.bakeCacheHashes
    val _typingPeers = MutableStateFlow<Set<UUID>>(emptySet())
    val typingPeerTracker = TypingPeerTracker()
    val _localTypingPeers = MutableStateFlow<Map<UUID, String>>(emptyMap())
    val localTypingPeerTracker = TypingPeerTracker()
    val localTypingLock = Any()
    val outgoingTypingLock = Any()
    var localTypingIndicatorSent = false

    @Volatile
    var agentStateFlags: Int = 0
    var activeTypingAnimationId: UUID? = null
    val outgoingImTypingPeers = mutableSetOf<UUID>()
    val _selfAnimationSources = MutableStateFlow<List<UUID>>(emptyList())
    val _selfActiveAnimations = MutableStateFlow<Set<UUID>>(emptySet())
    val _simulatorAnimationEpoch = MutableStateFlow(0L)
    val localAnimationTracker = LocalAnimationTracker()
    val outfitMutationMutex = kotlinx.coroutines.sync.Mutex()
    val outfitMutationStateLock = Any()
    var outfitMutationGeneration = 0L
    val _isOutfitMutationBusy = MutableStateFlow(false)
    val avatarNamesDirty = java.util.concurrent.atomic.AtomicBoolean(false)
    val appearanceSerial = AtomicLong(1L)
    val legacyBakeRetainedTextureCountBacking = java.util.concurrent.atomic.AtomicInteger(0)
    val hoverOverrideLock = Any()

    @Volatile var localHoverHeightOverrideSetAtMs: Long = 0L
    val authoritativeHoverSeq = AtomicLong(0L)
    val _authoritativeSelfHoverHeight = MutableStateFlow<Pair<Long, Float>?>(null)

    @Volatile var hoverPreferencesJob: Job? = null
    val appearanceDirtyLock = Any()
    val _dirtyAppearanceLayers = MutableStateFlow<Set<Pair<WearableType, UUID?>>>(emptySet())
    val _dirtyAppearanceSlots = MutableStateFlow<Set<WearableType>>(emptySet())
    val _appearanceEditingDirty = MutableStateFlow(false)
    val _appearanceDraftResetRevision = MutableStateFlow(0L)
    val _appearanceDraftSlotInvalidations = MutableSharedFlow<ViewerSession.AppearanceSlotInvalidation>(
        extraBufferCapacity = 64,
    )
    val _lookAtPrivacyPolicy = MutableStateFlow(LookAtPrivacyPolicy())
    val lookAtEffectId: UUID = UUID.randomUUID()
    val lookAtTargetsLock = Any()
    val lookAtTargetsBySource = LinkedHashMap<UUID, LookAtTargetState>()
    val _lookAtTargets = MutableStateFlow<List<LookAtTargetState>>(emptyList())
    val _privatePointAtTarget = MutableStateFlow(false)
    val pointAtEffectId: UUID = UUID.randomUUID()
    val pointAtTargetsLock = Any()
    val pointAtTargetsBySource = LinkedHashMap<UUID, PointAtTargetState>()
    val _pointAtTargets = MutableStateFlow<List<PointAtTargetState>>(emptyList())
    val outgoingPointAtLock = Any()
    var lastPointAtSentAtMs: Long = Long.MIN_VALUE
    var hasActiveOutgoingPointAt: Boolean = false
    val avatarGroupsBacking = SynchronizedLruMap<UUID, List<AvatarGroupEntry>>(session.tierDefaults.avatarGroupsCacheCap)
    val _appearanceSyncState = MutableStateFlow<AppearanceSyncState>(AppearanceSyncState.Idle)
    var hoverClockMs: () -> Long = System::currentTimeMillis
    var appearanceDirtyState = AppearanceDirtyState()
    val attachmentStateReconciler: AttachmentStateReconciler by lazy { session.createAttachmentStateReconciler() }
    val attachmentRlvaGate: AttachmentRlvaGate by lazy { session.createAttachmentRlvaGate() }
    val inventoryRlvaGuard: InventoryRlvaGuard by lazy { InventoryRlvaGuard(session.rlva) }
    val cofCoordinator: CofSyncCoordinator by lazy { session.createCofCoordinator() }
    val localOneShotAnimationCoordinator: LocalOneShotAnimationCoordinator by lazy { session.createLocalOneShotAnimationCoordinator() }
}

internal val ViewerSession.avatarGroupsLock get() = appearanceState.avatarGroupsLock
internal val ViewerSession.outfitsPublishLock get() = appearanceState.outfitsPublishLock
internal var ViewerSession.lastOutfitsLinkTargetMap: Map<UUID, TrackedOutfitsLinkTarget>
    get() = appearanceState.lastOutfitsLinkTargetMap
    set(value) {
        appearanceState.lastOutfitsLinkTargetMap = value
    }
internal val ViewerSession._appearanceSaveActive get() = appearanceState._appearanceSaveActive
internal val ViewerSession.wearablesSynced get() = appearanceState.wearablesSynced
internal val ViewerSession.wearablesRequestSent get() = appearanceState.wearablesRequestSent
internal val ViewerSession.wornAttachmentTracker get() = appearanceState.wornAttachmentTracker
internal val ViewerSession.legacyBakeTracker get() = appearanceState.legacyBakeTracker
internal val ViewerSession.legacyBakeMutex get() = appearanceState.legacyBakeMutex
internal val ViewerSession.appearanceSaveJob get() = appearanceState.appearanceSaveJob
internal val ViewerSession.uiAppearanceSaveJob get() = appearanceState.uiAppearanceSaveJob
internal val ViewerSession.appearanceSaveMutex get() = appearanceState.appearanceSaveMutex
internal val ViewerSession.cachedTextureSerial get() = appearanceState.cachedTextureSerial
internal val ViewerSession.cachedTextureWaits get() = appearanceState.cachedTextureWaits
internal val ViewerSession.legacyBakeCache get() = appearanceState.legacyBakeCache

internal fun ViewerSession.invalidateLegacyBakeCache(
    regionGeneration: Long = appearanceBakeCoordinator.currentRegionGeneration(),
    cancelPendingWaits: Boolean = true,
) {
    if (cancelPendingWaits) {
        val waiters = cachedTextureWaits.values.toList()
        cachedTextureWaits.clear()
        waiters.forEach { it.cancel() }
    }
    legacyBakeCache.invalidate(regionGeneration)
}
internal val ViewerSession._typingPeers get() = appearanceState._typingPeers
internal val ViewerSession.typingPeerTracker get() = appearanceState.typingPeerTracker
internal val ViewerSession.localTypingPeerTracker get() = appearanceState.localTypingPeerTracker
internal val ViewerSession.localTypingLock get() = appearanceState.localTypingLock
internal val ViewerSession.outgoingTypingLock get() = appearanceState.outgoingTypingLock
internal var ViewerSession.localTypingIndicatorSent: Boolean
    get() = appearanceState.localTypingIndicatorSent
    set(value) {
        appearanceState.localTypingIndicatorSent = value
    }
internal var ViewerSession.agentStateFlags: Int
    get() = appearanceState.agentStateFlags
    set(value) {
        appearanceState.agentStateFlags = value
    }
internal var ViewerSession.activeTypingAnimationId: UUID?
    get() = appearanceState.activeTypingAnimationId
    set(value) {
        appearanceState.activeTypingAnimationId = value
    }
internal val ViewerSession.outgoingImTypingPeers get() = appearanceState.outgoingImTypingPeers
internal val ViewerSession._selfAnimationSources get() = appearanceState._selfAnimationSources
internal val ViewerSession._selfActiveAnimations get() = appearanceState._selfActiveAnimations
internal val ViewerSession._simulatorAnimationEpoch get() = appearanceState._simulatorAnimationEpoch
internal val ViewerSession.localAnimationTracker get() = appearanceState.localAnimationTracker
internal val ViewerSession.outfitMutationStateLock get() = appearanceState.outfitMutationStateLock
internal var ViewerSession.outfitMutationGeneration: Long
    get() = appearanceState.outfitMutationGeneration
    set(value) {
        appearanceState.outfitMutationGeneration = value
    }
internal val ViewerSession.avatarNamesDirty get() = appearanceState.avatarNamesDirty
internal val ViewerSession.appearanceSerial get() = appearanceState.appearanceSerial
internal val ViewerSession.legacyBakeRetainedTextureCountBacking get() = appearanceState.legacyBakeRetainedTextureCountBacking
internal val ViewerSession.hoverOverrideLock get() = appearanceState.hoverOverrideLock
internal var ViewerSession.localHoverHeightOverrideSetAtMs: Long
    get() = appearanceState.localHoverHeightOverrideSetAtMs
    set(value) {
        appearanceState.localHoverHeightOverrideSetAtMs = value
    }
internal val ViewerSession.authoritativeHoverSeq get() = appearanceState.authoritativeHoverSeq
internal val ViewerSession._authoritativeSelfHoverHeight get() = appearanceState._authoritativeSelfHoverHeight
internal var ViewerSession.hoverPreferencesJob: Job?
    get() = appearanceState.hoverPreferencesJob
    set(value) {
        appearanceState.hoverPreferencesJob = value
    }
internal val ViewerSession.appearanceDirtyLock get() = appearanceState.appearanceDirtyLock
internal val ViewerSession._dirtyAppearanceLayers get() = appearanceState._dirtyAppearanceLayers
internal val ViewerSession._dirtyAppearanceSlots get() = appearanceState._dirtyAppearanceSlots
internal val ViewerSession._appearanceEditingDirty get() = appearanceState._appearanceEditingDirty
internal val ViewerSession._appearanceDraftResetRevision get() = appearanceState._appearanceDraftResetRevision
internal val ViewerSession._appearanceDraftSlotInvalidations get() = appearanceState._appearanceDraftSlotInvalidations
internal val ViewerSession._lookAtPrivacyPolicy get() = appearanceState._lookAtPrivacyPolicy
internal val ViewerSession.lookAtEffectId get() = appearanceState.lookAtEffectId
internal val ViewerSession.lookAtTargetsLock get() = appearanceState.lookAtTargetsLock
internal val ViewerSession.lookAtTargetsBySource get() = appearanceState.lookAtTargetsBySource
internal val ViewerSession._lookAtTargets get() = appearanceState._lookAtTargets
internal val ViewerSession._privatePointAtTarget get() = appearanceState._privatePointAtTarget
internal val ViewerSession.pointAtEffectId get() = appearanceState.pointAtEffectId
internal val ViewerSession.pointAtTargetsLock get() = appearanceState.pointAtTargetsLock
internal val ViewerSession.pointAtTargetsBySource get() = appearanceState.pointAtTargetsBySource
internal val ViewerSession._pointAtTargets get() = appearanceState._pointAtTargets
internal val ViewerSession.outgoingPointAtLock get() = appearanceState.outgoingPointAtLock
internal var ViewerSession.lastPointAtSentAtMs: Long
    get() = appearanceState.lastPointAtSentAtMs
    set(value) {
        appearanceState.lastPointAtSentAtMs = value
    }
internal var ViewerSession.hasActiveOutgoingPointAt: Boolean
    get() = appearanceState.hasActiveOutgoingPointAt
    set(value) {
        appearanceState.hasActiveOutgoingPointAt = value
    }
internal val ViewerSession.avatarGroupsBacking get() = appearanceState.avatarGroupsBacking
internal var ViewerSession.hoverClockMs: () -> Long
    get() = appearanceState.hoverClockMs
    set(value) {
        appearanceState.hoverClockMs = value
    }
internal var ViewerSession.appearanceDirtyState: AppearanceDirtyState
    get() = appearanceState.appearanceDirtyState
    set(value) {
        appearanceState.appearanceDirtyState = value
    }
internal val ViewerSession.attachmentRlvaGate get() = appearanceState.attachmentRlvaGate
internal val ViewerSession.inventoryRlvaGuard get() = appearanceState.inventoryRlvaGuard
internal val ViewerSession.localOneShotAnimationCoordinator get() = appearanceState.localOneShotAnimationCoordinator
