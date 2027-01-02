package app.linkpoint.viewer

import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.accountNotificationChannelRevision
import app.linkpoint.viewer.data.dndOverrideLostChannelIds
import app.linkpoint.viewer.data.lindenSalesMinThreshold
import app.linkpoint.viewer.data.loadSavedAccounts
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

/**
 * Returns the saved account profile matching [accountScope] (by canonical scope or normalized
 * identity), or `null` if no saved account matches.
 */
fun ViewerHost.activeAccountNotificationProfile(accountScope: String = activeAccountKey()): SavedAccountProfile? {
    val cleanScope = accountScope.trim()
    if (cleanScope.isEmpty()) return null
    val profiles = savedAccounts.value.ifEmpty { prefs.loadSavedAccounts() }
    return profiles.firstOrNull { profile ->
        prefs.canonicalAccountScope(profile.gridKey, profile.residentName) == cleanScope ||
            profile.normalizedIdentity().equals(cleanScope, ignoreCase = true)
    }
}

/**
 * Resolves a sanitized account scope token (from an `acct_<scope>_<channelId>` logical key) back
 * to its matching [SavedAccountProfile] and canonical account scope, or `null` if no saved account
 * matches.
 */
fun ViewerHost.resolveSavedAccountByScopeToken(sanitizedScopeToken: String): Pair<SavedAccountProfile, String>? {
    val cleanToken = sanitizedScopeToken.trim()
    if (cleanToken.isEmpty()) return null
    val profiles = savedAccounts.value.ifEmpty { prefs.loadSavedAccounts() }
    for (profile in profiles) {
        val canonicalScope = prefs.canonicalAccountScope(profile.gridKey, profile.residentName)
        if (BackgroundNotificationChannel.sanitizeAccountScopeToken(canonicalScope) == cleanToken) {
            return profile to canonicalScope
        }
    }
    return null
}

/**
 * Returns the canonical account scope to target for [channel] on the active primary account when
 * [channel] is account-scoped and the active account enables a distinct notification group, or
 * `null` when [channel] routes to the global channel.
 */
fun ViewerHost.activeDeliveryChannelAccountScope(channel: BackgroundNotificationChannel): String? {
    if (!channel.isAccountScopedHighSignal) return null
    val scope = activeAccountKey().trim().takeIf { it.isNotEmpty() } ?: return null
    val profile = activeAccountNotificationProfile(scope) ?: return null
    return scope.takeIf { profile.useDistinctNotificationGroup }
}

/**
 * Returns the active OS channel revision for [channel], reading the per-account revision when
 * [accountScope] is non-blank and [channel] is account-scoped, or the global revision otherwise.
 */
fun ViewerHost.activeDeliveryChannelRevision(
    channel: BackgroundNotificationChannel,
    accountScope: String? = activeDeliveryChannelAccountScope(channel),
): Int {
    val cleanScope = accountScope?.trim()?.takeIf { it.isNotEmpty() }
    if (cleanScope != null && channel.isAccountScopedHighSignal) {
        return prefs.accountNotificationChannelRevision(cleanScope, channel.channelId).coerceAtLeast(1)
    }
    return (
        notificationChannelRevisions.value[channel]
            ?: prefs.notificationChannelRevision(channel.channelId)
        ).coerceAtLeast(1)
}

/**
 * Returns the active versioned Android `NotificationChannel` ID for [channel] (either
 * `acct_<scope>_<channelId>_v<rev>` when [accountScope] is active for an account-scoped channel,
 * or `<channelId>_v<rev>`).
 */
fun ViewerHost.activeDeliveryChannelId(
    channel: BackgroundNotificationChannel,
    accountScope: String? = activeDeliveryChannelAccountScope(channel),
): String {
    val cleanScope = accountScope?.trim()?.takeIf { it.isNotEmpty() }
    val revision = activeDeliveryChannelRevision(channel, cleanScope)
    return if (cleanScope != null && channel.isAccountScopedHighSignal) {
        channel.accountScopedChannelId(cleanScope, revision)
    } else {
        channel.versionedChannelId(revision)
    }
}

internal fun ViewerHost.activeChannelCanBypassDndImpl(channel: BackgroundNotificationChannel): Boolean = queryVersionedChannelCanBypassDnd(activeDeliveryChannelId(channel))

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

    else -> {
        val parsedAccountKey = BackgroundNotificationChannel.parseAccountScopedLogicalKey(channelKey)
        if (parsedAccountKey != null) {
            val resolvedScope = resolveSavedAccountByScopeToken(parsedAccountKey.sanitizedScopeToken)?.second
                ?: parsedAccountKey.sanitizedScopeToken
            val revision = prefs.accountNotificationChannelRevision(
                resolvedScope,
                parsedAccountKey.channel.channelId,
            ).coerceAtLeast(1)
            queryVersionedChannelCanBypassDnd(
                parsedAccountKey.channel.accountScopedChannelId(resolvedScope, revision),
            )
        } else {
            BackgroundNotificationChannel.entries
                .firstOrNull { it.channelId == channelKey }
                ?.let(::activeChannelCanBypassDnd)
                ?: false
        }
    }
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
