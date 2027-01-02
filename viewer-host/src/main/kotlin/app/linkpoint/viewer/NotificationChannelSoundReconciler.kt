package app.linkpoint.viewer

import android.content.Context
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.accountNotificationChannelRevision
import app.linkpoint.viewer.data.appUpdatesChannelRevision
import app.linkpoint.viewer.data.appUpdatesToneUri
import app.linkpoint.viewer.data.dndOverrideLostChannelIds
import app.linkpoint.viewer.data.incomingVoiceCallChannelRevision
import app.linkpoint.viewer.data.incomingVoiceCallRingtoneUri
import app.linkpoint.viewer.data.loadSavedAccounts
import app.linkpoint.viewer.data.missedVoiceCallChannelRevision
import app.linkpoint.viewer.data.missedVoiceCallToneUri
import app.linkpoint.viewer.data.notificationChannelRevision
import app.linkpoint.viewer.data.notificationToneUri
import app.linkpoint.viewer.data.pendingNotificationChannelRestoreReconcile
import app.linkpoint.viewer.data.setAccountNotificationChannelRevision
import app.linkpoint.viewer.update.UpdateNotifications
import app.linkpoint.viewer.voice.VoiceCallNotifications
import kotlinx.coroutines.CancellationException

/**
 * Shared reconciliation entry point that compares existing Android `NotificationChannel` sounds
 * against persisted `notify_tone_*` preferences across all customizable channels:
 * - [BackgroundNotificationChannel] categories,
 * - 2 [VoiceCallNotifications] categories (incoming & missed voice calls), and
 * - 1 [UpdateNotifications] category (app updates).
 *
 * When an existing OS channel's sound differs from the resolved expected sound (for example,
 * after Android Auto Backup restores `notify_tone_*` without device-local `notify_channel_rev_*`
 * keys), this reconciler increments the device-local revision in [Prefs], rotates the channel
 * while preserving user OS customizations, deletes the superseded channel ID, and records any
 * rotated channel whose prior OS channel had `canBypassDnd() == true` so the UI can prompt the
 * user to re-enable Override Do Not Disturb in Android channel settings.
 *
 * Every channel inspection and rotation is guarded with [runCatching] so unavailable system
 * services during restricted Auto Backup restore environments never throw or block.
 */
object NotificationChannelSoundReconciler {

    /** Summary of channels rotated during a reconciliation pass. */
    data class ReconciliationResult(
        val rotatedBackgroundChannels: Map<BackgroundNotificationChannel, Int> = emptyMap(),
        val rotatedAccountBackgroundChannels: Map<String, Int> = emptyMap(),
        val rotatedIncomingVoiceRevision: Int? = null,
        val rotatedMissedVoiceRevision: Int? = null,
        val rotatedAppUpdatesRevision: Int? = null,
        val dndOverrideLostChannelIds: Set<String> = emptySet(),
    ) {
        val totalRotated: Int
            get() = rotatedBackgroundChannels.size +
                rotatedAccountBackgroundChannels.size +
                (if (rotatedIncomingVoiceRevision != null) 1 else 0) +
                (if (rotatedMissedVoiceRevision != null) 1 else 0) +
                (if (rotatedAppUpdatesRevision != null) 1 else 0)
    }

    /**
     * Reconciles all customizable notification channels against persisted [Prefs] tones.
     * Channels that have not yet been created on the OS are skipped without rotation.
     */
    fun reconcileAll(
        context: Context,
        prefs: Prefs = Prefs(context),
        onBackgroundChannelRevisionUpdated: (BackgroundNotificationChannel, Int) -> Unit = { _, _ -> },
        onIncomingVoiceRevisionUpdated: (Int) -> Unit = {},
        onMissedVoiceRevisionUpdated: (Int) -> Unit = {},
        onAppUpdatesRevisionUpdated: (Int) -> Unit = {},
    ): ReconciliationResult {
        val backgroundDndLost = LinkedHashSet<String>()
        val rotatedAccountBackground = LinkedHashMap<String, Int>()
        val rotatedBackground = reconcileBackgroundChannelsInternal(
            context = context,
            prefs = prefs,
            onChannelRevisionUpdated = onBackgroundChannelRevisionUpdated,
            dndOverrideLostOut = backgroundDndLost,
            rotatedAccountChannelsOut = rotatedAccountBackground,
        )
        val voiceAndUpdate = reconcileVoiceAndUpdateChannels(
            context = context,
            prefs = prefs,
            onIncomingVoiceRevisionUpdated = onIncomingVoiceRevisionUpdated,
            onMissedVoiceRevisionUpdated = onMissedVoiceRevisionUpdated,
            onAppUpdatesRevisionUpdated = onAppUpdatesRevisionUpdated,
        )
        val combinedDndLost = LinkedHashSet<String>(backgroundDndLost.size + voiceAndUpdate.dndOverrideLostChannelIds.size).apply {
            val _ = addAll(backgroundDndLost)
            val _ = addAll(voiceAndUpdate.dndOverrideLostChannelIds)
        }
        if (combinedDndLost.isNotEmpty()) {
            val _ = runCatching {
                val _ = NotificationChannelRotationCoordinator.mergeDndOverrideLostChannelIds(
                    prefs = prefs,
                    newlyLostChannelIds = combinedDndLost,
                )
            }
        }
        return ReconciliationResult(
            rotatedBackgroundChannels = rotatedBackground,
            rotatedAccountBackgroundChannels = rotatedAccountBackground,
            rotatedIncomingVoiceRevision = voiceAndUpdate.rotatedIncomingVoiceRevision,
            rotatedMissedVoiceRevision = voiceAndUpdate.rotatedMissedVoiceRevision,
            rotatedAppUpdatesRevision = voiceAndUpdate.rotatedAppUpdatesRevision,
            dndOverrideLostChannelIds = combinedDndLost,
        )
    }

    /**
     * Reconciles the [BackgroundNotificationChannel] OS channels against persisted [Prefs] tones.
     */
    fun reconcileBackgroundChannels(
        context: Context,
        prefs: Prefs = Prefs(context),
        onChannelRevisionUpdated: (BackgroundNotificationChannel, Int) -> Unit = { _, _ -> },
    ): Map<BackgroundNotificationChannel, Int> {
        val dndLost = LinkedHashSet<String>()
        val rotated = reconcileBackgroundChannelsInternal(
            context = context,
            prefs = prefs,
            onChannelRevisionUpdated = onChannelRevisionUpdated,
            dndOverrideLostOut = dndLost,
        )
        if (dndLost.isNotEmpty()) {
            val _ = runCatching {
                val _ = NotificationChannelRotationCoordinator.mergeDndOverrideLostChannelIds(
                    prefs = prefs,
                    newlyLostChannelIds = dndLost,
                )
            }
        }
        return rotated
    }

    private fun reconcileBackgroundChannelsInternal(
        context: Context,
        prefs: Prefs,
        onChannelRevisionUpdated: (BackgroundNotificationChannel, Int) -> Unit,
        dndOverrideLostOut: MutableSet<String>,
        rotatedAccountChannelsOut: MutableMap<String, Int> = LinkedHashMap(),
    ): Map<BackgroundNotificationChannel, Int> {
        val rotated = LinkedHashMap<BackgroundNotificationChannel, Int>()
        val poster = AndroidBackgroundNotificationPoster(
            context = context,
            channelConfigProvider = backgroundNotificationChannelConfigProvider(prefs),
        )
        for (channel in BackgroundNotificationChannel.entries) {
            val _ = runCatching {
                val previousRevision = prefs.notificationChannelRevision(channel.channelId).coerceAtLeast(1)
                val expectedToneUri = prefs.notificationToneUri(channel.channelId)
                if (!poster.currentChannelSoundMatches(channel, previousRevision, expectedToneUri)) {
                    val result = NotificationChannelRotationCoordinator.rotateBackgroundChannel(
                        context = context,
                        prefs = prefs,
                        channel = channel,
                        previousRevision = previousRevision,
                        toneUri = expectedToneUri,
                        rotateChannel = poster::rotateChannel,
                        onDndOverrideLost = { lost ->
                            val _ = dndOverrideLostOut.addAll(lost)
                        },
                    )
                    rotated[channel] = result.newRevision
                    onChannelRevisionUpdated(channel, result.newRevision)
                }
            }
        }
        val savedAccounts = runCatching { prefs.loadSavedAccounts() }.getOrDefault(emptyList())
        for (profile in savedAccounts) {
            if (!profile.useDistinctNotificationGroup) continue
            val accountScope = prefs.canonicalAccountScope(profile.gridKey, profile.residentName)
            if (accountScope.isBlank()) continue
            val badge = profile.sanitizedRoleBadge()
            val displayName = if (badge != null) "${profile.residentName} ($badge)" else profile.residentName
            for (channel in BackgroundNotificationChannel.ACCOUNT_SCOPED_CHANNELS) {
                val _ = runCatching {
                    val previousRevision = prefs.accountNotificationChannelRevision(accountScope, channel.channelId)
                        .coerceAtLeast(1)
                    val globalToneUri = prefs.notificationToneUri(channel.channelId)
                    val expectedToneUri = profile.notificationToneUri ?: globalToneUri
                    if (!poster.currentAccountChannelSoundMatches(accountScope, channel, previousRevision, expectedToneUri)) {
                        val result = NotificationChannelRotationCoordinator.rotateAccountBackgroundChannel(
                            context = context,
                            prefs = prefs,
                            accountScope = accountScope,
                            channel = channel,
                            previousRevision = previousRevision,
                            toneUri = expectedToneUri,
                            rotateChannel = { scopeKey, ch, prevRev, nextRev, uri ->
                                poster.rotateAccountChannel(
                                    accountScope = scopeKey,
                                    channel = ch,
                                    previousRevision = prevRev,
                                    newRevision = nextRev,
                                    toneUri = uri,
                                    displayName = displayName,
                                )
                            },
                            persistRevision = { nextRev ->
                                prefs.setAccountNotificationChannelRevision(accountScope, channel.channelId, nextRev)
                            },
                            onDndOverrideLost = { lost ->
                                val _ = dndOverrideLostOut.addAll(lost)
                            },
                        )
                        rotatedAccountChannelsOut[channel.accountScopedLogicalKey(accountScope)] = result.newRevision
                    }
                }
            }
        }
        return rotated
    }

    /**
     * Reconciles the 2 [VoiceCallNotifications] channels and 1 [UpdateNotifications] channel
     * against persisted [Prefs] tones.
     */
    fun reconcileVoiceAndUpdateChannels(
        context: Context,
        prefs: Prefs = Prefs(context),
        onIncomingVoiceRevisionUpdated: (Int) -> Unit = {},
        onMissedVoiceRevisionUpdated: (Int) -> Unit = {},
        onAppUpdatesRevisionUpdated: (Int) -> Unit = {},
    ): ReconciliationResult {
        val dndLost = LinkedHashSet<String>()
        var rotatedIncoming: Int? = null
        val _ = runCatching {
            val previousRevision = prefs.incomingVoiceCallChannelRevision
                .coerceAtLeast(VoiceCallNotifications.DEFAULT_INCOMING_CALL_CHANNEL_REVISION)
            val expectedToneUri = prefs.incomingVoiceCallRingtoneUri
            if (!VoiceCallNotifications.currentIncomingCallChannelSoundMatches(context, previousRevision, expectedToneUri)) {
                val result = NotificationChannelRotationCoordinator.rotateIncomingVoiceCallChannel(
                    context = context,
                    prefs = prefs,
                    previousRevision = previousRevision,
                    toneUri = expectedToneUri,
                    onDndOverrideLost = { lost ->
                        val _ = dndLost.addAll(lost)
                    },
                )
                rotatedIncoming = result.newRevision
                onIncomingVoiceRevisionUpdated(result.newRevision)
            }
        }

        var rotatedMissed: Int? = null
        val _ = runCatching {
            val previousRevision = prefs.missedVoiceCallChannelRevision
                .coerceAtLeast(VoiceCallNotifications.DEFAULT_MISSED_CALL_CHANNEL_REVISION)
            val expectedToneUri = prefs.missedVoiceCallToneUri
            if (!VoiceCallNotifications.currentMissedCallChannelSoundMatches(context, previousRevision, expectedToneUri)) {
                val result = NotificationChannelRotationCoordinator.rotateMissedVoiceCallChannel(
                    context = context,
                    prefs = prefs,
                    previousRevision = previousRevision,
                    toneUri = expectedToneUri,
                    onDndOverrideLost = { lost ->
                        val _ = dndLost.addAll(lost)
                    },
                )
                rotatedMissed = result.newRevision
                onMissedVoiceRevisionUpdated(result.newRevision)
            }
        }

        var rotatedUpdates: Int? = null
        val _ = runCatching {
            val previousRevision = prefs.appUpdatesChannelRevision
                .coerceAtLeast(UpdateNotifications.DEFAULT_CHANNEL_REVISION)
            val expectedToneUri = prefs.appUpdatesToneUri
            if (!UpdateNotifications.currentChannelSoundMatches(context, previousRevision, expectedToneUri)) {
                val result = NotificationChannelRotationCoordinator.rotateAppUpdatesChannel(
                    context = context,
                    prefs = prefs,
                    previousRevision = previousRevision,
                    toneUri = expectedToneUri,
                    onDndOverrideLost = { lost ->
                        val _ = dndLost.addAll(lost)
                    },
                )
                rotatedUpdates = result.newRevision
                onAppUpdatesRevisionUpdated(result.newRevision)
            }
        }

        return ReconciliationResult(
            rotatedIncomingVoiceRevision = rotatedIncoming,
            rotatedMissedVoiceRevision = rotatedMissed,
            rotatedAppUpdatesRevision = rotatedUpdates,
            dndOverrideLostChannelIds = dndLost,
        )
    }
}

/**
 * Reconciles pending restored notification channels on [ViewerHost] startup off the main thread,
 * clearing [Prefs.pendingNotificationChannelRestoreReconcile] on success and reporting
 * non-cancellation failures to [ViewerHost.bugReporter].
 */
fun ViewerHost.reconcilePendingNotificationChannelsOnStartup() {
    if (!prefs.pendingNotificationChannelRestoreReconcile) return
    try {
        val _ = NotificationChannelSoundReconciler.reconcileAll(
            context = app,
            prefs = prefs,
            onBackgroundChannelRevisionUpdated = ::syncNotificationChannelRevision,
            onIncomingVoiceRevisionUpdated = ::syncIncomingVoiceCallChannelRevision,
            onMissedVoiceRevisionUpdated = ::syncMissedVoiceCallChannelRevision,
            onAppUpdatesRevisionUpdated = ::syncAppUpdatesChannelRevision,
        )
        withToneRotationLock {
            dndOverrideLostChannelIds.value = prefs.dndOverrideLostChannelIds()
        }
        prefs.pendingNotificationChannelRestoreReconcile = false
    } catch (t: Throwable) {
        if (t is CancellationException) throw t
        val _ = bugReporter.captureException(
            throwable = t,
            title = "Background notification init failed",
        )
    }
}
