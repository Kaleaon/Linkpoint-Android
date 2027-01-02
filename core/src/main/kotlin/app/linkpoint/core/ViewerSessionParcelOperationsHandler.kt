package app.linkpoint.core

import app.linkpoint.core.economy.LandPreflightClient
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.parcel.ParcelPropertiesRequestIntent
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

/**
 * Run the XML-RPC `buyLandPrep` preflight against the active grid's `<helperUri>landtool.php`.
 * Returns [LandPreflightState.NotApplicable] when the grid publishes no `helperUri` (e.g. OpenSim
 * or local grids).
 */
internal suspend fun ViewerSession.preflightLandPurchaseImpl(
    billableArea: Int,
    currencyBuy: Int = 0,
    language: String = "en",
    grid: Grid? = null,
): LandPreflightState {
    val effectiveGrid = grid ?: currentGrid ?: currentGridKey.takeIf { it.isNotBlank() }?.let { Grid.byKey(it) }
    val helperUri = effectiveGrid?.helperUri.orEmpty()
    if (helperUri.isBlank()) {
        return LandPreflightState.NotApplicable
    }
    if (_state.value != ConnectionState.CONNECTED || secureSessionId == Messages.NULL_UUID) {
        return LandPreflightState.Error("Not connected to a simulator.")
    }
    return LandPreflightClient.preflight(
        http = http,
        helperUri = helperUri,
        allowCleartext = effectiveGrid?.allowCleartextCaps ?: false,
        endpointPolicy = endpointPolicy,
        agentId = agentId,
        secureSessionId = secureSessionId,
        language = language,
        billableArea = billableArea,
        currencyBuy = currencyBuy,
    )
}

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
    preflightState: LandPreflightState = LandPreflightState.NotApplicable,
    tierIncreaseAccepted: Boolean = false,
): ParcelPurchaseSubmissionResult {
    val rlvaDecision = worldInteractionRlvaGate.requireRlvaLandPurchaseAllowed()
    if (rlvaDecision is WorldInteractionRlvaGate.Decision.Blocked) {
        return ParcelPurchaseSubmissionResult.BlockedByRlva(rlvaDecision.typedReason)
    }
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
        preflightState = preflightState,
        tierIncreaseAccepted = tierIncreaseAccepted,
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
    system(SystemChatReason.SentParcelPurchaseRequest(parcelLabel, validation.price))
    return ParcelPurchaseSubmissionResult.Sent(notice)
}

/**
 * Validate and transmit a confirmed parcel access pass purchase (`ParcelBuyPass`, Low 206),
 * log a [PaymentNotice], and request a live balance refresh.
 */
internal fun ViewerSession.buyParcelPassImpl(): ParcelPurchaseSubmissionResult {
    val rlvaDecision = worldInteractionRlvaGate.requireRlvaLandPurchaseAllowed()
    if (rlvaDecision is WorldInteractionRlvaGate.Decision.Blocked) {
        return ParcelPurchaseSubmissionResult.BlockedByRlva(rlvaDecision.typedReason)
    }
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
    system(SystemChatReason.BoughtParcelAccessPass(parcelLabel, validation.price))
    return ParcelPurchaseSubmissionResult.Sent(notice)
}

internal fun ViewerSession.reclaimCurrentParcelImpl() {
    if (!worldInteractionRlvaGate.requireRlvaLandEditAllowed().isAllowed) return
    requireConnected()
    val cur = _parcel.value ?: return
    if (cur.localId < 0) return
    circuit!!.send(Messages.parcelReclaim(agentId, sessionId, cur.localId))
    system(SystemChatReason.SentParcelReclaimRequest)
}

/** Permanently abandon/release the current owned parcel via `ParcelRelease` (Low 212). */
internal fun ViewerSession.abandonCurrentParcelImpl(): Boolean {
    if (!worldInteractionRlvaGate.requireRlvaLandEditAllowed().isAllowed) return false
    if (_state.value != ConnectionState.CONNECTED || circuit == null) return false
    val cur = _parcel.value ?: return false
    if (cur.localId < 0 || !canReleaseParcel(cur)) return false
    circuit!!.send(Messages.parcelRelease(agentId, sessionId, cur.localId))
    system(SystemChatReason.SentParcelReleaseRequest(cur.name.takeIf { it.isNotBlank() }))
    return true
}

internal fun ViewerSession.deedCurrentParcelToGroupImpl(groupId: UUID) {
    if (!worldInteractionRlvaGate.requireRlvaLandEditAllowed().isAllowed) return
    requireConnected()
    val cur = _parcel.value ?: return
    if (cur.localId < 0) return
    circuit!!.send(Messages.parcelDeedToGroup(agentId, sessionId, groupId, cur.localId))
    system(SystemChatReason.DeededParcelToGroup)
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
    val rlvaDecision = worldInteractionRlvaGate.requireRlvaLandEditAllowed()
    if (rlvaDecision is WorldInteractionRlvaGate.Decision.Blocked) {
        return ParcelBoundaryOpResult.BlockedByRlva(rlvaDecision.typedReason)
    }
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
        SystemChatReason.SentParcelBoundaryRequest(
            isSubdivide = true,
            west = bounds.west.toInt(),
            east = bounds.east.toInt(),
            south = bounds.south.toInt(),
            north = bounds.north.toInt(),
            areaSqm = bounds.areaSqm,
        ),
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
    val rlvaDecision = worldInteractionRlvaGate.requireRlvaLandEditAllowed()
    if (rlvaDecision is WorldInteractionRlvaGate.Decision.Blocked) {
        return ParcelBoundaryOpResult.BlockedByRlva(rlvaDecision.typedReason)
    }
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
        SystemChatReason.SentParcelBoundaryRequest(
            isSubdivide = false,
            west = bounds.west.toInt(),
            east = bounds.east.toInt(),
            south = bounds.south.toInt(),
            north = bounds.north.toInt(),
            areaSqm = bounds.areaSqm,
        ),
    )
    return ParcelBoundaryOpResult.Sent(bounds)
}
