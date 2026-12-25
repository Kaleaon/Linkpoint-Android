package app.linkpoint.viewer

import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.scene.SavedLookPreset
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.calendar.EventReadyKit
import app.linkpoint.viewer.calendar.ScheduledEventReminder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/**
 * Coordinates one-tap [EventReadyKit] execution for scheduled event reminders.
 *
 * Execution order:
 * 1. When disconnected (cold start), queues the reminder until [onConnected] fires, then runs
 *    with `awaitWearablesSync = true`.
 * 2. Equips the attached outfit folder via [ShortcutOutfitEquipCoordinator.launchEquip] and awaits
 *    completion; invalid or missing outfit folders surface a clear notice and allow remaining
 *    steps to continue.
 * 3. Applies the attached [SavedLookPreset], surfacing a notice if the preset was deleted.
 * 4. Routes the venue teleport through [PreTeleportReadinessCoordinator.requestTeleport] so
 *    crowd checks and Safe Arrival prompting stay enforced.
 * 5. Dispatches friend invites via [ViewerHostTeleportRallyController.startTeleportRally] **only
 *    after** the avatar arrives in the destination region, never sending `StartLure` offers from
 *    the departure region, and sending offline SLURL IMs only when opted in.
 */
internal class EventReadyKitCoordinator(
    private val scope: CoroutineScope,
    private val isConnected: () -> Boolean,
    private val currentGridScope: () -> String,
    private val normalizeGridScope: (String) -> String,
    private val currentRegionFlow: StateFlow<RegionInfo?>,
    private val equipOutfit: (folderId: UUID, awaitWearablesSync: Boolean) -> Job,
    private val findLookPreset: (presetId: String) -> SavedLookPreset?,
    private val applyLookPreset: (SavedLookPreset) -> Unit,
    private val requestTeleport: (PreTeleportRequest) -> Unit,
    private val executeTeleport: suspend (regionName: String, x: Float, y: Float, z: Float) -> Unit,
    private val resolveInviteTargets: (
        friendIds: List<UUID>,
    ) -> Pair<List<Pair<UUID, String>>, List<Pair<UUID, String>>>,
    private val startTeleportRally: (
        title: String,
        onlineTargets: List<Pair<UUID, String>>,
        offlineTargets: List<Pair<UUID, String>>,
        message: String,
        sendOfflineSlurl: Boolean,
    ) -> Unit,
    private val postNotice: (String) -> Unit,
    private val formatMissingOutfitNotice: (label: String) -> String,
    private val formatMissingLookPresetNotice: (name: String) -> String,
    private val formatInviteMessage: (eventTitle: String) -> String,
    private val navigateToWorld: () -> Unit,
    private val arrivalTimeoutMs: Long = DEFAULT_ARRIVAL_TIMEOUT_MS,
) {
    private data class QueuedLaunch(
        val reminder: ScheduledEventReminder,
        val slurlOverride: String?,
        val expectedGridScope: String,
    )

    private data class TargetLocation(
        val regionName: String,
        val x: Int,
        val y: Int,
        val z: Int,
    )

    private val lock = Any()
    private var activeJob: Job? = null
    private var queuedLaunch: QueuedLaunch? = null

    /** True when a Ready Kit execution is currently running. */
    val isActive: Boolean
        get() = synchronized(lock) { activeJob?.isActive == true }

    /** True when a cold-start Ready Kit is queued waiting for login to complete. */
    val hasQueuedLaunch: Boolean
        get() = synchronized(lock) { queuedLaunch != null }

    /**
     * Launches [reminder]'s [EventReadyKit] immediately if connected, or queues it for execution
     * once [onConnected] fires on cold start.
     */
    fun launch(
        reminder: ScheduledEventReminder,
        slurlOverride: String? = null,
        expectedGridScope: String? = null,
    ): Job? {
        if (!reminder.hasReadyKit) return null
        val normalizedExpectedScope = normalizeOptionalScope(expectedGridScope ?: reminder.gridScope)
        if (!isConnected()) {
            val previous = synchronized(lock) {
                queuedLaunch = QueuedLaunch(
                    reminder = reminder,
                    slurlOverride = slurlOverride,
                    expectedGridScope = normalizedExpectedScope,
                )
                val prev = activeJob
                activeJob = null
                prev
            }
            previous?.cancel()
            return null
        }
        if (!matchesConnectedScope(normalizedExpectedScope)) return null
        synchronized(lock) {
            queuedLaunch = null
        }
        return startExecution(
            reminder = reminder,
            slurlOverride = slurlOverride,
            expectedGridScope = normalizedExpectedScope.ifEmpty { normalizeOptionalScope(currentGridScope()) },
            awaitWearablesSync = false,
        )
    }

    /**
     * Flushes any cold-start queued Ready Kit once the session reaches `CONNECTED`, ensuring
     * [ShortcutOutfitEquipCoordinator.launchEquip] waits for `AgentWearablesUpdate` sync first.
     * Drops the queued launch if its non-blank [QueuedLaunch.expectedGridScope] does not match
     * the currently connected grid scope.
     */
    fun onConnected(): Job? {
        val pending = synchronized(lock) {
            val next = queuedLaunch
            queuedLaunch = null
            next
        } ?: return null
        if (!matchesConnectedScope(pending.expectedGridScope)) return null
        return startExecution(
            reminder = pending.reminder,
            slurlOverride = pending.slurlOverride,
            expectedGridScope = pending.expectedGridScope.ifEmpty { normalizeOptionalScope(currentGridScope()) },
            awaitWearablesSync = true,
        )
    }

    /**
     * Clears any queued cold-start Ready Kit whose normalized [QueuedLaunch.expectedGridScope]
     * matches one of [scopes]. Preserves active jobs and queued launches belonging to other grids.
     */
    fun cancelQueuedForGridScopes(scopes: Set<String>) {
        if (scopes.isEmpty()) return
        val normalizedScopes = scopes.mapNotNull { raw ->
            normalizeOptionalScope(raw).takeIf { it.isNotEmpty() }
        }
        if (normalizedScopes.isEmpty()) return
        synchronized(lock) {
            val pending = queuedLaunch ?: return
            val pendingScope = pending.expectedGridScope
            if (pendingScope.isNotEmpty() &&
                normalizedScopes.any { it.equals(pendingScope, ignoreCase = true) }
            ) {
                queuedLaunch = null
            }
        }
    }

    private fun matchesConnectedScope(expectedGridScope: String): Boolean = isConnected() &&
        (expectedGridScope.isEmpty() || expectedGridScope.equals(normalizeOptionalScope(currentGridScope()), ignoreCase = true))

    private fun normalizeOptionalScope(rawScope: String): String {
        val trimmed = rawScope.trim()
        if (trimmed.isEmpty()) return ""
        return normalizeGridScope(trimmed).trim()
    }

    /** Cancels any in-flight Ready Kit job (e.g. on disconnect) without discarding a queued cold-start kit. */
    fun cancelActive() {
        val toCancel = synchronized(lock) {
            val existing = activeJob
            activeJob = null
            existing
        }
        toCancel?.cancel()
    }

    /** Cancels any in-flight Ready Kit job and clears any queued cold-start kit. */
    fun cancelAll() {
        val toCancel = synchronized(lock) {
            queuedLaunch = null
            val existing = activeJob
            activeJob = null
            existing
        }
        toCancel?.cancel()
    }

    private fun startExecution(
        reminder: ScheduledEventReminder,
        slurlOverride: String?,
        expectedGridScope: String,
        awaitWearablesSync: Boolean,
    ): Job {
        val nextJob = scope.launch(start = CoroutineStart.LAZY) {
            try {
                runKit(
                    reminder = reminder,
                    slurlOverride = slurlOverride,
                    expectedGridScope = expectedGridScope,
                    awaitWearablesSync = awaitWearablesSync,
                )
            } catch (e: CancellationException) {
                throw e
            }
        }
        val previousJob = synchronized(lock) {
            val prev = activeJob
            activeJob = nextJob
            prev
        }
        previousJob?.cancel()
        val _ = nextJob.invokeOnCompletion {
            synchronized(lock) {
                if (activeJob === nextJob) {
                    activeJob = null
                }
            }
        }
        val _ = nextJob.start()
        return nextJob
    }

    private suspend fun runKit(
        reminder: ScheduledEventReminder,
        slurlOverride: String?,
        expectedGridScope: String,
        awaitWearablesSync: Boolean,
    ) {
        if (!matchesConnectedScope(expectedGridScope)) return
        val kit = reminder.readyKit?.sanitized() ?: return

        // Step 1: Equip outfit (with wearables sync on cold start).
        val rawOutfitId = kit.outfitFolderId
        if (!rawOutfitId.isNullOrBlank()) {
            val folderUuid = runCatching { UUID.fromString(rawOutfitId) }.getOrNull()
            if (folderUuid == null) {
                postNotice(formatMissingOutfitNotice(kit.outfitLabel ?: rawOutfitId))
            } else {
                val equipJob = equipOutfit(folderUuid, awaitWearablesSync)
                equipJob.join()
            }
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (!matchesConnectedScope(expectedGridScope)) return
        }

        // Step 2: Apply saved Phototools look preset.
        val rawPresetId = kit.lookPresetId
        if (!rawPresetId.isNullOrBlank()) {
            val preset = findLookPreset(rawPresetId)
            if (preset != null) {
                applyLookPreset(preset)
            } else {
                postNotice(formatMissingLookPresetNotice(kit.lookPresetName ?: rawPresetId))
            }
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (!matchesConnectedScope(expectedGridScope)) return
        }

        // Step 3: Route venue teleport through PreTeleportReadinessCoordinator.
        val target = resolveTargetLocation(reminder, slurlOverride) ?: return
        navigateToWorld()

        val teleportDispatched = CompletableDeferred<Boolean>()
        requestTeleport(
            PreTeleportRequest(
                displayTitle = reminder.title.ifBlank { target.regionName },
                regionName = target.regionName,
                x = target.x,
                y = target.y,
                z = target.z,
                origin = PreTeleportOrigin.EVENT_READY_KIT,
                executeTeleport = execute@{
                    // Safe Arrival can retain this callback independently of the Ready Kit job.
                    if (!matchesConnectedScope(expectedGridScope)) {
                        val _ = teleportDispatched.complete(false)
                        return@execute
                    }
                    try {
                        executeTeleport(
                            target.regionName,
                            target.x.toFloat(),
                            target.y.toFloat(),
                            target.z.toFloat(),
                        )
                        val _ = teleportDispatched.complete(true)
                    } catch (e: CancellationException) {
                        val _ = teleportDispatched.complete(false)
                        throw e
                    } catch (_: Throwable) {
                        val _ = teleportDispatched.complete(false)
                    }
                },
            ),
        )

        // Step 4: Dispatch friend invites ONLY after arrival in the destination region.
        val friendUuids = kit.inviteFriendIds
            .asSequence()
            .mapNotNull { raw -> runCatching { UUID.fromString(raw) }.getOrNull() }
            .distinct()
            .take(EventReadyKit.MAX_INVITE_FRIENDS)
            .toList()
        if (friendUuids.isEmpty()) return

        val dispatched = withTimeoutOrNull(arrivalTimeoutMs) {
            teleportDispatched.await()
        } ?: false
        if (!dispatched || !matchesConnectedScope(expectedGridScope)) return

        val arrived = withTimeoutOrNull(arrivalTimeoutMs) {
            currentRegionFlow.first { region ->
                region != null && region.name.equals(target.regionName, ignoreCase = true)
            }
        }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (arrived == null || !matchesConnectedScope(expectedGridScope)) return

        val (onlineTargets, offlineTargets) = resolveInviteTargets(friendUuids)
        val effectiveOffline = if (kit.sendOfflineSlurl) offlineTargets else emptyList()
        if (onlineTargets.isEmpty() && effectiveOffline.isEmpty()) return
        if (!matchesConnectedScope(expectedGridScope)) return

        startTeleportRally(
            reminder.title,
            onlineTargets,
            effectiveOffline,
            formatInviteMessage(reminder.title),
            kit.sendOfflineSlurl,
        )
    }

    private fun resolveTargetLocation(
        reminder: ScheduledEventReminder,
        slurlOverride: String?,
    ): TargetLocation? {
        val region = reminder.regionName.trim()
        if (region.isNotEmpty()) {
            return TargetLocation(
                regionName = region,
                x = reminder.localX,
                y = reminder.localY,
                z = reminder.localZ,
            )
        }
        val candidateSlurl = slurlOverride?.trim()?.takeIf { it.isNotEmpty() }
            ?: reminder.slurl.trim().takeIf { it.isNotEmpty() }
            ?: return null
        val parsed = SlurlParser.parse(candidateSlurl) ?: return null
        val parsedRegion = parsed.region.trim()
        if (parsedRegion.isEmpty()) return null
        return TargetLocation(
            regionName = parsedRegion,
            x = parsed.x,
            y = parsed.y,
            z = parsed.z,
        )
    }

    companion object {
        const val DEFAULT_ARRIVAL_TIMEOUT_MS: Long = 60_000L
    }
}
