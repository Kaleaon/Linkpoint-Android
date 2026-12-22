package app.linkpoint.core.tools

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.LureReplyEvent
import app.linkpoint.core.model.RadarPresenceEvent
import app.linkpoint.core.model.RadarPresenceTransition
import app.linkpoint.core.model.TeleportRallyMember
import app.linkpoint.core.model.TeleportRallyMemberStatus
import app.linkpoint.core.model.TeleportRallyState
import app.linkpoint.core.net.Messages
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * Pure-Kotlin session-scoped state tracker for batch teleport rallies.
 *
 * Correlates outgoing teleport lures and optional offline SLURL IMs with incoming
 * `ACCEPT_LURE` / `DENY_LURE` replies, live radar presence (`nearby` / `radarPresenceEvents`),
 * region transitions, connection drops, and the 15-minute inactivity timeout.
 */
class TeleportRallyTracker(
    private val clock: () -> Long = System::currentTimeMillis,
    private val idGenerator: () -> UUID = UUID::randomUUID,
) {
    private val _state = MutableStateFlow<TeleportRallyState?>(null)
    val state: StateFlow<TeleportRallyState?> = _state.asStateFlow()

    /**
     * Starts a new rally for [onlineTargets] and optional [offlineTargets] (when opt-in SLURL
     * fallback is enabled), capped at [ContactSets.MAX_BATCH_TELEPORT_RECIPIENTS] total entries.
     * Any online invitee already present in [nearbyAvatarIds] is immediately marked [TeleportRallyMemberStatus.ARRIVED].
     *
     * Returns the created [TeleportRallyState], or `null` if no valid recipients exist or all
     * online invitees are already present with no offline messages queued.
     */
    @Synchronized
    fun startRally(
        title: String,
        hostRegionName: String,
        hostSlurl: String,
        inviteMessage: String,
        onlineTargets: List<Pair<UUID, String>>,
        offlineTargets: List<Pair<UUID, String>> = emptyList(),
        nearbyAvatarIds: Set<UUID> = emptySet(),
        selfId: UUID? = null,
    ): TeleportRallyState? {
        val now = clock()
        val seen = HashSet<UUID>()
        val members = ArrayList<TeleportRallyMember>(ContactSets.MAX_BATCH_TELEPORT_RECIPIENTS)

        for ((id, name) in onlineTargets) {
            if (members.size >= ContactSets.MAX_BATCH_TELEPORT_RECIPIENTS) break
            if (id == Messages.NULL_UUID || id == selfId || !seen.add(id)) continue
            val initialStatus = if (id in nearbyAvatarIds) {
                TeleportRallyMemberStatus.ARRIVED
            } else {
                TeleportRallyMemberStatus.QUEUED
            }
            members.add(
                TeleportRallyMember(
                    agentId = id,
                    displayName = name.trim().ifEmpty { id.toString().take(8) },
                    isOnlineTarget = true,
                    status = initialStatus,
                    updatedAtMs = now,
                ),
            )
        }

        for ((id, name) in offlineTargets) {
            if (members.size >= ContactSets.MAX_BATCH_TELEPORT_RECIPIENTS) break
            if (id == Messages.NULL_UUID || id == selfId || !seen.add(id)) continue
            members.add(
                TeleportRallyMember(
                    agentId = id,
                    displayName = name.trim().ifEmpty { id.toString().take(8) },
                    isOnlineTarget = false,
                    status = TeleportRallyMemberStatus.QUEUED,
                    updatedAtMs = now,
                ),
            )
        }

        if (members.isEmpty()) {
            _state.value = null
            return null
        }

        val rally = TeleportRallyState(
            id = idGenerator(),
            title = title.trim(),
            hostRegionName = hostRegionName.trim(),
            hostSlurl = hostSlurl.trim(),
            inviteMessage = inviteMessage.trim(),
            startedAtMs = now,
            lastActivityMs = now,
            members = members,
        )
        if (shouldAutoClearOnCompletion(rally)) {
            _state.value = null
            return null
        }
        _state.value = rally
        return rally
    }

    /** Marks an online invitee as [TeleportRallyMemberStatus.INVITED] once the lure packet is sent. */
    @Synchronized
    fun markInvited(agentId: UUID) {
        val current = _state.value ?: return
        val now = clock()
        var changed = false
        val updated = current.members.map { member ->
            if (member.agentId == agentId && member.isOnlineTarget && member.status != TeleportRallyMemberStatus.ARRIVED) {
                changed = true
                member.copy(
                    status = TeleportRallyMemberStatus.INVITED,
                    updatedAtMs = now,
                    replyMessage = null,
                )
            } else {
                member
            }
        }
        if (!changed) return
        _state.value = current.copy(lastActivityMs = now, members = updated)
    }

    /** Marks a queued online invitee as [TeleportRallyMemberStatus.QUEUED] before resending a lure. */
    @Synchronized
    fun markRequeued(agentIds: Collection<UUID>) {
        val current = _state.value ?: return
        if (agentIds.isEmpty()) return
        val idSet = agentIds.toHashSet()
        val now = clock()
        var changed = false
        val updated = current.members.map { member ->
            if (member.agentId in idSet && member.isOnlineTarget && member.status != TeleportRallyMemberStatus.ARRIVED) {
                changed = true
                member.copy(
                    status = TeleportRallyMemberStatus.QUEUED,
                    updatedAtMs = now,
                    replyMessage = null,
                )
            } else {
                member
            }
        }
        if (!changed) return
        _state.value = current.copy(lastActivityMs = now, members = updated)
    }

    /** Marks an offline fallback recipient as [TeleportRallyMemberStatus.OFFLINE_SLURL_SENT]. */
    @Synchronized
    fun markOfflineSlurlSent(agentId: UUID) {
        val current = _state.value ?: return
        val now = clock()
        var changed = false
        val updated = current.members.map { member ->
            if (member.agentId == agentId && !member.isOnlineTarget) {
                changed = true
                member.copy(
                    status = TeleportRallyMemberStatus.OFFLINE_SLURL_SENT,
                    updatedAtMs = now,
                )
            } else {
                member
            }
        }
        if (!changed) return
        val next = current.copy(lastActivityMs = now, members = updated)
        _state.value = if (shouldAutoClearOnCompletion(next)) null else next
    }

    /** Applies an incoming `ACCEPT_LURE` or `DENY_LURE` reply to a matching rally member. */
    @Synchronized
    fun onLureReply(event: LureReplyEvent) {
        val current = _state.value ?: return
        val now = clock()
        var changed = false
        val updated = current.members.map { member ->
            if (member.agentId == event.fromAgentId && member.status != TeleportRallyMemberStatus.ARRIVED) {
                changed = true
                val nextStatus = if (event.accepted) {
                    TeleportRallyMemberStatus.ACCEPTED
                } else {
                    TeleportRallyMemberStatus.DECLINED
                }
                member.copy(
                    displayName = event.fromName?.takeIf { it.isNotBlank() } ?: member.displayName,
                    status = nextStatus,
                    updatedAtMs = now,
                    replyMessage = event.message?.takeIf { it.isNotBlank() },
                )
            } else {
                member
            }
        }
        if (!changed) return
        _state.value = current.copy(lastActivityMs = now, members = updated)
    }

    /** Marks any active rally members currently present in [nearbyAvatarIds] as [TeleportRallyMemberStatus.ARRIVED]. */
    @Synchronized
    fun onNearbyAvatars(nearbyAvatarIds: Set<UUID>) {
        val current = _state.value ?: return
        if (nearbyAvatarIds.isEmpty()) return
        val now = clock()
        var changed = false
        val updated = current.members.map { member ->
            if (member.agentId in nearbyAvatarIds && member.status != TeleportRallyMemberStatus.ARRIVED) {
                changed = true
                member.copy(
                    status = TeleportRallyMemberStatus.ARRIVED,
                    updatedAtMs = now,
                )
            } else {
                member
            }
        }
        if (!changed) return
        val next = current.copy(lastActivityMs = now, members = updated)
        _state.value = if (shouldAutoClearOnCompletion(next)) null else next
    }

    /** Correlates a live [RadarPresenceEvent] ENTER transition with an active rally invitee. */
    @Synchronized
    fun onRadarPresenceEvent(event: RadarPresenceEvent) {
        if (event.transition != RadarPresenceTransition.ENTER) return
        onNearbyAvatars(setOf(event.avatarId))
    }

    /** Automatically clears the active rally when the host moves to a different region. */
    @Synchronized
    fun onRegionChanged(newRegionName: String?) {
        val current = _state.value ?: return
        val normalized = newRegionName?.trim().orEmpty()
        if (normalized.isEmpty()) return
        if (current.hostRegionName.isNotEmpty() && !current.hostRegionName.equals(normalized, ignoreCase = true)) {
            _state.value = null
        }
    }

    /** Automatically clears the active rally when the session disconnects. */
    @Synchronized
    fun onConnectionStateChanged(connectionState: ConnectionState) {
        if (connectionState != ConnectionState.CONNECTED && _state.value != null) {
            _state.value = null
        }
    }

    /** Clears the active rally if [INACTIVITY_TIMEOUT_MS] has elapsed since [TeleportRallyState.lastActivityMs]. */
    @Synchronized
    fun expireIfStale(nowMs: Long = clock()): Boolean {
        val current = _state.value ?: return false
        if (nowMs - current.lastActivityMs >= INACTIVITY_TIMEOUT_MS) {
            _state.value = null
            return true
        }
        return false
    }

    /** Explicitly dismisses any active rally. */
    @Synchronized
    fun dismiss() {
        _state.value = null
    }

    private fun shouldAutoClearOnCompletion(rally: TeleportRallyState): Boolean = rally.allOnlineArrived && !rally.hasQueuedOfflineSends

    companion object {
        const val INACTIVITY_TIMEOUT_MS: Long = 15L * 60_000L
    }
}
