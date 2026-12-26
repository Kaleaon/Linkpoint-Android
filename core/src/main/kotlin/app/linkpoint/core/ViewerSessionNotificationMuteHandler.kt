package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.MAX_ACTIVE_MUTE_XFERS
import app.linkpoint.core.ViewerSession.Companion.MAX_BUFFERED_TASK_XFER_PACKETS
import app.linkpoint.core.audio.OggInfo
import app.linkpoint.core.env.EnvironmentSelection
import app.linkpoint.core.env.EnvironmentSerializer
import app.linkpoint.core.env.ParcelEnvironment
import app.linkpoint.core.env.ParsedEnvironmentSettings
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.env.Sky
import app.linkpoint.core.env.Water
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.BvhToAnimCompiler
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.tools.PresenceStatus
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.put
import java.util.UUID

internal class ViewerSessionNotificationMuteHandler(
    private val session: ViewerSession,
) {
    private data class ActiveUploadScope(
        val id: UUID,
        val identity: SessionIdentity,
        val circuit: java.lang.ref.WeakReference<Circuit>,
    )

    private val uploadScopeLock = Any()
    private var activeUploadScope: ActiveUploadScope? = null

    private fun currentUploadScope(): ActiveUploadScope? = synchronized(uploadScopeLock) {
        with(session) {
            val identity = snapshotSessionIdentity()
            val activeCircuit = circuit
            if (_state.value != ConnectionState.CONNECTED || tearingDown || identity == null || activeCircuit == null) {
                activeUploadScope = null
                return@synchronized null
            }
            activeUploadScope?.takeIf { it.identity == identity && it.circuit.get() === activeCircuit }
                ?: ActiveUploadScope(UUID.randomUUID(), identity, java.lang.ref.WeakReference(activeCircuit)).also { activeUploadScope = it }
        }
    }

    fun isAssetUploadQuoteCurrent(quote: AssetUploadQuote): Boolean =
        quote.uploadScopeId != null && quote.uploadScopeId == currentUploadScope()?.id

    /** Stop a single animation and send `RevokePermissions` only for its paired [sourceObjectId]. */
    fun stopAndRevokeAnimationSource(
        animationId: UUID,
        sourceObjectId: UUID?,
        permissionsMask: Int = ScriptPermissionPrompt.ALL_REVOCABLE_PERMISSIONS,
    ): AvatarHealthActionResult = with(session) {
        avatarHealthCoordinator.stopAndRevokeAnimationSource(
            animationId = animationId,
            sourceObjectId = sourceObjectId,
            permissionsMask = permissionsMask,
        )
    }

    /** Bounded recent animation history (up to 100 entries, newest-first) for the self avatar. */
    fun recentSelfAnimations(): List<SceneStore.RecentAnimationEntry> {
        with(session) {
            val id = agentIdBacking ?: return emptyList()
            return if (id != Messages.NULL_UUID) scene.recentAvatarAnimations(id) else emptyList()
        }
    }

    /**
     * Request object properties and avatar names for animation source UUIDs that do not yet have
     * cached human-readable names. Safe to call while offline (no-op).
     */
    fun requestAnimationSourceMetadata(sourceIds: Collection<UUID>) {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED || sourceIds.isEmpty()) return
            val c = circuit ?: return
            val avatarNameIds = ArrayList<UUID>()
            for (sourceId in sourceIds) {
                if (sourceId == Messages.NULL_UUID) continue
                val sceneObj = scene.findByFullId(sourceId)
                if (sceneObj != null) {
                    if (sceneObj.isAvatar) {
                        if (_avatarNames.value[sourceId] == null) {
                            avatarNameIds += sourceId
                        }
                    } else {
                        if (objectPropertiesBacking[sourceId]?.name.isNullOrBlank()) {
                            requestObjectProperties(sceneObj.localId, sourceId)
                        }
                        sceneObj.ownerId?.takeIf { it != Messages.NULL_UUID && _avatarNames.value[it] == null }?.let {
                            avatarNameIds += it
                        }
                    }
                } else {
                    val cachedProps = objectPropertiesBacking[sourceId]
                    if (cachedProps == null) {
                        c.send(Messages.requestObjectPropertiesFamily(agentId, sessionId, sourceId))
                        if (_avatarNames.value[sourceId] == null) {
                            avatarNameIds += sourceId
                        }
                    } else {
                        cachedProps.ownerId?.takeIf { it != Messages.NULL_UUID && _avatarNames.value[it] == null }?.let {
                            avatarNameIds += it
                        }
                    }
                }
            }
            if (avatarNameIds.isNotEmpty()) {
                requestAvatarNames(avatarNameIds)
            }
        }
    }

    fun setDoNotDisturb(enabled: Boolean) {
        with(session) {
            manualDoNotDisturb = enabled
            if (!enabled && _presenceConfig.value.status == PresenceStatus.BUSY) {
                setPresence(PresenceStatus.ONLINE)
            } else {
                syncEffectiveDoNotDisturb()
            }
            persistNotifications()
        }
    }

    fun markNotificationRead(id: String) {
        with(session) {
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
    }

    fun markAllNotificationsRead() {
        with(session) {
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
    }

    fun dismissNotification(id: String) {
        with(session) {
            mutateNotifications { list ->
                list.map { item ->
                    if (item.id == id && item.isActive) {
                        item.copy(status = NotificationStatus.DISMISSED, resolutionSummary = item.resolutionSummary ?: "Dismissed")
                    } else {
                        item
                    }
                }
            }
        }
    }

    fun markWebLinkOpened(id: String) {
        with(session) {
            mutateNotifications { list ->
                list.map { item ->
                    if (item.id == id) {
                        item.copy(status = NotificationStatus.RESOLVED, resolutionSummary = "Opened")
                    } else {
                        item
                    }
                }
            }
        }
    }

    /** Remove read, resolved, dismissed, and expired notifications from the Notification Center. */
    fun clearReadNotifications() {
        with(session) {
            mutateNotifications { list ->
                list.filter { it.status == NotificationStatus.UNREAD }
            }
        }
    }

    /**
     * Remove read, resolved, dismissed, and expired notifications from the Notification Center
     * and return the removed snapshot in its pre-clear order so callers can offer Undo recovery.
     */
    fun clearReadNotificationsWithSnapshot(): List<NotificationRecord> {
        with(session) {
            var removed: List<NotificationRecord> = emptyList()
            mutateNotifications { list ->
                val (kept, cleared) = list.partition { it.status == NotificationStatus.UNREAD }
                removed = cleared
                kept
            }
            return removed
        }
    }

    /**
     * Restore previously cleared notifications by merging [removed] into the current list,
     * deduplicating by ID (preserving newer entries), sorting newest-first, capping at
     * [NotificationCodec.MAX_HISTORY], and persisting.
     */
    fun restoreClearedNotifications(removed: List<NotificationRecord>) {
        with(session) {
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
    }

    fun onAlertMessage(
        message: String,
        modal: Boolean,
        senderName: String = "",
        senderId: UUID? = null,
        senderIsObject: Boolean = false,
        extraParams: List<Pair<String, String>> = emptyList(),
    ) {
        with(session) {
            val clean = message.trim()
            if (clean.isEmpty() && extraParams.isEmpty()) return
            val title = if (senderIsObject) "Object Alert" else "Simulator Alert"
            val subtitle = senderName.trim()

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
                        system("[$title] $noticeBody")
                        val _ = _notices.tryEmit(
                            ViewerNotice.Info(
                                text = noticeBody,
                                typedReason = SessionNoticeReason.RegionRestartCancelled(
                                    regionName = parsed.regionName.takeIf { it.isNotBlank() },
                                    serverDetail = clean.takeIf { it.isNotBlank() },
                                ),
                            ),
                        )
                        clearRegionRestartState(resolutionSummary = "Restart canceled")
                        return
                    }

                    is RegionRestartAlertResult.Restarting -> {
                        val now = clock()
                        val displayBody = if (clean.isBlank() || clean.equals("RegionRestart", ignoreCase = true)) {
                            val countdownText = parsed.remainingSeconds?.let { RegionRestartAlertParser.formatCountdown(it) }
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
                        system(if (subtitle.isNotEmpty()) "[$title · $subtitle] $displayBody" else "[$title] $displayBody")

                        val existing = _regionRestartState.value
                        val isSameRegion = existing != null && (
                            existing.regionName.isBlank() ||
                                parsed.regionName.isBlank() ||
                                existing.regionName.equals(parsed.regionName, ignoreCase = true)
                            )
                        val effectiveRegionName = parsed.regionName.ifBlank { existing?.regionName.orEmpty() }
                        val computedRestartAtMs = parsed.remainingSeconds?.let { now + it * 1000L }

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
                                    )
                                    listOf(replacement) + mapped
                                }
                            }
                            _regionRestartState.value = updatedState
                            return
                        }

                        if (existing != null) {
                            clearRegionRestartState(resolutionSummary = "Superseded by new region restart")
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
            system(if (subtitle.isNotEmpty()) "[$title · $subtitle] $clean" else "[$title] $clean")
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
            )
            addNotification(record)
            val _ = _liveNotifications.tryEmit(record)
        }
    }

    fun maybeClearRegionRestartOnHandshake(
        previousRegion: RegionInfo?,
        newRegionName: String,
        newRegionId: UUID?,
    ) {
        with(session) {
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
                clearRegionRestartState(resolutionSummary = "Left restarting region")
            }
        }
    }

    fun clearRegionRestartState(resolutionSummary: String) {
        with(session) {
            val activeRestart = _regionRestartState.value ?: return
            mutateNotifications { list ->
                list.map { item ->
                    if (item.id == activeRestart.notificationId && item.isActive) {
                        item.copy(
                            status = NotificationStatus.RESOLVED,
                            resolutionSummary = resolutionSummary,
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
    }

    fun onMeanCollisionAlert(collisions: List<MeanCollisionEntry>) {
        with(session) {
            if (collisions.isEmpty()) return
            val missingNames = collisions
                .map { it.perpetratorId }
                .filter { it != Messages.NULL_UUID && !names.containsKey(it) }
                .distinct()
            if (missingNames.isNotEmpty()) {
                requestNames(missingNames)
            }
            val now = clock()
            val recorded = ArrayList<MeanCollisionEvent>(collisions.size)
            for (entry in collisions) {
                val resolvedName = entry.perpetratorId
                    .takeIf { it != Messages.NULL_UUID }
                    ?.let { names[it] }
                    ?.takeIf { it.isNotBlank() }
                recorded += MeanCollisionEvent(
                    id = nextId(),
                    perpetratorId = entry.perpetratorId,
                    perpetratorName = resolvedName,
                    timeSeconds = entry.timeSeconds,
                    magnitude = entry.magnitude,
                    type = entry.type,
                    rawType = entry.rawType,
                    receivedAtMs = now,
                )
                val key = entry.perpetratorId to entry.rawType
                val lastAlertAt = meanCollisionCooldowns[key]
                if (lastAlertAt == null || now - lastAlertAt >= meanCollisionCooldownMs) {
                    meanCollisionCooldowns[key] = now
                    val actor = resolvedName ?: "Someone"
                    val formattedMag = String.format(java.util.Locale.US, "%.1f", entry.magnitude)
                    onAlertMessage(
                        message = "$actor ${entry.type.description} (magnitude $formattedMag).",
                        modal = false,
                        senderName = resolvedName.orEmpty(),
                        senderId = entry.perpetratorId.takeIf { it != Messages.NULL_UUID },
                    )
                }
            }
            _meanCollisions.update { existing ->
                (existing + recorded).takeLast(MAX_MEAN_COLLISIONS)
            }
        }
    }

    fun isWornHudObject(objectId: UUID): Boolean {
        with(session) {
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
    }

    fun onScriptTeleportRequest(
        objectName: String,
        simName: String,
        simPosition: FloatArray,
        lookAt: FloatArray,
    ) {
        with(session) {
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
    }

    fun onLoadUrl(
        objectName: String,
        objectId: UUID,
        ownerId: UUID,
        ownerIsGroup: Boolean,
        message: String,
        url: String,
    ) {
        with(session) {
            if (isMuted(objectId, objectName) || (!ownerIsGroup && ownerId != Messages.NULL_UUID && isMuted(ownerId, ""))) {
                return
            }
            val cleanUrl = url.trim()
            val validation = LoadUrlValidator.validate(cleanUrl)
            val validHost = (validation as? LoadUrlValidationResult.Valid)?.host
            val senderLabel = objectName.ifBlank { "Scripted Object" }
            val cleanMessage = message.trim()
            system(
                if (validHost != null) {
                    "[Web Link] $senderLabel sent a link ($validHost): $cleanUrl"
                } else {
                    "[Web Link] $senderLabel sent a link: $cleanUrl"
                },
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
            )
            addNotification(record)
            _liveNotifications.tryEmit(record)
        }
    }

    fun recordScriptPermissionNotification(prompt: ScriptPermissionPrompt) {
        with(session) {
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
                ),
            )
        }
    }

    fun recordExperiencePermissionNotification(prompt: ExperiencePermissionPrompt) {
        with(session) {
            val refId = experiencePermissionRefId(prompt)
            val title = prompt.displayTitle
            val subtitle = buildExperienceNotificationSubtitle(prompt)
            val body = prompt.displayDescription.ifBlank {
                "This Experience is requesting permission to animate, attach temporary objects, control your camera, and teleport you."
            }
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
                ),
            )
        }
    }

    fun updateExperiencePermissionNotification(prompt: ExperiencePermissionPrompt) {
        with(session) {
            val refId = experiencePermissionRefId(prompt)
            mutateNotifications { list ->
                val latest = _experiencePermissions.value.firstOrNull { it.experienceId == prompt.experienceId } ?: prompt
                val title = latest.displayTitle
                val subtitle = buildExperienceNotificationSubtitle(latest)
                val body = latest.displayDescription.ifBlank {
                    "This Experience is requesting permission to animate, attach temporary objects, control your camera, and teleport you."
                }
                list.map { item ->
                    if (item.referenceId == refId && item.isActive) {
                        item.copy(
                            title = title,
                            subtitle = subtitle,
                            body = body,
                        )
                    } else {
                        item
                    }
                }
            }
        }
    }

    private fun buildExperienceNotificationSubtitle(prompt: ExperiencePermissionPrompt): String {
        with(session) {
            val parts = buildList {
                add("Owner: ${prompt.displayOwner}")
                if (prompt.displayObjectName.isNotBlank() && prompt.displayObjectName != prompt.displayTitle) {
                    add(prompt.displayObjectName)
                }
            }
            return parts.joinToString(" · ")
        }
    }

    fun recordScriptDialogNotification(dialog: ScriptDialog) {
        with(session) {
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
                ),
            )
        }
    }

    fun recordOfferNotification(offer: PendingOffer) {
        with(session) {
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
                ),
            )
        }
    }

    /**
     * Records a timed-out incoming voice call as a persisted actionable Notification Center entry.
     * Uses `sessionBound = false` so the missed-call record and its Call Back metadata survive
     * app restarts via [NotificationStore].
     */
    fun recordMissedVoiceCall(call: app.linkpoint.core.voice.IncomingVoiceCall): NotificationRecord {
        with(session) {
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
            )
            addNotification(record)
            return record
        }
    }

    fun formatGroupNoticeSubtitle(groupName: String, senderName: String): String {
        with(session) {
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
    }

    fun recordGroupNoticeNotification(notice: GroupNotice) {
        with(session) {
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
            )
            addNotification(record)
            _liveNotifications.tryEmit(record)
        }
    }

    private fun addNotification(record: NotificationRecord) {
        with(session) {
            mutateNotifications { list ->
                (listOf(record) + list.filterNot { it.id == record.id }).take(NotificationCodec.MAX_HISTORY)
            }
        }
    }

    fun resolveNotificationsByReference(
        referenceId: String,
        status: NotificationStatus,
        resolutionSummary: String,
    ) {
        with(session) {
            mutateNotifications { list ->
                list.map { item ->
                    if (item.referenceId == referenceId && item.isActive) {
                        item.copy(status = status, resolutionSummary = resolutionSummary)
                    } else {
                        item
                    }
                }
            }
        }
    }

    fun mutateNotifications(transform: (List<NotificationRecord>) -> List<NotificationRecord>) {
        with(session) {
            synchronized(notificationsLock) {
                val _ = _notifications.updateAndGet { current ->
                    transform(current).take(NotificationCodec.MAX_HISTORY)
                }
                persistNotificationsLocked()
            }
        }
    }

    fun restoreNotificationsForAgent(id: UUID) {
        with(session) {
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
    }

    fun expireSessionBoundNotifications() {
        with(session) {
            synchronized(notificationsLock) {
                if (notificationsAgentId == null) return
                val _ = _notifications.updateAndGet { list ->
                    list.map { item ->
                        if (item.sessionBound && item.isActive) {
                            item.copy(
                                status = NotificationStatus.EXPIRED,
                                resolutionSummary = item.resolutionSummary ?: "Expired (logged out)",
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
    }

    private fun persistNotifications() {
        with(session) {
            synchronized(notificationsLock) {
                persistNotificationsLocked()
            }
        }
    }

    private fun persistNotificationsLocked() {
        with(session) {
            val targetId = notificationsAgentId ?: return
            notificationStore.save(
                targetId,
                PersistedNotifications(
                    items = _notifications.value.take(NotificationCodec.MAX_HISTORY),
                    doNotDisturb = manualDoNotDisturb,
                ),
            )
        }
    }

    fun requestMuteListFromServer() {
        with(session) {
            val self = agentIdBacking ?: return
            val sid = sessionIdBacking ?: return
            val cachedCrc = muteCacheStore.load(self)?.crc ?: 0L
            circuit?.send(Messages.muteListRequest(self, sid, cachedCrc))
        }
    }

    fun onMuteListUpdate(m: Incoming.MuteListUpdate) {
        with(session) {
            val self = agentIdBacking ?: return
            if (m.agentId != self) return
            val cleanFilename = m.filename.substringAfterLast('/').substringAfterLast('\\').trim()
            if (cleanFilename.isEmpty()) return
            while (activeMuteXfers.size >= MAX_ACTIVE_MUTE_XFERS) {
                val oldestId = activeMuteXfers.keys.minOrNull() ?: break
                activeMuteXfers.remove(oldestId)?.timeoutJob?.cancel()
            }
            val xferId = nextXferId.getAndIncrement()
            val pending = PendingMuteXfer(xferId, cleanFilename)
            val timeoutMs = muteXferTimeoutMs
            activeMuteXfers[xferId] = pending
            val timeoutJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                delay(timeoutMs)
                activeMuteXfers.remove(xferId, pending)
            }
            pending.timeoutJob = timeoutJob
            val _ = timeoutJob.invokeOnCompletion { cause ->
                if (cause != null) {
                    activeMuteXfers.remove(xferId, pending)
                }
            }
            if (activeMuteXfers[xferId] !== pending) {
                timeoutJob.cancel()
            }
            circuit?.send(
                Messages.requestXfer(
                    xferId = xferId,
                    filename = cleanFilename,
                    filePath = Messages.XFER_FILE_PATH_CACHE,
                    deleteOnCompletion = true,
                    useBigPackets = false,
                ),
            )
        }
    }

    fun onUseCachedMuteList(m: Incoming.UseCachedMuteList) {
        with(session) {
            val self = agentIdBacking ?: return
            if (m.agentId != MuteListCodec.NULL_UUID && m.agentId != self) return
            muteListSyncedFromServer = true
            val cached = muteCacheStore.load(self)
            if (cached != null) {
                applyMuteEntries(cached.entries, persistToCache = false)
            }
        }
    }

    fun onGenericMessage(m: Incoming.GenericMessage) {
        with(session) {
            if (!m.method.equals("emptymutelist", ignoreCase = true)) return
            val self = agentIdBacking ?: return
            if (m.agentId != MuteListCodec.NULL_UUID && m.agentId != self) return
            muteListSyncedFromServer = true
            muteCacheStore.save(self, "", 0L)
            applyMuteEntries(emptyList(), persistToCache = false)
        }
    }

    fun onReplyTaskInventory(m: Incoming.ReplyTaskInventory) {
        with(session) {
            val cleanFilename = m.filename.substringAfterLast('/').substringAfterLast('\\').trim()
            if (cleanFilename.isEmpty()) {
                putTaskInventory(m.taskId, emptyList())
                putTaskInventoryState(m.taskId, TaskInventoryLoadState.Loaded(emptyList()))
                return
            }
            // Cancel any previous in-flight transfer for the same task so stale replies cannot race.
            for ((existingId, existingXfer) in activeTaskInvXfers.entries.toList()) {
                if (existingXfer.taskId == m.taskId && activeTaskInvXfers.remove(existingId, existingXfer)) {
                    existingXfer.timeoutJob?.cancel()
                }
            }
            val xferId = nextXferId.getAndIncrement()
            val pending = PendingTaskInvXfer(xferId, m.taskId, cleanFilename)
            val timeoutMs = taskInventoryXferTimeoutMs
            pending.timeoutJob = scope.launch {
                delay(timeoutMs)
                if (activeTaskInvXfers.remove(xferId, pending)) {
                    putTaskInventoryState(
                        pending.taskId,
                        TaskInventoryLoadState.Failed("Task inventory transfer timed out."),
                    )
                }
            }
            activeTaskInvXfers[xferId] = pending
            putTaskInventoryState(m.taskId, TaskInventoryLoadState.Loading)
            circuit?.send(
                Messages.requestXfer(
                    xferId = xferId,
                    filename = cleanFilename,
                    filePath = Messages.XFER_FILE_PATH_CACHE,
                    deleteOnCompletion = true,
                    useBigPackets = false,
                ),
            )
        }
    }

    fun onSendXferPacket(m: Incoming.SendXferPacket) {
        with(session) {
            val terrainXfer = activeTerrainDownloadXfers[m.xferId]
            if (terrainXfer != null) {
                onTerrainDownloadSendXferPacket(terrainXfer, m)
                return
            }

            val taskXfer = activeTaskInvXfers[m.xferId]
            if (taskXfer != null) {
                synchronized(taskXfer) {
                    if (activeTaskInvXfers[m.xferId] !== taskXfer) return
                    val pktNum = m.packetNum
                    if (pktNum < taskXfer.expectedPacket) {
                        circuit?.send(Messages.confirmXferPacket(m.xferId, pktNum.toLong()))
                        return
                    }
                    if (pktNum > taskXfer.expectedPacket) {
                        val distance = pktNum - taskXfer.expectedPacket
                        if (distance <= MAX_BUFFERED_TASK_XFER_PACKETS &&
                            taskXfer.futurePackets.size < MAX_BUFFERED_TASK_XFER_PACKETS
                        ) {
                            taskXfer.futurePackets.putIfAbsent(pktNum, m)
                        }
                        return
                    }
                    val maxTaskBytes = maxTaskInventoryXferBytes
                    var current: Incoming.SendXferPacket? = m
                    while (current != null) {
                        if (current.packetNum == 0) {
                            if (current.data.size < 4) {
                                activeTaskInvXfers.remove(m.xferId, taskXfer)
                                taskXfer.timeoutJob?.cancel()
                                putTaskInventoryState(
                                    taskXfer.taskId,
                                    TaskInventoryLoadState.Failed("Task inventory transfer packet 0 was truncated."),
                                )
                                return
                            }
                            val declaredSize = WireReader(current.data).s32()
                            val payloadLen = current.data.size - 4
                            if (declaredSize < 0 || declaredSize > maxTaskBytes || payloadLen > maxTaskBytes) {
                                activeTaskInvXfers.remove(m.xferId, taskXfer)
                                taskXfer.timeoutJob?.cancel()
                                putTaskInventoryState(
                                    taskXfer.taskId,
                                    TaskInventoryLoadState.Failed("Task inventory transfer exceeded maximum allowed size."),
                                )
                                return
                            }
                            taskXfer.declaredSize = declaredSize
                            taskXfer.buffer.write(current.data, 4, payloadLen)
                        } else {
                            if (current.data.size > maxTaskBytes - taskXfer.buffer.size()) {
                                activeTaskInvXfers.remove(m.xferId, taskXfer)
                                taskXfer.timeoutJob?.cancel()
                                putTaskInventoryState(
                                    taskXfer.taskId,
                                    TaskInventoryLoadState.Failed("Task inventory transfer exceeded maximum allowed size."),
                                )
                                return
                            }
                            taskXfer.buffer.write(current.data)
                        }
                        taskXfer.expectedPacket++
                        circuit?.send(Messages.confirmXferPacket(m.xferId, current.packetNum.toLong()))
                        if (current.isLastPacket) {
                            activeTaskInvXfers.remove(m.xferId, taskXfer)
                            taskXfer.timeoutJob?.cancel()
                            val assembled = taskXfer.buffer.toByteArray().let { bytes ->
                                if (taskXfer.declaredSize in 0 until bytes.size) bytes.copyOf(taskXfer.declaredSize) else bytes
                            }
                            val rawText = String(assembled, Charsets.UTF_8)
                            val items = TaskInventoryParser.parse(rawText)
                            putTaskInventory(taskXfer.taskId, items)
                            putTaskInventoryState(taskXfer.taskId, TaskInventoryLoadState.Loaded(items))
                            scheduleScriptRunningQueries(taskXfer.taskId, items)
                            return
                        }
                        current = taskXfer.futurePackets.remove(taskXfer.expectedPacket)
                    }
                }
                return
            }

            val xfer = activeMuteXfers[m.xferId] ?: return
            synchronized(xfer) {
                if (activeMuteXfers[m.xferId] !== xfer) return
                val pktNum = m.packetNum
                if (pktNum != xfer.expectedPacket) {
                    if (pktNum == xfer.expectedPacket - 1) {
                        circuit?.send(Messages.confirmXferPacket(m.xferId, pktNum.toLong()))
                    }
                    return
                }
                val maxMuteBytes = maxMuteListXferBytes
                if (pktNum == 0) {
                    if (m.data.size < 4) {
                        activeMuteXfers.remove(m.xferId, xfer)
                        xfer.timeoutJob?.cancel()
                        return
                    }
                    val declaredSize = WireReader(m.data).s32()
                    val payloadLen = m.data.size - 4
                    if (declaredSize < 0 || declaredSize > maxMuteBytes || payloadLen > maxMuteBytes) {
                        activeMuteXfers.remove(m.xferId, xfer)
                        xfer.timeoutJob?.cancel()
                        return
                    }
                    xfer.declaredSize = declaredSize
                    xfer.buffer.write(m.data, 4, payloadLen)
                } else {
                    if (m.data.size > maxMuteBytes - xfer.buffer.size()) {
                        activeMuteXfers.remove(m.xferId, xfer)
                        xfer.timeoutJob?.cancel()
                        return
                    }
                    xfer.buffer.write(m.data)
                }
                xfer.expectedPacket++
                circuit?.send(Messages.confirmXferPacket(m.xferId, pktNum.toLong()))
                if (m.isLastPacket) {
                    activeMuteXfers.remove(m.xferId, xfer)
                    xfer.timeoutJob?.cancel()
                    val assembled = xfer.buffer.toByteArray().let { bytes ->
                        if (xfer.declaredSize in 0 until bytes.size) bytes.copyOf(xfer.declaredSize) else bytes
                    }
                    val rawText = String(assembled, Charsets.UTF_8)
                    val parsed = MuteListCodec.parse(rawText)
                    val crc = MuteListCodec.crc32(assembled)
                    agentIdBacking?.let { self ->
                        muteCacheStore.save(self, rawText, crc)
                    }
                    muteListSyncedFromServer = true
                    applyMuteEntries(parsed, persistToCache = false)
                }
            }
        }
    }

    /** Resolve child prims to their root prim UUID (`get_object_to_mute_from_id` in `llmutelist.cpp`). */
    private fun resolveMuteTargetId(id: UUID): UUID {
        with(session) {
            val obj = scene.findByFullId(id) ?: return id
            if (obj.isAvatar || obj.parentId == 0L) return id
            var cur = obj
            var hops = 0
            while (cur.parentId != 0L && hops < 32) {
                val parent = scene.get(cur.parentId) ?: break
                if (parent.fullId == agentIdBacking) break
                cur = parent
                hops++
            }
            return cur.fullId ?: id
        }
    }

    /** True when [id] or legacy [name] is muted for [propertyFlag] (`0L` checks any/overall mute). */
    fun isMuted(id: UUID?, name: String = "", propertyFlag: Long = 0L): Boolean {
        with(session) {
            val entries = _muteList.value
            if (entries.isEmpty()) {
                return id != null && id != MuteListCodec.NULL_UUID && id in _mutedIds.value
            }
            if (id != null && id != MuteListCodec.NULL_UUID) {
                val rootId = resolveMuteTargetId(id)
                val match = entries.firstOrNull {
                    it.type != MuteType.BY_NAME && (it.id == id || it.id == rootId)
                }
                if (match != null) return match.blocksProperty(propertyFlag)
            }
            val cleanName = name.trim()
            if (cleanName.isNotEmpty()) {
                val isKnownAvatar = id != null && scene.findByFullId(id)?.isAvatar == true
                if (!isKnownAvatar && entries.any { it.type == MuteType.BY_NAME && it.name.equals(cleanName, ignoreCase = true) }) {
                    return true
                }
            }
            return false
        }
    }

    fun applyMuteEntries(entries: List<MuteEntry>, persistToCache: Boolean) {
        with(session) {
            val previousVoiceMutes = _muteList.value
                .filter { it.id != MuteListCodec.NULL_UUID && it.blocksProperty(MuteFlags.VOICE_CHAT) }
                .map { it.id }
                .toSet()
            val enriched = entries.map { e ->
                if (e.name.isBlank() && e.id != MuteListCodec.NULL_UUID) {
                    names[e.id]?.let { e.copy(name = it) } ?: e
                } else {
                    e
                }
            }
            _muteList.value = enriched
            val uuidSet = enriched
                .filter { it.id != MuteListCodec.NULL_UUID }
                .map { it.id }
                .toSet()
            _mutedIds.value = uuidSet
            recomputeChatUnreadState()

            val currentVoiceMutes = enriched
                .filter { it.id != MuteListCodec.NULL_UUID && it.blocksProperty(MuteFlags.VOICE_CHAT) }
                .map { it.id }
                .toSet()
            for (id in currentVoiceMutes - previousVoiceMutes) voice.setPeerMuted(id, true)
            for (id in previousVoiceMutes - currentVoiceMutes) voice.setPeerMuted(id, false)

            if (enriched.isNotEmpty()) {
                purgeMutedPrompts()
                val unknownAgents = enriched
                    .filter { it.type == MuteType.AGENT && it.id != MuteListCodec.NULL_UUID && it.name.isBlank() }
                    .map { it.id }
                if (unknownAgents.isNotEmpty()) requestNames(unknownAgents)
            }
            val self = agentIdBacking
            if (persistToCache && self != null) {
                val formatted = MuteListCodec.format(enriched)
                muteCacheStore.save(self, formatted, MuteListCodec.crc32(formatted))
            }
        }
    }

    private fun purgeMutedPrompts() {
        with(session) {
            _dialogs.update { list ->
                list.filterNot { d -> isMuted(d.objectId, d.objectName) || isMuted(d.ownerId, d.ownerName) }
            }
            _offers.update { list ->
                list.filterNot { o -> isMuted(o.fromAgentId, o.fromName) }
            }
            _scriptPermissions.update { list ->
                list.filterNot { p -> isMuted(p.taskId, p.objectName) || isMuted(null, p.objectOwner) }
            }
            _experiencePermissions.update { list ->
                list.filterNot { p -> isMuted(p.objectId, p.objectName) || isMuted(p.ownerId, p.ownerName) }
            }
            _scriptDebugState.value = scriptDebugStore.purgeMuted { objectId, objectName, ownerId ->
                isMuted(objectId, objectName, MuteFlags.TEXT_CHAT) ||
                    (ownerId != null && isMuted(ownerId, "", MuteFlags.TEXT_CHAT))
            }
            overheadChatBuffer.purgeMuted { speakerId, speakerName, ownerId ->
                isMuted(speakerId, speakerName, MuteFlags.TEXT_CHAT) ||
                    (ownerId != null && isMuted(ownerId, "", MuteFlags.TEXT_CHAT))
            }
            synchronized(localTypingLock) {
                val mutedLocalTypers = _localTypingPeers.value
                    .filter { (peerId, peerName) ->
                        !MuteListCodec.isLinden(peerName) && isMuted(peerId, peerName, MuteFlags.TEXT_CHAT)
                    }
                    .keys
                if (mutedLocalTypers.isNotEmpty()) {
                    mutedLocalTypers.forEach { localTypingPeerTracker.noteStop(it) }
                    _localTypingPeers.update { it - mutedLocalTypers }
                }
            }
        }
    }

    /** Block / mute a resident, object, or group and persist to the simulator mute list. */
    fun muteEntity(
        id: UUID,
        name: String,
        isObject: Boolean = false,
        flags: Long = MuteFlags.DEFAULT,
        muteType: MuteType? = null,
    ) {
        with(session) {
            requireConnected()
            val requestedType = muteType ?: when {
                id == MuteListCodec.NULL_UUID -> MuteType.BY_NAME
                isObject -> MuteType.OBJECT
                else -> MuteType.AGENT
            }
            if (requestedType == MuteType.AGENT && id == agentId) return
            if (requestedType == MuteType.AGENT && MuteListCodec.isLinden(name) && (flags and MuteFlags.TEXT_CHAT) == 0L) return
            val targetId = if (requestedType == MuteType.OBJECT && id != MuteListCodec.NULL_UUID) resolveMuteTargetId(id) else id
            val cleanName = name.trim().ifEmpty {
                if (requestedType == MuteType.GROUP) {
                    resolveGroupNameOrNull(targetId).orEmpty()
                } else {
                    names[targetId].orEmpty()
                }
            }
            val type = if (targetId == MuteListCodec.NULL_UUID) MuteType.BY_NAME else requestedType
            if (type == MuteType.BY_NAME && cleanName.isEmpty()) return
            val entry = MuteEntry(targetId, cleanName, type, flags and 0xFFFFFFFFL)
            val updated = _muteList.value.filterNot {
                if (entry.type == MuteType.BY_NAME) {
                    it.type == MuteType.BY_NAME && it.name.equals(entry.name, ignoreCase = true)
                } else {
                    it.type != MuteType.BY_NAME && it.id == entry.id
                }
            } + entry
            muteListSyncedFromServer = true
            applyMuteEntries(updated, persistToCache = true)
            circuit!!.send(Messages.updateMuteListEntry(agentId, sessionId, entry.id, entry.name, entry.type.code, entry.flags))
            system("Muted ${cleanName.ifBlank { entry.id.toString() }}")
        }
    }

    /** Legacy name-only mute (`MuteType.BY_NAME`, null UUID). */
    fun muteByName(name: String) {
        with(session) {
            val clean = name.trim()
            if (clean.isEmpty()) return
            muteEntity(MuteListCodec.NULL_UUID, clean, isObject = false)
        }
    }

    /** Unblock / unmute a resident, object, or legacy name mute. */
    fun unmuteEntity(id: UUID, name: String = "") {
        with(session) {
            requireConnected()
            val existing = _muteList.value.firstOrNull {
                if (id == MuteListCodec.NULL_UUID) {
                    it.type == MuteType.BY_NAME && it.name.equals(name.trim(), ignoreCase = true)
                } else {
                    it.type != MuteType.BY_NAME && it.id == id
                }
            }
            val wireName = name.trim().ifEmpty { existing?.name ?: names[id].orEmpty() }
            val updated = _muteList.value.filterNot {
                if (id == MuteListCodec.NULL_UUID) {
                    it.type == MuteType.BY_NAME && it.name.equals(wireName, ignoreCase = true)
                } else {
                    it.type != MuteType.BY_NAME && it.id == id
                }
            }
            applyMuteEntries(updated, persistToCache = true)
            circuit!!.send(Messages.removeMuteListEntry(agentId, sessionId, id, wireName))
            system("Unmuted ${wireName.ifBlank { id.toString() }}")
        }
    }

    /** Toggle persistent Always Run preference on the simulator (SetAlwaysRun Low 88). */
    fun setAlwaysRun(enabled: Boolean) {
        with(session) {
            if (enabled && !rlva.canAlwaysRun()) {
                _notices.tryEmit(ViewerNotice.Error("Always Run is restricted by RLVa", typedReason = SessionNoticeReason.RlvaAlwaysRunRestricted))
                return
            }
            _alwaysRun.value = enabled
            syncSimulatorAlwaysRun()
        }
    }

    /**
     * Emit `SetAlwaysRun` only when the effective run flag (`userAlwaysRun || transientRunActive`)
     * transitions while connected, preventing packet spam on 96 ms movement refresh ticks.
     */
    fun syncSimulatorAlwaysRun() {
        with(session) {
            val effectiveRun = (_alwaysRun.value && rlva.canAlwaysRun()) || (transientRunActive && rlva.canTempRun())
            if (_state.value != ConnectionState.CONNECTED) return
            if (lastSentAlwaysRun == effectiveRun) return
            lastSentAlwaysRun = effectiveRun
            circuit?.send(Messages.setAlwaysRun(agentId, sessionId, effectiveRun))
        }
    }

    /**
     * Upload a PNG snapshot to the resident's Second Life Profile Feed at L$0 cost using the
     * three-step web profile S3 upload flow (OpenID cookie -> `snapshots/s3_upload_config` ->
     * multipart S3 POST -> HTTPS `Location` redirect publish).
     */
    suspend fun uploadSnapshotToProfileFeed(
        pngBytes: ByteArray,
        caption: String = "",
        includeLocation: Boolean = true,
    ): ProfileFeedUploadResult {
        with(session) {
            requireConnected()
            val creds = webProfileCredentials
                ?: throw java.io.IOException("Profile Feed is not available on this grid.")
            val simProfileUrl = (_gridCapabilityProfile.value.simulatorFeatures["OpenProfileURL"] as? String)
                ?.trim()
                ?.takeIf { it.startsWith("https://", ignoreCase = true) }
            val (result, updatedCookie) = WebProfileSnapshotClient.uploadSnapshot(
                http = http,
                credentials = creds,
                cachedCookie = webProfileCookie,
                pngBytes = pngBytes,
                caption = caption,
                includeLocation = includeLocation,
                webProfileBaseUrl = creds.webProfileUrl ?: simProfileUrl,
                endpointPolicy = endpointPolicy,
            )
            webProfileCookie = updatedCookie
            system("Posted snapshot to Profile Feed")
            return result
        }
    }

    /**
     * Send a JPEG snapshot as an in-world email postcard via the region's `SendPostcard`
     * capability (`LLPostcardUploadInfo`). Never logs recipient email addresses.
     */
    suspend fun sendSnapshotPostcard(
        jpegBytes: ByteArray,
        recipientEmail: String,
        senderName: String = session.selfName.orEmpty(),
        subject: String = "",
        message: String = "",
        globalPosition: Triple<Double, Double, Double>? = null,
    ) {
        with(session) {
            requireConnected()
            require(jpegBytes.isNotEmpty()) { "Encoded JPEG postcard payload is empty" }
            val cleanRecipient = recipientEmail.trim()
            require(EmailValidator.isValidEmail(cleanRecipient)) { "Enter a valid recipient email address." }
            val cap = _capabilities.value["SendPostcard"]?.takeIf { it.isNotBlank() }
                ?: throw java.io.IOException("Email postcards are not supported in this region.")
            val _ = endpointPolicy.requireHttpsOrLoopbackOrGridOptIn(cap)
            val _ = endpointPolicy.validateUrl(cap, allowUnresolvedHost = true)

            val resolvedGlobalPos = globalPosition ?: run {
                val reg = _region.value
                val pos = _agentPosition.value
                val originX = if (reg != null) (reg.handle ushr 32).toDouble() else 0.0
                val originY = if (reg != null) (reg.handle and 0xFFFFFFFFL).toDouble() else 0.0
                Triple(
                    originX + (pos?.x?.toDouble() ?: 128.0),
                    originY + (pos?.y?.toDouble() ?: 128.0),
                    pos?.z?.toDouble() ?: 25.0,
                )
            }
            val cleanSenderName = senderName.trim().ifEmpty { selfName.orEmpty().ifBlank { "Resident" } }.take(63)
            val cleanSubject = subject.trim().take(255)
            val cleanMessage = message.trim().take(1024)

            val reqMap = linkedMapOf<String, Any?>(
                "pos-global" to listOf(resolvedGlobalPos.first, resolvedGlobalPos.second, resolvedGlobalPos.third),
                "to" to cleanRecipient,
                "from" to "",
                "name" to cleanSenderName,
                "subject" to cleanSubject,
                "msg" to cleanMessage,
                "allow_publish" to false,
                "mature_publish" to false,
            )
            val step1 = http.post(
                url = cap,
                body = Llsd.toXml(reqMap).toByteArray(Charsets.UTF_8),
                contentType = "application/llsd+xml",
                headers = mapOf("Accept" to "application/llsd+xml"),
                timeoutMs = 30_000,
            )
            if (!step1.ok) {
                throw java.io.IOException("Postcard request failed (HTTP ${step1.status})")
            }
            val m1 = Llsd.parseXml(step1.body).asLlsdMap()
                ?: throw java.io.IOException("Malformed postcard upload response")
            val state = m1["state"]?.toString().orEmpty()
            val uploader = m1["uploader"]?.toString()?.trim().orEmpty()
            if ((state != "upload" && state != "complete") || uploader.isEmpty()) {
                val err = m1["error"].asLlsdMap()?.get("message")?.toString()?.takeIf { it.isNotBlank() }
                    ?: m1["message"]?.toString()?.takeIf { it.isNotBlank() }
                    ?: "Postcard request denied"
                throw java.io.IOException(err)
            }
            validateUploaderUrl(uploader)
            val step2 = http.post(
                url = uploader,
                body = jpegBytes,
                contentType = "application/octet-stream",
                headers = mapOf("Accept" to "application/llsd+xml"),
                timeoutMs = 60_000,
            )
            if (!step2.ok) {
                throw java.io.IOException("Postcard image upload failed (HTTP ${step2.status})")
            }
            val m2 = Llsd.parseXml(step2.body).asLlsdMap()
                ?: throw java.io.IOException("Malformed postcard completion response")
            val finalState = m2["state"]?.toString().orEmpty()
            if (finalState != "complete") {
                val err = m2["error"].asLlsdMap()?.get("message")?.toString()?.takeIf { it.isNotBlank() }
                    ?: m2["message"]?.toString()?.takeIf { it.isNotBlank() }
                    ?: "Postcard delivery failed"
                throw java.io.IOException(err)
            }
            system("Sent snapshot postcard")
        }
    }

    /**
     * Step 1 of Second Life's `NewFileAgentInventory` capability (with `MeshUploadFlag` fallback
     * for mesh uploads): POST asset metadata (and `asset_resources` for meshes) to obtain a
     * server-quoted `upload_price`, Land Impact weights, and one-time `uploader` URL without
     * transmitting step 2 bytes or deducting L$.
     */
    suspend fun requestAssetUploadQuote(
        assetType: String,
        inventoryType: String,
        assetTypeCode: Int,
        invTypeCode: Int,
        typeDefaultFolder: Int,
        name: String,
        description: String = "Uploaded from Linkpoint",
        expectedCost: Int? = null,
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
        assetResources: Map<String, Any?>? = null,
        groupMask: Int? = null,
        everyoneMask: Int? = null,
    ): AssetUploadQuote {
        with(session) {
            requireConnected()
            val uploadScope = currentUploadScope()
                ?: throw IllegalStateException("Upload quote requires an active session.")
            val cap = _capabilities.value["NewFileAgentInventory"]?.takeIf { it.isNotBlank() }
                ?: if (assetType == "mesh") {
                    _capabilities.value["MeshUploadFlag"]?.takeIf { it.isNotBlank() }
                } else {
                    null
                }
                ?: throw java.io.IOException("This region does not advertise NewFileAgentInventory")
            if (targetFolderId != null) {
                requireNotLibraryFolder(targetFolderId, "Cannot upload assets into the Library.", SessionNoticeReason.CannotCreateInLibrary(InventoryCreationKind.UPLOAD))
            }
            val targetFolder = targetFolderId
                ?: _inventory.value.personalSystemFolderId(typeDefaultFolder)
                ?: _inventory.value.rootId
                ?: Messages.NULL_UUID
            val cleanName = name.take(63)
            val cleanDesc = description.take(127)
            val categoryDefaults = defaultCreationPermissions().forUploadAssetType(assetType, inventoryType)
            val resolvedNextOwnerMask = nextOwnerMask ?: categoryDefaults.nextOwnerMask.toInt()
            val resolvedGroupMask = groupMask ?: categoryDefaults.groupMask.toInt()
            val resolvedEveryoneMask = everyoneMask ?: categoryDefaults.everyoneMask.toInt()
            val reqMap = linkedMapOf<String, Any?>(
                "asset_type" to assetType,
                "inventory_type" to inventoryType,
                "folder_id" to targetFolder,
                "name" to cleanName,
                "description" to cleanDesc,
                "everyone_mask" to resolvedEveryoneMask,
                "group_mask" to resolvedGroupMask,
                "next_owner_mask" to resolvedNextOwnerMask,
            )
            if (expectedCost != null) {
                reqMap["expected_upload_cost"] = expectedCost
            }
            if (assetResources != null) {
                reqMap["asset_resources"] = assetResources
            }
            val reqBody = Llsd.toXml(reqMap)
            if (currentUploadScope()?.id != uploadScope.id) {
                throw IllegalStateException("Upload session changed. Request a new quote.")
            }
            val step1 = http.post(cap, reqBody.toByteArray(), "application/llsd+xml", mapOf("Accept" to "application/llsd+xml"), 30_000)
            if (currentUploadScope()?.id != uploadScope.id) {
                throw IllegalStateException("Upload session changed. Request a new quote.")
            }
            if (!step1.ok) throw java.io.IOException("Upload quote request failed (HTTP ${step1.status})")
            val m1 = Llsd.parseXml(step1.body).asLlsdMap()
                ?: throw java.io.IOException("Malformed upload quote response")
            val state = m1["state"]?.toString().orEmpty()
            val uploader = m1["uploader"]?.toString()
            if ((state != "upload" && state != "complete") || uploader.isNullOrBlank()) {
                val err = m1["error"].asLlsdMap()?.get("message")?.toString()
                    ?: m1["message"]?.toString()?.takeIf { it.isNotBlank() }
                    ?: state.ifBlank { "Upload denied" }
                throw java.io.IOException(err)
            }
            validateUploaderUrl(uploader)
            val quotedPrice = (m1["upload_price"] as? Number)?.toInt()
                ?: (m1["upload_fee"] as? Number)?.toInt()
                ?: (m1["expected_upload_cost"] as? Number)?.toInt()
                ?: (expectedCost ?: 0)
            val resourceCost = (m1["resource_cost"] as? Number)?.toDouble()
            val downloadCost = (m1["mesh_streaming_cost"] as? Number)?.toDouble()
                ?: (m1["download_cost"] as? Number)?.toDouble()
                ?: (m1["streaming_cost"] as? Number)?.toDouble()
                ?: resourceCost
            val physicsCost = (m1["physics_cost"] as? Number)?.toDouble()
            val serverCost = (m1["simulation_cost"] as? Number)?.toDouble()
                ?: (m1["server_cost"] as? Number)?.toDouble()

            if (currentUploadScope()?.id != uploadScope.id) {
                throw IllegalStateException("Upload session changed. Request a new quote.")
            }
            return AssetUploadQuote(
                assetType = assetType,
                inventoryType = inventoryType,
                assetTypeCode = assetTypeCode,
                invTypeCode = invTypeCode,
                folderId = targetFolder,
                name = cleanName,
                description = cleanDesc,
                nextOwnerMask = resolvedNextOwnerMask,
                uploaderUrl = uploader,
                uploadPrice = quotedPrice.coerceAtLeast(0),
                state = state,
                resourceCost = resourceCost,
                downloadCost = downloadCost,
                physicsCost = physicsCost,
                serverCost = serverCost,
                uploadScopeId = uploadScope.id,
            )
        }
    }

    /**
     * Upload a `bodypart` or `clothing` `LLWearable` asset via UDP `CreateInventoryItem` +
     * `AssetUploadRequest` + acknowledged `UpdateInventoryItem`.
     */
    suspend fun uploadWearableAsset(
        name: String,
        wearable: LLWearable,
        description: String = wearable.description.ifBlank { "Uploaded from Linkpoint" },
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): UUID {
        with(session) {
            requireConnected()
            val wearableType = wearable.wearableType
            val isBodyPart = wearableType?.isBodyPart == true
            val wearableDefaults = defaultCreationPermissions().wearables
            val resolvedNextOwnerMask = nextOwnerMask?.let { it.toLong() and 0xFFFFFFFFL }
                ?: wearableDefaults.nextOwnerMask
            val (_, assetId, _) = persistWearableCopyViaUdp(
                wearableType = wearableType,
                wearableTypeCode = wearable.typeCode,
                isBodyPart = isBodyPart,
                wearable = wearable,
                name = name,
                description = description,
                targetFolderId = targetFolderId,
                nextOwnerMask = resolvedNextOwnerMask,
                groupMask = wearableDefaults.groupMask,
                everyoneMask = wearableDefaults.everyoneMask,
            )
            return assetId
        }
    }

    /**
     * Step 2 of `NewFileAgentInventory`: transmit encoded [payload] bytes to [quote.uploaderUrl],
     * validate completion state and returned UUIDs, optimistically insert `new_inventory_item`
     * into [_inventory], optionally reconcile the target folder via [fetchInventoryFolder] when
     * [syncFolder] is true, and optionally call [refreshBalance] when [refreshBalanceAfter] is
     * true so the resident's L$ balance reflects any fee charged. Throws
     * [UploadQuoteExpiredException] if the one-time uploader URL has expired (HTTP 404/410 or
     * expired-uploader simulator error).
     */
    suspend fun confirmAssetUpload(
        quote: AssetUploadQuote,
        payload: ByteArray,
        syncFolder: Boolean = true,
        refreshBalanceAfter: Boolean = true,
    ): AssetUploadResult {
        with(session) {
            requireConnected()
            require(payload.isNotEmpty()) { "Encoded asset payload is empty" }
            validateUploaderUrl(quote.uploaderUrl)
            val uploadScope = currentUploadScope()
            if (quote.uploadScopeId == null || uploadScope == null || quote.uploadScopeId != uploadScope.id) {
                throw IllegalStateException("Upload session changed. Request a new quote.")
            }
            val step2 = http.post(
                quote.uploaderUrl,
                payload,
                quote.uploadContentType,
                mapOf("Accept" to "application/llsd+xml"),
                60_000,
            )
            if (step2.status == 404 || step2.status == 410) {
                throw UploadQuoteExpiredException(
                    "Upload quote expired (HTTP ${step2.status}). Request a fresh quote and try again.",
                )
            }
            if (!step2.ok) throw java.io.IOException("Asset upload failed (HTTP ${step2.status})")
            val m2 = Llsd.parseXml(step2.body).asLlsdMap()
                ?: throw java.io.IOException("Malformed upload completion response")
            val state = m2["state"]?.toString().orEmpty()
            if (state != "complete") {
                val err = m2["error"].asLlsdMap()?.get("message")?.toString()?.takeIf { it.isNotBlank() }
                    ?: m2["message"]?.toString()?.takeIf { it.isNotBlank() }
                    ?: "Asset upload failed (${state.ifBlank { "incomplete" }})"
                if (err.contains("expired", ignoreCase = true) || err.contains("invalid uploader", ignoreCase = true)) {
                    throw UploadQuoteExpiredException(err)
                }
                throw java.io.IOException(err)
            }
            // A sentinel id in the completion reply names no minted asset/item:
            // a blank/invisible/BoM new_asset on a non-texture upload (or a BoM
            // sentinel on any upload) and any sentinel new_inventory_item are
            // masked like the null UUID, so the surviving real id is used and a
            // sentinel is never inserted into inventory or handed back as the
            // upload result. Blank/invisible stay real on texture uploads.
            val rawAssetId = parseNonNilLlsdUuid(m2["new_asset"])?.takeUnless {
                AvatarTextureSlots.isBomSentinel(it) ||
                    (quote.assetType != "texture" && isSentinelTextAssetId(it))
            }
            val rawItemId = parseReadableTextAssetId(m2["new_inventory_item"])
            if (rawAssetId == null && rawItemId == null) {
                val err = m2["error"].asLlsdMap()?.get("message")?.toString()?.takeIf { it.isNotBlank() }
                    ?: "Asset upload completed without returning an asset or inventory item ID"
                throw java.io.IOException(err)
            }
            val resolvedAssetId = rawAssetId ?: rawItemId!!
            val resolvedItemId = rawItemId ?: rawAssetId!!
            // The server has committed the upload. Return its receipt even if the resident
            // switched sessions while awaiting HTTP; never publish it into a newer inventory.
            val result = AssetUploadResult(
                assetId = resolvedAssetId,
                inventoryItemId = resolvedItemId,
                folderId = quote.folderId,
                uploadPrice = quote.uploadPrice,
            )
            if (!isAssetUploadQuoteCurrent(quote)) return result

            if (quote.folderId != Messages.NULL_UUID) {
                val createdItem = InventoryItem(
                    id = resolvedItemId,
                    parentId = quote.folderId,
                    name = quote.name,
                    assetType = quote.assetTypeCode,
                    invType = quote.invTypeCode,
                    description = quote.description,
                    assetId = resolvedAssetId,
                    creatorId = uploadScope.identity.agentId,
                    ownerId = uploadScope.identity.agentId,
                    nextOwnerMask = quote.nextOwnerMask.toLong() and 0xFFFFFFFFL,
                    creationDate = (System.currentTimeMillis() / 1000L).toInt(),
                )
                updateInventoryState { st, index ->
                    if (!isAssetUploadQuoteCurrent(quote)) return@updateInventoryState st
                    val existing = st.items[quote.folderId].orEmpty().filterNot { it.id == resolvedItemId }
                    index[resolvedItemId] = quote.folderId
                    st.copy(items = st.items + (quote.folderId to (existing + createdItem)))
                }
                if (syncFolder && isAssetUploadQuoteCurrent(quote)) {
                    try {
                        fetchInventoryFolder(quote.folderId)
                    } catch (_: CancellationException) {
                        return result
                    } catch (_: Exception) {
                        // Keep the optimistic inventory entry if the follow-up folder sync transiently fails.
                    }
                }
            }
            if (refreshBalanceAfter && isAssetUploadQuoteCurrent(quote)) {
                try {
                    refreshBalance()
                } catch (_: CancellationException) {
                    return result
                } catch (_: Exception) {
                    // Do not fail a completed upload if the follow-up balance refresh fails.
                }
            }
            if (isAssetUploadQuoteCurrent(quote)) {
                system("Uploaded ${quote.assetType} \"${quote.name}\"")
            }
            return result
        }
    }

    /** Convenience wrapper for [confirmAssetUpload] returning only the created asset UUID. */
    suspend fun completeAssetUpload(
        quote: AssetUploadQuote,
        payload: ByteArray,
    ): UUID = with(session) {
        confirmAssetUpload(quote, payload).assetId
    }

    /** Request a server fee quote for a JPEG2000 (`.j2c`) texture upload. */
    suspend fun requestTextureUploadQuote(
        name: String,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote = with(session) {
        requestAssetUploadQuote(
            assetType = "texture",
            inventoryType = "texture",
            assetTypeCode = 0,
            invTypeCode = 0,
            typeDefaultFolder = 0,
            name = name,
            description = description,
            targetFolderId = targetFolderId,
            nextOwnerMask = nextOwnerMask,
        )
    }

    /**
     * Request a server fee quote for a JPEG2000 (`.j2c`) snapshot upload targeting the resident's
     * Photo Album folder (`typeDefault = 15`) with `inventory_type = "snapshot"` (`invTypeCode = 15`).
     */
    suspend fun requestSnapshotUploadQuote(
        name: String,
        description: String = "Snapshot from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote = with(session) {
        requestAssetUploadQuote(
            assetType = "texture",
            inventoryType = "snapshot",
            assetTypeCode = 0,
            invTypeCode = 15,
            typeDefaultFolder = 15,
            name = name,
            description = description,
            targetFolderId = targetFolderId,
            nextOwnerMask = nextOwnerMask,
        )
    }

    /**
     * Request a server fee quote and Land Impact calculation for a multi-LOD 3D mesh upload.
     * Sends `inventory_type = "object"`, Objects folder (`6`), and `asset_resources` per
     * Official Viewer `llmeshrepository.cpp`.
     */
    suspend fun requestMeshUploadQuote(
        name: String,
        assetResources: Map<String, Any?>,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote = with(session) {
        requestAssetUploadQuote(
            assetType = "mesh",
            inventoryType = "object",
            assetTypeCode = 6,
            invTypeCode = 6,
            typeDefaultFolder = 6,
            name = name,
            description = description,
            targetFolderId = targetFolderId,
            nextOwnerMask = nextOwnerMask,
            assetResources = assetResources,
        )
    }

    private fun buildDefaultMeshAssetResources(
        name: String,
        llMeshBytes: ByteArray,
    ): Map<String, Any?> = linkedMapOf(
        "metric" to "MUT_Unspecified",
        "mesh_list" to listOf(llMeshBytes),
        "texture_list" to emptyList<ByteArray>(),
        "instance_list" to listOf(
            linkedMapOf(
                "mesh" to 0,
                "mesh_name" to name.take(63),
                "position" to listOf(0.0, 0.0, 0.0),
                "rotation" to listOf(0.0, 0.0, 0.0, 1.0),
                "scale" to listOf(1.0, 1.0, 1.0),
                "physics_shape_type" to 2,
            ),
        ),
    )

    /** Convenience overload for requesting a mesh upload quote directly from encoded LLMesh bytes. */
    suspend fun requestMeshUploadQuote(
        name: String,
        llMeshBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote {
        with(session) {
            return requestMeshUploadQuote(
                name = name,
                assetResources = buildDefaultMeshAssetResources(name, llMeshBytes),
                description = description,
                targetFolderId = targetFolderId,
                nextOwnerMask = nextOwnerMask,
            )
        }
    }

    /** Request a server fee quote for an Ogg Vorbis sound upload. */
    suspend fun requestSoundUploadQuote(
        name: String,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote = with(session) {
        requestAssetUploadQuote(
            assetType = "sound",
            inventoryType = "sound",
            assetTypeCode = 1,
            invTypeCode = 1,
            typeDefaultFolder = 1,
            name = name,
            description = description,
            targetFolderId = targetFolderId,
            nextOwnerMask = nextOwnerMask,
        )
    }

    /** Request a server fee quote for a binary `.anim` animation upload. */
    suspend fun requestAnimationUploadQuote(
        name: String,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote = with(session) {
        requestAssetUploadQuote(
            assetType = "animation",
            inventoryType = "animation",
            assetTypeCode = 20,
            invTypeCode = 19,
            typeDefaultFolder = 20,
            name = name,
            description = description,
            targetFolderId = targetFolderId,
            nextOwnerMask = nextOwnerMask,
        )
    }

    /** Request a server fee quote for a glTF 2.0 PBR material (`AT_MATERIAL = 57`) upload. */
    suspend fun requestMaterialUploadQuote(
        name: String,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote = with(session) {
        requestAssetUploadQuote(
            assetType = "material",
            inventoryType = "material",
            assetTypeCode = 57,
            invTypeCode = 26,
            typeDefaultFolder = 57,
            name = name,
            description = description,
            expectedCost = 0,
            targetFolderId = targetFolderId,
            nextOwnerMask = nextOwnerMask,
        )
    }

    /** Request a server fee quote for a plain-text notecard (`typeDefault = 7`) upload. */
    suspend fun requestNotecardUploadQuote(
        name: String,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote = with(session) {
        requestAssetUploadQuote(
            assetType = "notecard",
            inventoryType = "notecard",
            assetTypeCode = 7,
            invTypeCode = 7,
            typeDefaultFolder = 7,
            name = name,
            description = description,
            expectedCost = 0,
            targetFolderId = targetFolderId,
            nextOwnerMask = nextOwnerMask,
        )
    }

    /** Request a server fee quote for an LSL script (`typeDefault = 10`) upload. */
    suspend fun requestScriptUploadQuote(
        name: String,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote = with(session) {
        requestAssetUploadQuote(
            assetType = "lsltext",
            inventoryType = "script",
            assetTypeCode = 10,
            invTypeCode = 10,
            typeDefaultFolder = 10,
            name = name,
            description = description,
            expectedCost = 0,
            targetFolderId = targetFolderId,
            nextOwnerMask = nextOwnerMask,
        )
    }

    /**
     * Upload a texture asset via the region's `NewFileAgentInventory` capability.
     * Interactive UI flows should prefer [requestTextureUploadQuote] + [confirmAssetUpload].
     */
    suspend fun uploadTexture(
        name: String,
        imageBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
        quote: AssetUploadQuote? = null,
    ): UploadedAssetResult {
        with(session) {
            val activeQuote = quote ?: requestTextureUploadQuote(name, description, targetFolderId, nextOwnerMask)
            val res = confirmAssetUpload(activeQuote, imageBytes)
            return UploadedAssetResult(res.assetId, res.inventoryItemId, res.folderId)
        }
    }

    /**
     * Upload a 3D mesh asset (`.llmesh` binary) via `NewFileAgentInventory` into the `Objects`
     * folder (`typeDefault == 6`). Interactive UI flows should prefer [requestMeshUploadQuote] +
     * [confirmAssetUpload].
     */
    suspend fun uploadMeshModel(
        name: String,
        llMeshBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
        quote: AssetUploadQuote? = null,
        assetResources: Map<String, Any?>? = null,
    ): UploadedAssetResult {
        with(session) {
            val effectiveResources = assetResources ?: buildDefaultMeshAssetResources(name, llMeshBytes)
            val activeQuote = quote ?: requestMeshUploadQuote(
                name = name,
                assetResources = effectiveResources,
                description = description,
                targetFolderId = targetFolderId,
                nextOwnerMask = nextOwnerMask,
            )
            val step2Payload = Llsd.toXml(effectiveResources).toByteArray(Charsets.UTF_8)
            val res = confirmAssetUpload(activeQuote, step2Payload)
            return UploadedAssetResult(res.assetId, res.inventoryItemId, res.folderId)
        }
    }

    /** Upload a validated 44.1 kHz Ogg Vorbis sound asset (`asset_type = sound`) via `NewFileAgentInventory`. */
    suspend fun uploadSoundAsset(
        name: String,
        wavBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
        quote: AssetUploadQuote? = null,
    ): UploadedAssetResult {
        with(session) {
            val info = try {
                OggInfo.parse(wavBytes)
            } catch (e: IllegalArgumentException) {
                throw IllegalArgumentException(
                    "Sound upload requires validated 44.1 kHz Ogg Vorbis (.ogg) audio (${e.message ?: "invalid header"}).",
                    e,
                )
            }
            require(info.sampleRate == 44_100) {
                "Sound sample rate is ${info.sampleRate} Hz; Second Life requires 44,100 Hz Ogg Vorbis audio."
            }
            require(info.totalSamples > 0L) {
                "Ogg Vorbis sound clip has zero duration."
            }
            require(info.durationSeconds <= 30.05f) {
                "Sound clip is %.1fs; Second Life limits sound uploads to 30 seconds.".format(info.durationSeconds)
            }
            val activeQuote = quote ?: requestSoundUploadQuote(name, description, targetFolderId, nextOwnerMask)
            val res = confirmAssetUpload(activeQuote, wavBytes)
            return UploadedAssetResult(res.assetId, res.inventoryItemId, res.folderId)
        }
    }

    /** Upload a `.bvh` (compiled to SL `.anim` v1.0) or binary `.anim` asset (`asset_type = animation`) via `NewFileAgentInventory`. */
    suspend fun uploadAnimationAsset(
        name: String,
        animBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
        quote: AssetUploadQuote? = null,
    ): UploadedAssetResult {
        with(session) {
            val preparedPayload = BvhToAnimCompiler.prepareForUpload(animBytes)
            val activeQuote = quote ?: requestAnimationUploadQuote(name, description, targetFolderId, nextOwnerMask)
            val res = confirmAssetUpload(activeQuote, preparedPayload)
            return UploadedAssetResult(res.assetId, res.inventoryItemId, res.folderId)
        }
    }

    /** Upload a glTF 2.0 PBR material asset (`asset_type = material`, AT_MATERIAL = 57) via `NewFileAgentInventory`. */
    suspend fun uploadMaterialAsset(
        name: String,
        gltfMaterialBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
        quote: AssetUploadQuote? = null,
    ): UploadedAssetResult {
        with(session) {
            val activeQuote = quote ?: requestMaterialUploadQuote(name, description, targetFolderId, nextOwnerMask)
            val res = confirmAssetUpload(activeQuote, gltfMaterialBytes)
            return UploadedAssetResult(res.assetId, res.inventoryItemId, res.folderId)
        }
    }

    /** Upload a plain-text or Linden-formatted notecard asset (`asset_type = notecard`, typeDefault = 7) via `NewFileAgentInventory`. */
    suspend fun uploadNotecardAsset(
        name: String,
        notecardBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
        quote: AssetUploadQuote? = null,
    ): UploadedAssetResult {
        with(session) {
            val preparedPayload = NotecardParser.ensureLindenNotecard(notecardBytes)
            val activeQuote = quote ?: requestNotecardUploadQuote(name, description, targetFolderId, nextOwnerMask)
            val res = confirmAssetUpload(activeQuote, preparedPayload)
            return UploadedAssetResult(res.assetId, res.inventoryItemId, res.folderId)
        }
    }

    /** Upload an LSL script source asset (`asset_type = lsltext`, typeDefault = 10) via `NewFileAgentInventory`. */
    suspend fun uploadScriptAsset(
        name: String,
        scriptBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
        quote: AssetUploadQuote? = null,
    ): UploadedAssetResult {
        with(session) {
            val activeQuote = quote ?: requestScriptUploadQuote(name, description, targetFolderId, nextOwnerMask)
            val res = confirmAssetUpload(activeQuote, scriptBytes)
            return UploadedAssetResult(res.assetId, res.inventoryItemId, res.folderId)
        }
    }

    /** Save an EEP settings XML asset (`asset_type = settings`) to inventory via `NewFileAgentInventory`. */
    suspend fun saveSettingsAsset(
        name: String,
        settingsXml: String,
        targetFolderId: UUID? = null,
    ): UploadedAssetResult {
        with(session) {
            val quote = requestAssetUploadQuote(
                assetType = "settings",
                inventoryType = "settings",
                assetTypeCode = 56,
                invTypeCode = 25,
                typeDefaultFolder = 56,
                name = name,
                description = "EEP Environment Settings",
                expectedCost = 0,
                targetFolderId = targetFolderId,
            )
            val res = confirmAssetUpload(quote, settingsXml.toByteArray(Charsets.UTF_8))
            return UploadedAssetResult(res.assetId, res.inventoryItemId, res.folderId)
        }
    }

    /**
     * Preview a 4-keyframe or custom day cycle locally at [scrubFraction] (`0.0..1.0`) without
     * mutating region/parcel environment on the grid. Installs the sampled sky/water as the local
     * fixed environment so [environment] reflects `isFixed == true` until [clearFixedEnvironment].
     */
    fun setPreviewDayCycle(dayCycle: Map<String, Any?>, dayLength: Double = 14400.0, scrubFraction: Double = 0.5) {
        with(session) {
            val payload = EnvironmentSerializer.extEnvironmentPayload(dayCycle, dayLength = dayLength, dayOffset = 0.0)
            val parsed = RegionEnvironment.fromLlsd(payload)
            val sample = parsed?.sample(scrubFraction.coerceIn(0.0, 1.0) * dayLength)
            if (sample != null) {
                setFixedEnvironment(sample.sky, sample.water, null)
            }
        }
    }

    /**
     * Push an EEP environment (single-frame or full day cycle) to the current parcel or region
     * via HTTP `PUT` to the `ExtEnvironment` capability.
     */
    suspend fun applyEnvironmentToGrid(
        sky: Sky,
        water: Water,
        parcelLocalId: Int? = null,
        dayLength: Double = 14400.0,
        dayCycleOverride: Map<String, Any?>? = null,
        dayOffset: Double = 0.0,
    ) {
        with(session) {
            requireConnected()
            val cap = _capabilities.value["ExtEnvironment"]
                ?: throw java.io.IOException("This region does not advertise ExtEnvironment")
            // The cap URL is region-advertised: never PUT the payload (or the cap
            // path itself) over cleartext to a remote host. Loopback OpenSim caps
            // stay usable.
            endpointPolicy.requireHttpsOrLoopbackOrGridOptIn(cap)
            val targetUrl = ParcelEnvironment.environmentUrl(cap, parcelLocalId)
            val dayCycle = dayCycleOverride ?: EnvironmentSerializer.singleFrameDayCycle(sky, water)
            val payload = EnvironmentSerializer.extEnvironmentPayload(dayCycle, dayLength = dayLength, dayOffset = dayOffset)
            val xmlBytes = EnvironmentSerializer.toSettingsAssetXml(payload).toByteArray(Charsets.UTF_8)
            val resp = http.put(targetUrl, xmlBytes, "application/llsd+xml", mapOf("Accept" to "application/llsd+xml"), 30_000)
            if (!resp.ok) throw java.io.IOException("ExtEnvironment update failed (HTTP ${resp.status})")
            RegionEnvironment.fromLlsd(payload)?.let { updated ->
                regionEnvironment = updated
                localEnvironment = null
                _environmentSelection.value = EnvironmentSelection.REGION
                _fixedSkyAssetId.value = null
                _environment.value = updated
            }
            system(if (parcelLocalId != null) "Applied EEP environment to parcel" else "Applied EEP environment to region")
        }
    }

    /**
     * Fetch and apply an inventory EEP Settings asset (`AssetType = 56`) locally:
     * - Sky assets preserve the currently active Water.
     * - Water assets preserve the currently active Sky.
     * - Day Cycle assets install a local animated [RegionEnvironment] carrying [assetId].
     *
     * Respects RLVa environment locks (`rlva.canSetEnvironment()`); returns `null` when restricted.
     */
    suspend fun applySettingsAssetLocally(assetId: UUID): ParsedEnvironmentSettings? {
        with(session) {
            if (!rlva.canSetEnvironment()) {
                _notices.tryEmit(ViewerNotice.Error("Environment changes are restricted by RLVa", typedReason = SessionNoticeReason.RlvaEnvironmentRestricted))
                return null
            }
            val parsed = settingsAssets.fetch(assetId)
            if (!rlva.canSetEnvironment()) {
                _notices.tryEmit(ViewerNotice.Error("Environment changes are restricted by RLVa", typedReason = SessionNoticeReason.RlvaEnvironmentRestricted))
                return null
            }
            val currentSample = _environment.value.sample(System.currentTimeMillis() / 1000.0)
            when (parsed) {
                is ParsedEnvironmentSettings.SkySettings -> {
                    setFixedEnvironment(parsed.sky, currentSample.water, assetId)
                }

                is ParsedEnvironmentSettings.WaterSettings -> {
                    setFixedEnvironment(currentSample.sky, parsed.water, assetId)
                }

                is ParsedEnvironmentSettings.DayCycleSettings -> {
                    val localDay = RegionEnvironment(
                        cycle = parsed.dayCycle,
                        dayLength = parsed.dayLength,
                        dayOffset = parsed.dayOffset,
                        fixed = null,
                        fixedAssetId = assetId,
                    )
                    localEnvironment = localDay
                    _environmentSelection.value = EnvironmentSelection.LOCAL
                    _fixedSkyAssetId.value = assetId
                    _environment.value = localDay
                }
            }
            return parsed
        }
    }

    /**
     * Fetch and push an inventory EEP Settings asset (`AssetType = 56`) to the current parcel
     * (when [parcelLocalId] is non-null) or region via HTTP `PUT` to `ExtEnvironment`.
     */
    suspend fun applySettingsAssetToGrid(
        assetId: UUID,
        parcelLocalId: Int? = null,
    ): ParsedEnvironmentSettings {
        with(session) {
            requireConnected()
            val parsed = settingsAssets.fetch(assetId)
            val currentSample = _environment.value.sample(System.currentTimeMillis() / 1000.0)
            when (parsed) {
                is ParsedEnvironmentSettings.SkySettings -> {
                    applyEnvironmentToGrid(
                        sky = parsed.sky,
                        water = currentSample.water,
                        parcelLocalId = parcelLocalId,
                    )
                }

                is ParsedEnvironmentSettings.WaterSettings -> {
                    applyEnvironmentToGrid(
                        sky = currentSample.sky,
                        water = parsed.water,
                        parcelLocalId = parcelLocalId,
                    )
                }

                is ParsedEnvironmentSettings.DayCycleSettings -> {
                    applyEnvironmentToGrid(
                        sky = currentSample.sky,
                        water = currentSample.water,
                        parcelLocalId = parcelLocalId,
                        dayLength = parsed.dayLength,
                        dayCycleOverride = parsed.dayCycle,
                        dayOffset = parsed.dayOffset,
                    )
                }
            }
            return parsed
        }
    }
}
