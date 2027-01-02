package app.linkpoint.viewer.notifications

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.net.toUri
import app.linkpoint.core.RlvaImGate
import app.linkpoint.viewer.AndroidBackgroundNotificationPoster
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.LocalizedContextProvider
import app.linkpoint.viewer.NotificationDeepLink
import app.linkpoint.viewer.NotificationDestination
import app.linkpoint.viewer.RlvaPrivacyRedactor
import app.linkpoint.viewer.calendar.EventReminderScheduler
import app.linkpoint.viewer.data.ImInboxTriageStore
import app.linkpoint.viewer.data.ImThreadSnooze
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.accountNotificationChannelRevision
import app.linkpoint.viewer.data.loadCustomGrids
import app.linkpoint.viewer.data.loadSavedAccounts
import app.linkpoint.viewer.data.notificationChannelRevision
import app.linkpoint.viewer.data.notificationToneUri
import app.linkpoint.viewer.data.notifyPrivateIm
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerResourceBridge
import kotlinx.coroutines.CancellationException
import java.io.File
import java.util.UUID

/**
 * Schedules, cancels, and delivers local follow-up notifications for snoozed 1-to-1 IM threads
 * using [AlarmManager] with automatic fallback to inexact `setAndAllowWhileIdle` when exact-alarm
 * permission is unavailable.
 */
object ImSnoozeReminderScheduler {
    const val STORE_DIR_NAME = "im_inbox_triage"
    private const val NOTIFICATION_ID_BASE = 56_000
    private const val NOTIFICATION_ID_MASK = 0x3FFF
    private const val ALARM_REQUEST_CODE_BASE = 820_000
    private const val CONTENT_REQUEST_CODE_BASE = 840_000

    fun defaultStore(
        context: Context,
        maxBookmarksPerAccount: Int = ImInboxTriageStore.DEFAULT_MAX_BOOKMARKS_PER_ACCOUNT,
        maxTotalBytes: Long = ImInboxTriageStore.DEFAULT_MAX_TOTAL_BYTES,
    ): ImInboxTriageStore {
        val appContext = context.applicationContext ?: context
        return ImInboxTriageStore(
            rootDir = File(appContext.filesDir, STORE_DIR_NAME),
            maxBookmarksPerAccount = maxBookmarksPerAccount,
            maxTotalBytes = maxTotalBytes,
        )
    }

    fun alarmIntentUri(accountScope: String, peerId: UUID): Uri = "linkpoint://im-snooze/${Uri.encode(accountScope)}/$peerId".toUri()

    fun notificationIdFor(accountScope: String, peerId: UUID): Int {
        val hash = ("$accountScope:$peerId").hashCode() and NOTIFICATION_ID_MASK
        return NOTIFICATION_ID_BASE + hash
    }

    private fun alarmRequestCode(accountScope: String, peerId: UUID): Int {
        val hash = ("$accountScope:$peerId").hashCode() and NOTIFICATION_ID_MASK
        return ALARM_REQUEST_CODE_BASE + hash
    }

    private fun contentRequestCode(accountScope: String, peerId: UUID): Int {
        val hash = ("$accountScope:$peerId").hashCode() and NOTIFICATION_ID_MASK
        return CONTENT_REQUEST_CODE_BASE + hash
    }

    fun buildAlarmPendingIntent(
        context: Context,
        snooze: ImThreadSnooze,
    ): PendingIntent {
        val appContext = context.applicationContext ?: context
        val intent = Intent(appContext, ImSnoozeReminderReceiver::class.java).apply {
            action = ImSnoozeReminderReceiver.ACTION_FIRE_IM_SNOOZE
            data = alarmIntentUri(snooze.accountScope, snooze.peerId)
            putExtra(ImSnoozeReminderReceiver.EXTRA_ACCOUNT_SCOPE, snooze.accountScope)
            putExtra(ImSnoozeReminderReceiver.EXTRA_PEER_ID, snooze.peerId.toString())
            putExtra(ImSnoozeReminderReceiver.EXTRA_PEER_NAME, snooze.peerName)
            putExtra(ImSnoozeReminderReceiver.EXTRA_PREVIEW, snooze.preview)
            putExtra(ImSnoozeReminderReceiver.EXTRA_SNOOZE_UNTIL_MS, snooze.snoozeUntilMs)
        }
        return PendingIntent.getBroadcast(
            appContext,
            alarmRequestCode(snooze.accountScope, snooze.peerId),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun buildCancelPendingIntent(
        context: Context,
        accountScope: String,
        peerId: UUID,
    ): PendingIntent? {
        val appContext = context.applicationContext ?: context
        val intent = Intent(appContext, ImSnoozeReminderReceiver::class.java).apply {
            action = ImSnoozeReminderReceiver.ACTION_FIRE_IM_SNOOZE
            data = alarmIntentUri(accountScope, peerId)
            putExtra(ImSnoozeReminderReceiver.EXTRA_ACCOUNT_SCOPE, accountScope)
            putExtra(ImSnoozeReminderReceiver.EXTRA_PEER_ID, peerId.toString())
        }
        return PendingIntent.getBroadcast(
            appContext,
            alarmRequestCode(accountScope, peerId),
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /**
     * Schedules an [AlarmManager] alert for [snooze].
     *
     * Never throws or blocks persistence when exact-alarm or notification permissions are missing;
     * falls back cleanly to inexact `setAndAllowWhileIdle`.
     *
     * @return `true` if exact alarm scheduling was used, `false` if inexact fallback was used or
     * [AlarmManager] was unavailable.
     */
    fun schedule(
        context: Context,
        snooze: ImThreadSnooze,
        nowMs: Long = System.currentTimeMillis(),
        sdkInt: Int = Build.VERSION.SDK_INT,
    ): Boolean {
        val appContext = context.applicationContext ?: context
        val alarmManager = appContext.getSystemService(AlarmManager::class.java) ?: return false
        val triggerAtMs = snooze.snoozeUntilMs.coerceAtLeast(nowMs + 1_000L)
        val pi = buildAlarmPendingIntent(appContext, snooze)
        val useExact = EventReminderScheduler.canScheduleExactAlarms(appContext, sdkInt)
        val exactUsed = if (useExact) {
            try {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
                true
            } catch (_: SecurityException) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
                false
            }
        } else {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
            false
        }
        val _ = EventReminderScheduler.syncBootReceiverState(appContext, nowMs = nowMs)
        return exactUsed
    }

    /** Cancels any pending [AlarmManager] alert and active snooze notification for [peerId]. */
    fun cancel(
        context: Context,
        accountScope: String,
        peerId: UUID,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val appContext = context.applicationContext ?: context
        val alarmManager = appContext.getSystemService(AlarmManager::class.java)
        val existingPi = buildCancelPendingIntent(appContext, accountScope, peerId)
        if (existingPi != null) {
            alarmManager?.cancel(existingPi)
            existingPi.cancel()
        }
        val nm = appContext.getSystemService(NotificationManager::class.java)
        nm?.cancel(notificationIdFor(accountScope, peerId))
        val _ = EventReminderScheduler.syncBootReceiverState(appContext, nowMs = nowMs)
    }

    /** Returns `true` when any account has a future IM snooze alarm pending. */
    fun hasFutureSnoozes(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
        store: ImInboxTriageStore = defaultStore(context),
    ): Boolean = store.hasFutureSnoozes(nowMs)

    /**
     * Reschedules all future IM snooze alarms across all persisted accounts (called after device
     * boot, package update, or exact-alarm permission changes), and delivers overdue undelivered
     * reminders.
     */
    fun rescheduleAllFutureSnoozes(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
        sdkInt: Int = Build.VERSION.SDK_INT,
        store: ImInboxTriageStore = defaultStore(context),
    ): Int {
        val appContext = context.applicationContext ?: context
        val allSnoozes = store.loadAllPendingSnoozes()
        var handled = 0
        for (snooze in allSnoozes) {
            if (snooze.snoozeUntilMs > nowMs) {
                val _ = schedule(appContext, snooze, nowMs = nowMs, sdkInt = sdkInt)
                handled++
            } else {
                val alreadyDelivered = snooze.deliveredAtMs > 0L && snooze.deliveredAtMs >= snooze.snoozeUntilMs
                if (!alreadyDelivered) {
                    val _ = deliverSnoozeNotification(appContext, snooze)
                    handled++
                }
                val _ = store.unsnoozeThread(snooze.accountScope, snooze.peerId)
            }
        }
        return handled
    }

    /**
     * Posts a local follow-up notification for a due snoozed IM thread with a deep link to
     * [NotificationDestination.PRIVATE_IM]. Respects `POST_NOTIFICATIONS`, `Prefs.notifyPrivateIm`,
     * Busy/DND suppression, foreground silent delivery, account-scoped RLVA IM/name-redaction
     * settings, Privacy Shield (including cold-start fallback), and per-account channels & tones.
     */
    fun deliverSnoozeNotification(
        context: Context,
        snooze: ImThreadSnooze,
    ): Boolean {
        val appContext = context.applicationContext ?: context
        if (!EventReminderScheduler.hasNotificationPermission(appContext)) return false
        val nm = appContext.getSystemService(NotificationManager::class.java) ?: return false

        val prefs = runCatching { Prefs(appContext) }
            .onFailure { throwable -> if (throwable is CancellationException) throw throwable }
            .getOrNull()
        val host = ViewerHostBridge.hostOrNull(appContext)

        val notifyPrivateImEnabled = runCatching { prefs?.notifyPrivateIm ?: true }
            .onFailure { throwable -> if (throwable is CancellationException) throw throwable }
            .getOrDefault(true)
        if (!notifyPrivateImEnabled || host?.notifyPrivateIm?.value == false) return false
        if (host?.session?.doNotDisturb?.value == true) return false
        val silent = host?.appInForeground?.value == true

        val snoozeScope = snooze.accountScope.trim().takeIf { it.isNotEmpty() }
        val activeScope = host?.activeAccountKey()?.trim()?.takeIf { it.isNotEmpty() }
        val rlvaHost = host?.takeIf {
            it.rlvaEnabled.value &&
                (snoozeScope == null || (activeScope != null && snoozeScope.equals(activeScope, ignoreCase = true)))
        }

        if (rlvaHost != null) {
            val peerName = snooze.peerName.takeIf { it.isNotBlank() }
            if (!RlvaImGate.canReceiveIm(rlvaHost.session.rlva, snooze.peerId, peerName)) {
                return false
            }
        }
        val privacyShieldActive = if (host != null) {
            host.privacyShieldState.value.isActive
        } else {
            runCatching {
                appContext
                    .getSharedPreferences(Prefs.PREFS_NAME, Context.MODE_PRIVATE)
                    .getBoolean(Prefs.KEY_PRIVACY_SHIELD_MANUAL_ENABLED, false)
            }.onFailure { throwable ->
                if (throwable is CancellationException) throw throwable
            }.getOrDefault(false)
        }
        val rlvaHideNames = if (rlvaHost != null) {
            val policy = RlvaPrivacyRedactor.resolve(rlvaEnabled = true, rlva = rlvaHost.session.rlva)
            policy.hideNames && !policy.canShowNameFor(snooze.peerId)
        } else {
            false
        }
        val redactNames = privacyShieldActive || rlvaHideNames

        val localized = LocalizedContextProvider.wrap(appContext)
        val residentFallback = ViewerResourceBridge.getStringByName(
            localized,
            "notif_fallback_resident",
            "Resident",
        )
        val visiblePeerName = if (redactNames) {
            residentFallback
        } else {
            snooze.peerName.ifBlank { residentFallback }
        }
        val title = ViewerResourceBridge.getStringByName(
            localized,
            "chat_im_snooze_notification_title",
            "IM follow-up: %1\$s",
            visiblePeerName,
        )
        val body = if (redactNames) {
            ViewerResourceBridge.getStringByName(
                localized,
                "chat_im_snooze_notification_redacted_body",
                "Snoozed conversation reminder",
            )
        } else {
            snooze.preview.ifBlank {
                ViewerResourceBridge.getStringByName(
                    localized,
                    "chat_im_snooze_notification_default_body",
                    "Tap to open conversation",
                )
            }
        }

        val channelId = ensurePrivateImChannel(
            context = appContext,
            nm = nm,
            localized = localized,
            accountScope = snoozeScope,
            prefs = prefs,
        )
        val launchIntent = ViewerHostBridge.mainActivityIntent(appContext).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )
            val deepLink = NotificationDeepLink(
                destination = NotificationDestination.PRIVATE_IM,
                targetId = snooze.peerId,
                displayName = visiblePeerName.takeUnless { redactNames },
                accountScope = snoozeScope,
            )
            val _ = deepLink.applyToIntent(this)
        }
        val contentPi = PendingIntent.getActivity(
            appContext,
            contentRequestCode(snooze.accountScope, snooze.peerId),
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(localized, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setSilent(silent)
            .setAutoCancel(true)
            .setContentIntent(contentPi)
            .build()

        return try {
            nm.notify(notificationIdFor(snooze.accountScope, snooze.peerId), notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    private fun ensurePrivateImChannel(
        context: Context,
        nm: NotificationManager,
        localized: Context,
        accountScope: String?,
        prefs: Prefs?,
    ): String {
        val host = ViewerHostBridge.hostOrNull(context)
        host?.backgroundNotifications?.ensureChannelsRegistered(localized)
        val privateIm = BackgroundNotificationChannel.PRIVATE_IM
        val globalToneUri = runCatching {
            prefs?.notificationToneUri(privateIm.channelId)
        }.onFailure { throwable ->
            if (throwable is CancellationException) throw throwable
        }.getOrNull()

        val matchingProfile = if (accountScope != null && prefs != null) {
            runCatching {
                val customGrids = prefs.loadCustomGrids()
                prefs.loadSavedAccounts().firstOrNull { profile ->
                    prefs.canonicalAccountScope(profile.gridKey, profile.residentName, customGrids)
                        .equals(accountScope, ignoreCase = true)
                }
            }.onFailure { throwable ->
                if (throwable is CancellationException) throw throwable
            }.getOrNull()
        } else {
            null
        }

        if (accountScope != null && matchingProfile != null && matchingProfile.useDistinctNotificationGroup) {
            val groupId = BackgroundNotificationChannel.accountGroupId(accountScope)
            val badge = matchingProfile.sanitizedRoleBadge()
            val groupLabel = if (badge != null) {
                "${matchingProfile.residentName} ($badge)"
            } else {
                matchingProfile.residentName
            }.trim().ifBlank { accountScope }
            val _ = runCatching {
                nm.createNotificationChannelGroup(NotificationChannelGroup(groupId, groupLabel))
            }.onFailure { throwable ->
                if (throwable is CancellationException) throw throwable
            }
            val accountRevision = runCatching {
                prefs?.accountNotificationChannelRevision(accountScope, privateIm.channelId) ?: 1
            }.onFailure { throwable ->
                if (throwable is CancellationException) throw throwable
            }.getOrDefault(1).coerceAtLeast(1)
            val scopedChannelId = privateIm.accountScopedChannelId(accountScope, accountRevision)
            if (nm.getNotificationChannel(scopedChannelId) == null) {
                val effectiveToneUri = matchingProfile.notificationToneUri ?: globalToneUri
                val channel = NotificationChannel(
                    scopedChannelId,
                    localized.getString(privateIm.displayNameRes),
                    privateIm.importance,
                ).apply {
                    description = localized.getString(privateIm.descriptionRes)
                    group = groupId
                    setShowBadge(privateIm.showBadge)
                    setAllowBubbles(true)
                    AndroidBackgroundNotificationPoster.applyChannelSound(
                        toneUri = effectiveToneUri,
                        setSound = { soundUri, attrs -> setSound(soundUri, attrs) },
                        resolveSound = { tone -> AndroidBackgroundNotificationPoster.resolveSoundUri(context, tone) },
                        audioAttributes = AndroidBackgroundNotificationPoster::notificationAudioAttributes,
                    )
                }
                nm.createNotificationChannel(channel)
            }
            return scopedChannelId
        }

        val revision = runCatching {
            prefs?.notificationChannelRevision(privateIm.channelId) ?: 1
        }.onFailure { throwable ->
            if (throwable is CancellationException) throw throwable
        }.getOrDefault(1).coerceAtLeast(1)
        val channelId = privateIm.versionedChannelId(revision)
        if (nm.getNotificationChannel(channelId) == null) {
            val channel = NotificationChannel(
                channelId,
                localized.getString(privateIm.displayNameRes),
                privateIm.importance,
            ).apply {
                description = localized.getString(privateIm.descriptionRes)
                setShowBadge(privateIm.showBadge)
                setAllowBubbles(true)
                AndroidBackgroundNotificationPoster.applyChannelSound(
                    toneUri = globalToneUri,
                    setSound = { soundUri, attrs -> setSound(soundUri, attrs) },
                    resolveSound = { tone -> AndroidBackgroundNotificationPoster.resolveSoundUri(context, tone) },
                    audioAttributes = AndroidBackgroundNotificationPoster::notificationAudioAttributes,
                )
            }
            nm.createNotificationChannel(channel)
        }
        return channelId
    }
}
