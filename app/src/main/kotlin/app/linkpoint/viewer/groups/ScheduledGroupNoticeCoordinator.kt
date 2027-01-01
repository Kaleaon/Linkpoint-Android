package app.linkpoint.viewer.groups

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.AndroidBackgroundNotificationPoster
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.LocalizedContextProvider
import app.linkpoint.viewer.NotificationChannelRotationCoordinator
import app.linkpoint.viewer.NotificationDeepLink
import app.linkpoint.viewer.NotificationDestination
import app.linkpoint.viewer.NotificationPrivacyPolicy
import app.linkpoint.viewer.PrivacyShieldPolicy
import app.linkpoint.viewer.R
import app.linkpoint.viewer.RetiredNotificationChannelCleanupQueue
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.calendar.EventReminderScheduler
import app.linkpoint.viewer.data.GroupNoticeComposerStore
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.ScheduledGroupNotice
import app.linkpoint.viewer.data.ScheduledNoticeFailureCode
import app.linkpoint.viewer.data.ScheduledNoticeStatus
import app.linkpoint.viewer.data.notificationChannelRevision
import app.linkpoint.viewer.data.notificationToneUri
import app.linkpoint.viewer.data.notifyScheduledGroupNotices
import app.linkpoint.viewer.data.pendingNotificationChannelRestoreReconcile
import app.linkpoint.viewer.data.setNotificationChannelRevision
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.ui.GroupNoticeAttachmentBlockedReason
import app.linkpoint.viewer.ui.InventoryActionLogic
import kotlinx.coroutines.CancellationException
import java.io.File
import java.util.UUID

/** Minimal abstraction over an active connected viewer session for scheduled notice dispatch. */
interface ScheduledNoticeSessionAdapter {
    val accountScope: String
    val isConnected: Boolean
    val rlvaBlocksShare: Boolean
    val inventoryState: InventoryState
    fun findInventoryItem(itemId: UUID): InventoryItem?
    fun sendGroupNotice(
        groupId: UUID,
        subject: String,
        body: String,
        attachment: InventoryItem?,
    )
}

/** Adapter backed by a live [ViewerHost] without storing credentials or initiating background logins. */
class ViewerHostScheduledNoticeAdapter(
    private val host: ViewerHost,
) : ScheduledNoticeSessionAdapter {
    override val accountScope: String
        get() = ScheduledGroupNoticeCoordinator.resolveAccountScope(host)

    override val isConnected: Boolean
        get() = host.session.state.value == ConnectionState.CONNECTED

    override val rlvaBlocksShare: Boolean
        get() = host.rlvaEnabled.value && !host.session.rlva.canShare()

    override val inventoryState: InventoryState
        get() = host.session.inventory.value

    override fun findInventoryItem(itemId: UUID): InventoryItem? = host.session.inventory.value.findItem(itemId)

    override fun sendGroupNotice(
        groupId: UUID,
        subject: String,
        body: String,
        attachment: InventoryItem?,
    ) {
        host.session.sendGroupNotice(
            groupId = groupId,
            subject = subject,
            body = body,
            attachment = attachment,
        )
    }
}

/** Outcome of evaluating audio & delivery policy for an offline [ScheduledGroupNotice] reminder. */
enum class ScheduledGroupNoticeDeliveryResult {
    SUPPRESSED_DISABLED,
    SUPPRESSED_BUSY,
    FOREGROUND_CHIME,
    BACKGROUND_NOTIFICATION,
    PERMISSION_DENIED,
}

/** Result of processing due scheduled group notices. */
data class ScheduledNoticeDispatchReport(
    val sentCount: Int = 0,
    val queuedOfflineCount: Int = 0,
    val failedCount: Int = 0,
)

/**
 * Coordinates local persistence, WorkManager scheduling, automatic connected dispatch,
 * and offline local reminder notifications for scheduled group notices.
 *
 * Never stores account passwords or triggers silent background logins when offline.
 */
object ScheduledGroupNoticeCoordinator {
    private const val NOTIFICATION_ID_BASE = 54_000
    private const val NOTIFICATION_ID_MASK = 0x3FFF
    private const val REQUEST_CODE_BASE = 740_000
    internal const val WORK_DATA_NOTICE_ID = ScheduledGroupNoticeWorkScheduler.WORK_DATA_NOTICE_ID
    internal const val EXTRA_SCHEDULED_NOTICE_GROUP_ID = "scheduled_notice_group_id"
    internal const val EXTRA_SCHEDULED_NOTICE_ID = "scheduled_notice_id"

    private val storeLock = Any()
    private val hostLock = Any()

    @Volatile
    private var testStoreOverride: GroupNoticeComposerStore? = null

    @Volatile
    private var cachedFallbackStore: GroupNoticeComposerStore? = null

    @Volatile
    private var cachedFallbackRootDir: File? = null

    @Volatile
    private var registeredHost: ViewerHost? = null

    @Volatile
    internal var activeSessionProvider: (() -> ScheduledNoticeSessionAdapter?)? = null

    @Volatile
    internal var hostAdapterFactory: (ViewerHost) -> ScheduledNoticeSessionAdapter = ::ViewerHostScheduledNoticeAdapter

    @Volatile
    internal var notificationPoster: (Context, ScheduledGroupNotice) -> Boolean = ::postOfflineReminderNotification

    @Volatile
    internal var workEnqueuer: (Context, ScheduledGroupNotice, Long) -> Unit = ::enqueueWorkManagerJob

    @Volatile
    internal var workCanceller: (Context, String) -> Unit = ::cancelWorkManagerJob

    @Volatile
    internal var notifyInvokerForTest: ((NotificationManager, Int, android.app.Notification) -> Unit)? = null

    @Volatile
    internal var foregroundChimeInvokerForTest: ((ViewerHost?) -> Unit)? = null

    fun store(context: Context): GroupNoticeComposerStore {
        testStoreOverride?.let { return it }
        registeredHost?.groupNoticeComposerStore?.let { return it }
        ViewerHostBridge.hostOrNull(context)?.groupNoticeComposerStore?.let { return it }
        val expectedRootDir = File(context.applicationContext.filesDir, GroupNoticeComposerStore.DIRECTORY_NAME)
        val existingFallback = cachedFallbackStore
        if (existingFallback != null && cachedFallbackRootDir == expectedRootDir) {
            return existingFallback
        }
        return synchronized(storeLock) {
            testStoreOverride?.let { return@synchronized it }
            registeredHost?.groupNoticeComposerStore?.let { return@synchronized it }
            ViewerHostBridge.hostOrNull(context)?.groupNoticeComposerStore?.let { return@synchronized it }
            val lockedFallback = cachedFallbackStore
            if (lockedFallback != null && cachedFallbackRootDir == expectedRootDir) {
                lockedFallback
            } else {
                GroupNoticeComposerStore(rootDir = expectedRootDir).also {
                    cachedFallbackStore = it
                    cachedFallbackRootDir = expectedRootDir
                }
            }
        }
    }

    internal fun resetForTesting(storeOverride: GroupNoticeComposerStore? = null) {
        synchronized(storeLock) {
            testStoreOverride = storeOverride
            cachedFallbackStore = null
            cachedFallbackRootDir = null
        }
        synchronized(hostLock) {
            registeredHost = null
            activeSessionProvider = null
        }
        hostAdapterFactory = ::ViewerHostScheduledNoticeAdapter
        notificationPoster = ::postOfflineReminderNotification
        workEnqueuer = ::enqueueWorkManagerJob
        workCanceller = ::cancelWorkManagerJob
        notifyInvokerForTest = null
        foregroundChimeInvokerForTest = null
    }

    fun registerActiveHost(host: ViewerHost) {
        synchronized(hostLock) {
            registeredHost = host
            activeSessionProvider = { hostAdapterFactory(host) }
        }
    }

    fun unregisterActiveHost(host: ViewerHost) {
        synchronized(hostLock) {
            if (registeredHost === host) {
                registeredHost = null
                activeSessionProvider = null
            }
        }
    }

    fun clearActiveHost() {
        synchronized(hostLock) {
            registeredHost = null
            activeSessionProvider = null
        }
    }

    fun resolveAccountScope(host: ViewerHost): String = host.activeAccountKey()
        .trim()
        .takeIf { it.isNotEmpty() }
        ?: GroupNoticeComposerStore.DEFAULT_ACCOUNT_SCOPE

    /**
     * Persists a scheduled group notice and enqueues a WorkManager one-time job for [scheduledAtMs].
     */
    fun scheduleNotice(
        context: Context,
        accountScope: String,
        groupId: UUID,
        groupName: String,
        subject: String,
        body: String,
        attachmentItemId: String?,
        attachmentName: String?,
        scheduledAtMs: Long,
        nowMs: Long = System.currentTimeMillis(),
        noticeId: String = UUID.randomUUID().toString(),
    ): ScheduledGroupNotice {
        val cleanSubject = subject.trim()
        require(cleanSubject.isNotEmpty()) { "Notice subject must not be empty" }
        val notice = ScheduledGroupNotice(
            id = noticeId,
            accountScope = accountScope.ifBlank { GroupNoticeComposerStore.DEFAULT_ACCOUNT_SCOPE },
            groupId = groupId.toString(),
            groupName = groupName.trim(),
            subject = cleanSubject,
            body = body.trim(),
            attachmentItemId = attachmentItemId?.takeIf { it.isNotBlank() },
            attachmentName = attachmentName?.takeIf { it.isNotBlank() },
            scheduledAtMs = scheduledAtMs,
            status = ScheduledNoticeStatus.PENDING,
            lastError = null,
            createdAtMs = nowMs,
            sentAtMs = null,
        )
        val saved = store(context).scheduleNotice(notice)
        val delayMs = (scheduledAtMs - nowMs).coerceAtLeast(0L)
        workEnqueuer(context.applicationContext, saved, delayMs)
        return saved
    }

    /** Cancels any pending alarm / legacy WorkManager job and removes [noticeId] from local storage. */
    fun cancelAndDeleteNotice(
        context: Context,
        accountScope: String,
        noticeId: String,
    ): Boolean {
        val deleted = store(context).deleteScheduledNotice(accountScope, noticeId)
        workCanceller(context.applicationContext, noticeId)
        return deleted
    }

    /**
     * Evaluates all due [ScheduledNoticeStatus.PENDING] notices as of [nowMs]:
     * - If an active connected session matches the notice's account scope, validates RLVa and
     *   Copy/Transfer attachment permissions and dispatches immediately via `sendGroupNotice`.
     * - If offline/disconnected, marks the notice [ScheduledNoticeStatus.DUE_OFFLINE] and posts
     *   a local reminder notification so the user can send with one tap after reconnecting.
     */
    fun processDueNotices(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
        sessionOverride: ScheduledNoticeSessionAdapter? = null,
    ): ScheduledNoticeDispatchReport {
        val noticeStore = store(context)
        val dueNotices = noticeStore.loadAllScheduledNotices().filter { notice ->
            notice.status == ScheduledNoticeStatus.PENDING && notice.scheduledAtMs <= nowMs
        }
        if (dueNotices.isEmpty()) return ScheduledNoticeDispatchReport()

        val activeSession = sessionOverride ?: when (val provider = activeSessionProvider) {
            null -> ViewerHostBridge.hostOrNull(context)?.let(hostAdapterFactory)
            else -> provider()
        }
        var sentCount = 0
        var queuedOfflineCount = 0
        var failedCount = 0

        for (notice in dueNotices) {
            val activeScope = activeSession?.accountScope?.trim().orEmpty()
            val activeScopeValid = activeScope.isNotEmpty() &&
                activeScope != GroupNoticeComposerStore.DEFAULT_ACCOUNT_SCOPE
            val sessionMatches = activeSession != null &&
                activeSession.isConnected &&
                activeScopeValid &&
                activeScope == notice.accountScope.trim()
            if (sessionMatches) {
                val result = dispatchWithSession(noticeStore, notice, activeSession, nowMs)
                if (result.isSuccess) {
                    sentCount++
                } else {
                    failedCount++
                }
            } else {
                val updated = noticeStore.updateScheduledNotice(notice.accountScope, notice.id) { current ->
                    current.copy(status = ScheduledNoticeStatus.DUE_OFFLINE, lastError = null)
                }
                if (updated != null) {
                    val _ = notificationPoster(context.applicationContext, updated)
                    queuedOfflineCount++
                }
            }
        }
        val _ = EventReminderScheduler.syncBootReceiverState(context.applicationContext, nowMs = nowMs)
        return ScheduledNoticeDispatchReport(
            sentCount = sentCount,
            queuedOfflineCount = queuedOfflineCount,
            failedCount = failedCount,
        )
    }

    /**
     * Dispatches a single scheduled notice immediately using the active connected [session]
     * (used for one-tap send after reconnect or manual "Send now" in the Notices tab).
     */
    fun sendScheduledNoticeNow(
        context: Context,
        notice: ScheduledGroupNotice,
        session: ScheduledNoticeSessionAdapter,
        nowMs: Long = System.currentTimeMillis(),
    ): Result<Unit> {
        if (!session.isConnected) {
            return Result.failure(IllegalStateException("Not connected"))
        }
        val result = dispatchWithSession(store(context), notice, session, nowMs)
        workCanceller(context.applicationContext, notice.id)
        return result
    }

    private fun dispatchWithSession(
        noticeStore: GroupNoticeComposerStore,
        notice: ScheduledGroupNotice,
        session: ScheduledNoticeSessionAdapter,
        nowMs: Long,
    ): Result<Unit> {
        val groupUuid = runCatching { UUID.fromString(notice.groupId) }.getOrNull()
            ?: return failNotice(
                noticeStore = noticeStore,
                notice = notice,
                failureCode = ScheduledNoticeFailureCode.INVALID_GROUP_ID,
                diagnosticMessage = "Invalid group ID",
            )

        val attachment: InventoryItem? = notice.attachmentItemId?.let { rawId ->
            if (session.rlvaBlocksShare) {
                return failNotice(
                    noticeStore = noticeStore,
                    notice = notice,
                    failureCode = ScheduledNoticeFailureCode.RLVA_RESTRICTED,
                    diagnosticMessage = "RLVa restricts sharing inventory attachments",
                )
            }
            val itemUuid = runCatching { UUID.fromString(rawId) }.getOrNull()
                ?: return failNotice(
                    noticeStore = noticeStore,
                    notice = notice,
                    failureCode = ScheduledNoticeFailureCode.INVALID_ATTACHMENT_ID,
                    diagnosticMessage = "Invalid attachment ID",
                )
            val found = session.findInventoryItem(itemUuid)
                ?: return failNotice(
                    noticeStore = noticeStore,
                    notice = notice,
                    failureCode = ScheduledNoticeFailureCode.ATTACHMENT_NOT_FOUND,
                    diagnosticMessage = "Attached inventory item is no longer available",
                )
            InventoryActionLogic.groupNoticeAttachmentValidationError(
                state = session.inventoryState,
                item = found,
                rlvaAllowsShare = !session.rlvaBlocksShare,
            )?.let { blockedReason ->
                val (failureCode, diagnosticMessage) = blockedReason.toScheduledNoticeFailure()
                return failNotice(
                    noticeStore = noticeStore,
                    notice = notice,
                    failureCode = failureCode,
                    diagnosticMessage = diagnosticMessage,
                )
            }
            found
        }

        return try {
            session.sendGroupNotice(
                groupId = groupUuid,
                subject = notice.subject,
                body = notice.body,
                attachment = attachment,
            )
            val _ = noticeStore.updateScheduledNotice(notice.accountScope, notice.id) { current ->
                current.copy(
                    status = ScheduledNoticeStatus.SENT,
                    lastError = null,
                    lastErrorCode = null,
                    sentAtMs = nowMs,
                )
            }
            Result.success(Unit)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            failNotice(
                noticeStore = noticeStore,
                notice = notice,
                failureCode = ScheduledNoticeFailureCode.SEND_FAILED,
                diagnosticMessage = e.message ?: e::class.simpleName ?: "Send failed",
            )
        }
    }

    private fun GroupNoticeAttachmentBlockedReason.toScheduledNoticeFailure(): Pair<ScheduledNoticeFailureCode, String> = when (this) {
        GroupNoticeAttachmentBlockedReason.RLVA_RESTRICTED ->
            ScheduledNoticeFailureCode.RLVA_RESTRICTED to "Sharing inventory is blocked by RLVa restrictions."

        GroupNoticeAttachmentBlockedReason.LIBRARY_ITEM ->
            ScheduledNoticeFailureCode.ATTACHMENT_LIBRARY_ITEM to "Library items cannot be attached to group notices."

        GroupNoticeAttachmentBlockedReason.CURRENT_OUTFIT_ITEM ->
            ScheduledNoticeFailureCode.ATTACHMENT_CURRENT_OUTFIT_ITEM to "Items in Current Outfit cannot be attached to group notices."

        GroupNoticeAttachmentBlockedReason.TRASH_ITEM ->
            ScheduledNoticeFailureCode.ATTACHMENT_TRASH_ITEM to "Move this item out of Trash before attaching it to a group notice."

        GroupNoticeAttachmentBlockedReason.LINK_ITEM ->
            ScheduledNoticeFailureCode.ATTACHMENT_LINK_ITEM to "Inventory links cannot be attached to group notices."

        GroupNoticeAttachmentBlockedReason.MISSING_COPY_OR_TRANSFER ->
            ScheduledNoticeFailureCode.ATTACHMENT_MISSING_COPY_OR_TRANSFER to "Group notice attachments require Copy and Transfer permissions."
    }

    private fun failNotice(
        noticeStore: GroupNoticeComposerStore,
        notice: ScheduledGroupNotice,
        failureCode: ScheduledNoticeFailureCode,
        diagnosticMessage: String,
    ): Result<Unit> {
        val _ = noticeStore.updateScheduledNotice(notice.accountScope, notice.id) { current ->
            current.copy(
                status = ScheduledNoticeStatus.FAILED,
                lastError = diagnosticMessage,
                lastErrorCode = failureCode,
            )
        }
        return Result.failure(IllegalStateException(diagnosticMessage))
    }

    internal fun uniqueWorkName(noticeId: String): String = ScheduledGroupNoticeWorkScheduler.uniqueWorkName(noticeId)

    private fun enqueueWorkManagerJob(
        context: Context,
        notice: ScheduledGroupNotice,
        @Suppress("UNUSED_PARAMETER") delayMs: Long,
    ) {
        val _ = ScheduledGroupNoticeWorkScheduler.schedule(
            context = context,
            noticeId = notice.id,
            scheduledAtMs = notice.scheduledAtMs,
        )
    }

    private fun cancelWorkManagerJob(context: Context, noticeId: String) {
        ScheduledGroupNoticeWorkScheduler.cancel(context, noticeId)
    }

    internal fun notificationIdFor(noticeId: String): Int = NOTIFICATION_ID_BASE + (noticeId.hashCode() and NOTIFICATION_ID_MASK)

    internal fun resolveOfflineReminderPrivacyPolicy(context: Context): NotificationPrivacyPolicy {
        ViewerHostBridge.hostOrNull(context)?.let { host ->
            return host.currentNotificationPrivacyPolicy()
        }
        val persistedPrivacyShield = runCatching {
            context.applicationContext
                .getSharedPreferences(Prefs.PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(Prefs.KEY_PRIVACY_SHIELD_MANUAL_ENABLED, false)
        }.getOrDefault(false)
        return PrivacyShieldPolicy.resolveNotificationPrivacy(
            privacyShieldActive = persistedPrivacyShield,
            canShowNames = true,
            canShowLocation = true,
        )
    }

    internal fun buildOfflineReminderLaunchIntent(
        context: Context,
        notice: ScheduledGroupNotice,
        shouldRedact: Boolean,
    ): Intent {
        val groupUuid = runCatching { UUID.fromString(notice.groupId) }.getOrNull()
        return ViewerHostBridge.mainActivityIntent(context).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )
            if (groupUuid != null) {
                val _ = NotificationDeepLink(
                    destination = NotificationDestination.GROUP_CHAT,
                    targetId = groupUuid,
                    displayName = if (shouldRedact) null else notice.groupName.trim().takeIf { it.isNotEmpty() },
                    showNotices = true,
                ).applyToIntent(this)
            }
            putExtra(EXTRA_SCHEDULED_NOTICE_GROUP_ID, notice.groupId)
            putExtra(EXTRA_SCHEDULED_NOTICE_ID, notice.id)
        }
    }

    private fun createOfflineReminderChannel(
        nm: NotificationManager,
        localized: Context,
        channelId: String,
        sourceChannel: NotificationChannel?,
        preserveExistingSound: Boolean,
        toneUri: String?,
        resolveSound: (String?) -> Uri?,
    ) {
        val channel = BackgroundNotificationChannel.SCHEDULED_GROUP_NOTICES
        val created = NotificationChannel(
            channelId,
            localized.getString(channel.displayNameRes),
            sourceChannel?.importance ?: channel.importance,
        ).apply {
            description = localized.getString(channel.descriptionRes)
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

    internal fun ensureOfflineReminderChannel(
        context: Context,
        resolveSound: (String?) -> Uri? = { uri -> AndroidBackgroundNotificationPoster.resolveSoundUri(context, uri) },
        reconcileSoundMismatch: Boolean = false,
    ): String {
        val channel = BackgroundNotificationChannel.SCHEDULED_GROUP_NOTICES
        val prefs = runCatching { Prefs(context) }
            .onFailure { throwable -> if (throwable is CancellationException) throw throwable }
            .getOrNull()
        val revision = (
            runCatching { prefs?.notificationChannelRevision(channel.channelId) }
                .onFailure { throwable -> if (throwable is CancellationException) throw throwable }
                .getOrNull() ?: 1
            ).coerceAtLeast(1)
        val storedToneUri = runCatching { prefs?.notificationToneUri(channel.channelId) }
            .onFailure { throwable -> if (throwable is CancellationException) throw throwable }
            .getOrNull()
        val currentChannelId = channel.versionedChannelId(revision)
        val nm = context.getSystemService(NotificationManager::class.java) ?: return currentChannelId
        val localized = LocalizedContextProvider.wrap(context)
        val existing = runCatching { nm.getNotificationChannel(currentChannelId) }
            .onFailure { throwable -> if (throwable is CancellationException) throw throwable }
            .getOrNull()
        val soundMismatched = reconcileSoundMismatch &&
            existing != null &&
            !AndroidBackgroundNotificationPoster.channelSoundMatches(
                existingSound = existing.sound,
                expectedToneUri = storedToneUri,
                resolveSound = resolveSound,
            )
        if (soundMismatched) {
            val host = ViewerHostBridge.hostOrNull(context)
            val result = NotificationChannelRotationCoordinator.rotateBackgroundChannel(
                context = context,
                prefs = prefs,
                channel = channel,
                previousRevision = revision,
                toneUri = storedToneUri,
                rotateChannel = { ch, prevRev, nextRev, uri ->
                    val oldId = ch.versionedChannelId(prevRev)
                    val nextId = ch.versionedChannelId(nextRev)
                    createOfflineReminderChannel(
                        nm = nm,
                        localized = localized,
                        channelId = nextId,
                        sourceChannel = existing,
                        preserveExistingSound = false,
                        toneUri = uri,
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
                onDndOverrideLost = { lost ->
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
                    host?.refreshDndOverrideLostChannels()
                },
            )
            host?.syncNotificationChannelRevision(
                channel,
                result.newRevision,
            )
            val rotatedChannelId = channel.versionedChannelId(result.newRevision)
            val _ = RetiredNotificationChannelCleanupQueue.drain(
                context = context,
                protectedChannelIds = setOf(rotatedChannelId),
                prefs = prefs,
            )
            return rotatedChannelId
        }
        createOfflineReminderChannel(
            nm = nm,
            localized = localized,
            channelId = currentChannelId,
            sourceChannel = existing,
            preserveExistingSound = true,
            toneUri = storedToneUri,
            resolveSound = resolveSound,
        )
        val _ = RetiredNotificationChannelCleanupQueue.drain(
            context = context,
            protectedChannelIds = setOf(currentChannelId),
            prefs = prefs,
        )
        return currentChannelId
    }

    /**
     * Evaluates the unified reminder audio & delivery policy for an offline [notice]:
     * - Suppresses delivery when [isEnabled] is `false` or [isBusy] (Busy / Do Not Disturb) is `true`.
     * - When [isInForeground] is `true`, plays the foreground UI chime via [playForegroundChime]
     *   and posts a silent notification (no duplicate OS heads-up chime) if permitted.
     * - When backgrounded or cold-started, posts an audible notification on the versioned
     *   `scheduled_group_notices_v<rev>` channel with Privacy Shield redaction intact.
     */
    internal fun deliverOfflineReminderNotification(
        context: Context,
        notice: ScheduledGroupNotice,
        isEnabled: Boolean,
        isBusy: Boolean,
        isInForeground: Boolean,
        playForegroundChime: () -> Unit = {},
    ): ScheduledGroupNoticeDeliveryResult {
        if (!isEnabled) return ScheduledGroupNoticeDeliveryResult.SUPPRESSED_DISABLED
        if (isBusy) return ScheduledGroupNoticeDeliveryResult.SUPPRESSED_BUSY
        if (isInForeground) {
            playForegroundChime()
            val _ = postOfflineReminderNotificationInternal(
                context = context,
                notice = notice,
                silent = true,
            )
            return ScheduledGroupNoticeDeliveryResult.FOREGROUND_CHIME
        }
        return if (
            postOfflineReminderNotificationInternal(
                context = context,
                notice = notice,
                silent = false,
            )
        ) {
            ScheduledGroupNoticeDeliveryResult.BACKGROUND_NOTIFICATION
        } else {
            ScheduledGroupNoticeDeliveryResult.PERMISSION_DENIED
        }
    }

    internal fun postOfflineReminderNotification(
        context: Context,
        notice: ScheduledGroupNotice,
    ): Boolean {
        val prefs = runCatching { Prefs(context) }
            .onFailure { throwable -> if (throwable is CancellationException) throw throwable }
            .getOrNull()
        val isEnabled = runCatching { prefs?.notifyScheduledGroupNotices ?: true }
            .onFailure { throwable -> if (throwable is CancellationException) throw throwable }
            .getOrDefault(true)
        val appHost = ViewerHostBridge.hostOrNull(context)
        val isBusy = appHost?.session?.doNotDisturb?.value == true
        val isInForeground = appHost?.appInForeground?.value == true
        val result = deliverOfflineReminderNotification(
            context = context,
            notice = notice,
            isEnabled = isEnabled,
            isBusy = isBusy,
            isInForeground = isInForeground,
            playForegroundChime = {
                val invoker = foregroundChimeInvokerForTest
                if (invoker != null) {
                    invoker(appHost)
                } else {
                    appHost?.playScheduledGroupNoticeForegroundChime()
                }
            },
        )
        return result == ScheduledGroupNoticeDeliveryResult.FOREGROUND_CHIME ||
            result == ScheduledGroupNoticeDeliveryResult.BACKGROUND_NOTIFICATION
    }

    private fun postOfflineReminderNotificationInternal(
        context: Context,
        notice: ScheduledGroupNotice,
        silent: Boolean,
    ): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        val prefs = runCatching { Prefs(context) }
            .onFailure { throwable -> if (throwable is CancellationException) throw throwable }
            .getOrNull()
        val reconcileSoundMismatch = runCatching {
            prefs?.pendingNotificationChannelRestoreReconcile == true
        }.onFailure { throwable ->
            if (throwable is CancellationException) throw throwable
        }.getOrDefault(false)
        val channelId = ensureOfflineReminderChannel(
            context = context,
            reconcileSoundMismatch = reconcileSoundMismatch,
        )
        val privacyPolicy = resolveOfflineReminderPrivacyPolicy(context)
        val shouldRedact = privacyPolicy.hideNames
        val launchIntent = buildOfflineReminderLaunchIntent(
            context = context,
            notice = notice,
            shouldRedact = shouldRedact,
        )
        val requestCode = REQUEST_CODE_BASE + (notice.id.hashCode() and NOTIFICATION_ID_MASK)
        val contentIntent = PendingIntent.getActivity(
            context,
            requestCode,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val localized = LocalizedContextProvider.wrap(context)
        val title = if (shouldRedact) {
            localized.getString(R.string.privacy_shield_redacted_notification_title)
        } else {
            val groupLabel = notice.groupName.ifBlank { localized.getString(R.string.cmd_palette_shortcut_open_groups_title) }
            localized.getString(R.string.group_scheduled_notice_reminder_title, groupLabel)
        }
        val body = if (shouldRedact) {
            localized.getString(R.string.privacy_shield_redacted_notification_body)
        } else {
            localized.getString(R.string.group_scheduled_notice_reminder_body, notice.subject)
        }
        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_menu_my_calendar)
            .setContentTitle(title)
            .setContentText(body)
            .setSilent(silent)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
        PrivacyShieldPolicy.resolveNotificationVisibility(
            shouldRedact = privacyPolicy.requiresPrivateVisibility,
        )?.let { visibility ->
            val _ = builder.setVisibility(visibility)
        }
        val notification = builder.build()
        return try {
            val invoker = notifyInvokerForTest
            if (invoker != null) {
                invoker(nm, notificationIdFor(notice.id), notification)
            } else {
                nm.notify(notificationIdFor(notice.id), notification)
            }
            true
        } catch (_: SecurityException) {
            false
        }
    }
}
