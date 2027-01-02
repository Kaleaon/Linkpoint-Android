package app.linkpoint.viewer

import android.content.Context
import app.linkpoint.core.DeviceHardwareProfile
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.OutboundChatFlushReport
import app.linkpoint.core.OutboundChatQueue
import app.linkpoint.core.QueuedChatMessage
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.chat.AutoReplaceList
import app.linkpoint.core.chat.BoundedTranslationCache
import app.linkpoint.core.chat.ChatOutboundOptions
import app.linkpoint.core.image.TextureMemoryTier
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.UploadedAssetResult
import app.linkpoint.core.scene.AnimFetcher
import app.linkpoint.core.scene.AssetStreamingTier
import app.linkpoint.core.scene.AvatarPoseTimelineState
import app.linkpoint.core.scene.MiniMapNavigation
import app.linkpoint.core.scene.MiniMapSpatialPin
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.scene.MiniMapZoom
import app.linkpoint.core.scene.SpatialPin
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.core.tools.AoRuntimeState
import app.linkpoint.core.tools.AoSet
import app.linkpoint.core.tools.AoSlot
import app.linkpoint.core.tools.ZhaoAoImportResult
import app.linkpoint.viewer.ViewerHost.MemoryTrimEvent
import app.linkpoint.viewer.chat.ChatAiModelGovernance
import app.linkpoint.viewer.chat.ChatIntelligenceController
import app.linkpoint.viewer.chat.ChatTranslationController
import app.linkpoint.viewer.chat.ChatTranslationError
import app.linkpoint.viewer.chat.MlKitChatIntelligenceEngine
import app.linkpoint.viewer.chat.MlKitChatTranslationEngine
import app.linkpoint.viewer.chat.SharedPreferencesTranslationModelLruStore
import app.linkpoint.viewer.chat.TranslationModelGovernance
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.net.CellularDataSaverPolicy
import app.linkpoint.viewer.notifications.ImSnoozeReminderScheduler
import app.linkpoint.viewer.theme.CustomThemeJsonCodec
import app.linkpoint.viewer.theme.ThemeValidationResult
import app.linkpoint.viewer.ui.AppearanceDraftController
import app.linkpoint.viewer.ui.LocalChatRange
import app.linkpoint.viewer.ui.NotecardEditorSessionStore
import app.linkpoint.viewer.ui.ScriptEditorDraftStore
import app.linkpoint.viewer.world.MobileMaterialCompiler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID

interface ViewerHostChatDomain {
    val outboundChatQueue: OutboundChatQueue
    fun cacheOperationMessage(resId: Int, vararg args: Any): String
    fun cacheOperationQuantityMessage(resId: Int, quantity: Int, vararg args: Any): String
    val cacheTotalLimitMb: MutableStateFlow<Int>
    val mapTileCacheTrimSignal: StateFlow<Long>
    val hudLoupeTrimSignal: StateFlow<Long>
    val dressingRoomTrimEvent: StateFlow<MemoryTrimEvent>
    val bulkUploadTrimEvent: StateFlow<MemoryTrimEvent>
    val oxpBackupTrimEvent: StateFlow<MemoryTrimEvent>
    val creativeToolTrimEvent: StateFlow<MemoryTrimEvent>
    val scriptEditorTrimEvent: StateFlow<MemoryTrimEvent>
    val notecardEditorTrimEvent: StateFlow<MemoryTrimEvent>
    val sharedMediaTrimEvent: StateFlow<MemoryTrimEvent>
    fun emitSharedMediaTrim(tier: MemoryTrimTier)
    val scriptEditorDrafts: ScriptEditorDraftStore
    val notecardEditorSessions: NotecardEditorSessionStore
    val appearanceDraft: AppearanceDraftController
    val scriptDebugMirrorToLocalChat: MutableStateFlow<Boolean>
    fun setScriptDebugMirrorToLocalChat(enabled: Boolean)
    val animations: AnimFetcher
    fun currentLoginFormDraft(accountKey: String): LoginFormDraft?
    fun updateLoginFormDraft(
        accountKey: String,
        password: String,
        passwordVisible: Boolean,
        passwordEditedManually: Boolean,
        unlockedAccountKey: String?,
    )
    fun clearLoginFormDraft()
    val hasRetainedDisconnectChat: kotlinx.coroutines.flow.StateFlow<Boolean>
    val chatLogsEnabled: MutableStateFlow<Boolean>
    val serverDmHistorySyncEnabled: MutableStateFlow<Boolean>
    val chatTranslationFollowsAppLanguage: MutableStateFlow<Boolean>
    val chatTranslationTargetLanguage: MutableStateFlow<String>
    val chatTranslationLocalAuto: MutableStateFlow<Boolean>
    val chatTranslationAutoThreadIds: MutableStateFlow<Set<String>>
    val chatTranslationWifiOnly: MutableStateFlow<Boolean>
    val chatTranslationController: ChatTranslationController
    val chatAiSmartReplyEnabled: MutableStateFlow<Boolean>
    val chatAiSmartReplyAutoSend: MutableStateFlow<Boolean>
    val chatAiWifiOnly: MutableStateFlow<Boolean>
    val chatAiOptOutThreadIds: MutableStateFlow<Set<String>>
    val chatAiModelGovernance: ChatAiModelGovernance
    val chatIntelligenceController: ChatIntelligenceController
    val chatLogStore: app.linkpoint.viewer.data.ChatLogStore
    val notecardDraftStore: app.linkpoint.viewer.data.NotecardDraftStore
    val scriptRevisionStore: app.linkpoint.viewer.data.ScriptRevisionStore
    val groupNoticeComposerStore: app.linkpoint.viewer.data.GroupNoticeComposerStore
    val merchantReplyTemplateStore: app.linkpoint.viewer.data.MerchantReplyTemplateStore
    val merchantReplyTemplates: MerchantReplyTemplateController
    val pendingSpatialPinImport: MutableStateFlow<PendingSpatialPinImport?>
    val localChatRange: StateFlow<LocalChatRange>
    val aoRuntime: MutableStateFlow<AoRuntimeState>
    val showChatBubbles: MutableStateFlow<Boolean>
    val chatBubbleOpacity: MutableStateFlow<Float>
    val chatBubbleFadeSeconds: MutableStateFlow<Int>
    val showObjectChatBubbles: MutableStateFlow<Boolean>
    fun currentKeywordMatcher(): KeywordAlertMatcher
    val autoSendDictatedChat: MutableStateFlow<Boolean>
    val chatBarCommandLineEnabled: MutableStateFlow<Boolean>
    val rezPlatformSizeMeters: MutableStateFlow<Float>
    val chatAllowMuPose: MutableStateFlow<Boolean>
    val chatAutoSplitLongMessages: MutableStateFlow<Boolean>
    val chatAutoReplaceEnabled: MutableStateFlow<Boolean>
    val chatAutoReplaceLists: MutableStateFlow<List<AutoReplaceList>>
    fun onBubbleWindowStarted(token: Any)
    fun onBubbleWindowStopped(token: Any)
    fun isPrimarySessionActiveOrReconnecting(): Boolean
    val imTarget: MutableStateFlow<Pair<UUID, String>?>
    val pendingChatDropPayload: MutableStateFlow<app.linkpoint.viewer.ui.InventoryDragPayload?>
    val chatSentHistory: ChatSentHistoryStore
    val dismissedImThreads: ImDismissedThreadStore
    val imInboxTriageStore: app.linkpoint.viewer.data.ImInboxTriageStore
    val imInboxTriage: ImInboxTriageController
    val chatNavigationState: ChatNavigationStateStore
    val chatTabTarget: MutableStateFlow<Pair<Long, Int>?>
    val pendingChatCommandPrompt: MutableStateFlow<PendingChatCommand?>
    val pendingObjectImInfo: MutableStateFlow<PendingObjectImInfo?>
    val avatarPoseTimelineState: MutableStateFlow<AvatarPoseTimelineState>
    val miniMapState: MutableStateFlow<MiniMapState>
    val mcpApprovalTimeoutMs: StateFlow<Long>
    val chatScreenVisible: MutableStateFlow<Boolean>
    fun setChatScreenVisible(visible: Boolean)
    fun clearRetainedChat()
    var lastCacheLimitReconfigureJob: kotlinx.coroutines.Job?
    fun applyCacheTotalLimitMbAsync(limitMb: Int): kotlinx.coroutines.Job
    fun setCacheTotalLimitMb(limitMb: Int)
    fun handleInboundSharedImage(
        filePath: String,
        displayName: String,
        sourceAppLabel: String? = null,
    )
    fun handleInboundSharedImageBatch(
        batchDirPath: String,
        items: List<PendingInboundUpload.StagedImageItem>,
        sourceAppLabel: String? = null,
    )
    fun routePendingShareToLocalChat()
    fun routePendingShareToIm(
        peerId: UUID,
        displayName: String,
    )
    fun canQueueOutboundChat(): Boolean
    fun activeChatSessionGridKey(): String?
    fun activeChatSessionAccountId(): UUID?
    fun canSendImTo(
        targetId: UUID?,
        targetName: String? = null,
        isGroup: Boolean = false,
        groupName: String? = null,
    ): Boolean
    fun canStartImTo(
        targetId: UUID?,
        targetName: String? = null,
        isGroup: Boolean = false,
        groupName: String? = null,
    ): Boolean
    fun enqueuePrivateIm(
        peerId: UUID,
        text: String,
        peerName: String? = null,
        sessionId: UUID? = null,
    ): QueuedChatMessage?
    fun enqueueLocalChat(
        text: String,
        chatType: Int = 1,
        channel: Int = 0,
    ): QueuedChatMessage?
    fun cancelQueuedChatMessage(clientId: String): Boolean
    fun pruneExpiredOutboundChat(): List<QueuedChatMessage>
    fun flushOutboundChatQueueOnConnect(): OutboundChatFlushReport
    fun dismissPendingChatCommand()
    fun confirmPendingChatCommand()
    fun dismissPendingObjectImInfo()
    fun importCustomThemeJson(json: String): ThemeValidationResult
    fun minimiseLayoutPanel(panelId: String)
    fun unminimiseLayoutPanel(panelId: String)
    fun setShowChatBubbles(enabled: Boolean)
    fun setChatBubbleOpacity(opacity: Float)
    fun setChatBubbleFadeSeconds(seconds: Int)
    fun setShowObjectChatBubbles(enabled: Boolean)
    fun syncCellularDataSaverRuntime()
    fun setAutoSendDictatedChat(on: Boolean)
    fun setChatBarCommandLineEnabled(on: Boolean)
    fun setRezPlatformSizeMeters(meters: Float)
    fun setChatAllowMuPose(on: Boolean)
    fun setChatAutoSplitLongMessages(on: Boolean)
    fun setLocalChatRange(range: LocalChatRange)
    fun syncChatOutboundOptionsToSession()
    fun setChatAutoReplaceEnabled(on: Boolean)
    fun setChatAutoReplaceLists(lists: List<AutoReplaceList>)
    fun addAutoReplaceList(name: String): Boolean
    fun deleteAutoReplaceList(name: String)
    fun moveAutoReplaceList(index: Int, delta: Int)
    fun upsertAutoReplaceEntry(
        listName: String,
        originalKeyword: String?,
        keyword: String,
        replacement: String,
    )
    fun deleteAutoReplaceEntry(listName: String, keyword: String)
    fun importAutoReplaceLists(imported: List<AutoReplaceList>)
    suspend fun requestPoseAnimationUploadQuote(
        name: String,
        description: String = "Created in Linkpoint Poser Studio",
    ): AssetUploadQuote
    suspend fun uploadPoseAnimationAsset(
        name: String,
        animBytes: ByteArray,
        description: String = "Created in Linkpoint Poser Studio",
        quote: AssetUploadQuote,
    ): UploadedAssetResult
    fun setMiniMapVisible(visible: Boolean)
    fun cycleMiniMapZoom()
    fun updateMiniMapPinchZoom(spanMeters: Float, panOffsetX: Float, panOffsetY: Float)
    fun commitMiniMapSpanMeters(spanMeters: Float)
    fun toggleMiniMapRotation()
    fun panMiniMap(panOffsetX: Float, panOffsetY: Float)
    fun recenterMiniMap()
    fun setMiniMapAutoCenter(enabled: Boolean)
    fun setMiniMapShowChatRings(enabled: Boolean)
    fun setMiniMapShowWhisperRing(enabled: Boolean)
    fun setMiniMapShowChatRing(enabled: Boolean)
    fun setMiniMapShowShoutRing(enabled: Boolean)
    fun setMiniMapShowObjects(enabled: Boolean)
    fun setMiniMapShowParcelsForSale(enabled: Boolean)
    fun startTrackingMiniMapAvatar(
        avatarId: UUID,
        displayLabel: String,
        position: Vec3,
    )
    fun syncTrackedMiniMapAvatarBeacon(
        avatarId: UUID,
        displayLabel: String,
        position: Vec3,
    )
    fun stopTrackingMiniMapAvatar()
    fun updateMiniMapRegionPins(pins: List<SpatialPin>)
    fun confirmSpatialPinImport(expected: PendingSpatialPinImport): Int
    fun dismissSpatialPinImport(expected: PendingSpatialPinImport)
    fun setMcpApprovalTimeoutMs(timeoutMs: Long)
    fun importSettingsBackup(
        document: SettingsBackupDocument,
        selectedCategories: Set<SettingsCategory>,
    ): SettingsImportResult
    fun trimMemory(aggressive: Boolean)
    fun trimMemory(tier: MemoryTrimTier)
    fun setHudChatBarScale(scale: Float)
    fun setHudMinimapScale(scale: Float)
    fun setHudBottomChatBarVisible(visible: Boolean)
    fun refreshOutfitLookbookState(syncAppSearch: Boolean = true)
    fun setChatLogsEnabled(enabled: Boolean)
    fun setServerDmHistorySyncEnabled(enabled: Boolean)
    fun setChatTranslationTargetLanguage(languageCode: String)
    fun setChatTranslationTargetLanguageFollowApp()
    fun setChatTranslationLocalAuto(enabled: Boolean)
    fun setChatTranslationThreadAuto(
        threadId: String,
        enabled: Boolean,
    )
    fun toggleChatTranslationThreadAuto(threadId: String)
    fun setChatAiSmartReplyEnabled(enabled: Boolean)
    fun setChatAiSmartReplyAutoSend(autoSend: Boolean)
    fun setChatAiWifiOnly(wifiOnly: Boolean)
    fun setChatAiThreadOptOut(threadKey: String, optedOut: Boolean)
    fun toggleChatAiThreadOptOut(threadKey: String)
    fun clearAllChatAiThreadOptOuts()
    fun setChatTranslationWifiOnly(wifiOnly: Boolean)
    fun defaultChatLogDisplayWindow(): Int
    fun captureChatLogAccountScope(): ChatLogAccountScope
    suspend fun exportChatLogsToStream(
        output: java.io.OutputStream,
        query: String = "",
        channelKey: String = ChatLogStore.CHANNEL_ALL,
        channelLabel: String = "All Channels",
        icOnly: Boolean = false,
        startTimestampMs: Long? = null,
        endTimestampMs: Long? = null,
    ): Int
    suspend fun exportChatLogsToStream(
        output: java.io.OutputStream,
        request: ChatLogExportRequest,
    ): Int
    suspend fun clearChatLogs(accountScope: ChatLogAccountScope = captureChatLogAccountScope())
    fun stopAvatarAnimationsForRecovery(): app.linkpoint.core.AvatarHealthActionResult
    fun stopAnimationsAndRevokeForRecovery(): app.linkpoint.core.AvatarHealthActionResult
    fun stopSingleAnimationForExplorer(animationId: UUID): app.linkpoint.core.AvatarHealthActionResult
    fun stopAndRevokeAnimationSourceForExplorer(
        animationId: UUID,
        sourceObjectId: UUID?,
    ): app.linkpoint.core.AvatarHealthActionResult
    fun toggleLocalPreviewAnimation(animationId: UUID): Boolean
    fun clearLocalPreviewAnimationForSelf()
    fun addAnimationToAo(slot: AoSlot, item: InventoryItem)
    fun removeAnimationFromAo(slot: AoSlot, assetId: UUID)
    fun moveAoAnimation(slot: AoSlot, fromIndex: Int, toIndex: Int)
    fun selectAoSlotAnimation(slot: AoSlot, assetId: UUID)
    suspend fun importZhaoAoNotecard(
        notecard: InventoryItem,
        targetSetId: String? = null,
    ): ZhaoAoImportResult
}

internal class ViewerHostChatDomainImpl(
    private val runtime: ViewerHostRuntime,
) : ViewerHostChatDomain {
    private val host: ViewerHost get() = runtime.host
    private val _cellularDataSaverActive get() = runtime._cellularDataSaverActive
    private val _deviceHardwareProfile get() = runtime._deviceHardwareProfile
    private val app get() = runtime.app
    private val assetHttp get() = runtime.assetHttp
    private val assetStreamingTier get() = runtime.assetStreamingTier
    private val bugReporter get() = runtime.bugReporter
    private val caches get() = runtime.caches
    private val cellularDataSaverMode get() = runtime.cellularDataSaverMode
    private var chatLogStoreRef get() = runtime.chatLogStoreRef
        set(value) {
            runtime.chatLogStoreRef = value
        }
    private var chatTranslationControllerRef get() = runtime.chatTranslationControllerRef
        set(value) {
            runtime.chatTranslationControllerRef = value
        }
    private val gridCacheMutex get() = runtime.gridCacheMutex
    private val isMeteredNetwork get() = runtime.isMeteredNetwork
    private val lastDisconnectNotice get() = runtime.lastDisconnectNotice
    private val lifecycleTracker get() = runtime.lifecycleTracker
    private val mcpPolicy get() = runtime.mcpPolicy
    private var memoryBudgetProfile get() = runtime.memoryBudgetProfile
        set(value) {
            runtime.memoryBudgetProfile = value
        }
    private val networkMonitor get() = runtime.networkMonitor
    private var notecardDraftStoreRef get() = runtime.notecardDraftStoreRef
        set(value) {
            runtime.notecardDraftStoreRef = value
        }
    private val prefs get() = runtime.prefs
    private val roleplayController get() = runtime.roleplayController
    private val scope get() = runtime.scope
    private val session get() = runtime.session
    private val showPropertyLines get() = runtime.showPropertyLines
    private val streamingCache get() = runtime.streamingCache

    /** Session-scoped, in-memory FIFO outbox for text chat and IMs composed while reconnecting. */
    override val outboundChatQueue = OutboundChatQueue()

    /** Localized cache-operation status message shown in cache settings. */
    override fun cacheOperationMessage(resId: Int, vararg args: Any): String = with(host) {
        LocalizedContextProvider.wrap(app).getString(resId, *args)
    }

    /** Quantity-aware variant of [cacheOperationMessage] for `<plurals>` cache messages. */
    override fun cacheOperationQuantityMessage(resId: Int, quantity: Int, vararg args: Any): String = with(host) {
        LocalizedContextProvider.wrap(app).resources.getQuantityString(resId, quantity, *args)
    }

    /** Localized login-failure message shown on the login screen. */
    internal fun loginFailureMessage(resId: Int, vararg args: Any): String = with(host) {
        LocalizedContextProvider.wrap(app).getString(resId, *args)
    }

    /** Localized local-region start failure message. */
    internal fun localRegionStartMessage(resId: Int, vararg args: Any): String = with(host) {
        LocalizedContextProvider.wrap(app).getString(resId, *args)
    }

    /** Quantity-aware variant of [localRegionStartMessage] for `<plurals>` local-region messages. */
    internal fun localRegionStartQuantityMessage(resId: Int, quantity: Int, vararg args: Any): String = with(host) {
        LocalizedContextProvider.wrap(app).resources.getQuantityString(resId, quantity, *args)
    }

    override val cacheTotalLimitMb = MutableStateFlow(prefs.cacheTotalLimitMb)

    internal val _mapTileCacheTrimSignal = MutableStateFlow(0L)

    /** Monotonic signal incremented on `trimMemory` and cache clears so active [MapScreen] instances clear their tile bitmap cache. */
    override val mapTileCacheTrimSignal: StateFlow<Long> = _mapTileCacheTrimSignal.asStateFlow()

    internal val _hudLoupeTrimSignal = MutableStateFlow(0L)

    /** Monotonic signal incremented on [trimMemory] so active HUD loupe sessions release their snapshot bitmap. */
    override val hudLoupeTrimSignal: StateFlow<Long> = _hudLoupeTrimSignal.asStateFlow()

    internal val _dressingRoomTrimEvent = MutableStateFlow(MemoryTrimEvent())

    /**
     * Monotonic memory trim signal emitted on [trimMemory] so modal [OfflineDressingRoomSheet]
     * instances can trim GPU caches or fall back to 2D without overwriting
     * [activeRenderEngineRegistry].
     */
    override val dressingRoomTrimEvent: StateFlow<MemoryTrimEvent> = _dressingRoomTrimEvent.asStateFlow()

    internal val _bulkUploadTrimEvent = MutableStateFlow(MemoryTrimEvent())

    /**
     * Monotonic memory trim signal emitted on [trimMemory] so active bulk upload queues can
     * recycle thumbnails while preserving spooled payload files on disk.
     */
    override val bulkUploadTrimEvent: StateFlow<MemoryTrimEvent> = _bulkUploadTrimEvent.asStateFlow()

    internal val _oxpBackupTrimEvent = MutableStateFlow(MemoryTrimEvent())

    /**
     * Monotonic memory trim signal emitted on [trimMemory] so idle [app.linkpoint.viewer.ui.OxpImportWizardDialog]
     * instances can evict resident `.oxp` archives from Compose state under memory pressure.
     */
    override val oxpBackupTrimEvent: StateFlow<MemoryTrimEvent> = _oxpBackupTrimEvent.asStateFlow()

    internal val _creativeToolTrimEvent = MutableStateFlow(MemoryTrimEvent())

    /**
     * Monotonic memory trim signal emitted on [trimMemory] so open creative dialogs
     * ([app.linkpoint.viewer.ui.CameraTextureCaptureDialog] and
     * [app.linkpoint.viewer.ui.LocalTextureSketchpadDialog]) release expendable preview bitmaps,
     * redo stacks, and reduce reload pressure without losing active user edits.
     */
    override val creativeToolTrimEvent: StateFlow<MemoryTrimEvent> = _creativeToolTrimEvent.asStateFlow()

    internal val _scriptEditorTrimEvent = MutableStateFlow(MemoryTrimEvent())

    /**
     * Monotonic memory trim signal emitted on [trimMemory] so open script editors can prune
     * undo/redo history snapshots and non-active draft buffers under memory pressure.
     */
    override val scriptEditorTrimEvent: StateFlow<MemoryTrimEvent> = _scriptEditorTrimEvent.asStateFlow()

    internal val _notecardEditorTrimEvent = MutableStateFlow(MemoryTrimEvent())

    /**
     * Monotonic memory trim signal emitted on [trimMemory] so open notecard editors can prune
     * non-active session cache entries while protecting the currently open editor key.
     */
    override val notecardEditorTrimEvent: StateFlow<MemoryTrimEvent> = _notecardEditorTrimEvent.asStateFlow()

    internal val _sharedMediaTrimEvent = MutableStateFlow(MemoryTrimEvent())

    /**
     * Monotonic memory trim signal emitted on [trimMemory] and `ComponentCallbacks2` trims so
     * offscreen shared media WebView producers can evict or destroy pooled surfaces under pressure.
     */
    override val sharedMediaTrimEvent: StateFlow<MemoryTrimEvent> = _sharedMediaTrimEvent.asStateFlow()

    override fun emitSharedMediaTrim(tier: MemoryTrimTier) {
        _sharedMediaTrimEvent.update { current ->
            MemoryTrimEvent(
                sequence = current.sequence + 1L,
                tier = tier,
            )
        }
    }

    /**
     * Bounded session-scoped holder for large active script drafts so configuration changes
     * preserve unsaved script text without overflowing Android's Binder saved-instance Bundle.
     */
    override val scriptEditorDrafts = ScriptEditorDraftStore()

    /**
     * Bounded account-scoped holder for active notecard edit snapshots (text and embedded items)
     * so configuration changes preserve edits without overflowing Android's Binder Bundle.
     */
    override val notecardEditorSessions = NotecardEditorSessionStore()

    /** Shared appearance draft state hoisted across AppearanceEditorTab and BodyShapeStudioSheet. */
    override val appearanceDraft = AppearanceDraftController(
        setSessionEditingDirty = session::setAppearanceEditingDirty,
        setSessionDirtyLayers = session::setDirtyAppearanceLayers,
        getSessionDirtyLayers = { with(host) { session.dirtyAppearanceLayers.value } },
        avatarAppearanceProvider = session.scene::avatarAppearance,
    )

    /** Persistent toggle controlling whether `CHAT_TYPE_DEBUG_MSG` messages also mirror into local chat. */
    override val scriptDebugMirrorToLocalChat = MutableStateFlow(prefs.scriptDebugMirrorToLocalChat)

    override fun setScriptDebugMirrorToLocalChat(enabled: Boolean) {
        with(host) {
            prefs.scriptDebugMirrorToLocalChat = enabled
            scriptDebugMirrorToLocalChat.value = enabled
        }
    }

    /** Avatar & Animesh `.anim` keyframe animations fetched via ViewerAsset. */
    override val animations = AnimFetcher.forStreamingTier(
        tier = assetStreamingTier,
        http = assetHttp,
        scope = scope,
        capability = { with(host) { session.capabilities.value["ViewerAsset"] } },
        diskCache = caches.meshesAssets,
        maxCachedBytes = memoryBudgetProfile.animCacheBytes,
    )

    /**
     * In-memory login credential draft preserved across Activity recreation (e.g. locale changes).
     * Never persisted to `savedInstanceState` bundles or `Prefs`.
     */
    @Volatile
    private var loginFormDraft: LoginFormDraft? = null

    override fun currentLoginFormDraft(accountKey: String): LoginFormDraft? = with(host) {
        loginFormDraft?.takeIf { it.matchesAccount(accountKey) }
    }

    override fun updateLoginFormDraft(
        accountKey: String,
        password: String,
        passwordVisible: Boolean,
        passwordEditedManually: Boolean,
        unlockedAccountKey: String?,
    ) {
        with(host) {
            val draft = LoginFormDraft(
                accountKey = accountKey,
                password = password,
                passwordVisible = passwordVisible,
                passwordEditedManually = passwordEditedManually,
                unlockedAccountKey = unlockedAccountKey,
            )
            loginFormDraft = draft.takeIf { it.hasRestorableState() }
        }
    }

    override fun clearLoginFormDraft() {
        with(host) {
            loginFormDraft = null
        }
    }

    /** True when an unexpected disconnect notice is active and live session chat remains in memory. */
    override val hasRetainedDisconnectChat: kotlinx.coroutines.flow.StateFlow<Boolean> =
        kotlinx.coroutines.flow.combine(
            lastDisconnectNotice,
            session.chat,
            session.groupChat,
            session.conferenceChat,
        ) { notice, chat, groupChat, conferenceChat ->
            notice != null && hasRetainedLiveChat(chat, groupChat, conferenceChat)
        }.stateIn(scope, SharingStarted.Eagerly, false)

    /** Grid key whose critical login message has actually been shown to the user this session. */
    @Volatile internal var criticalMessageSeenGridKey: String? = null

    override val chatLogsEnabled = MutableStateFlow(prefs.chatLogsEnabled)

    override val serverDmHistorySyncEnabled = MutableStateFlow(prefs.serverDmHistorySyncEnabled).also {
        session.setServerDmSyncEnabled(it.value)
    }

    override val chatTranslationFollowsAppLanguage = MutableStateFlow(prefs.isChatTranslationFollowingAppLanguage)

    override val chatTranslationTargetLanguage = MutableStateFlow(prefs.chatTranslationTargetLanguage)

    override val chatTranslationLocalAuto = MutableStateFlow(prefs.chatTranslationLocalAuto)

    override val chatTranslationAutoThreadIds = MutableStateFlow(prefs.chatTranslationAutoThreadIds)

    override val chatTranslationWifiOnly = MutableStateFlow(prefs.chatTranslationWifiOnly)

    private val chatTranslationErrorMessage: (ChatTranslationError) -> String = { error ->
        LocalizedContextProvider.wrap(app).getString(
            when (error) {
                ChatTranslationError.TRANSLATION_FAILED ->
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_CHAT_TRANSLATION_ERROR_TRANSLATION_FAILED)

                ChatTranslationError.LANGUAGE_DETECTION_UNAVAILABLE ->
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_CHAT_TRANSLATION_ERROR_LANGUAGE_DETECTION_UNAVAILABLE)

                ChatTranslationError.DOWNLOAD_FAILED ->
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_CHAT_TRANSLATION_ERROR_DOWNLOAD_FAILED)

                ChatTranslationError.DELETE_FAILED ->
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_CHAT_TRANSLATION_ERROR_DELETE_FAILED)

                ChatTranslationError.INSUFFICIENT_STORAGE ->
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_CHAT_TRANSLATION_ERROR_INSUFFICIENT_STORAGE)

                ChatTranslationError.INSUFFICIENT_STORAGE_DOWNLOAD ->
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_CHAT_TRANSLATION_ERROR_INSUFFICIENT_STORAGE_DOWNLOAD)

                ChatTranslationError.OFFLINE_PACK_REQUIRED ->
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_CHAT_TRANSLATION_ERROR_OFFLINE_PACK_REQUIRED)
            },
        )
    }

    private val translationModelGovernance = TranslationModelGovernance(
        targetLanguageProvider = { with(host) { chatTranslationTargetLanguage.value } },
        maxModelsProvider = { with(host) { prefs.deviceTierDefaults.maxTranslationModels } },
        freeDiskBytesProvider = { with(host) { queryFreeDiskBytesFor(app.filesDir) } },
        minFreeDiskBytesProvider = {
            with(host) {
                maxOf(
                    caches.diskSpacePolicy().minFreeDiskBytes,
                    prefs.deviceTierDefaults.minFreeDiskForModelDownloadMb.toLong() * AssetCacheManager.BYTES_PER_MIB,
                )
            }
        },
        lruStore = SharedPreferencesTranslationModelLruStore.fromContext(app),
        modelDirectoriesProvider = { with(host) { TranslationModelGovernance.defaultModelDirectories(app) } },
    )

    override val chatTranslationController = ChatTranslationController(
        engine = MlKitChatTranslationEngine(
            context = app,
            cache = BoundedTranslationCache(maxEntries = prefs.deviceTierDefaults.translationCacheMaxEntries),
            governance = translationModelGovernance,
            maxCachedTranslators = prefs.deviceTierDefaults.maxLiveTranslators,
            errorMessageProvider = chatTranslationErrorMessage,
        ),
        scope = scope,
        targetLanguageProvider = { with(host) { chatTranslationTargetLanguage.value } },
        wifiOnlyProvider = { with(host) { chatTranslationWifiOnly.value } },
        isMeteredNetworkProvider = { with(host) { networkMonitor.isMetered.value } },
        governance = translationModelGovernance,
        errorMessageProvider = chatTranslationErrorMessage,
        maxMessageStates = prefs.deviceTierDefaults.maxTranslationMessageStates,
    ).also { chatTranslationControllerRef = it }

    override val chatAiSmartReplyEnabled = MutableStateFlow(prefs.chatAiSmartReplyEnabled)

    override val chatAiSmartReplyAutoSend = MutableStateFlow(prefs.chatAiSmartReplyAutoSend)

    override val chatAiWifiOnly = MutableStateFlow(prefs.chatAiWifiOnly)

    override val chatAiOptOutThreadIds = MutableStateFlow(prefs.chatAiOptOutThreadIds)

    override val chatAiModelGovernance = ChatAiModelGovernance(
        wifiOnlyProvider = { with(host) { chatAiWifiOnly.value } },
        isMeteredNetworkProvider = { with(host) { networkMonitor.isMetered.value } },
        freeDiskBytesProvider = { with(host) { queryFreeDiskBytesFor(app.filesDir) } },
        minFreeDiskBytesProvider = {
            with(host) {
                maxOf(
                    caches.diskSpacePolicy().minFreeDiskBytes,
                    prefs.deviceTierDefaults.minFreeDiskForModelDownloadMb.toLong() * AssetCacheManager.BYTES_PER_MIB,
                )
            }
        },
        nativeMlKitAllowedProvider = { with(host) { prefs.deviceTierDefaults.chatAiNativeMlKitEnabled } },
    )

    override val chatIntelligenceController: ChatIntelligenceController by lazy {
        ChatIntelligenceController(
            engine = MlKitChatIntelligenceEngine(
                context = app,
                governance = chatAiModelGovernance,
                nativeMlKitAllowedProvider = { with(host) { prefs.deviceTierDefaults.chatAiNativeMlKitEnabled } },
                displayPrivacyPolicyProvider = { with(host) { displayPrivacyPolicy.value } },
            ),
            scope = scope,
            digestEnabledProvider = { with(host) { chatAiDigestEnabled.value } },
            smartReplyEnabledProvider = { with(host) { chatAiSmartReplyEnabled.value } },
            unreadThresholdProvider = { with(host) { chatAiDigestUnreadThreshold.value } },
            optedOutThreadsProvider = { with(host) { chatAiOptOutThreadIds.value } },
            selfDisplayNameProvider = { with(host) { session.selfName } },
            governance = chatAiModelGovernance,
            maxTrackedThreads = prefs.deviceTierDefaults.chatAiMaxTrackedThreads,
            displayPrivacyPolicy = host.displayPrivacyPolicy,
            canShowNameFor = { avatarId ->
                with(host) {
                    !privacyShieldState.value.isActive &&
                        RlvaPrivacyRedactor.resolve(rlvaEnabled.value, session.rlva).canShowNameFor(avatarId)
                }
            },
        )
    }

    override val chatLogStore = ChatLogStore(
        rootDir = File(app.filesDir, "chat_logs"),
        maxLogBytes = prefs.deviceTierDefaults.chatLogMaxBytes,
        maxGlobalLogBytes = prefs.deviceTierDefaults.chatLogGlobalMaxBytes,
    ).also {
        chatLogStoreRef = it
        MobileMaterialCompiler.updateMaxCacheBytes(prefs.deviceTierDefaults.filamatCacheMaxBytes)
        SafPendingActionStore.updateMaxTotalBytes(prefs.deviceTierDefaults.safPendingActionMaxBytes)
    }

    /** Account-scoped persistent drafts for unsaved notecard edits (title/body only). */
    override val notecardDraftStore = NotecardDraftStore(
        rootDir = File(app.filesDir, "notecard_drafts"),
        maxDraftsPerAccount = prefs.deviceTierDefaults.notecardDraftMaxDraftsPerAccount,
        maxTotalBytes = prefs.deviceTierDefaults.notecardDraftMaxBytes,
    ).also { notecardDraftStoreRef = it }

    /** Grid- and hashed-account-scoped persistent revision store for LSL/SLua scripts. */
    override val scriptRevisionStore = ScriptRevisionStore(
        rootDir = File(app.filesDir, ScriptRevisionStore.DIRECTORY_NAME),
        maxRevisionsPerScript = prefs.deviceTierDefaults.scriptRevisionMaxRevisionsPerScript,
        maxTotalBytes = prefs.deviceTierDefaults.scriptRevisionMaxBytes,
    ).also { runtime.scriptRevisionStoreRef = it }

    /** Grid- and account-scoped persistent store for group notice drafts, templates, and scheduled notices. */
    override val groupNoticeComposerStore = GroupNoticeComposerStore(
        rootDir = File(app.filesDir, GroupNoticeComposerStore.DIRECTORY_NAME),
    ).also { runtime.groupNoticeComposerStoreRef = it }

    /** Grid- and account-scoped persistent store for reusable merchant IM support reply templates. */
    override val merchantReplyTemplateStore = MerchantReplyTemplateStore(
        rootDir = MerchantReplyTemplateStore.defaultRootDir(app),
        maxTotalBytes = prefs.deviceTierDefaults.merchantReplyTemplateMaxBytes,
    ).also { runtime.merchantReplyTemplateStoreRef = it }

    override val merchantReplyTemplates = MerchantReplyTemplateController(
        store = merchantReplyTemplateStore,
        scope = scope,
        ioDispatcher = runtime.persistenceIoDispatcher,
    )

    override val pendingSpatialPinImport = MutableStateFlow<PendingSpatialPinImport?>(null)

    internal var chatHydrationJob: kotlinx.coroutines.Job? = null

    override val localChatRange: StateFlow<LocalChatRange> = roleplayController.localChatRange

    internal val pendingExternalAoAnimDecodes: MutableSet<UUID> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    override val aoRuntime = MutableStateFlow(AoRuntimeState())

    /** Projected in-world overhead chat bubbles toggle (default on, gated by RLVa and Privacy Shield). */
    override val showChatBubbles = MutableStateFlow(prefs.showChatBubbles)

    /** Opacity (`0.40f..1.00f`) of translucent in-world overhead chat bubbles. */
    override val chatBubbleOpacity = MutableStateFlow(prefs.chatBubbleOpacity)

    /** Fade duration in seconds (`5`, `12`, or `20`) for in-world overhead chat bubbles. */
    override val chatBubbleFadeSeconds = MutableStateFlow(prefs.chatBubbleFadeSeconds)

    /** Whether speaking scripted in-world objects also display overhead chat bubbles. */
    override val showObjectChatBubbles = MutableStateFlow(prefs.showObjectChatBubbles)

    @Volatile
    private var cachedKeywordMatcherKey: Pair<KeywordAlertConfig, String?>? = null

    @Volatile
    private var cachedKeywordMatcher: KeywordAlertMatcher? = null

    /** Returns a cached, precompiled [KeywordAlertMatcher] for the active config and avatar name. */
    override fun currentKeywordMatcher(): KeywordAlertMatcher {
        with(host) {
            val cfg = keywordAlertConfig.value
            val avatarName = session.selfName
            val key = cfg to avatarName
            val existing = cachedKeywordMatcher
            if (existing != null && cachedKeywordMatcherKey == key) {
                return existing
            }
            val compiled = KeywordAlertMatcher.compile(cfg, avatarName)
            cachedKeywordMatcherKey = key
            cachedKeywordMatcher = compiled
            return compiled
        }
    }

    /** Optional auto-send after voice dictation completes in WorldChatBar (default off). */
    override val autoSendDictatedChat = MutableStateFlow(prefs.autoSendDictatedChat)

    /** Firestorm-compatible bare chat bar command line toggle (default on). */
    override val chatBarCommandLineEnabled = MutableStateFlow(prefs.chatBarCommandLineEnabled)

    /** Default platform width in meters for `/rezplat` and Build Studio Rez Platform (5..64m, default 5m). */
    override val rezPlatformSizeMeters = MutableStateFlow(prefs.rezPlatformSizeMeters)

    /** Firestorm-compatible MU* pose expansion (`:` / `:'` -> `/me `) toggle (default on). */
    override val chatAllowMuPose = MutableStateFlow(prefs.chatAllowMuPose)

    /** Firestorm-compatible 1,023-byte UTF-8 outbound message splitting toggle (default on). */
    override val chatAutoSplitLongMessages = MutableStateFlow(prefs.chatAutoSplitLongMessages)

    /** Firestorm-compatible live chat auto-replace toggle (default off). */
    override val chatAutoReplaceEnabled = MutableStateFlow(prefs.chatAutoReplaceEnabled)

    /** Priority-ordered chat auto-replace lists (index 0 has highest priority). */
    override val chatAutoReplaceLists = MutableStateFlow(prefs.loadChatAutoReplaceLists())

    /** Called from BubbleChatActivity.onStart() to enable UI audio without waking 3D foreground state. */
    override fun onBubbleWindowStarted(token: Any) = with(host) {
        lifecycleTracker.onBubbleWindowStarted(token)
    }

    /** Called from BubbleChatActivity.onStop() to release UI audio once no bubble or full viewer is active. */
    override fun onBubbleWindowStopped(token: Any) = with(host) {
        lifecycleTracker.onBubbleWindowStopped(token)
    }

    override fun isPrimarySessionActiveOrReconnecting(): Boolean = with(host) {
        isLindenSessionActiveOrReconnecting() ||
            worldSession.value != null
    }

    /** Set when the resident picks someone to message; the chat screen opens that conversation. */
    override val imTarget = MutableStateFlow<Pair<UUID, String>?>(null)

    /** Pending inventory drag payload dropped onto the Chat tab selector to be handled by ChatScreen. */
    override val pendingChatDropPayload = MutableStateFlow<app.linkpoint.viewer.ui.InventoryDragPayload?>(null)

    /** In-memory per-thread sent-message history buffers cleared on account switch or logout. */
    override val chatSentHistory = ChatSentHistoryStore()

    /** In-memory session-scoped map of dismissed 1-to-1 IM peers to dismissal timestamps. */
    override val dismissedImThreads = ImDismissedThreadStore()

    /** Account-scoped persistent store for IM thread pins, snoozed threads, and message bookmarks. */
    override val imInboxTriageStore = ImSnoozeReminderScheduler.defaultStore(
        context = runtime.app,
        maxBookmarksPerAccount = prefs.deviceTierDefaults.imInboxTriageMaxBookmarksPerAccount,
        maxTotalBytes = prefs.deviceTierDefaults.imInboxTriageMaxBytes,
    ).also { runtime.imInboxTriageStoreRef = it }

    /** Account-scoped persisted store and alarm coordinator for IM pins, snoozes, and bookmarks. */
    override val imInboxTriage = ImInboxTriageController(
        appContext = runtime.app,
        store = imInboxTriageStore,
    )

    /** In-memory session-scoped chat thread selection, filters, transcript search, and scroll anchors. */
    override val chatNavigationState = ChatNavigationStateStore()

    /** One-shot request to open ChatScreen on a specific sub-tab (`0` = Local, `1` = Messages, `2` = Groups). */
    override val chatTabTarget = MutableStateFlow<Pair<Long, Int>?>(null)

    internal var chatNavSeq = 0L

    /** Pending `secondlife:///app/chat/<channel>/<text>` command awaiting explicit user confirmation. */
    override val pendingChatCommandPrompt = MutableStateFlow<PendingChatCommand?>(null)

    /** Object info bottom sheet opened via a `secondlife:///app/objectim/<uuid>?...` URI. */
    override val pendingObjectImInfo = MutableStateFlow<PendingObjectImInfo?>(null)

    override val avatarPoseTimelineState = MutableStateFlow(AvatarPoseTimelineState.EMPTY)

    /** Floating 3D Mini-Map HUD & active waypoint state. */
    override val miniMapState = MutableStateFlow(
        MiniMapState(
            visible = prefs.miniMapVisible,
            zoom = MiniMapZoom.nearestForSpan(prefs.miniMapSpanMeters),
            spanMeters = prefs.miniMapSpanMeters,
            rotateWithCamera = prefs.miniMapRotateWithCamera,
            autoCenter = prefs.miniMapAutoCenter,
            showChatRings = prefs.miniMapShowChatRings,
            showWhisperRing = prefs.miniMapShowWhisperRing,
            showChatRing = prefs.miniMapShowChatRing,
            showShoutRing = prefs.miniMapShowShoutRing,
            showObjects = prefs.miniMapShowObjects,
            showPropertyLines = prefs.miniMapShowPropertyLines,
            showParcelsForSale = prefs.miniMapShowParcelsForSale,
        ),
    )

    internal var miniMapTrackingBeaconOwned: Boolean = false

    override val mcpApprovalTimeoutMs: StateFlow<Long> = mcpPolicy.approvalTimeoutMs

    private val chatScreenVisibleCount = java.util.concurrent.atomic.AtomicInteger(0)

    override val chatScreenVisible = MutableStateFlow(false)

    override fun setChatScreenVisible(visible: Boolean) {
        with(host) {
            val next = if (visible) {
                chatScreenVisibleCount.incrementAndGet()
            } else {
                chatScreenVisibleCount.updateAndGet { current -> (current - 1).coerceAtLeast(0) }
            }
            chatScreenVisible.value = next > 0
        }
    }

    override fun clearRetainedChat() = with(host) {
        clearRetainedChatImpl()
    }

    @Volatile
    override var lastCacheLimitReconfigureJob: kotlinx.coroutines.Job? = null

    override fun applyCacheTotalLimitMbAsync(limitMb: Int): kotlinx.coroutines.Job = with(host) {
        scope.launch(Dispatchers.IO) {
            gridCacheMutex.withLock {
                caches.setTotalLimitMb(limitMb)
                val newRoot = caches.rootDirectory()
                val newStreamingLimit = caches.bucketLimitBytes(CacheBucket.STREAMING)
                val newStreamingEnabled = caches.isBucketEnabled(CacheBucket.STREAMING)
                val needsStreamReset = streamingCache.willResetStreamingCache(
                    newRootDir = newRoot,
                    newStreamingLimitBytes = newStreamingLimit,
                    newStreamingEnabled = newStreamingEnabled,
                )
                withStreamingCacheResetLocked(resetStreamingCache = needsStreamReset) {
                    streamingCache.reconfigure(
                        newRootDir = newRoot,
                        newStreamingLimitBytes = newStreamingLimit,
                        newDownloadsLimitBytes = caches.bucketLimitBytes(CacheBucket.DOWNLOADS),
                        newStreamingEnabled = newStreamingEnabled,
                        newDownloadsEnabled = caches.isBucketEnabled(CacheBucket.DOWNLOADS),
                    )
                    caches.enforceGlobalBudget()
                    publishCacheOverview(caches.overview())
                }
            }
        }.also {
            lastCacheLimitReconfigureJob = it
            trackGridCacheJob(it)
        }
    }

    override fun setCacheTotalLimitMb(limitMb: Int) {
        with(host) {
            prefs.cacheTotalLimitMb = limitMb
            val applied = prefs.cacheTotalLimitMb
            cacheTotalLimitMb.value = applied
            val _ = applyCacheTotalLimitMbAsync(applied)
        }
    }

    /** Routes a staged inbound `ACTION_SEND` image to `AssetUploadScreen` (or queues until login). */
    override fun handleInboundSharedImage(
        filePath: String,
        displayName: String,
        sourceAppLabel: String?,
    ) = with(host) {
        handleInboundSharedImageImpl(
            filePath = filePath,
            displayName = displayName,
            sourceAppLabel = sourceAppLabel,
        )
    }

    /** Routes a staged inbound `ACTION_SEND_MULTIPLE` image batch to `AssetUploadScreen` (or queues until login). */
    override fun handleInboundSharedImageBatch(
        batchDirPath: String,
        items: List<PendingInboundUpload.StagedImageItem>,
        sourceAppLabel: String?,
    ) = with(host) {
        handleInboundSharedImageBatchImpl(
            batchDirPath = batchDirPath,
            items = items,
            sourceAppLabel = sourceAppLabel,
        )
    }

    override fun routePendingShareToLocalChat() = with(host) {
        routePendingShareToLocalChatImpl()
    }

    override fun routePendingShareToIm(
        peerId: UUID,
        displayName: String,
    ) = with(host) {
        routePendingShareToImImpl(peerId = peerId, displayName = displayName)
    }

    /**
     * Returns `true` when the session is actively reconnecting (transient UDP circuit recovery or
     * auto-reconnect handover) so outbound text chat and IMs should be queued instead of rejected.
     */
    override fun canQueueOutboundChat(): Boolean = with(host) {
        canQueueOutboundChatImpl()
    }

    override fun activeChatSessionGridKey(): String? = with(host) {
        activeChatSessionGridKeyImpl()
    }

    override fun activeChatSessionAccountId(): UUID? = with(host) {
        activeChatSessionAccountIdImpl()
    }

    /**
     * Returns `true` if sending an IM to [targetId] / [targetName] is permitted under the active
     * RLVa `@sendim` rules (respecting `rlvaEnabled` and Linden Lab staff exemptions).
     */
    override fun canSendImTo(
        targetId: UUID?,
        targetName: String?,
        isGroup: Boolean,
        groupName: String?,
    ): Boolean = with(host) {
        canSendImToImpl(
            targetId = targetId,
            targetName = targetName,
            isGroup = isGroup,
            groupName = groupName,
        )
    }

    /**
     * Returns `true` if starting an IM thread with [targetId] / [targetName] is permitted under
     * the active RLVa `@startim` rules (respecting `rlvaEnabled` and Linden Lab staff exemptions).
     */
    override fun canStartImTo(
        targetId: UUID?,
        targetName: String?,
        isGroup: Boolean,
        groupName: String?,
    ): Boolean = with(host) {
        canStartImToImpl(
            targetId = targetId,
            targetName = targetName,
            isGroup = isGroup,
            groupName = groupName,
        )
    }

    /** Enqueues a 1:1 IM into [outboundChatQueue] while reconnecting. */
    override fun enqueuePrivateIm(
        peerId: UUID,
        text: String,
        peerName: String?,
        sessionId: UUID?,
    ): QueuedChatMessage? = with(host) {
        enqueuePrivateImImpl(
            peerId = peerId,
            text = text,
            peerName = peerName,
            sessionId = sessionId,
        )
    }

    /** Enqueues a local chat message tagged with the current/last-known region name. */
    override fun enqueueLocalChat(
        text: String,
        chatType: Int,
        channel: Int,
    ): QueuedChatMessage? = with(host) {
        enqueueLocalChatImpl(
            text = text,
            chatType = chatType,
            channel = channel,
        )
    }

    /** Cancels a pending or failed queued chat message by [clientId] before delivery. */
    override fun cancelQueuedChatMessage(clientId: String): Boolean = with(host) {
        cancelQueuedChatMessageImpl(clientId)
    }

    /** Prunes expired queued messages and alerts the user for any expired inline direct replies. */
    override fun pruneExpiredOutboundChat(): List<QueuedChatMessage> = with(host) {
        pruneExpiredOutboundChatImpl()
    }

    /** Flushes queued outbound chat and IM messages once in strict FIFO order on reconnect. */
    override fun flushOutboundChatQueueOnConnect(): OutboundChatFlushReport = with(host) {
        flushOutboundChatQueueOnConnectImpl()
    }

    override fun dismissPendingChatCommand() {
        with(host) {
            pendingChatCommandPrompt.value = null
        }
    }

    override fun confirmPendingChatCommand() {
        with(host) {
            val pending = pendingChatCommandPrompt.value ?: return
            pendingChatCommandPrompt.value = null
            session.sendChat(pending.message, chatType = 1, channel = pending.channel)
        }
    }

    override fun dismissPendingObjectImInfo() {
        with(host) {
            pendingObjectImInfo.value = null
        }
    }

    /**
     * Validates and imports a version 1 custom theme JSON string.
     * Fails closed on invalid/oversized/unsupported payloads, leaving the active theme intact.
     */
    override fun importCustomThemeJson(json: String): ThemeValidationResult {
        with(host) {
            val validation = CustomThemeJsonCodec.validateThemeJson(json, localizedDefaultName = localizedHostString(ViewerHostBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_NAME_PLACEHOLDER)))
            val validTheme = validation.theme
            if (validation.valid && validTheme != null) {
                saveCustomTheme(validTheme)
            }
            return validation
        }
    }

    override fun minimiseLayoutPanel(panelId: String) {
        with(host) {
            layoutPackController.minimisePanel(panelId)
        }
    }

    override fun unminimiseLayoutPanel(panelId: String) {
        with(host) {
            layoutPackController.unminimisePanel(panelId)
        }
    }

    internal fun refreshChatTranslationTargetLocale(refreshContext: Context) {
        with(host) {
            val following = prefs.isChatTranslationFollowingAppLanguage
            chatTranslationFollowsAppLanguage.value = following
            if (following) {
                chatTranslationTargetLanguage.value = prefs.resolveChatTranslationTargetLanguage(refreshContext)
            }
        }
    }

    override fun setShowChatBubbles(enabled: Boolean) {
        with(host) {
            prefs.showChatBubbles = enabled
            showChatBubbles.value = enabled
        }
    }

    override fun setChatBubbleOpacity(opacity: Float) {
        with(host) {
            prefs.chatBubbleOpacity = opacity
            chatBubbleOpacity.value = prefs.chatBubbleOpacity
        }
    }

    override fun setChatBubbleFadeSeconds(seconds: Int) {
        with(host) {
            prefs.chatBubbleFadeSeconds = seconds
            chatBubbleFadeSeconds.value = prefs.chatBubbleFadeSeconds
        }
    }

    override fun setShowObjectChatBubbles(enabled: Boolean) {
        with(host) {
            prefs.showObjectChatBubbles = enabled
            showObjectChatBubbles.value = enabled
        }
    }

    /**
     * Re-evaluates runtime texture resolution caps, predictive preloader state, mesh streaming
     * concurrency, parcel audio gating, and optional voice bitrate limits from the active
     * [cellularDataSaverMode], [cellularDataSaverPreset], [isMeteredNetwork], and opt-in
     * thermal-linked step-down without ever mutating saved user Wi-Fi preferences.
     */
    override fun syncCellularDataSaverRuntime() {
        with(host) {
            val userSaverActive = CellularDataSaverPolicy.isActive(
                mode = cellularDataSaverMode.value,
                isMeteredNetwork = networkMonitor.isMetered.value,
            )
            val thermalState = runtime.thermalPresetCoordinator.evaluate(
                telemetry = latestWorldStats.value.thermalGovernor,
                nowMs = android.os.SystemClock.elapsedRealtime(),
                thermalCoordinationEnabled = cellularThermalCoordinationEnabled.value,
                userSaverActive = userSaverActive,
                userPreset = cellularDataSaverPreset.value,
            )
            runtime._thermalPresetState.value = thermalState
            _cellularDataSaverActive.value = thermalState.effectiveSaverActive
            runtime._effectiveCellularDataSaverPreset.value = thermalState.effectivePreset

            val baseStreamingTier = AssetStreamingTier.fromDeviceTier(deviceTierState.value)
            val baseTextureTier = TextureMemoryTier.fromDeviceTier(deviceTierState.value)
            val resolved = CellularDataSaverPolicy.resolveRuntime(
                savedMaxTextureDimension = prefs.maxTextureDimension,
                savedPredictivePreloading = prefs.predictiveTexturePreloading,
                baseMeshMaxConcurrent = baseStreamingTier.meshMaxConcurrent,
                baseMeshMaxDecodeConcurrent = baseStreamingTier.meshMaxDecodeConcurrent,
                saverActive = thermalState.effectiveSaverActive,
                preset = thermalState.effectivePreset,
                baseTextureMaxConcurrent = baseTextureTier.maxConcurrent,
                baseTextureMaxAvatarConcurrent = baseTextureTier.maxAvatarConcurrent,
                baseTextureMaxPreloadConcurrent = baseTextureTier.maxPreloadConcurrent,
                baseTextureMaxHttpConcurrent = baseTextureTier.maxHttpConcurrent,
            )
            applyRuntimeMaxTextureDimension(resolved.maxTextureDimension)
            textures.updateDataSaverConcurrencyCeiling(
                if (resolved.saverActive) {
                    resolved.effectivePreset.toTextureConcurrencyLimits()
                } else {
                    null
                },
            )
            meshes.updateRuntimeConcurrencyLimits(
                maxConcurrent = resolved.meshMaxConcurrent,
                maxDecodeConcurrent = resolved.meshMaxDecodeConcurrent,
            )
            voiceEngine.setMaxAudioBitrateBps(resolved.maxVoiceBitrateBps)
        }
    }

    override fun setAutoSendDictatedChat(on: Boolean) {
        with(host) {
            prefs.autoSendDictatedChat = on
            autoSendDictatedChat.value = on
        }
    }

    override fun setChatBarCommandLineEnabled(on: Boolean) {
        with(host) {
            prefs.chatBarCommandLineEnabled = on
            chatBarCommandLineEnabled.value = on
        }
    }

    override fun setRezPlatformSizeMeters(meters: Float) {
        with(host) {
            val clamped = Prefs.clampRezPlatformSizeMeters(meters)
            prefs.rezPlatformSizeMeters = clamped
            rezPlatformSizeMeters.value = clamped
        }
    }

    override fun setChatAllowMuPose(on: Boolean) {
        with(host) {
            prefs.chatAllowMuPose = on
            chatAllowMuPose.value = on
            syncChatOutboundOptionsToSession()
        }
    }

    override fun setChatAutoSplitLongMessages(on: Boolean) {
        with(host) {
            prefs.chatAutoSplitLongMessages = on
            chatAutoSplitLongMessages.value = on
            syncChatOutboundOptionsToSession()
        }
    }

    override fun setLocalChatRange(range: LocalChatRange) {
        with(host) {
            roleplayController.setLocalChatRange(range)
        }
    }

    override fun syncChatOutboundOptionsToSession() {
        with(host) {
            session.updateChatOutboundOptions(
                ChatOutboundOptions(
                    allowMuPose = chatAllowMuPose.value,
                    autoCloseOoc = chatAutoCloseOoc.value,
                    autoSplitLongMessages = chatAutoSplitLongMessages.value,
                    wrapOutgoingOoc = roleplayOocMode.value,
                    oocBracketStyle = roleplayOocStyle.value,
                ),
            )
        }
    }

    override fun setChatAutoReplaceEnabled(on: Boolean) {
        with(host) {
            prefs.setChatAutoReplaceEnabledForAccount(activeAccountKey(), on)
            chatAutoReplaceEnabled.value = on
        }
    }

    override fun setChatAutoReplaceLists(lists: List<AutoReplaceList>) {
        with(host) {
            prefs.saveChatAutoReplaceLists(lists, activeAccountKey())
            chatAutoReplaceLists.value = lists
        }
    }

    override fun addAutoReplaceList(name: String): Boolean {
        with(host) {
            val trimmed = name.trim()
            if (trimmed.isEmpty()) return false
            val current = chatAutoReplaceLists.value
            if (current.any { it.name.equals(trimmed, ignoreCase = true) }) return false
            setChatAutoReplaceLists(current + AutoReplaceList(name = trimmed, entries = emptyMap()))
            return true
        }
    }

    override fun deleteAutoReplaceList(name: String) {
        with(host) {
            val updated = chatAutoReplaceLists.value.filterNot { it.name == name }
            setChatAutoReplaceLists(updated)
        }
    }

    override fun moveAutoReplaceList(index: Int, delta: Int) {
        with(host) {
            val current = chatAutoReplaceLists.value
            val target = index + delta
            if (index !in current.indices || target !in current.indices || index == target) return
            val mutable = current.toMutableList()
            val item = mutable.removeAt(index)
            mutable.add(target, item)
            setChatAutoReplaceLists(mutable)
        }
    }

    override fun upsertAutoReplaceEntry(
        listName: String,
        originalKeyword: String?,
        keyword: String,
        replacement: String,
    ) {
        with(host) {
            val cleanKeyword = keyword.trim()
            if (cleanKeyword.isEmpty()) return
            val updated = chatAutoReplaceLists.value.map { list ->
                if (list.name != listName) {
                    list
                } else {
                    val mutable = LinkedHashMap<String, String>(list.entries.size + 1)
                    var replacedInPlace = false
                    for ((k, v) in list.entries) {
                        if (originalKeyword != null && k == originalKeyword) {
                            mutable[cleanKeyword] = replacement
                            replacedInPlace = true
                        } else if (k != cleanKeyword) {
                            mutable[k] = v
                        }
                    }
                    if (!replacedInPlace) {
                        mutable[cleanKeyword] = replacement
                    }
                    list.copy(entries = mutable)
                }
            }
            setChatAutoReplaceLists(updated)
        }
    }

    override fun deleteAutoReplaceEntry(listName: String, keyword: String) {
        with(host) {
            val updated = chatAutoReplaceLists.value.map { list ->
                if (list.name != listName) {
                    list
                } else {
                    val mutable = LinkedHashMap(list.entries)
                    val _ = mutable.remove(keyword)
                    list.copy(entries = mutable)
                }
            }
            setChatAutoReplaceLists(updated)
        }
    }

    override fun importAutoReplaceLists(imported: List<AutoReplaceList>) {
        with(host) {
            if (imported.isEmpty()) return
            val merged = chatAutoReplaceLists.value.toMutableList()
            for (incoming in imported) {
                val existingIdx = merged.indexOfFirst { it.name.equals(incoming.name, ignoreCase = true) }
                if (existingIdx >= 0) {
                    val existing = merged[existingIdx]
                    val combinedEntries = LinkedHashMap(existing.entries)
                    combinedEntries.putAll(incoming.entries)
                    merged[existingIdx] = existing.copy(entries = combinedEntries)
                } else {
                    merged.add(incoming)
                }
            }
            setChatAutoReplaceLists(merged)
        }
    }

    override suspend fun requestPoseAnimationUploadQuote(
        name: String,
        description: String,
    ): AssetUploadQuote = with(host) {
        session.requestAnimationUploadQuote(
            name = name,
            description = description,
        )
    }

    override suspend fun uploadPoseAnimationAsset(
        name: String,
        animBytes: ByteArray,
        description: String,
        quote: AssetUploadQuote,
    ): UploadedAssetResult = with(host) {
        session.uploadAnimationAsset(
            name = name,
            animBytes = animBytes,
            description = description,
            quote = quote,
        )
    }

    // ---- Floating 3D Mini-Map & Compass Waypoint Autopilot ----
    override fun setMiniMapVisible(visible: Boolean) {
        with(host) {
            prefs.miniMapVisible = visible
            miniMapState.update { it.copy(visible = visible) }
            _hudClusterVisibility.update { it.copy(showMiniMap = visible) }
            layoutPackController.setPanelVisible("map", visible)
        }
    }

    override fun cycleMiniMapZoom() {
        with(host) {
            var nextSpan = MiniMapNavigation.DEFAULT_SPAN_METERS
            miniMapState.update { current ->
                val nextPreset = MiniMapZoom.nextPresetForSpan(current.spanMeters)
                nextSpan = nextPreset.spanMeters
                current.copy(zoom = nextPreset, spanMeters = nextSpan)
            }
            prefs.miniMapSpanMeters = nextSpan
        }
    }

    override fun updateMiniMapPinchZoom(spanMeters: Float, panOffsetX: Float, panOffsetY: Float) {
        with(host) {
            if (!spanMeters.isFinite() || !panOffsetX.isFinite() || !panOffsetY.isFinite()) return
            val clampedSpan = MiniMapNavigation.clampSpanMeters(spanMeters)
            miniMapState.update {
                it.copy(
                    zoom = MiniMapZoom.nearestForSpan(clampedSpan),
                    spanMeters = clampedSpan,
                    panOffsetX = panOffsetX,
                    panOffsetY = panOffsetY,
                )
            }
        }
    }

    override fun commitMiniMapSpanMeters(spanMeters: Float) {
        with(host) {
            if (!spanMeters.isFinite()) return
            val clampedSpan = MiniMapNavigation.clampSpanMeters(spanMeters)
            prefs.miniMapSpanMeters = clampedSpan
            miniMapState.update {
                it.copy(
                    zoom = MiniMapZoom.nearestForSpan(clampedSpan),
                    spanMeters = clampedSpan,
                )
            }
        }
    }

    override fun toggleMiniMapRotation() {
        with(host) {
            var nextRotate = true
            miniMapState.update {
                nextRotate = !it.rotateWithCamera
                it.copy(rotateWithCamera = nextRotate)
            }
            prefs.miniMapRotateWithCamera = nextRotate
        }
    }

    override fun panMiniMap(panOffsetX: Float, panOffsetY: Float) {
        with(host) {
            if (!panOffsetX.isFinite() || !panOffsetY.isFinite()) return
            miniMapState.update { it.copy(panOffsetX = panOffsetX, panOffsetY = panOffsetY) }
        }
    }

    override fun recenterMiniMap() {
        with(host) {
            miniMapState.update { it.copy(panOffsetX = 0f, panOffsetY = 0f) }
        }
    }

    override fun setMiniMapAutoCenter(enabled: Boolean) {
        with(host) {
            prefs.miniMapAutoCenter = enabled
            miniMapState.update {
                if (enabled) {
                    it.copy(autoCenter = true, panOffsetX = 0f, panOffsetY = 0f)
                } else {
                    it.copy(autoCenter = false)
                }
            }
        }
    }

    override fun setMiniMapShowChatRings(enabled: Boolean) {
        with(host) {
            prefs.miniMapShowChatRings = enabled
            miniMapState.update { it.copy(showChatRings = enabled) }
        }
    }

    override fun setMiniMapShowWhisperRing(enabled: Boolean) {
        with(host) {
            prefs.miniMapShowWhisperRing = enabled
            miniMapState.update { it.copy(showWhisperRing = enabled) }
        }
    }

    override fun setMiniMapShowChatRing(enabled: Boolean) {
        with(host) {
            prefs.miniMapShowChatRing = enabled
            miniMapState.update { it.copy(showChatRing = enabled) }
        }
    }

    override fun setMiniMapShowShoutRing(enabled: Boolean) {
        with(host) {
            prefs.miniMapShowShoutRing = enabled
            miniMapState.update { it.copy(showShoutRing = enabled) }
        }
    }

    override fun setMiniMapShowObjects(enabled: Boolean) {
        with(host) {
            prefs.miniMapShowObjects = enabled
            miniMapState.update { it.copy(showObjects = enabled) }
        }
    }

    override fun setMiniMapShowParcelsForSale(enabled: Boolean) {
        with(host) {
            prefs.miniMapShowParcelsForSale = enabled
            miniMapState.update { it.copy(showParcelsForSale = enabled) }
        }
    }

    override fun startTrackingMiniMapAvatar(
        avatarId: UUID,
        displayLabel: String,
        position: Vec3,
    ) {
        with(host) {
            miniMapState.update { it.copy(trackedAvatarId = avatarId) }
            val sceneObj = session.scene.findByFullId(avatarId)
            miniMapTrackingBeaconOwned = true
            setActiveBeacon(
                WorldBeacon(
                    label = displayLabel.ifBlank { "Resident" },
                    position = position,
                    localId = sceneObj?.localId,
                ),
            )
        }
    }

    override fun syncTrackedMiniMapAvatarBeacon(
        avatarId: UUID,
        displayLabel: String,
        position: Vec3,
    ) {
        with(host) {
            if (miniMapState.value.trackedAvatarId != avatarId) return
            val sceneObj = session.scene.findByFullId(avatarId)
            miniMapTrackingBeaconOwned = true
            setActiveBeacon(
                WorldBeacon(
                    label = displayLabel.ifBlank { "Resident" },
                    position = position,
                    localId = sceneObj?.localId,
                ),
            )
        }
    }

    override fun stopTrackingMiniMapAvatar() {
        with(host) {
            miniMapState.update { it.copy(trackedAvatarId = null) }
            if (miniMapTrackingBeaconOwned) {
                miniMapTrackingBeaconOwned = false
                setActiveBeacon(null)
            }
        }
    }

    override fun updateMiniMapRegionPins(pins: List<SpatialPin>) {
        with(host) {
            val mapped = pins.map { pin ->
                MiniMapSpatialPin(
                    id = pin.id,
                    x = pin.x,
                    y = pin.y,
                    z = pin.z,
                    title = pin.title,
                    category = pin.category,
                    colorArgb = pin.color.argb,
                )
            }
            miniMapState.update { current ->
                if (current.regionPins == mapped) current else current.copy(regionPins = mapped)
            }
        }
    }

    override fun confirmSpatialPinImport(
        expected: PendingSpatialPinImport,
    ): Int {
        with(host) {
            // A queued callback must consume exactly the request the user saw, never its replacement.
            if (!pendingSpatialPinImport.compareAndSet(expected, null)) return 0
            val accountScope = resolveActiveAccountScopeOrNull() ?: return 0
            val gridKey = activeSpatialPinGridKey()
            if (!expected.canImportInto(accountScope, gridKey, activeGrid.value)) return 0
            val imported = spatialPinStore.importPins(
                accountScope = accountScope,
                entries = expected.pins,
                gridScope = gridKey,
            )
            return imported.size
        }
    }

    override fun dismissSpatialPinImport(expected: PendingSpatialPinImport) {
        with(host) {
            val _ = pendingSpatialPinImport.compareAndSet(expected, null)
        }
    }

    override fun setMcpApprovalTimeoutMs(timeoutMs: Long) = with(host) {
        mcpController.setMcpApprovalTimeoutMs(timeoutMs)
    }

    internal fun applyRuntimeDeviceTierReclassification(
        newTier: DeviceTier,
        profile: DeviceHardwareProfile,
    ) = with(host) {
        applyRuntimeDeviceTierReclassificationImpl(newTier = newTier, profile = profile)
    }

    /**
     * Imports only [selectedCategories] from [document], resyncs all live flows immediately, and
     * returns a [SettingsImportResult] with an in-memory rollback snapshot.
     */
    override fun importSettingsBackup(
        document: SettingsBackupDocument,
        selectedCategories: Set<SettingsCategory>,
    ): SettingsImportResult = with(host) {
        settingsBackupController.importSettingsBackup(document, selectedCategories)
    }

    /**
     * Release evictable decoded asset buffers from JVM heap under Android memory pressure.
     * Raw assets remain persisted in [caches] so visible assets reload without re-downloading.
     */
    override fun trimMemory(aggressive: Boolean) {
        with(host) {
            trimMemory(if (aggressive) MemoryTrimTier.AGGRESSIVE else MemoryTrimTier.NORMAL)
        }
    }

    /**
     * Release evictable CPU and GPU caches according to [tier] without clearing disk caches.
     */
    override fun trimMemory(tier: MemoryTrimTier) = with(host) {
        trimMemoryImpl(tier)

        // ---- Touch Joystick & Quick-Prefs ----------------------------------------------------------
    }

    override fun setHudChatBarScale(scale: Float) = with(host) {
        updateHudOverlayLayoutSettings { it.copy(chatBarScale = scale) }
    }

    override fun setHudMinimapScale(scale: Float) = with(host) {
        updateHudOverlayLayoutSettings { it.copy(minimapScale = scale) }
    }

    override fun setHudBottomChatBarVisible(visible: Boolean) = with(host) {
        setHudBottomChatBarVisibleImpl(visible)
    }

    override fun refreshOutfitLookbookState(syncAppSearch: Boolean) = with(host) {
        refreshOutfitLookbookStateImpl(syncAppSearch)
    }

    override fun setChatLogsEnabled(enabled: Boolean) = with(host) {
        setChatLogsEnabledImpl(enabled)
    }

    override fun setServerDmHistorySyncEnabled(enabled: Boolean) = with(host) {
        setServerDmHistorySyncEnabledImpl(enabled)
    }

    // ---- On-Device ML Kit Chat Translation -----------------------------------------------------
    override fun setChatTranslationTargetLanguage(languageCode: String) = with(host) {
        setChatTranslationTargetLanguageImpl(languageCode)
    }

    override fun setChatTranslationTargetLanguageFollowApp() = with(host) {
        setChatTranslationTargetLanguageFollowAppImpl()
    }

    override fun setChatTranslationLocalAuto(enabled: Boolean) = with(host) {
        setChatTranslationLocalAutoImpl(enabled)
    }

    override fun setChatTranslationThreadAuto(
        threadId: String,
        enabled: Boolean,
    ) = with(host) {
        setChatTranslationThreadAutoImpl(threadId, enabled)
    }

    override fun toggleChatTranslationThreadAuto(threadId: String) = with(host) {
        toggleChatTranslationThreadAutoImpl(threadId)
    }

    override fun setChatAiSmartReplyEnabled(enabled: Boolean) = with(host) {
        setChatAiSmartReplyEnabledImpl(enabled)
    }

    override fun setChatAiSmartReplyAutoSend(autoSend: Boolean) = with(host) {
        setChatAiSmartReplyAutoSendImpl(autoSend)
    }

    override fun setChatAiWifiOnly(wifiOnly: Boolean) = with(host) {
        setChatAiWifiOnlyImpl(wifiOnly)
    }

    override fun setChatAiThreadOptOut(threadKey: String, optedOut: Boolean) = with(host) {
        setChatAiThreadOptOutImpl(threadKey, optedOut)
    }

    override fun toggleChatAiThreadOptOut(threadKey: String) = with(host) {
        toggleChatAiThreadOptOutImpl(threadKey)
    }

    override fun clearAllChatAiThreadOptOuts() = with(host) {
        clearAllChatAiThreadOptOutsImpl()
    }

    override fun setChatTranslationWifiOnly(wifiOnly: Boolean) = with(host) {
        setChatTranslationWifiOnlyImpl(wifiOnly)
    }

    override fun defaultChatLogDisplayWindow(): Int = with(host) {
        defaultChatLogDisplayWindowImpl()
    }

    override fun captureChatLogAccountScope(): ChatLogAccountScope = with(host) {
        captureChatLogAccountScopeImpl()
    }

    internal suspend fun loadChatLogWindow(
        query: String,
        channelKey: String,
        limit: Int,
        icOnly: Boolean,
        startTimestampMs: Long?,
        endTimestampMs: Long?,
        accountScope: ChatLogAccountScope,
    ): ChatLogWindow = with(host) {
        loadChatLogWindowImpl(query, channelKey, limit, icOnly, startTimestampMs, endTimestampMs, accountScope)
    }

    override suspend fun exportChatLogsToStream(
        output: java.io.OutputStream,
        query: String,
        channelKey: String,
        channelLabel: String,
        icOnly: Boolean,
        startTimestampMs: Long?,
        endTimestampMs: Long?,
    ): Int = with(host) {
        exportChatLogsToStreamImpl(output, query, channelKey, channelLabel, icOnly, startTimestampMs, endTimestampMs)
    }

    override suspend fun exportChatLogsToStream(
        output: java.io.OutputStream,
        request: ChatLogExportRequest,
    ): Int = with(host) {
        exportChatLogsToStreamImpl(output, request)
    }

    override suspend fun clearChatLogs(accountScope: ChatLogAccountScope) = with(host) {
        clearChatLogsImpl(accountScope)
    }

    /**
     * Stop all active animations on the self avatar via `AgentAnimation`, pausing client-side AO
     * first so it does not immediately restart animations during recovery.
     */
    override fun stopAvatarAnimationsForRecovery(): app.linkpoint.core.AvatarHealthActionResult = with(host) {
        stopAvatarAnimationsForRecoveryImpl()
    }

    /**
     * Stop all active animations, pause client-side AO, revoke runtime permissions from animating
     * and session-granted script objects, and release script-captured controls.
     */
    override fun stopAnimationsAndRevokeForRecovery(): app.linkpoint.core.AvatarHealthActionResult = with(host) {
        stopAnimationsAndRevokeForRecoveryImpl()
    }

    /**
     * Stop a single animation on the self avatar without pausing the client-side AO so unrelated
     * Bento/AO animations and worn attachments keep running.
     */
    override fun stopSingleAnimationForExplorer(animationId: UUID): app.linkpoint.core.AvatarHealthActionResult = with(host) {
        stopSingleAnimationForExplorerImpl(animationId)
    }

    /**
     * Stop a single animation and revoke permissions only for its paired [sourceObjectId], without
     * pausing the client-side AO.
     */
    override fun stopAndRevokeAnimationSourceForExplorer(
        animationId: UUID,
        sourceObjectId: UUID?,
    ): app.linkpoint.core.AvatarHealthActionResult = with(host) {
        stopAndRevokeAnimationSourceForExplorerImpl(animationId, sourceObjectId)
    }

    /**
     * Toggle a local-only animation preview on the self avatar using [SceneStore.setLocalPreviewAnimation].
     * Returns `true` if [animationId] is now actively previewing, or `false` if preview was cleared.
     */
    override fun toggleLocalPreviewAnimation(animationId: UUID): Boolean = with(host) {
        toggleLocalPreviewAnimationImpl(animationId)
    }

    /** Clear any active local-only animation preview overlay on the self avatar. */
    override fun clearLocalPreviewAnimationForSelf() = with(host) {
        clearLocalPreviewAnimationForSelfImpl()
    }

    override fun addAnimationToAo(slot: AoSlot, item: InventoryItem) = with(host) {
        addAnimationToAoImpl(slot, item)
    }

    override fun removeAnimationFromAo(slot: AoSlot, assetId: UUID) = with(host) {
        removeAnimationFromAoImpl(slot, assetId)
    }

    override fun moveAoAnimation(slot: AoSlot, fromIndex: Int, toIndex: Int) = with(host) {
        moveAoAnimationImpl(slot, fromIndex, toIndex)
    }

    override fun selectAoSlotAnimation(slot: AoSlot, assetId: UUID) = with(host) {
        selectAoSlotAnimationImpl(slot, assetId)
    }

    /**
     * Fetches a ZHAO-II / Firestorm AO configuration notecard from inventory, loads its parent
     * folder if unloaded, resolves referenced animation names against sibling folder items first
     * and loaded inventory animations second, and creates a new [AoSet] (or populates
     * [targetSetId] when provided).
     */
    override suspend fun importZhaoAoNotecard(
        notecard: InventoryItem,
        targetSetId: String?,
    ): ZhaoAoImportResult = with(host) {
        importZhaoAoNotecardImpl(notecard, targetSetId)
    }
}
