package app.linkpoint.core.tools

import java.util.UUID
import kotlin.math.roundToInt

/** Role of the local resident in a Synced Group Dance session. */
enum class DanceSyncRole {
    IDLE,
    HOST,
    MEMBER,
}

/** A consenting participant in a Synced Group Dance session. */
data class DanceSyncParticipant(
    val agentId: UUID,
    val displayName: String,
    val isHost: Boolean = false,
)

/** Pending opt-in invitation received from a nearby Linkpoint resident. */
data class PendingDanceSyncInvite(
    val sessionId: String,
    val hostId: UUID,
    val hostName: String,
    val parcelId: String,
    val bpm: Float,
    val barInterval: DanceBarInterval,
    val barEpochMs: Long,
    val danceIndex: Int,
    val danceAssetId: UUID?,
    val danceName: String,
    val receivedAtMs: Long,
)

/** Immutable snapshot of Synced Group Dance session state. */
data class SyncedGroupDanceState(
    val role: DanceSyncRole = DanceSyncRole.IDLE,
    val sessionId: String? = null,
    val parcelId: String? = null,
    val hostId: UUID? = null,
    val hostName: String? = null,
    val participants: List<DanceSyncParticipant> = emptyList(),
    val pendingInvite: PendingDanceSyncInvite? = null,
    val barInterval: DanceBarInterval = DanceBarInterval.BEATS_8,
    val syncedBpm: Float = 0f,
    val barEpochMs: Long = 0L,
    val nextSwitchBar: Int = DanceBarInterval.BEATS_8.barCount,
    val fallbackToSoloNotice: Boolean = false,
) {
    val isActive: Boolean
        get() = role != DanceSyncRole.IDLE && sessionId != null
}

/** Outbound control message to be transmitted via standard SL `ImprovedInstantMessage`. */
data class OutboundDanceSyncMessage(
    val toAgentId: UUID,
    val toDisplayName: String,
    val payload: String,
)

/** Result of processing a local action or incoming control message. */
data class DanceSyncEffect(
    val state: SyncedGroupDanceState,
    val outboundMessages: List<OutboundDanceSyncMessage> = emptyList(),
    val applySyncedDanceIndex: Int? = null,
    val applySyncedDanceAssetId: UUID? = null,
    val applySyncedInterval: DanceBarInterval? = null,
)

/** Wire message types exchanged between consenting Linkpoint residents. */
enum class DanceSyncMessageType {
    INVITE,
    JOIN,
    SYNC,
    LEAVE,
}

/** Parsed wire message for Synced Group Dance. */
data class DanceSyncWireMessage(
    val type: DanceSyncMessageType,
    val sessionId: String,
    val parcelId: String,
    val bpm: Float,
    val intervalBeats: Int,
    val barEpochMs: Long,
    val danceIndex: Int,
    val danceAssetId: UUID?,
    val danceName: String,
)

/**
 * Pure-Kotlin opt-in Synced Group Dance coordinator and wire codec.
 *
 * Exchanges lightweight, rate-limited bar-aligned timestamps and dance queue state over standard
 * Second Life `ImprovedInstantMessage` so nearby consenting Linkpoint residents in the same parcel
 * transition dances on the same downbeat without wearing a scripted dance HUD.
 */
class SyncedGroupDanceCoordinator(
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private var state = SyncedGroupDanceState()
    private val lastSendByPeerMs = HashMap<UUID, Long>()
    private var lastSyncBroadcastMs: Long = 0L

    fun currentState(): SyncedGroupDanceState = state

    /** Starts a new hosted synced group dance session for the local resident. */
    fun startHosting(
        selfId: UUID,
        selfName: String,
        parcelId: String,
        bpm: Float,
        interval: DanceBarInterval,
        nowMs: Long = clockMs(),
    ): DanceSyncEffect {
        val newSessionId = UUID.randomUUID().toString().take(12)
        val selfParticipant = DanceSyncParticipant(
            agentId = selfId,
            displayName = selfName.ifBlank { "You" },
            isHost = true,
        )
        state = SyncedGroupDanceState(
            role = DanceSyncRole.HOST,
            sessionId = newSessionId,
            parcelId = parcelId,
            hostId = selfId,
            hostName = selfParticipant.displayName,
            participants = listOf(selfParticipant),
            pendingInvite = null,
            barInterval = interval,
            syncedBpm = bpm,
            barEpochMs = nowMs,
            nextSwitchBar = interval.barCount,
            fallbackToSoloNotice = false,
        )
        lastSyncBroadcastMs = 0L
        return DanceSyncEffect(state = state)
    }

    /** Invites a nearby resident to opt into the active hosted synced dance session (rate-limited). */
    fun invitePeer(
        peerId: UUID,
        peerName: String,
        selfId: UUID,
        currentDanceIndex: Int,
        currentDanceAssetId: UUID?,
        currentDanceName: String,
        nowMs: Long = clockMs(),
    ): DanceSyncEffect {
        val sessionId = state.sessionId ?: return DanceSyncEffect(state = state)
        if (state.role != DanceSyncRole.HOST) return DanceSyncEffect(state = state)
        if (peerId == selfId || state.participants.size >= MAX_PARTICIPANTS) {
            return DanceSyncEffect(state = state)
        }
        val lastSent = lastSendByPeerMs[peerId]
        if (lastSent != null && nowMs - lastSent < MIN_PEER_MESSAGE_INTERVAL_MS) {
            return DanceSyncEffect(state = state)
        }
        lastSendByPeerMs[peerId] = nowMs
        val wire = DanceSyncWireMessage(
            type = DanceSyncMessageType.INVITE,
            sessionId = sessionId,
            parcelId = state.parcelId.orEmpty(),
            bpm = state.syncedBpm,
            intervalBeats = state.barInterval.beats,
            barEpochMs = state.barEpochMs,
            danceIndex = currentDanceIndex.coerceAtLeast(0),
            danceAssetId = currentDanceAssetId,
            danceName = currentDanceName,
        )
        val outbound = OutboundDanceSyncMessage(
            toAgentId = peerId,
            toDisplayName = peerName,
            payload = encodeWireMessage(wire),
        )
        return DanceSyncEffect(state = state, outboundMessages = listOf(outbound))
    }

    /** Broadcasts a bar-aligned dance transition from the host to all joined participants (rate-limited). */
    fun broadcastBarTransition(
        selfId: UUID,
        bpm: Float,
        interval: DanceBarInterval,
        danceIndex: Int,
        danceAssetId: UUID?,
        danceName: String,
        nowMs: Long = clockMs(),
    ): DanceSyncEffect {
        val sessionId = state.sessionId ?: return DanceSyncEffect(state = state)
        if (state.role != DanceSyncRole.HOST) return DanceSyncEffect(state = state)

        state = state.copy(
            barInterval = interval,
            syncedBpm = bpm,
            barEpochMs = nowMs,
            nextSwitchBar = interval.barCount,
        )

        if (nowMs - lastSyncBroadcastMs < MIN_SYNC_BROADCAST_INTERVAL_MS) {
            return DanceSyncEffect(state = state)
        }
        lastSyncBroadcastMs = nowMs

        val wire = DanceSyncWireMessage(
            type = DanceSyncMessageType.SYNC,
            sessionId = sessionId,
            parcelId = state.parcelId.orEmpty(),
            bpm = bpm,
            intervalBeats = interval.beats,
            barEpochMs = nowMs,
            danceIndex = danceIndex.coerceAtLeast(0),
            danceAssetId = danceAssetId,
            danceName = danceName,
        )
        val encoded = encodeWireMessage(wire)
        val outbound = state.participants
            .filter { it.agentId != selfId }
            .map { participant ->
                OutboundDanceSyncMessage(
                    toAgentId = participant.agentId,
                    toDisplayName = participant.displayName,
                    payload = encoded,
                )
            }
        return DanceSyncEffect(state = state, outboundMessages = outbound)
    }

    /** Explicitly accepts the pending opt-in dance sync invitation. */
    fun acceptPendingInvite(
        selfId: UUID,
        selfName: String,
        nowMs: Long = clockMs(),
    ): DanceSyncEffect {
        val invite = state.pendingInvite ?: return DanceSyncEffect(state = state)
        val hostParticipant = DanceSyncParticipant(
            agentId = invite.hostId,
            displayName = invite.hostName,
            isHost = true,
        )
        val selfParticipant = DanceSyncParticipant(
            agentId = selfId,
            displayName = selfName.ifBlank { "You" },
            isHost = false,
        )
        state = SyncedGroupDanceState(
            role = DanceSyncRole.MEMBER,
            sessionId = invite.sessionId,
            parcelId = invite.parcelId,
            hostId = invite.hostId,
            hostName = invite.hostName,
            participants = listOf(hostParticipant, selfParticipant),
            pendingInvite = null,
            barInterval = invite.barInterval,
            syncedBpm = invite.bpm,
            barEpochMs = invite.barEpochMs,
            nextSwitchBar = invite.barInterval.barCount,
            fallbackToSoloNotice = false,
        )
        val wire = DanceSyncWireMessage(
            type = DanceSyncMessageType.JOIN,
            sessionId = invite.sessionId,
            parcelId = invite.parcelId,
            bpm = invite.bpm,
            intervalBeats = invite.barInterval.beats,
            barEpochMs = nowMs,
            danceIndex = invite.danceIndex,
            danceAssetId = invite.danceAssetId,
            danceName = invite.danceName,
        )
        val outbound = OutboundDanceSyncMessage(
            toAgentId = invite.hostId,
            toDisplayName = invite.hostName,
            payload = encodeWireMessage(wire),
        )
        return DanceSyncEffect(
            state = state,
            outboundMessages = listOf(outbound),
            applySyncedDanceIndex = invite.danceIndex,
            applySyncedDanceAssetId = invite.danceAssetId,
            applySyncedInterval = invite.barInterval,
        )
    }

    /** Declines and clears the pending opt-in invitation. */
    fun declinePendingInvite(): DanceSyncEffect {
        if (state.pendingInvite == null) return DanceSyncEffect(state = state)
        state = state.copy(pendingInvite = null)
        return DanceSyncEffect(state = state)
    }

    /** Leaves the active synced group dance session and notifies peers, falling back to solo dancing. */
    fun leaveSession(
        selfId: UUID,
        fallbackToSoloNotice: Boolean = false,
        nowMs: Long = clockMs(),
    ): DanceSyncEffect {
        val sessionId = state.sessionId
        val previousRole = state.role
        val previousParticipants = state.participants
        val previousParcel = state.parcelId.orEmpty()
        val previousHostId = state.hostId
        val previousHostName = state.hostName.orEmpty()

        state = SyncedGroupDanceState(fallbackToSoloNotice = fallbackToSoloNotice)
        lastSendByPeerMs.clear()

        if (sessionId == null || previousRole == DanceSyncRole.IDLE) {
            return DanceSyncEffect(state = state)
        }

        val wire = DanceSyncWireMessage(
            type = DanceSyncMessageType.LEAVE,
            sessionId = sessionId,
            parcelId = previousParcel,
            bpm = 0f,
            intervalBeats = DanceBarInterval.BEATS_8.beats,
            barEpochMs = nowMs,
            danceIndex = 0,
            danceAssetId = null,
            danceName = "",
        )
        val encoded = encodeWireMessage(wire)
        val outbound = when (previousRole) {
            DanceSyncRole.HOST ->
                previousParticipants
                    .filter { it.agentId != selfId }
                    .map { OutboundDanceSyncMessage(it.agentId, it.displayName, encoded) }

            DanceSyncRole.MEMBER -> if (previousHostId != null && previousHostId != selfId) {
                listOf(OutboundDanceSyncMessage(previousHostId, previousHostName, encoded))
            } else {
                emptyList()
            }

            DanceSyncRole.IDLE -> emptyList()
        }
        return DanceSyncEffect(state = state, outboundMessages = outbound)
    }

    /**
     * Handles an incoming IM message from [fromAgentId].
     * Returns `null` if [messageText] is not a Synced Group Dance protocol message.
     */
    fun onIncomingMessage(
        fromAgentId: UUID,
        fromName: String,
        messageText: String,
        currentParcelId: String?,
        selfId: UUID?,
        nowMs: Long = clockMs(),
    ): DanceSyncEffect? {
        val wire = decodeWireMessage(messageText) ?: return null
        if (selfId != null && fromAgentId == selfId) {
            return DanceSyncEffect(state = state)
        }
        val cleanName = fromName.ifBlank { "Resident" }
        val parcelMatches = currentParcelId.isNullOrBlank() ||
            wire.parcelId.isBlank() ||
            currentParcelId == wire.parcelId

        return when (wire.type) {
            DanceSyncMessageType.INVITE -> {
                if (!parcelMatches || state.isActive) {
                    DanceSyncEffect(state = state)
                } else {
                    val interval = DanceBarInterval.fromBeats(wire.intervalBeats)
                    state = state.copy(
                        pendingInvite = PendingDanceSyncInvite(
                            sessionId = wire.sessionId,
                            hostId = fromAgentId,
                            hostName = cleanName,
                            parcelId = wire.parcelId,
                            bpm = wire.bpm,
                            barInterval = interval,
                            barEpochMs = wire.barEpochMs,
                            danceIndex = wire.danceIndex,
                            danceAssetId = wire.danceAssetId,
                            danceName = wire.danceName,
                            receivedAtMs = nowMs,
                        ),
                        fallbackToSoloNotice = false,
                    )
                    DanceSyncEffect(state = state)
                }
            }

            DanceSyncMessageType.JOIN -> {
                if (state.role == DanceSyncRole.HOST && state.sessionId == wire.sessionId && parcelMatches) {
                    val alreadyJoined = state.participants.any { it.agentId == fromAgentId }
                    if (!alreadyJoined && state.participants.size < MAX_PARTICIPANTS) {
                        val updatedParticipants = state.participants + DanceSyncParticipant(
                            agentId = fromAgentId,
                            displayName = cleanName,
                            isHost = false,
                        )
                        state = state.copy(participants = updatedParticipants)
                    }
                }
                DanceSyncEffect(state = state)
            }

            DanceSyncMessageType.SYNC -> {
                if (state.role == DanceSyncRole.MEMBER &&
                    state.sessionId == wire.sessionId &&
                    state.hostId == fromAgentId &&
                    parcelMatches
                ) {
                    val interval = DanceBarInterval.fromBeats(wire.intervalBeats)
                    state = state.copy(
                        barInterval = interval,
                        syncedBpm = wire.bpm,
                        barEpochMs = wire.barEpochMs,
                        nextSwitchBar = interval.barCount,
                    )
                    DanceSyncEffect(
                        state = state,
                        applySyncedDanceIndex = wire.danceIndex,
                        applySyncedDanceAssetId = wire.danceAssetId,
                        applySyncedInterval = interval,
                    )
                } else {
                    DanceSyncEffect(state = state)
                }
            }

            DanceSyncMessageType.LEAVE -> {
                if (state.sessionId != wire.sessionId) {
                    DanceSyncEffect(state = state)
                } else if (state.role == DanceSyncRole.MEMBER && state.hostId == fromAgentId) {
                    // Host left -> gracefully fall back to solo beat-locked dancing.
                    state = SyncedGroupDanceState(fallbackToSoloNotice = true)
                    DanceSyncEffect(state = state)
                } else if (state.role == DanceSyncRole.HOST) {
                    val remaining = state.participants.filterNot { it.agentId == fromAgentId }
                    state = state.copy(participants = remaining)
                    DanceSyncEffect(state = state)
                } else {
                    DanceSyncEffect(state = state)
                }
            }
        }
    }

    companion object {
        const val WIRE_PREFIX: String = "[LP-DANCE-SYNC:v1]"
        const val MAX_PARTICIPANTS: Int = 8
        const val MIN_PEER_MESSAGE_INTERVAL_MS: Long = 1_500L
        const val MIN_SYNC_BROADCAST_INTERVAL_MS: Long = 1_000L

        fun isDanceSyncPayload(text: String): Boolean = text.startsWith(WIRE_PREFIX)

        fun encodeWireMessage(message: DanceSyncWireMessage): String {
            val safeParcel = sanitizeField(message.parcelId)
            val safeName = sanitizeField(message.danceName).take(48)
            val bpmInt = if (message.bpm.isFinite() && message.bpm > 0f) message.bpm.roundToInt() else 0
            val assetPart = message.danceAssetId?.toString().orEmpty()
            return buildString {
                append(WIRE_PREFIX)
                append('|')
                append(message.type.name)
                append('|')
                append(sanitizeField(message.sessionId))
                append('|')
                append(safeParcel)
                append('|')
                append(bpmInt)
                append('|')
                append(message.intervalBeats)
                append('|')
                append(message.barEpochMs)
                append('|')
                append(message.danceIndex)
                append('|')
                append(assetPart)
                append('|')
                append(safeName)
            }
        }

        fun decodeWireMessage(raw: String): DanceSyncWireMessage? {
            if (!raw.startsWith(WIRE_PREFIX)) return null
            val parts = raw.split('|')
            if (parts.size < 10) return null
            val type = DanceSyncMessageType.entries.firstOrNull { it.name == parts[1] } ?: return null
            val sessionId = parts[2].trim()
            if (sessionId.isEmpty()) return null
            val parcelId = parts[3].trim()
            val bpm = parts[4].toFloatOrNull() ?: 0f
            val intervalBeats = parts[5].toIntOrNull() ?: DanceBarInterval.BEATS_8.beats
            val barEpochMs = parts[6].toLongOrNull() ?: 0L
            val danceIndex = parts[7].toIntOrNull()?.coerceAtLeast(0) ?: 0
            val danceAssetId = parts[8].trim().takeIf { it.isNotEmpty() }?.let { rawUuid ->
                runCatching { UUID.fromString(rawUuid) }.getOrNull()
            }
            val danceName = parts[9].trim()
            return DanceSyncWireMessage(
                type = type,
                sessionId = sessionId,
                parcelId = parcelId,
                bpm = bpm,
                intervalBeats = intervalBeats,
                barEpochMs = barEpochMs,
                danceIndex = danceIndex,
                danceAssetId = danceAssetId,
                danceName = danceName,
            )
        }

        private fun sanitizeField(value: String): String = value.replace('|', ' ').replace('\n', ' ').trim()
    }
}
