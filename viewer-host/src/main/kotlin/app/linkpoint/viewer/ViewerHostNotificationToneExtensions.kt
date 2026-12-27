package app.linkpoint.viewer

import android.media.RingtoneManager
import android.provider.Settings
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.appUpdatesToneUri
import app.linkpoint.viewer.data.dndOverrideLostChannelIds
import app.linkpoint.viewer.data.incomingVoiceCallRingtoneUri
import app.linkpoint.viewer.data.missedVoiceCallToneUri
import app.linkpoint.viewer.data.notificationChannelRevision
import app.linkpoint.viewer.data.notificationToneUri
import app.linkpoint.viewer.data.setDndOverrideLostChannelIds
import app.linkpoint.viewer.data.setNotificationToneUri
import app.linkpoint.viewer.update.UpdateNotifications
import app.linkpoint.viewer.voice.VoiceCallNotifications
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal fun ViewerHost.isLatestToneRequestImpl(channelKey: String, seq: Long): Boolean = synchronized(toneRotationLock) {
    toneRequestSeq[channelKey] == seq
}

internal fun ViewerHost.advanceAllToneRequestSeqsImpl() {
    synchronized(toneRotationLock) {
        for (channel in BackgroundNotificationChannel.entries) {
            val key = channel.channelId
            val _ = toneRequestSeq.put(key, (toneRequestSeq[key] ?: 0L) + 1L)
        }
        for (
        key in listOf(
            Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID,
            Prefs.MISSED_VOICE_CALL_TONE_CHANNEL_ID,
            Prefs.APP_UPDATES_TONE_CHANNEL_ID,
        )
        ) {
            val _ = toneRequestSeq.put(key, (toneRequestSeq[key] ?: 0L) + 1L)
        }
    }
}

internal fun <T> ViewerHost.withToneRotationLockImpl(block: () -> T): T = synchronized(toneRotationLock, block)

internal fun ViewerHost.enqueueToneRotationImpl(
    channelKey: String,
    block: suspend () -> Unit,
) {
    val _ = synchronized(toneRotationLock) {
        val previous = toneRotationJobs[channelKey]
        val job = scope.launch(toneRotationDispatcher) {
            previous?.join()
            block()
        }
        val _ = toneRotationJobs.put(channelKey, job)
        val _ = job.invokeOnCompletion {
            synchronized(toneRotationLock) {
                if (toneRotationJobs[channelKey] === job) {
                    val _ = toneRotationJobs.remove(channelKey)
                }
            }
        }
        job
    }
}

internal suspend fun ViewerHost.awaitPendingToneRotationsImpl() {
    while (true) {
        val snapshot = synchronized(toneRotationLock) { toneRotationJobs.values.toList() }
        if (snapshot.isEmpty()) return
        for (job in snapshot) {
            job.join()
        }
    }
}

internal fun ViewerHost.queryVersionedChannelCanBypassDndImpl(versionedChannelId: String): Boolean = NotificationChannelRotationCoordinator.priorChannelCanBypassDnd(
    context = app,
    versionedChannelId = versionedChannelId,
)

internal fun ViewerHost.recordDndOverrideLostChannelIdsImpl(newlyLostChannelIds: Set<String>) {
    if (newlyLostChannelIds.isEmpty()) return
    synchronized(toneRotationLock) {
        val merged = NotificationChannelRotationCoordinator.mergeDndOverrideLostChannelIds(
            prefs = prefs,
            newlyLostChannelIds = newlyLostChannelIds,
        )
        dndOverrideLostChannelIds.value = merged
    }
}

internal fun ViewerHost.activeChannelCanBypassDndImpl(channel: BackgroundNotificationChannel): Boolean {
    val revision = (
        notificationChannelRevisions.value[channel]
            ?: prefs.notificationChannelRevision(channel.channelId)
        ).coerceAtLeast(1)
    return queryVersionedChannelCanBypassDnd(channel.versionedChannelId(revision))
}

internal fun ViewerHost.activeIncomingVoiceCallChannelCanBypassDndImpl(): Boolean {
    val revision = incomingVoiceCallChannelRevision.value
        .coerceAtLeast(VoiceCallNotifications.DEFAULT_INCOMING_CALL_CHANNEL_REVISION)
    return queryVersionedChannelCanBypassDnd(VoiceCallNotifications.incomingCallChannelId(revision)) ||
        queryVersionedChannelCanBypassDnd(
            VoiceCallNotifications.incomingCallChannelId(revision, isVipCaller = true),
        )
}

internal fun ViewerHost.activeVipIncomingVoiceCallChannelCanBypassDndImpl(): Boolean {
    val revision = incomingVoiceCallChannelRevision.value
        .coerceAtLeast(VoiceCallNotifications.DEFAULT_INCOMING_CALL_CHANNEL_REVISION)
    return queryVersionedChannelCanBypassDnd(
        VoiceCallNotifications.incomingCallChannelId(revision, isVipCaller = true),
    )
}

internal fun ViewerHost.activeMissedVoiceCallChannelCanBypassDndImpl(): Boolean {
    val revision = missedVoiceCallChannelRevision.value
        .coerceAtLeast(VoiceCallNotifications.DEFAULT_MISSED_CALL_CHANNEL_REVISION)
    return queryVersionedChannelCanBypassDnd(VoiceCallNotifications.missedCallChannelId(revision)) ||
        queryVersionedChannelCanBypassDnd(
            VoiceCallNotifications.missedCallChannelId(revision, isVipCaller = true),
        )
}

internal fun ViewerHost.activeVipMissedVoiceCallChannelCanBypassDndImpl(): Boolean {
    val revision = missedVoiceCallChannelRevision.value
        .coerceAtLeast(VoiceCallNotifications.DEFAULT_MISSED_CALL_CHANNEL_REVISION)
    return queryVersionedChannelCanBypassDnd(
        VoiceCallNotifications.missedCallChannelId(revision, isVipCaller = true),
    )
}

internal fun ViewerHost.activeAppUpdatesChannelCanBypassDndImpl(): Boolean {
    val revision = appUpdatesChannelRevision.value
        .coerceAtLeast(UpdateNotifications.DEFAULT_CHANNEL_REVISION)
    return queryVersionedChannelCanBypassDnd(UpdateNotifications.channelId(revision))
}

internal fun ViewerHost.activeChannelKeyCanBypassDndImpl(channelKey: String): Boolean = when (channelKey) {
    Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID -> activeIncomingVoiceCallChannelCanBypassDnd()

    Prefs.VIP_INCOMING_VOICE_CALL_TONE_CHANNEL_ID -> activeVipIncomingVoiceCallChannelCanBypassDnd()

    Prefs.MISSED_VOICE_CALL_TONE_CHANNEL_ID -> activeMissedVoiceCallChannelCanBypassDnd()

    Prefs.VIP_MISSED_VOICE_CALL_TONE_CHANNEL_ID -> activeVipMissedVoiceCallChannelCanBypassDnd()

    Prefs.APP_UPDATES_TONE_CHANNEL_ID -> activeAppUpdatesChannelCanBypassDnd()

    else ->
        BackgroundNotificationChannel.entries
            .firstOrNull { it.channelId == channelKey }
            ?.let(::activeChannelCanBypassDnd)
            ?: false
}

private fun ViewerHost.activeSpecificChannelKeyCanBypassDnd(channelKey: String): Boolean = when (channelKey) {
    Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID -> {
        val revision = incomingVoiceCallChannelRevision.value
            .coerceAtLeast(VoiceCallNotifications.DEFAULT_INCOMING_CALL_CHANNEL_REVISION)
        queryVersionedChannelCanBypassDnd(VoiceCallNotifications.incomingCallChannelId(revision))
    }

    Prefs.MISSED_VOICE_CALL_TONE_CHANNEL_ID -> {
        val revision = missedVoiceCallChannelRevision.value
            .coerceAtLeast(VoiceCallNotifications.DEFAULT_MISSED_CALL_CHANNEL_REVISION)
        queryVersionedChannelCanBypassDnd(VoiceCallNotifications.missedCallChannelId(revision))
    }

    else -> activeChannelKeyCanBypassDnd(channelKey)
}

internal fun ViewerHost.refreshDndOverrideLostChannelsImpl() {
    val initialPersisted = synchronized(toneRotationLock) { prefs.dndOverrideLostChannelIds() }
    if (initialPersisted.isEmpty()) {
        synchronized(toneRotationLock) {
            dndOverrideLostChannelIds.value = emptySet()
        }
        return
    }
    val reEnabled = initialPersisted.filterTo(LinkedHashSet()) { channelKey ->
        activeSpecificChannelKeyCanBypassDnd(channelKey)
    }
    synchronized(toneRotationLock) {
        val currentPersisted = prefs.dndOverrideLostChannelIds()
        val remaining = if (reEnabled.isEmpty()) {
            currentPersisted
        } else {
            currentPersisted.filterNotTo(LinkedHashSet()) { it in reEnabled }
        }
        if (remaining != currentPersisted) {
            prefs.setDndOverrideLostChannelIds(remaining)
        }
        dndOverrideLostChannelIds.value = remaining
    }
}

internal fun ViewerHost.dismissDndOverrideLostNoticeImpl() {
    synchronized(toneRotationLock) {
        prefs.setDndOverrideLostChannelIds(emptySet())
        dndOverrideLostChannelIds.value = emptySet()
    }
}

internal fun ViewerHost.setNotificationToneImpl(channel: BackgroundNotificationChannel, toneUri: String?) {
    val channelKey = channel.channelId
    val seq = nextToneRequestSeq(channelKey)
    val optimisticUri = normalizeNotificationToneUri(
        toneUri = toneUri,
        systemDefaultUri = Settings.System.DEFAULT_NOTIFICATION_URI?.toString(),
    )
    notificationToneUris.update { it + (channel to optimisticUri) }
    enqueueToneRotation(channelKey) {
        val defaultNotificationUri = runCatching {
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)?.toString()
        }.getOrNull()
        val cleanUri = normalizeNotificationToneUri(
            toneUri = toneUri,
            systemDefaultUri = defaultNotificationUri,
        )
        val currentUri = normalizeNotificationToneUri(
            toneUri = prefs.notificationToneUri(channel.channelId),
            systemDefaultUri = defaultNotificationUri,
        )
        val previousRevision = (
            notificationChannelRevisions.value[channel]
                ?: prefs.notificationChannelRevision(channel.channelId)
            ).coerceAtLeast(1)
        if (
            cleanUri == currentUri &&
            backgroundNotifications.currentChannelSoundMatches(
                channel = channel,
                revision = previousRevision,
                expectedToneUri = cleanUri,
            )
        ) {
            if (isLatestToneRequest(channelKey, seq)) {
                notificationToneUris.update { it + (channel to cleanUri) }
            }
            return@enqueueToneRotation
        }
        var persisted = false
        synchronized(toneRotationLock) {
            if (toneRequestSeq[channelKey] == seq) {
                prefs.setNotificationToneUri(channel.channelId, cleanUri)
                notificationToneUris.update { it + (channel to cleanUri) }
                persisted = true
            }
        }
        val result = NotificationChannelRotationCoordinator.rotateBackgroundChannel(
            context = app,
            prefs = prefs,
            channel = channel,
            previousRevision = previousRevision,
            toneUri = cleanUri,
            rotateChannel = backgroundNotifications::rotateChannelTone,
            onDndOverrideLost = ::recordDndOverrideLostChannelIds,
        )
        notificationChannelRevisions.update { it + (channel to result.newRevision) }
        if (persisted && currentUri != cleanUri) {
            val _ = safUriGrantReleaser.releaseIfUnreferenced(currentUri)
        } else if (!persisted && cleanUri != currentUri) {
            val _ = safUriGrantReleaser.releaseIfUnreferenced(cleanUri)
        }
    }
}

internal fun ViewerHost.setIncomingVoiceCallRingtoneImpl(toneUri: String?) {
    val channelKey = Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID
    val seq = nextToneRequestSeq(channelKey)
    val optimisticUri = normalizeNotificationToneUri(
        toneUri = toneUri,
        systemDefaultUri = Settings.System.DEFAULT_RINGTONE_URI?.toString(),
    )
    incomingVoiceCallRingtoneUri.value = optimisticUri
    enqueueToneRotation(channelKey) {
        val defaultRingtoneUri = runCatching {
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)?.toString()
        }.getOrNull()
        val cleanUri = normalizeNotificationToneUri(
            toneUri = toneUri,
            systemDefaultUri = defaultRingtoneUri,
        )
        val currentUri = normalizeNotificationToneUri(
            toneUri = prefs.incomingVoiceCallRingtoneUri,
            systemDefaultUri = defaultRingtoneUri,
        )
        val previousRevision = incomingVoiceCallChannelRevision.value
            .coerceAtLeast(VoiceCallNotifications.DEFAULT_INCOMING_CALL_CHANNEL_REVISION)
        if (
            cleanUri == currentUri &&
            VoiceCallNotifications.currentIncomingCallChannelSoundMatches(
                context = app,
                revision = previousRevision,
                expectedToneUri = cleanUri,
            )
        ) {
            if (isLatestToneRequest(channelKey, seq)) {
                incomingVoiceCallRingtoneUri.value = cleanUri
            }
            return@enqueueToneRotation
        }
        var persisted = false
        synchronized(toneRotationLock) {
            if (toneRequestSeq[channelKey] == seq) {
                prefs.incomingVoiceCallRingtoneUri = cleanUri
                incomingVoiceCallRingtoneUri.value = cleanUri
                persisted = true
            }
        }
        val result = NotificationChannelRotationCoordinator.rotateIncomingVoiceCallChannel(
            context = app,
            prefs = prefs,
            previousRevision = previousRevision,
            toneUri = cleanUri,
            onDndOverrideLost = ::recordDndOverrideLostChannelIds,
        )
        incomingVoiceCallChannelRevision.value = result.newRevision
        if (persisted && currentUri != cleanUri) {
            val _ = safUriGrantReleaser.releaseIfUnreferenced(currentUri)
        } else if (!persisted && cleanUri != currentUri) {
            val _ = safUriGrantReleaser.releaseIfUnreferenced(cleanUri)
        }
    }
}

internal fun ViewerHost.setMissedVoiceCallToneImpl(toneUri: String?) {
    val channelKey = Prefs.MISSED_VOICE_CALL_TONE_CHANNEL_ID
    val seq = nextToneRequestSeq(channelKey)
    val optimisticUri = normalizeNotificationToneUri(
        toneUri = toneUri,
        systemDefaultUri = Settings.System.DEFAULT_NOTIFICATION_URI?.toString(),
    )
    missedVoiceCallToneUri.value = optimisticUri
    enqueueToneRotation(channelKey) {
        val defaultNotificationUri = runCatching {
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)?.toString()
        }.getOrNull()
        val cleanUri = normalizeNotificationToneUri(
            toneUri = toneUri,
            systemDefaultUri = defaultNotificationUri,
        )
        val currentUri = normalizeNotificationToneUri(
            toneUri = prefs.missedVoiceCallToneUri,
            systemDefaultUri = defaultNotificationUri,
        )
        val previousRevision = missedVoiceCallChannelRevision.value
            .coerceAtLeast(VoiceCallNotifications.DEFAULT_MISSED_CALL_CHANNEL_REVISION)
        if (
            cleanUri == currentUri &&
            VoiceCallNotifications.currentMissedCallChannelSoundMatches(
                context = app,
                revision = previousRevision,
                expectedToneUri = cleanUri,
            )
        ) {
            if (isLatestToneRequest(channelKey, seq)) {
                missedVoiceCallToneUri.value = cleanUri
            }
            return@enqueueToneRotation
        }
        var persisted = false
        synchronized(toneRotationLock) {
            if (toneRequestSeq[channelKey] == seq) {
                prefs.missedVoiceCallToneUri = cleanUri
                missedVoiceCallToneUri.value = cleanUri
                persisted = true
            }
        }
        val result = NotificationChannelRotationCoordinator.rotateMissedVoiceCallChannel(
            context = app,
            prefs = prefs,
            previousRevision = previousRevision,
            toneUri = cleanUri,
            onDndOverrideLost = ::recordDndOverrideLostChannelIds,
        )
        missedVoiceCallChannelRevision.value = result.newRevision
        if (persisted && currentUri != cleanUri) {
            val _ = safUriGrantReleaser.releaseIfUnreferenced(currentUri)
        } else if (!persisted && cleanUri != currentUri) {
            val _ = safUriGrantReleaser.releaseIfUnreferenced(cleanUri)
        }
    }
}

internal fun ViewerHost.setAppUpdatesToneImpl(toneUri: String?) {
    val channelKey = Prefs.APP_UPDATES_TONE_CHANNEL_ID
    val seq = nextToneRequestSeq(channelKey)
    val optimisticUri = normalizeNotificationToneUri(
        toneUri = toneUri,
        systemDefaultUri = Settings.System.DEFAULT_NOTIFICATION_URI?.toString(),
    )
    appUpdatesToneUri.value = optimisticUri
    enqueueToneRotation(channelKey) {
        val defaultNotificationUri = runCatching {
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)?.toString()
        }.getOrNull()
        val cleanUri = normalizeNotificationToneUri(
            toneUri = toneUri,
            systemDefaultUri = defaultNotificationUri,
        )
        val currentUri = normalizeNotificationToneUri(
            toneUri = prefs.appUpdatesToneUri,
            systemDefaultUri = defaultNotificationUri,
        )
        val previousRevision = appUpdatesChannelRevision.value
            .coerceAtLeast(UpdateNotifications.DEFAULT_CHANNEL_REVISION)
        if (
            cleanUri == currentUri &&
            UpdateNotifications.currentChannelSoundMatches(
                context = app,
                revision = previousRevision,
                expectedToneUri = cleanUri,
            )
        ) {
            if (isLatestToneRequest(channelKey, seq)) {
                appUpdatesToneUri.value = cleanUri
            }
            return@enqueueToneRotation
        }
        var persisted = false
        synchronized(toneRotationLock) {
            if (toneRequestSeq[channelKey] == seq) {
                prefs.appUpdatesToneUri = cleanUri
                appUpdatesToneUri.value = cleanUri
                persisted = true
            }
        }
        val result = NotificationChannelRotationCoordinator.rotateAppUpdatesChannel(
            context = app,
            prefs = prefs,
            previousRevision = previousRevision,
            toneUri = cleanUri,
            onDndOverrideLost = ::recordDndOverrideLostChannelIds,
        )
        appUpdatesChannelRevision.value = result.newRevision
        if (persisted && currentUri != cleanUri) {
            val _ = safUriGrantReleaser.releaseIfUnreferenced(currentUri)
        } else if (!persisted && cleanUri != currentUri) {
            val _ = safUriGrantReleaser.releaseIfUnreferenced(cleanUri)
        }
    }
}
