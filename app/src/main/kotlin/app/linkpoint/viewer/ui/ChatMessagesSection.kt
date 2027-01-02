package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.OutboundChatTarget
import app.linkpoint.core.RlvaImGate
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.net.Messages
import app.linkpoint.core.tools.ContactSets
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.BackgroundNotificationManager
import app.linkpoint.viewer.ChatConversationKey
import app.linkpoint.viewer.ChatDraftKey
import app.linkpoint.viewer.ChatNavigationStateStore
import app.linkpoint.viewer.KeywordAlertMatcher
import app.linkpoint.viewer.KeywordAlertScope
import app.linkpoint.viewer.R
import app.linkpoint.viewer.RlvaPrivacyRedactor
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.chat.ChatTranslationController
import app.linkpoint.viewer.clipChatMessageToEvidenceLocker
import app.linkpoint.viewer.data.ChatLogStore
import app.linkpoint.viewer.data.ImMessageBookmark
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.AdaptiveActionItem
import app.linkpoint.viewer.ui.components.AdaptiveHeaderActionBar
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.ChatAnnouncementCoalescer
import app.linkpoint.viewer.ui.components.InlineTranscriptSearchBar
import app.linkpoint.viewer.ui.components.LinkpointInlineStatusBanner
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.OverflowMenuAction
import app.linkpoint.viewer.ui.components.PredictiveBackContentHost
import app.linkpoint.viewer.ui.components.PresenceMarkerKind
import app.linkpoint.viewer.ui.components.PresenceStatusMarker
import app.linkpoint.viewer.ui.components.ResponsiveReadingChromeContainer
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedOverflowActionMenu
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.TranscriptSearchHeaderButton
import app.linkpoint.viewer.ui.components.chatAnnouncementLabels
import app.linkpoint.viewer.ui.components.formatBadgeCount
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberPersistedTranscriptSearchState
import app.linkpoint.viewer.ui.components.transcriptSearchKeyShortcuts
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

internal fun isRlvaRestrictedIncomingServerDm(
    entry: ChatEntry,
    rlvaEnabled: Boolean,
    rlva: RlvaEngine,
): Boolean {
    if (!rlvaEnabled) return false
    if (entry.kind != ChatKind.IM || entry.outgoing) return false
    if (!entry.isHistorical || entry.serverMessageId == null) return false
    val senderName = entry.fromName.ifBlank { entry.peerName.orEmpty() }.takeIf { it.isNotBlank() }
    return !RlvaImGate.canReceiveIm(rlva, entry.fromId, senderName)
}

internal fun filterRlvaRestrictedServerDmEntries(
    ims: List<ChatEntry>,
    rlvaEnabled: Boolean,
    rlva: RlvaEngine,
): List<ChatEntry> {
    if (!rlvaEnabled) return ims
    return ims.filterNot { isRlvaRestrictedIncomingServerDm(it, rlvaEnabled = true, rlva = rlva) }
}

internal fun resolveImPeerOnline(
    peerId: UUID,
    friendsById: Map<UUID, Friend>,
    nearby: List<NearbyAvatar>,
): Boolean? {
    val friend = friendsById[peerId]
    val isNearby = nearby.any { it.id == peerId }
    return when {
        friend?.online == true || isNearby -> true
        friend != null -> false
        else -> null
    }
}

@Composable
internal fun Messages(
    host: ViewerHost,
    ims: List<ChatEntry>,
    target: Pair<UUID, String>?,
    isConnected: Boolean,
    conferenceTarget: Pair<UUID, String>? = null,
    chatNavigationState: ChatNavigationStateStore = host.chatNavigationState,
    consumeHostTargets: Boolean = true,
    targetVersion: Int = 0,
    clearNotificationOnOpen: Boolean = true,
    onOpenFullLog: (() -> Unit)? = null,
    onSearchOlderLogs: ((channelKey: String, query: String) -> Unit)? = null,
    onActiveImChanged: ((String?) -> Unit)? = null,
    onActiveConversationChanged: ((String?) -> Unit)? = null,
    onActiveImRecipientChanged: ((Pair<UUID, String>?) -> Unit)? = null,
    onActiveConferenceIdChanged: ((UUID?) -> Unit)? = null,
    onThreadOpenChanged: ((Boolean) -> Unit)? = null,
    compactHeaderContent: (@Composable () -> Unit)? = null,
) {
    val mutedIds by host.session.mutedIds.collectAsStateWithLifecycle()
    val chatLogsEnabled by host.chatLogsEnabled.collectAsStateWithLifecycle()
    val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
    val offers by host.session.offers.collectAsStateWithLifecycle()
    val resolvedLures by host.session.resolvedLures.collectAsStateWithLifecycle()
    val conferenceSessions by host.session.conferenceSessions.collectAsStateWithLifecycle()
    val conferenceChat by host.session.conferenceChat.collectAsStateWithLifecycle()
    val me = host.session.selfId
    val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val friendsById = remember(friends) { friends.associateBy { it.id } }
    val nearby by host.session.nearby.collectAsStateWithLifecycle()
    val chatUnread by host.session.chatUnreadState.collectAsStateWithLifecycle()
    val unreadIms = chatUnread.imCounts
    val unreadConferences = chatUnread.conferenceCounts
    val dismissedImThreads by host.dismissedImThreads.dismissedAtMs.collectAsStateWithLifecycle()
    val triageState by host.imInboxTriage.state.collectAsStateWithLifecycle()
    val chatNavState by chatNavigationState.state.collectAsStateWithLifecycle()
    val openId = chatNavState.activeImPeer?.peerId
    val openName = chatNavState.activeImPeer?.peerName.orEmpty()
    val openConferenceId = chatNavState.activeConferenceId
    var endedConferenceId by remember(conferenceTarget, targetVersion) { mutableStateOf<UUID?>(null) }
    var showComposeSheet by remember { mutableStateOf(false) }
    val imInboxSearchQuery = chatNavState.imInboxSearchQuery
    val conferenceInvites = remember(offers) {
        offers.filterIsInstance<PendingOffer.ConferenceInvitation>()
    }
    val sortedConferences = remember(conferenceSessions, conferenceChat) {
        conferenceSessions.values.sortedByDescending { conf ->
            conferenceChat[conf.sessionId]?.lastOrNull()?.timestampMs ?: conf.startedAtMs
        }
    }
    LaunchedEffect(target, targetVersion, chatNavigationState) {
        target?.let {
            endedConferenceId = null
            chatNavigationState.openImPeer(it.first, it.second)
            if (consumeHostTargets) host.imTarget.value = null
        }
    }
    LaunchedEffect(conferenceTarget, targetVersion, chatNavigationState) {
        conferenceTarget?.let { (confId, _) ->
            if (conferenceSessions.containsKey(confId)) {
                endedConferenceId = null
                chatNavigationState.openConference(confId)
            } else {
                endedConferenceId = confId
                chatNavigationState.clearActiveImOrConference()
            }
            if (consumeHostTargets) host.conferenceTarget.value = null
        }
    }
    LaunchedEffect(openId, openName, openConferenceId, conferenceSessions, onActiveImChanged) {
        val label = when {
            openId != null -> openName.takeIf { it.isNotBlank() }
            openConferenceId != null -> conferenceSessions[openConferenceId]?.title?.takeIf { it.isNotBlank() }
            else -> null
        }
        onActiveImChanged?.invoke(label)
    }
    val imResidentFallback = stringResource(R.string.notif_fallback_resident)
    val teleportOfferFallback = stringResource(R.string.social_chat_teleport_offer)
    LaunchedEffect(
        openId,
        openName,
        openConferenceId,
        imResidentFallback,
        onActiveImRecipientChanged,
        onActiveConferenceIdChanged,
    ) {
        val activeRecipient = if (openConferenceId == null && openId != null) {
            openId to openName.ifBlank { imResidentFallback }
        } else {
            null
        }
        onActiveImRecipientChanged?.invoke(activeRecipient)
        onActiveConferenceIdChanged?.invoke(openConferenceId)
    }
    val hasOpenImOrConference = openId != null || openConferenceId != null
    LaunchedEffect(hasOpenImOrConference, onThreadOpenChanged) {
        onThreadOpenChanged?.invoke(hasOpenImOrConference)
    }
    DisposableEffect(onThreadOpenChanged) {
        onDispose {
            onThreadOpenChanged?.invoke(false)
        }
    }
    LaunchedEffect(openId, clearNotificationOnOpen) {
        openId?.let { peerId ->
            host.dismissedImThreads.reopen(peerId)
            if (clearNotificationOnOpen) {
                host.backgroundNotifications.clearPrivateIm(peerId)
            }
        }
    }
    LaunchedEffect(openId, openConferenceId, onActiveConversationChanged) {
        val activeKey = openId?.let { BackgroundNotificationManager.privateImKey(it) }
            ?: openConferenceId?.let { BackgroundNotificationManager.conferenceChatKey(it) }
        onActiveConversationChanged?.invoke(activeKey)
    }
    DisposableEffect(onActiveConversationChanged) {
        onDispose { onActiveConversationChanged?.invoke(null) }
    }
    LaunchedEffect(openConferenceId, clearNotificationOnOpen) {
        openConferenceId?.let { confId ->
            if (clearNotificationOnOpen) {
                host.backgroundNotifications.clearConferenceChat(confId)
            }
            host.session.markConferenceRead(confId)
        }
    }
    LaunchedEffect(openConferenceId, conferenceSessions, conferenceTarget, chatNavigationState) {
        val cid = openConferenceId
        val endedId = endedConferenceId
        if (cid != null && !conferenceSessions.containsKey(cid)) {
            if (conferenceTarget?.first == cid) {
                endedConferenceId = cid
            }
            chatNavigationState.clearActiveConferenceIf(cid)
        } else if (endedId != null && conferenceSessions.containsKey(endedId)) {
            endedConferenceId = null
            chatNavigationState.openConference(endedId)
        }
    }
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val visibleIms = remember(ims, rlvaEnabled, rlvaRestrictions) {
        filterRlvaRestrictedServerDmEntries(
            ims = ims,
            rlvaEnabled = rlvaEnabled,
            rlva = host.session.rlva,
        )
    }
    val imsBySession = remember(visibleIms) { visibleIms.groupBy { it.sessionId } }
    val threads = remember(visibleIms, offers, openId, openName, me, dismissedImThreads, imResidentFallback, teleportOfferFallback) {
        buildImThreadSummaries(
            ims = visibleIms,
            offers = offers,
            openPeerId = openId,
            openPeerName = openName,
            selfId = me,
            dismissedAtMs = dismissedImThreads,
            residentFallback = imResidentFallback,
            teleportOfferFallback = teleportOfferFallback,
        )
    }

    fun openImThread(peerId: UUID, peerName: String) {
        host.dismissedImThreads.reopen(peerId)
        chatNavigationState.openImPeer(peerId, peerName)
    }

    fun closeImThread(peerId: UUID) {
        val sessionKey = me?.let { app.linkpoint.core.net.Messages.imSessionId(it, peerId) } ?: peerId
        val latestTimestampMs = imsBySession[sessionKey]?.maxOfOrNull { it.timestampMs }
            ?: threads.firstOrNull { it.peerId == peerId }?.lastTimestampMs?.takeIf { it < Long.MAX_VALUE - 1L }
            ?: Long.MIN_VALUE
        host.dismissedImThreads.dismiss(peerId, latestTimestampMs)
        host.session.markImSessionRead(sessionKey)
        host.backgroundNotifications.clearPrivateIm(peerId)
        host.chatDrafts.clear(ChatDraftKey.Im(peerId))
        chatNavigationState.clearActiveImPeerIf(peerId)
        chatNavigationState.clearTranscriptSearch(ChatConversationKey.Im(peerId))
        chatNavigationState.clearScrollAnchor(ChatConversationKey.Im(peerId))
    }

    if (showComposeSheet) {
        ImComposeResidentSheet(
            host = host,
            isConnected = isConnected,
            onDismiss = { showComposeSheet = false },
            onSelectResident = { peerId, peerName ->
                showComposeSheet = false
                openImThread(peerId, peerName)
            },
        )
    }

    val id = openId
    val activeConfId = openConferenceId
    val look = LocalLinkpointLook.current

    // Visible-IM announcer (mirror c704): identity-bound to the open
    // partner. Switching or closing replaces the coalescer, dropping
    // any pending burst and re-baselining scrollback silently; keeping
    // the same thread preserves the pending burst. The conference
    // announcer below is bound the same way to the open conference.
    val chatAnnounceLabels = chatAnnouncementLabels()
    val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
    val privacyPolicy = remember(rlvaEnabled, rlvaRestrictions) {
        RlvaPrivacyRedactor.resolve(rlvaEnabled = rlvaEnabled, rlva = host.session.rlva)
    }
    val hideNames = privacyPolicy.hideNames || privacyShield.isActive
    val canShowNameFor: (UUID?) -> Boolean = remember(privacyPolicy, privacyShield.isActive) {
        { avatarId -> !privacyShield.isActive && privacyPolicy.canShowNameFor(avatarId) }
    }
    val residentFallback = stringResource(R.string.social_people_radar_legend_resident)
    val imCoalescer = remember(id, chatAnnounceLabels) { ChatAnnouncementCoalescer(labels = chatAnnounceLabels) }
    var imLiveAnnouncement by remember(id) { mutableStateOf("") }
    var imPendingVersion by remember(id) { mutableIntStateOf(0) }
    val imSessionKey = if (id != null) {
        me?.let { app.linkpoint.core.net.Messages.imSessionId(it, id) }
    } else {
        null
    }
    val openImLines = imsBySession[imSessionKey].orEmpty()

    LaunchedEffect(openImLines, mutedIds, imCoalescer) {
        if (id != null && imCoalescer.ingest(openImLines, mutedIds)) {
            val immediate = imCoalescer.flush(System.currentTimeMillis())
            if (immediate != null) {
                imLiveAnnouncement = immediate
            } else {
                imPendingVersion++
            }
        }
    }

    LaunchedEffect(imPendingVersion, imCoalescer) {
        if (imCoalescer.hasPending) {
            val waitMs = imCoalescer.remainingDelayMs(System.currentTimeMillis())
            if (waitMs > 0L) delay(waitMs)
            imCoalescer.flush(System.currentTimeMillis(), force = true)?.let {
                imLiveAnnouncement = it
            }
        }
    }

    val confCoalescer = remember(activeConfId, chatAnnounceLabels) { ChatAnnouncementCoalescer(labels = chatAnnounceLabels) }
    var confLiveAnnouncement by remember(activeConfId) { mutableStateOf("") }
    var confPendingVersion by remember(activeConfId) { mutableIntStateOf(0) }
    val openConferenceLines = activeConfId?.let { conferenceChat[it] }.orEmpty()
    val openConferenceTitle = activeConfId?.let { conferenceSessions[it]?.title }

    LaunchedEffect(openConferenceLines, mutedIds, confCoalescer) {
        val titles = if (activeConfId != null && !openConferenceTitle.isNullOrBlank()) {
            mapOf(activeConfId to openConferenceTitle)
        } else {
            emptyMap()
        }
        if (activeConfId != null && confCoalescer.ingestConferenceChat(openConferenceLines, titles, mutedIds)) {
            val immediate = confCoalescer.flush(System.currentTimeMillis())
            if (immediate != null) {
                confLiveAnnouncement = immediate
            } else {
                confPendingVersion++
            }
        }
    }

    LaunchedEffect(confPendingVersion, confCoalescer) {
        if (confCoalescer.hasPending) {
            val waitMs = confCoalescer.remainingDelayMs(System.currentTimeMillis())
            if (waitMs > 0L) delay(waitMs)
            confCoalescer.flush(System.currentTimeMillis(), force = true)?.let {
                confLiveAnnouncement = it
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        if (imLiveAnnouncement.isNotBlank()) {
            Box(
                modifier = Modifier
                    .size(1.dp)
                    .linkpointPoliteStatus(imLiveAnnouncement)
                    .testTag("im_chat_live_region"),
            )
        }
        if (confLiveAnnouncement.isNotBlank()) {
            Box(
                modifier = Modifier
                    .size(1.dp)
                    .linkpointPoliteStatus(confLiveAnnouncement)
                    .testTag("conference_chat_live_region"),
            )
        }
        // In-thread switcher strip (mirror c703): also renders inside open IM/conference; lone thread hides it.
        val switcherTotalEntries = sortedConferences.size + threads.size
        val switcherInThread = id != null || activeConfId != null
        if (imSwitcherStripVisible(switcherTotalEntries, switcherInThread, look.look.chips)) {
            ThemedSurface(
                role = ThemedSurfaceRole.PANEL,
                shape = RectangleShape,
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                useDefaultBorder = false,
                allowBorderlessInBrutalist = true,
                modifier = Modifier.fillMaxWidth(),
            ) {
                val partitioned = partitionImSwitcherIndices(
                    totalCount = switcherTotalEntries,
                    activeIndex = imSwitcherActiveIndex(
                        conferenceIds = sortedConferences.map { it.sessionId },
                        threadPeerIds = threads.map { it.peerId },
                        openConferenceId = activeConfId,
                        openPeerId = id,
                    ),
                )
                val selectedSwitcherKey: String? = when {
                    activeConfId != null -> "conf:$activeConfId"
                    id != null -> "im:$id"
                    else -> null
                }
                val switcherOptions = partitioned.inline.map { entryIndex ->
                    if (entryIndex < sortedConferences.size) {
                        val conf = sortedConferences[entryIndex]
                        val confUnreadCount = unreadConferences[conf.sessionId] ?: 0
                        val confUnreadCd = if (confUnreadCount > 0) {
                            pluralStringResource(R.plurals.notif_unread_messages_count, confUnreadCount, confUnreadCount)
                        } else {
                            null
                        }
                        ThemedSegmentedOption<String?>(
                            value = "conf:${conf.sessionId}",
                            label = conf.title,
                            icon = LinkpointIcons.Avatar.NearbyGroup,
                            badgeCount = confUnreadCount,
                            badgeContentDescription = confUnreadCd,
                            badgeTag = if (confUnreadCount > 0) "conference_thread_chip_unread_${conf.sessionId}" else null,
                            testTag = "conference_thread_chip_${conf.sessionId}",
                        )
                    } else {
                        val thread = threads[entryIndex - sortedConferences.size]
                        val visibleChipName = redactPeerDisplayName(
                            name = thread.peerName,
                            peerId = thread.peerId,
                            selfId = me,
                            hideNames = hideNames,
                            residentFallback = residentFallback,
                            canShowName = canShowNameFor,
                        )
                        val sessionKey = me?.let { Messages.imSessionId(it, thread.peerId) } ?: thread.peerId
                        val imUnreadCount = unreadIms[sessionKey] ?: 0
                        val imUnreadCd = if (imUnreadCount > 0) {
                            pluralStringResource(R.plurals.notif_unread_messages_count, imUnreadCount, imUnreadCount)
                        } else {
                            null
                        }
                        val friend = friendsById[thread.peerId]
                        val blocked = thread.peerId in mutedIds
                        val cs = MaterialTheme.colorScheme
                        val lp = LocalLinkpoint.current
                        val presenceDotContent: (@Composable () -> Unit)? = if (blocked || friend != null) {
                            val markerKind = when {
                                blocked -> PresenceMarkerKind.BLOCKED
                                friend?.online == true -> PresenceMarkerKind.ONLINE
                                else -> PresenceMarkerKind.OFFLINE
                            }
                            val dotColor = when (markerKind) {
                                PresenceMarkerKind.BLOCKED -> cs.error
                                PresenceMarkerKind.ONLINE -> lp.ok
                                PresenceMarkerKind.OFFLINE -> cs.outlineVariant
                            }
                            val dotCd = stringResource(
                                when (markerKind) {
                                    PresenceMarkerKind.BLOCKED -> R.string.social_people_badge_blocked
                                    PresenceMarkerKind.ONLINE -> R.string.presence_status_online
                                    PresenceMarkerKind.OFFLINE -> R.string.presence_status_offline
                                },
                            )
                            val dotTag = when (markerKind) {
                                PresenceMarkerKind.BLOCKED -> "im_thread_chip_presence_blocked_${thread.peerId}"
                                PresenceMarkerKind.ONLINE -> "im_thread_chip_presence_online_${thread.peerId}"
                                PresenceMarkerKind.OFFLINE -> "im_thread_chip_presence_offline_${thread.peerId}"
                            }
                            {
                                PresenceStatusMarker(
                                    kind = markerKind,
                                    color = dotColor,
                                    contentDescription = dotCd,
                                    modifier = Modifier.testTag(dotTag),
                                )
                            }
                        } else {
                            null
                        }
                        val closeThreadCd = stringResource(R.string.chat_im_close_thread_cd, LocaleFormatters.isolateBidi(visibleChipName))
                        ThemedSegmentedOption<String?>(
                            value = "im:${thread.peerId}",
                            label = if (thread.hasPendingLure) {
                                stringResource(R.string.social_chat_im_chip_pending_tp, LocaleFormatters.isolateBidi(visibleChipName))
                            } else {
                                visibleChipName
                            },
                            leadingContent = presenceDotContent,
                            badgeCount = imUnreadCount,
                            badgeContentDescription = imUnreadCd,
                            badgeTag = if (imUnreadCount > 0) "im_thread_chip_unread_${thread.peerId}" else null,
                            testTag = "im_thread_chip_${thread.peerId}",
                            // Close is a sibling outside the selectable segment so clicking close never switches tabs.
                            siblingAction = {
                                ThemedIconButton(
                                    onClick = { closeImThread(thread.peerId) },
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("im_thread_close_chip_${thread.peerId}"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Close,
                                        contentDescription = closeThreadCd,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            },
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.compactSpacing)
                        .testTag("im_thread_switcher_strip"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.compactSpacing),
                ) {
                    ThemedSegmentedSelector(
                        options = switcherOptions,
                        selectedValue = selectedSwitcherKey,
                        onSelect = { key ->
                            if (key != null && key.startsWith("conf:")) {
                                val confId = UUID.fromString(key.removePrefix("conf:"))
                                chatNavigationState.openConference(confId)
                            } else if (key != null && key.startsWith("im:")) {
                                val peerId = UUID.fromString(key.removePrefix("im:"))
                                val peerName = threads.firstOrNull { it.peerId == peerId }?.peerName.orEmpty()
                                openImThread(peerId, peerName)
                            }
                        },
                        scrollable = false,
                        wrapContentRows = true,
                        compact = true,
                        modifier = Modifier.weight(1f),
                    )
                    if (partitioned.overflow.isNotEmpty()) {
                        val overflowActions = partitioned.overflow.map { entryIndex ->
                            if (entryIndex < sortedConferences.size) {
                                val conf = sortedConferences[entryIndex]
                                val confUnreadCount = unreadConferences[conf.sessionId] ?: 0
                                val badgeLabel = formatBadgeCount(confUnreadCount)
                                val overflowLabel = if (badgeLabel != null) {
                                    "${LocaleFormatters.isolateBidi(conf.title)} ($badgeLabel)"
                                } else {
                                    conf.title
                                }
                                OverflowMenuAction(
                                    label = overflowLabel,
                                    icon = LinkpointIcons.Avatar.NearbyGroup,
                                    testTag = "conference_thread_overflow_${conf.sessionId}",
                                    onClick = { chatNavigationState.openConference(conf.sessionId) },
                                )
                            } else {
                                val thread = threads[entryIndex - sortedConferences.size]
                                val sessionKey = me?.let { Messages.imSessionId(it, thread.peerId) } ?: thread.peerId
                                val imUnreadCount = unreadIms[sessionKey] ?: 0
                                val visibleOverflowName = redactPeerDisplayName(
                                    name = thread.peerName,
                                    peerId = thread.peerId,
                                    selfId = me,
                                    hideNames = hideNames,
                                    residentFallback = residentFallback,
                                    canShowName = canShowNameFor,
                                )
                                val baseOverflowLabel = imThreadOverflowLabel(visibleOverflowName, thread.hasPendingLure)
                                val badgeLabel = formatBadgeCount(imUnreadCount)
                                val overflowLabel = if (badgeLabel != null) {
                                    "${LocaleFormatters.isolateBidi(baseOverflowLabel)} ($badgeLabel)"
                                } else {
                                    baseOverflowLabel
                                }
                                OverflowMenuAction(
                                    label = overflowLabel,
                                    testTag = "im_thread_overflow_${thread.peerId}",
                                    onClick = { openImThread(thread.peerId, thread.peerName) },
                                )
                            }
                        }
                        ThemedOverflowActionMenu(
                            actions = overflowActions,
                            contentDescription = stringResource(
                                R.string.chat_im_switcher_more_cd,
                                overflowActions.size,
                            ),
                            triggerTestTag = "im_thread_switcher_overflow_button",
                            menuTestTag = "im_thread_switcher_overflow_menu",
                        )
                    }
                }
            }
            ThemedHorizontalDivider()
        }

        if (activeConfId != null) {
            val activeConf = conferenceSessions[activeConfId]
            if (activeConf != null) {
                val confUnread = unreadConferences[activeConfId] ?: 0
                LaunchedEffect(activeConfId, confUnread) {
                    if (confUnread > 0) {
                        host.session.markConferenceRead(activeConfId)
                    }
                }
                PredictiveBackContentHost(
                    enabled = true,
                    onBack = { chatNavigationState.clearActiveImOrConference() },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) {
                    ConferenceConversationView(
                        host = host,
                        conference = activeConf,
                        entries = conferenceChat[activeConfId].orEmpty(),
                        mutedIds = mutedIds,
                        knownNames = knownNames,
                        onBack = { chatNavigationState.clearActiveConference() },
                        onLeave = {
                            host.session.leaveConferenceSession(activeConfId)
                            host.chatDrafts.clear(ChatDraftKey.Conference(activeConfId))
                            chatNavigationState.clearActiveConference()
                            chatNavigationState.clearTranscriptSearch(ChatConversationKey.Conference(activeConfId))
                            chatNavigationState.clearScrollAnchor(ChatConversationKey.Conference(activeConfId))
                        },
                        chatNavigationState = chatNavigationState,
                        onOpenFullLog = onOpenFullLog,
                        onSearchOlderLogs = onSearchOlderLogs?.let { handoff ->
                            { query -> handoff(ChatLogStore.CHANNEL_ALL, query) }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                return
            }
        }

        if (id == null) {
            if (endedConferenceId != null) {
                compactHeaderContent?.invoke()
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    LinkpointStateBlock(
                        message = stringResource(R.string.chat_conference_session_ended),
                        actionLabel = stringResource(R.string.chat_im_inbox_heading),
                        onAction = { endedConferenceId = null },
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("conference_session_ended_state"),
                    )
                }
                return
            }
            val hasTriageItems = triageState.bookmarks.isNotEmpty() ||
                triageState.activeSnoozes(System.currentTimeMillis()).isNotEmpty()
            if (threads.isEmpty() && sortedConferences.isEmpty() && conferenceInvites.isEmpty() && !hasTriageItems) {
                compactHeaderContent?.invoke()
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    LinkpointStateBlock(
                        message = stringResource(R.string.chat_im_empty_message),
                        actionLabel = stringResource(R.string.chat_im_new_message),
                        onAction = { showComposeSheet = true },
                        secondaryActionLabel = stringResource(R.string.tab_people),
                        onSecondaryAction = { host.requestAppNavigation(tab = "PEOPLE") },
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("im_empty_state"),
                    )
                }
                return
            }
            ChatImInboxSection(
                host = host,
                chatNavigationState = chatNavigationState,
                imInboxSearchQuery = imInboxSearchQuery,
                conferenceInvites = conferenceInvites,
                sortedConferences = sortedConferences,
                conferenceChat = conferenceChat,
                unreadConferences = unreadConferences,
                threads = threads,
                imsBySession = imsBySession,
                unreadIms = unreadIms,
                me = me,
                knownNames = knownNames,
                friends = friends,
                mutedIds = mutedIds,
                hideNames = hideNames,
                residentFallback = residentFallback,
                onComposeNewMessage = { showComposeSheet = true },
                onOpenImThread = ::openImThread,
                onCloseImThread = ::closeImThread,
                compactHeaderContent = compactHeaderContent,
                canShowName = canShowNameFor,
                triageSnapshot = triageState,
                selectedFilter = chatNavState.imInboxFilter,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
            return
        }

        val imDraftKey = ChatDraftKey.Im(id)
        var imError by remember(id) { mutableStateOf<String?>(null) }
        val queueFullMsg = stringResource(R.string.chat_queue_full_error)
        val imSearchState = rememberPersistedTranscriptSearchState(chatNavigationState, ChatConversationKey.Im(id))
        val persistedImList = rememberPersistedChatListState(chatNavigationState, ChatConversationKey.Im(id))
        val imListState = persistedImList.listState
        PredictiveBackContentHost(
            enabled = true,
            onBack = { chatNavigationState.clearActiveImOrConference() },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .transcriptSearchKeyShortcuts(
                        isOpen = imSearchState.isOpen,
                        onOpen = { imSearchState.open() },
                        onClose = { imSearchState.close() },
                    ),
            ) {
                val sid = me?.let { app.linkpoint.core.net.Messages.imSessionId(it, id) }
                val imSessionKey = sid ?: id
                val lines = imsBySession[imSessionKey].orEmpty()
                val imAiThreadKey = app.linkpoint.viewer.chat.ChatIntelligenceController.imThreadKey(id.toString())
                ImUnreadCaptureEffect(host, imSessionKey, id, openName, unreadIms[imSessionKey] ?: 0, lines)
                val peerLures = remember(offers, resolvedLures, id, openName) {
                    matchTranscriptLuresForPeer(offers, resolvedLures, id, openName)
                }
                val typingPeers by host.session.typingPeers.collectAsStateWithLifecycle()
                val peerIsTyping = id in typingPeers
                val blocked = id in mutedIds
                val imConversationId = ChatTranslationController.imConversationId(id.toString())
                val autoThreadIds by host.chatTranslationAutoThreadIds.collectAsStateWithLifecycle()
                val imAutoTranslate = imConversationId in autoThreadIds
                val targetLang by host.chatTranslationTargetLanguage.collectAsStateWithLifecycle()
                val translationStates by host.chatTranslationController.messageStates.collectAsStateWithLifecycle()
                val detectedLanguages by host.chatTranslationController.conversationDetectedLanguages.collectAsStateWithLifecycle()
                val detectedSourceLang = detectedLanguages[imConversationId]
                LaunchedEffect(imAutoTranslate, lines, targetLang, imConversationId) {
                    if (imAutoTranslate) {
                        for (entry in lines.takeLast(30)) {
                            host.chatTranslationController.autoTranslateIncoming(
                                conversationId = imConversationId,
                                messageId = entry.id,
                                rawText = AccessibleControlsDefaults.formatChatBodyText(entry),
                                isOutgoing = entry.outgoing,
                                isSystemMessage = entry.kind == ChatKind.SYSTEM,
                            )
                        }
                    }
                }
                LaunchedEffect(isConnected) {
                    if (isConnected && imError == disconnectedMsg) {
                        imError = null
                    }
                }
                val imCallController = rememberChatVoiceCallController(
                    host = host,
                    scopeKey = "im:$id",
                    sessionId = sid,
                    label = openName,
                    isGroupCall = false,
                    targetAgentId = id,
                )
                var imShareFeedback by remember(id) { mutableStateOf<AsyncActionFeedback>(AsyncActionFeedback.Idle) }
                val shareFeedbackEvent by host.inventoryShareFeedback.collectAsStateWithLifecycle()
                var lastShareFeedbackSeq by remember(id) { mutableLongStateOf(shareFeedbackEvent?.seq ?: 0L) }
                LaunchedEffect(shareFeedbackEvent, id) {
                    val fb = shareFeedbackEvent
                    if (fb != null && fb.recipientId == id && fb.seq > lastShareFeedbackSeq) {
                        lastShareFeedbackSeq = fb.seq
                        imShareFeedback = if (fb.isError) {
                            AsyncActionFeedback.Error(fb.message)
                        } else {
                            AsyncActionFeedback.Success(fb.message)
                        }
                    }
                }
                val visibleOpenName = redactPeerDisplayName(
                    name = openName,
                    peerId = id,
                    selfId = me,
                    hideNames = hideNames,
                    residentFallback = residentFallback,
                    canShowName = canShowNameFor,
                )
                val ledgerEntries by rememberHydratedLindenLedgerEntries(host.lindenLedger)
                val peerNameForLedger = openName.ifBlank { knownNames[id] ?: friendsById[id]?.name.orEmpty() }
                val peerIncomingPayments = remember(ledgerEntries, id, peerNameForLedger) {
                    MerchantImContextLogic.filterIncomingPeerPayments(
                        ledgerEntries = ledgerEntries,
                        peerId = id,
                        peerName = peerNameForLedger,
                    )
                }
                val hasMerchantContext = id != me && id != Messages.NULL_UUID && peerIncomingPayments.isNotEmpty()
                val matchedListingFolderIdsRef = remember(id) { MatchedListingFolderIdsRef() }
                var showEscalateConferenceSheet by rememberSaveable(id) { mutableStateOf(false) }
                ImThreadHeaderAndBanners(
                    host = host,
                    id = id,
                    me = me,
                    sid = sid,
                    openName = openName,
                    visibleOpenName = visibleOpenName,
                    peerOnline = resolveImPeerOnline(id, friendsById, nearby),
                    blocked = blocked,
                    isConnected = isConnected,
                    imAiThreadKey = imAiThreadKey,
                    imConversationId = imConversationId,
                    imAutoTranslate = imAutoTranslate,
                    detectedSourceLang = detectedSourceLang,
                    targetLang = targetLang,
                    disconnectedMsg = disconnectedMsg,
                    imCallController = imCallController,
                    isSearchOpen = imSearchState.isOpen,
                    onToggleSearch = { imSearchState.toggle() },
                    imShareFeedback = imShareFeedback,
                    onDismissShareFeedback = { imShareFeedback = AsyncActionFeedback.Idle },
                    onBack = { chatNavigationState.clearActiveImPeer() },
                    onOpenFullLog = onOpenFullLog,
                    onCloseThread = { closeImThread(id) },
                    onImError = { imError = it },
                    onAddToConference = { showEscalateConferenceSheet = true },
                )
                if (hasMerchantContext) {
                    ImMerchantContextSection(
                        host = host,
                        peerId = id,
                        openName = openName,
                        isConnected = isConnected,
                        peerIncomingPayments = peerIncomingPayments,
                        onMatchedListingFolderIdsChanged = { matchedListingFolderIdsRef.value = it },
                    )
                }
                val serverDmSyncEnabled by host.serverDmHistorySyncEnabled.collectAsStateWithLifecycle()
                val savedLandmarks by host.recentTeleportLocations.collectAsStateWithLifecycle()
                val mapBlocks by host.session.mapBlocks.collectAsStateWithLifecycle()
                val mapServerUrl by host.session.mapServerUrl.collectAsStateWithLifecycle()
                val serverDmHasMore by host.session.serverDmHasMore.collectAsStateWithLifecycle()
                val serverDmLoadingPeers by host.session.serverDmLoadingPeers.collectAsStateWithLifecycle()
                val peerNameForRlva = openName.ifBlank {
                    knownNames[id] ?: friendsById[id]?.name.orEmpty()
                }.takeIf { it.isNotBlank() }
                val peerBlockedByRlvaRecvim = remember(rlvaEnabled, rlvaRestrictions, id, peerNameForRlva) {
                    rlvaEnabled && !RlvaImGate.canReceiveIm(host.session.rlva, id, peerNameForRlva)
                }
                val hasMoreServerHistory = serverDmSyncEnabled && !peerBlockedByRlvaRecvim && (serverDmHasMore[id] == true)
                val loadingServerHistory = !peerBlockedByRlvaRecvim && (id in serverDmLoadingPeers)
                LaunchedEffect(id, isConnected, serverDmSyncEnabled, peerBlockedByRlvaRecvim) {
                    if (isConnected && serverDmSyncEnabled && !peerBlockedByRlvaRecvim) {
                        host.session.ensureServerDmThreadLoaded(id)
                    }
                }
                if (hasMoreServerHistory || loadingServerHistory) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = 2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        ThemedButton(
                            onClick = { host.session.requestOlderServerDmPage(id) },
                            enabled = isConnected && !loadingServerHistory,
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("im_load_older_history_button"),
                        ) {
                            Text(
                                text = if (loadingServerHistory) {
                                    stringResource(R.string.social_chat_loading_older_messages)
                                } else {
                                    stringResource(R.string.social_chat_load_older_messages)
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                softWrap = false,
                            )
                        }
                    }
                }
                val queuedMessages by host.outboundChatQueue.pendingMessages.collectAsStateWithLifecycle()
                val peerQueued = remember(queuedMessages, id) {
                    queuedMessages.filter { (it.target as? OutboundChatTarget.PrivateIm)?.peerId == id }
                }
                val keywordAlertConfig by host.keywordAlertConfig.collectAsStateWithLifecycle()
                val keywordMatcher = remember(keywordAlertConfig, host.session.selfName) {
                    KeywordAlertMatcher.compile(keywordAlertConfig, host.session.selfName)
                }
                val keywordAlertStyle = resolveKeywordAlertStyle(keywordAlertConfig.highlightStyle)
                ChatThreadDigestHeader(host = host, threadKey = imAiThreadKey)
                val transcriptMessages = remember(lines, chatAnnounceLabels, hideNames, canShowNameFor, residentFallback, me) {
                    lines.map {
                        it.toTranscriptMessage(
                            hideNames = hideNames,
                            localizedFallback = residentFallback,
                            selfId = me,
                            labels = chatAnnounceLabels,
                            canShowName = canShowNameFor,
                        )
                    }
                }
                val imSearchMatches = rememberTranscriptSearchMatchesForMessages(
                    messages = transcriptMessages,
                    translationStates = translationStates,
                    mutedIds = mutedIds,
                    resolveContactSet = { senderId, isBlocked -> host.resolveContactSet(senderId, isBlocked) },
                    searchState = imSearchState,
                    listState = imListState,
                )
                val activeImSearchMatch = imSearchMatches.getOrNull(imSearchState.activeMatchIndex)
                InlineTranscriptSearchBar(
                    visible = imSearchState.isOpen,
                    query = imSearchState.query,
                    onQueryChange = imSearchState::updateQuery,
                    activeMatchIndex = imSearchState.activeMatchIndex,
                    totalMatches = imSearchMatches.size,
                    onPrevious = { imSearchState.previousMatch(imSearchMatches.size) },
                    onNext = { imSearchState.nextMatch(imSearchMatches.size) },
                    onClose = { imSearchState.close() },
                    worldInput = host.worldInput,
                    testTagPrefix = "im",
                    showSearchOlderLogs = chatLogsEnabled && onSearchOlderLogs != null,
                    onSearchOlderLogs = onSearchOlderLogs?.let { handoff ->
                        { handoff("im_${sid ?: id}", imSearchState.query) }
                    },
                )
                val imChatDisplay = rememberChatDisplayPrefs(host)
                val imFriendIds = rememberFriendIds(host)
                TranscriptList(
                    messages = transcriptMessages,
                    emptyMessage = stringResource(R.string.social_chat_transcript_empty),
                    clipboardLabel = stringResource(R.string.chat_link_clipboard_message_label),
                    rowTestTagPrefix = "chat_message_row_",
                    modifier = Modifier.weight(1f),
                    chatFontSize = imChatDisplay.chatFontSize,
                    showChatTimestamps = imChatDisplay.showChatTimestamps,
                    showChatTimestampSeconds = imChatDisplay.showChatTimestampSeconds,
                    clockDisplayMode = imChatDisplay.clockDisplayMode,
                    chatTextColors = imChatDisplay.chatTextColors,
                    friendIds = imFriendIds,
                    conversationKey = id,
                    listState = imListState,
                    initialAtBottom = persistedImList.initialAtBottom,
                    searchQuery = if (imSearchState.isOpen) imSearchState.query else "",
                    activeSearchMatch = activeImSearchMatch,
                    searchPausedAutoScroll = imSearchState.isOpen,
                    selfId = me,
                    mutedIds = mutedIds,
                    lures = peerLures,
                    queuedMessages = peerQueued,
                    onCancelQueued = { val _ = host.cancelQueuedChatMessage(it) },
                    onClipToEvidenceLocker = { clipImMessageToEvidenceLocker(host, it) },
                    keywordMatcher = keywordMatcher,
                    keywordScope = KeywordAlertScope.PRIVATE_IM,
                    keywordHighlightColor = keywordAlertStyle.spanForeground,
                    keywordAlertStyle = keywordAlertStyle,
                    onAcceptLure = { lure ->
                        val _ = runConnectedSessionAction(host.session, disconnectedMsg, { imError = it }) {
                            host.session.acceptOffer(lure)
                        }
                    },
                    onDeclineLure = { lure ->
                        val _ = runConnectedSessionAction(
                            session = host.session,
                            disconnectedMessage = disconnectedMsg,
                            onDisconnected = { imError = it },
                        ) {
                            host.session.declineOffer(lure)
                        }
                    },
                    onToggleBlock = { senderId, senderName, isObject, currentlyMuted ->
                        val _ = runConnectedSessionAction(
                            session = host.session,
                            disconnectedMessage = disconnectedMsg,
                            onDisconnected = { imError = it },
                        ) {
                            if (currentlyMuted) {
                                host.session.unmuteEntity(senderId, senderName)
                            } else {
                                host.session.muteEntity(senderId, senderName, isObject = isObject)
                            }
                        }
                    },
                    onOpenProfile = { senderId, senderName -> host.openProfile(senderId, senderName) },
                    onTeleportLandmark = { dest ->
                        host.teleportToLocation(dest.region, dest.x.toFloat(), dest.y.toFloat(), dest.z.toFloat())
                    },
                    onViewLandmarkOnMap = host::openLocationOnMap,
                    onSaveLandmark = host::saveLandmarkDestination,
                    isConnected = isConnected,
                    savedLandmarks = savedLandmarks,
                    mapBlocks = mapBlocks,
                    mapServerUrl = mapServerUrl,
                    mapTileLoader = host.mapTileLoader,
                    resolveContactSet = { id, isBlocked -> host.resolveContactSet(id, isBlocked) },
                    onLinkClick = { uri, sender -> host.handleViewerUri(uri, sourceLabel = sender) },
                    resolveAgentName = { agentId ->
                        if (agentId == me || canShowNameFor(agentId)) {
                            host.session.knownName(agentId)
                        } else {
                            null
                        }
                    },
                    resolveGroupName = { gid -> host.session.groups.value.firstOrNull { it.id == gid }?.name },
                    onOpenFullLog = onOpenFullLog,
                    translationStates = translationStates,
                    onTranslateMessage = { msgId, body ->
                        host.chatTranslationController.translateMessage(
                            messageId = msgId,
                            rawText = body,
                            conversationId = imConversationId,
                        )
                    },
                    onToggleOriginal = { msgId -> host.chatTranslationController.toggleShowOriginal(msgId) },
                    isMessageBookmarked = { msg -> isImMessageBookmarked(id, msg, triageState.bookmarks) },
                    onToggleBookmark = { target ->
                        toggleImMessageBookmark(host, id, openName, peerNameForLedger, imResidentFallback, target)
                    },
                )
                if (peerIsTyping) ImPeerTypingIndicator(visibleOpenName = visibleOpenName)
                ImChatComposerSection(
                    host = host,
                    id = id,
                    me = me,
                    openName = openName,
                    visibleOpenName = visibleOpenName,
                    lines = lines,
                    blocked = blocked,
                    imDraftKey = imDraftKey,
                    isConnected = isConnected,
                    detectedSourceLang = detectedSourceLang,
                    targetLang = targetLang,
                    disconnectedMsg = disconnectedMsg,
                    queueFullMsg = queueFullMsg,
                    imError = imError,
                    onImErrorChange = { imError = it },
                    latestIncomingPayment = peerIncomingPayments.firstOrNull(),
                    matchedListingFolderIdsProvider = {
                        if (hasMerchantContext) matchedListingFolderIdsRef.value else emptyList()
                    },
                )
                if (showEscalateConferenceSheet) {
                    ImEscalateConferenceSheetHost(
                        host = host,
                        id = id,
                        visibleOpenName = visibleOpenName,
                        isConnected = isConnected,
                        disconnectedMsg = disconnectedMsg,
                        onDismiss = { showEscalateConferenceSheet = false },
                        onConferenceStarted = { newConfId ->
                            endedConferenceId = null
                            chatNavigationState.openConference(newConfId)
                        },
                        onShareFeedback = { imShareFeedback = it },
                    )
                }
            }
        }
    }
}

@Composable
private fun ImThreadHeaderAndBanners(
    host: ViewerHost,
    id: UUID,
    me: UUID?,
    sid: UUID?,
    openName: String,
    visibleOpenName: String,
    peerOnline: Boolean?,
    blocked: Boolean,
    isConnected: Boolean,
    imAiThreadKey: String,
    imConversationId: String,
    imAutoTranslate: Boolean,
    detectedSourceLang: String?,
    targetLang: String,
    disconnectedMsg: String,
    imCallController: ChatVoiceCallController,
    isSearchOpen: Boolean,
    onToggleSearch: () -> Unit,
    imShareFeedback: AsyncActionFeedback,
    onDismissShareFeedback: () -> Unit,
    onBack: () -> Unit,
    onOpenFullLog: (() -> Unit)?,
    onCloseThread: () -> Unit,
    onImError: (String) -> Unit,
    onAddToConference: () -> Unit,
) {
    var showImOverflowMenu by remember(id) { mutableStateOf(false) }
    val shellHeaderController = LocalShellSubscreenHeaderController.current
    val inSplitCockpitPane = LocalInSplitCockpitPane.current
    val hostHeaderInShell = shellHeaderController != null && !inSplitCockpitPane
    val imContactSetState by host.contactSetState.collectAsStateWithLifecycle()
    val imKnownNames by host.session.knownNames.collectAsStateWithLifecycle()
    val resolvedContact = remember(imContactSetState, id, blocked) {
        ContactSets.resolve(imContactSetState, id, isBlocked = blocked)
    }
    val imNotePreview = remember(resolvedContact.privateNote) {
        resolvedContact.privateNote?.trim()?.replace('\n', ' ')?.takeIf { it.isNotEmpty() }
    }
    val offlineStatusLabel = if (peerOnline == false && !blocked) {
        stringResource(R.string.presence_status_offline)
    } else {
        null
    }
    val imHeaderSubtitle = remember(offlineStatusLabel, imNotePreview) {
        listOfNotNull(offlineStatusLabel, imNotePreview).joinToString(" · ").takeIf { it.isNotEmpty() }
    }
    var dismissedOfflineBannerPeerIds by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val peerIdKey = id.toString()
    val offlineBannerDismissed = peerIdKey in dismissedOfflineBannerPeerIds
    LaunchedEffect(peerIdKey, peerOnline) {
        if (peerOnline == true && peerIdKey in dismissedOfflineBannerPeerIds) {
            dismissedOfflineBannerPeerIds = dismissedOfflineBannerPeerIds - peerIdKey
        }
    }
    val imBackCd = stringResource(R.string.chat_action_back_cd)
    val imMoreCd = stringResource(R.string.tab_more)
    val imVoiceCallLabel = stringResource(R.string.social_voice_start_call_cd, LocaleFormatters.isolateBidi(visibleOpenName))
    val imOpenProfileLabel = stringResource(R.string.chat_open_profile_cd)
    val currentOnBack by rememberUpdatedState(onBack)
    val currentOnToggleSearch by rememberUpdatedState(onToggleSearch)
    val currentOnOpenFullLog by rememberUpdatedState(onOpenFullLog)
    val currentOnCloseThread by rememberUpdatedState(onCloseThread)
    val currentOnImError by rememberUpdatedState(onImError)
    val currentOnAddToConference by rememberUpdatedState(onAddToConference)
    val currentImCallController by rememberUpdatedState(imCallController)
    val imSecondaryHeaderActions = buildList {
        if (id != me && sid != null) {
            add(
                AdaptiveActionItem(
                    label = imVoiceCallLabel,
                    icon = LinkpointIcons.Comms.VoiceCall,
                    enabled = !imCallController.isBusy,
                    onClick = imCallController.requestAndStart,
                    testTag = "im_voice_call_button",
                    inlineContent = {
                        ChatVoiceCallIconButton(
                            controller = imCallController,
                            label = visibleOpenName,
                            testTag = "im_voice_call_button",
                        )
                    },
                ),
            )
        }
        add(
            AdaptiveActionItem(
                label = imOpenProfileLabel,
                icon = LinkpointIcons.Avatar.Profile,
                onClick = { host.openProfile(id, openName) },
                testTag = "im_open_profile_button",
            ),
        )
    }
    DisposableEffect(
        shellHeaderController,
        hostHeaderInShell,
        id,
        me,
        sid,
        openName,
        visibleOpenName,
        imHeaderSubtitle,
        resolvedContact,
        imContactSetState,
        imKnownNames,
        blocked,
        isConnected,
        isSearchOpen,
        imAutoTranslate,
        detectedSourceLang,
        targetLang,
        imAiThreadKey,
        imConversationId,
        imCallController.isBusy,
        imVoiceCallLabel,
        imOpenProfileLabel,
        imBackCd,
        imMoreCd,
        disconnectedMsg,
    ) {
        if (hostHeaderInShell) {
            shellHeaderController.set(
                "chat_im",
                ShellSubscreenHeader(
                    title = visibleOpenName,
                    subtitle = imHeaderSubtitle,
                    onBack = { currentOnBack() },
                    backContentDescription = imBackCd,
                    backButtonTestTag = "im_header_back_button",
                    extraActions = {
                        if (resolvedContact.hasLinkedAlts) {
                            LinkedAltBadge(
                                residentId = id,
                                resolved = resolvedContact,
                                contactSetState = imContactSetState,
                                knownNames = imKnownNames,
                            )
                        }
                        TranscriptSearchHeaderButton(
                            isOpen = isSearchOpen,
                            onClick = { currentOnToggleSearch() },
                            testTag = "im_search_button",
                        )
                        Box {
                            ThemedIconButton(
                                onClick = { showImOverflowMenu = true },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("im_header_more_button"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.MoreVertical,
                                    contentDescription = imMoreCd,
                                )
                            }
                            ThemedDropdownMenu(
                                expanded = showImOverflowMenu,
                                onDismissRequest = { showImOverflowMenu = false },
                                modifier = Modifier.testTag("im_header_more_menu"),
                            ) {
                                if (id != me && sid != null) {
                                    ThemedDropdownMenuItem(
                                        text = { Text(imVoiceCallLabel) },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = LinkpointIcons.Comms.VoiceCall,
                                                contentDescription = null,
                                            )
                                        },
                                        enabled = !currentImCallController.isBusy,
                                        onClick = {
                                            showImOverflowMenu = false
                                            currentImCallController.requestAndStart()
                                        },
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("im_voice_call_button"),
                                    )
                                }
                                ThemedDropdownMenuItem(
                                    text = { Text(imOpenProfileLabel) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = LinkpointIcons.Avatar.Profile,
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        showImOverflowMenu = false
                                        host.openProfile(id, openName)
                                    },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("im_open_profile_button"),
                                )
                                ImHeaderOverflowMenuItems(
                                    host = host,
                                    imAiThreadKey = imAiThreadKey,
                                    onDismiss = { showImOverflowMenu = false },
                                    imAutoTranslate = imAutoTranslate,
                                    detectedSourceLang = detectedSourceLang,
                                    targetLang = targetLang,
                                    onToggleAutoTranslate = { host.toggleChatTranslationThreadAuto(imConversationId) },
                                    onOpenFullLog = currentOnOpenFullLog,
                                    openName = openName,
                                    onCloseThread = { currentOnCloseThread() },
                                    showBlockAction = id != me,
                                    isConnected = isConnected,
                                    blocked = blocked,
                                    onToggleBlock = {
                                        val _ = runConnectedSessionAction(
                                            session = host.session,
                                            disconnectedMessage = disconnectedMsg,
                                            onDisconnected = { currentOnImError(it) },
                                        ) {
                                            if (blocked) {
                                                host.session.unmuteEntity(id, openName)
                                            } else {
                                                host.session.muteEntity(id, openName, isObject = false)
                                            }
                                        }
                                    },
                                    showAddToConference = id != me && isConnected,
                                    onAddToConference = { currentOnAddToConference() },
                                )
                            }
                        }
                    },
                ),
            )
        } else {
            shellHeaderController?.set("chat_im", null)
        }
        onDispose {
            shellHeaderController?.set("chat_im", null)
        }
    }
    if (!hostHeaderInShell) {
        ResponsiveReadingChromeContainer {
            AdaptiveHeaderActionBar(
                modifier = Modifier.testTag("im_thread_header"),
                contentPadding = PaddingValues(end = LocalLinkpointDensity.current.textButtonHorizontalPadding),
                horizontalSpacing = 2.dp,
                applyHeaderChrome = true,
                leadingAction = {
                    ThemedIconButton(
                        onClick = onBack,
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(LinkpointIcons.Nav.Back, imBackCd)
                    }
                },
                title = {
                    ImHeaderTitleWithContactContext(
                        peerId = id,
                        displayName = visibleOpenName,
                        contactSetState = imContactSetState,
                        knownNames = imKnownNames,
                        blocked = blocked,
                        peerOnline = peerOnline,
                    )
                },
                primaryAction = AdaptiveActionItem(
                    label = stringResource(R.string.chat_inline_search_open_cd),
                    onClick = onToggleSearch,
                    testTag = "im_search_button",
                    inlineContent = {
                        TranscriptSearchHeaderButton(
                            isOpen = isSearchOpen,
                            onClick = onToggleSearch,
                            testTag = "im_search_button",
                        )
                    },
                ),
                secondaryActions = imSecondaryHeaderActions,
                overflowExpanded = showImOverflowMenu,
                onOverflowExpandedChange = { showImOverflowMenu = it },
                overflowButtonTestTag = "im_header_more_button",
                overflowMenuTestTag = "im_header_more_menu",
                alwaysOverflowActions = { dismiss ->
                    ImHeaderOverflowMenuItems(
                        host = host,
                        imAiThreadKey = imAiThreadKey,
                        onDismiss = dismiss,
                        imAutoTranslate = imAutoTranslate,
                        detectedSourceLang = detectedSourceLang,
                        targetLang = targetLang,
                        onToggleAutoTranslate = { host.toggleChatTranslationThreadAuto(imConversationId) },
                        onOpenFullLog = onOpenFullLog,
                        openName = openName,
                        onCloseThread = onCloseThread,
                        showBlockAction = id != me,
                        isConnected = isConnected,
                        blocked = blocked,
                        onToggleBlock = {
                            val _ = runConnectedSessionAction(
                                session = host.session,
                                disconnectedMessage = disconnectedMsg,
                                onDisconnected = onImError,
                            ) {
                                if (blocked) {
                                    host.session.unmuteEntity(id, openName)
                                } else {
                                    host.session.muteEntity(id, openName, isObject = false)
                                }
                            }
                        },
                        showAddToConference = id != me && isConnected,
                        onAddToConference = onAddToConference,
                    )
                },
            )
        }
    }
    ChatVoiceCallFeedbackBanner(
        controller = imCallController,
        canRetry = sid != null,
        testTag = "im_voice_call_feedback_banner",
    )
    ResponsiveReadingChromeContainer {
        LinkpointInlineStatusBanner(
            feedback = imShareFeedback,
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.microSpacing),
            onDismiss = onDismissShareFeedback,
            testTag = "im_share_feedback_banner",
        )
    }
    if (peerOnline == false && !blocked && id != me && id != Messages.NULL_UUID && !offlineBannerDismissed) {
        ImOfflineRecipientBanner(
            visibleOpenName = visibleOpenName,
            onDismiss = {
                if (peerIdKey !in dismissedOfflineBannerPeerIds) {
                    dismissedOfflineBannerPeerIds = dismissedOfflineBannerPeerIds + peerIdKey
                }
            },
        )
    }
}

@Composable
private fun ImOfflineRecipientBanner(
    visibleOpenName: String,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointDensity.current
    val bannerMessage = stringResource(
        R.string.im_offline_recipient_banner,
        LocaleFormatters.isolateBidi(visibleOpenName),
    )
    ResponsiveReadingChromeContainer {
        ThemedCard(
            accentBarColor = cs.primary,
            contentPadding = PaddingValues(
                horizontal = densityTokens.cardPadding,
                vertical = densityTokens.compactSpacing,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = densityTokens.screenPadding,
                    vertical = densityTokens.microSpacing,
                )
                .linkpointPoliteStatus(mergeDescendants = false)
                .testTag("im_offline_recipient_banner"),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Status.Info,
                    contentDescription = null,
                    tint = cs.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = bannerMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                ThemedButton(
                    onClick = onDismiss,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("im_offline_recipient_banner_dismiss"),
                ) {
                    Text(
                        text = stringResource(UiComponentsR.string.quick_reply_dismiss),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun ImEscalateConferenceSheetHost(
    host: ViewerHost,
    id: UUID,
    visibleOpenName: String,
    isConnected: Boolean,
    disconnectedMsg: String,
    onDismiss: () -> Unit,
    onConferenceStarted: (UUID) -> Unit,
    onShareFeedback: (AsyncActionFeedback) -> Unit,
) {
    val escalateStartFailedMsg = stringResource(R.string.chat_conference_escalate_start_failed)
    val escalatePeerLabel = LocaleFormatters.isolateBidi(visibleOpenName)
    val startActionZero = stringResource(R.string.chat_conference_start_action)
    val escalateContext = LocalContext.current
    ConferenceParticipantPickerSheet(
        host = host,
        isConnected = isConnected,
        title = stringResource(R.string.chat_conference_add_to_conference),
        subtitle = stringResource(R.string.chat_conference_escalate_subtitle, escalatePeerLabel),
        infoNote = stringResource(R.string.chat_conference_escalate_note, escalatePeerLabel),
        confirmLabel = { count ->
            if (count <= 0) {
                startActionZero
            } else {
                escalateContext.getString(R.string.chat_conference_start_action_count, count)
            }
        },
        excludedIds = setOf(id),
        onDismiss = onDismiss,
        onConfirm = { selectedIds ->
            onDismiss()
            var createdConfId: UUID? = null
            val ran = runConnectedSessionAction(
                session = host.session,
                disconnectedMessage = disconnectedMsg,
                onDisconnected = {
                    onShareFeedback(AsyncActionFeedback.Error(it))
                },
            ) {
                createdConfId = host.session.startConferenceSession(listOf(id) + selectedIds)
            }
            if (ran) {
                val newConfId = createdConfId
                if (newConfId != null) {
                    onConferenceStarted(newConfId)
                } else {
                    onShareFeedback(AsyncActionFeedback.Error(escalateStartFailedMsg))
                }
            }
        },
    )
}

private class MatchedListingFolderIdsRef(
    var value: List<UUID> = emptyList(),
)

/**
 * Isolated merchant buyer context subscriber mounted only when the active 1:1 IM peer has
 * verified incoming payments. Collecting inventory (projected to the Marketplace Listings subtree)
 * and SLM listings here prevents unrelated inventory updates from recomposing the IM header,
 * message list, or composer, and avoids subscribing altogether for non-buyer IM threads.
 */
@Composable
private fun ImMerchantContextSection(
    host: ViewerHost,
    peerId: UUID,
    openName: String,
    isConnected: Boolean,
    peerIncomingPayments: List<PaymentNotice>,
    onMatchedListingFolderIdsChanged: (List<UUID>) -> Unit,
) {
    val initialSubtreeKey = remember(host.session) {
        MerchantImContextLogic.marketplaceInventorySubtreeKey(host.session.inventory.value)
    }
    val marketplaceSubtreeKey by remember(host.session) {
        host.session.inventory
            .map { inv -> MerchantImContextLogic.marketplaceInventorySubtreeKey(inv) }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = initialSubtreeKey)
    val marketplaceState by host.session.marketplaceListings.collectAsStateWithLifecycle()
    val marketplaceListingRows = remember(marketplaceSubtreeKey, marketplaceState.listings) {
        MarketplaceListingsLogic.buildMarketplaceListingRows(
            state = host.session.inventory.value,
            slmListings = marketplaceState.listings,
        )
    }
    val matchedPurchases = remember(peerIncomingPayments, marketplaceListingRows) {
        MerchantImContextLogic.matchBuyerPurchases(
            incomingPayments = peerIncomingPayments,
            listingRows = marketplaceListingRows,
        )
    }
    val matchedListingFolderIds = remember(matchedPurchases) {
        MerchantImContextLogic.collectMatchedFolderIds(matchedPurchases)
    }
    SideEffect {
        onMatchedListingFolderIdsChanged(matchedListingFolderIds)
    }
    DisposableEffect(Unit) {
        onDispose { onMatchedListingFolderIdsChanged(emptyList()) }
    }
    ImMerchantContextBar(
        peerId = peerId,
        purchases = matchedPurchases,
        isConnected = isConnected,
        onRedeliver = { purchase ->
            host.openInventorySharePicker(
                recipientId = peerId,
                recipientName = openName,
                initialFolderId = purchase.redeliveryFolderId,
                matchedListingFolderIds = matchedListingFolderIds,
            )
        },
    )
}

@Composable
private fun ImChatComposerSection(
    host: ViewerHost,
    id: UUID,
    me: UUID?,
    openName: String,
    visibleOpenName: String,
    lines: List<ChatEntry>,
    blocked: Boolean,
    imDraftKey: ChatDraftKey.Im,
    isConnected: Boolean,
    detectedSourceLang: String?,
    targetLang: String,
    disconnectedMsg: String,
    queueFullMsg: String,
    imError: String?,
    onImErrorChange: (String?) -> Unit,
    latestIncomingPayment: PaymentNotice? = null,
    matchedListingFolderIdsProvider: () -> List<UUID> = { emptyList() },
) {
    val text by remember(host, imDraftKey) {
        host.chatDrafts.draftFlow(imDraftKey)
    }.collectAsStateWithLifecycle()
    DisposableEffect(host.merchantReplyTemplates) {
        host.merchantReplyTemplates.onPanelOpened()
        onDispose { host.merchantReplyTemplates.onPanelClosed() }
    }
    val replyTemplates by host.merchantReplyTemplates.templates.collectAsStateWithLifecycle()
    var replyTemplatesStripExpanded by rememberSaveable(id) { mutableStateOf(false) }
    var showTemplateManagerSheet by rememberSaveable(id) { mutableStateOf(false) }
    val templateBuyerFallback = stringResource(R.string.notif_fallback_resident)
    val templateItemFallback = stringResource(R.string.im_merchant_template_item_fallback)
    val templateAmountFallback = stringResource(R.string.im_merchant_template_amount_fallback)
    var replyTranslateEnabled by rememberSaveable(id) { mutableStateOf(false) }
    var replyLanguageCode by rememberSaveable(id) {
        mutableStateOf(detectedSourceLang ?: if (targetLang == "es") "en" else "es")
    }
    var showReplyLanguagePicker by rememberSaveable(id) { mutableStateOf(false) }
    LaunchedEffect(detectedSourceLang) {
        if (!replyTranslateEnabled && !detectedSourceLang.isNullOrBlank() && detectedSourceLang != targetLang) {
            replyLanguageCode = detectedSourceLang
        }
    }
    val outgoingPreview = rememberOutgoingTranslationPreview(
        host = host,
        enabled = replyTranslateEnabled,
        draftText = text,
        replyLanguageCode = replyLanguageCode,
        isLocalChat = false,
    )
    var inputFocused by remember(id) { mutableStateOf(false) }
    LaunchedEffect(id, text, inputFocused) {
        if (inputFocused && text.isNotBlank()) {
            host.session.setImTyping(id, true)
            delay(TYPING_IDLE_TIMEOUT_MS)
            host.session.setImTyping(id, false)
        } else {
            host.session.setImTyping(id, false)
        }
    }
    DisposableEffect(host, id) {
        onDispose {
            host.session.setImTyping(id, false)
        }
    }
    if (showReplyLanguagePicker) {
        TranslationTargetLanguageSheet(
            selectedCode = replyLanguageCode,
            onSelect = { code ->
                replyLanguageCode = code
                showReplyLanguagePicker = false
            },
            onDismiss = { showReplyLanguagePicker = false },
        )
    }
    val rlvaImRestrictedMsg = stringResource(R.string.core_notice_rlva_im_restricted)
    Composer(
        host = host,
        text = text,
        onText = {
            host.chatDrafts.setDraft(imDraftKey, it)
            if (imError != null) onImErrorChange(null)
        },
        hint = stringResource(R.string.chat_message_hint, LocaleFormatters.isolateBidi(visibleOpenName)),
        errorMessage = imError,
        onFocusChange = { focused ->
            inputFocused = focused
        },
        dictationKey = imDraftKey,
        canAutoSend = isConnected || host.canQueueOutboundChat(),
        onDictationError = onImErrorChange,
        leadingOverflowActions = if (id != me && id != Messages.NULL_UUID) {
            listOf(
                AdaptiveActionItem(
                    label = stringResource(
                        R.string.inventory_share_picker_open_cd,
                        LocaleFormatters.isolateBidi(visibleOpenName),
                    ),
                    icon = LinkpointIcons.Action.Share,
                    enabled = isConnected,
                    onClick = {
                        host.openInventorySharePicker(
                            recipientId = id,
                            recipientName = openName,
                            matchedListingFolderIds = matchedListingFolderIdsProvider(),
                        )
                    },
                    testTag = "im_share_inventory_button",
                ),
            )
        } else {
            emptyList()
        },
        leadingControl = if (id != me && id != Messages.NULL_UUID) {
            {
                ThemedIconButton(
                    enabled = isConnected,
                    onClick = {
                        host.openInventorySharePicker(
                            recipientId = id,
                            recipientName = openName,
                            matchedListingFolderIds = matchedListingFolderIdsProvider(),
                        )
                    },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("im_share_inventory_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Share,
                        contentDescription = stringResource(
                            R.string.inventory_share_picker_open_cd,
                            LocaleFormatters.isolateBidi(visibleOpenName),
                        ),
                    )
                }
            }
        } else {
            null
        },
        replyTranslateEnabled = replyTranslateEnabled,
        onToggleReplyTranslate = { replyTranslateEnabled = !replyTranslateEnabled },
        replyTemplatesStripExpanded = replyTemplatesStripExpanded,
        onToggleReplyTemplatesStrip = { replyTemplatesStripExpanded = !replyTemplatesStripExpanded },
        replyTemplatesStrip = {
            ImMerchantReplyTemplateStrip(
                templates = replyTemplates,
                onSelectTemplate = { template ->
                    val expanded = MerchantImContextLogic.expandReplyTemplate(
                        templateBody = template.body,
                        buyerName = visibleOpenName,
                        latestItem = latestIncomingPayment?.let { MerchantImContextLogic.displayDescription(it) },
                        latestAmountLinden = latestIncomingPayment?.amount,
                        buyerFallback = templateBuyerFallback,
                        itemFallback = templateItemFallback,
                        amountFallback = templateAmountFallback,
                    )
                    host.chatDrafts.setDraft(
                        imDraftKey,
                        MerchantImContextLogic.insertTemplateIntoDraft(text, expanded),
                    )
                    if (imError != null) onImErrorChange(null)
                },
                onManageTemplates = { showTemplateManagerSheet = true },
            )
        },
        smartReplyBanner = { ImSmartReplyBanner(host, id, openName, lines, blocked, imDraftKey, disconnectedMsg, onImErrorChange) },
        previewBanner = if (replyTranslateEnabled) {
            {
                OutgoingTranslationPreviewStrip(
                    replyLanguageCode = replyLanguageCode,
                    previewState = outgoingPreview,
                    onPickLanguage = { showReplyLanguagePicker = true },
                    onClose = { replyTranslateEnabled = false },
                )
            }
        } else {
            null
        },
    ) { outgoingText ->
        val payload = resolveTranslatedOutgoingPayload(outgoingText, text, replyTranslateEnabled, outgoingPreview)
        val _ = dispatchPrivateImWithRlvaGuard(
            host = host,
            peerId = id,
            peerName = openName,
            outgoingText = outgoingText,
            payload = payload,
            draftKey = imDraftKey,
            disconnectedMsg = disconnectedMsg,
            queueFullMsg = queueFullMsg,
            rlvaImRestrictedMsg = rlvaImRestrictedMsg,
            onError = onImErrorChange,
        )
    }
    if (showTemplateManagerSheet) {
        MerchantReplyTemplateManagerSheet(
            templates = replyTemplates,
            onSaveTemplate = { templateId, label, body ->
                val _ = host.merchantReplyTemplates.upsertTemplate(
                    id = templateId,
                    label = label,
                    body = body,
                )
            },
            onDeleteTemplate = { templateId ->
                val _ = host.merchantReplyTemplates.deleteTemplate(templateId)
            },
            onMoveTemplate = { templateId, delta ->
                val _ = host.merchantReplyTemplates.moveTemplate(templateId, delta)
            },
            onDismiss = { showTemplateManagerSheet = false },
        )
    }
}

private fun clipImMessageToEvidenceLocker(
    host: ViewerHost,
    target: ChatMessageActionTarget,
) {
    val _ = host.clipChatMessageToEvidenceLocker(
        messageId = target.messageId,
        senderId = target.senderId,
        senderName = target.senderName,
        bodyText = target.bodyText,
        timestampMs = target.timestampMs,
        isObject = target.isObject,
        channelLabel = target.channelLabel ?: "IM",
    )
}

@Composable
private fun ImPeerTypingIndicator(visibleOpenName: String) {
    ResponsiveReadingChromeContainer {
        Text(
            text = stringResource(R.string.social_chat_is_typing, LocaleFormatters.isolateBidi(visibleOpenName)),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.microSpacing)
                .testTag("im_typing_indicator"),
        )
    }
}

private fun isImMessageBookmarked(
    peerId: UUID,
    msg: TranscriptMessage,
    bookmarks: List<ImMessageBookmark>,
): Boolean {
    val bookmarkId = ImMessageBookmark.computeId(
        peerId = peerId,
        senderId = msg.senderId,
        timestampMs = msg.timestampMs,
        bodyText = msg.bodyText,
    )
    return bookmarks.any { it.id == bookmarkId }
}

private fun toggleImMessageBookmark(
    host: ViewerHost,
    peerId: UUID,
    openName: String,
    peerNameForLedger: String,
    residentFallback: String,
    target: ChatMessageActionTarget,
) {
    val slurl = SlurlParser.extractInlineLinks(target.bodyText).firstOrNull()?.rawUri
    val resolvedPeerName = openName.ifBlank { peerNameForLedger.ifBlank { residentFallback } }
    val resolvedSenderName = target.senderName.ifBlank { resolvedPeerName }
    val bookmarkId = ImMessageBookmark.computeId(
        peerId = peerId,
        senderId = target.senderId,
        timestampMs = target.timestampMs,
        bodyText = target.bodyText,
    )
    val _ = host.imInboxTriage.toggleBookmark(
        ImMessageBookmark(
            id = bookmarkId,
            peerId = peerId,
            peerName = resolvedPeerName,
            senderId = target.senderId,
            senderName = resolvedSenderName,
            bodyText = target.bodyText,
            timestampMs = target.timestampMs,
            savedAtMs = System.currentTimeMillis(),
            slurl = slurl,
            isOutgoing = target.isOutgoing,
        ),
    )
}
