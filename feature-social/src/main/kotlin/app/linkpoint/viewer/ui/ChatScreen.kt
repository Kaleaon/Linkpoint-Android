package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.Messages
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.ChatConversationKey
import app.linkpoint.viewer.ChatNavigationState
import app.linkpoint.viewer.ChatNavigationStateStore
import app.linkpoint.viewer.NotificationDeepLink
import app.linkpoint.viewer.NotificationDestination
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.chat.ChatTranslationController
import app.linkpoint.viewer.data.ChatLogStore
import app.linkpoint.viewer.localizedLabel
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.OverflowMenuAction
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedOverflowActionMenu
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.TranscriptSearchHeaderButton
import app.linkpoint.viewer.ui.components.UnifiedSoundSection
import app.linkpoint.viewer.ui.components.UnifiedSoundSheetDialog
import app.linkpoint.viewer.ui.components.effectiveResponsiveMaxWidth
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.rememberPersistedTranscriptSearchState
import app.linkpoint.viewer.ui.components.viewerStringResource
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Declutter slice 2a (#2444): the voice bar is a permanent row duplicating the shell header
 * voice pill, so it only shows while voice is connecting, connected, failed, or PTT is active.
 * Voice join stays discoverable via the shell header voice pill when idle/closed.
 */
fun shouldShowChatVoiceBar(
    voiceState: VoiceSessionState,
    pttActive: Boolean = false,
): Boolean = pttActive ||
    voiceState == VoiceSessionState.CONNECTING ||
    voiceState == VoiceSessionState.CONNECTED ||
    voiceState == VoiceSessionState.FAILED

data class PersistedChatListState(
    val listState: LazyListState,
    val initialAtBottom: Boolean,
)

@Composable
fun rememberPersistedChatListState(
    store: ChatNavigationStateStore,
    conversationKey: ChatConversationKey,
): PersistedChatListState {
    val resetEpoch by store.resetEpoch.collectAsStateWithLifecycle()
    val persisted = remember(store, conversationKey, resetEpoch) {
        val anchor = store.scrollAnchorFor(conversationKey)
        PersistedChatListState(
            listState = if (anchor != null) {
                LazyListState(
                    firstVisibleItemIndex = anchor.firstVisibleItemIndex.coerceAtLeast(0),
                    firstVisibleItemScrollOffset = anchor.firstVisibleItemScrollOffset.coerceAtLeast(0),
                )
            } else {
                LazyListState()
            },
            initialAtBottom = anchor?.isAtBottom ?: true,
        )
    }
    DisposableEffect(store, conversationKey, persisted.listState, resetEpoch) {
        onDispose {
            val isAtBottom = if (persisted.listState.layoutInfo.totalItemsCount > 0) {
                !persisted.listState.canScrollForward
            } else {
                store.scrollAnchorFor(conversationKey)?.isAtBottom ?: true
            }
            store.setScrollAnchor(
                key = conversationKey,
                firstVisibleItemIndex = persisted.listState.firstVisibleItemIndex,
                firstVisibleItemScrollOffset = persisted.listState.firstVisibleItemScrollOffset,
                isAtBottom = isAtBottom,
                expectedResetEpoch = resetEpoch,
            )
        }
    }
    return persisted
}

private val CHAT_TAB_UTILITY_COLLAPSE_WIDTH_THRESHOLD = 440.dp
private const val CHAT_TAB_UTILITY_COLLAPSE_FONT_SCALE_THRESHOLD = 1.3f

/**
 * Returns `true` when horizontal space is tight (narrow portrait phone or large font scale) so
 * Chat's presence and local-search controls collapse into `chat_chrome_more_button` before
 * truncating the `Local`, `Messages`, and `Groups` tab labels.
 */
fun shouldCollapseChatTabUtilities(
    availableWidth: Dp,
    effectiveFontScale: Float = 1.0f,
): Boolean {
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(1.0f) else 1.0f
    return availableWidth < CHAT_TAB_UTILITY_COLLAPSE_WIDTH_THRESHOLD ||
        safeScale >= CHAT_TAB_UTILITY_COLLAPSE_FONT_SCALE_THRESHOLD
}

/**
 * Evaluates whether a Chat thread (IM, Conference, or Group) is currently open for [activeSubView].
 */
fun isChatThreadOpenForSubView(
    activeSubView: String,
    chatNavState: ChatNavigationState,
    imTarget: Pair<UUID, String>?,
    conferenceTarget: Pair<UUID, String>?,
    groupTarget: Pair<UUID, String>?,
): Boolean = when (activeSubView) {
    "local" -> false
    "im" -> chatNavState.hasOpenImOrConference || imTarget != null || conferenceTarget != null
    else -> chatNavState.activeGroup != null || groupTarget != null
}

/**
 * Observes [host]'s Chat navigation and target state and returns `true` when a thread is
 * currently open for [activeSubView].
 */
@Composable
fun rememberIsChatThreadOpen(
    host: ViewerHost,
    activeSubView: String,
): Boolean {
    val chatNavState by host.chatNavigationState.state.collectAsStateWithLifecycle()
    val imTarget by host.imTarget.collectAsStateWithLifecycle()
    val conferenceTarget by host.conferenceTarget.collectAsStateWithLifecycle()
    val groupTarget by host.groupTarget.collectAsStateWithLifecycle()
    return isChatThreadOpenForSubView(
        activeSubView = activeSubView,
        chatNavState = chatNavState,
        imTarget = imTarget,
        conferenceTarget = conferenceTarget,
        groupTarget = groupTarget,
    )
}

/**
 * Trailing utility controls hosted inline inside [SubViewBarHost] / [ThemedSegmentedSubViewBar]
 * for Chat list views (`local`, `im`, `group`), replacing the legacy standalone `topChromeBar`.
 */
@Composable
fun ChatSubViewTrailingActions(
    host: ViewerHost,
    activeSubView: String,
    availableWidth: Dp,
) {
    if (rememberIsChatThreadOpen(host = host, activeSubView = activeSubView)) return

    var showPresenceDialog by rememberSaveable { mutableStateOf(false) }
    var showLogsSheet by rememberSaveable { mutableStateOf(false) }
    val localSearchState = rememberPersistedTranscriptSearchState(
        store = host.chatNavigationState,
        conversationKey = ChatConversationKey.Local,
    )
    val collapseUtilities = shouldCollapseChatTabUtilities(
        availableWidth = availableWidth,
        effectiveFontScale = currentEffectiveFontScale(),
    )
    val presence by host.session.presenceConfig.collectAsStateWithLifecycle()
    val presenceLabel = presence.status.localizedLabel()
    val presenceIcon = presence.status.icon()

    val chromeActions: List<OverflowMenuAction> = buildList {
        if (collapseUtilities) {
            add(
                OverflowMenuAction(
                    label = presenceLabel,
                    icon = presenceIcon,
                    onClick = { showPresenceDialog = true },
                    testTag = "chat_chrome_presence_action",
                    playInteractionSound = false,
                ),
            )
            if (activeSubView == "local") {
                add(
                    OverflowMenuAction(
                        label = stringResource(
                            if (localSearchState.isOpen) {
                                FeatureSocialR.string.chat_inline_search_close_cd
                            } else {
                                FeatureSocialR.string.chat_inline_search_open_cd
                            },
                        ),
                        icon = LinkpointIcons.Action.Search,
                        onClick = { localSearchState.toggle() },
                        testTag = "local_chat_search_button",
                    ),
                )
            }
        }
        if (activeSubView == "local") {
            val localAuto by host.chatTranslationLocalAuto.collectAsStateWithLifecycle()
            val targetLang by host.chatTranslationTargetLanguage.collectAsStateWithLifecycle()
            val detectedMap by host.chatTranslationController.conversationDetectedLanguages.collectAsStateWithLifecycle()
            val detectedSourceLanguage: String? =
                detectedMap[ChatTranslationController.LOCAL_CONVERSATION_ID]
            val autoTranslateLabel = when {
                localAuto && !detectedSourceLanguage.isNullOrBlank() &&
                    detectedSourceLanguage != targetLang ->
                    stringResource(
                        FeatureSocialR.string.social_chat_auto_translate_pair,
                        detectedSourceLanguage.uppercase(),
                        targetLang.uppercase(),
                    )

                localAuto ->
                    stringResource(
                        FeatureSocialR.string.social_chat_auto_translate_target,
                        targetLang.uppercase(),
                    )

                else -> stringResource(FeatureSocialR.string.social_chat_auto_translate_chip)
            }
            add(
                OverflowMenuAction(
                    label = autoTranslateLabel,
                    icon = LinkpointIcons.System.Locale,
                    onClick = { host.setChatTranslationLocalAuto(!localAuto) },
                    testTag = "local_chat_auto_translate_chip",
                ),
            )
        }
        add(
            OverflowMenuAction(
                label = stringResource(FeatureSocialR.string.social_chat_logs_chip),
                icon = LinkpointIcons.Nav.History,
                onClick = { showLogsSheet = true },
                testTag = "chat_open_logs_chip",
                playInteractionSound = false,
            ),
        )
    }

    if (!collapseUtilities) {
        PresenceQuickStatusMenu(
            host = host,
            onOpenSettings = { showPresenceDialog = true },
        )
        if (activeSubView == "local") {
            TranscriptSearchHeaderButton(
                isOpen = localSearchState.isOpen,
                onClick = { localSearchState.toggle() },
                testTag = "local_chat_search_button",
            )
        }
    }
    ThemedOverflowActionMenu(
        actions = chromeActions,
        contentDescription = stringResource(FeatureSocialR.string.tab_more),
        triggerTestTag = "chat_chrome_more_button",
    )

    if (showPresenceDialog) {
        PresenceSettingsDialog(
            host = host,
            onDismiss = { showPresenceDialog = false },
        )
    }
    if (showLogsSheet) {
        ChatLogHistorySheet(
            host = host,
            onDismiss = { showLogsSheet = false },
            onOpenLocal = {
                showLogsSheet = false
                host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")
            },
            onOpenIm = { peerId, peerName ->
                showLogsSheet = false
                host.imTarget.value = peerId to peerName
                host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")
            },
            onOpenGroup = { groupId, groupName ->
                showLogsSheet = false
                host.groupTarget.value = groupId to groupName
                host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "group")
            },
        )
    }
}

@Composable
fun ChatScreen(host: ViewerHost) {
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val voiceState by host.session.voice.state.collectAsStateWithLifecycle()
    val voicePttActive by host.session.voice.pttActive.collectAsStateWithLifecycle()
    val chatUnread by host.session.chatUnreadState.collectAsStateWithLifecycle()
    val target by host.imTarget.collectAsStateWithLifecycle()
    val groupTarget by host.groupTarget.collectAsStateWithLifecycle()
    val conferenceTarget by host.conferenceTarget.collectAsStateWithLifecycle()
    val chatNavState by host.chatNavigationState.state.collectAsStateWithLifecycle()
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activeSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_CHAT] ?: "local"
    val chatTabTarget by host.chatTabTarget.collectAsStateWithLifecycle()
    var activeImThreadName by rememberSaveable { mutableStateOf(chatNavState.activeImPeer?.peerName) }
    var activeGroupThreadName by rememberSaveable { mutableStateOf(chatNavState.activeGroup?.groupName) }
    val dragDropState = remember { ChatDragDropState() }
    var isImOrConferenceThreadOpen by rememberSaveable { mutableStateOf(chatNavState.hasOpenImOrConference) }
    var isGroupThreadOpen by rememberSaveable { mutableStateOf(chatNavState.activeGroup != null) }
    val isThreadOpen = when (activeSubView) {
        "local" -> false
        "im" -> chatNavState.hasOpenImOrConference || isImOrConferenceThreadOpen || target != null || conferenceTarget != null
        else -> chatNavState.activeGroup != null || isGroupThreadOpen || groupTarget != null
    }
    val splitSelection = LocalNonWorldSplitSelection.current
    val isSplitDetailPaneActive = splitSelection?.isSplitDetailPaneActive
    LaunchedEffect(
        splitSelection,
        isSplitDetailPaneActive,
        activeSubView,
        chatNavState.activeImPeer,
        chatNavState.activeConferenceId,
        chatNavState.activeGroup,
        activeImThreadName,
        activeGroupThreadName,
    ) {
        if (isSplitDetailPaneActive != true) return@LaunchedEffect
        val threadSelection = when (activeSubView) {
            "im" -> {
                val peer = chatNavState.activeImPeer
                val confId = chatNavState.activeConferenceId
                when {
                    peer != null -> ChatDetailSelection.Im(peer.peerId, peer.peerName)
                    confId != null -> ChatDetailSelection.Conference(confId, activeImThreadName.orEmpty())
                    else -> ChatDetailSelection.ImList
                }
            }

            "group" -> {
                val grp = chatNavState.activeGroup
                if (grp != null) {
                    ChatDetailSelection.Group(grp.groupId, grp.groupName)
                } else {
                    ChatDetailSelection.GroupList
                }
            }

            else -> ChatDetailSelection.Local
        }
        splitSelection.selectChatThread(threadSelection)
    }

    DisposableEffect(host) {
        host.setChatScreenVisible(true)
        onDispose { host.setChatScreenVisible(false) }
    }

    LaunchedEffect(target) {
        target?.let {
            host.chatNavigationState.openImPeer(it.first, it.second)
            activeImThreadName = it.second
            dragDropState.openImRecipient = it
            dragDropState.openConferenceId = null
            host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")
        }
    }
    LaunchedEffect(conferenceTarget) {
        conferenceTarget?.let {
            host.chatNavigationState.openConference(it.first)
            activeImThreadName = it.second
            dragDropState.openConferenceId = it.first
            dragDropState.openImRecipient = null
            host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")
        }
    }
    LaunchedEffect(groupTarget) {
        groupTarget?.let {
            host.chatNavigationState.openGroup(it.first, it.second)
            activeGroupThreadName = it.second
            dragDropState.openGroupId = it.first
            host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "group")
        }
    }
    LaunchedEffect(chatTabTarget) {
        chatTabTarget?.let { (_, requestedMode) ->
            val subViewId = when (requestedMode.coerceIn(0, 2)) {
                1 -> "im"
                2 -> "group"
                else -> "local"
            }
            host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, subViewId)
            host.chatTabTarget.value = null
        }
    }
    LaunchedEffect(activeSubView) {
        if (activeSubView == "local") {
            host.session.markLocalChatRead()
            host.backgroundNotifications.clearLocalChat()
        }
    }
    LaunchedEffect(activeSubView, chatUnread.localCount) {
        if (activeSubView == "local" && chatUnread.localCount > 0) {
            host.session.markLocalChatRead()
        }
    }

    var showLogsSheet by rememberSaveable { mutableStateOf(false) }
    var logsSheetInitialChannel by rememberSaveable { mutableStateOf(ChatLogStore.CHANNEL_ALL) }
    var logsSheetInitialQuery by rememberSaveable { mutableStateOf("") }
    fun openLogsSheet(
        channelKey: String = ChatLogStore.CHANNEL_ALL,
        query: String = "",
    ) {
        logsSheetInitialChannel = channelKey
        logsSheetInitialQuery = query
        showLogsSheet = true
    }
    val localSearchState = rememberPersistedTranscriptSearchState(
        store = host.chatNavigationState,
        conversationKey = ChatConversationKey.Local,
    )
    var showVoiceControlsSheet by rememberSaveable { mutableStateOf(false) }
    val pendingChatDropPayload by host.pendingChatDropPayload.collectAsStateWithLifecycle()
    val chatSnackbarHost = LocalSnackbarHostState.current
    val shareFailedMsg = stringResource(FeatureSocialR.string.inventory_share_failed)
    val chatContext = LocalContext.current
    val scope = rememberCoroutineScope()
    val performHaptic = rememberHapticPerformer()

    LaunchedEffect(pendingChatDropPayload) {
        val queued = pendingChatDropPayload ?: return@LaunchedEffect
        host.pendingChatDropPayload.value = null
        dragDropState.executeChatDrop(
            payload = queued,
            host = host,
            isConnected = isConnected,
            activeSubView = activeSubView,
            chatContext = chatContext,
            chatSnackbarHost = chatSnackbarHost,
            scope = scope,
        )
    }

    val chatDropTarget = remember(
        host,
        isConnected,
        dragDropState.openImRecipient,
        dragDropState.openConferenceId,
        dragDropState.openGroupId,
        activeSubView,
        chatSnackbarHost,
        chatContext,
    ) {
        dragDropState.createDropTarget(
            host = host,
            isConnected = isConnected,
            activeSubView = activeSubView,
            chatContext = chatContext,
            chatSnackbarHost = chatSnackbarHost,
            scope = scope,
            onHaptic = { isError ->
                performHaptic(if (isError) HapticEffect.REJECT else HapticEffect.CONFIRM)
            },
        )
    }

    Box(
        Modifier
            .fillMaxSize()
            .dragAndDropTarget(
                shouldStartDragAndDrop = ExternalDragCoordinator::hasSupportedDragMimeType,
                target = chatDropTarget,
            ),
    ) {
        ChatRootLiveRegionAnnouncer(host = host)
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val foldTopBannersIntoLocalTranscript = activeSubView == "local" &&
                shouldFoldChatTopChromeIntoTranscript(
                    availableHeight = maxHeight,
                    effectiveFontScale = app.linkpoint.viewer.theme.currentEffectiveFontScale(),
                )
            Column(Modifier.fillMaxSize()) {
                if (!foldTopBannersIntoLocalTranscript) {
                    ChatScreenTopBanners(
                        host = host,
                        isConnected = isConnected,
                        scope = scope,
                        chatContext = chatContext,
                    )
                }
                val readingMeasure = effectiveResponsiveMaxWidth(
                    maxWidth = 760.dp,
                    lookMeasure = LocalLinkpointLook.current.measure,
                )
                if (shouldShowChatVoiceBar(voiceState = voiceState, pttActive = voicePttActive)) {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        ChatVoiceBar(
                            host = host,
                            activeSubView = activeSubView,
                            onOpenControls = { showVoiceControlsSheet = true },
                            activeImName = activeImThreadName,
                            activeGroupName = activeGroupThreadName,
                            modifier = Modifier
                                .widthIn(max = readingMeasure)
                                .fillMaxWidth()
                                .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.microSpacing),
                        )
                    }
                }
                when (activeSubView) {
                    "local" -> {
                        ScopedChatStreamCollector(
                            chatFlow = host.session.chat,
                            filter = ::filterLocalChatEntries,
                        ) { localLines ->
                            LocalChat(
                                host = host,
                                lines = localLines,
                                isConnected = isConnected,
                                searchState = localSearchState,
                                onOpenFullLog = { openLogsSheet() },
                                onSearchOlderLogs = { query -> openLogsSheet(ChatLogStore.CHANNEL_LOCAL, query) },
                                compactHeaderContent = if (foldTopBannersIntoLocalTranscript) {
                                    {
                                        ChatScreenTopBanners(
                                            host = host,
                                            isConnected = isConnected,
                                            scope = scope,
                                            chatContext = chatContext,
                                        )
                                    }
                                } else {
                                    null
                                },
                            )
                        }
                    }

                    "im" -> {
                        ScopedChatStreamCollector(
                            chatFlow = host.session.chat,
                            filter = ::filterImChatEntries,
                        ) { imLines ->
                            Messages(
                                host = host,
                                ims = imLines,
                                target = target,
                                isConnected = isConnected,
                                conferenceTarget = conferenceTarget,
                                onOpenFullLog = { openLogsSheet() },
                                onSearchOlderLogs = { channelKey, query -> openLogsSheet(channelKey, query) },
                                onActiveImChanged = { activeImThreadName = it },
                                onActiveImRecipientChanged = { dragDropState.openImRecipient = it },
                                onActiveConferenceIdChanged = { dragDropState.openConferenceId = it },
                                onActiveConversationChanged = { host.setQuickReplyOpenConversation(it) },
                                onThreadOpenChanged = { isImOrConferenceThreadOpen = it },
                            )
                        }
                    }

                    else -> {
                        val residentFallback = stringResource(UiComponentsR.string.notif_fallback_resident)
                        GroupsChat(
                            host = host,
                            groupTarget = groupTarget,
                            isConnected = isConnected,
                            onOpenFullLog = { openLogsSheet() },
                            onSearchOlderLogs = { channelKey, query -> openLogsSheet(channelKey, query) },
                            onActiveGroupChanged = { activeGroupThreadName = it },
                            onActiveGroupIdChanged = { dragDropState.openGroupId = it },
                            onActiveConversationChanged = { host.setQuickReplyOpenConversation(it) },
                            onThreadOpenChanged = { isGroupThreadOpen = it },
                            onSendIm = { id, name -> openDirectImThread(host, id, name, residentFallback) },
                        )
                    }
                }
            }
        }
        dragDropState.activeChatDropPreview?.let { preview ->
            CockpitDropZoneOverlay(
                accepted = preview !is ChatDropAction.Rejected,
                label = preview.label.asString(),
                icon = preview.overlayIcon(),
                testTag = "chat_drag_drop_overlay",
            )
        }
    }

    dragDropState.pendingShareConfirm?.let { shareAction ->
        ThemedDialog(
            title = if (shareAction.requiresNoCopyConfirm) {
                stringResource(UiComponentsR.string.inventory_share_nocopy_title)
            } else {
                stringResource(FeatureSocialR.string.inventory_share_picker_title, LocaleFormatters.isolateBidi(shareAction.recipientName))
            },
            onDismissRequest = { dragDropState.pendingShareConfirm = null },
            modifier = Modifier.testTag("chat_drop_share_confirm_dialog"),
            confirmButton = {
                ThemedButton(
                    onClick = {
                        dragDropState.pendingShareConfirm = null
                        // Re-check live RLVa state at confirm time: a share
                        // restriction arriving while this dialog was up
                        // blocks the send, with the same reason the drop
                        // evaluation would have shown.
                        if (CockpitDropRouter.isShareBlockedByRlva(
                                rlvaEnabled = host.rlvaEnabled.value,
                                rlvaAllowsShare = host.session.rlva.canShare(shareAction.recipientId),
                            )
                        ) {
                            dragDropState.showChatDropFeedback(
                                message = CockpitDropRouter.RLVA_SHARE_RESTRICTED_REASON.asString(chatContext),
                                chatSnackbarHost = chatSnackbarHost,
                                scope = scope,
                            )
                        } else {
                            val outcome = CockpitDropRouter.executeConfirmedShare(
                                successMessage = shareAction.label.asString(chatContext),
                                shareFailedMessage = shareFailedMsg,
                                formatError = { err ->
                                    err.toUserFacingError(
                                        chatContext,
                                        fallbackMessage = shareFailedMsg,
                                        logTag = "CockpitDropRouter",
                                    )
                                },
                            ) {
                                host.session.shareInventoryItem(
                                    shareAction.item.id,
                                    shareAction.recipientId,
                                    shareAction.recipientName,
                                )
                            }
                            host.reportInventoryShareFeedback(
                                recipientId = shareAction.recipientId,
                                message = outcome.message,
                                isError = outcome.isError,
                            )
                            dragDropState.showChatDropFeedback(
                                message = outcome.message,
                                chatSnackbarHost = chatSnackbarHost,
                                scope = scope,
                            )
                        }
                    },
                    modifier = Modifier.testTag("chat_drop_share_confirm_button"),
                ) {
                    Text(
                        if (shareAction.requiresNoCopyConfirm) {
                            stringResource(UiComponentsR.string.inventory_share_nocopy_confirm)
                        } else {
                            stringResource(FeatureSocialR.string.inventory_share_action_short)
                        },
                    )
                }
            },
            dismissButton = {
                ThemedButton(
                    onClick = { dragDropState.pendingShareConfirm = null },
                    variant = ThemedButtonVariant.TEXT,
                ) {
                    Text(stringResource(UiComponentsR.string.action_cancel))
                }
            },
        ) {
            Text(
                text = if (shareAction.requiresNoCopyConfirm) {
                    stringResource(
                        UiComponentsR.string.inventory_share_nocopy_body,
                        LocaleFormatters.isolateBidi(shareAction.item.name),
                        LocaleFormatters.isolateBidi(shareAction.recipientName),
                    )
                } else {
                    shareAction.label.asString()
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }

    if (showLogsSheet) {
        ChatLogHistorySheet(
            host = host,
            onDismiss = { showLogsSheet = false },
            onOpenLocal = {
                showLogsSheet = false
                host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")
            },
            onOpenIm = { peerId, peerName ->
                showLogsSheet = false
                host.imTarget.value = peerId to peerName
                host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")
            },
            onOpenGroup = { groupId, groupName ->
                showLogsSheet = false
                host.groupTarget.value = groupId to groupName
                host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "group")
            },
            initialChannelKey = logsSheetInitialChannel,
            initialQuery = logsSheetInitialQuery,
        )
    }
    if (showVoiceControlsSheet) {
        FeatureSocialHostBridge.modals.UnifiedSoundSheetDialog(
            host = host,
            onDismiss = { showVoiceControlsSheet = false },
            initialSection = UnifiedSoundSection.VOICE,
            modifier = Modifier.testTag("chat_voice_controls_sheet"),
        )
    }
    val pendingDownloadPrompt by host.chatTranslationController.pendingDownloadPrompt.collectAsStateWithLifecycle()
    pendingDownloadPrompt?.takeIf { it.contentKey == null }?.let { prompt ->
        ModelDownloadConfirmationDialog(
            prompt = prompt,
            onConfirm = { host.chatTranslationController.confirmPendingModelDownload(allowMetered = true) },
            onDismiss = { host.chatTranslationController.dismissPendingModelDownload() },
        )
    }
}

/**
 * Compact IM / Group Chat panel hosted inside [app.linkpoint.viewer.BubbleChatActivity] for
 * Android 11+ floating chat bubbles. Reuses [Messages] and [GroupsChat] directly against the
 * live [ViewerHost] without starting [app.linkpoint.viewer.MainActivity] or any 3D Filament surface.
 */
@Composable
fun BubbleChatPanel(
    host: ViewerHost,
    deepLink: NotificationDeepLink?,
    onOpenInFullApp: (NotificationDeepLink?) -> Unit,
    modifier: Modifier = Modifier,
    deepLinkVersion: Int = 0,
    chatNavigationState: ChatNavigationStateStore = remember(host) { ChatNavigationStateStore() },
    onActiveConversationChanged: ((String?) -> Unit)? = null,
    onClose: (() -> Unit)? = null,
) {
    val groups by host.session.groups.collectAsStateWithLifecycle()
    val conferenceSessions by host.session.conferenceSessions.collectAsStateWithLifecycle()
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connectionState == ConnectionState.CONNECTED
    val isGroup = deepLink?.destination == NotificationDestination.GROUP_CHAT
    val isConference = deepLink?.destination == NotificationDestination.CONFERENCE_CHAT
    val targetPair = remember(deepLink) {
        val targetId = deepLink?.targetId ?: return@remember null
        targetId to (deepLink.displayName?.takeIf { it.isNotBlank() } ?: "—")
    }
    val hostResetEpoch by host.chatNavigationState.resetEpoch.collectAsStateWithLifecycle()
    var lastObservedHostResetEpoch by remember(host, chatNavigationState) { mutableLongStateOf(hostResetEpoch) }
    var hasResetSinceDeepLink by remember(host, chatNavigationState) { mutableStateOf(false) }
    LaunchedEffect(hostResetEpoch, chatNavigationState) {
        if (hostResetEpoch != lastObservedHostResetEpoch) {
            lastObservedHostResetEpoch = hostResetEpoch
            hasResetSinceDeepLink = true
            chatNavigationState.clearAll()
        }
    }
    LaunchedEffect(isGroup, deepLink, deepLinkVersion, chatNavigationState) {
        hasResetSinceDeepLink = false
        if (isGroup) {
            chatNavigationState.clearActiveImOrConference()
        } else {
            chatNavigationState.clearActiveGroup()
        }
    }
    val bubbleNavState by chatNavigationState.state.collectAsStateWithLifecycle()
    val activeDeepLink = remember(
        isGroup,
        isConference,
        deepLink,
        hasResetSinceDeepLink,
        bubbleNavState.activeGroup,
        bubbleNavState.activeImPeer,
        bubbleNavState.activeConferenceId,
        groups,
        conferenceSessions,
    ) {
        if (isGroup) {
            val activeGroup = bubbleNavState.activeGroup
            if (activeGroup != null) {
                val resolvedName = groups.firstOrNull { it.id == activeGroup.groupId }?.name?.takeIf { it.isNotBlank() }
                    ?: activeGroup.groupName.takeIf { it.isNotBlank() }
                NotificationDeepLink(
                    destination = NotificationDestination.GROUP_CHAT,
                    targetId = activeGroup.groupId,
                    displayName = resolvedName,
                )
            } else {
                NotificationDeepLink(destination = NotificationDestination.GROUP_CHAT)
            }
        } else {
            val activeIm = bubbleNavState.activeImPeer
            val activeConfId = bubbleNavState.activeConferenceId
            when {
                activeIm != null -> NotificationDeepLink(
                    destination = NotificationDestination.PRIVATE_IM,
                    targetId = activeIm.peerId,
                    displayName = activeIm.peerName.takeIf { it.isNotBlank() },
                )

                activeConfId != null -> {
                    val confTitle = conferenceSessions[activeConfId]?.title?.takeIf { it.isNotBlank() }
                        ?: deepLink?.takeIf { it.destination == NotificationDestination.CONFERENCE_CHAT && it.targetId == activeConfId }
                            ?.displayName
                            ?.takeIf { it.isNotBlank() }
                    NotificationDeepLink(
                        destination = NotificationDestination.CONFERENCE_CHAT,
                        targetId = activeConfId,
                        displayName = confTitle,
                    )
                }

                isConference && !hasResetSinceDeepLink && deepLink.targetId != null && !conferenceSessions.containsKey(deepLink.targetId) ->
                    deepLink

                else -> NotificationDeepLink(destination = NotificationDestination.PRIVATE_IM)
            }
        }
    }
    val headerTitle = activeDeepLink.displayName?.takeIf { it.isNotBlank() }?.let { LocaleFormatters.isolateBidi(it) }
        ?: stringResource(FeatureSocialR.string.bubble_chat_title_default)
    val openInAppLabel = stringResource(FeatureSocialR.string.bubble_chat_open_in_app)
    val selectSoftKeyLabel = viewerStringResource("shell_soft_key_select", "Select")
    val closeSoftKeyLabel = viewerStringResource("shell_soft_key_close", "Close")
    val backSoftKeyLabel = viewerStringResource("shell_soft_key_back", "Back")
    val rightSoftKeyAction = when {
        onClose != null -> SoftKeyAction(
            label = closeSoftKeyLabel,
            allowDuringTextInput = true,
            onInvoke = onClose,
        )

        isGroup && bubbleNavState.activeGroup != null -> SoftKeyAction(
            label = backSoftKeyLabel,
            allowDuringTextInput = true,
            onInvoke = { chatNavigationState.clearActiveGroup() },
        )

        !isGroup && (bubbleNavState.activeImPeer != null || bubbleNavState.activeConferenceId != null) -> SoftKeyAction(
            label = backSoftKeyLabel,
            allowDuringTextInput = true,
            onInvoke = { chatNavigationState.clearActiveImOrConference() },
        )

        else -> null
    }
    RegisterSoftKeys(
        left = SoftKeyAction(
            label = openInAppLabel,
            onInvoke = { onOpenInFullApp(activeDeepLink) },
        ),
        center = SoftKeyAction(
            label = selectSoftKeyLabel,
            legendOnly = true,
        ),
        right = rightSoftKeyAction,
        priority = SoftKeyPriority.TOP_OVERLAY,
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("bubble_chat_panel"),
    ) {
        ThemedSurface(
            role = ThemedSurfaceRole.PANEL,
            shape = RectangleShape,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            useDefaultBorder = false,
            allowBorderlessInBrutalist = true,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.microSpacing),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Text(
                    text = headerTitle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("bubble_chat_header_title"),
                )
                ThemedButton(
                    onClick = { onOpenInFullApp(activeDeepLink) },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier.testTag("bubble_chat_open_in_app_button"),
                ) {
                    Text(stringResource(FeatureSocialR.string.bubble_chat_open_in_app))
                }
            }
        }
        ThemedHorizontalDivider()
        if (connectionState == ConnectionState.DISCONNECTED) {
            ThemedSurface(
                role = ThemedSurfaceRole.PANEL,
                shape = RectangleShape,
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                useDefaultBorder = false,
                allowBorderlessInBrutalist = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("bubble_chat_disconnected_banner"),
            ) {
                Text(
                    text = stringResource(FeatureSocialR.string.bubble_chat_disconnected_banner),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                )
            }
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (isGroup) {
                GroupsChat(
                    host = host,
                    groupTarget = targetPair,
                    isConnected = isConnected,
                    chatNavigationState = chatNavigationState,
                    consumeHostTargets = false,
                    targetVersion = deepLinkVersion,
                    clearNotificationOnOpen = false,
                    onActiveConversationChanged = onActiveConversationChanged,
                    onSendIm = null,
                )
            } else {
                ScopedChatStreamCollector(
                    chatFlow = host.session.chat,
                    filter = ::filterImChatEntries,
                ) { imLines ->
                    Messages(
                        host = host,
                        ims = imLines,
                        target = if (isConference) null else targetPair,
                        conferenceTarget = if (isConference) targetPair else null,
                        isConnected = isConnected,
                        chatNavigationState = chatNavigationState,
                        consumeHostTargets = false,
                        targetVersion = deepLinkVersion,
                        clearNotificationOnOpen = false,
                        onActiveConversationChanged = onActiveConversationChanged,
                    )
                }
            }
        }
    }
}

@Composable
fun ChatDetailListContextCard(
    isConnected: Boolean,
    @StringRes countLabelRes: Int,
    count: Int,
    @StringRes secondaryLabelRes: Int,
    secondaryCount: Int,
    @StringRes emptyMessageRes: Int,
    showEmpty: Boolean,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    ThemedCard(modifier = Modifier.fillMaxWidth().testTag("detail_chat_context_card")) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            DetailMetadataRow(
                label = stringResource(FeatureSocialR.string.transactions_receipt_label_status),
                value = stringResource(
                    if (isConnected) FeatureSocialR.string.presence_status_online else FeatureSocialR.string.presence_status_offline,
                ),
            )
            DetailMetadataRow(
                label = stringResource(countLabelRes),
                value = LocaleFormatters.formatInteger(count),
            )
            DetailMetadataRow(
                label = stringResource(secondaryLabelRes),
                value = LocaleFormatters.formatInteger(secondaryCount),
            )
            if (showEmpty) {
                ThemedHorizontalDivider()
                Text(
                    text = stringResource(emptyMessageRes),
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentCs.onSurfaceVariant,
                )
            }
        }
    }
}
