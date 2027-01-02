package app.linkpoint.viewer

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.EstateAccessDeltaFlags
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.ParcelAccessEntry
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.GriefGuardAnomalyKind
import app.linkpoint.core.scene.GriefGuardCoordinator
import app.linkpoint.core.scene.GriefGuardIncident
import app.linkpoint.core.scene.SafetyWatchlistEntry
import app.linkpoint.core.scene.SafetyWatchlistSnapshot
import app.linkpoint.core.scene.SafetyWatchlistTier
import app.linkpoint.viewer.data.defaultAccountScope
import app.linkpoint.viewer.data.saveSafetyWatchlist
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/** Spacing between simulator UDP moderation commands during Bouncer Mode batch execution. */
const val BOUNCER_BATCH_COMMAND_THROTTLE_MS = 150L

private val SAFETY_WATCHLIST_ZERO_UUID: UUID = UUID(0L, 0L)

/** Destructive or containment batch moderation action executed from the radar Bouncer Deck. */
enum class BouncerBatchAction {
    FREEZE,
    EJECT,
    PARCEL_BAN,
    ESTATE_BAN,
    CONTAIN_AND_LOG,
}

/** Target resident passed to [executeBouncerBatchAction]. */
data class BouncerBatchTarget(
    val avatarId: UUID,
    val displayName: String,
    val entryName: String = displayName,
    val avatar: NearbyAvatar? = null,
)

/** Summary returned by [executeBouncerBatchAction] for UI feedback and verification. */
data class BouncerBatchExecutionReport(
    val action: BouncerBatchAction,
    val attemptedCount: Int,
    val succeededIds: Set<UUID>,
    val skippedSelfOrInvalidCount: Int = 0,
    val skippedPermissionActions: List<String> = emptyList(),
    val mutedCount: Int = 0,
    val derenderedCount: Int = 0,
    val clippedCount: Int = 0,
    val watchlistedCount: Int = 0,
    val frozenCount: Int = 0,
    val ejectedCount: Int = 0,
    val parcelBannedCount: Int = 0,
    val estateBannedCount: Int = 0,
)

/** Reactive persistent safety watchlist scoped to the active account and grid. */
val ViewerHost.safetyWatchlist: StateFlow<SafetyWatchlistSnapshot>
    get() = runtime.safetyWatchlistStore.state

/** Latest in-session watchlist radar alert state, or `null` when dismissed/empty. */
val ViewerHost.latestWatchlistAlertState: StateFlow<RadarWatchlistAlertState?>
    get() = runtime.latestWatchlistAlert.asStateFlow()

/** Dismisses the latest watchlist alert banner/state. */
fun ViewerHost.dismissLatestWatchlistAlert() {
    runtime.latestWatchlistAlert.value = null
}

/** Resolves the canonical account/grid scope used for safety watchlist persistence. */
fun ViewerHost.activeSafetyWatchlistScope(): String = resolveLiveSessionAccountScopeOrNull() ?: prefs.defaultAccountScope()

/**
 * Adds or updates a resident in the persistent safety watchlist and saves it to the active
 * account/grid scope. Returns `null` if [avatarId] is the local self avatar or zero UUID.
 */
fun ViewerHost.upsertSafetyWatchlistEntry(
    avatarId: UUID,
    displayName: String,
    tier: SafetyWatchlistTier = SafetyWatchlistTier.WATCH,
    anomalyKinds: Set<GriefGuardAnomalyKind> = emptySet(),
    note: String = "",
    expiresAtMs: Long? = null,
    nowMs: Long = System.currentTimeMillis(),
): SafetyWatchlistEntry? {
    if (avatarId == SAFETY_WATCHLIST_ZERO_UUID || avatarId == session.selfId) {
        return null
    }
    val existing = runtime.safetyWatchlistStore.state.value.entriesById[avatarId]?.takeUnless { it.isExpired(nowMs) }
    val entry = SafetyWatchlistEntry(
        avatarId = avatarId,
        displayName = displayName.trim().ifEmpty { existing?.displayName ?: avatarId.toString() },
        tier = tier,
        anomalyTags = anomalyKinds,
        note = note,
        createdAtMs = existing?.createdAtMs ?: nowMs,
        expiresAtMs = expiresAtMs ?: existing?.expiresAtMs,
    )
    if (!runtime.safetyWatchlistStore.upsert(entry = entry, selfAvatarId = session.selfId)) {
        return null
    }
    prefs.saveSafetyWatchlist(
        accountKey = activeSafetyWatchlistScope(),
        entries = runtime.safetyWatchlistStore.state.value.entries,
    )
    return runtime.safetyWatchlistStore.state.value.entriesById[avatarId] ?: entry
}

/** Removes a resident from the persistent safety watchlist for the active account/grid scope. */
fun ViewerHost.removeSafetyWatchlistEntry(avatarId: UUID): Boolean {
    val removed = runtime.safetyWatchlistStore.remove(avatarId)
    if (removed) {
        prefs.saveSafetyWatchlist(
            accountKey = activeSafetyWatchlistScope(),
            entries = runtime.safetyWatchlistStore.state.value.entries,
        )
        if (runtime.latestWatchlistAlert.value?.avatarId == avatarId) {
            runtime.latestWatchlistAlert.value = null
        }
    }
    return removed
}

/**
 * One-tap promotion of a [GriefGuardIncident] offender into the persistent safety watchlist.
 * Merges the incident's anomaly tag with any existing entry and marks the incident promoted.
 */
fun ViewerHost.promoteGriefGuardIncidentToWatchlist(
    incident: GriefGuardIncident,
    tier: SafetyWatchlistTier = SafetyWatchlistTier.HOSTILE,
    note: String = "",
    expiresAtMs: Long? = null,
    nowMs: Long = System.currentTimeMillis(),
): SafetyWatchlistEntry? {
    val offenderId = GriefGuardCoordinator.resolveWatchlistOffenderId(incident) ?: return null
    if (offenderId == SAFETY_WATCHLIST_ZERO_UUID || offenderId == session.selfId) {
        return null
    }
    val resolvedName = incident.offenderName?.takeIf { it.isNotBlank() }
        ?: session.nearby.value.firstOrNull { it.id == offenderId }?.name?.takeIf { it.isNotBlank() }
        ?: incident.objectName?.takeIf { it.isNotBlank() }
        ?: offenderId.toString()
    val entry = upsertSafetyWatchlistEntry(
        avatarId = offenderId,
        displayName = resolvedName,
        tier = tier,
        anomalyKinds = setOf(incident.reason),
        note = note,
        expiresAtMs = expiresAtMs,
        nowMs = nowMs,
    ) ?: return null
    griefGuard.markPromotedWatchlist(incident.targetId)
    return entry
}

/**
 * Executes a confirmed Bouncer Mode batch moderation action across [targets].
 *
 * Guarantees:
 * - Never targets [session.selfId] or the zero UUID.
 * - Gates network, parcel avatar moderation, parcel ban list, and estate ban calls on explicit
 *   connection and permission flags.
 * - Throttles consecutive simulator UDP commands by [BOUNCER_BATCH_COMMAND_THROTTLE_MS].
 */
suspend fun ViewerHost.executeBouncerBatchAction(
    action: BouncerBatchAction,
    targets: List<BouncerBatchTarget>,
    parcelBanExpiryEpochSeconds: Int = 0,
    containWatchlistTier: SafetyWatchlistTier = SafetyWatchlistTier.HOSTILE,
    containWatchlistNote: String = "",
    isConnected: Boolean = session.state.value == ConnectionState.CONNECTED,
    canModerateParcelAvatars: Boolean = false,
    canModerateLand: Boolean = false,
    canManageEstate: Boolean = false,
    delayFn: suspend (Long) -> Unit = ::delay,
): BouncerBatchExecutionReport {
    val selfId = session.selfId
    var skippedSelfOrInvalid = 0
    val validTargets = LinkedHashMap<UUID, BouncerBatchTarget>()
    for (target in targets) {
        if (target.avatarId == SAFETY_WATCHLIST_ZERO_UUID || target.avatarId == selfId) {
            skippedSelfOrInvalid++
            continue
        }
        if (target.avatarId !in validTargets) {
            validTargets[target.avatarId] = target
        }
    }
    val orderedTargets = validTargets.values.toList()
    if (orderedTargets.isEmpty()) {
        return BouncerBatchExecutionReport(
            action = action,
            attemptedCount = 0,
            succeededIds = emptySet(),
            skippedSelfOrInvalidCount = skippedSelfOrInvalid,
        )
    }

    val succeededIds = LinkedHashSet<UUID>()
    val skippedPermissions = ArrayList<String>()
    var mutedCount = 0
    var derenderedCount = 0
    var clippedCount = 0
    var watchlistedCount = 0
    var frozenCount = 0
    var ejectedCount = 0
    var parcelBannedCount = 0
    var estateBannedCount = 0

    when (action) {
        BouncerBatchAction.FREEZE -> {
            if (!isConnected || !canModerateParcelAvatars) {
                skippedPermissions += "freeze"
            } else {
                orderedTargets.forEachIndexed { index, target ->
                    if (index > 0) delayFn(BOUNCER_BATCH_COMMAND_THROTTLE_MS)
                    val _ = session.freezeParcelUser(target.avatarId, unfreeze = false)
                    frozenCount++
                    succeededIds += target.avatarId
                }
            }
        }

        BouncerBatchAction.EJECT -> {
            if (!isConnected || !canModerateParcelAvatars) {
                skippedPermissions += "eject"
            } else {
                orderedTargets.forEachIndexed { index, target ->
                    if (index > 0) delayFn(BOUNCER_BATCH_COMMAND_THROTTLE_MS)
                    val _ = session.ejectParcelUser(target.avatarId, banFromParcel = false)
                    ejectedCount++
                    succeededIds += target.avatarId
                }
            }
        }

        BouncerBatchAction.PARCEL_BAN -> {
            if (!isConnected || !canModerateLand) {
                skippedPermissions += "parcel_ban"
            } else {
                val updated = mergeParcelBanEntries(
                    existing = session.parcelBannedList.value,
                    targets = orderedTargets,
                    expiryEpochSeconds = parcelBanExpiryEpochSeconds,
                )
                val _ = session.updateParcelAccessList(
                    isBanList = true,
                    entries = updated,
                )
                parcelBannedCount = orderedTargets.size
                orderedTargets.forEach { succeededIds += it.avatarId }
            }
        }

        BouncerBatchAction.ESTATE_BAN -> {
            if (!isConnected || !canManageEstate) {
                skippedPermissions += "estate_ban"
            } else {
                orderedTargets.forEachIndexed { index, target ->
                    if (index > 0) delayFn(BOUNCER_BATCH_COMMAND_THROTTLE_MS)
                    session.updateEstateAccess(
                        flags = EstateAccessDeltaFlags.BANNED_AGENT_ADD,
                        targetId = target.avatarId,
                    )
                    estateBannedCount++
                    succeededIds += target.avatarId
                }
            }
        }

        BouncerBatchAction.CONTAIN_AND_LOG -> {
            if (!isConnected) {
                skippedPermissions += "mute"
            }
            if (!isConnected || !canModerateParcelAvatars) {
                skippedPermissions += "eject"
            }
            if (!isConnected || !canModerateLand) {
                skippedPermissions += "parcel_ban"
            }
            var udpCommandCount = 0
            for (target in orderedTargets) {
                if (isConnected) {
                    if (udpCommandCount > 0) delayFn(BOUNCER_BATCH_COMMAND_THROTTLE_MS)
                    session.muteEntity(target.avatarId, target.entryName, isObject = false)
                    udpCommandCount++
                    mutedCount++
                }

                val _ = derenderTemporary(
                    id = target.avatarId,
                    name = target.displayName.ifBlank { "—" },
                    type = AssetBlacklistType.AVATAR,
                )
                derenderedCount++

                val resolvedAvatar = target.avatar
                    ?: session.nearby.value.firstOrNull { it.id == target.avatarId }
                    ?: NearbyAvatar(
                        id = target.avatarId,
                        name = target.displayName.takeIf { it.isNotBlank() },
                        x = (session.agentPosition.value?.x ?: 128f).toInt(),
                        y = (session.agentPosition.value?.y ?: 128f).toInt(),
                        z = (session.agentPosition.value?.z ?: 25f).toInt(),
                        distance = null,
                    )
                if (
                    clipRadarAvatarToEvidenceLocker(
                        avatar = resolvedAvatar,
                        resolvedDisplayName = target.displayName.takeIf { it.isNotBlank() },
                    ) != null
                ) {
                    clippedCount++
                }

                if (
                    upsertSafetyWatchlistEntry(
                        avatarId = target.avatarId,
                        displayName = target.displayName.ifBlank { target.entryName },
                        tier = containWatchlistTier,
                        note = containWatchlistNote,
                    ) != null
                ) {
                    watchlistedCount++
                }

                if (isConnected && canModerateParcelAvatars) {
                    if (udpCommandCount > 0) delayFn(BOUNCER_BATCH_COMMAND_THROTTLE_MS)
                    val _ = session.ejectParcelUser(target.avatarId, banFromParcel = false)
                    udpCommandCount++
                    ejectedCount++
                }
                succeededIds += target.avatarId
            }

            if (isConnected && canModerateLand) {
                if (udpCommandCount > 0) delayFn(BOUNCER_BATCH_COMMAND_THROTTLE_MS)
                val updated = mergeParcelBanEntries(
                    existing = session.parcelBannedList.value,
                    targets = orderedTargets,
                    expiryEpochSeconds = parcelBanExpiryEpochSeconds,
                )
                val _ = session.updateParcelAccessList(
                    isBanList = true,
                    entries = updated,
                )
                parcelBannedCount = orderedTargets.size
            }
        }
    }

    return BouncerBatchExecutionReport(
        action = action,
        attemptedCount = orderedTargets.size,
        succeededIds = succeededIds,
        skippedSelfOrInvalidCount = skippedSelfOrInvalid,
        skippedPermissionActions = skippedPermissions,
        mutedCount = mutedCount,
        derenderedCount = derenderedCount,
        clippedCount = clippedCount,
        watchlistedCount = watchlistedCount,
        frozenCount = frozenCount,
        ejectedCount = ejectedCount,
        parcelBannedCount = parcelBannedCount,
        estateBannedCount = estateBannedCount,
    )
}

private fun mergeParcelBanEntries(
    existing: List<ParcelAccessEntry>,
    targets: List<BouncerBatchTarget>,
    expiryEpochSeconds: Int,
): List<ParcelAccessEntry> {
    val byId = LinkedHashMap<UUID, ParcelAccessEntry>(existing.size + targets.size)
    existing.forEach { entry -> byId[entry.agentId] = entry }
    targets.forEach { target ->
        byId[target.avatarId] = ParcelAccessEntry(
            agentId = target.avatarId,
            time = expiryEpochSeconds,
            flags = 0L,
            name = target.entryName,
        )
    }
    return byId.values.toList()
}
