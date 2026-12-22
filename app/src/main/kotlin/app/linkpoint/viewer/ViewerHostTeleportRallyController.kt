package app.linkpoint.viewer

import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.truncateUtf8Bytes
import app.linkpoint.core.tools.ContactSets
import app.linkpoint.core.tools.TeleportRallyMemberStatus
import app.linkpoint.core.tools.TeleportRallyState
import app.linkpoint.core.tools.TeleportRallyTracker
import app.linkpoint.viewer.calendar.EventCalendarIntents
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Cohesive feature controller for live Teleport Rally tracking, rate-limited batch teleport
 * lures, optional offline SLURL IM fallback, and Android 16+ Live Update synchronization,
 * delegated from [ViewerHost].
 */
internal class ViewerHostTeleportRallyController(
    private val host: ViewerHost,
) {
    private var batchTeleportJob: Job? = null
    private var teleportRallyExpiryJob: Job? = null
    private val teleportRallyTracker = TeleportRallyTracker()

    val activeTeleportRally: StateFlow<TeleportRallyState?> = teleportRallyTracker.state

    /**
     * Launches session observers correlating incoming lure replies, live radar presence,
     * region transitions, disconnect events, inactivity expiry, and Live Update notifications.
     */
    fun startObservers() {
        host.scope.launch {
            host.session.lureReplyEvents.collect { event ->
                teleportRallyTracker.onLureReply(event)
            }
        }
        host.scope.launch {
            host.session.nearby.collect { nearbyList ->
                if (teleportRallyTracker.state.value != null && nearbyList.isNotEmpty()) {
                    teleportRallyTracker.onNearbyAvatars(nearbyList.mapTo(HashSet(nearbyList.size)) { it.id })
                }
            }
        }
        host.scope.launch {
            host.session.radarPresenceEvents.collect { event ->
                teleportRallyTracker.onRadarPresenceEvent(event)
            }
        }
        host.scope.launch {
            host.session.region.collect { regionInfo ->
                teleportRallyTracker.onRegionChanged(regionInfo?.name)
            }
        }
        host.scope.launch {
            host.session.state.collect { st ->
                teleportRallyTracker.onConnectionStateChanged(st)
            }
        }
        host.scope.launch {
            activeTeleportRally.collect { rally ->
                teleportRallyExpiryJob?.cancel()
                teleportRallyExpiryJob = if (rally != null) {
                    host.scope.launch {
                        val remainingMs = (rally.lastActivityMs + TeleportRallyTracker.INACTIVITY_TIMEOUT_MS - System.currentTimeMillis())
                            .coerceAtLeast(1L)
                        delay(remainingMs)
                        val _ = teleportRallyTracker.expireIfStale()
                    }
                } else {
                    null
                }
                if (ViewerService.isRunning) {
                    val liveUpdateState = TeleportRallyLiveUpdateState.fromRallyState(rally)
                    withContext(Dispatchers.Main) {
                        val _ = ViewerService.syncTeleportRallyState(host.app, liveUpdateState)
                    }
                }
            }
        }
    }

    /**
     * Builds the canonical SLURL for the host's current region and avatar position, or `""`
     * when no region is currently loaded.
     */
    fun currentHostSlurl(): String {
        val regionName = host.session.region.value?.name?.trim().orEmpty()
        if (regionName.isEmpty()) return ""
        val pos = host.session.agentPosition.value
        val activeGrid = Grid.byKey(host.prefs.gridKey, host.customGrids.value)
        val gridHost = activeGrid.loginUrl
            .substringAfter("://", "")
            .substringBefore("/")
            .takeIf { it.isNotBlank() }
        return EventCalendarIntents.formatAppSlurl(
            regionName = regionName,
            localX = pos?.x?.toInt() ?: 128,
            localY = pos?.y?.toInt() ?: 128,
            localZ = pos?.z?.toInt() ?: 25,
            gridHost = gridHost,
        )
    }

    /**
     * Rate-limited batch teleport offer sender for Contact Sets and ad-hoc friend selections.
     */
    fun offerBatchTeleport(
        recipientIds: Collection<UUID>,
        message: String = "Join me",
        onComplete: ((sentCount: Int) -> Unit)? = null,
    ) {
        val friendsById = host.session.friends.value.associateBy { it.id }
        val onlineTargets = recipientIds.map { id ->
            val name = friendsById[id]?.name
                ?: host.session.knownName(id)
                ?: id.toString().take(8)
            id to name
        }
        startTeleportRally(
            title = "",
            onlineTargets = onlineTargets,
            offlineTargets = emptyList(),
            message = message,
            sendOfflineSlurl = false,
            onComplete = onComplete,
        )
    }

    /**
     * Starts a live teleport rally for [onlineTargets] and optional opt-in [offlineTargets]
     * (when [sendOfflineSlurl] is `true`), respecting [ContactSets.MAX_BATCH_TELEPORT_RECIPIENTS]
     * (20) and [ContactSets.BATCH_TELEPORT_INTERVAL_MS] (350 ms) across both teleport lures
     * and offline SLURL IMs.
     */
    fun startTeleportRally(
        title: String,
        onlineTargets: List<Pair<UUID, String>>,
        offlineTargets: List<Pair<UUID, String>> = emptyList(),
        message: String = "Join me",
        sendOfflineSlurl: Boolean = false,
        onComplete: ((sentCount: Int) -> Unit)? = null,
    ) {
        if (host.session.state.value != ConnectionState.CONNECTED) {
            onComplete?.invoke(0)
            return
        }
        val effectiveOffline = if (sendOfflineSlurl) offlineTargets else emptyList()
        val hostRegionName = host.session.region.value?.name?.trim().orEmpty()
        val hostSlurl = currentHostSlurl()
        val cleanMessage = truncateUtf8Bytes(
            message.trim().ifEmpty { "Join me" },
            254,
        )
        val nearbyIds = host.session.nearby.value.mapTo(HashSet()) { it.id }
        val rally = teleportRallyTracker.startRally(
            title = title,
            hostRegionName = hostRegionName,
            hostSlurl = hostSlurl,
            inviteMessage = cleanMessage,
            onlineTargets = onlineTargets,
            offlineTargets = effectiveOffline,
            nearbyAvatarIds = nearbyIds,
            selfId = host.session.selfId,
        )
        if (rally == null) {
            onComplete?.invoke(0)
            return
        }
        val onlineToSend = rally.onlineMembers
            .filter { it.status == TeleportRallyMemberStatus.QUEUED }
        val offlineToSend = if (sendOfflineSlurl && hostSlurl.isNotBlank()) {
            rally.offlineMembers
        } else {
            emptyList()
        }
        val totalDispatches = onlineToSend.size + offlineToSend.size
        if (totalDispatches == 0) {
            onComplete?.invoke(0)
            return
        }
        batchTeleportJob?.cancel()
        batchTeleportJob = host.scope.launch {
            var sent = 0
            var dispatchIndex = 0
            for (member in onlineToSend) {
                if (host.session.state.value != ConnectionState.CONNECTED) break
                val ok = try {
                    host.session.offerTeleport(member.agentId, cleanMessage)
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    false
                }
                if (ok) {
                    sent++
                    teleportRallyTracker.markInvited(member.agentId)
                }
                dispatchIndex++
                if (dispatchIndex < totalDispatches) {
                    delay(ContactSets.BATCH_TELEPORT_INTERVAL_MS)
                }
            }
            if (offlineToSend.isNotEmpty() && hostSlurl.isNotBlank()) {
                val slurlImText = "$cleanMessage — $hostSlurl"
                for (member in offlineToSend) {
                    if (host.session.state.value != ConnectionState.CONNECTED) break
                    val ok = try {
                        host.session.sendInstantMessage(
                            toId = member.agentId,
                            text = slurlImText,
                            peerName = member.displayName,
                        )
                        true
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        false
                    }
                    if (ok) {
                        sent++
                        teleportRallyTracker.markOfflineSlurlSent(member.agentId)
                    }
                    dispatchIndex++
                    if (dispatchIndex < totalDispatches) {
                        delay(ContactSets.BATCH_TELEPORT_INTERVAL_MS)
                    }
                }
            }
            onComplete?.invoke(sent)
        }
    }

    /**
     * Resends staggered teleport offers to all pending (`INVITED`) or `DECLINED` online members
     * of the currently active teleport rally.
     */
    fun resendTeleportRallyToPending(onComplete: ((sentCount: Int) -> Unit)? = null) {
        val rally = teleportRallyTracker.state.value
        if (rally == null || host.session.state.value != ConnectionState.CONNECTED) {
            onComplete?.invoke(0)
            return
        }
        val targetIds = rally.pendingOrDeclinedOnlineIds
            .take(ContactSets.MAX_BATCH_TELEPORT_RECIPIENTS)
        if (targetIds.isEmpty()) {
            onComplete?.invoke(0)
            return
        }
        val cleanMessage = truncateUtf8Bytes(
            rally.inviteMessage.trim().ifEmpty { "Join me" },
            254,
        )
        teleportRallyTracker.markRequeued(targetIds)
        batchTeleportJob?.cancel()
        batchTeleportJob = host.scope.launch {
            var sent = 0
            for ((index, targetId) in targetIds.withIndex()) {
                if (host.session.state.value != ConnectionState.CONNECTED) break
                val ok = try {
                    host.session.offerTeleport(targetId, cleanMessage)
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    false
                }
                if (ok) {
                    sent++
                    teleportRallyTracker.markInvited(targetId)
                }
                if (index + 1 < targetIds.size) {
                    delay(ContactSets.BATCH_TELEPORT_INTERVAL_MS)
                }
            }
            onComplete?.invoke(sent)
        }
    }

    /** Dismisses the currently active teleport rally and cancels any in-flight batch sends. */
    fun dismissTeleportRally() {
        batchTeleportJob?.cancel()
        batchTeleportJob = null
        teleportRallyExpiryJob?.cancel()
        teleportRallyExpiryJob = null
        teleportRallyTracker.dismiss()
    }
}
