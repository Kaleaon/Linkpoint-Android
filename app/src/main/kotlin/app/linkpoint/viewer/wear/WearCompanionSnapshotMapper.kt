package app.linkpoint.viewer.wear

import android.content.Context
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineStatus
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.OutfitsInventorySnapshot
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.wear.WearImPreview
import app.linkpoint.core.wear.WearImUnreadSnapshot
import app.linkpoint.core.wear.WearNearbyAvatar
import app.linkpoint.core.wear.WearOfferKind
import app.linkpoint.core.wear.WearOffersSnapshot
import app.linkpoint.core.wear.WearOutfitsSnapshot
import app.linkpoint.core.wear.WearPendingOfferItem
import app.linkpoint.core.wear.WearQuickRoutineItem
import app.linkpoint.core.wear.WearRadarSnapshot
import app.linkpoint.core.wear.WearRoutineRunState
import app.linkpoint.core.wear.WearRoutinesSnapshot
import app.linkpoint.core.wear.WearSavedOutfitItem
import app.linkpoint.viewer.ui.LocalizedQuickRoutines
import java.util.UUID

/**
 * Pure mappers from live phone `ViewerSession` / `QuickRoutineRunner` state into bounded
 * Wear OS companion snapshots.
 */
internal object WearCompanionSnapshotMapper {
    fun mapUnreadIms(
        connectionState: ConnectionState,
        chatEntries: List<ChatEntry>,
        unreadImCounts: Map<UUID, Int>,
        knownNameLookup: (UUID) -> String? = { null },
    ): WearImUnreadSnapshot {
        if (connectionState != ConnectionState.CONNECTED) {
            return WearImUnreadSnapshot.EMPTY
        }
        if (unreadImCounts.isEmpty()) {
            return WearImUnreadSnapshot(connected = true, threads = emptyList())
        }
        val latestBySession = HashMap<UUID, ChatEntry>()
        for (entry in chatEntries) {
            if (entry.kind != ChatKind.IM || entry.outgoing) continue
            val sid = entry.sessionId ?: continue
            if ((unreadImCounts[sid] ?: 0) <= 0) continue
            val prev = latestBySession[sid]
            if (prev == null || entry.timestampMs >= prev.timestampMs) {
                latestBySession[sid] = entry
            }
        }
        val previews = latestBySession.mapNotNull { (sessionId, entry) ->
            val peerUuid = entry.fromId ?: return@mapNotNull null
            val unread = unreadImCounts[sessionId] ?: return@mapNotNull null
            if (unread <= 0) return@mapNotNull null
            val resolvedName = entry.peerName?.trim()?.takeIf { it.isNotEmpty() }
                ?: entry.fromName.trim().takeIf { it.isNotEmpty() }
                ?: knownNameLookup(peerUuid)?.trim()?.takeIf { it.isNotEmpty() }
                ?: return@mapNotNull null
            WearImPreview(
                peerId = peerUuid.toString(),
                peerName = resolvedName,
                lastMessagePreview = entry.text,
                unreadCount = unread,
                timestampMs = entry.timestampMs,
            )
        }
        return WearImUnreadSnapshot(
            connected = true,
            threads = previews,
        ).normalized()
    }

    fun mapNearbyRadar(
        connectionState: ConnectionState,
        nearby: List<NearbyAvatar>,
        knownNameLookup: (UUID) -> String? = { null },
    ): WearRadarSnapshot {
        if (connectionState != ConnectionState.CONNECTED) {
            return WearRadarSnapshot.EMPTY
        }
        val avatars = nearby.mapNotNull { av ->
            val resolvedName = av.name?.trim()?.takeIf { it.isNotEmpty() }
                ?: knownNameLookup(av.id)?.trim()?.takeIf { it.isNotEmpty() }
                ?: av.id.toString().take(8)
            WearNearbyAvatar(
                id = av.id.toString(),
                displayName = resolvedName,
                distanceMeters = av.distance,
            )
        }
        return WearRadarSnapshot(
            connected = true,
            avatars = avatars,
            totalCount = nearby.size,
        ).normalized()
    }

    fun mapRoutines(
        connectionState: ConnectionState,
        routines: List<QuickRoutine>,
        status: QuickRoutineStatus,
        context: Context? = null,
    ): WearRoutinesSnapshot {
        if (connectionState != ConnectionState.CONNECTED) {
            return WearRoutinesSnapshot.EMPTY
        }
        val items = routines.map { routine ->
            WearQuickRoutineItem(
                id = routine.id,
                name = if (context != null) LocalizedQuickRoutines.localizedName(context, routine) else routine.name,
                summary = if (context != null) LocalizedQuickRoutines.localizedSummary(context, routine) else routine.summary,
                iconKey = routine.icon.name,
                stepCount = routine.steps.size,
                isBuiltIn = routine.isBuiltIn,
            )
        }
        fun resolveActiveRoutineName(routineId: String, fallbackName: String): String {
            if (context == null) return fallbackName
            val matched = routines.firstOrNull { it.id == routineId }
            return if (matched != null) {
                LocalizedQuickRoutines.localizedName(context, matched)
            } else {
                LocalizedQuickRoutines.localizedName(context, routineId, fallbackName)
            }
        }
        return when (status) {
            QuickRoutineStatus.Idle -> WearRoutinesSnapshot(
                connected = true,
                routines = items,
                runState = WearRoutineRunState.IDLE,
            ).normalized()

            is QuickRoutineStatus.Running -> {
                val activeRoutineName = resolveActiveRoutineName(status.routineId, status.routineName)
                val localizedStepLabel = if (context != null) {
                    val matched = routines.firstOrNull { it.id == status.routineId }
                    val stepRes = LocalizedQuickRoutines.builtInStepLabelResOrNull(status.stepToolName, status.stepLabel)
                        ?: if (matched?.isBuiltIn == true && status.stepLabel.isBlank()) {
                            LocalizedQuickRoutines.stepLabelResOrNull(status.routineId, status.stepIndex - 1)
                        } else {
                            null
                        }
                    if (stepRes != null) context.getString(stepRes) else status.stepLabel
                } else {
                    status.stepLabel
                }
                WearRoutinesSnapshot(
                    connected = true,
                    routines = items,
                    runState = WearRoutineRunState.RUNNING,
                    activeRoutineId = status.routineId,
                    activeRoutineName = activeRoutineName,
                    stepIndex = status.stepIndex + 1,
                    totalSteps = status.totalSteps,
                    statusMessage = localizedStepLabel,
                ).normalized()
            }

            is QuickRoutineStatus.Completed -> {
                val activeRoutineName = resolveActiveRoutineName(status.routineId, status.routineName)
                val statusMessage = if (context != null) {
                    LocalizedQuickRoutines.localizedCompletedSummary(
                        context = context,
                        status = status,
                        localizedRoutineName = activeRoutineName,
                    )
                } else {
                    status.summary
                }
                WearRoutinesSnapshot(
                    connected = true,
                    routines = items,
                    runState = WearRoutineRunState.COMPLETED,
                    activeRoutineId = status.routineId,
                    activeRoutineName = activeRoutineName,
                    stepIndex = status.stepsExecuted,
                    totalSteps = status.stepsExecuted,
                    statusMessage = statusMessage,
                ).normalized()
            }

            is QuickRoutineStatus.Cancelled -> {
                val activeRoutineName = resolveActiveRoutineName(status.routineId, status.routineName)
                val statusMessage = if (context != null) {
                    LocalizedQuickRoutines.localizedCancelledReason(context, status.reason)
                } else {
                    status.reason
                }
                WearRoutinesSnapshot(
                    connected = true,
                    routines = items,
                    runState = WearRoutineRunState.CANCELLED,
                    activeRoutineId = status.routineId,
                    activeRoutineName = activeRoutineName,
                    stepIndex = status.completedSteps,
                    totalSteps = status.totalSteps,
                    statusMessage = statusMessage,
                ).normalized()
            }

            is QuickRoutineStatus.Failed -> {
                val activeRoutineName = resolveActiveRoutineName(status.routineId, status.routineName)
                val statusMessage = if (context != null) {
                    LocalizedQuickRoutines.localizedFailedErrorMessage(context, status)
                } else {
                    status.errorMessage
                }
                WearRoutinesSnapshot(
                    connected = true,
                    routines = items,
                    runState = WearRoutineRunState.FAILED,
                    activeRoutineId = status.routineId,
                    activeRoutineName = activeRoutineName,
                    stepIndex = status.failedStepIndex + 1,
                    totalSteps = status.totalSteps,
                    statusMessage = statusMessage,
                ).normalized()
            }
        }
    }

    fun mapPendingOffers(
        connectionState: ConnectionState,
        offers: List<PendingOffer>,
    ): WearOffersSnapshot {
        if (connectionState != ConnectionState.CONNECTED) {
            return WearOffersSnapshot.EMPTY
        }
        val items = offers.map { offer ->
            when (offer) {
                is PendingOffer.Lure -> WearPendingOfferItem(
                    id = offer.id.toString(),
                    kind = WearOfferKind.LURE,
                    fromName = offer.fromName,
                    messagePreview = offer.text,
                )

                is PendingOffer.Friend -> WearPendingOfferItem(
                    id = offer.id.toString(),
                    kind = WearOfferKind.FRIEND,
                    fromName = offer.fromName,
                    messagePreview = offer.text,
                )

                is PendingOffer.InventoryOffer -> WearPendingOfferItem(
                    id = offer.id.toString(),
                    kind = WearOfferKind.INVENTORY,
                    fromName = offer.fromName,
                    messagePreview = offer.text,
                    detailLabel = offer.assetTypeLabel,
                )

                is PendingOffer.GroupInvitation -> WearPendingOfferItem(
                    id = offer.id.toString(),
                    kind = WearOfferKind.GROUP_INVITE,
                    fromName = offer.groupName.ifBlank { offer.fromName },
                    messagePreview = offer.text,
                    detailLabel = offer.fromName.takeIf { it.isNotBlank() && it != offer.groupName },
                    membershipFee = offer.membershipFee,
                )

                is PendingOffer.TeleportRequest -> WearPendingOfferItem(
                    id = offer.id.toString(),
                    kind = WearOfferKind.TELEPORT_REQUEST,
                    fromName = offer.fromName,
                    messagePreview = offer.text,
                )

                is PendingOffer.ConferenceInvitation -> WearPendingOfferItem(
                    id = offer.id.toString(),
                    kind = WearOfferKind.CONFERENCE_INVITE,
                    fromName = offer.sessionName.ifBlank { offer.fromName },
                    messagePreview = offer.text,
                    detailLabel = offer.fromName.takeIf { it.isNotBlank() && it != offer.sessionName },
                )
            }
        }
        return WearOffersSnapshot(
            connected = true,
            offers = items,
            totalCount = offers.size,
        ).normalized()
    }

    fun mapSavedOutfits(
        connectionState: ConnectionState,
        snapshot: OutfitsInventorySnapshot,
    ): WearOutfitsSnapshot {
        if (connectionState != ConnectionState.CONNECTED) {
            return WearOutfitsSnapshot.EMPTY
        }
        val outfits = snapshot.savedOutfitFolders.map { folder ->
            WearSavedOutfitItem(
                folderId = folder.id.toString(),
                name = folder.name,
            )
        }
        return WearOutfitsSnapshot(
            connected = true,
            activeOutfitId = snapshot.activeBaseOutfitId?.toString(),
            activeOutfitTitle = snapshot.activeOutfitTitle,
            outfits = outfits,
        ).normalized()
    }
}
