package app.linkpoint.viewer

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.core.content.ContextCompat
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.griefGuard
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.GriefGuardAntiSpamConfig
import app.linkpoint.core.scene.GriefGuardCoordinator
import app.linkpoint.core.scene.GriefGuardIncident
import app.linkpoint.core.scene.GriefGuardState
import app.linkpoint.viewer.ViewerHost.CrossGridReminderTeleportPrompt
import app.linkpoint.viewer.audio.LocalUiSounds
import app.linkpoint.viewer.audio.NotificationTonePreviewController
import app.linkpoint.viewer.audio.UiSoundCooldownBucket
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.search.AppSearchIndexManager
import app.linkpoint.viewer.security.BiometricGatePolicy
import app.linkpoint.viewer.tiles.requestQuickSettingsTilesRefresh
import app.linkpoint.viewer.ui.PaymentTarget
import app.linkpoint.viewer.wear.WearCompanionPrivacyPolicy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

interface ViewerHostNotificationsDomain {
    val notificationDrawerOpen: MutableStateFlow<Boolean>
    fun openNotificationDrawer()
    fun closeNotificationDrawer()
    fun playEventReminderForegroundChime()
    fun playScheduledGroupNoticeForegroundChime()
    fun playImSnoozeForegroundChime(
        senderId: UUID? = null,
        accountScope: String? = null,
    )
    val privacyShieldState: StateFlow<PrivacyShieldState>
    val displayPrivacyPolicy: StateFlow<NotificationPrivacyPolicy>
    val pocketModeEnabled: StateFlow<Boolean>
    val griefPanicShieldState: StateFlow<GriefPanicShieldState>
    val safeArrivalOverrideState: StateFlow<SafeArrivalOverrideState>
    val foregroundAlertRouter: ForegroundAlertRouter
    val notificationPresentation: NotificationPresentationCoordinator
    val activeAlertToasts: StateFlow<List<NotificationRecord>>
    val pendingModalAlerts: StateFlow<List<NotificationRecord>>
    val activeModalAlert: StateFlow<NotificationRecord?>
    val pendingWebLinkModal: StateFlow<NotificationRecord?>
    fun dismissAlertToast(id: String, markRead: Boolean = true)
    fun acknowledgeModalAlert(id: String)
    val scriptDialogShortcutsStore: app.linkpoint.viewer.data.ScriptDialogShortcutsStore
    var appSearchIndexManager: AppSearchIndexManager
    var appSearchFriendsSyncDebounceMs: Long
    var appSearchLandmarksSyncDebounceMs: Long
    var appSearchOutfitsSyncDebounceMs: Long
    val outfitWearHistoryByFolder: MutableStateFlow<Map<UUID, app.linkpoint.viewer.data.OutfitWearHistory>>
    val shortcutOutfitEquipCoordinator: ShortcutOutfitEquipCoordinator
    val griefGuard: GriefGuardCoordinator
    val griefGuardState: StateFlow<GriefGuardState>
    val incidentEvidenceLockerStore: IncidentEvidenceLockerStore
    val evidenceLockerOpen: StateFlow<Boolean>
    val evidenceLockerSelectedDossierId: StateFlow<String?>
    fun openEvidenceLocker(dossierId: String? = null)
    fun dismissEvidenceLocker()
    val syncAndroidDndToBusy: MutableStateFlow<Boolean>
    val notifyPrivateIm: MutableStateFlow<Boolean>
    val notifyVipFriendIm: MutableStateFlow<Boolean>
    val notifyGroupChat: MutableStateFlow<Boolean>
    val notifyLocalChat: MutableStateFlow<Boolean>
    val notifyInventoryOffers: MutableStateFlow<Boolean>
    val notifyLindenSales: MutableStateFlow<Boolean>
    val lindenSalesMinThreshold: MutableStateFlow<Int>
    val notifyWorldAlerts: MutableStateFlow<Boolean>
    val notifyRadarAlerts: MutableStateFlow<Boolean>
    val notifyMcpApprovals: MutableStateFlow<Boolean>
    val notifyEventReminders: MutableStateFlow<Boolean>
    val notifyScheduledGroupNotices: MutableStateFlow<Boolean>
    val radarAlertChatRange: MutableStateFlow<Boolean>
    val radarAlertRegion: MutableStateFlow<Boolean>
    val radarAlertYoungAvatarEnabled: MutableStateFlow<Boolean>
    val radarAlertYoungAvatarMaxDays: MutableStateFlow<Int>
    val radarAlertLocalChat: MutableStateFlow<Boolean>
    val radarAlertToast: MutableStateFlow<Boolean>
    val friendPresenceToast: MutableStateFlow<Boolean>
    val ignoredSimulatorAlerts: MutableStateFlow<List<IgnoredAlertRecord>>
    val notifyAppUpdates: MutableStateFlow<Boolean>
    val notifyChatBubbles: MutableStateFlow<Boolean>
    val keywordAlertConfig: MutableStateFlow<KeywordAlertConfig>
    val appUpdatesToneUri: MutableStateFlow<String?>
    fun syncNotificationChannelRevision(
        channel: BackgroundNotificationChannel,
        revision: Int,
    )
    val notificationTonePreview: NotificationTonePreviewController
    fun previewNotificationTone(channel: BackgroundNotificationChannel): Boolean
    fun previewAppUpdatesTone(): Boolean
    fun stopNotificationTonePreview()
    val notificationToneUris: MutableStateFlow<Map<BackgroundNotificationChannel, String?>>
    val notificationChannelRevisions: MutableStateFlow<Map<BackgroundNotificationChannel, Int>>
    val dndOverrideLostChannelIds: MutableStateFlow<Set<String>>
    val notificationPermissionVersion: StateFlow<Int>
    fun hasRequestedNotificationPermission(): Boolean
    fun markNotificationPermissionRequested()
    fun onNotificationPermissionResult(granted: Boolean)
    val backgroundNotifications: BackgroundNotificationManager
    val dndPresenceSyncController: DndPresenceSyncController
    val quickReplyToasts: QuickReplyToastController
    val quickReplyOpenConversationKey: MutableStateFlow<String?>
    fun setQuickReplyOpenConversation(conversationKey: String?)
    val selectedCompanionAccountScope: MutableStateFlow<String?>
    val companionSessionManager: CompanionSessionManager
    val companionAlts: StateFlow<List<CompanionAltState>>
    fun sendQuickReply(item: QuickReplyToastItem, text: String): QuickReplySendResult
    fun openQuickReply(item: QuickReplyToastItem)
    fun onForegroundServiceTimeout(
        timedOutFgsTypes: Int,
        serviceStopped: Boolean,
    )
    fun clearForegroundServiceTimeoutState()
    fun currentNotificationPrivacyPolicy(): NotificationPrivacyPolicy
    fun currentWearCompanionPrivacyPolicy(): WearCompanionPrivacyPolicy
    val pendingShortcutAction: MutableStateFlow<PendingShortcutAction?>
    val pendingBiometricAccountSwitch: MutableStateFlow<SavedAccountProfile?>
    fun consumePendingBiometricAccountSwitch(profile: SavedAccountProfile? = null)
    val pendingCrossGridReminderTeleport: MutableStateFlow<CrossGridReminderTeleportPrompt?>
    val pendingAgentActionPrompt: MutableStateFlow<PendingUriAgentAction?>
    var toneRotationDispatcher: kotlinx.coroutines.CoroutineDispatcher
    val mcpApprovalNotifications: McpApprovalNotificationController
    val pendingWearableEdit: MutableStateFlow<PendingWearableEditRequest?>
    fun openPaymentModal(target: PaymentTarget)
    fun dismissPaymentModal()
    fun handleReminderSlurl(
        rawUri: String,
        reminderGridScope: String,
        reminderId: String? = null,
    ): Boolean
    fun confirmCrossGridReminderTeleport()
    fun dismissCrossGridReminderTeleport()
    fun handleLauncherShortcut(action: LauncherShortcutAction)
    fun dismissPendingAgentAction()
    fun confirmPendingAgentAction()
    fun setPrivacyShieldManualEnabled(enabled: Boolean)
    fun dismissPrivacyShieldScreenshotNotice()
    fun syncPrivacyShieldFromPrefs()
    fun setPocketModeEnabled(enabled: Boolean)
    fun togglePocketMode(): Boolean
    fun syncPocketModeFromPrefs()
    fun panicStopLovense()
    fun setGriefPanicShieldActive(active: Boolean)
    fun toggleGriefPanicShield(): Boolean
    fun setSafeArrivalOverrideActive(active: Boolean, targetRegionName: String? = null)
    fun restoreNormalVisualsFromSafeArrival()
    fun confirmPreTeleportSafeArrival(enableCrowdDiet: Boolean = false)
    fun restoreGriefGuardIncident(targetId: UUID): Boolean
    fun promoteGriefGuardIncidentPermanent(incident: GriefGuardIncident): Boolean
    fun dismissGriefGuardBanner()
    fun setNotifyPrivateIm(on: Boolean)
    fun setNotifyVipFriendIm(on: Boolean)
    fun setNotifyGroupChat(on: Boolean)
    fun setNotifyLocalChat(on: Boolean)
    fun setNotifyInventoryOffers(on: Boolean)
    fun setNotifyWorldAlerts(on: Boolean)
    fun setNotifyRadarAlerts(on: Boolean)
    fun setNotifyMcpApprovals(on: Boolean)
    fun setNotifyEventReminders(on: Boolean)
    fun setNotifyScheduledGroupNotices(on: Boolean)
    fun setRadarAlertChatRange(on: Boolean)
    fun setRadarAlertRegion(on: Boolean)
    fun setRadarAlertYoungAvatarEnabled(on: Boolean)
    fun setRadarAlertYoungAvatarMaxDays(days: Int)
    fun setRadarAlertLocalChat(on: Boolean)
    fun setRadarAlertToast(on: Boolean)
    fun setFriendPresenceToast(on: Boolean)
    fun ignoreSimulatorAlert(
        record: NotificationRecord,
        displayLabel: String? = null,
        ignoredAtMs: Long = System.currentTimeMillis(),
    ): Boolean
    fun restoreIgnoredSimulatorAlert(alertKey: String)
    fun restoreAllIgnoredSimulatorAlerts()
    fun setNotifyAppUpdates(on: Boolean)
    fun setNotifyChatBubbles(on: Boolean)
    fun setKeywordAlertsEnabled(enabled: Boolean)
    fun setKeywordAlertsList(rawKeywords: String)
    fun setKeywordAlertsNegativeList(rawKeywords: String)
    fun setKeywordAlertsIncludeAvatarName(include: Boolean)
    fun setKeywordAlertsWholeWords(wholeWords: Boolean)
    fun setKeywordAlertsWatchLocal(watch: Boolean)
    fun setKeywordAlertsWatchPrivateIm(watch: Boolean)
    fun setKeywordAlertsWatchGroup(watch: Boolean)
    fun isLatestToneRequest(channelKey: String, seq: Long): Boolean
    fun advanceAllToneRequestSeqs()
    fun <T> withToneRotationLock(block: () -> T): T
    fun enqueueToneRotation(
        channelKey: String,
        block: suspend () -> Unit,
    )
    suspend fun awaitPendingToneRotations()
    fun queryVersionedChannelCanBypassDnd(versionedChannelId: String): Boolean
    fun activeChannelCanBypassDnd(channel: BackgroundNotificationChannel): Boolean
    fun activeAppUpdatesChannelCanBypassDnd(): Boolean
    fun activeChannelKeyCanBypassDnd(channelKey: String): Boolean
    fun refreshDndOverrideLostChannels()
    fun dismissDndOverrideLostNotice()
    fun setNotificationTone(channel: BackgroundNotificationChannel, toneUri: String?)
    fun setAppUpdatesTone(toneUri: String?)
    fun requestWearableEdit(wearableType: WearableType, itemId: UUID? = null)
    fun consumeWearableEdit(requestId: Long)
    fun setSyncAndroidDndToBusy(enabled: Boolean)
    fun recordOutfitWear(
        folderId: UUID,
        fallbackName: String? = null,
        wornAtMs: Long = System.currentTimeMillis(),
    )
    fun setPerformanceNotificationSummary(enabled: Boolean)
    fun selectCompanionAlt(accountScope: String)
    fun startCompanionAccount(profile: SavedAccountProfile): CompanionStartResult
    fun reconnectCompanionAccount(profile: SavedAccountProfile): CompanionStartResult
    fun disconnectCompanionAccount(accountScope: String)
    fun promoteCompanionToPrimary(
        profile: SavedAccountProfile,
        biometricVerified: Boolean = false,
    )
    fun selectCompanionReplyTarget(
        accountScope: String,
        peerId: UUID,
        peerName: String,
    )
    fun sendCompanionInstantMessage(
        accountScope: String,
        peerId: UUID,
        text: String,
        peerName: String? = null,
    ): Boolean
    fun acceptCompanionInventoryOffer(
        accountScope: String,
        offerId: UUID,
    ): Boolean
    fun declineCompanionInventoryOffer(
        accountScope: String,
        offerId: UUID,
    ): Boolean
    suspend fun toggleTryOnWearableDiff(
        entry: app.linkpoint.core.TryOnWearableDiffEntry,
    ): OutfitActionResult
}

internal class ViewerHostNotificationsDomainImpl(
    private val runtime: ViewerHostRuntime,
) : ViewerHostNotificationsDomain {
    private val host: ViewerHost get() = runtime.host
    private val app get() = runtime.app
    private val appInForeground get() = runtime.appInForeground
    private val assetBlacklistStore get() = runtime.assetBlacklistStore
    private val audioFocusCoordinator get() = runtime.audioFocusCoordinator
    private val bugReporter get() = runtime.bugReporter
    private val caches get() = runtime.caches
    private val capabilityHttp get() = runtime.capabilityHttp
    private val chatDrafts get() = runtime.chatDrafts
    private val companionAlertFilterPolicy get() = runtime.companionAlertFilterPolicy
    private var companionSessionManagerRef get() = runtime.companionSessionManagerRef
        set(value) {
            runtime.companionSessionManagerRef = value
        }
    private val deviceTier get() = runtime.deviceTier
    private val endpointPolicy get() = runtime.endpointPolicy
    private val eventQueueHttp get() = runtime.eventQueueHttp
    private var exactAlarmPermissionReceiver get() = runtime.exactAlarmPermissionReceiver
        set(value) {
            runtime.exactAlarmPermissionReceiver = value
        }
    private val exactAlarmPermissionReceiverLock get() = runtime.exactAlarmPermissionReceiverLock
    private var griefPanicShieldControllerRef get() = runtime.griefPanicShieldControllerRef
        set(value) {
            runtime.griefPanicShieldControllerRef = value
        }
    private val httpOverride get() = runtime.httpOverride
    private val isInPictureInPictureMode get() = runtime.isInPictureInPictureMode
    private var lastKnownRegionName get() = runtime.lastKnownRegionName
        set(value) {
            runtime.lastKnownRegionName = value
        }
    private val mcpPendingApprovals get() = runtime.mcpPendingApprovals
    private val mcpPolicy get() = runtime.mcpPolicy
    private val networkMonitor get() = runtime.networkMonitor
    private var notificationIoDispatcher get() = runtime.notificationIoDispatcher
        set(value) {
            runtime.notificationIoDispatcher = value
        }
    private val prefs get() = runtime.prefs
    private val resourcesReleased get() = runtime.resourcesReleased
    private val scope get() = runtime.scope
    private var scriptDialogShortcutsStoreRef get() = runtime.scriptDialogShortcutsStoreRef
        set(value) {
            runtime.scriptDialogShortcutsStoreRef = value
        }
    private val session get() = runtime.session
    private val sharedHttpConnectionPool get() = runtime.sharedHttpConnectionPool
    private var soundControllerRef get() = runtime.soundControllerRef
        set(value) {
            runtime.soundControllerRef = value
        }
    private val spokenReadout get() = runtime.spokenReadout
    private val subViews get() = runtime.subViews
    private val systemAudioPolicyGate get() = runtime.systemAudioPolicyGate
    private val textures get() = runtime.textures
    private val tryOnSandboxController get() = runtime.tryOnSandboxController

    /** Controls the top-level slide-over Notification Center drawer across all shells and Zen mode. */
    override val notificationDrawerOpen = MutableStateFlow(false)

    override fun openNotificationDrawer() {
        with(host) {
            if (isGuestHandoffActive) return
            notificationDrawerOpen.value = true
            backgroundNotifications.clearWorldAlerts()
        }
    }

    override fun closeNotificationDrawer() {
        with(host) {
            closeNotificationDrawerIfOpen(notificationDrawerOpen, session::markAllNotificationsRead)
        }
    }

    /** Plays the foreground chime for a firing scheduled event reminder via [LocalUiSounds]. */
    override fun playEventReminderForegroundChime() {
        with(host) {
            playUiSound(
                effect = UiSoundEffect.ALERT,
                respectDoNotDisturb = true,
                channel = BackgroundNotificationChannel.EVENT_REMINDERS,
                cooldownBucket = UiSoundCooldownBucket.EVENT_REMINDER,
            )
        }
    }

    /** Plays the foreground chime for a firing offline scheduled group notice reminder via [LocalUiSounds]. */
    override fun playScheduledGroupNoticeForegroundChime() {
        with(host) {
            playUiSound(
                effect = UiSoundEffect.GROUP_NOTICE,
                respectDoNotDisturb = true,
                channel = BackgroundNotificationChannel.SCHEDULED_GROUP_NOTICES,
                cooldownBucket = UiSoundCooldownBucket.IM_AND_GROUPS,
            )
        }
    }

    /** Plays the foreground chime for a firing IM snooze reminder via [LocalUiSounds]. */
    override fun playImSnoozeForegroundChime(
        senderId: UUID?,
        accountScope: String?,
    ) {
        with(host) {
            playUiSound(
                effect = UiSoundEffect.IM_RECEIVED,
                senderId = senderId,
                respectDoNotDisturb = true,
                channel = BackgroundNotificationChannel.PRIVATE_IM,
                cooldownBucket = UiSoundCooldownBucket.IM_AND_GROUPS,
                accountScope = accountScope,
            )
        }
    }

    /** Centralized unified Privacy Shield state (manual toggle + automatic recording protection). */
    internal val privacyShieldController = PrivacyShieldController(
        initialManualEnabled = prefs.privacyShieldManualEnabled,
        persistManualEnabled = { enabled -> with(host) { prefs.privacyShieldManualEnabled = enabled } },
        onStateChanged = { with(host) { requestQuickSettingsTilesRefresh(app) } },
    )

    override val privacyShieldState: StateFlow<PrivacyShieldState> = privacyShieldController.state

    private val displayPrivacyPolicyScope by lazy {
        CoroutineScope(scope.coroutineContext + Dispatchers.Unconfined)
    }

    /**
     * Reactive effective display privacy policy combining Privacy Shield, `rlvaEnabled`,
     * `session.rlva.canShowNames()`, and `session.rlva.canShowLocation()`.
     */
    override val displayPrivacyPolicy: StateFlow<NotificationPrivacyPolicy> by lazy {
        with(host) {
            combine(
                privacyShieldState,
                rlvaEnabled,
                session.rlvaRestrictions,
            ) { shield, rlvaOn, _ ->
                PrivacyShieldPolicy.resolveNotificationPrivacy(
                    privacyShieldActive = shield.isActive,
                    canShowNames = !rlvaOn || session.rlva.canShowNames(),
                    canShowLocation = !rlvaOn || session.rlva.canShowLocation(),
                )
            }.stateIn(
                scope = displayPrivacyPolicyScope,
                started = SharingStarted.Eagerly,
                initialValue = currentNotificationPrivacyPolicy(),
            )
        }
    }

    /** Persistent Pocket 3D-Off mode: unmounts 3D viewport, pauses scene downloads, and lowers simulator throttle. */
    internal val _pocketModeEnabled = MutableStateFlow(prefs.pocketModeEnabled)

    override val pocketModeEnabled: StateFlow<Boolean> = _pocketModeEnabled.asStateFlow()

    /** Strictly in-memory one-tap Grief Panic Shield controller (never persisted to Prefs). */
    internal val griefPanicShieldController = GriefPanicShieldController().also {
        griefPanicShieldControllerRef = it
    }

    override val griefPanicShieldState: StateFlow<GriefPanicShieldState> = griefPanicShieldController.state

    /** Strictly in-memory Safe Arrival override controller (never persisted to Prefs). */
    internal val safeArrivalOverrideController = SafeArrivalOverrideController(
        onStateChanged = { state ->
            with(host) {
                val effectiveDraw = resolveEffectiveDrawDistanceMeters()
                session.updateDrawDistance(effectiveDraw)
                currentActiveWorldRenderEngine()?.let { engine ->
                    engine.setSafeArrivalOverrideActive(state.active)
                    engine.drawDistanceMeters = effectiveDraw
                }
            }
        },
    )

    override val safeArrivalOverrideState: StateFlow<SafeArrivalOverrideState> = safeArrivalOverrideController.state

    /** Centralized pure-Kotlin foreground sound router for live session flows and presented alerts. */
    override val foregroundAlertRouter = createViewerHostForegroundAlertRouter(runtime, this)

    /** Coordinates live simulator alert toasts, modal alert dialogs, and queued `LoadURL` modals. */
    override val notificationPresentation = NotificationPresentationCoordinator(
        scope = scope,
        isDoNotDisturb = { with(host) { session.doNotDisturb.value } },
        onPlayAlertSound = { record -> with(host) { foregroundAlertRouter.onNotificationPresented(record) } },
        onMarkNotificationRead = { with(host) { session.markNotificationRead(it) } },
        isPrivacyShieldActive = { with(host) { privacyShieldState.value.isActive } },
        notificationPrivacyPolicy = { currentNotificationPrivacyPolicy() },
        redactToast = { record ->
            with(host) {
                val localized = LocalizedContextProvider.wrap(app)
                PrivacyShieldPolicy.redactNotificationToast(
                    record = record,
                    redactedTitle = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.PRIVACY_SHIELD_REDACTED_NOTIFICATION_TITLE)),
                    redactedBody = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.PRIVACY_SHIELD_REDACTED_NOTIFICATION_BODY)),
                )
            }
        },
        redactToastForPolicy = { record, policy ->
            with(host) {
                val localized = LocalizedContextProvider.wrap(app)
                PrivacyShieldPolicy.redactNotificationToastForPolicy(
                    record = record,
                    policy = policy,
                    anonymousResidentLabel = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_FALLBACK_RESIDENT)),
                    conferenceFallback = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_FALLBACK_CONFERENCE)),
                    lureFallback = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_OFFER_LURE_FALLBACK)),
                    teleportRequestFallback = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_OFFER_TELEPORT_REQUEST_FALLBACK)),
                    hiddenLocationLabel = ViewerResourceBridge.getStringByName(
                        localized,
                        "shell_root_location_hidden",
                        PrivacyShieldPolicy.DEFAULT_HIDDEN_LOCATION,
                    ),
                )
            }
        },
        isAlertSuppressed = { record ->
            val key = IgnoredAlertRecord.alertKeyFor(record)
            ignoredSimulatorAlerts.value.any { it.alertKey == key }
        },
    )

    /** Active floating non-modal simulator alert toasts (capped at 2). */
    override val activeAlertToasts = notificationPresentation.activeAlertToasts

    /** Queued modal simulator alerts (`modal = true` or `ImDialog.MESSAGE_BOX`). */
    override val pendingModalAlerts = notificationPresentation.pendingModalAlerts

    /** Currently presented modal simulator alert awaiting explicit `OK` acknowledgment. */
    override val activeModalAlert = notificationPresentation.activeModalAlert

    /** Pending `LoadURL` / `IM_GOTO_URL` notification awaiting user host confirmation in `LoadUrlCautionModal`. */
    override val pendingWebLinkModal = notificationPresentation.pendingWebLinkModal

    override fun dismissAlertToast(id: String, markRead: Boolean) {
        with(host) {
            notificationPresentation.dismissAlertToast(id, markRead = markRead)
        }
    }

    override fun acknowledgeModalAlert(id: String) {
        with(host) {
            notificationPresentation.acknowledgeModalAlert(id)
        }
    }

    override val scriptDialogShortcutsStore = ScriptDialogShortcutsStore(
        rootDir = File(app.filesDir, "script_dialog_shortcuts"),
    ).also { scriptDialogShortcutsStoreRef = it }

    override var appSearchIndexManager = AppSearchIndexManager(
        context = app,
        initialMaxLandmarks = prefs.deviceTierDefaults.appSearchMaxLandmarks,
        initialMaxFriends = prefs.deviceTierDefaults.appSearchMaxFriends,
    )

    override var appSearchFriendsSyncDebounceMs: Long
        get() = host.appSearchSyncController.friendsSyncDebounceMs
        set(value) {
            host.appSearchSyncController.friendsSyncDebounceMs = value
        }

    override var appSearchLandmarksSyncDebounceMs: Long
        get() = host.appSearchSyncController.landmarksSyncDebounceMs
        set(value) {
            host.appSearchSyncController.landmarksSyncDebounceMs = value
        }

    override var appSearchOutfitsSyncDebounceMs: Long
        get() = host.appSearchSyncController.outfitsSyncDebounceMs
        set(value) {
            host.appSearchSyncController.outfitsSyncDebounceMs = value
        }

    override val outfitWearHistoryByFolder = MutableStateFlow<Map<UUID, app.linkpoint.viewer.data.OutfitWearHistory>>(emptyMap())

    override val shortcutOutfitEquipCoordinator = ShortcutOutfitEquipCoordinator(
        scope = scope,
        isConnected = { with(host) { session.state.value == ConnectionState.CONNECTED } },
        awaitWearablesSynced = { timeoutMs -> with(host) { session.awaitWearablesSynced(timeoutMs) } },
        wearOutfitFolder = { folderId, replace ->
            with(host) {
                wearOutfitFolderWithHistory(folderId = folderId, replace = replace)
            }
        },
        formatOutcome = { result ->
            with(host) {
                formatOutfitActionOutcome(result = result, context = app)
            }
        },
        postErrorNotice = { message ->
            with(host) {
                session.postErrorNotice(
                    message = message,
                    expectedUserError = true,
                )
            }
        },
        canOpenInventory = { with(host) { !rlvaEnabled.value || session.rlva.canOpenInventory() } },
        formatInventoryLockedNotice = {
            with(host) {
                LocalizedContextProvider.wrap(app).getString(
                    ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_RLVA_INVENTORY_LOCKED_MESSAGE),
                )
            }
        },
    )

    /** Unified rolling-window GriefGuard anomaly detector writing session-only temporary quarantines. */
    override val griefGuard = GriefGuardCoordinator(
        blacklistStore = assetBlacklistStore,
        selfAvatarIdProvider = { with(host) { session.selfId } },
        regionNameProvider = { with(host) { session.region.value?.name?.takeIf { it.isNotBlank() } ?: lastKnownRegionName ?: "—" } },
        regionIdProvider = { with(host) { session.region.value?.regionId } },
        nameResolver = { with(host) { session.knownName(it) } },
        initialAntiSpamConfig = GriefGuardAntiSpamConfig(
            enabled = prefs.antiSpamEnabled,
            eventThreshold = prefs.antiSpamEventThreshold,
            windowSeconds = prefs.antiSpamWindowSeconds,
            newlineCap = prefs.antiSpamNewlineCap,
            includeOwnObjects = prefs.antiSpamIncludeOwnObjects,
        ),
    ).also {
        soundControllerRef?.setGriefGuard(it)
        session.griefGuard = it
    }

    /** Reactive GriefGuard incident and quarantine state observed by WorldScreen overlays and tray. */
    override val griefGuardState: StateFlow<GriefGuardState> = griefGuard.state

    override val incidentEvidenceLockerStore = IncidentEvidenceLockerStore(
        rootDir = java.io.File(app.filesDir, IncidentEvidenceLockerStore.DIR_NAME),
        ioDispatcher = runtime.persistenceIoDispatcher,
        maxDossiersPerAccount = prefs.deviceTierDefaults.incidentEvidenceLockerMaxDossiersPerAccount,
        maxTotalBytes = prefs.deviceTierDefaults.incidentEvidenceLockerMaxBytes,
    ).also { runtime.incidentEvidenceLockerStoreRef = it }

    private val _evidenceLockerOpen = MutableStateFlow(false)
    override val evidenceLockerOpen: StateFlow<Boolean> = _evidenceLockerOpen.asStateFlow()

    private val _evidenceLockerSelectedDossierId = MutableStateFlow<String?>(null)
    override val evidenceLockerSelectedDossierId: StateFlow<String?> = _evidenceLockerSelectedDossierId.asStateFlow()

    override fun openEvidenceLocker(dossierId: String?) {
        _evidenceLockerSelectedDossierId.value = dossierId
        _evidenceLockerOpen.value = true
    }

    override fun dismissEvidenceLocker() {
        _evidenceLockerOpen.value = false
    }

    override val syncAndroidDndToBusy = MutableStateFlow(prefs.syncAndroidDndToBusy)

    override val notifyPrivateIm = MutableStateFlow(prefs.notifyPrivateIm)

    override val notifyVipFriendIm = MutableStateFlow(prefs.notifyVipFriendIm)

    override val notifyGroupChat = MutableStateFlow(prefs.notifyGroupChat)

    override val notifyLocalChat = MutableStateFlow(prefs.notifyLocalChat)

    override val notifyInventoryOffers = MutableStateFlow(prefs.notifyInventoryOffers)
    override val notifyLindenSales = MutableStateFlow(prefs.notifyLindenSales)
    override val lindenSalesMinThreshold = MutableStateFlow(prefs.migrateUnifiedLindenSalesThresholdIfNeeded())

    override val notifyWorldAlerts = MutableStateFlow(prefs.notifyWorldAlerts)

    override val notifyRadarAlerts = MutableStateFlow(prefs.notifyRadarAlerts)

    override val notifyMcpApprovals = MutableStateFlow(prefs.notifyMcpApprovals)

    override val notifyEventReminders = MutableStateFlow(prefs.notifyEventReminders)

    override val notifyScheduledGroupNotices = MutableStateFlow(prefs.notifyScheduledGroupNotices)

    override val radarAlertChatRange = MutableStateFlow(prefs.radarAlertChatRange)

    override val radarAlertRegion = MutableStateFlow(prefs.radarAlertRegion)

    override val radarAlertYoungAvatarEnabled = MutableStateFlow(prefs.radarAlertYoungAvatarEnabled)

    override val radarAlertYoungAvatarMaxDays = MutableStateFlow(prefs.radarAlertYoungAvatarMaxDays)

    override val radarAlertLocalChat = MutableStateFlow(prefs.radarAlertLocalChat)

    override val radarAlertToast = MutableStateFlow(prefs.radarAlertToast)

    override val friendPresenceToast = MutableStateFlow(prefs.friendPresenceToast)

    override val ignoredSimulatorAlerts = MutableStateFlow(prefs.ignoredSimulatorAlerts)

    override val notifyAppUpdates = MutableStateFlow(prefs.notifyAppUpdates)

    override val notifyChatBubbles = MutableStateFlow(prefs.notifyChatBubbles)

    override val keywordAlertConfig = MutableStateFlow(prefs.loadKeywordAlertConfig())

    override val appUpdatesToneUri = MutableStateFlow(
        normalizeNotificationToneUri(prefs.appUpdatesToneUri),
    )

    override fun syncNotificationChannelRevision(
        channel: BackgroundNotificationChannel,
        revision: Int,
    ) {
        with(host) {
            val normalized = revision.coerceAtLeast(1)
            notificationChannelRevisions.update { current ->
                if (current[channel] == normalized) current else current + (channel to normalized)
            }
        }
    }

    /** Host-owned notification tone preview controller enforcing OS policy, voice/ringing suppression, and audio focus. */
    override val notificationTonePreview = NotificationTonePreviewController(
        context = app,
        scope = scope,
        policyGate = systemAudioPolicyGate,
        audioFocusCoordinator = audioFocusCoordinator,
        isAppInForeground = { with(host) { appInForeground.value } },
        isVoiceOrRingingActive = { host.isVoiceOrRingingActive() },
    )

    /** Previews the configured notification tone for [channel] under OS policy and focus arbitration. */
    override fun previewNotificationTone(channel: BackgroundNotificationChannel): Boolean = with(host) {
        notificationTonePreview.preview(notificationToneUris.value[channel])
    }

    /** Previews the configured app updates notification tone under OS policy and focus arbitration. */
    override fun previewAppUpdatesTone(): Boolean = with(host) {
        notificationTonePreview.preview(appUpdatesToneUri.value)
    }

    /** Stops any active notification tone preview and releases its transient focus lease. */
    override fun stopNotificationTonePreview() = with(host) {
        notificationTonePreview.stop()
    }

    override val notificationToneUris = MutableStateFlow(
        BackgroundNotificationChannel.entries.associateWith { ch ->
            normalizeNotificationToneUri(prefs.notificationToneUri(ch.channelId))
        },
    )

    override val notificationChannelRevisions = MutableStateFlow(
        BackgroundNotificationChannel.entries.associateWith { ch ->
            prefs.notificationChannelRevision(ch.channelId)
        },
    )

    override val dndOverrideLostChannelIds = MutableStateFlow(prefs.dndOverrideLostChannelIds())

    private val _notificationPermissionVersion = MutableStateFlow(0)

    /** Increments whenever an in-app POST_NOTIFICATIONS prompt completes so Settings refreshes immediately. */
    override val notificationPermissionVersion: StateFlow<Int> = _notificationPermissionVersion.asStateFlow()

    override fun hasRequestedNotificationPermission(): Boolean = with(host) {
        prefs.notificationPermissionRequested
    }

    override fun markNotificationPermissionRequested() {
        with(host) {
            prefs.notificationPermissionRequested = true
        }
    }

    override fun onNotificationPermissionResult(granted: Boolean) {
        with(host) {
            prefs.notificationPermissionRequested = true
            _notificationPermissionVersion.value += 1
            if (granted) {
                enqueueToneRotation(ViewerHost.CHANNEL_REGISTRATION_QUEUE_KEY) {
                    backgroundNotifications.ensureChannelsRegistered()
                }
            }
        }
    }

    /** Channel-separated, InboxStyle background notification manager with deep-link routing. */
    override val backgroundNotifications = createViewerHostBackgroundNotifications(runtime, this)

    /** Syncs Android OS Do Not Disturb state to Second Life Busy presence when opted in. */
    override val dndPresenceSyncController = DndPresenceSyncController(
        scope = scope,
        osDndActive = systemAudioPolicyGate.isDoNotDisturbActive,
        syncEnabled = syncAndroidDndToBusy,
        currentStatus = { with(host) { session.presenceConfig.value.status } },
        isAutoAwayActive = { with(host) { session.autoAwayActive.value } },
        onApplyOsDndPresence = { status -> with(host) { session.setPresenceFromOsDnd(status) } },
        isSessionConnected = session.state.map { it == ConnectionState.CONNECTED },
    )

    /** Foreground quick-reply toasts for live IM/group/conference arrivals. */
    override val quickReplyToasts = QuickReplyToastController(draftStore = chatDrafts)

    /**
     * Conversation key (`im:`/`group:`/`conference:`) of the thread open
     * in ChatScreen, reported by the chat surface; arrivals for it never
     * pop a quick-reply toast over the thread being read.
     */
    override val quickReplyOpenConversationKey = MutableStateFlow<String?>(null)

    private val quickReplyWiring = createViewerHostQuickReplyWiring(runtime, this)

    /** ChatScreen reports its open thread here; null when none is open. */
    override fun setQuickReplyOpenConversation(conversationKey: String?) {
        with(host) {
            quickReplyOpenConversationKey.value = conversationKey
        }
    }

    /** Currently selected companion alt account scope inside the Alt Monitor bottom sheet. */
    override val selectedCompanionAccountScope = MutableStateFlow<String?>(null)

    internal fun companionCapabilityHttpFor(
        grid: Grid,
        gridPolicy: EndpointPolicy,
    ): Http {
        with(host) {
            if (httpOverride != null || grid.key.equals(activeGrid.value.key, ignoreCase = true)) {
                return capabilityHttp
            }
            return createPolicyScopedHttpClient(
                endpointPolicy = gridPolicy,
                dispatcher = runtime.companionCapabilityHttpDispatcher,
            )
        }
    }

    internal fun companionHttpClientsFor(
        grid: Grid,
        gridPolicy: EndpointPolicy,
    ): Pair<Http, Http> {
        with(host) {
            if (httpOverride != null || grid.key.equals(activeGrid.value.key, ignoreCase = true)) {
                return capabilityHttp to eventQueueHttp
            }
            val companionCapabilityHttp = createPolicyScopedHttpClient(
                endpointPolicy = gridPolicy,
                dispatcher = runtime.companionCapabilityHttpDispatcher,
            )
            val companionEventQueueHttp = createPolicyScopedHttpClient(
                endpointPolicy = gridPolicy,
                dispatcher = runtime.companionEventQueueHttpDispatcher,
            )
            return companionCapabilityHttp to companionEventQueueHttp
        }
    }

    /** Manages up to two concurrent headless companion alt sessions alongside the primary 3D [session]. */
    override val companionSessionManager: CompanionSessionManager = createViewerHostCompanionSessionManager(runtime, this)

    /** Observable list of active or connecting headless companion alts. */
    override val companionAlts: StateFlow<List<CompanionAltState>> = companionSessionManager.companionAlts

    /**
     * Sends a quick reply from a toast, checking target presence, connection state,
     * and active RLVa `@sendim` restrictions. Clears the shared [chatDrafts] entry
     * only when the reply is handed to the session.
     */
    override fun sendQuickReply(item: QuickReplyToastItem, text: String): QuickReplySendResult {
        with(host) {
            val result = evaluateQuickReplySend(
                item = item,
                text = text,
                connectionState = session.state.value,
                rlvaEnabled = rlvaEnabled.value,
                canSendIm = { targetId -> session.rlva.canSendIm(targetId) },
                dispatch = { kind, targetId, cleanText, peerName ->
                    when (kind) {
                        QuickReplyToastKind.PRIVATE_IM -> session.sendInstantMessage(
                            toId = targetId,
                            text = cleanText,
                            peerName = peerName,
                        )

                        QuickReplyToastKind.GROUP_IM -> session.sendGroupChat(
                            groupId = targetId,
                            text = cleanText,
                        )

                        QuickReplyToastKind.CONFERENCE_IM -> session.sendConferenceChat(
                            targetId,
                            cleanText,
                        )
                    }
                },
            )
            if (result == QuickReplySendResult.Sent) {
                item.draftKey()?.let(chatDrafts::clear)
            }
            return result
        }
    }

    /** Opens the full conversation behind a toast and dismisses it while keeping any draft in [chatDrafts]. */
    override fun openQuickReply(item: QuickReplyToastItem) {
        with(host) {
            val targetId = item.replyTargetId ?: return
            if (item.draft.isNotBlank()) {
                item.draftKey()?.let { key -> chatDrafts.setDraft(key, item.draft) }
            }
            when (item.kind) {
                QuickReplyToastKind.PRIVATE_IM -> {
                    imTarget.value = targetId to item.title
                    backgroundNotifications.clearPrivateIm(targetId)
                }

                QuickReplyToastKind.GROUP_IM -> {
                    groupTarget.value = targetId to item.title
                    backgroundNotifications.clearGroupChat(targetId)
                }

                QuickReplyToastKind.CONFERENCE_IM -> {
                    conferenceTarget.value = targetId to item.title
                    backgroundNotifications.clearConferenceChat(targetId)
                }
            }
            val _ = quickReplyToasts.dismiss(item.coalesceKey)
        }
    }

    override fun onForegroundServiceTimeout(
        timedOutFgsTypes: Int,
        serviceStopped: Boolean,
    ) = with(host) {
        onForegroundServiceTimeoutImpl(timedOutFgsTypes = timedOutFgsTypes, serviceStopped = serviceStopped)
    }

    override fun clearForegroundServiceTimeoutState() = with(host) {
        clearForegroundServiceTimeoutStateImpl()
    }

    internal fun syncForegroundService(
        statusOverride: String?,
        foregroundEligible: Boolean,
        autoReconnectActive: Boolean,
    ) = with(host) {
        syncForegroundServiceImpl(
            statusOverride = statusOverride,
            foregroundEligible = foregroundEligible,
            autoReconnectActive = autoReconnectActive,
        )
    }

    override fun currentNotificationPrivacyPolicy(): NotificationPrivacyPolicy = with(host) {
        PrivacyShieldPolicy.resolveNotificationPrivacy(
            privacyShieldActive = privacyShieldState.value.isActive,
            canShowNames = !rlvaEnabled.value || session.rlva.canShowNames(),
            canShowLocation = !rlvaEnabled.value || session.rlva.canShowLocation(),
        )
    }

    override fun currentWearCompanionPrivacyPolicy(): WearCompanionPrivacyPolicy = with(host) {
        WearCompanionPrivacyPolicy.resolve(
            privacyShieldActive = privacyShieldState.value.isActive,
            canShowNames = !rlvaEnabled.value || session.rlva.canShowNames(),
            canShowLocation = !rlvaEnabled.value || session.rlva.canShowLocation(),
            canShowNearby = canShowNearby.value,
            canOpenInventory = !rlvaEnabled.value || session.rlva.canOpenInventory(),
            canReceiveChat = !rlvaEnabled.value || session.rlva.canReceiveChat(),
        )
    }

    /** Disconnected launcher shortcut action (Teleport Home / Favorite Landmark) queued until login. */
    override val pendingShortcutAction = MutableStateFlow<PendingShortcutAction?>(null)

    /** Pending saved-account switch from a launcher shortcut awaiting foreground biometric verification. */
    override val pendingBiometricAccountSwitch = MutableStateFlow<SavedAccountProfile?>(null)

    override fun consumePendingBiometricAccountSwitch(profile: SavedAccountProfile?) {
        if (profile == null || pendingBiometricAccountSwitch.value == profile) {
            pendingBiometricAccountSwitch.value = null
        }
    }

    override val pendingCrossGridReminderTeleport = MutableStateFlow<CrossGridReminderTeleportPrompt?>(null)

    /** Pending sensitive agent action URI (`pay`, `offerteleport`, `requestfriend`, `removefriend`, `mute`, `unmute`). */
    override val pendingAgentActionPrompt = MutableStateFlow<PendingUriAgentAction?>(null)

    // Declared before mcpApprovalNotifications and init {} because mcpApprovalNotifications.start()
    // runs inside init {} and synchronously reads toneRotationDispatcher via channelRegistrationContextProvider.
    override var toneRotationDispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO

    override val mcpApprovalNotifications = McpApprovalNotificationController(
        scope = scope,
        pendingApprovals = mcpPolicy.pendingApprovals,
        appInForeground = appInForeground,
        isInPictureInPictureMode = isInPictureInPictureMode,
        poster = AndroidMcpApprovalNotificationPoster(
            context = app,
            ensureChannels = { with(host) { backgroundNotifications.ensureChannelsRegistered() } },
            ensureChannelsWithContext = { with(host) { backgroundNotifications.ensureChannelsRegistered(it) } },
            channelConfigProvider = { channel ->
                with(host) {
                    BackgroundNotificationChannelConfig(
                        revision = notificationChannelRevisions.value[channel] ?: prefs.notificationChannelRevision(channel.channelId),
                        toneUri = notificationToneUris.value[channel],
                    )
                }
            },
        ),
        doNotDisturb = session.doNotDisturb,
        notifyMcpApprovals = notifyMcpApprovals,
        channelRegistrationContextProvider = { with(host) { toneRotationDispatcher } },
    )

    override val pendingWearableEdit = MutableStateFlow<PendingWearableEditRequest?>(null)

    internal fun registerExactAlarmPermissionReceiver() {
        with(host) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
            synchronized(exactAlarmPermissionReceiverLock) {
                if (resourcesReleased.get() || exactAlarmPermissionReceiver != null) return
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context?, intent: Intent?) {
                        if (intent?.action == AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED) {
                            backgroundKeepaliveScheduler.sync()
                        }
                    }
                }
                val registered = runCatching {
                    val _ = ContextCompat.registerReceiver(
                        app,
                        receiver,
                        IntentFilter(AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED),
                        ContextCompat.RECEIVER_NOT_EXPORTED,
                    )
                }.isSuccess
                if (registered) {
                    exactAlarmPermissionReceiver = receiver
                }
            }
        }
    }

    /**
     * Routes live [app.linkpoint.core.model.RadarPresenceEvent] transitions into Local Chat system
     * notices, non-modal floating toasts, and optional background notifications while enforcing
     * zone toggles, mute lists, RLVa `canShowNearby()`/`canShowNames()`/`canShowLocation()`, and
     * Do Not Disturb.
     */
    internal fun startRadarPresenceAlertRouting() {
        with(host) {
            session.setYoungAvatarAlertConfig(
                enabled = radarAlertYoungAvatarEnabled.value,
                maxDays = radarAlertYoungAvatarMaxDays.value,
            )
            val _ = scope.launch {
                session.radarPresenceEvents.collect { event ->
                    val rlvaActive = rlvaEnabled.value
                    val privacyActive = privacyShieldState.value.isActive
                    val canShowNames = !privacyActive && (!rlvaActive || session.rlva.canShowNames())
                    val canShowLocation = !rlvaActive || session.rlva.canShowLocation()
                    val watchlistEntry = safetyWatchlistStore.activeEntry(event.avatarId)
                    val isWatchlistTrigger = canShowNames && RadarAlertFormatter.isWatchlistAlertTrigger(
                        event = event,
                        watchlistEntry = watchlistEntry,
                    )
                    if (RadarAlertFormatter.shouldSuppress(
                            event = event,
                            mutedIds = session.mutedIds.value,
                            chatRangeEnabled = radarAlertChatRange.value,
                            drawDistanceEnabled = radarAlertDrawDistance.value,
                            regionEnabled = radarAlertRegion.value,
                            youngAvatarEnabled = radarAlertYoungAvatarEnabled.value,
                            canShowNames = canShowNames,
                            canShowNearby = canShowNearby.value,
                            watchlistEntry = watchlistEntry,
                        )
                    ) {
                        return@collect
                    }
                    val strings = RadarAlertStrings.fromContext(app)
                    val matchedTier = if (isWatchlistTrigger) watchlistEntry?.tier else null
                    val message = RadarAlertFormatter.formatMessage(
                        event = event,
                        canShowNames = canShowNames,
                        canShowLocation = canShowLocation,
                        strings = strings,
                        watchlistTier = matchedTier,
                    )
                    if (matchedTier != null) {
                        val resolvedName = event.displayName?.trim()?.takeIf { it.isNotEmpty() }
                            ?: watchlistEntry?.displayName?.takeIf { it.isNotEmpty() }
                            ?: strings.unknownResident
                        val roundedMeters = if (canShowLocation) {
                            event.distanceMeters?.takeIf { it.isFinite() && it >= 0.0 }?.toInt()
                        } else {
                            null
                        }
                        runtime.latestWatchlistAlert.value = RadarWatchlistAlertState(
                            avatarId = event.avatarId,
                            displayName = resolvedName,
                            tier = matchedTier,
                            zone = event.zone,
                            distanceMeters = roundedMeters,
                            message = message,
                            timestampMs = event.timestampMs,
                        )
                    }
                    if (radarAlertLocalChat.value || matchedTier != null) {
                        session.appendSystemMessage(message)
                    }
                    if ((radarAlertToast.value || matchedTier != null) && appInForeground.value && !session.doNotDisturb.value) {
                        notificationPresentation.enqueueRadarAlertToast(
                            NotificationRecord(
                                id = "radar_${event.avatarId}_${event.zone}_${event.transition}_${event.timestampMs}",
                                category = NotificationCategory.ALERTS,
                                kind = NotificationKind.SIMULATOR_ALERT,
                                title = if (matchedTier != null) strings.watchlistTitle else strings.title,
                                body = message,
                                timestampMs = event.timestampMs,
                                modal = false,
                                senderId = event.avatarId.toString(),
                            ),
                        )
                    }
                    if ((notifyRadarAlerts.value || matchedTier != null) && !appInForeground.value && !session.doNotDisturb.value) {
                        val alertKey = "radar:${event.avatarId}:${event.zone}:${event.transition}:${event.timestampMs}"
                        backgroundNotifications.onRadarPresenceAlert(
                            alertKey = alertKey,
                            summaryLine = message,
                            timestampMs = event.timestampMs,
                        )
                    }
                }
            }
        }
    }

    override fun openPaymentModal(target: PaymentTarget) {
        with(host) {
            paymentTarget.value = target
        }
    }

    override fun dismissPaymentModal() {
        with(host) {
            paymentTarget.value = null
        }
    }

    /**
     * Routes a teleport SLURL (and optional attached [app.linkpoint.viewer.calendar.EventReadyKit])
     * originating from a scheduled event reminder. If [reminderGridScope] is non-blank and does not
     * match the active grid scope, queues an explicit cross-grid confirmation prompt before
     * running any outfit, look preset, teleport, or invite actions.
     */
    override fun handleReminderSlurl(
        rawUri: String,
        reminderGridScope: String,
        reminderId: String?,
    ): Boolean = with(host) {
        handleReminderSlurlImpl(
            rawUri = rawUri,
            reminderGridScope = reminderGridScope,
            reminderId = reminderId,
        )
    }

    override fun confirmCrossGridReminderTeleport() = with(host) {
        confirmCrossGridReminderTeleportImpl()
    }

    override fun dismissCrossGridReminderTeleport() {
        with(host) {
            pendingCrossGridReminderTeleport.value = null
        }
    }

    /** Handles static and dynamic Android launcher shortcut intents with safe disconnected queuing. */
    override fun handleLauncherShortcut(action: LauncherShortcutAction) = with(host) {
        handleLauncherShortcutImpl(action)
    }

    override fun dismissPendingAgentAction() {
        with(host) {
            pendingAgentActionPrompt.value = null
        }
    }

    override fun confirmPendingAgentAction() = with(host) {
        confirmPendingAgentActionImpl()
    }

    internal fun refreshRentRemindersLocale(refreshContext: Context) {
        with(host) {
            landWatchdog.scheduleLocaleReconciliation(refreshContext)
        }
    }

    override fun setPrivacyShieldManualEnabled(enabled: Boolean) {
        with(host) {
            privacyShieldController.setManualEnabled(enabled)
        }
    }

    override fun dismissPrivacyShieldScreenshotNotice() {
        with(host) {
            privacyShieldController.dismissScreenshotNotice()
        }
    }

    override fun syncPrivacyShieldFromPrefs() {
        with(host) {
            privacyShieldController.syncFromPersistedManualEnabled(prefs.privacyShieldManualEnabled)
        }
    }

    /**
     * Enables or disables Pocket 3D-Off mode, persisting the choice without altering saved Wi-Fi
     * graphics preferences (`maxTextureDimension`, `keepWorldSceneInBackground`, etc.).
     */
    override fun setPocketModeEnabled(enabled: Boolean) {
        with(host) {
            prefs.pocketModeEnabled = enabled
            val changed = _pocketModeEnabled.value != enabled
            applyPocketModeRuntime(enabled)
            _pocketModeEnabled.value = enabled
            if (enabled) {
                cancelBackgroundWorldTeardown()
            } else if (!appInForeground.value && !keepWorldSceneInBackground.value) {
                scheduleBackgroundWorldTeardown()
            }
            if (changed) {
                bugReporter.recordBreadcrumb("lifecycle", if (enabled) "Pocket 3D-Off enabled" else "Pocket 3D-Off disabled")
            }
            requestQuickSettingsTilesRefresh(app)
        }
    }

    override fun togglePocketMode(): Boolean {
        with(host) {
            val next = !_pocketModeEnabled.value
            setPocketModeEnabled(next)
            return next
        }
    }

    override fun syncPocketModeFromPrefs() {
        with(host) {
            val persisted = prefs.pocketModeEnabled
            if (_pocketModeEnabled.value != persisted) {
                applyPocketModeRuntime(persisted)
                _pocketModeEnabled.value = persisted
                if (persisted) {
                    cancelBackgroundWorldTeardown()
                }
                requestQuickSettingsTilesRefresh(app)
            }
        }
    }

    internal fun applyPocketModeRuntime(enabled: Boolean) {
        with(host) {
            // Update the mounted engine before publishing the host state that unmounts WorldScreen.
            // A composable effect can otherwise be disposed before it suppresses headless warmup.
            currentActiveWorldRenderEngine()?.pocketModeEnabled = enabled
            textures.setSceneFetchPaused(enabled)
            meshes.setSceneFetchPaused(enabled)
            session.setPocketModeEnabled(enabled)
        }
    }

    override fun panicStopLovense() = with(host) {
        session.lovense.panicStop()
    }

    /**
     * Toggle the strictly in-memory Grief Panic Shield without mutating saved user preferences.
     *
     * When activating (`false -> true`), snapshots forensic metadata (region, coordinates, nearby
     * radar roster, recent local chat, and staged Grief Guard incidents) before visual overrides
     * apply, activates the shield immediately without blocking audio mute or particle cutoff, and
     * asynchronously captures & attaches the pre-shield JPEG2000 screenshot and preview thumbnail.
     */
    override fun setGriefPanicShieldActive(active: Boolean) {
        with(host) {
            val wasActive = griefPanicShieldController.isActive
            val capturedDossier = if (!wasActive && active) {
                capturePanicShieldForensicSnapshotSync()
            } else {
                null
            }
            griefPanicShieldController.setActive(active)
            if (capturedDossier != null) {
                attachPanicShieldScreenshotAsync(
                    accountScope = capturedDossier.first,
                    dossierId = capturedDossier.second.id,
                )
            }
        }
    }

    /** Toggle the one-tap Grief Panic Shield and return the new active state. */
    override fun toggleGriefPanicShield(): Boolean = with(host) {
        val next = !griefPanicShieldController.isActive
        setGriefPanicShieldActive(next)
        next
    }

    /** Arm or clear the strictly in-memory Safe Arrival render override without mutating Prefs. */
    override fun setSafeArrivalOverrideActive(active: Boolean, targetRegionName: String?) {
        with(host) {
            if (active) {
                safeArrivalOverrideController.activate(targetRegionName)
            } else {
                safeArrivalOverrideController.deactivate()
            }
        }
    }

    /** Restore exact saved render settings after arriving in Safe Arrival mode. */
    override fun restoreNormalVisualsFromSafeArrival() {
        with(host) {
            safeArrivalOverrideController.deactivate()
        }
    }

    override fun confirmPreTeleportSafeArrival(enableCrowdDiet: Boolean) {
        with(host) {
            preTeleportReadinessCoordinator.confirmSafeArrival(enableCrowdDiet = enableCrowdDiet)
        }
    }

    /**
     * Restore a GriefGuard-quarantined UUID immediately and exempt it for the remainder of this
     * session so legitimate emitters or sound systems are not re-quarantined.
     */
    override fun restoreGriefGuardIncident(targetId: UUID): Boolean = with(host) {
        griefGuard.restoreIncident(targetId) { removeFromAssetBlacklist(it) }
    }

    /** Promote a staged GriefGuard temporary quarantine incident to the permanent Asset Blacklist. */
    override fun promoteGriefGuardIncidentPermanent(incident: GriefGuardIncident): Boolean {
        with(host) {
            val label = incident.objectName?.takeIf { it.isNotBlank() }
                ?: incident.offenderName?.takeIf { it.isNotBlank() }
                ?: incident.targetId.toString().take(8)
            val added = derenderPermanent(
                id = incident.targetId,
                name = label,
                type = incident.targetType,
            )
            if (incident.reason.isCommunicationSpam) {
                session.muteEntity(
                    id = incident.targetId,
                    name = label,
                    isObject = incident.targetType == AssetBlacklistType.OBJECT,
                )
            }
            if (added || incident.reason.isCommunicationSpam) {
                griefGuard.markPromotedPermanent(incident.targetId)
            }
            return added || incident.reason.isCommunicationSpam
        }
    }

    /** Dismiss the active HUD quarantine toast/banner without restoring the quarantined source. */
    override fun dismissGriefGuardBanner() {
        with(host) {
            griefGuard.dismissLatestBanner()
        }
    }

    override fun setNotifyPrivateIm(on: Boolean) {
        with(host) {
            prefs.notifyPrivateIm = on
            notifyPrivateIm.value = on
        }
    }

    override fun setNotifyVipFriendIm(on: Boolean) {
        with(host) {
            prefs.notifyVipFriendIm = on
            notifyVipFriendIm.value = on
        }
    }

    override fun setNotifyGroupChat(on: Boolean) {
        with(host) {
            prefs.notifyGroupChat = on
            notifyGroupChat.value = on
        }
    }

    override fun setNotifyLocalChat(on: Boolean) {
        with(host) {
            prefs.notifyLocalChat = on
            notifyLocalChat.value = on
        }
    }

    override fun setNotifyInventoryOffers(on: Boolean) {
        with(host) {
            prefs.notifyInventoryOffers = on
            notifyInventoryOffers.value = on
        }
    }

    override fun setNotifyWorldAlerts(on: Boolean) {
        with(host) {
            prefs.notifyWorldAlerts = on
            notifyWorldAlerts.value = on
        }
    }

    override fun setNotifyRadarAlerts(on: Boolean) {
        with(host) {
            prefs.notifyRadarAlerts = on
            notifyRadarAlerts.value = on
        }
    }

    override fun setNotifyMcpApprovals(on: Boolean) {
        with(host) {
            prefs.notifyMcpApprovals = on
            notifyMcpApprovals.value = on
        }
    }

    override fun setNotifyEventReminders(on: Boolean) {
        with(host) {
            prefs.notifyEventReminders = on
            notifyEventReminders.value = on
        }
    }

    override fun setNotifyScheduledGroupNotices(on: Boolean) {
        with(host) {
            prefs.notifyScheduledGroupNotices = on
            notifyScheduledGroupNotices.value = on
        }
    }

    override fun setRadarAlertChatRange(on: Boolean) {
        with(host) {
            prefs.radarAlertChatRange = on
            radarAlertChatRange.value = on
        }
    }

    override fun setRadarAlertRegion(on: Boolean) {
        with(host) {
            prefs.radarAlertRegion = on
            radarAlertRegion.value = on
        }
    }

    override fun setRadarAlertYoungAvatarEnabled(on: Boolean) {
        with(host) {
            prefs.radarAlertYoungAvatarEnabled = on
            radarAlertYoungAvatarEnabled.value = on
            session.setYoungAvatarAlertConfig(
                enabled = on,
                maxDays = radarAlertYoungAvatarMaxDays.value,
            )
        }
    }

    override fun setRadarAlertYoungAvatarMaxDays(days: Int) {
        with(host) {
            val clamped = days.coerceIn(
                Prefs.MIN_RADAR_ALERT_YOUNG_AVATAR_MAX_DAYS,
                Prefs.MAX_RADAR_ALERT_YOUNG_AVATAR_MAX_DAYS,
            )
            prefs.radarAlertYoungAvatarMaxDays = clamped
            radarAlertYoungAvatarMaxDays.value = clamped
            session.setYoungAvatarAlertConfig(
                enabled = radarAlertYoungAvatarEnabled.value,
                maxDays = clamped,
            )
        }
    }

    override fun setRadarAlertLocalChat(on: Boolean) {
        with(host) {
            prefs.radarAlertLocalChat = on
            radarAlertLocalChat.value = on
        }
    }

    override fun setRadarAlertToast(on: Boolean) {
        with(host) {
            prefs.radarAlertToast = on
            radarAlertToast.value = on
        }
    }

    override fun setFriendPresenceToast(on: Boolean) {
        with(host) {
            prefs.friendPresenceToast = on
            friendPresenceToast.value = on
        }
    }

    override fun ignoreSimulatorAlert(
        record: NotificationRecord,
        displayLabel: String?,
        ignoredAtMs: Long,
    ): Boolean {
        val entry = IgnoredAlertRecord.fromNotificationRecord(
            record = record,
            ignoredAtMs = ignoredAtMs,
            displayLabel = displayLabel,
        ) ?: return false
        with(host) {
            val updated = buildList {
                add(entry)
                ignoredSimulatorAlerts.value.forEach { existing ->
                    if (existing.alertKey != entry.alertKey && size < IgnoredAlertRecord.MAX_RECORDS) {
                        add(existing)
                    }
                }
            }
            prefs.ignoredSimulatorAlerts = updated
            ignoredSimulatorAlerts.value = updated
        }
        return true
    }

    override fun restoreIgnoredSimulatorAlert(alertKey: String) {
        val cleanKey = alertKey.trim()
        if (cleanKey.isEmpty()) return
        with(host) {
            val updated = ignoredSimulatorAlerts.value.filterNot { it.alertKey == cleanKey }
            if (updated.size == ignoredSimulatorAlerts.value.size) return
            prefs.ignoredSimulatorAlerts = updated
            ignoredSimulatorAlerts.value = updated
        }
    }

    override fun restoreAllIgnoredSimulatorAlerts() {
        with(host) {
            if (ignoredSimulatorAlerts.value.isEmpty() && prefs.ignoredSimulatorAlerts.isEmpty()) return
            prefs.ignoredSimulatorAlerts = emptyList()
            ignoredSimulatorAlerts.value = emptyList()
        }
    }

    override fun setNotifyAppUpdates(on: Boolean) {
        with(host) {
            prefs.notifyAppUpdates = on
            notifyAppUpdates.value = on
        }
    }

    override fun setNotifyChatBubbles(on: Boolean) {
        with(host) {
            prefs.notifyChatBubbles = on
            notifyChatBubbles.value = on
        }
    }

    override fun setKeywordAlertsEnabled(enabled: Boolean) {
        with(host) {
            prefs.setKeywordAlertsEnabledForAccount(activeAccountKey(), enabled)
            keywordAlertConfig.update { it.copy(enabled = enabled) }
            companionAlertFilterPolicy.invalidateKeywordMatcher()
        }
    }

    override fun setKeywordAlertsList(rawKeywords: String) {
        with(host) {
            prefs.setKeywordAlertsListForAccount(activeAccountKey(), rawKeywords)
            keywordAlertConfig.update { it.copy(rawKeywords = rawKeywords) }
            companionAlertFilterPolicy.invalidateKeywordMatcher()
        }
    }

    override fun setKeywordAlertsNegativeList(rawKeywords: String) {
        with(host) {
            prefs.setKeywordAlertsNegativeListForAccount(activeAccountKey(), rawKeywords)
            keywordAlertConfig.update { it.copy(rawNegativeKeywords = rawKeywords) }
            companionAlertFilterPolicy.invalidateKeywordMatcher()
        }
    }

    override fun setKeywordAlertsIncludeAvatarName(include: Boolean) {
        with(host) {
            prefs.setKeywordAlertsIncludeAvatarNameForAccount(activeAccountKey(), include)
            keywordAlertConfig.update { it.copy(includeAvatarName = include) }
            companionAlertFilterPolicy.invalidateKeywordMatcher()
        }
    }

    override fun setKeywordAlertsWholeWords(wholeWords: Boolean) {
        with(host) {
            prefs.setKeywordAlertsWholeWordsForAccount(activeAccountKey(), wholeWords)
            keywordAlertConfig.update { it.copy(wholeWordsOnly = wholeWords) }
            companionAlertFilterPolicy.invalidateKeywordMatcher()
        }
    }

    override fun setKeywordAlertsWatchLocal(watch: Boolean) {
        with(host) {
            prefs.setKeywordAlertsWatchLocalForAccount(activeAccountKey(), watch)
            keywordAlertConfig.update { it.copy(watchLocalChat = watch) }
            companionAlertFilterPolicy.invalidateKeywordMatcher()
        }
    }

    override fun setKeywordAlertsWatchPrivateIm(watch: Boolean) {
        with(host) {
            prefs.setKeywordAlertsWatchPrivateImForAccount(activeAccountKey(), watch)
            keywordAlertConfig.update { it.copy(watchPrivateIm = watch) }
            companionAlertFilterPolicy.invalidateKeywordMatcher()
        }
    }

    override fun setKeywordAlertsWatchGroup(watch: Boolean) {
        with(host) {
            prefs.setKeywordAlertsWatchGroupForAccount(activeAccountKey(), watch)
            keywordAlertConfig.update { it.copy(watchGroupChat = watch) }
            companionAlertFilterPolicy.invalidateKeywordMatcher()
        }
    }

    override fun isLatestToneRequest(channelKey: String, seq: Long): Boolean = with(host) {
        toneRequestCoordinator.isLatestToneRequest(channelKey, seq)
    }

    override fun advanceAllToneRequestSeqs() = with(host) {
        toneRequestCoordinator.advanceAllToneRequestSeqs()
    }

    override fun <T> withToneRotationLock(block: () -> T): T = with(host) {
        toneRequestCoordinator.withToneRotationLock(block)
    }

    override fun enqueueToneRotation(
        channelKey: String,
        block: suspend () -> Unit,
    ) = with(host) {
        toneRequestCoordinator.enqueueToneRotation(channelKey, block)
    }

    override suspend fun awaitPendingToneRotations() = with(host) {
        toneRequestCoordinator.awaitPendingToneRotations()
    }

    override fun queryVersionedChannelCanBypassDnd(versionedChannelId: String): Boolean = with(host) {
        queryVersionedChannelCanBypassDndImpl(versionedChannelId)
    }

    internal fun recordDndOverrideLostChannelIds(newlyLostChannelIds: Set<String>) = with(host) {
        recordDndOverrideLostChannelIdsImpl(newlyLostChannelIds)
    }

    /**
     * Returns whether the active OS `NotificationChannel` for [channel] currently has Android's
     * Override Do Not Disturb enabled (`NotificationChannel.canBypassDnd()`).
     */
    override fun activeChannelCanBypassDnd(channel: BackgroundNotificationChannel): Boolean = with(host) {
        activeChannelCanBypassDndImpl(channel)
    }

    /** Returns whether the active app updates OS channel currently bypasses Do Not Disturb. */
    override fun activeAppUpdatesChannelCanBypassDnd(): Boolean = with(host) {
        activeAppUpdatesChannelCanBypassDndImpl()
    }

    /** Returns whether the active OS channel for logical [channelKey] currently bypasses Do Not Disturb. */
    override fun activeChannelKeyCanBypassDnd(channelKey: String): Boolean = with(host) {
        activeChannelKeyCanBypassDndImpl(channelKey)
    }

    /** Reloads persisted DND-override-lost channels and clears any whose OS override was re-enabled. */
    override fun refreshDndOverrideLostChannels() = with(host) {
        refreshDndOverrideLostChannelsImpl()
    }

    /** Dismisses the persisted Do Not Disturb override re-enable prompt. */
    override fun dismissDndOverrideLostNotice() = with(host) {
        dismissDndOverrideLostNoticeImpl()
    }

    /**
     * Updates UI state immediately for [channel] and asynchronously persists [toneUri], increments
     * its Android notification channel revision counter, creates the new versioned channel
     * preserving OS customizations, and deletes the prior channel ID on [toneRotationDispatcher] in
     * strict per-channel order with latest-wins coalescing. Returns early without rotating when
     * superseded or when the live OS channel sound already matches [toneUri].
     */
    override fun setNotificationTone(channel: BackgroundNotificationChannel, toneUri: String?) = with(host) {
        toneRequestCoordinator.setBackgroundTone(channel, toneUri)
    }

    /**
     * Updates app updates tone UI state immediately and asynchronously persists [toneUri],
     * increments the device-local app updates channel revision counter, creates the new
     * `app_updates_v<revision>` channel with `USAGE_NOTIFICATION`, and deletes the superseded
     * channel ID on [toneRotationDispatcher] in strict revision order with latest-wins coalescing.
     */
    override fun setAppUpdatesTone(toneUri: String?) = with(host) {
        toneRequestCoordinator.setAppUpdatesTone(toneUri)
    }

    /**
     * Queues a one-shot request to focus [wearableType] (and optional layer [itemId]) in
     * `AppearanceEditorTab`, selects the `appearance` sub-view on `OUTFITS`, and switches the app
     * destination to `OUTFITS`.
     */
    override fun requestWearableEdit(wearableType: WearableType, itemId: UUID?) {
        with(host) {
            val stamp = System.nanoTime()
            pendingWearableEdit.value = PendingWearableEditRequest(
                requestId = stamp,
                wearableType = wearableType,
                itemId = itemId,
            )
            subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "appearance")
            requestAppNavigation(tab = "OUTFITS", clearMoreScreen = true)
        }
    }

    override fun consumeWearableEdit(requestId: Long) {
        with(host) {
            if (pendingWearableEdit.value?.requestId == requestId) pendingWearableEdit.value = null
        }
    }

    override fun setSyncAndroidDndToBusy(enabled: Boolean) = with(host) {
        setSyncAndroidDndToBusyImpl(enabled)
    }

    internal fun activePrimaryCompanionScope(): String = with(host) {
        activePrimaryCompanionScopeImpl()
    }

    internal fun activePrimaryCanonicalCompanionScope(): String = with(host) {
        activePrimaryCanonicalCompanionScopeImpl()
    }

    override fun recordOutfitWear(
        folderId: UUID,
        fallbackName: String?,
        wornAtMs: Long,
    ) = with(host) {
        recordOutfitWearImpl(folderId, fallbackName, wornAtMs)
    }

    internal fun scheduleAppSearchLandmarksSync(
        accountScope: String,
        gridKey: String,
        residentName: String,
    ) = with(host) {
        appSearchSyncController.scheduleLandmarksSync(accountScope, gridKey, residentName)
    }

    internal fun scheduleAppSearchOutfitsSync(accountScope: String) = with(host) {
        appSearchSyncController.scheduleOutfitsSync(accountScope)
    }

    internal fun scheduleAppSearchFriendsSync(
        accountScope: String,
        friends: List<app.linkpoint.core.model.Friend>,
    ) = with(host) {
        appSearchSyncController.scheduleFriendsSync(accountScope, friends)
    }

    override fun setPerformanceNotificationSummary(enabled: Boolean) = with(host) {
        performanceDeckController.setShowNotificationSummary(enabled)
    }

    /** Selects a companion alt tab inside the Alt Monitor bottom sheet and clears its unread badge. */
    override fun selectCompanionAlt(accountScope: String) = with(host) {
        selectCompanionAltImpl(accountScope)
    }

    /**
     * Starts a headless companion alt session for [profile] without disconnecting the active 3D
     * primary [session]. Callers must run [BiometricGatePolicy] before invoking this method when
     * biometric saved-account unlock is enabled.
     */
    override fun startCompanionAccount(profile: SavedAccountProfile): CompanionStartResult = with(host) {
        startCompanionAccountImpl(profile)
    }

    /**
     * Reconnects a disconnected headless companion alt session for [profile] in place while
     * preserving its inbox history. Callers must run [BiometricGatePolicy] before invoking this
     * method when biometric saved-account unlock is enabled.
     */
    override fun reconnectCompanionAccount(profile: SavedAccountProfile): CompanionStartResult = with(host) {
        reconnectCompanionAccountImpl(profile)
    }

    /** Cleanly disconnects a headless companion alt without affecting the primary 3D session. */
    override fun disconnectCompanionAccount(accountScope: String) = with(host) {
        disconnectCompanionAccountImpl(accountScope)
    }

    /**
     * Promotes a monitored companion alt to the active 3D primary session by cleanly disconnecting
     * its headless companion session first and then running [switchToSavedAccount].
     */
    override fun promoteCompanionToPrimary(
        profile: SavedAccountProfile,
        biometricVerified: Boolean,
    ) = with(host) {
        promoteCompanionToPrimaryImpl(profile, biometricVerified = biometricVerified)
    }

    /** Selects an IM reply recipient for the specified companion alt. */
    override fun selectCompanionReplyTarget(
        accountScope: String,
        peerId: UUID,
        peerName: String,
    ) = with(host) {
        selectCompanionReplyTargetImpl(accountScope, peerId, peerName)
    }

    /** Sends an inline IM over the companion alt's [ViewerSession] (never the primary session). */
    override fun sendCompanionInstantMessage(
        accountScope: String,
        peerId: UUID,
        text: String,
        peerName: String?,
    ): Boolean = with(host) {
        sendCompanionInstantMessageImpl(accountScope, peerId, text, peerName)
    }

    /** Accepts a pending inventory offer on the specified companion alt's [ViewerSession]. */
    override fun acceptCompanionInventoryOffer(
        accountScope: String,
        offerId: UUID,
    ): Boolean = with(host) {
        companionSessionManager.acceptInventoryOffer(accountScope, offerId)
    }

    /** Declines a pending inventory offer on the specified companion alt's [ViewerSession]. */
    override fun declineCompanionInventoryOffer(
        accountScope: String,
        offerId: UUID,
    ): Boolean = with(host) {
        companionSessionManager.declineInventoryOffer(accountScope, offerId)
    }

    /** Toggle a single wearable/alpha diff entry (remove added or restore displaced item). */
    override suspend fun toggleTryOnWearableDiff(
        entry: app.linkpoint.core.TryOnWearableDiffEntry,
    ): OutfitActionResult = with(host) {
        tryOnSandboxController.toggleWearableDiff(entry)
    }
}
