package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.FT_LANDMARK
import app.linkpoint.core.login.LoginEventNotification
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.put
import java.util.UUID

private fun ViewerSession.currentGlobalPosition(): Triple<Double, Double, Double> {
    val reg = _region.value
    val handle = reg?.handle ?: 0L
    val regOriginX = ((handle ushr 32) and 0xFFFFFFFFL).toDouble()
    val regOriginY = (handle and 0xFFFFFFFFL).toDouble()
    val pos = _agentPosition.value
    val lx = (pos?.x ?: 128f).toDouble()
    val ly = (pos?.y ?: 128f).toDouble()
    val lz = (pos?.z ?: 25f).toDouble()
    return Triple(regOriginX + lx, regOriginY + ly, lz)
}

internal fun ViewerSession.updateOwnProfileImpl(
    about: String,
    profileUrl: String,
    imageId: UUID?,
    flAbout: String = "",
    flImageId: UUID? = null,
    allowPublish: Boolean = true,
    maturePublish: Boolean = false,
) {
    requireConnected()
    circuit!!.send(
        Messages.avatarPropertiesUpdate(
            agentId = agentId,
            sessionId = sessionId,
            imageId = imageId ?: Messages.NULL_UUID,
            flImageId = flImageId ?: Messages.NULL_UUID,
            aboutText = about,
            flAboutText = flAbout,
            allowPublish = allowPublish,
            maturePublish = maturePublish,
            profileUrl = profileUrl,
        ),
    )
    system(SystemChatReason.UpdatedResidentProfile)
}

internal suspend fun ViewerSession.requestAvatarPicksImpl(avatarId: UUID): List<AvatarPickSummary> {
    requireConnected()
    val wait = CompletableDeferred<List<AvatarPickSummary>>()
    picksWaits.put(avatarId, wait)?.cancel()
    circuit!!.send(Messages.genericMessage(agentId, sessionId, "avatarpicksrequest", listOf(avatarId.toString())))
    return try {
        withTimeoutOrNull(8_000) { wait.await() } ?: emptyList()
    } finally {
        picksWaits.remove(avatarId, wait)
    }
}

internal suspend fun ViewerSession.requestPickDetailImpl(avatarId: UUID, pickId: UUID): AvatarPickDetail? {
    requireConnected()
    val wait = CompletableDeferred<AvatarPickDetail>()
    pickDetailWaits.put(pickId, wait)?.cancel()
    circuit!!.send(Messages.genericMessage(agentId, sessionId, "pickinforequest", listOf(avatarId.toString(), pickId.toString())))
    return try {
        withTimeoutOrNull(8_000) { wait.await() }
    } finally {
        pickDetailWaits.remove(pickId, wait)
    }
}

internal fun ViewerSession.savePickImpl(
    name: String,
    description: String,
    pickId: UUID = UUID.randomUUID(),
    posGlobal: Triple<Double, Double, Double>? = null,
    parcelId: UUID? = null,
    snapshotId: UUID? = null,
): UUID {
    requireConnected()
    if (posGlobal == null) {
        RlvaLocationGate.requireShowLocationOrNotice(this)
    }
    val (gx, gy, gz) = posGlobal ?: currentGlobalPosition()
    val effectiveParcelId = parcelId ?: Messages.NULL_UUID
    circuit!!.send(
        Messages.pickInfoUpdate(
            agentId = agentId,
            sessionId = sessionId,
            pickId = pickId,
            creatorId = agentId,
            parcelId = effectiveParcelId,
            name = name.trim().ifBlank { "My Pick" },
            desc = description.trim(),
            snapshotId = snapshotId ?: Messages.NULL_UUID,
            posGlobalX = gx,
            posGlobalY = gy,
            posGlobalZ = gz,
        ),
    )
    system(SystemChatReason.SavedPick(name.trim().takeIf { it.isNotEmpty() }))
    return pickId
}

internal fun ViewerSession.deletePickImpl(pickId: UUID) {
    requireConnected()
    circuit!!.send(Messages.pickDelete(agentId, sessionId, pickId))
    system(SystemChatReason.DeletedPick)
}

internal suspend fun ViewerSession.requestAvatarClassifiedsImpl(avatarId: UUID): List<AvatarClassifiedSummary> {
    requireConnected()
    val wait = CompletableDeferred<List<AvatarClassifiedSummary>>()
    classifiedsWaits.put(avatarId, wait)?.cancel()
    circuit!!.send(Messages.genericMessage(agentId, sessionId, "avatarclassifiedsrequest", listOf(avatarId.toString())))
    return try {
        withTimeoutOrNull(8_000) { wait.await() } ?: emptyList()
    } finally {
        classifiedsWaits.remove(avatarId, wait)
    }
}

internal suspend fun ViewerSession.requestClassifiedDetailImpl(classifiedId: UUID): AvatarClassifiedDetail? {
    requireConnected()
    val wait = CompletableDeferred<AvatarClassifiedDetail>()
    classifiedDetailWaits.put(classifiedId, wait)?.cancel()
    circuit!!.send(Messages.classifiedInfoRequest(agentId, sessionId, classifiedId))
    return try {
        withTimeoutOrNull(8_000) { wait.await() }
    } finally {
        classifiedDetailWaits.remove(classifiedId, wait)
    }
}

/** Resolve a directory parcel UUID to its simulator name and global coordinates (`ParcelInfoRequest` -> `ParcelInfoReply`). */
internal suspend fun ViewerSession.requestParcelInfoImpl(parcelId: UUID): ParcelDirectoryInfo? {
    requireConnected()
    val wait = CompletableDeferred<ParcelDirectoryInfo>()
    parcelInfoWaits.put(parcelId, wait)?.cancel()
    circuit!!.send(Messages.parcelInfoRequest(agentId, sessionId, parcelId))
    return try {
        withTimeoutOrNull(8_000) { wait.await() }
    } finally {
        parcelInfoWaits.remove(parcelId, wait)
    }
}

/**
 * Resolve a directory parcel UUID via `ParcelInfoRequest` and teleport to its global
 * coordinates (or simulator name fallback). Respects RLVa location teleport restrictions.
 */
internal suspend fun ViewerSession.teleportToParcelImpl(parcelId: UUID): Boolean {
    requireConnected()
    if (!checkManualTeleportAllowedWhileSeated()) return false
    if (!rlva.canTeleportLocation()) {
        _notices.tryEmit(ViewerNotice.Error("Teleporting by location is restricted by RLVa", typedReason = SessionNoticeReason.RlvaTeleportLocationRestricted))
        return false
    }
    val info = requestParcelInfo(parcelId) ?: run {
        _notices.tryEmit(ViewerNotice.Error("Parcel details unavailable for teleport", typedReason = SessionNoticeReason.ParcelDetailsUnavailableForTeleport))
        return false
    }
    val label = "${info.name.ifBlank { info.simName }} (${info.localX.toInt()}, ${info.localY.toInt()}, ${info.localZ.toInt()})"
    return when {
        info.regionHandle != 0L -> teleportByRegionHandle(
            regionHandle = info.regionHandle,
            x = info.localX,
            y = info.localY,
            z = info.localZ,
            destinationLabel = label,
        )

        info.simName.isNotBlank() -> {
            teleport(info.simName, info.localX, info.localY, info.localZ)
            true
        }

        else -> {
            _notices.tryEmit(ViewerNotice.Error("Destination coordinates unavailable for ${info.name}", typedReason = SessionNoticeReason.DestinationCoordinatesUnavailable(info.name)))
            false
        }
    }
}

/**
 * Teleport directly to a group-owned parcel returned by `PlacesReply` (Low 30).
 * Uses [parcel.parcelId] when populated, otherwise teleports via the parcel's global
 * coordinates (`regionHandle` + local offset) or simulator name fallback.
 * Respects RLVa location teleport restrictions.
 */
internal suspend fun ViewerSession.teleportToParcelImpl(parcel: GroupParcelInfo): Boolean {
    if (parcel.parcelId != Messages.NULL_UUID) {
        return teleportToParcel(parcel.parcelId)
    }
    requireConnected()
    if (!checkManualTeleportAllowedWhileSeated()) return false
    if (!rlva.canTeleportLocation()) {
        _notices.tryEmit(ViewerNotice.Error("Teleporting by location is restricted by RLVa", typedReason = SessionNoticeReason.RlvaTeleportLocationRestricted))
        return false
    }
    val label = "${parcel.name.ifBlank { parcel.simName }} (${parcel.localX.toInt()}, ${parcel.localY.toInt()}, ${parcel.localZ.toInt()})"
    return when {
        parcel.regionHandle != 0L -> teleportByRegionHandle(
            regionHandle = parcel.regionHandle,
            x = parcel.localX,
            y = parcel.localY,
            z = parcel.localZ,
            destinationLabel = label,
        )

        parcel.simName.isNotBlank() -> {
            teleport(parcel.simName, parcel.localX, parcel.localY, parcel.localZ)
            true
        }

        else -> {
            _notices.tryEmit(ViewerNotice.Error("Destination coordinates unavailable for ${parcel.name}", typedReason = SessionNoticeReason.DestinationCoordinatesUnavailable(parcel.name)))
            false
        }
    }
}

/** Resolve a directory event ID to its simulator name, description, and global coordinates (`EventInfoRequest` -> `EventInfoReply`). */
internal suspend fun ViewerSession.requestEventInfoImpl(eventId: Long): EventDirectoryInfo? {
    requireConnected()
    val wait = CompletableDeferred<EventDirectoryInfo>()
    eventInfoWaits.put(eventId, wait)?.cancel()
    circuit!!.send(Messages.eventInfoRequest(agentId, sessionId, eventId))
    return try {
        withTimeoutOrNull(8_000) { wait.await() }
    } finally {
        eventInfoWaits.remove(eventId, wait)
    }
}

/** Subscribe to grid-synced notifications for a directory event (`EventNotificationAddRequest`, Low 181). */
internal fun ViewerSession.subscribeEventNotificationImpl(
    eventId: Long,
    eventName: String = "",
    eventDateUtc: Long = 0L,
    eventDate: String = "",
): Boolean {
    if (eventId <= 0L) return false
    val activeCircuit = circuit ?: return false
    if (_state.value != ConnectionState.CONNECTED) return false
    val aid = agentIdBacking ?: return false
    val sid = sessionIdBacking ?: return false
    activeCircuit.send(Messages.eventNotificationAddRequest(aid, sid, eventId))
    _subscribedEventNotifications.update { current ->
        val existing = current.firstOrNull { it.eventId == eventId }
        val updated = LoginEventNotification(
            eventId = eventId,
            eventDateUtc = eventDateUtc.takeIf { it > 0L } ?: existing?.eventDateUtc ?: 0L,
            eventDate = eventDate.trim().ifBlank { existing?.eventDate.orEmpty() },
            eventName = eventName.trim().ifBlank { existing?.eventName.orEmpty() },
        )
        current.filterNot { it.eventId == eventId } + updated
    }
    return true
}

/** Unsubscribe from grid-synced notifications for a directory event (`EventNotificationRemoveRequest`, Low 182). */
internal fun ViewerSession.unsubscribeEventNotificationImpl(eventId: Long): Boolean {
    if (eventId <= 0L) return false
    val activeCircuit = circuit ?: return false
    if (_state.value != ConnectionState.CONNECTED) return false
    val aid = agentIdBacking ?: return false
    val sid = sessionIdBacking ?: return false
    activeCircuit.send(Messages.eventNotificationRemoveRequest(aid, sid, eventId))
    _subscribedEventNotifications.update { current -> current.filterNot { it.eventId == eventId } }
    return true
}

/** Create a landmark inventory item for a directory event (`CreateLandmarkForEvent`, Low 306) in the Landmarks folder. */
internal fun ViewerSession.createLandmarkForEventImpl(
    eventId: Long,
    name: String,
    targetFolderId: UUID? = null,
): Boolean {
    if (eventId <= 0L) return false
    val activeCircuit = circuit ?: return false
    if (_state.value != ConnectionState.CONNECTED) return false
    val aid = agentIdBacking ?: return false
    val sid = sessionIdBacking ?: return false
    val folderId = targetFolderId ?: landmarksFolderId() ?: defaultFolderForAssetType(FT_LANDMARK)
    requireCreationDestinationAllowed(
        folderId = folderId,
        kind = InventoryCreationKind.LANDMARK,
        libraryMessage = "Cannot save landmarks inside the Library.",
        trashMessage = "Cannot save landmarks inside Trash.",
        currentOutfitMessage = "Cannot save landmarks inside Current Outfit.",
    )
    val safeName = name.trim().ifBlank { "Event #$eventId" }
    activeCircuit.send(
        Messages.createLandmarkForEvent(
            agentId = aid,
            sessionId = sid,
            eventId = eventId,
            folderId = folderId,
            name = safeName,
        ),
    )
    return true
}

internal fun ViewerSession.saveClassifiedImpl(
    name: String,
    description: String,
    classifiedId: UUID = UUID.randomUUID(),
    priceForListing: Int = 50,
    category: Long = 1L,
    classifiedFlags: Int = 0,
    posGlobal: Triple<Double, Double, Double>? = null,
    parcelId: UUID? = null,
    snapshotId: UUID? = null,
): UUID {
    requireConnected()
    if (posGlobal == null) {
        RlvaLocationGate.requireShowLocationOrNotice(this)
    }
    val (gx, gy, gz) = posGlobal ?: currentGlobalPosition()
    val effectiveParcelId = parcelId ?: Messages.NULL_UUID
    val safePrice = priceForListing.coerceAtLeast(0)
    circuit!!.send(
        Messages.classifiedInfoUpdate(
            agentId = agentId,
            sessionId = sessionId,
            classifiedId = classifiedId,
            category = category.coerceAtLeast(0L),
            name = name.trim().ifBlank { "Classified Ad" },
            desc = description.trim(),
            parcelId = effectiveParcelId,
            snapshotId = snapshotId ?: Messages.NULL_UUID,
            posGlobalX = gx,
            posGlobalY = gy,
            posGlobalZ = gz,
            classifiedFlags = classifiedFlags,
            priceForListing = safePrice,
        ),
    )
    system(SystemChatReason.PublishedClassified(name.trim().takeIf { it.isNotEmpty() }))
    return classifiedId
}

internal fun ViewerSession.deleteClassifiedImpl(classifiedId: UUID) {
    requireConnected()
    circuit!!.send(Messages.classifiedDelete(agentId, sessionId, classifiedId))
    system(SystemChatReason.DeletedClassified)
}

internal suspend fun ViewerSession.requestAvatarNotesImpl(avatarId: UUID): String? {
    requireConnected()
    val wait = CompletableDeferred<String>()
    notesWaits.put(avatarId, wait)?.cancel()
    circuit!!.send(Messages.genericMessage(agentId, sessionId, "avatarnotesrequest", listOf(avatarId.toString())))
    return try {
        withTimeoutOrNull(8_000) { wait.await() }
    } finally {
        notesWaits.remove(avatarId, wait)
    }
}

internal fun ViewerSession.updateAvatarNotesImpl(avatarId: UUID, notes: String) {
    requireConnected()
    circuit!!.send(Messages.avatarNotesUpdate(agentId, sessionId, avatarId, notes))
    system(SystemChatReason.SavedPrivateResidentNotes)
}
