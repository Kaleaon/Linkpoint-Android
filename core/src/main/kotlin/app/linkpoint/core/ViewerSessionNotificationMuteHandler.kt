package app.linkpoint.core

import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.tools.PresenceStatus
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

internal fun ViewerSession.setDoNotDisturbImpl(enabled: Boolean) {
    manualDoNotDisturb = enabled
    if (!enabled && _presenceConfig.value.status == PresenceStatus.BUSY) {
        setPresence(PresenceStatus.ONLINE)
    } else {
        syncEffectiveDoNotDisturb()
    }
    persistNotifications()
}

internal fun ViewerSession.markNotificationReadImpl(id: String) {
    mutateNotifications { list ->
        list.map { item ->
            if (item.id == id && item.status == NotificationStatus.UNREAD) {
                item.copy(status = NotificationStatus.READ)
            } else {
                item
            }
        }
    }
}

internal fun ViewerSession.markAllNotificationsReadImpl() {
    mutateNotifications { list ->
        list.map { item ->
            if (item.status == NotificationStatus.UNREAD) {
                item.copy(status = NotificationStatus.READ)
            } else {
                item
            }
        }
    }
}

internal fun ViewerSession.dismissNotificationImpl(id: String) {
    mutateNotifications { list ->
        list.map { item ->
            if (item.id == id && item.isActive) {
                item.copy(
                    status = NotificationStatus.DISMISSED,
                    resolutionSummary = item.resolutionSummary ?: "Dismissed",
                    resolutionReason = item.resolutionReason ?: NotificationResolutionReason.Dismissed,
                )
            } else {
                item
            }
        }
    }
}

internal fun ViewerSession.markWebLinkOpenedImpl(id: String) {
    mutateNotifications { list ->
        list.map { item ->
            if (item.id == id) {
                item.copy(
                    status = NotificationStatus.RESOLVED,
                    resolutionSummary = "Opened",
                    resolutionReason = NotificationResolutionReason.Opened,
                )
            } else {
                item
            }
        }
    }
}

/** Remove read, resolved, dismissed, and expired notifications from the Notification Center. */
internal fun ViewerSession.clearReadNotificationsImpl() {
    mutateNotifications { list ->
        list.filter { it.status == NotificationStatus.UNREAD }
    }
}

/**
 * Remove read, resolved, dismissed, and expired notifications from the Notification Center
 * and return the removed snapshot in its pre-clear order so callers can offer Undo recovery.
 */
internal fun ViewerSession.clearReadNotificationsWithSnapshotImpl(): List<NotificationRecord> {
    var removed: List<NotificationRecord> = emptyList()
    mutateNotifications { list ->
        val (kept, cleared) = list.partition { it.status == NotificationStatus.UNREAD }
        removed = cleared
        kept
    }
    return removed
}

/**
 * Restore previously cleared notifications by merging [removed] into the current list,
 * deduplicating by ID (preserving newer entries), sorting newest-first, capping at
 * [NotificationCodec.MAX_HISTORY], and persisting.
 */
internal fun ViewerSession.restoreClearedNotificationsImpl(removed: List<NotificationRecord>) {
    if (removed.isEmpty()) return
    mutateNotifications { current ->
        val existingIds = current.mapTo(HashSet(current.size)) { it.id }
        val uniqueRemoved = LinkedHashMap<String, NotificationRecord>(removed.size)
        for (item in removed) {
            if (item.id !in existingIds && item.id !in uniqueRemoved) {
                uniqueRemoved[item.id] = item
            }
        }
        (current + uniqueRemoved.values)
            .sortedByDescending { it.timestampMs }
            .take(NotificationCodec.MAX_HISTORY)
    }
}

internal fun ViewerSession.onAlertMessage(
    message: String,
    modal: Boolean,
    senderName: String = "",
    senderId: UUID? = null,
    senderIsObject: Boolean = false,
    extraParams: List<Pair<String, String>> = emptyList(),
) {
    val clean = message.trim()
    if (clean.isEmpty() && extraParams.isEmpty()) return
    val title = if (senderIsObject) "Object Alert" else "Simulator Alert"
    val subtitle = senderName.trim()
    if (senderId != null || subtitle.isNotEmpty()) {
        val exemptLinden = !senderIsObject && MuteListCodec.isLinden(subtitle)
        if (!exemptLinden && isMuted(senderId, subtitle)) return
    }

    if (!senderIsObject) {
        when (
            val parsed = RegionRestartAlertParser.parse(
                message = clean,
                extraParams = extraParams,
                currentRegionName = _region.value?.name,
            )
        ) {
            is RegionRestartAlertResult.Cancelled -> {
                val noticeBody = clean.ifBlank {
                    if (parsed.regionName.isNotBlank()) {
                        "${parsed.regionName} restart has been canceled."
                    } else {
                        "Region restart has been canceled."
                    }
                }
                system(
                    SystemChatReason.RegionRestartCancelledNotice(
                        regionName = parsed.regionName.takeIf { it.isNotBlank() },
                        serverMessage = clean.takeIf { it.isNotBlank() },
                    ),
                )
                val _ = _notices.tryEmit(
                    ViewerNotice.Info(
                        text = noticeBody,
                        typedReason = SessionNoticeReason.RegionRestartCancelled(
                            regionName = parsed.regionName.takeIf { it.isNotBlank() },
                            serverDetail = clean.takeIf { it.isNotBlank() },
                        ),
                    ),
                )
                clearRegionRestartState(
                    resolutionSummary = "Restart canceled",
                    resolutionReason = NotificationResolutionReason.RestartCancelled,
                )
                return
            }

            is RegionRestartAlertResult.Restarting -> {
                val now = clock()
                val isSyntheticRestartBody = clean.isBlank() || clean.equals("RegionRestart", ignoreCase = true)
                val countdownText = parsed.remainingSeconds?.let { RegionRestartAlertParser.formatCountdown(it) }
                val displayBody = if (isSyntheticRestartBody) {
                    when {
                        parsed.regionName.isNotBlank() && countdownText != null ->
                            "${parsed.regionName} will restart in $countdownText."

                        parsed.regionName.isNotBlank() ->
                            "${parsed.regionName} is restarting."

                        countdownText != null ->
                            "This region will restart in $countdownText."

                        else ->
                            "This region is restarting."
                    }
                } else {
                    clean
                }
                system(
                    SystemChatReason.RegionRestartingNotice(
                        regionName = parsed.regionName.takeIf { it.isNotBlank() },
                        countdownText = countdownText,
                        subtitle = subtitle.takeIf { it.isNotEmpty() },
                        serverMessage = if (isSyntheticRestartBody) null else clean,
                    ),
                )

                val existing = _regionRestartState.value
                val isSameRegion = existing != null && (
                    existing.regionName.isBlank() ||
                        parsed.regionName.isBlank() ||
                        existing.regionName.equals(parsed.regionName, ignoreCase = true)
                    )
                val effectiveRegionName = parsed.regionName.ifBlank { existing?.regionName.orEmpty() }
                val computedRestartAtMs = parsed.remainingSeconds?.let { now + it * 1000L }
                val restartPayload = NotificationPayload.RegionRestart(
                    regionName = effectiveRegionName.takeIf { it.isNotBlank() },
                    countdownText = countdownText,
                    senderName = subtitle.takeIf { it.isNotEmpty() },
                    serverMessage = if (isSyntheticRestartBody) null else clean,
                )

                if (isSameRegion) {
                    val updatedRestartAtMs = computedRestartAtMs ?: existing.restartAtMs
                    val updatedState = existing.copy(
                        regionName = effectiveRegionName,
                        restartAtMs = updatedRestartAtMs,
                        rawMessage = displayBody,
                        updatedAtMs = now,
                    )
                    mutateNotifications { list ->
                        var updatedExisting = false
                        val mapped = list.map { item ->
                            if (item.id == existing.notificationId) {
                                updatedExisting = true
                                item.copy(
                                    body = displayBody,
                                    timestampMs = now,
                                    modal = item.modal || modal,
                                    payload = restartPayload,
                                )
                            } else {
                                item
                            }
                        }
                        if (updatedExisting) {
                            mapped
                        } else {
                            val replacement = NotificationRecord(
                                id = existing.notificationId,
                                category = NotificationCategory.ALERTS,
                                kind = NotificationKind.SIMULATOR_ALERT,
                                title = title,
                                subtitle = subtitle,
                                body = displayBody,
                                timestampMs = now,
                                status = NotificationStatus.UNREAD,
                                modal = modal,
                                senderId = senderId?.toString(),
                                senderName = subtitle.ifEmpty { null },
                                senderIsObject = false,
                                sessionBound = true,
                                payload = restartPayload,
                            )
                            listOf(replacement) + mapped
                        }
                    }
                    _regionRestartState.value = updatedState
                    return
                }

                if (existing != null) {
                    clearRegionRestartState(
                        resolutionSummary = "Superseded by new region restart",
                        resolutionReason = NotificationResolutionReason.RestartSuperseded,
                    )
                }

                val record = NotificationRecord(
                    id = "alert:${nextId()}:$now",
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = title,
                    subtitle = subtitle,
                    body = displayBody,
                    timestampMs = now,
                    status = NotificationStatus.UNREAD,
                    modal = modal,
                    senderId = senderId?.toString(),
                    senderName = subtitle.ifEmpty { null },
                    senderIsObject = false,
                    sessionBound = true,
                    payload = restartPayload,
                )
                addNotification(record)
                _regionRestartState.value = RegionRestartState(
                    regionName = effectiveRegionName,
                    restartAtMs = computedRestartAtMs,
                    rawMessage = displayBody,
                    notificationId = record.id,
                    updatedAtMs = now,
                )
                val _ = _liveNotifications.tryEmit(record)
                return
            }

            RegionRestartAlertResult.None -> Unit
        }
    }

    if (clean.isEmpty()) return
    system(
        SystemChatReason.AlertNotice(
            senderIsObject = senderIsObject,
            subtitle = subtitle.takeIf { it.isNotEmpty() },
            serverMessage = clean,
        ),
    )
    val record = NotificationRecord(
        id = "alert:${nextId()}:${clock()}",
        category = NotificationCategory.ALERTS,
        kind = NotificationKind.SIMULATOR_ALERT,
        title = title,
        subtitle = subtitle,
        body = clean,
        timestampMs = clock(),
        status = NotificationStatus.UNREAD,
        modal = modal,
        senderId = senderId?.toString(),
        senderName = subtitle.ifEmpty { null },
        senderIsObject = senderIsObject,
        sessionBound = false,
        payload = NotificationPayload.SimulatorAlert(
            senderIsObject = senderIsObject,
            senderName = subtitle.takeIf { it.isNotEmpty() },
            message = clean,
        ),
    )
    addNotification(record)
    val _ = _liveNotifications.tryEmit(record)
}

internal fun ViewerSession.maybeClearRegionRestartOnHandshake(
    previousRegion: RegionInfo?,
    newRegionName: String,
    newRegionId: UUID?,
) {
    val activeRestart = _regionRestartState.value ?: return
    val regionIdChanged = newRegionId != null &&
        previousRegion?.regionId != null &&
        newRegionId != previousRegion.regionId
    val matchesRestartRegion = newRegionName.isNotBlank() &&
        activeRestart.regionName.isNotBlank() &&
        newRegionName.equals(activeRestart.regionName, ignoreCase = true)
    val regionNameChangedVsRestart = newRegionName.isNotBlank() &&
        activeRestart.regionName.isNotBlank() &&
        !matchesRestartRegion
    // Entering (or re-handshaking with) the restarting region itself is
    // not leaving it: the vs-previous check must not clear the warning
    // for the region the handshake just confirmed we are in. It still
    // covers blank restart names, where vs-restart cannot fire.
    val regionNameChangedVsPrevious = !matchesRestartRegion &&
        newRegionName.isNotBlank() &&
        previousRegion?.name?.isNotBlank() == true &&
        !newRegionName.equals(previousRegion.name, ignoreCase = true)
    if (regionIdChanged || regionNameChangedVsRestart || regionNameChangedVsPrevious) {
        clearRegionRestartState(
            resolutionSummary = "Left restarting region",
            resolutionReason = NotificationResolutionReason.LeftRestartingRegion,
        )
    }
}

internal fun ViewerSession.clearRegionRestartState(
    resolutionSummary: String,
    resolutionReason: NotificationResolutionReason? = null,
) {
    val activeRestart = _regionRestartState.value ?: return
    mutateNotifications { list ->
        list.map { item ->
            if (item.id == activeRestart.notificationId && item.isActive) {
                item.copy(
                    status = NotificationStatus.RESOLVED,
                    resolutionSummary = resolutionSummary,
                    resolutionReason = resolutionReason ?: item.resolutionReason,
                )
            } else {
                item
            }
        }
    }
    _regionRestartState.update { current ->
        if (current?.notificationId == activeRestart.notificationId) null else current
    }
}

internal fun ViewerSession.isWornHudObject(objectId: UUID): Boolean {
    val sceneObj = scene.findByFullId(objectId) ?: return false
    if (AttachmentPoints.isHud(sceneObj.attachmentPoint)) return true
    val attachRoot = scene.attachmentRoot(sceneObj)
    if (attachRoot != null && AttachmentPoints.isHud(attachRoot.attachmentPoint)) return true
    var cur = sceneObj
    var depth = 0
    while (cur.parentId != 0L && depth++ < 8) {
        val parent = scene.get(cur.parentId) ?: break
        if (AttachmentPoints.isHud(parent.attachmentPoint)) return true
        cur = parent
    }
    return false
}

internal fun ViewerSession.onScriptTeleportRequest(
    objectName: String,
    simName: String,
    simPosition: FloatArray,
    lookAt: FloatArray,
) {
    val cleanObjectName = objectName.trim()
    if (cleanObjectName.isNotEmpty() && isMuted(null, cleanObjectName)) return
    val cleanSimName = simName.trim()
    if (cleanSimName.isEmpty()) return
    val x = simPosition.getOrNull(0)?.takeIf { it.isFinite() }?.let { kotlin.math.round(it).toInt().coerceAtLeast(0) }
        ?: app.linkpoint.core.tools.SlurlParser.DEFAULT_X
    val y = simPosition.getOrNull(1)?.takeIf { it.isFinite() }?.let { kotlin.math.round(it).toInt().coerceAtLeast(0) }
        ?: app.linkpoint.core.tools.SlurlParser.DEFAULT_Y
    val z = simPosition.getOrNull(2)?.takeIf { it.isFinite() }?.let { kotlin.math.round(it).toInt().coerceAtLeast(0) }
        ?: app.linkpoint.core.tools.SlurlParser.DEFAULT_Z
    val lookAtX = lookAt.getOrNull(0)?.takeIf { it.isFinite() } ?: 0f
    val lookAtY = lookAt.getOrNull(1)?.takeIf { it.isFinite() } ?: 0f
    val lookAtZ = lookAt.getOrNull(2)?.takeIf { it.isFinite() } ?: 0f
    val _ = _scriptTeleportRequests.tryEmit(
        ScriptTeleportRequestEvent(
            objectName = cleanObjectName,
            simName = cleanSimName,
            x = x,
            y = y,
            z = z,
            lookAtX = lookAtX,
            lookAtY = lookAtY,
            lookAtZ = lookAtZ,
        ),
    )
}

internal fun ViewerSession.onLoadUrl(
    objectName: String,
    objectId: UUID,
    ownerId: UUID,
    ownerIsGroup: Boolean,
    message: String,
    url: String,
) {
    if (isMuted(objectId, objectName) || (!ownerIsGroup && ownerId != Messages.NULL_UUID && isMuted(ownerId, ""))) {
        return
    }
    val cleanUrl = url.trim()
    val validation = LoadUrlValidator.validate(cleanUrl)
    val validHost = (validation as? LoadUrlValidationResult.Valid)?.host
    val senderLabel = objectName.ifBlank { "Scripted Object" }
    val cleanMessage = message.trim()
    system(
        SystemChatReason.WebLinkNotice(
            senderName = objectName.takeIf { it.isNotBlank() },
            host = validHost,
            url = cleanUrl,
        ),
    )
    val record = NotificationRecord(
        id = "url:${nextId()}:${clock()}",
        category = NotificationCategory.LINKS,
        kind = NotificationKind.WEB_LINK,
        title = "Web Link Request",
        subtitle = senderLabel,
        body = cleanMessage,
        timestampMs = clock(),
        status = NotificationStatus.UNREAD,
        url = cleanUrl,
        host = validHost,
        senderId = objectId.takeIf { it != Messages.NULL_UUID }?.toString(),
        senderName = senderLabel,
        senderIsObject = true,
        sessionBound = false,
        payload = NotificationPayload.WebLink(
            objectName = objectName.trim().takeIf { it.isNotEmpty() },
            message = cleanMessage,
        ),
    )
    addNotification(record)
    _liveNotifications.tryEmit(record)
}

internal fun ViewerSession.recordScriptPermissionNotification(prompt: ScriptPermissionPrompt) {
    val refId = scriptPermissionRefId(prompt)
    val scriptRefPrefix = "perm:${prompt.taskId}:${prompt.itemId}:"
    val objectLabel = prompt.objectName.ifBlank { "Scripted Object" }
    val ownerLabel = prompt.objectOwner.ifBlank { "Unknown" }
    val permsLabel = prompt.permissionLabels.joinToString(", ")
    val title = when {
        prompt.isDebitRequest -> "L$ Debit Permission Warning"
        prompt.requiresCaution -> "Elevated Script Permission Warning"
        else -> "Script Permission Request"
    }
    val subtitle = "$objectLabel · Owner: $ownerLabel"
    val body = when {
        prompt.isDebitRequest ->
            "Granting Debit L$ lets this script take L$ from your account. Deny unless you trust the owner."

        prompt.requiresCaution ->
            "This script requests elevated permissions ($permsLabel). Deny unless you trust the owner."

        else -> "Requests: $permsLabel"
    }
    val payload = NotificationPayload.ScriptPermission(
        objectName = prompt.objectName.trim().takeIf { it.isNotEmpty() },
        ownerName = prompt.objectOwner.trim().takeIf { it.isNotEmpty() },
        questions = prompt.questions,
        isDebitRequest = prompt.isDebitRequest,
        requiresCaution = prompt.requiresCaution,
        permissionLabels = prompt.permissionLabels,
    )
    val timestampMs = prompt.receivedAt.takeIf { it > 0L } ?: clock()
    val existingActive = _notifications.value.any {
        it.kind == NotificationKind.SCRIPT_PERMISSION &&
            it.isActive &&
            (it.referenceId == refId || it.referenceId?.startsWith(scriptRefPrefix) == true)
    }
    if (existingActive) {
        mutateNotifications { list ->
            list.map { item ->
                if (
                    item.kind == NotificationKind.SCRIPT_PERMISSION &&
                    item.isActive &&
                    (item.referenceId == refId || item.referenceId?.startsWith(scriptRefPrefix) == true)
                ) {
                    item.copy(
                        title = title,
                        subtitle = subtitle,
                        body = body,
                        timestampMs = timestampMs,
                        requiresCaution = prompt.requiresCaution,
                        senderName = objectLabel,
                        referenceId = refId,
                        payload = payload,
                    )
                } else {
                    item
                }
            }
        }
        return
    }
    addNotification(
        NotificationRecord(
            id = "notif_perm:${nextId()}:${clock()}",
            category = NotificationCategory.ACTIONABLE,
            kind = NotificationKind.SCRIPT_PERMISSION,
            title = title,
            subtitle = subtitle,
            body = body,
            timestampMs = timestampMs,
            status = NotificationStatus.UNREAD,
            requiresCaution = prompt.requiresCaution,
            senderId = prompt.taskId.toString(),
            senderName = objectLabel,
            senderIsObject = true,
            referenceId = refId,
            sessionBound = true,
            payload = payload,
        ),
    )
}

internal fun ViewerSession.recordExperiencePermissionNotification(prompt: ExperiencePermissionPrompt) {
    val refId = experiencePermissionRefId(prompt)
    val title = prompt.displayTitle
    val subtitle = buildExperienceNotificationSubtitle(prompt)
    val body = prompt.displayDescription.ifBlank {
        "This Experience is requesting permission to animate, attach temporary objects, control your camera, and teleport you."
    }
    val payload = buildExperienceNotificationPayload(prompt)
    val existingActive = _notifications.value.any { it.referenceId == refId && it.isActive }
    if (existingActive) {
        updateExperiencePermissionNotification(prompt)
        return
    }
    addNotification(
        NotificationRecord(
            id = "notif_exp:${nextId()}:${clock()}",
            category = NotificationCategory.ACTIONABLE,
            kind = NotificationKind.EXPERIENCE_PERMISSION,
            title = title,
            subtitle = subtitle,
            body = body,
            timestampMs = prompt.receivedAt.takeIf { it > 0L } ?: clock(),
            status = NotificationStatus.UNREAD,
            requiresCaution = false,
            senderId = (prompt.objectId ?: prompt.experienceId).toString(),
            senderName = prompt.displayObjectName.ifBlank { title },
            senderIsObject = prompt.objectId != null,
            referenceId = refId,
            sessionBound = true,
            payload = payload,
        ),
    )
}

internal fun ViewerSession.updateExperiencePermissionNotification(prompt: ExperiencePermissionPrompt) {
    val refId = experiencePermissionRefId(prompt)
    mutateNotifications { list ->
        val latest = _experiencePermissions.value.firstOrNull { it.experienceId == prompt.experienceId } ?: prompt
        val title = latest.displayTitle
        val subtitle = buildExperienceNotificationSubtitle(latest)
        val body = latest.displayDescription.ifBlank {
            "This Experience is requesting permission to animate, attach temporary objects, control your camera, and teleport you."
        }
        val payload = buildExperienceNotificationPayload(latest)
        list.map { item ->
            if (item.referenceId == refId && item.isActive) {
                item.copy(
                    title = title,
                    subtitle = subtitle,
                    body = body,
                    payload = payload,
                )
            } else {
                item
            }
        }
    }
}

private fun buildExperienceNotificationPayload(prompt: ExperiencePermissionPrompt): NotificationPayload.ExperiencePermission = NotificationPayload.ExperiencePermission(
    title = prompt.displayTitle,
    ownerName = prompt.displayOwner.takeIf { it.isNotBlank() && it != "—" },
    objectName = prompt.displayObjectName.takeIf { it.isNotBlank() && it != prompt.displayTitle },
    description = prompt.displayDescription.takeIf { it.isNotBlank() },
)

private fun ViewerSession.buildExperienceNotificationSubtitle(prompt: ExperiencePermissionPrompt): String {
    val parts = buildList {
        add("Owner: ${prompt.displayOwner}")
        if (prompt.displayObjectName.isNotBlank() && prompt.displayObjectName != prompt.displayTitle) {
            add(prompt.displayObjectName)
        }
    }
    return parts.joinToString(" · ")
}

internal fun ViewerSession.recordScriptDialogNotification(dialog: ScriptDialog) {
    val objectLabel = dialog.objectName.ifBlank { "Scripted Object" }
    val subtitle = if (dialog.ownerName.isNotBlank()) "$objectLabel · by ${dialog.ownerName}" else objectLabel
    addNotification(
        NotificationRecord(
            id = "notif_dlg:${nextId()}:${clock()}",
            category = NotificationCategory.ACTIONABLE,
            kind = NotificationKind.SCRIPT_DIALOG,
            title = "Script Dialog",
            subtitle = subtitle,
            body = dialog.message.ifBlank { "Script menu awaiting response" },
            timestampMs = dialog.receivedAt.takeIf { it > 0L } ?: clock(),
            status = NotificationStatus.UNREAD,
            senderId = dialog.objectId.toString(),
            senderName = objectLabel,
            senderIsObject = true,
            referenceId = scriptDialogRefId(dialog),
            sessionBound = true,
            payload = NotificationPayload.ScriptDialog(
                objectName = dialog.objectName.trim().takeIf { it.isNotEmpty() },
                ownerName = dialog.ownerName.trim().takeIf { it.isNotEmpty() },
                message = dialog.message.takeIf { it.isNotBlank() },
            ),
        ),
    )
}

internal fun ViewerSession.recordOfferNotification(offer: PendingOffer) {
    val (title, subtitle, body, senderId, senderName, isObj, offerSubtype) = when (offer) {
        is PendingOffer.Lure -> OfferNotifParts(
            title = "Teleport Offer",
            subtitle = offer.fromName.ifBlank { "—" },
            body = offer.text.ifBlank { "${offer.fromName} offered you a teleport." },
            senderId = offer.fromAgentId?.toString(),
            senderName = offer.fromName,
            isObject = false,
            offerSubtype = NotificationOfferSubtype.LURE,
        )

        is PendingOffer.TeleportRequest -> OfferNotifParts(
            title = "Teleport Request",
            subtitle = offer.fromName.ifBlank { "—" },
            body = offer.text.ifBlank { "${offer.fromName} requested a teleport." },
            senderId = offer.fromId.toString(),
            senderName = offer.fromName,
            isObject = false,
            offerSubtype = NotificationOfferSubtype.TELEPORT_REQUEST,
        )

        is PendingOffer.Friend -> OfferNotifParts(
            title = "Friendship Offer",
            subtitle = offer.fromName.ifBlank { "—" },
            body = offer.text.ifBlank { "${offer.fromName} wants to be friends." },
            senderId = offer.fromAgentId?.toString(),
            senderName = offer.fromName,
            isObject = false,
            offerSubtype = NotificationOfferSubtype.FRIEND,
        )

        is PendingOffer.CallingCard -> OfferNotifParts(
            title = "Calling Card Offer",
            subtitle = offer.fromName.ifBlank { "—" },
            body = offer.text.ifBlank { "${offer.fromName} is offering you their calling card." },
            senderId = offer.fromId.toString(),
            senderName = offer.fromName,
            isObject = false,
            offerSubtype = NotificationOfferSubtype.CALLING_CARD,
        )

        is PendingOffer.InventoryOffer -> OfferNotifParts(
            title = if (offer.isTaskOffer) "Object Inventory Offer" else "Inventory Offer",
            subtitle = offer.fromName.ifBlank { "—" },
            body = "${offer.assetTypeLabel}: ${offer.text.ifBlank { "Item" }}",
            senderId = offer.fromId.toString(),
            senderName = offer.fromName,
            isObject = offer.isTaskOffer,
            offerSubtype = NotificationOfferSubtype.INVENTORY,
        )

        is PendingOffer.GroupInvitation -> OfferNotifParts(
            title = "Group Invitation",
            subtitle = offer.groupName.ifBlank { "—" },
            body = buildString {
                append("Invited by ${offer.fromName.ifBlank { "—" }}")
                if (offer.membershipFee > 0) append(" · Fee: L$${offer.membershipFee}")
            },
            senderId = offer.groupId.toString(),
            senderName = offer.groupName,
            isObject = false,
            offerSubtype = NotificationOfferSubtype.GROUP_INVITATION,
        )

        is PendingOffer.ConferenceInvitation -> OfferNotifParts(
            title = "Conference Invitation",
            subtitle = offer.sessionName.ifBlank { "Conference" },
            body = buildString {
                append("Invited by ${offer.fromName.ifBlank { "—" }}")
                if (offer.text.isNotBlank()) append(": ${offer.text}")
            },
            senderId = offer.fromId?.toString(),
            senderName = offer.fromName,
            isObject = false,
            offerSubtype = NotificationOfferSubtype.CONFERENCE_INVITATION,
        )
    }
    val offerPayload: NotificationPayload = when (offer) {
        is PendingOffer.Lure -> NotificationPayload.LureOffer(
            fromName = offer.fromName.trim().takeIf { it.isNotEmpty() },
            message = offer.text.takeIf { it.isNotBlank() },
        )

        is PendingOffer.TeleportRequest -> NotificationPayload.TeleportRequestOffer(
            fromName = offer.fromName.trim().takeIf { it.isNotEmpty() },
            message = offer.text.takeIf { it.isNotBlank() },
        )

        is PendingOffer.Friend -> NotificationPayload.FriendOffer(
            fromName = offer.fromName.trim().takeIf { it.isNotEmpty() },
            message = offer.text.takeIf { it.isNotBlank() },
        )

        is PendingOffer.CallingCard -> NotificationPayload.CallingCardOffer(
            fromName = offer.fromName.trim().takeIf { it.isNotEmpty() },
            message = offer.text.takeIf { it.isNotBlank() },
        )

        is PendingOffer.InventoryOffer -> NotificationPayload.InventoryOffer(
            fromName = offer.fromName.trim().takeIf { it.isNotEmpty() },
            itemName = offer.text.takeIf { it.isNotBlank() },
            assetType = offer.assetType,
            isTaskOffer = offer.isTaskOffer,
        )

        is PendingOffer.GroupInvitation -> NotificationPayload.GroupInvitationOffer(
            groupName = offer.groupName.trim().takeIf { it.isNotEmpty() },
            inviterName = offer.fromName.trim().takeIf { it.isNotEmpty() },
            membershipFee = offer.membershipFee,
        )

        is PendingOffer.ConferenceInvitation -> NotificationPayload.ConferenceInvitationOffer(
            sessionName = offer.sessionName.trim().takeIf { it.isNotEmpty() },
            inviterName = offer.fromName.trim().takeIf { it.isNotEmpty() },
            message = offer.text.takeIf { it.isNotBlank() },
        )
    }
    addNotification(
        NotificationRecord(
            id = "notif_offer:${offer.id}",
            category = NotificationCategory.ACTIONABLE,
            kind = NotificationKind.OFFER,
            title = title,
            subtitle = subtitle,
            body = body,
            timestampMs = clock(),
            status = NotificationStatus.UNREAD,
            senderId = senderId,
            senderName = senderName,
            senderIsObject = isObj,
            referenceId = offer.id.toString(),
            sessionBound = offer is PendingOffer.Lure ||
                offer is PendingOffer.TeleportRequest ||
                offer is PendingOffer.ConferenceInvitation,
            offerSubtype = offerSubtype,
            payload = offerPayload,
        ),
    )
}

/**
 * Records a timed-out incoming voice call as a persisted actionable Notification Center entry.
 * Uses `sessionBound = false` so the missed-call record and its Call Back metadata survive
 * app restarts via [NotificationStore].
 */
internal fun ViewerSession.recordMissedVoiceCallImpl(call: app.linkpoint.core.voice.IncomingVoiceCall): NotificationRecord {
    val displayTitle = when {
        call.isGroupCall && call.sessionName.isNotBlank() -> call.sessionName
        call.callerName.isNotBlank() && call.callerName != "—" -> call.callerName
        call.sessionName.isNotBlank() -> call.sessionName
        else -> "Voice Call"
    }
    val cleanCaller = call.callerName.takeIf { it.isNotBlank() && it != "—" }
    val subtitle = if (call.isGroupCall) {
        if (cleanCaller != null) "Missed group voice call · $cleanCaller" else "Missed group voice call"
    } else {
        "Missed voice call"
    }
    val body = if (call.isGroupCall) {
        "Group voice call was not answered."
    } else {
        "Voice call from $displayTitle was not answered."
    }
    val record = NotificationRecord(
        id = "missed_voice_${call.callId}_${call.receivedAtMs}",
        category = NotificationCategory.ACTIONABLE,
        kind = NotificationKind.MISSED_VOICE_CALL,
        title = displayTitle,
        subtitle = subtitle,
        body = body,
        timestampMs = clock(),
        status = NotificationStatus.UNREAD,
        senderId = call.callerId?.toString(),
        senderName = cleanCaller ?: displayTitle,
        senderIsObject = false,
        referenceId = call.callId,
        sessionBound = false,
        voiceSessionId = call.sessionId.toString(),
        voiceIsGroupCall = call.isGroupCall,
        payload = NotificationPayload.MissedVoiceCall(
            isGroupCall = call.isGroupCall,
            sessionName = call.sessionName.trim().takeIf { it.isNotEmpty() },
            callerName = cleanCaller,
        ),
    )
    addNotification(record)
    return record
}

internal fun ViewerSession.formatGroupNoticeSubtitle(groupName: String, senderName: String): String {
    val cleanGroup = groupName.trim().takeIf { it.isNotEmpty() && it != "—" }
    val cleanSender = senderName.trim().takeIf { it.isNotEmpty() && it != "—" }
    return buildString {
        if (cleanGroup != null) append(cleanGroup)
        if (cleanSender != null) {
            if (isNotEmpty()) append(" · ")
            append("From ")
            append(cleanSender)
        }
    }
}

internal fun ViewerSession.recordGroupNoticeNotification(notice: GroupNotice) {
    val record = NotificationRecord(
        id = "group_notice_${notice.id}",
        category = if (notice.hasAttachment) NotificationCategory.ACTIONABLE else NotificationCategory.ALERTS,
        kind = NotificationKind.GROUP_NOTICE,
        title = notice.subject.ifBlank { "Group Notice" },
        subtitle = formatGroupNoticeSubtitle(notice.groupName, notice.senderName),
        body = notice.body,
        timestampMs = notice.timestampMs,
        status = NotificationStatus.UNREAD,
        senderName = notice.senderName.trim().takeIf { it.isNotEmpty() && it != "—" },
        referenceId = notice.id.toString(),
        sessionBound = false,
        groupId = notice.groupId.takeIf { it != UUID(0, 0) }?.toString(),
        hasAttachment = notice.hasAttachment,
        attachmentName = notice.attachmentName,
        attachmentTypeLabel = notice.attachmentTypeLabel,
        attachmentAssetType = notice.attachmentAssetType,
        payload = NotificationPayload.GroupNotice(
            subject = notice.subject.takeIf { it.isNotBlank() },
            groupName = notice.groupName.trim().takeIf { it.isNotEmpty() && it != "—" },
            senderName = notice.senderName.trim().takeIf { it.isNotEmpty() && it != "—" },
            body = notice.body,
        ),
    )
    addNotification(record)
    _liveNotifications.tryEmit(record)
}

private fun ViewerSession.addNotification(record: NotificationRecord) {
    mutateNotifications { list ->
        (listOf(record) + list.filterNot { it.id == record.id }).take(NotificationCodec.MAX_HISTORY)
    }
}

internal fun ViewerSession.resolveNotificationsByReference(
    referenceId: String,
    status: NotificationStatus,
    resolutionSummary: String,
    resolutionReason: NotificationResolutionReason? = null,
) {
    mutateNotifications { list ->
        list.map { item ->
            if (item.referenceId == referenceId && item.isActive) {
                item.copy(
                    status = status,
                    resolutionSummary = resolutionSummary,
                    resolutionReason = resolutionReason ?: item.resolutionReason,
                )
            } else {
                item
            }
        }
    }
}

internal fun ViewerSession.mutateNotifications(transform: (List<NotificationRecord>) -> List<NotificationRecord>) {
    synchronized(notificationsLock) {
        val _ = _notifications.updateAndGet { current ->
            transform(current).take(NotificationCodec.MAX_HISTORY)
        }
        persistNotificationsLocked()
    }
}

internal fun ViewerSession.restoreNotificationsForAgent(id: UUID) {
    synchronized(notificationsLock) {
        notificationsAgentId = id
        val stored = notificationStore.load(id)
        if (stored == null) {
            _notifications.value = emptyList()
            manualDoNotDisturb = false
            syncEffectiveDoNotDisturb()
            return
        }
        var changed = false
        val normalized = stored.items.take(NotificationCodec.MAX_HISTORY).map { item ->
            if (item.sessionBound && item.isActive) {
                changed = true
                item.copy(
                    status = NotificationStatus.EXPIRED,
                    resolutionSummary = item.resolutionSummary ?: "Expired (previous session)",
                    resolutionReason = item.resolutionReason ?: NotificationResolutionReason.ExpiredPreviousSession,
                )
            } else {
                item
            }
        }
        manualDoNotDisturb = stored.doNotDisturb
        syncEffectiveDoNotDisturb()
        _notifications.value = normalized
        if (changed) persistNotificationsLocked()
    }
}

internal fun ViewerSession.expireSessionBoundNotifications() {
    synchronized(notificationsLock) {
        if (notificationsAgentId == null) return
        val _ = _notifications.updateAndGet { list ->
            list.map { item ->
                if (item.sessionBound && item.isActive) {
                    item.copy(
                        status = NotificationStatus.EXPIRED,
                        resolutionSummary = item.resolutionSummary ?: "Expired (logged out)",
                        resolutionReason = item.resolutionReason ?: NotificationResolutionReason.ExpiredLoggedOut,
                    )
                } else {
                    item
                }
            }
        }
        persistNotificationsLocked()
        notificationsAgentId = null
        _notifications.value = emptyList()
        manualDoNotDisturb = false
        _doNotDisturb.value = false
    }
}

private fun ViewerSession.persistNotifications() {
    synchronized(notificationsLock) {
        persistNotificationsLocked()
    }
}

private fun ViewerSession.persistNotificationsLocked() {
    val targetId = notificationsAgentId ?: return
    notificationStore.save(
        targetId,
        PersistedNotifications(
            items = _notifications.value.take(NotificationCodec.MAX_HISTORY),
            doNotDisturb = manualDoNotDisturb,
        ),
    )
}
