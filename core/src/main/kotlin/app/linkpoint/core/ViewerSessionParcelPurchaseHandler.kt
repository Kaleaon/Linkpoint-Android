package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.FT_LANDMARK
import app.linkpoint.core.ViewerSession.Companion.MAX_TERRAIN_RAW_DOWNLOAD_BYTES
import app.linkpoint.core.ViewerSession.Companion.TERRAIN_RAW_SIZE_BYTES
import app.linkpoint.core.ViewerSession.Companion.sortRegionSearchResults
import app.linkpoint.core.chat.ChatOutboundPipeline
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.parcel.ParcelPropertiesRequestIntent
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.MaterialUpdate
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.applyMaterialIdUpdates
import app.linkpoint.core.tools.LandmarkAssetParser
import app.linkpoint.core.tools.LandmarkParser
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.ResolvedFavoriteLandmark
import app.linkpoint.core.tools.ResolvedFavoritesSnapshot
import app.linkpoint.core.tools.ResolvedLandmark
import kotlinx.coroutines.*
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.put
import java.util.UUID

/**
 * Validate and transmit a confirmed land purchase (`ParcelBuy`, Low 213) for personal or group
 * ownership, immediately log a [PaymentNotice], and request a live balance refresh. Rejects
 * invalid, unauthorized, over-balance, or unaccepted-covenant purchases locally without
 * transmitting any packet.
 */
internal fun ViewerSession.buyCurrentParcelImpl(
    buyForGroup: Boolean = false,
    groupId: UUID? = null,
    covenantLoaded: Boolean = false,
    covenantAccepted: Boolean = false,
): ParcelPurchaseSubmissionResult {
    if (_state.value != ConnectionState.CONNECTED || circuit == null) {
        return ParcelPurchaseSubmissionResult.Disconnected
    }
    val cur = _parcel.value
    val selectedGroup = if (buyForGroup) {
        val targetGid = groupId ?: _activeGroupId.value
        targetGid?.let { gid -> _groups.value.firstOrNull { it.id == gid } }
    } else {
        null
    }
    val validation = ParcelPurchaseValidator.validatePurchase(
        parcel = cur,
        selfId = selfId,
        currentBalance = _balance.value,
        buyForGroup = buyForGroup,
        selectedGroup = selectedGroup,
        covenantId = _estateCovenant.value?.covenantId,
        covenantLoaded = covenantLoaded,
        covenantAccepted = covenantAccepted,
    )
    if (validation !is ParcelPurchaseValidationResult.Valid) {
        return ParcelPurchaseSubmissionResult.Rejected(validation)
    }
    val parcel = cur!!
    val effectiveGroupId = if (buyForGroup) selectedGroup!!.id else Messages.NULL_UUID
    val parcelLabel = parcel.name.ifBlank { "Parcel" }
    val desc = if (buyForGroup) {
        "Land purchase for group ${selectedGroup!!.name} (${parcel.areaSqm} m²)"
    } else {
        "Land purchase (${parcel.areaSqm} m²)"
    }
    val notice = PaymentNotice(
        id = nextId(),
        direction = PaymentDirection.OUTGOING,
        status = PaymentStatus.SENT,
        targetId = parcel.ownerId,
        targetName = parcelLabel,
        isResident = false,
        ownerName = parcel.ownerId?.let { if (parcel.ownerIsGroup) resolveGroupNameOrNull(it) else names[it] },
        amount = validation.price,
        description = desc,
        timestampMs = clock(),
    )
    _paymentNotices.update { (listOf(notice) + it).take(MAX_PAYMENT_NOTICES) }
    circuit!!.send(
        Messages.parcelBuy(
            agentId = agentId,
            sessionId = sessionId,
            localId = parcel.localId,
            price = validation.price,
            area = parcel.areaSqm.coerceAtLeast(0),
            groupId = effectiveGroupId,
            finalBuy = true,
            isGroupOwned = buyForGroup,
            removeContribution = false,
        ),
    )
    circuit!!.send(Messages.moneyBalanceRequest(agentId, sessionId))
    system("Sent parcel purchase request for \"$parcelLabel\" (L$ ${validation.price})")
    return ParcelPurchaseSubmissionResult.Sent(notice)
}

/**
 * Validate and transmit a confirmed parcel access pass purchase (`ParcelBuyPass`, Low 206),
 * log a [PaymentNotice], and request a live balance refresh.
 */
internal fun ViewerSession.buyParcelPassImpl(): ParcelPurchaseSubmissionResult {
    if (_state.value != ConnectionState.CONNECTED || circuit == null) {
        return ParcelPurchaseSubmissionResult.Disconnected
    }
    val cur = _parcel.value
    val validation = ParcelPurchaseValidator.validatePassPurchase(
        parcel = cur,
        currentBalance = _balance.value,
    )
    if (validation !is ParcelPurchaseValidationResult.Valid) {
        return ParcelPurchaseSubmissionResult.Rejected(validation)
    }
    val parcel = cur!!
    val parcelLabel = parcel.name.ifBlank { "Parcel" }
    val durationLabel = if (parcel.passHours > 0f) {
        val formatted = if (parcel.passHours % 1f == 0f) "${parcel.passHours.toInt()}h" else "${parcel.passHours}h"
        "Parcel access pass ($formatted)"
    } else {
        "Parcel access pass"
    }
    val notice = PaymentNotice(
        id = nextId(),
        direction = PaymentDirection.OUTGOING,
        status = PaymentStatus.SENT,
        targetId = parcel.ownerId,
        targetName = parcelLabel,
        isResident = false,
        ownerName = parcel.ownerId?.let { if (parcel.ownerIsGroup) resolveGroupNameOrNull(it) else names[it] },
        amount = validation.price,
        description = durationLabel,
        timestampMs = clock(),
    )
    _paymentNotices.update { (listOf(notice) + it).take(MAX_PAYMENT_NOTICES) }
    circuit!!.send(Messages.parcelBuyPass(agentId, sessionId, parcel.localId))
    circuit!!.send(Messages.moneyBalanceRequest(agentId, sessionId))
    system("Bought parcel access pass for \"$parcelLabel\" (L$ ${validation.price})")
    return ParcelPurchaseSubmissionResult.Sent(notice)
}

internal fun ViewerSession.reclaimCurrentParcelImpl() {
    requireConnected()
    val cur = _parcel.value ?: return
    if (cur.localId < 0) return
    circuit!!.send(Messages.parcelReclaim(agentId, sessionId, cur.localId))
    system("Sent parcel reclaim request")
}

/** Permanently abandon/release the current owned parcel via `ParcelRelease` (Low 212). */
internal fun ViewerSession.abandonCurrentParcelImpl(): Boolean {
    if (_state.value != ConnectionState.CONNECTED || circuit == null) return false
    val cur = _parcel.value ?: return false
    if (cur.localId < 0 || !canReleaseParcel(cur)) return false
    circuit!!.send(Messages.parcelRelease(agentId, sessionId, cur.localId))
    system("Sent parcel release request for \"${cur.name.ifBlank { "Parcel" }}\"")
    return true
}

internal fun ViewerSession.deedCurrentParcelToGroupImpl(groupId: UUID) {
    requireConnected()
    val cur = _parcel.value ?: return
    if (cur.localId < 0) return
    circuit!!.send(Messages.parcelDeedToGroup(agentId, sessionId, groupId, cur.localId))
    system("Deeded parcel to group")
}

/** Request parcel properties for a 4m-aligned region rectangle (`ParcelPropertiesRequest`, Medium 11). */
internal fun ViewerSession.requestParcelPropertiesImpl(
    west: Float,
    south: Float,
    east: Float,
    north: Float,
    snapSelection: Boolean = false,
    intent: ParcelPropertiesRequestIntent = ParcelPropertiesRequestIntent.INSPECTED_PARCEL_QUERY,
): Boolean {
    val activeCircuit = circuit
    if (_state.value != ConnectionState.CONNECTED || activeCircuit == null) return false
    val bounds = ParcelSelectionBounds.normalizeOrNull(west, south, east, north) ?: return false
    activeCircuit.send(
        Messages.parcelPropertiesRequest(
            agentId = agentId,
            sessionId = sessionId,
            sequenceId = parcelPropertiesState.allocateSequenceId(intent),
            west = bounds.west,
            south = bounds.south,
            east = bounds.east,
            north = bounds.north,
            snapSelection = snapSelection,
        ),
    )
    return true
}

/**
 * Validate and transmit a `ParcelDivide` (Low 211) request for a 4m-aligned region rectangle,
 * followed by a `ParcelPropertiesRequest` to refresh parcel metadata.
 * Rejects disconnected sessions, invalid/out-of-range/inverted bounds, and unauthorized callers
 * locally before transmitting any packet.
 */
internal fun ViewerSession.divideParcelImpl(
    west: Float,
    south: Float,
    east: Float,
    north: Float,
): ParcelBoundaryOpResult {
    val activeCircuit = circuit
    if (_state.value != ConnectionState.CONNECTED || activeCircuit == null) {
        return ParcelBoundaryOpResult.Disconnected
    }
    val bounds = ParcelSelectionBounds.normalizeOrNull(west, south, east, north)
        ?: return ParcelBoundaryOpResult.InvalidBounds
    if (!canDivideOrJoinParcel(_parcel.value)) {
        return ParcelBoundaryOpResult.NotAuthorized
    }
    activeCircuit.send(
        Messages.parcelDivide(
            agentId = agentId,
            sessionId = sessionId,
            west = bounds.west,
            south = bounds.south,
            east = bounds.east,
            north = bounds.north,
        ),
    )
    activeCircuit.send(
        Messages.parcelPropertiesRequest(
            agentId = agentId,
            sessionId = sessionId,
            sequenceId = parcelPropertiesState.allocateSequenceId(ParcelPropertiesRequestIntent.INSPECTED_PARCEL_QUERY),
            west = bounds.west,
            south = bounds.south,
            east = bounds.east,
            north = bounds.north,
            snapSelection = false,
        ),
    )
    system(
        "Sent parcel subdivide request (${bounds.west.toInt()}..${bounds.east.toInt()}m, " +
            "${bounds.south.toInt()}..${bounds.north.toInt()}m, ${bounds.areaSqm} m²)",
    )
    return ParcelBoundaryOpResult.Sent(bounds)
}

/**
 * Validate and transmit a `ParcelJoin` (Low 210) request for a 4m-aligned region rectangle,
 * followed by a `ParcelPropertiesRequest` to refresh parcel metadata.
 * Rejects disconnected sessions, invalid/out-of-range/inverted bounds, and unauthorized callers
 * locally before transmitting any packet.
 */
internal fun ViewerSession.joinParcelImpl(
    west: Float,
    south: Float,
    east: Float,
    north: Float,
): ParcelBoundaryOpResult {
    val activeCircuit = circuit
    if (_state.value != ConnectionState.CONNECTED || activeCircuit == null) {
        return ParcelBoundaryOpResult.Disconnected
    }
    val bounds = ParcelSelectionBounds.normalizeOrNull(west, south, east, north)
        ?: return ParcelBoundaryOpResult.InvalidBounds
    if (!canDivideOrJoinParcel(_parcel.value)) {
        return ParcelBoundaryOpResult.NotAuthorized
    }
    activeCircuit.send(
        Messages.parcelJoin(
            agentId = agentId,
            sessionId = sessionId,
            west = bounds.west,
            south = bounds.south,
            east = bounds.east,
            north = bounds.north,
        ),
    )
    activeCircuit.send(
        Messages.parcelPropertiesRequest(
            agentId = agentId,
            sessionId = sessionId,
            sequenceId = parcelPropertiesState.allocateSequenceId(ParcelPropertiesRequestIntent.INSPECTED_PARCEL_QUERY),
            west = bounds.west,
            south = bounds.south,
            east = bounds.east,
            north = bounds.north,
            snapSelection = false,
        ),
    )
    system(
        "Sent parcel join request (${bounds.west.toInt()}..${bounds.east.toInt()}m, " +
            "${bounds.south.toInt()}..${bounds.north.toInt()}m, ${bounds.areaSqm} m²)",
    )
    return ParcelBoundaryOpResult.Sent(bounds)
}
