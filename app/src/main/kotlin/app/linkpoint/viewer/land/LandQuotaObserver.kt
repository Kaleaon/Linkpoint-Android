package app.linkpoint.viewer.land

import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupMembersState
import app.linkpoint.core.model.GroupParcelsState
import app.linkpoint.core.model.ParcelInfo
import java.util.UUID
import kotlin.math.roundToInt

/** Live in-session land quota warning surfaced as a dismissible HUD chip. */
sealed interface LandQuotaAlert {
    /** Stable throttle/dismissal key identifying the parcel or group that triggered the alert. */
    val throttleKey: String

    data class ParcelPrimQuota(
        override val throttleKey: String,
        val parcelName: String,
        val totalPrims: Int,
        val maxPrims: Int,
        val usagePercent: Int,
        val otherCleanTimeMinutes: Int,
    ) : LandQuotaAlert

    data class GroupTierDeficit(
        override val throttleKey: String,
        val groupId: UUID,
        val groupName: String,
        val availableLandSqm: Int,
        val totalContributedSqm: Int,
        val totalLandInUseSqm: Int,
    ) : LandQuotaAlert
}

/**
 * Pure-Kotlin session quota evaluator with per-parcel and per-group dismissal throttling.
 *
 * Monitors:
 * - Parcel prim capacity (`totalPrims / maxPrims >= 0.90f`) and `otherCleanTime`.
 * - Group land tier availability (`availableLand = totalContributed - totalLandInUse < 0`).
 *
 * Once dismissed for a parcel or group, suppresses repeat alerts on incremental prim changes
 * until the parcel drops below [PRIM_RESET_THRESHOLD] (85%) or the user moves to another parcel,
 * and for groups until `availableLand` recovers to `>= 0`.
 */
class LandQuotaObserver {
    private val lock = Any()
    private val dismissedParcelKeys = HashSet<String>()
    private val dismissedGroupIds = HashSet<UUID>()
    private var lastParcelKey: String? = null

    fun evaluate(
        parcel: ParcelInfo?,
        regionName: String,
        groups: List<GroupInfo>,
        groupParcels: Map<UUID, GroupParcelsState>,
        groupMembers: Map<UUID, GroupMembersState>,
    ): LandQuotaAlert? = synchronized(lock) {
        val parcelAlert = evaluateParcelLocked(parcel, regionName)
        val groupAlert = evaluateGroupTierLocked(groups, groupParcels, groupMembers)
        // Prioritize negative group tier deficit if present, or active parcel prim warning.
        parcelAlert ?: groupAlert
    }

    fun dismiss(alert: LandQuotaAlert) {
        synchronized(lock) {
            when (alert) {
                is LandQuotaAlert.ParcelPrimQuota -> {
                    val _ = dismissedParcelKeys.add(alert.throttleKey)
                }

                is LandQuotaAlert.GroupTierDeficit -> {
                    val _ = dismissedGroupIds.add(alert.groupId)
                }
            }
        }
    }

    fun reset() {
        synchronized(lock) {
            dismissedParcelKeys.clear()
            dismissedGroupIds.clear()
            lastParcelKey = null
        }
    }

    private fun evaluateParcelLocked(
        parcel: ParcelInfo?,
        regionName: String,
    ): LandQuotaAlert.ParcelPrimQuota? {
        if (parcel == null) {
            lastParcelKey = null
            return null
        }
        val parcelKey = parcelKeyFor(parcel, regionName)
        if (lastParcelKey != null && lastParcelKey != parcelKey) {
            // Entering a different parcel clears the previous parcel's dismissal so returning later re-checks cleanly.
            val _ = dismissedParcelKeys.remove(lastParcelKey)
        }
        lastParcelKey = parcelKey

        val total = parcel.totalPrims ?: return null
        val max = parcel.maxPrims ?: return null
        if (max <= 0) return null

        val fraction = total.toFloat() / max.toFloat()
        if (fraction < PRIM_RESET_THRESHOLD) {
            val _ = dismissedParcelKeys.remove(parcelKey)
            return null
        }
        if (fraction < PRIM_WARNING_THRESHOLD) {
            return null
        }
        if (parcelKey in dismissedParcelKeys) {
            return null
        }

        val percent = (fraction * 100f).roundToInt().coerceAtLeast(90)
        return LandQuotaAlert.ParcelPrimQuota(
            throttleKey = parcelKey,
            parcelName = parcel.name.trim(),
            totalPrims = total,
            maxPrims = max,
            usagePercent = percent,
            otherCleanTimeMinutes = parcel.otherCleanTime.coerceAtLeast(0),
        )
    }

    private fun evaluateGroupTierLocked(
        groups: List<GroupInfo>,
        groupParcels: Map<UUID, GroupParcelsState>,
        groupMembers: Map<UUID, GroupMembersState>,
    ): LandQuotaAlert.GroupTierDeficit? {
        val groupNameById = groups.associate { it.id to it.name }
        var worstDeficit: LandQuotaAlert.GroupTierDeficit? = null

        for ((groupId, parcelsState) in groupParcels) {
            if (!parcelsState.hasReceivedReply) continue
            val membersState = groupMembers[groupId] ?: continue
            if (!membersState.complete) continue
            val totalContributed = membersState.totalContribution
                ?: membersState.members.sumOf { it.contribution }
            val totalInUse = parcelsState.totalLandInUse
            val availableLand = totalContributed - totalInUse
            if (availableLand >= 0) {
                val _ = dismissedGroupIds.remove(groupId)
                continue
            }
            if (groupId in dismissedGroupIds) continue

            val candidate = LandQuotaAlert.GroupTierDeficit(
                throttleKey = "group:$groupId",
                groupId = groupId,
                groupName = groupNameById[groupId].orEmpty().trim(),
                availableLandSqm = availableLand,
                totalContributedSqm = totalContributed,
                totalLandInUseSqm = totalInUse,
            )
            if (worstDeficit == null || candidate.availableLandSqm < worstDeficit.availableLandSqm) {
                worstDeficit = candidate
            }
        }
        return worstDeficit
    }

    companion object {
        const val PRIM_WARNING_THRESHOLD = 0.90f
        const val PRIM_RESET_THRESHOLD = 0.85f

        internal fun parcelKeyFor(parcel: ParcelInfo, regionName: String): String {
            val globalId = parcel.parcelId
            if (globalId != null && globalId != UUID(0L, 0L)) {
                return "parcel:$globalId"
            }
            val cleanRegion = regionName.trim().lowercase()
            return "parcel:$cleanRegion:${parcel.localId}"
        }
    }
}
