package app.linkpoint.viewer

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.MuteListCodec
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.viewer.BackgroundNotificationManager.Companion.dialogAlertKey
import app.linkpoint.viewer.BackgroundNotificationManager.Companion.experiencePermissionAlertKey
import app.linkpoint.viewer.BackgroundNotificationManager.Companion.formatDialogLine
import app.linkpoint.viewer.BackgroundNotificationManager.Companion.formatExperiencePermissionLine
import app.linkpoint.viewer.BackgroundNotificationManager.Companion.formatNotificationRecordLine
import app.linkpoint.viewer.BackgroundNotificationManager.Companion.formatOfferLine
import app.linkpoint.viewer.BackgroundNotificationManager.Companion.formatPermissionLine
import app.linkpoint.viewer.BackgroundNotificationManager.Companion.formatScriptTeleportRequestLine
import app.linkpoint.viewer.BackgroundNotificationManager.Companion.offerAlertKey
import app.linkpoint.viewer.BackgroundNotificationManager.Companion.permissionAlertKey
import app.linkpoint.viewer.BackgroundNotificationManager.Companion.recordAlertKey
import app.linkpoint.viewer.data.*
import kotlinx.coroutines.launch
import java.util.UUID

internal fun BackgroundNotificationManager.observeChat() {
    scope.launch {
        var lastChatId = -1L
        var firstEmission = true
        chatFlow.collect { entries ->
            if (firstEmission) {
                firstEmission = false
                entries.latestLiveChatId()?.let { lastChatId = it }
                return@collect
            }
            if (entries.isEmpty()) {
                lastChatId = -1L
                return@collect
            }
            val restoredMaxChatId = reconnectRestoreWatermarkFlow.value.maxChatId
            if (restoredMaxChatId > lastChatId) {
                lastChatId = restoredMaxChatId
            }
            lastChatId = entries.forEachNewLiveChatEntry(lastChatId) { entry ->
                onIncomingChatEntry(entry)
            }
        }
    }
}

internal fun BackgroundNotificationManager.observeConferenceChat() {
    scope.launch {
        val lastIdsByConference = HashMap<UUID, Long>()
        var firstEmission = true
        conferenceChatFlow.collect { byConference ->
            if (firstEmission) {
                firstEmission = false
                for ((sid, list) in byConference) {
                    list.latestConferenceChatId()?.let { lastIdsByConference[sid] = it }
                }
                return@collect
            }
            if (byConference.isEmpty()) {
                lastIdsByConference.clear()
                return@collect
            }
            val restoredMaxIds = reconnectRestoreWatermarkFlow.value.maxConferenceChatIds
            lastIdsByConference.keys.retainAll(byConference.keys)
            for ((sid, list) in byConference) {
                if (list.isEmpty()) {
                    lastIdsByConference.remove(sid)
                    continue
                }
                val lastId = maxOf(lastIdsByConference[sid] ?: -1L, restoredMaxIds[sid] ?: -1L)
                var title: String? = null
                lastIdsByConference[sid] = list.forEachNewConferenceChatEntry(lastId) { entry ->
                    val resolvedTitle = title ?: (
                        session.conferenceSessions.value[sid]?.title ?: stringsProvider().fallbackConference
                        ).also { title = it }
                    onIncomingConferenceMessage(sid, resolvedTitle, entry)
                }
            }
        }
    }
}

internal fun BackgroundNotificationManager.observeGroupChat() {
    scope.launch {
        val lastIdsByGroup = HashMap<UUID, Long>()
        var firstEmission = true
        groupChatFlow.collect { byGroup ->
            if (firstEmission) {
                firstEmission = false
                for ((gid, list) in byGroup) {
                    list.latestLiveGroupChatId()?.let { lastIdsByGroup[gid] = it }
                }
                return@collect
            }
            if (byGroup.isEmpty()) {
                lastIdsByGroup.clear()
                return@collect
            }
            val restoredMaxIds = reconnectRestoreWatermarkFlow.value.maxGroupChatIds
            lastIdsByGroup.keys.retainAll(byGroup.keys)
            for ((gid, list) in byGroup) {
                if (list.latestLiveGroupChatId() == null) {
                    lastIdsByGroup.remove(gid)
                    continue
                }
                val lastId = maxOf(lastIdsByGroup[gid] ?: -1L, restoredMaxIds[gid] ?: -1L)
                var groupName: String? = null
                lastIdsByGroup[gid] = list.forEachNewLiveGroupChatEntry(lastId) { entry ->
                    val resolvedGroupName = groupName ?: (
                        session.groups.value.firstOrNull { it.id == gid }?.name ?: stringsProvider().fallbackGroup
                        ).also { groupName = it }
                    onIncomingGroupMessage(gid, resolvedGroupName, entry)
                }
            }
        }
    }
}

internal fun BackgroundNotificationManager.observeGroupNotices() {
    scope.launch {
        val seenNoticeIds = HashSet<UUID>()
        var firstEmission = true
        groupNoticesFlow.collect { notices ->
            if (notices.isEmpty()) {
                seenNoticeIds.clear()
                firstEmission = false
                return@collect
            }
            if (firstEmission) {
                firstEmission = false
                for (notice in notices) seenNoticeIds.add(notice.id)
                return@collect
            }
            val restoredNoticeIds = reconnectRestoreWatermarkFlow.value.restoredNoticeIds
            if (restoredNoticeIds.isNotEmpty()) {
                val _ = seenNoticeIds.addAll(restoredNoticeIds)
            }
            for (notice in notices) {
                if (!seenNoticeIds.add(notice.id)) continue
                onIncomingGroupNotice(notice)
            }
        }
    }
}

internal fun BackgroundNotificationManager.observeOffers() {
    scope.launch {
        var activeKeys = emptySet<String>()
        var firstEmission = true
        offersFlow.collect { offers ->
            val currentByKey = offers.associateBy { offerAlertKey(it) }
            if (firstEmission) {
                firstEmission = false
                activeKeys = currentByKey.keys
                val _ = synchronized(seenWorldAlertKeys) { seenWorldAlertKeys.addAll(activeKeys) }
                return@collect
            }
            val removed = activeKeys - currentByKey.keys
            for (key in removed) onWorldAlertResolved(key)
            val added = currentByKey.keys - activeKeys
            val strings = stringsProvider()
            for (key in added) {
                val offer = currentByKey[key] ?: continue
                val line = formatOfferLine(
                    offer = offer,
                    strings = strings,
                    canShowNames = canShowNames(),
                    canShowLocation = canShowLocation(),
                )
                when (AlertEventClassifier.classifyOffer(offer).backgroundChannel) {
                    AlertBackgroundChannel.INVENTORY_OFFERS -> onNewInventoryOffer(key, line)
                    else -> onNewWorldAlert(key, line)
                }
            }
            activeKeys = currentByKey.keys
        }
    }
}

internal fun BackgroundNotificationManager.observeDialogs() {
    scope.launch {
        var activeKeys = emptySet<String>()
        var firstEmission = true
        session.dialogs.collect { dialogs ->
            val currentByKey = dialogs.associateBy { dialogAlertKey(it) }
            if (firstEmission) {
                firstEmission = false
                activeKeys = currentByKey.keys
                synchronized(seenWorldAlertKeys) { seenWorldAlertKeys.addAll(activeKeys) }
                return@collect
            }
            val removed = activeKeys - currentByKey.keys
            for (key in removed) onWorldAlertResolved(key)
            val added = currentByKey.keys - activeKeys
            val strings = stringsProvider()
            for (key in added) {
                val dialog = currentByKey[key] ?: continue
                when (AlertEventClassifier.classifyDialog(dialog).backgroundChannel) {
                    AlertBackgroundChannel.INVENTORY_OFFERS -> onNewInventoryOffer(key, formatDialogLine(dialog, strings), dialog.receivedAt)
                    else -> onNewWorldAlert(key, formatDialogLine(dialog, strings), dialog.receivedAt)
                }
            }
            activeKeys = currentByKey.keys
        }
    }
}

internal fun BackgroundNotificationManager.observeScriptPermissions() {
    scope.launch {
        var activeKeys = emptySet<String>()
        var firstEmission = true
        session.scriptPermissions.collect { prompts ->
            val currentByKey = prompts.associateBy { permissionAlertKey(it) }
            if (firstEmission) {
                firstEmission = false
                activeKeys = currentByKey.keys
                synchronized(seenWorldAlertKeys) { seenWorldAlertKeys.addAll(activeKeys) }
                return@collect
            }
            val removed = activeKeys - currentByKey.keys
            for (key in removed) onWorldAlertResolved(key)
            val added = currentByKey.keys - activeKeys
            val strings = stringsProvider()
            for (key in added) {
                val prompt = currentByKey[key] ?: continue
                when (AlertEventClassifier.classifyScriptPermission(prompt).backgroundChannel) {
                    AlertBackgroundChannel.INVENTORY_OFFERS -> onNewInventoryOffer(key, formatPermissionLine(prompt, strings), prompt.receivedAt)
                    else -> onNewWorldAlert(key, formatPermissionLine(prompt, strings), prompt.receivedAt)
                }
            }
            activeKeys = currentByKey.keys
        }
    }
}

internal fun BackgroundNotificationManager.observeExperiencePermissions() {
    val _ = scope.launch {
        var activeKeys = emptySet<String>()
        var firstEmission = true
        experiencePermissionsFlow.collect { prompts ->
            val currentByKey = prompts.associateBy { experiencePermissionAlertKey(it) }
            if (firstEmission) {
                firstEmission = false
                activeKeys = currentByKey.keys
                val _ = synchronized(seenWorldAlertKeys) { seenWorldAlertKeys.addAll(activeKeys) }
                return@collect
            }
            val removed = activeKeys - currentByKey.keys
            for (key in removed) onWorldAlertResolved(key)
            val added = currentByKey.keys - activeKeys
            val strings = stringsProvider()
            for (key in added) {
                val prompt = currentByKey[key] ?: continue
                when (AlertEventClassifier.classifyExperiencePermission(prompt).backgroundChannel) {
                    AlertBackgroundChannel.INVENTORY_OFFERS ->
                        onNewInventoryOffer(key, formatExperiencePermissionLine(prompt, strings), prompt.receivedAt)

                    else ->
                        onNewWorldAlert(key, formatExperiencePermissionLine(prompt, strings), prompt.receivedAt)
                }
            }
            activeKeys = currentByKey.keys
        }
    }
}

internal fun BackgroundNotificationManager.observeScriptTeleportRequests() {
    scope.launch {
        var sequence = 0L
        scriptTeleportRequestsFlow.collect { request ->
            val key = "script_tp:${++sequence}:${request.objectName}:${request.simName}:${request.x}:${request.y}:${request.z}"
            val strings = stringsProvider()
            val line = formatScriptTeleportRequestLine(request, strings, canShowLocation = canShowLocation())
            when (AlertEventClassifier.classifyScriptTeleportRequest(request).backgroundChannel) {
                AlertBackgroundChannel.INVENTORY_OFFERS -> onNewInventoryOffer(key, line, clock())
                else -> onNewWorldAlert(key, line, clock())
            }
        }
    }
}

internal fun BackgroundNotificationManager.observeNotifications() {
    scope.launch {
        var activeUnreadKeys = emptySet<String>()
        var firstEmission = true
        session.notifications.collect { records ->
            val unreadByKey = records
                .filter {
                    it.status == NotificationStatus.UNREAD &&
                        it.kind != NotificationKind.MISSED_VOICE_CALL &&
                        it.kind != NotificationKind.GROUP_NOTICE &&
                        it.kind != NotificationKind.FRIEND_PRESENCE &&
                        it.kind != NotificationKind.OFFER
                }
                .associateBy { recordAlertKey(it) }
            if (firstEmission) {
                firstEmission = false
                activeUnreadKeys = unreadByKey.keys
                synchronized(seenWorldAlertKeys) { seenWorldAlertKeys.addAll(activeUnreadKeys) }
                return@collect
            }
            val resolved = activeUnreadKeys - unreadByKey.keys
            for (key in resolved) onWorldAlertResolved(key)
            val added = unreadByKey.keys - activeUnreadKeys
            val strings = stringsProvider()
            for (key in added) {
                val record = unreadByKey[key] ?: continue
                val rawSenderId = record.senderId?.trim().orEmpty()
                val senderName = record.senderName.orEmpty().trim()
                if (rawSenderId.isNotEmpty() || senderName.isNotEmpty()) {
                    val parsedSenderId = rawSenderId.takeIf { it.isNotEmpty() }?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                    val exemptLinden = !record.senderIsObject && MuteListCodec.isLinden(senderName)
                    val muted = !exemptLinden && (
                        session.isMuted(parsedSenderId, senderName) ||
                            (parsedSenderId != null && parsedSenderId in mutedIdsProvider())
                        )
                    if (muted) continue
                }
                onNewWorldAlert(
                    key,
                    formatNotificationRecordLine(
                        record = record,
                        strings = strings,
                        canShowNames = canShowNames(),
                        canShowLocation = canShowLocation(),
                    ),
                    record.timestampMs,
                )
            }
            activeUnreadKeys = unreadByKey.keys
        }
    }
}

internal fun BackgroundNotificationManager.observeLogoutForTrackedReplies() {
    scope.launch {
        sessionStateFlow.collect { state ->
            when (state) {
                ConnectionState.LOGGING_OUT -> {
                    clearTrackedDirectReplies()
                    clearPrimaryPendingGroupDigests()
                }

                ConnectionState.CONNECTED -> {
                    flushPendingGroupDigests()
                }

                ConnectionState.DISCONNECTED,
                ConnectionState.CONNECTING,
                ConnectionState.RECONNECTING,
                -> Unit
            }
        }
    }
}
