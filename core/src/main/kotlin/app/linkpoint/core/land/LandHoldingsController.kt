package app.linkpoint.core.land

import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupParcelInfo
import app.linkpoint.core.model.LandHoldingsState
import app.linkpoint.core.model.LandRequestError
import app.linkpoint.core.model.LandTierSummary
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.util.LocaleCollation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Clean-room controller for personal land holdings (`LLFloaterLandHoldings` / My Land parity):
 * - Personal owned parcels (`PlacesQuery` / `PlacesReply`, Low 29/30 with `DFQ_AGENT_OWNED = 0x08`)
 * - Tier allowance totals (`MoneyBalanceReply`, Low 314 `SquareMetersCredit` / `SquareMetersCommitted`)
 * - Active group tier contributions (`GroupInfo.contribution > 0` from `AgentGroupDataUpdate`)
 *
 * Kept strictly isolated from `GroupLandAccountingController` (`DFQ_GROUP_OWNED = 0x10`) so
 * personal land refreshes never touch or evict cached group parcel entries.
 */
class LandHoldingsController(
    private val requireConnected: () -> Unit,
    private val agentId: () -> UUID,
    private val sessionId: () -> UUID,
    private val sendPacket: (Outgoing) -> Unit,
    private val requestMoneyBalance: () -> Unit,
    private val scope: CoroutineScope? = null,
    private val requestTimeoutMs: Long = DEFAULT_REQUEST_TIMEOUT_MS,
) {
    private class ParcelBuffer(
        val transactionId: UUID,
    ) {
        val parcels = ArrayList<GroupParcelInfo>()
        var receivedReply: Boolean = false
    }

    private val lock = Any()
    private val _state = MutableStateFlow(LandHoldingsState())

    /** Reactive My Land overview state combining parcels, tier allowance, and group contributions. */
    val state: StateFlow<LandHoldingsState> = _state.asStateFlow()

    private val _tier = MutableStateFlow(LandTierSummary())

    /** Reactive land tier allowance summary parsed from `MoneyBalanceReply`. */
    val tier: StateFlow<LandTierSummary> = _tier.asStateFlow()

    private var activeTransactionId: UUID? = null
    private var parcelBuffer: ParcelBuffer? = null
    private var timeoutJob: Job? = null

    /**
     * Request personal owned parcels via `PlacesQuery` (Low 29) with `NULL_UUID` and
     * `DFQ_AGENT_OWNED` (`0x08`), and simultaneously request a `MoneyBalanceRequest` refresh
     * so `SquareMetersCredit` and `SquareMetersCommitted` stay current.
     *
     * Returns the correlation `transactionId` used to match incoming `PlacesReply` packets.
     */
    fun requestMyLand(
        transactionId: UUID = UUID.randomUUID(),
    ): UUID {
        requireConnected()
        synchronized(lock) {
            timeoutJob?.cancel()
            timeoutJob = null
            activeTransactionId = transactionId
            parcelBuffer = ParcelBuffer(transactionId = transactionId)
            val current = _state.value
            _state.value = current.copy(
                loading = true,
                complete = false,
                error = null,
            )
        }
        sendPacket(
            Messages.placesQuery(
                agentId = agentId(),
                sessionId = sessionId(),
                queryId = Messages.NULL_UUID,
                transactionId = transactionId,
                queryFlags = Messages.DFQ_AGENT_OWNED,
            ),
        )
        requestMoneyBalance()
        scheduleTimeout(transactionId)
        return transactionId
    }

    /**
     * Correlate and assemble an incoming `PlacesReply` (Low 30) packet into [state].
     *
     * Returns `true` if the reply matched an active personal holdings transaction and was consumed;
     * returns `false` so non-matching packets (such as group-owned `DFQ_GROUP_OWNED` queries)
     * continue routing to `GroupLandAccountingController`.
     */
    fun onPlacesReply(reply: Incoming.PlacesReply): Boolean {
        synchronized(lock) {
            val activeTx = activeTransactionId ?: return false
            val matchesTx = reply.transactionId == activeTx
            val matchesNullFallback = reply.transactionId == Messages.NULL_UUID && reply.queryId == Messages.NULL_UUID
            if (!matchesTx && !matchesNullFallback) return false

            val buf = parcelBuffer ?: return false
            if (buf.transactionId != activeTx) return false

            buf.receivedReply = true
            for (parcel in reply.parcels) {
                buf.parcels += parcel
            }
            val snapshot = buf.parcels.toList()
            val isComplete = !reply.hasMore
            if (isComplete) {
                timeoutJob?.cancel()
                timeoutJob = null
            }
            val current = _state.value
            _state.value = current.copy(
                parcels = snapshot,
                totalParcelArea = snapshot.sumOf { it.actualArea },
                totalBillableArea = snapshot.sumOf { it.billableArea },
                loading = !isComplete,
                complete = isComplete,
                hasReceivedReply = true,
                error = null,
            )
            return true
        }
    }

    /** Update tier allowance totals from a successful `MoneyBalanceReply` (Low 314). */
    fun onMoneyBalanceTier(
        squareMetersCredit: Int,
        squareMetersCommitted: Int,
    ) {
        val nextTier = LandTierSummary(
            allowedSqm = squareMetersCredit,
            committedSqm = squareMetersCommitted,
            hasReceivedTier = true,
        )
        synchronized(lock) {
            _tier.value = nextTier
            _state.value = _state.value.copy(tier = nextTier)
        }
    }

    /** Update active group land tier contributions from `AgentGroupDataUpdate` (`GroupInfo.contribution > 0`). */
    fun onGroupsUpdated(groups: List<GroupInfo>) {
        val nameComparator = LocaleCollation.stringComparator()
        val activeContributions = groups
            .filter { it.contribution > 0 }
            .sortedWith(compareByDescending<GroupInfo> { it.contribution }.thenBy(nameComparator) { it.name })
        val totalContribution = activeContributions.sumOf { it.contribution }
        synchronized(lock) {
            _state.value = _state.value.copy(
                groupContributions = activeContributions,
                totalGroupContribution = totalContribution,
            )
        }
    }

    /** Record an offline or UI-layer dispatch error on the personal holdings state. */
    fun recordError(message: String) {
        synchronized(lock) {
            timeoutJob?.cancel()
            timeoutJob = null
            _state.value = _state.value.copy(
                loading = false,
                error = LandRequestError.Custom(message),
            )
        }
    }

    /** Reset all in-memory state and cancel pending timeout jobs (called on disconnect/reset). */
    fun clear() {
        synchronized(lock) {
            timeoutJob?.cancel()
            timeoutJob = null
            activeTransactionId = null
            parcelBuffer = null
            _tier.value = LandTierSummary()
            _state.value = LandHoldingsState()
        }
    }

    private fun scheduleTimeout(transactionId: UUID) {
        val coroutineScope = scope ?: return
        val timeout = requestTimeoutMs
        if (timeout <= 0L) return
        val job = coroutineScope.launch {
            delay(timeout)
            synchronized(lock) {
                if (activeTransactionId != transactionId) return@synchronized
                val current = _state.value
                if (!current.loading) return@synchronized
                val buf = parcelBuffer
                val receivedForTx = buf != null && buf.transactionId == transactionId && buf.receivedReply
                val snapshot = if (receivedForTx) buf.parcels.toList() else emptyList()
                _state.value = current.copy(
                    parcels = if (receivedForTx) snapshot else current.parcels,
                    totalParcelArea = if (receivedForTx) snapshot.sumOf { it.actualArea } else current.totalParcelArea,
                    totalBillableArea = if (receivedForTx) snapshot.sumOf { it.billableArea } else current.totalBillableArea,
                    loading = false,
                    complete = receivedForTx,
                    error = if (receivedForTx) null else LandRequestError.TimedOut,
                )
            }
        }
        synchronized(lock) {
            if (activeTransactionId == transactionId) {
                timeoutJob = job
            } else {
                job.cancel()
            }
        }
    }

    companion object {
        const val DEFAULT_REQUEST_TIMEOUT_MS: Long = 10_000L
    }
}
