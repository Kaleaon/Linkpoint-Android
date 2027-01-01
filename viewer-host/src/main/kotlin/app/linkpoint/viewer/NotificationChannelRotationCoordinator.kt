package app.linkpoint.viewer

import android.app.NotificationManager
import android.content.Context
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.appUpdatesChannelRevision
import app.linkpoint.viewer.data.dndOverrideLostChannelIds
import app.linkpoint.viewer.data.incomingVoiceCallChannelRevision
import app.linkpoint.viewer.data.missedVoiceCallChannelRevision
import app.linkpoint.viewer.data.setAccountNotificationChannelRevision
import app.linkpoint.viewer.data.setDndOverrideLostChannelIds
import app.linkpoint.viewer.data.setNotificationChannelRevision
import app.linkpoint.viewer.update.UpdateNotifications
import app.linkpoint.viewer.voice.VoiceCallNotifications
import kotlinx.coroutines.CancellationException

/**
 * Shared coordinator for rotating versioned Android `NotificationChannel`s across interactive
 * tone setters ([ViewerHost]), settings reloads ([ViewerHostSettingsBackupController]),
 * startup/restore reconciliation ([NotificationChannelSoundReconciler]), radar importance
 * migrations ([AndroidBackgroundNotificationPoster]), and event reminder rotations
 * ([app.linkpoint.viewer.calendar.EventReminderNotification]).
 *
 * Every rotation follows the same sequence:
 * 1. Snapshot `NotificationChannel.canBypassDnd()` on the active versioned channel(s) immediately
 *    before rotation (including both standard and VIP companion channels for voice calls).
 * 2. Create the new versioned OS channel and retire the superseded channel (create-before-publish).
 * 3. Persist the incremented channel revision in [Prefs].
 * 4. Record any logical channel keys whose prior OS channel bypassed Do Not Disturb so the UI
 *    recovery banner can prompt the user to re-enable Override Do Not Disturb.
 *
 * All `NotificationManager` queries are guarded with [runCatching] (rethrowing
 * [CancellationException]) so restricted restore environments never throw or block.
 */
object NotificationChannelRotationCoordinator {

    private val dndOverrideLock = Any()

    /** Result of a single channel rotation step. */
    data class ChannelRotationResult(
        val newRevision: Int,
        val dndOverrideLostChannelIds: Set<String> = emptySet(),
    )

    /**
     * Queries whether the existing OS `NotificationChannel` identified by [versionedChannelId]
     * currently has Android's Override Do Not Disturb enabled (`canBypassDnd() == true`).
     */
    internal fun priorChannelCanBypassDnd(
        context: Context,
        versionedChannelId: String,
    ): Boolean = runCatching {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return@runCatching false
        nm.getNotificationChannel(versionedChannelId)?.canBypassDnd() == true
    }.onFailure { throwable ->
        if (throwable is CancellationException) throw throwable
    }.getOrDefault(false)

    /**
     * Thread-safely merges [newlyLostChannelIds] into [Prefs.dndOverrideLostChannelIds] and
     * returns the updated persisted set.
     */
    fun mergeDndOverrideLostChannelIds(
        prefs: Prefs,
        newlyLostChannelIds: Set<String>,
    ): Set<String> {
        if (newlyLostChannelIds.isEmpty()) return prefs.dndOverrideLostChannelIds()
        return synchronized(dndOverrideLock) {
            val merged = LinkedHashSet(prefs.dndOverrideLostChannelIds()).apply {
                val _ = addAll(newlyLostChannelIds)
            }
            prefs.setDndOverrideLostChannelIds(merged)
            merged
        }
    }

    /**
     * Snapshots DND bypass state for [channel], rotates it from [previousRevision] to
     * `previousRevision + 1`, persists the new revision via [persistRevision] (defaulting to
     * [prefs]), and reports any lost DND key via [onDndOverrideLost].
     */
    fun rotateBackgroundChannel(
        context: Context,
        prefs: Prefs?,
        channel: BackgroundNotificationChannel,
        previousRevision: Int,
        toneUri: String?,
        rotateChannel: (
            channel: BackgroundNotificationChannel,
            previousRevision: Int,
            newRevision: Int,
            toneUri: String?,
        ) -> Unit,
        persistRevision: (Int) -> Unit = { nextRevision ->
            prefs?.setNotificationChannelRevision(channel.channelId, nextRevision)
        },
        onDndOverrideLost: (Set<String>) -> Unit = { lost ->
            if (prefs != null) {
                val _ = mergeDndOverrideLostChannelIds(prefs, lost)
            }
        },
    ): ChannelRotationResult {
        val normalizedPrevious = previousRevision.coerceAtLeast(1)
        val hadDndOverride = priorChannelCanBypassDnd(
            context = context,
            versionedChannelId = channel.versionedChannelId(normalizedPrevious),
        )
        val nextRevision = normalizedPrevious + 1
        rotateChannel(channel, normalizedPrevious, nextRevision, toneUri)
        persistRevision(nextRevision)
        val lostKeys = if (hadDndOverride) setOf(channel.channelId) else emptySet()
        if (lostKeys.isNotEmpty()) {
            onDndOverrideLost(lostKeys)
        }
        return ChannelRotationResult(
            newRevision = nextRevision,
            dndOverrideLostChannelIds = lostKeys,
        )
    }

    /**
     * Snapshots DND bypass state for an account-scoped [channel] under [accountScope], rotates it
     * from [previousRevision] to `previousRevision + 1`, persists the per-account revision via
     * [persistRevision] (defaulting to [prefs]), and reports any lost DND key via
     * [onDndOverrideLost].
     */
    fun rotateAccountBackgroundChannel(
        context: Context,
        prefs: Prefs?,
        accountScope: String,
        channel: BackgroundNotificationChannel,
        previousRevision: Int,
        toneUri: String?,
        rotateChannel: (
            accountScope: String,
            channel: BackgroundNotificationChannel,
            previousRevision: Int,
            newRevision: Int,
            toneUri: String?,
        ) -> Unit,
        persistRevision: (Int) -> Unit = { nextRevision ->
            prefs?.setAccountNotificationChannelRevision(accountScope, channel.channelId, nextRevision)
        },
        onDndOverrideLost: (Set<String>) -> Unit = { lost ->
            if (prefs != null) {
                val _ = mergeDndOverrideLostChannelIds(prefs, lost)
            }
        },
    ): ChannelRotationResult {
        val normalizedPrevious = previousRevision.coerceAtLeast(1)
        val hadDndOverride = priorChannelCanBypassDnd(
            context = context,
            versionedChannelId = channel.accountScopedChannelId(accountScope, normalizedPrevious),
        )
        val nextRevision = normalizedPrevious + 1
        rotateChannel(accountScope, channel, normalizedPrevious, nextRevision, toneUri)
        persistRevision(nextRevision)
        val lostKeys = if (hadDndOverride) {
            setOf(channel.accountScopedLogicalKey(accountScope))
        } else {
            emptySet()
        }
        if (lostKeys.isNotEmpty()) {
            onDndOverrideLost(lostKeys)
        }
        return ChannelRotationResult(
            newRevision = nextRevision,
            dndOverrideLostChannelIds = lostKeys,
        )
    }

    /**
     * Snapshots DND bypass state for both standard and VIP incoming voice call channels, rotates
     * them from [previousRevision] to `previousRevision + 1`, persists the new revision in [prefs],
     * and reports any lost standard/VIP DND keys via [onDndOverrideLost].
     */
    fun rotateIncomingVoiceCallChannel(
        context: Context,
        prefs: Prefs,
        previousRevision: Int,
        toneUri: String?,
        onDndOverrideLost: (Set<String>) -> Unit = { lost ->
            val _ = mergeDndOverrideLostChannelIds(prefs, lost)
        },
    ): ChannelRotationResult {
        val normalizedPrevious = previousRevision
            .coerceAtLeast(VoiceCallNotifications.DEFAULT_INCOMING_CALL_CHANNEL_REVISION)
        val hadDndOverride = priorChannelCanBypassDnd(
            context = context,
            versionedChannelId = VoiceCallNotifications.incomingCallChannelId(normalizedPrevious),
        )
        val hadVipDndOverride = priorChannelCanBypassDnd(
            context = context,
            versionedChannelId = VoiceCallNotifications.incomingCallChannelId(
                revision = normalizedPrevious,
                isVipCaller = true,
            ),
        )
        val nextRevision = normalizedPrevious + 1
        val _ = VoiceCallNotifications.rotateIncomingCallChannel(
            context = context,
            previousRevision = normalizedPrevious,
            newRevision = nextRevision,
            toneUri = toneUri,
        )
        prefs.incomingVoiceCallChannelRevision = nextRevision
        val lostKeys = LinkedHashSet<String>(2).apply {
            if (hadDndOverride) {
                val _ = add(Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID)
            }
            if (hadVipDndOverride) {
                val _ = add(Prefs.VIP_INCOMING_VOICE_CALL_TONE_CHANNEL_ID)
            }
        }
        if (lostKeys.isNotEmpty()) {
            onDndOverrideLost(lostKeys)
        }
        return ChannelRotationResult(
            newRevision = nextRevision,
            dndOverrideLostChannelIds = lostKeys,
        )
    }

    /**
     * Snapshots DND bypass state for both standard and VIP missed voice call channels, rotates
     * them from [previousRevision] to `previousRevision + 1`, persists the new revision in [prefs],
     * and reports any lost standard/VIP DND keys via [onDndOverrideLost].
     */
    fun rotateMissedVoiceCallChannel(
        context: Context,
        prefs: Prefs,
        previousRevision: Int,
        toneUri: String?,
        onDndOverrideLost: (Set<String>) -> Unit = { lost ->
            val _ = mergeDndOverrideLostChannelIds(prefs, lost)
        },
    ): ChannelRotationResult {
        val normalizedPrevious = previousRevision
            .coerceAtLeast(VoiceCallNotifications.DEFAULT_MISSED_CALL_CHANNEL_REVISION)
        val hadDndOverride = priorChannelCanBypassDnd(
            context = context,
            versionedChannelId = VoiceCallNotifications.missedCallChannelId(normalizedPrevious),
        )
        val hadVipDndOverride = priorChannelCanBypassDnd(
            context = context,
            versionedChannelId = VoiceCallNotifications.missedCallChannelId(
                revision = normalizedPrevious,
                isVipCaller = true,
            ),
        )
        val nextRevision = normalizedPrevious + 1
        val _ = VoiceCallNotifications.rotateMissedCallChannel(
            context = context,
            previousRevision = normalizedPrevious,
            newRevision = nextRevision,
            toneUri = toneUri,
        )
        prefs.missedVoiceCallChannelRevision = nextRevision
        val lostKeys = LinkedHashSet<String>(2).apply {
            if (hadDndOverride) {
                val _ = add(Prefs.MISSED_VOICE_CALL_TONE_CHANNEL_ID)
            }
            if (hadVipDndOverride) {
                val _ = add(Prefs.VIP_MISSED_VOICE_CALL_TONE_CHANNEL_ID)
            }
        }
        if (lostKeys.isNotEmpty()) {
            onDndOverrideLost(lostKeys)
        }
        return ChannelRotationResult(
            newRevision = nextRevision,
            dndOverrideLostChannelIds = lostKeys,
        )
    }

    /**
     * Snapshots DND bypass state for the app updates channel, rotates it from [previousRevision]
     * to `previousRevision + 1`, persists the new revision in [prefs], and reports any lost DND
     * key via [onDndOverrideLost].
     */
    fun rotateAppUpdatesChannel(
        context: Context,
        prefs: Prefs,
        previousRevision: Int,
        toneUri: String?,
        onDndOverrideLost: (Set<String>) -> Unit = { lost ->
            val _ = mergeDndOverrideLostChannelIds(prefs, lost)
        },
    ): ChannelRotationResult {
        val normalizedPrevious = previousRevision
            .coerceAtLeast(UpdateNotifications.DEFAULT_CHANNEL_REVISION)
        val hadDndOverride = priorChannelCanBypassDnd(
            context = context,
            versionedChannelId = UpdateNotifications.channelId(normalizedPrevious),
        )
        val nextRevision = normalizedPrevious + 1
        val _ = UpdateNotifications.rotateChannel(
            context = context,
            previousRevision = normalizedPrevious,
            newRevision = nextRevision,
            toneUri = toneUri,
        )
        prefs.appUpdatesChannelRevision = nextRevision
        val lostKeys = if (hadDndOverride) setOf(Prefs.APP_UPDATES_TONE_CHANNEL_ID) else emptySet()
        if (lostKeys.isNotEmpty()) {
            onDndOverrideLost(lostKeys)
        }
        return ChannelRotationResult(
            newRevision = nextRevision,
            dndOverrideLostChannelIds = lostKeys,
        )
    }
}
