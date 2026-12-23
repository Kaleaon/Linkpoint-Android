package app.linkpoint.viewer

import android.app.NotificationManager
import android.content.Context
import app.linkpoint.viewer.data.Prefs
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
        val rotatedIncomingVoiceRevision: Int? = null,
        val rotatedMissedVoiceRevision: Int? = null,
        val rotatedAppUpdatesRevision: Int? = null,
        val dndOverrideLostChannelIds: Set<String> = emptySet(),
    ) {
        val totalRotated: Int
            get() = rotatedBackgroundChannels.size +
                (if (rotatedIncomingVoiceRevision != null) 1 else 0) +
                (if (rotatedMissedVoiceRevision != null) 1 else 0) +
                (if (rotatedAppUpdatesRevision != null) 1 else 0)
    }

    private fun priorChannelCanBypassDnd(
        context: Context,
        versionedChannelId: String,
    ): Boolean = runCatching {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return@runCatching false
        nm.getNotificationChannel(versionedChannelId)?.canBypassDnd() == true
    }.getOrDefault(false)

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
        val rotatedBackground = reconcileBackgroundChannelsInternal(
            context = context,
            prefs = prefs,
            onChannelRevisionUpdated = onBackgroundChannelRevisionUpdated,
            dndOverrideLostOut = backgroundDndLost,
        )
        val voiceAndUpdate = reconcileVoiceAndUpdateChannels(
            context = context,
            prefs = prefs,
            onIncomingVoiceRevisionUpdated = onIncomingVoiceRevisionUpdated,
            onMissedVoiceRevisionUpdated = onMissedVoiceRevisionUpdated,
            onAppUpdatesRevisionUpdated = onAppUpdatesRevisionUpdated,
        )
        val combinedDndLost = LinkedHashSet<String>(backgroundDndLost.size + voiceAndUpdate.dndOverrideLostChannelIds.size).apply {
            addAll(backgroundDndLost)
            addAll(voiceAndUpdate.dndOverrideLostChannelIds)
        }
        if (combinedDndLost.isNotEmpty()) {
            val _ = runCatching {
                val merged = LinkedHashSet(prefs.dndOverrideLostChannelIds()).apply {
                    addAll(combinedDndLost)
                }
                prefs.setDndOverrideLostChannelIds(merged)
            }
        }
        return ReconciliationResult(
            rotatedBackgroundChannels = rotatedBackground,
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
                val merged = LinkedHashSet(prefs.dndOverrideLostChannelIds()).apply {
                    addAll(dndLost)
                }
                prefs.setDndOverrideLostChannelIds(merged)
            }
        }
        return rotated
    }

    private fun reconcileBackgroundChannelsInternal(
        context: Context,
        prefs: Prefs,
        onChannelRevisionUpdated: (BackgroundNotificationChannel, Int) -> Unit,
        dndOverrideLostOut: MutableSet<String>,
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
                    val hadDndOverride = priorChannelCanBypassDnd(
                        context = context,
                        versionedChannelId = channel.versionedChannelId(previousRevision),
                    )
                    val nextRevision = previousRevision + 1
                    poster.rotateChannel(
                        channel = channel,
                        previousRevision = previousRevision,
                        newRevision = nextRevision,
                        toneUri = expectedToneUri,
                    )
                    prefs.setNotificationChannelRevision(channel.channelId, nextRevision)
                    rotated[channel] = nextRevision
                    if (hadDndOverride) {
                        val _ = dndOverrideLostOut.add(channel.channelId)
                    }
                    onChannelRevisionUpdated(channel, nextRevision)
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
                val hadDndOverride = priorChannelCanBypassDnd(
                    context = context,
                    versionedChannelId = VoiceCallNotifications.incomingCallChannelId(previousRevision),
                )
                val hadVipDndOverride = priorChannelCanBypassDnd(
                    context = context,
                    versionedChannelId = VoiceCallNotifications.incomingCallChannelId(
                        revision = previousRevision,
                        isVipCaller = true,
                    ),
                )
                val nextRevision = previousRevision + 1
                val _ = VoiceCallNotifications.rotateIncomingCallChannel(
                    context = context,
                    previousRevision = previousRevision,
                    newRevision = nextRevision,
                    toneUri = expectedToneUri,
                )
                prefs.incomingVoiceCallChannelRevision = nextRevision
                rotatedIncoming = nextRevision
                if (hadDndOverride) {
                    val _ = dndLost.add(Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID)
                }
                if (hadVipDndOverride) {
                    val _ = dndLost.add(Prefs.VIP_INCOMING_VOICE_CALL_TONE_CHANNEL_ID)
                }
                onIncomingVoiceRevisionUpdated(nextRevision)
            }
        }

        var rotatedMissed: Int? = null
        val _ = runCatching {
            val previousRevision = prefs.missedVoiceCallChannelRevision
                .coerceAtLeast(VoiceCallNotifications.DEFAULT_MISSED_CALL_CHANNEL_REVISION)
            val expectedToneUri = prefs.missedVoiceCallToneUri
            if (!VoiceCallNotifications.currentMissedCallChannelSoundMatches(context, previousRevision, expectedToneUri)) {
                val hadDndOverride = priorChannelCanBypassDnd(
                    context = context,
                    versionedChannelId = VoiceCallNotifications.missedCallChannelId(previousRevision),
                )
                val hadVipDndOverride = priorChannelCanBypassDnd(
                    context = context,
                    versionedChannelId = VoiceCallNotifications.missedCallChannelId(
                        revision = previousRevision,
                        isVipCaller = true,
                    ),
                )
                val nextRevision = previousRevision + 1
                val _ = VoiceCallNotifications.rotateMissedCallChannel(
                    context = context,
                    previousRevision = previousRevision,
                    newRevision = nextRevision,
                    toneUri = expectedToneUri,
                )
                prefs.missedVoiceCallChannelRevision = nextRevision
                rotatedMissed = nextRevision
                if (hadDndOverride) {
                    val _ = dndLost.add(Prefs.MISSED_VOICE_CALL_TONE_CHANNEL_ID)
                }
                if (hadVipDndOverride) {
                    val _ = dndLost.add(Prefs.VIP_MISSED_VOICE_CALL_TONE_CHANNEL_ID)
                }
                onMissedVoiceRevisionUpdated(nextRevision)
            }
        }

        var rotatedUpdates: Int? = null
        val _ = runCatching {
            val previousRevision = prefs.appUpdatesChannelRevision
                .coerceAtLeast(UpdateNotifications.DEFAULT_CHANNEL_REVISION)
            val expectedToneUri = prefs.appUpdatesToneUri
            if (!UpdateNotifications.currentChannelSoundMatches(context, previousRevision, expectedToneUri)) {
                val hadDndOverride = priorChannelCanBypassDnd(
                    context = context,
                    versionedChannelId = UpdateNotifications.channelId(previousRevision),
                )
                val nextRevision = previousRevision + 1
                val _ = UpdateNotifications.rotateChannel(
                    context = context,
                    previousRevision = previousRevision,
                    newRevision = nextRevision,
                    toneUri = expectedToneUri,
                )
                prefs.appUpdatesChannelRevision = nextRevision
                rotatedUpdates = nextRevision
                if (hadDndOverride) {
                    val _ = dndLost.add(Prefs.APP_UPDATES_TONE_CHANNEL_ID)
                }
                onAppUpdatesRevisionUpdated(nextRevision)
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
internal fun ViewerHost.reconcilePendingNotificationChannelsOnStartup() {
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
        dndOverrideLostChannelIds.value = prefs.dndOverrideLostChannelIds()
        prefs.pendingNotificationChannelRestoreReconcile = false
    } catch (t: Throwable) {
        if (t is CancellationException) throw t
        val _ = bugReporter.captureException(
            throwable = t,
            title = "Background notification init failed",
        )
    }
}
