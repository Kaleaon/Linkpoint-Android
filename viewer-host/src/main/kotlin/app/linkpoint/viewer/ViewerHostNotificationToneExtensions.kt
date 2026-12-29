package app.linkpoint.viewer

import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.dndOverrideLostChannelIds
import app.linkpoint.viewer.data.lindenSalesMinThreshold
import app.linkpoint.viewer.data.notificationChannelRevision
import app.linkpoint.viewer.data.notifyLindenSales
import app.linkpoint.viewer.data.setDndOverrideLostChannelIds
import app.linkpoint.viewer.update.UpdateNotifications
import app.linkpoint.viewer.voice.VoiceCallNotifications

fun ViewerHost.setNotifyLindenSales(on: Boolean) {
    prefs.notifyLindenSales = on
    notifyLindenSales.value = on
}

fun ViewerHost.setLindenSalesMinThreshold(threshold: Int) {
    val normalized = threshold.coerceAtLeast(0)
    prefs.lindenSalesMinThreshold = normalized
    lindenSalesMinThreshold.value = normalized
    if (audioSettings.value.moneyChangeSoundThreshold != normalized) {
        setAudio { it.withMoneyChangeSoundThreshold(normalized) }
    }
}

internal fun ViewerHost.queryVersionedChannelCanBypassDndImpl(versionedChannelId: String): Boolean = NotificationChannelRotationCoordinator.priorChannelCanBypassDnd(
    context = app,
    versionedChannelId = versionedChannelId,
)

internal fun ViewerHost.recordDndOverrideLostChannelIdsImpl(newlyLostChannelIds: Set<String>) {
    if (newlyLostChannelIds.isEmpty()) return
    withToneRotationLock {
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
    val initialPersisted = withToneRotationLock { prefs.dndOverrideLostChannelIds() }
    if (initialPersisted.isEmpty()) {
        withToneRotationLock {
            dndOverrideLostChannelIds.value = emptySet()
        }
        return
    }
    val reEnabled = initialPersisted.filterTo(LinkedHashSet()) { channelKey ->
        activeSpecificChannelKeyCanBypassDnd(channelKey)
    }
    withToneRotationLock {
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
    withToneRotationLock {
        prefs.setDndOverrideLostChannelIds(emptySet())
        dndOverrideLostChannelIds.value = emptySet()
    }
}
