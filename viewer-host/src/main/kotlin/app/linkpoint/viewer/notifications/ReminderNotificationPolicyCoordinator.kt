package app.linkpoint.viewer.notifications

import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import app.linkpoint.viewer.AndroidBackgroundNotificationPoster
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.LocalizedContextProvider
import app.linkpoint.viewer.NotificationChannelRotationCoordinator
import app.linkpoint.viewer.RetiredNotificationChannelCleanupQueue
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.accountNotificationChannelRevision
import app.linkpoint.viewer.data.loadCustomGrids
import app.linkpoint.viewer.data.loadSavedAccounts
import app.linkpoint.viewer.data.notificationChannelRevision
import app.linkpoint.viewer.data.notificationToneUri
import app.linkpoint.viewer.data.pendingNotificationChannelRestoreReconcile
import app.linkpoint.viewer.data.setAccountNotificationChannelRevision
import app.linkpoint.viewer.data.setNotificationChannelRevision
import app.linkpoint.viewer.host.ViewerHostBridge
import kotlinx.coroutines.CancellationException

/**
 * Unified outcome of evaluating reminder audio, mute, Busy/DND, and notification delivery policy.
 */
enum class ReminderDeliveryResult {
    SUPPRESSED_DISABLED,
    SUPPRESSED_BUSY,
    SUPPRESSED_MUTED,
    FOREGROUND_CHIME,
    BACKGROUND_NOTIFICATION,
    PERMISSION_DENIED,
    ;

    /** Whether a reminder was delivered either via foreground chime or background OS notification. */
    val isDelivered: Boolean
        get() = this == FOREGROUND_CHIME || this == BACKGROUND_NOTIFICATION
}

/**
 * Shared reminder delivery gating and cold-start `NotificationChannel` coordinator used by
 * [ImSnoozeReminderScheduler], [app.linkpoint.viewer.calendar.EventReminderNotification], and
 * `ScheduledGroupNoticeCoordinator`.
 */
object ReminderNotificationPolicyCoordinator {

    /**
     * Evaluates the unified local reminder delivery policy in fixed order:
     * 1. [isEnabled] == `false` -> [ReminderDeliveryResult.SUPPRESSED_DISABLED]
     * 2. [isBusy] == `true` -> [ReminderDeliveryResult.SUPPRESSED_BUSY]
     * 3. [isMuted] == `true` -> [ReminderDeliveryResult.SUPPRESSED_MUTED]
     * 4. [isInForeground] == `true` -> plays [playForegroundChime], posts silent shade alert
     *    (`postNotification(true)`), returns [ReminderDeliveryResult.FOREGROUND_CHIME]
     * 5. Background / cold start -> posts audible alert (`postNotification(false)`), returns
     *    [ReminderDeliveryResult.BACKGROUND_NOTIFICATION] if posted or
     *    [ReminderDeliveryResult.PERMISSION_DENIED] otherwise.
     */
    fun deliver(
        isEnabled: Boolean,
        isBusy: Boolean,
        isMuted: Boolean = false,
        isInForeground: Boolean,
        playForegroundChime: () -> Unit = {},
        postNotification: (silent: Boolean) -> Boolean,
    ): ReminderDeliveryResult {
        if (!isEnabled) return ReminderDeliveryResult.SUPPRESSED_DISABLED
        if (isBusy) return ReminderDeliveryResult.SUPPRESSED_BUSY
        if (isMuted) return ReminderDeliveryResult.SUPPRESSED_MUTED
        if (isInForeground) {
            playForegroundChime()
            val _ = postNotification(true)
            return ReminderDeliveryResult.FOREGROUND_CHIME
        }
        return if (postNotification(false)) {
            ReminderDeliveryResult.BACKGROUND_NOTIFICATION
        } else {
            ReminderDeliveryResult.PERMISSION_DENIED
        }
    }

    /**
     * Returns `true` when [Prefs.pendingNotificationChannelRestoreReconcile] indicates a restore
     * sound reconciliation is pending.
     */
    fun shouldReconcileSoundMismatch(context: Context): Boolean = runCatching {
        Prefs(context).pendingNotificationChannelRestoreReconcile
    }.onFailure { throwable ->
        if (throwable is CancellationException) throw throwable
    }.getOrDefault(false)

    /**
     * Ensures the active versioned Android [NotificationChannel] for [channel] is registered,
     * resolving either an account-scoped channel (`acct_<scope>_<channel>_v<rev>`) when
     * [accountScope] has a distinct notification group enabled for an account-scoped channel or the
     * global channel (`<channel>_v<rev>`) otherwise.
     *
     * Applies the stored tri-state tone preference (`null` = Default, [Prefs.NOTIFICATION_TONE_SILENT]
     * = Silent, or custom URI) via [AndroidBackgroundNotificationPoster.applyChannelSound], handles
     * restore-time sound mismatch rotation via [NotificationChannelRotationCoordinator], and drains
     * [RetiredNotificationChannelCleanupQueue].
     */
    fun ensureChannel(
        context: Context,
        channel: BackgroundNotificationChannel,
        accountScope: String? = null,
        resolveSound: (String?) -> Uri? = { uri -> AndroidBackgroundNotificationPoster.resolveSoundUri(context, uri) },
        reconcileSoundMismatch: Boolean = false,
    ): String {
        val prefs = runCatching { Prefs(context) }
            .onFailure { throwable -> if (throwable is CancellationException) throw throwable }
            .getOrNull()
        val host = ViewerHostBridge.hostOrNull(context)
        val target = resolveChannelTarget(
            prefs = prefs,
            host = host,
            channel = channel,
            accountScope = accountScope,
        )
        val nm = context.getSystemService(NotificationManager::class.java) ?: return target.channelId
        val localized = LocalizedContextProvider.wrap(context)
        if (target.groupId != null) {
            val groupName = target.groupDisplayName?.takeIf { it.isNotBlank() } ?: target.accountScope.orEmpty()
            val _ = runCatching {
                nm.createNotificationChannelGroup(NotificationChannelGroup(target.groupId, groupName))
            }.onFailure { throwable ->
                if (throwable is CancellationException) throw throwable
            }
        }

        val existing = runCatching { nm.getNotificationChannel(target.channelId) }
            .onFailure { throwable -> if (throwable is CancellationException) throw throwable }
            .getOrNull()
        val soundMismatched = reconcileSoundMismatch &&
            existing != null &&
            !AndroidBackgroundNotificationPoster.channelSoundMatches(
                existingSound = existing.sound,
                expectedToneUri = target.toneUri,
                resolveSound = resolveSound,
            )

        if (soundMismatched) {
            val rotatedChannelId = rotateMismatchedChannel(
                context = context,
                nm = nm,
                localized = localized,
                prefs = prefs,
                host = host,
                channel = channel,
                target = target,
                existing = existing,
                resolveSound = resolveSound,
            )
            val _ = RetiredNotificationChannelCleanupQueue.drain(
                context = context,
                protectedChannelIds = setOf(rotatedChannelId),
                prefs = prefs,
            )
            return rotatedChannelId
        }

        createReminderChannel(
            nm = nm,
            localized = localized,
            channel = channel,
            channelId = target.channelId,
            sourceChannel = existing,
            preserveExistingSound = true,
            toneUri = target.toneUri,
            groupId = target.groupId,
            resolveSound = resolveSound,
        )
        val _ = RetiredNotificationChannelCleanupQueue.drain(
            context = context,
            protectedChannelIds = setOf(target.channelId),
            prefs = prefs,
        )
        return target.channelId
    }

    private data class ResolvedChannelTarget(
        val channelId: String,
        val revision: Int,
        val toneUri: String?,
        val accountScope: String? = null,
        val groupId: String? = null,
        val groupDisplayName: String? = null,
    )

    private fun resolveChannelTarget(
        prefs: Prefs?,
        host: ViewerHost?,
        channel: BackgroundNotificationChannel,
        accountScope: String?,
    ): ResolvedChannelTarget {
        val globalToneUri = runCatching { prefs?.notificationToneUri(channel.channelId) }
            .onFailure { throwable -> if (throwable is CancellationException) throw throwable }
            .getOrNull()
        val cleanScope = accountScope?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanScope != null && channel.isAccountScopedHighSignal && prefs != null) {
            val profile = findSavedAccountProfile(prefs, host, cleanScope)
            if (profile != null && profile.useDistinctNotificationGroup) {
                val revision = runCatching {
                    prefs.accountNotificationChannelRevision(cleanScope, channel.channelId)
                }.onFailure { throwable ->
                    if (throwable is CancellationException) throw throwable
                }.getOrDefault(1).coerceAtLeast(1)
                val badge = profile.sanitizedRoleBadge()
                val displayName = if (badge != null) "${profile.residentName} ($badge)" else profile.residentName
                return ResolvedChannelTarget(
                    channelId = channel.accountScopedChannelId(cleanScope, revision),
                    revision = revision,
                    toneUri = profile.notificationToneUri ?: globalToneUri,
                    accountScope = cleanScope,
                    groupId = BackgroundNotificationChannel.accountGroupId(cleanScope),
                    groupDisplayName = displayName,
                )
            }
        }
        val revision = (
            runCatching { prefs?.notificationChannelRevision(channel.channelId) }
                .onFailure { throwable -> if (throwable is CancellationException) throw throwable }
                .getOrNull() ?: 1
            ).coerceAtLeast(1)
        return ResolvedChannelTarget(
            channelId = channel.versionedChannelId(revision),
            revision = revision,
            toneUri = globalToneUri,
        )
    }

    private fun findSavedAccountProfile(
        prefs: Prefs,
        host: ViewerHost?,
        accountScope: String,
    ): SavedAccountProfile? {
        val profiles = runCatching {
            host?.savedAccounts?.value?.ifEmpty { prefs.loadSavedAccounts() } ?: prefs.loadSavedAccounts()
        }.onFailure { throwable ->
            if (throwable is CancellationException) throw throwable
        }.getOrDefault(emptyList())
        val customGrids = runCatching { prefs.loadCustomGrids() }
            .onFailure { throwable -> if (throwable is CancellationException) throw throwable }
            .getOrDefault(emptyList())
        return profiles.firstOrNull { profile ->
            prefs.canonicalAccountScope(profile.gridKey, profile.residentName, customGrids)
                .equals(accountScope, ignoreCase = true) ||
                profile.normalizedIdentity().equals(accountScope, ignoreCase = true)
        }
    }

    private fun rotateMismatchedChannel(
        context: Context,
        nm: NotificationManager,
        localized: Context,
        prefs: Prefs?,
        host: ViewerHost?,
        channel: BackgroundNotificationChannel,
        target: ResolvedChannelTarget,
        existing: NotificationChannel,
        resolveSound: (String?) -> Uri?,
    ): String {
        val onDndLost: (Set<String>) -> Unit = { lost ->
            if (prefs != null) {
                val _ = runCatching {
                    val _ = NotificationChannelRotationCoordinator.mergeDndOverrideLostChannelIds(
                        prefs = prefs,
                        newlyLostChannelIds = lost,
                    )
                }.onFailure { throwable ->
                    if (throwable is CancellationException) throw throwable
                }
            }
            host?.recordDndOverrideLostChannelIds(lost)
        }

        val scopedAccount = target.accountScope
        if (scopedAccount != null) {
            val result = NotificationChannelRotationCoordinator.rotateAccountBackgroundChannel(
                context = context,
                prefs = prefs,
                accountScope = scopedAccount,
                channel = channel,
                previousRevision = target.revision,
                toneUri = target.toneUri,
                rotateChannel = { scope, ch, prevRev, nextRev, uri ->
                    val oldId = ch.accountScopedChannelId(scope, prevRev)
                    val nextId = ch.accountScopedChannelId(scope, nextRev)
                    createReminderChannel(
                        nm = nm,
                        localized = localized,
                        channel = ch,
                        channelId = nextId,
                        sourceChannel = existing,
                        preserveExistingSound = false,
                        toneUri = uri,
                        groupId = target.groupId,
                        resolveSound = resolveSound,
                    )
                    RetiredNotificationChannelCleanupQueue.retireChannel(
                        context = context,
                        channelId = oldId,
                        protectedChannelId = nextId,
                        prefs = prefs,
                    )
                },
                persistRevision = { nextRevision ->
                    val _ = runCatching {
                        prefs?.setAccountNotificationChannelRevision(scopedAccount, channel.channelId, nextRevision)
                    }.onFailure { throwable ->
                        if (throwable is CancellationException) throw throwable
                    }
                },
                onDndOverrideLost = onDndLost,
            )
            return channel.accountScopedChannelId(scopedAccount, result.newRevision)
        }

        val result = NotificationChannelRotationCoordinator.rotateBackgroundChannel(
            context = context,
            prefs = prefs,
            channel = channel,
            previousRevision = target.revision,
            toneUri = target.toneUri,
            rotateChannel = { ch, prevRev, nextRev, uri ->
                val oldId = ch.versionedChannelId(prevRev)
                val nextId = ch.versionedChannelId(nextRev)
                createReminderChannel(
                    nm = nm,
                    localized = localized,
                    channel = ch,
                    channelId = nextId,
                    sourceChannel = existing,
                    preserveExistingSound = false,
                    toneUri = uri,
                    groupId = null,
                    resolveSound = resolveSound,
                )
                RetiredNotificationChannelCleanupQueue.retireChannel(
                    context = context,
                    channelId = oldId,
                    protectedChannelId = nextId,
                    prefs = prefs,
                )
            },
            persistRevision = { nextRevision ->
                val _ = runCatching {
                    prefs?.setNotificationChannelRevision(channel.channelId, nextRevision)
                }.onFailure { throwable ->
                    if (throwable is CancellationException) throw throwable
                }
            },
            onDndOverrideLost = onDndLost,
        )
        host?.syncNotificationChannelRevision(channel, result.newRevision)
        return channel.versionedChannelId(result.newRevision)
    }

    private fun createReminderChannel(
        nm: NotificationManager,
        localized: Context,
        channel: BackgroundNotificationChannel,
        channelId: String,
        sourceChannel: NotificationChannel?,
        preserveExistingSound: Boolean,
        toneUri: String?,
        groupId: String?,
        resolveSound: (String?) -> Uri?,
    ) {
        val created = NotificationChannel(
            channelId,
            localized.getString(channel.displayNameRes),
            sourceChannel?.importance ?: channel.importance,
        ).apply {
            description = localized.getString(channel.descriptionRes)
            if (!groupId.isNullOrBlank()) {
                group = groupId
            }
            if (sourceChannel != null) {
                val shouldVibrate = sourceChannel.shouldVibrate()
                enableVibration(shouldVibrate)
                val pattern = sourceChannel.vibrationPattern
                if (shouldVibrate && pattern != null && pattern.isNotEmpty()) {
                    vibrationPattern = pattern.copyOf()
                }
                lightColor = sourceChannel.lightColor
                enableLights(sourceChannel.shouldShowLights())
                lockscreenVisibility = sourceChannel.lockscreenVisibility
                setShowBadge(sourceChannel.canShowBadge())
                setAllowBubbles(sourceChannel.canBubble())
            } else {
                setShowBadge(channel.showBadge)
                if (channel == BackgroundNotificationChannel.PRIVATE_IM) {
                    setAllowBubbles(true)
                }
            }
            if (sourceChannel != null && preserveExistingSound) {
                setSound(sourceChannel.sound, sourceChannel.audioAttributes)
            } else {
                AndroidBackgroundNotificationPoster.applyChannelSound(
                    toneUri = toneUri,
                    setSound = { soundUri, attrs -> setSound(soundUri, attrs) },
                    resolveSound = resolveSound,
                    audioAttributes = AndroidBackgroundNotificationPoster::notificationAudioAttributes,
                )
            }
        }
        val _ = runCatching { nm.createNotificationChannel(created) }
            .onFailure { throwable -> if (throwable is CancellationException) throw throwable }
    }
}
