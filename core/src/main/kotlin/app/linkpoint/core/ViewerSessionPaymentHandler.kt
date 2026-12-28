package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.AT_LINK
import app.linkpoint.core.ViewerSession.Companion.AT_LINK_FOLDER
import app.linkpoint.core.ViewerSession.Companion.DEFAULT_WEARABLES_SYNC_TIMEOUT_MS
import app.linkpoint.core.ViewerSession.Companion.MAX_WORN_WEARABLES
import app.linkpoint.core.ViewerSession.Companion.chunkObjectDetachIds
import app.linkpoint.core.inventory.InventoryRepository
import app.linkpoint.core.inventory.NotecardEmbeddedItem
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaEffect
import app.linkpoint.core.tools.RlvaEngine
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.put
import java.util.UUID

internal fun ViewerSession.onMoneyBalance(m: Incoming.MoneyBalance) {
    val nilId = UUID(0, 0)
    if (m.success) {
        _balance.value = m.balance
        _balanceReplySequence.update { it + 1L }
        landHoldingsController.onMoneyBalanceTier(
            squareMetersCredit = m.squareMetersCredit,
            squareMetersCommitted = m.squareMetersCommitted,
        )
    }
    val desc = m.description.trim()
    val hasTxNotice = desc.isNotEmpty() || m.amount > 0 || !m.success
    if (!hasTxNotice) {
        // Plain MoneyBalanceRequest reply: fill in balanceAfter on any just-sent outgoing payment that lacked it.
        if (m.success) {
            _paymentNotices.update { list ->
                val idx = list.indexOfFirst { it.direction == PaymentDirection.OUTGOING && it.status == PaymentStatus.SENT && it.balanceAfter == null }
                if (idx < 0) {
                    list
                } else {
                    list.toMutableList().apply {
                        this[idx] = this[idx].copy(status = PaymentStatus.CONFIRMED, balanceAfter = m.balance)
                    }
                }
            }
        }
        return
    }

    if (!m.success) {
        val failMsg = desc.ifBlank { "L$ payment failed" }
        _notices.tryEmit(ViewerNotice.Error(failMsg, typedReason = SessionNoticeReason.PaymentFailed(desc.takeIf { it.isNotBlank() })))
        system(failMsg)
        _paymentNotices.update { list ->
            val pendingIdx = list.indexOfFirst {
                it.direction == PaymentDirection.OUTGOING &&
                    it.status == PaymentStatus.SENT &&
                    (m.destId == nilId || it.targetId == m.destId) &&
                    (m.amount <= 0 || it.amount == m.amount)
            }
            if (pendingIdx >= 0) {
                list.toMutableList().apply {
                    this[pendingIdx] = this[pendingIdx].copy(
                        status = PaymentStatus.FAILED,
                        simulatorMessage = failMsg,
                        balanceAfter = _balance.value,
                    )
                }
            } else {
                (
                    listOf(
                        PaymentNotice(
                            id = nextId(),
                            direction = PaymentDirection.SYSTEM,
                            status = PaymentStatus.FAILED,
                            targetId = m.destId.takeIf { it != nilId },
                            targetName = m.destId.takeIf { it != nilId }?.let { names[it] } ?: "—",
                            isResident = true,
                            amount = m.amount.coerceAtLeast(0),
                            simulatorMessage = failMsg,
                            balanceAfter = _balance.value,
                            timestampMs = clock(),
                        ),
                    ) + list
                    ).take(MAX_PAYMENT_NOTICES)
            }
        }
        return
    }

    // Successful transaction notice from simulator (outgoing confirmation or incoming receipt).
    val isOutgoing = m.sourceId == selfId || (m.sourceId == nilId && _paymentNotices.value.any { it.direction == PaymentDirection.OUTGOING && it.status == PaymentStatus.SENT })
    if (isOutgoing) {
        _paymentNotices.update { list ->
            val pendingIdx = list.indexOfFirst {
                it.direction == PaymentDirection.OUTGOING &&
                    (it.status == PaymentStatus.SENT || it.simulatorMessage.isEmpty()) &&
                    (m.destId == nilId || it.targetId == m.destId) &&
                    (m.amount <= 0 || it.amount == m.amount)
            }
            if (pendingIdx >= 0) {
                list.toMutableList().apply {
                    this[pendingIdx] = this[pendingIdx].copy(
                        status = PaymentStatus.CONFIRMED,
                        simulatorMessage = desc,
                        balanceAfter = m.balance,
                    )
                }
            } else if (desc.isNotEmpty()) {
                (
                    listOf(
                        PaymentNotice(
                            id = nextId(),
                            direction = PaymentDirection.OUTGOING,
                            status = PaymentStatus.CONFIRMED,
                            targetId = m.destId.takeIf { it != nilId },
                            targetName = m.destId.takeIf { it != nilId }?.let { names[it] } ?: "—",
                            isResident = m.transactionType == PaymentValidator.TRANS_GIFT,
                            amount = m.amount.coerceAtLeast(0),
                            description = m.itemDescription,
                            simulatorMessage = desc,
                            balanceAfter = m.balance,
                            timestampMs = clock(),
                        ),
                    ) + list
                    ).take(MAX_PAYMENT_NOTICES)
            } else {
                list
            }
        }
        if (desc.isNotEmpty()) system(desc)
    } else {
        val fromId = m.sourceId.takeIf { it != nilId }
        if (fromId != null) requestNames(listOf(fromId))
        val senderName = fromId?.let { names[it] } ?: "—"
        _paymentNotices.update { list ->
            (
                listOf(
                    PaymentNotice(
                        id = nextId(),
                        direction = if (m.amount > 0) PaymentDirection.INCOMING else PaymentDirection.SYSTEM,
                        status = PaymentStatus.RECEIVED,
                        targetId = fromId,
                        targetName = senderName,
                        isResident = true,
                        amount = m.amount.coerceAtLeast(0),
                        description = m.itemDescription,
                        simulatorMessage = desc,
                        balanceAfter = m.balance,
                        timestampMs = clock(),
                    ),
                ) + list
                ).take(MAX_PAYMENT_NOTICES)
        }
        if (desc.isNotEmpty()) system(desc)
    }
}

/**
 * Query an object's `PayPriceReply` (Low 162) via `RequestPayPrice` (Low 161), and also
 * request its `ObjectPropertiesFamily` (Medium 5 -> Medium 10) + owner `UUIDNameRequest` so
 * both object name and owner name are known before user confirmation (`llfloaterpay.cpp`).
 */
internal suspend fun ViewerSession.requestObjectPayPriceImpl(
    objectId: UUID,
    knownOwnerId: UUID? = null,
    timeoutMs: Long = 4_000,
): ObjectPayPrice? {
    requireConnected()
    val nilId = UUID(0, 0)
    val existingOwner = knownOwnerId?.takeIf { it != nilId }
        ?: scene.findByFullId(objectId)?.ownerId?.takeIf { it != nilId }
        ?: objectOwnersBacking[objectId]?.takeIf { it != nilId }
    if (existingOwner != null) {
        objectOwnersBacking[objectId] = existingOwner
        objectOwnersDirty.set(false)
        _objectOwners.value = objectOwnersBacking.toMap()
        requestNames(listOf(existingOwner))
    }
    val wait = CompletableDeferred<ObjectPayPrice>()
    payPriceWaits.put(objectId, wait)?.cancel()
    val c = circuit ?: run {
        payPriceWaits.remove(objectId, wait)
        return null
    }
    c.send(Messages.requestObjectPropertiesFamily(agentId, sessionId, objectId))
    c.send(Messages.requestPayPrice(objectId))
    return try {
        withTimeoutOrNull(timeoutMs) { wait.await() }
    } finally {
        payPriceWaits.remove(objectId, wait)
    }
}

/** Request simulator display names (`UUIDNameRequest`) for any unknown UUIDs. */
internal fun ViewerSession.ensureNamesRequestedImpl(ids: List<UUID>) {
    if (_state.value != ConnectionState.CONNECTED) return
    val nilId = UUID(0, 0)
    requestNames(ids.filter { it != nilId })
}

/** Resolve the best known owner/group name for an object, or null when not yet reported (`FAKE_DATA_POLICY`). */
internal fun ViewerSession.knownObjectOwnerNameImpl(objectId: UUID, fallbackOwnerId: UUID? = null): String? {
    val nilId = UUID(0, 0)
    val ownerId = _objectOwners.value[objectId]
        ?: fallbackOwnerId?.takeIf { it != nilId }
        ?: scene.findByFullId(objectId)?.ownerId?.takeIf { it != nilId }
        ?: return null
    if (objectId in _groupOwnedObjects.value) {
        return resolveGroupNameOrNull(ownerId)?.let { "$it (Group)" } ?: "Group-owned"
    }
    return names[ownerId]
}

/**
 * Validate and transmit a confirmed L$ transfer (`MoneyTransferRequest`, Low 311), immediately
 * refresh the session L$ balance (`MoneyBalanceRequest`, Low 313), and record the transfer in
 * [paymentNotices] and system chat. Rejects invalid or over-balance amounts locally without
 * transmitting any packet.
 */
internal fun ViewerSession.submitConfirmedPaymentImpl(
    targetId: UUID,
    targetName: String,
    amount: Int,
    isResident: Boolean,
    ownerName: String? = null,
    description: String = "",
    usingCustomInput: Boolean = false,
): PaymentSubmissionResult {
    if (_state.value != ConnectionState.CONNECTED || circuit == null) {
        return PaymentSubmissionResult.Disconnected
    }
    val rlvaDecision = worldInteractionRlvaGate.requireRlvaPayAllowed()
    if (rlvaDecision is WorldInteractionRlvaGate.Decision.Blocked) {
        return PaymentSubmissionResult.BlockedByRlva(rlvaDecision.typedReason)
    }
    val payPrice = if (isResident) null else _payPrices.value[targetId]
    val validation = PaymentValidator.validate(
        amount = amount,
        rawInputEmpty = false,
        currentBalance = _balance.value,
        isResident = isResident,
        targetId = targetId,
        selfId = selfId,
        payPrice = payPrice,
        usingCustomInput = usingCustomInput,
    )
    if (validation !is PaymentValidationResult.Valid) {
        return PaymentSubmissionResult.Rejected(validation)
    }
    val txType = if (isResident) PaymentValidator.TRANS_GIFT else PaymentValidator.TRANS_PAY_OBJECT
    val resolvedName = names[targetId]?.takeIf { it.isNotBlank() } ?: targetName.ifBlank { "—" }
    val resolvedObjectName = names[targetId]?.takeIf { it.isNotBlank() }
        ?: targetName.takeIf { it.isNotBlank() && it != "—" }
        ?: objectPropertiesBacking[targetId]?.name?.takeIf { it.isNotBlank() }
    val cleanDescription = if (isResident) {
        PaymentValidator.sanitizeDescription(description)
    } else {
        PaymentValidator.sanitizeDescription(
            description.takeIf { it.isNotBlank() } ?: resolvedObjectName.orEmpty(),
        )
    }
    val isGroupOwned = !isResident && (
        targetId in _groupOwnedObjects.value ||
            ObjectPermissionsLogic.isGroupOwned(objectPropertiesBacking[targetId])
        )
    val flags = if (isGroupOwned) Messages.TRANSACTION_FLAG_DEST_GROUP else 0
    val resolvedOwner = if (isResident) null else (knownObjectOwnerName(targetId) ?: ownerName?.takeIf { it.isNotBlank() })
    val notice = PaymentNotice(
        id = nextId(),
        direction = PaymentDirection.OUTGOING,
        status = PaymentStatus.SENT,
        targetId = targetId,
        targetName = resolvedName,
        isResident = isResident,
        ownerName = resolvedOwner,
        amount = validation.amount,
        description = cleanDescription,
        timestampMs = clock(),
    )
    _paymentNotices.update { (listOf(notice) + it).take(MAX_PAYMENT_NOTICES) }
    circuit!!.send(
        Messages.moneyTransferRequest(
            agentId = agentId,
            sessionId = sessionId,
            destId = targetId,
            amount = validation.amount,
            transactionType = txType,
            description = cleanDescription,
            flags = flags,
        ),
    )
    circuit!!.send(Messages.moneyBalanceRequest(agentId, sessionId))
    val noteSuffix = if (cleanDescription.isNotBlank()) " ($cleanDescription)" else ""
    system("Paid L$ ${validation.amount} to $resolvedName$noteSuffix")
    return PaymentSubmissionResult.Sent(notice)
}

/** Pay L$ to an object or resident (MoneyTransferRequest Low 311), enforcing local balance & positive-amount guardrails. */
internal fun ViewerSession.payObjectImpl(targetId: UUID, amount: Int, isResident: Boolean = false, description: String = "") {
    requireConnected()
    val result = submitConfirmedPayment(
        targetId = targetId,
        targetName = names[targetId] ?: "—",
        amount = amount,
        isResident = isResident,
        description = description,
    )
    if (result is PaymentSubmissionResult.Rejected) {
        throw IllegalArgumentException("Payment rejected locally: ${result.reason}")
    }
}
