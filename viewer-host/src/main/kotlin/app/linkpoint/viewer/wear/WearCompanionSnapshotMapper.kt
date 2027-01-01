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
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.wear.WearGestureItem
import app.linkpoint.core.wear.WearGesturesSnapshot
import app.linkpoint.core.wear.WearImPreview
import app.linkpoint.core.wear.WearImUnreadSnapshot
import app.linkpoint.core.wear.WearLocalChatMessage
import app.linkpoint.core.wear.WearLocalChatSnapshot
import app.linkpoint.core.wear.WearLocalChatType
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
import app.linkpoint.viewer.PrivacyShieldPolicy
import app.linkpoint.viewer.ui.LocalizedQuickRoutines
import java.util.UUID

/**
 * Effective privacy redaction policy for phone-to-watch Wear OS companion snapshots.
 *
 * - [privacyShieldActive] suppresses unread IM threads, nearby avatars, Quick Routines, pending
 *   offers, and saved outfits while keeping the watch connected so stale watch caches are cleared
 *   immediately.
 * - [hideNames] redacts resident names via [PrivacyShieldPolicy.redactName] when RLVa `@shownames`
 *   (or Privacy Shield) forbids names.
 * - [hideLocation] redacts location details in teleport lure and teleport request previews via
 *   [PrivacyShieldPolicy.redactLocation] when RLVa `@showloc` (or Privacy Shield) forbids location.
 * - [hideNearby] suppresses nearby avatar entries and counts in radar snapshots when RLVa
 *   `@shownearby=n` (or Privacy Shield) forbids showing nearby avatars.
 * - [hideInventory] suppresses saved outfits, active outfit metadata, and active gestures in Wear
 *   OS companion snapshots (and blocks remote watch outfit, gesture, or inventory-touching routine
 *   triggers) when RLVa `@showinv=n` (or Privacy Shield) forbids inventory access.
 * - [hideLocalChat] suppresses nearby local chat entries when RLVa `@recvchat=n` (or Privacy
 *   Shield) forbids reading incoming local chat.
 */
data class WearCompanionPrivacyPolicy(
    val privacyShieldActive: Boolean = false,
    val hideNames: Boolean = false,
    val hideLocation: Boolean = false,
    val hideNearby: Boolean = false,
    val hideInventory: Boolean = false,
    val hideLocalChat: Boolean = false,
) {
    companion object {
        val UNRESTRICTED = WearCompanionPrivacyPolicy()

        fun resolve(
            privacyShieldActive: Boolean,
            canShowNames: Boolean = true,
            canShowLocation: Boolean = true,
            canShowNearby: Boolean = true,
            canOpenInventory: Boolean = true,
            canReceiveChat: Boolean = true,
        ): WearCompanionPrivacyPolicy {
            val notificationPolicy = PrivacyShieldPolicy.resolveNotificationPrivacy(
                privacyShieldActive = privacyShieldActive,
                canShowNames = canShowNames,
                canShowLocation = canShowLocation,
            )
            return WearCompanionPrivacyPolicy(
                privacyShieldActive = privacyShieldActive,
                hideNames = notificationPolicy.hideNames,
                hideLocation = notificationPolicy.hideLocation,
                hideNearby = privacyShieldActive || !canShowNearby,
                hideInventory = privacyShieldActive || !canOpenInventory,
                hideLocalChat = privacyShieldActive || !canReceiveChat,
            )
        }
    }
}

/**
 * Pure mappers from live phone `ViewerSession` / `QuickRoutineRunner` state into bounded
 * Wear OS companion snapshots.
 */
object WearCompanionSnapshotMapper {
    const val DEFAULT_REDACTED_RESIDENT_LABEL = "Resident"
    const val DEFAULT_REDACTED_CONFERENCE_LABEL = PrivacyShieldPolicy.DEFAULT_REDACTED_CONFERENCE_TITLE

    fun mapUnreadIms(
        connectionState: ConnectionState,
        chatEntries: List<ChatEntry>,
        unreadImCounts: Map<UUID, Int>,
        knownNameLookup: (UUID) -> String? = { null },
        privacyPolicy: WearCompanionPrivacyPolicy = WearCompanionPrivacyPolicy.UNRESTRICTED,
        redactedResidentLabel: String = DEFAULT_REDACTED_RESIDENT_LABEL,
    ): WearImUnreadSnapshot {
        if (connectionState != ConnectionState.CONNECTED) {
            return WearImUnreadSnapshot.EMPTY
        }
        if (privacyPolicy.privacyShieldActive || unreadImCounts.isEmpty()) {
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
            val rawName = entry.peerName?.trim()?.takeIf { it.isNotEmpty() }
                ?: entry.fromName.trim().takeIf { it.isNotEmpty() }
                ?: knownNameLookup(peerUuid)?.trim()?.takeIf { it.isNotEmpty() }
            val resolvedName = PrivacyShieldPolicy.redactName(
                rawName = rawName,
                hideNames = privacyPolicy.hideNames,
                fallback = if (privacyPolicy.hideNames) redactedResidentLabel else null,
            ) ?: return@mapNotNull null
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
        privacyPolicy: WearCompanionPrivacyPolicy = WearCompanionPrivacyPolicy.UNRESTRICTED,
        redactedResidentLabel: String = DEFAULT_REDACTED_RESIDENT_LABEL,
    ): WearRadarSnapshot {
        if (connectionState != ConnectionState.CONNECTED) {
            return WearRadarSnapshot.EMPTY
        }
        if (privacyPolicy.privacyShieldActive || privacyPolicy.hideNearby) {
            return WearRadarSnapshot(
                connected = true,
                avatars = emptyList(),
                totalCount = 0,
            )
        }
        val avatars = nearby.mapNotNull { av ->
            val rawName = av.name?.trim()?.takeIf { it.isNotEmpty() }
                ?: knownNameLookup(av.id)?.trim()?.takeIf { it.isNotEmpty() }
                ?: av.id.toString().take(8)
            val resolvedName = PrivacyShieldPolicy.redactName(
                rawName = rawName,
                hideNames = privacyPolicy.hideNames,
                fallback = redactedResidentLabel,
            ) ?: redactedResidentLabel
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
        privacyPolicy: WearCompanionPrivacyPolicy = WearCompanionPrivacyPolicy.UNRESTRICTED,
    ): WearRoutinesSnapshot {
        if (connectionState != ConnectionState.CONNECTED) {
            return WearRoutinesSnapshot.EMPTY
        }
        if (privacyPolicy.privacyShieldActive) {
            return WearRoutinesSnapshot(
                connected = true,
                routines = emptyList(),
                runState = WearRoutineRunState.IDLE,
            )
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
        privacyPolicy: WearCompanionPrivacyPolicy = WearCompanionPrivacyPolicy.UNRESTRICTED,
        redactedResidentLabel: String = DEFAULT_REDACTED_RESIDENT_LABEL,
        redactedConferenceLabel: String = DEFAULT_REDACTED_CONFERENCE_LABEL,
    ): WearOffersSnapshot {
        if (connectionState != ConnectionState.CONNECTED) {
            return WearOffersSnapshot.EMPTY
        }
        if (privacyPolicy.privacyShieldActive) {
            return WearOffersSnapshot(
                connected = true,
                offers = emptyList(),
                totalCount = 0,
            )
        }
        fun redactSenderName(rawName: String): String = PrivacyShieldPolicy.redactName(
            rawName = rawName,
            hideNames = privacyPolicy.hideNames,
            fallback = if (privacyPolicy.hideNames) redactedResidentLabel else null,
        ).orEmpty()

        val items = offers.map { offer ->
            when (offer) {
                is PendingOffer.Lure -> WearPendingOfferItem(
                    id = offer.id.toString(),
                    kind = WearOfferKind.LURE,
                    fromName = redactSenderName(offer.fromName),
                    messagePreview = PrivacyShieldPolicy.redactLocation(
                        rawLocation = offer.text,
                        hideLocation = privacyPolicy.hideLocation,
                    ).orEmpty(),
                )

                is PendingOffer.Friend -> WearPendingOfferItem(
                    id = offer.id.toString(),
                    kind = WearOfferKind.FRIEND,
                    fromName = redactSenderName(offer.fromName),
                    messagePreview = offer.text,
                )

                is PendingOffer.CallingCard -> WearPendingOfferItem(
                    id = offer.id.toString(),
                    kind = WearOfferKind.INVENTORY,
                    fromName = redactSenderName(offer.fromName),
                    messagePreview = offer.text,
                )

                is PendingOffer.InventoryOffer -> WearPendingOfferItem(
                    id = offer.id.toString(),
                    kind = WearOfferKind.INVENTORY,
                    fromName = redactSenderName(offer.fromName),
                    messagePreview = offer.text,
                    detailLabel = offer.assetTypeLabel,
                )

                is PendingOffer.GroupInvitation -> {
                    val resolvedGroupTitle = offer.groupName.trim()
                    val redactedSender = redactSenderName(offer.fromName)
                    val detail = when {
                        resolvedGroupTitle.isEmpty() -> null
                        privacyPolicy.hideNames -> redactedSender.takeIf { offer.fromName.isNotBlank() }
                        else -> offer.fromName.trim().takeIf { it.isNotEmpty() && it != resolvedGroupTitle }
                    }
                    WearPendingOfferItem(
                        id = offer.id.toString(),
                        kind = WearOfferKind.GROUP_INVITE,
                        fromName = resolvedGroupTitle.ifEmpty { redactedSender },
                        messagePreview = offer.text,
                        detailLabel = detail,
                        membershipFee = offer.membershipFee,
                    )
                }

                is PendingOffer.TeleportRequest -> WearPendingOfferItem(
                    id = offer.id.toString(),
                    kind = WearOfferKind.TELEPORT_REQUEST,
                    fromName = redactSenderName(offer.fromName),
                    messagePreview = PrivacyShieldPolicy.redactLocation(
                        rawLocation = offer.text,
                        hideLocation = privacyPolicy.hideLocation,
                    ).orEmpty(),
                )

                is PendingOffer.ConferenceInvitation -> {
                    val resolvedSessionTitle = PrivacyShieldPolicy.redactConferenceTitle(
                        rawTitle = offer.sessionName,
                        hideNames = privacyPolicy.hideNames,
                        fallback = redactedConferenceLabel,
                    )
                    val redactedSender = redactSenderName(offer.fromName)
                    val detail = when {
                        privacyPolicy.hideNames -> redactedSender.takeIf { offer.fromName.isNotBlank() }
                        offer.sessionName.isBlank() -> null
                        else -> offer.fromName.trim().takeIf { it.isNotEmpty() && it != resolvedSessionTitle }
                    }
                    WearPendingOfferItem(
                        id = offer.id.toString(),
                        kind = WearOfferKind.CONFERENCE_INVITE,
                        fromName = if (offer.sessionName.isBlank() && !privacyPolicy.hideNames) {
                            redactedSender.ifEmpty { resolvedSessionTitle }
                        } else {
                            resolvedSessionTitle
                        },
                        messagePreview = offer.text,
                        detailLabel = detail,
                    )
                }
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
        privacyPolicy: WearCompanionPrivacyPolicy = WearCompanionPrivacyPolicy.UNRESTRICTED,
    ): WearOutfitsSnapshot {
        if (connectionState != ConnectionState.CONNECTED) {
            return WearOutfitsSnapshot.EMPTY
        }
        if (privacyPolicy.privacyShieldActive || privacyPolicy.hideInventory) {
            return WearOutfitsSnapshot(
                connected = true,
                activeOutfitId = null,
                activeOutfitTitle = null,
                outfits = emptyList(),
            )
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

    fun mapLocalChat(
        connectionState: ConnectionState,
        chatEntries: List<ChatEntry>,
        knownNameLookup: (UUID) -> String? = { null },
        privacyPolicy: WearCompanionPrivacyPolicy = WearCompanionPrivacyPolicy.UNRESTRICTED,
        redactedResidentLabel: String = DEFAULT_REDACTED_RESIDENT_LABEL,
    ): WearLocalChatSnapshot {
        if (connectionState != ConnectionState.CONNECTED) {
            return WearLocalChatSnapshot.EMPTY
        }
        if (privacyPolicy.privacyShieldActive || privacyPolicy.hideLocalChat) {
            return WearLocalChatSnapshot(
                connected = true,
                messages = emptyList(),
            )
        }
        val mapped = chatEntries.mapNotNull { entry ->
            if (entry.kind != ChatKind.LOCAL) return@mapNotNull null
            val trimmedText = entry.text.trim()
            if (trimmedText.isEmpty()) return@mapNotNull null
            val rawName = entry.fromName.trim().takeIf { it.isNotEmpty() }
                ?: entry.fromId?.let(knownNameLookup)?.trim()?.takeIf { it.isNotEmpty() }
            val resolvedName = PrivacyShieldPolicy.redactName(
                rawName = rawName,
                hideNames = privacyPolicy.hideNames,
                fallback = redactedResidentLabel,
            ) ?: redactedResidentLabel
            WearLocalChatMessage(
                id = entry.id,
                senderName = resolvedName,
                text = trimmedText,
                timestampMs = entry.timestampMs,
                outgoing = entry.outgoing,
                chatType = WearLocalChatType.fromWireChatType(entry.chatType),
            )
        }
        return WearLocalChatSnapshot(
            connected = true,
            messages = mapped,
        ).normalized()
    }

    fun mapActiveGestures(
        connectionState: ConnectionState,
        activeGestures: List<ActiveGesture>,
        privacyPolicy: WearCompanionPrivacyPolicy = WearCompanionPrivacyPolicy.UNRESTRICTED,
    ): WearGesturesSnapshot {
        if (connectionState != ConnectionState.CONNECTED) {
            return WearGesturesSnapshot.EMPTY
        }
        if (privacyPolicy.privacyShieldActive || privacyPolicy.hideInventory) {
            return WearGesturesSnapshot(
                connected = true,
                gestures = emptyList(),
            )
        }
        val items = activeGestures.mapNotNull { gesture ->
            if (!gesture.loaded) return@mapNotNull null
            val resolvedName = gesture.name.trim().ifEmpty { gesture.trigger.trim() }
            if (resolvedName.isEmpty()) return@mapNotNull null
            WearGestureItem(
                itemId = gesture.itemId.toString(),
                name = resolvedName,
                trigger = gesture.trigger.trim(),
            )
        }
        return WearGesturesSnapshot(
            connected = true,
            gestures = items,
        ).normalized()
    }
}
