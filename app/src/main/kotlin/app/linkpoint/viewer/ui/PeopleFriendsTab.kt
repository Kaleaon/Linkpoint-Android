package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.FriendRights
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.core.tools.ContactSets
import app.linkpoint.core.tools.ResolvedContactSetInfo
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.calendar.EventReminderStore
import app.linkpoint.viewer.calendar.RezDayReminderSupport
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.LinkpointInlineStatusBanner
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.MovableListDetailContainer
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.ResponsiveReadingChromeContainer
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.effectiveResponsiveMaxWidth
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.delay
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

internal const val DEFAULT_FRIEND_CARD_DISCLOSURE_EXPANDED = false

@Composable
fun FriendsScreen(
    host: ViewerHost,
    showSubViewFilterBar: Boolean = false,
) {
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val rawNearby by host.visibleNearby.collectAsStateWithLifecycle()
    val nearby = remember(rawNearby) { nearbyWithIdentity(rawNearby) }
    val region by host.session.region.collectAsStateWithLifecycle()
    val mapBlocks by host.session.mapBlocks.collectAsStateWithLifecycle()
    val friendLocations by host.session.friendLocations.collectAsStateWithLifecycle()
    val nearbyById = remember(nearby) { nearby.associateBy { it.id } }
    val offers by host.session.offers.collectAsStateWithLifecycle()
    val pendingFriendOffers = remember(offers) { offers.filterIsInstance<PendingOffer.Friend>() }
    val contacts by host.contacts.collectAsStateWithLifecycle()
    val contactSetState by host.contactSetState.collectAsStateWithLifecycle()
    val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
    val mutedIds by host.session.mutedIds.collectAsStateWithLifecycle()
    val activeGridScope by host.activeGridCacheKey.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scheduledReminders by remember(context, activeGridScope) {
        EventReminderStore.observe(context, gridScope = activeGridScope)
    }.collectAsStateWithLifecycle()
    val upcomingRezDayByFriendId = remember(scheduledReminders) {
        RezDayReminderSupport.upcomingRezDayDaysByResidentId(reminders = scheduledReminders, maxDaysAhead = RezDayReminderSupport.UPCOMING_BADGE_WINDOW_DAYS)
    }
    val activeRally by host.activeTeleportRally.collectAsStateWithLifecycle()
    var showRallySheet by remember { mutableStateOf(false) }
    var meetupTarget by remember { mutableStateOf<MeetupPlannerTarget?>(null) }
    var selectedFriendId by remember { mutableStateOf<UUID?>(null) }
    var selectedSetId by remember { mutableStateOf<String?>(null) }
    var showSetsManager by remember { mutableStateOf(false) }
    var confirmBatchTeleport by remember { mutableStateOf<PendingBatchTeleport?>(null) }
    var batchTeleportFeedback by remember { mutableStateOf<AsyncActionFeedback>(AsyncActionFeedback.Idle) }
    var friendsActionFeedback by remember { mutableStateOf<AsyncActionFeedback>(AsyncActionFeedback.Idle) }
    var conferenceSelectionFeedback by remember { mutableStateOf<AsyncActionFeedback>(AsyncActionFeedback.Idle) }
    val disconnectedMsg = stringResource(UiComponentsR.string.shell_reconnecting_action_unavailable)
    val conferenceStartFailedMsg = stringResource(FeatureSocialR.string.chat_conference_escalate_start_failed)
    LaunchedEffect(isConnected) {
        if (isConnected) {
            if ((friendsActionFeedback as? AsyncActionFeedback.Error)?.message == disconnectedMsg) friendsActionFeedback = AsyncActionFeedback.Idle
            if ((batchTeleportFeedback as? AsyncActionFeedback.Error)?.message == disconnectedMsg) batchTeleportFeedback = AsyncActionFeedback.Idle
            if ((conferenceSelectionFeedback as? AsyncActionFeedback.Error)?.message == disconnectedMsg) conferenceSelectionFeedback = AsyncActionFeedback.Idle
        }
    }
    var conferenceSelectMode by remember { mutableStateOf(false) }
    var selectedConferenceIds by remember { mutableStateOf<Set<UUID>>(emptySet()) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var sortOrder by rememberSaveable { mutableStateOf(FriendSortOrder.STATUS) }
    var sortMenuExpanded by remember { mutableStateOf(false) }
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activePeopleSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_PEOPLE] ?: "all"
    var confirmRemoveFriend by remember { mutableStateOf<Friend?>(null) }
    val activeSet = remember(contactSetState.sets, selectedSetId) {
        selectedSetId?.let { id -> contactSetState.sets.firstOrNull { it.id == id } }
    }
    LaunchedEffect(contactSetState.sets, selectedSetId) {
        if (selectedSetId != null && contactSetState.sets.none { it.id == selectedSetId }) {
            selectedSetId = null
        }
    }
    val selectedFriend = remember(friends, selectedFriendId) {
        selectedFriendId?.let { id -> friends.firstOrNull { it.id == id } }
    }
    LaunchedEffect(friends, selectedFriendId) {
        if (selectedFriendId != null && friends.none { it.id == selectedFriendId }) {
            selectedFriendId = null
        }
    }
    if (showSetsManager) {
        ContactSetsManagerSheet(
            sets = contactSetState.sets,
            friends = friends,
            onCreateSet = { name, colorArgb, notifyPresence, sortByOnline ->
                host.createContactSet(
                    name = name,
                    colorArgb = colorArgb,
                    notifyPresence = notifyPresence,
                    sortByOnline = sortByOnline,
                )
            },
            onUpdateSet = { setId, name, colorArgb, notifyPresence, sortByOnline ->
                host.updateContactSet(
                    setId = setId,
                    name = name,
                    colorArgb = colorArgb,
                    notifyPresence = notifyPresence,
                    sortByOnline = sortByOnline,
                )
            },
            onDeleteSet = { setId -> host.deleteContactSet(setId) },
            onSetMembers = { setId, memberIds -> host.setContactSetMembers(setId, memberIds) },
            onDismiss = { showSetsManager = false },
        )
    }
    meetupTarget?.let { PlanMeetupSheet(host = host, target = it, mutedIds = mutedIds, onDismiss = { meetupTarget = null }) }
    FriendsTeleportRallyOverlays(
        host = host,
        sessionState = sessionState,
        contactSetState = contactSetState,
        mutedIds = mutedIds,
        pendingBatchTeleport = confirmBatchTeleport,
        activeRally = activeRally,
        showRallySheet = showRallySheet,
        onClearPendingBatchTeleport = { confirmBatchTeleport = null },
        onClearSelectionMode = {
            conferenceSelectMode = false
            selectedConferenceIds = emptySet()
            conferenceSelectionFeedback = AsyncActionFeedback.Idle
        },
        onBatchTeleportFeedback = { batchTeleportFeedback = it },
        onCloseRallySheet = { showRallySheet = false },
    )
    confirmRemoveFriend?.let { friend ->
        RemoveFriendConfirmationDialog(
            friendName = friend.name,
            isConnected = isConnected,
            onConfirmRemove = {
                if (runConnectedSessionAction(host.session) {
                        host.session.removeFriend(friend.id)
                    }
                ) {
                    if (selectedFriendId == friend.id) selectedFriendId = null
                    confirmRemoveFriend = null
                }
            },
            onDismiss = { confirmRemoveFriend = null },
        )
    }

    var pendingQuickFriendTp by remember { mutableStateOf<PendingTeleportPrompt?>(null) }
    HostTeleportPromptDispatcher(host, pendingQuickFriendTp) { pendingQuickFriendTp = null }

    val friendDetailContent: @Composable (Friend, () -> Unit, Modifier) -> Unit = { f, onClose, panelModifier ->
        FriendDetailSheetContent(
            host = host,
            friend = f,
            isConnected = isConnected,
            contacts = contacts,
            contactSetState = contactSetState,
            mutedIds = mutedIds,
            onClose = onClose,
            onOpenProfile = { id, name -> host.openProfile(id, name) },
            onRequestRemoveFriend = { confirmRemoveFriend = it },
            onOpenSetsManager = { showSetsManager = true },
            modifier = panelModifier,
        )
    }

    val windowLayoutClass = LocalWindowLayoutClass.current
    val splitSelection = LocalNonWorldSplitSelection.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val availableWidth = maxWidth
        val isExpanded = windowLayoutClass.canUseInternalTwoPaneSplitInPane(availableWidth, splitSelection)
        val isTwoPaneActive = isExpanded && selectedFriend != null
        DisposableEffect(host, isTwoPaneActive) {
            host.subViews.setFriendsTwoPaneActive(isTwoPaneActive)
            onDispose {
                host.subViews.setFriendsTwoPaneActive(false)
            }
        }
        Column(Modifier.fillMaxSize()) {
            if (showSubViewFilterBar) {
                ResponsiveReadingChromeContainer(
                    widthPolicy = if (isTwoPaneActive) {
                        PanelContentWidthPolicy.FULL_WORKSPACE
                    } else {
                        PanelContentWidthPolicy.READING
                    },
                ) {
                    PeopleSubScreenFilterStrip(
                        host = host,
                        screenKey = ScreenSubViewRegistry.SCREEN_PEOPLE,
                    )
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val cs = MaterialTheme.colorScheme
                val friendsListState = rememberLazyListState()
                val friendListColumn: @Composable (Modifier) -> Unit = { listMod ->
                    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
                    val activeLocale = LocalConfiguration.current.locales.get(0)
                        ?: LocaleFormatters.defaultLocale()
                    val visibleFriends = remember(friends, activePeopleSubView, searchQuery, sortOrder, activeSet, contactSetState, activeLocaleTags, activeLocale) {
                        filterAndSortFriends(
                            friends = friends,
                            activePeopleSubView = activePeopleSubView,
                            searchQuery = searchQuery,
                            sortOrder = sortOrder,
                            activeSet = activeSet,
                            contactSetState = contactSetState,
                            locale = activeLocale,
                        )
                    }
                    val remoteLocatableFriendIds = remember(visibleFriends, nearbyById, host.session.selfId) {
                        visibleFriends.mapNotNull { friend ->
                            if (canLocateFriendOnMap(friend, host.session.selfId) && friend.id !in nearbyById) {
                                friend.id
                            } else {
                                null
                            }
                        }
                    }
                    LaunchedEffect(isConnected, remoteLocatableFriendIds) {
                        if (isConnected && remoteLocatableFriendIds.isNotEmpty()) {
                            var remaining = remoteLocatableFriendIds.size
                            while (remaining > 0) {
                                val sent = host.session.requestFriendLocations(remoteLocatableFriendIds)
                                if (sent <= 0) break
                                remaining -= sent
                                if (sent < ViewerSession.AUTO_FIND_AGENT_MAX_BATCH_SIZE || remaining <= 0) break
                                delay(ViewerSession.AUTO_FIND_AGENT_MIN_BATCH_INTERVAL_MS)
                            }
                        }
                    }
                    val look = LocalLinkpointLook.current
                    Column(listMod) {
                        Box(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            LazyColumn(
                                state = friendsListState,
                                modifier = Modifier
                                    .widthIn(max = effectiveResponsiveMaxWidth(maxWidth = 760.dp, lookMeasure = look.measure))
                                    .fillMaxSize()
                                    .testTag("friends_list"),
                                contentPadding = PaddingValues(bottom = LocalLinkpointDensity.current.menuItemVerticalPadding).withAddedBottom(
                                    LocalShellOverlayInsets.current.calculateBottomPadding(),
                                ),
                            ) {
                                item(key = "friends_header_section") {
                                    Column(Modifier.fillMaxWidth()) {
                                        if (!isConnected) {
                                            SimulatorReconnectingBanner(
                                                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.compactSpacing),
                                                testTag = "people_friends_reconnecting_banner",
                                            )
                                        }
                                        val defaultMeetupTitle = stringResource(FeatureSocialR.string.tab_friends)
                                        FriendsHeaderSection(
                                            host = host,
                                            friends = friends,
                                            conferenceSelectMode = conferenceSelectMode,
                                            onToggleConferenceSelect = {
                                                conferenceSelectMode = !conferenceSelectMode
                                                selectedConferenceIds = emptySet()
                                                conferenceSelectionFeedback = AsyncActionFeedback.Idle
                                                if (conferenceSelectMode) selectedFriendId = null
                                            },
                                            onPlanMeetup = { meetupTarget = buildHeaderMeetupTarget(activeSet, friends, host.session.selfId, defaultMeetupTitle) },
                                            sortOrder = sortOrder,
                                            sortMenuExpanded = sortMenuExpanded,
                                            onSortMenuExpandedChange = { sortMenuExpanded = it },
                                            onSelectSortOrder = { sortOrder = it },
                                            searchQuery = searchQuery,
                                            onSearchQueryChange = { searchQuery = it },
                                            onAddFriend = {
                                                host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "people")
                                                host.requestAppNavigation(tab = "MORE", moreScreen = "GRID_SEARCH")
                                            },
                                        )
                                        LinkpointInlineStatusBanner(
                                            feedback = friendsActionFeedback,
                                            onDismiss = { friendsActionFeedback = AsyncActionFeedback.Idle },
                                            testTag = "friends_action_feedback_banner",
                                            modifier = Modifier.padding(
                                                horizontal = LocalLinkpointDensity.current.screenPadding,
                                                vertical = LocalLinkpointDensity.current.compactSpacing,
                                            ),
                                        )
                                        ThemedHorizontalDivider()
                                        if (pendingFriendOffers.isNotEmpty()) {
                                            PendingFriendRequestsBanner(
                                                pendingOffers = pendingFriendOffers,
                                                isConnected = isConnected,
                                                onAccept = { offer ->
                                                    val _ = runConnectedSessionAction(host.session) {
                                                        host.session.acceptOffer(offer)
                                                    }
                                                },
                                                onDecline = { offer ->
                                                    val _ = runConnectedSessionAction(host.session) {
                                                        host.session.declineOffer(offer)
                                                    }
                                                },
                                            )
                                        }
                                        ContactSetFilterBar(
                                            sets = contactSetState.sets,
                                            selectedSetId = selectedSetId,
                                            friends = friends,
                                            onSelectSet = { nextId ->
                                                selectedSetId = nextId
                                                batchTeleportFeedback = AsyncActionFeedback.Idle
                                            },
                                            onOpenManager = { showSetsManager = true },
                                        )
                                        activeRally?.let { rally ->
                                            TeleportRallyStatusCard(
                                                rally = rally,
                                                isConnected = isConnected,
                                                onExpandDetails = { showRallySheet = true },
                                                onResendPending = { host.resendTeleportRallyToPending() },
                                                onStartConference = { launchRallyConference(host, rally) },
                                                onDismiss = { host.dismissTeleportRally() },
                                            )
                                        }
                                        activeSet?.let { currentSet ->
                                            val onlineRecipients = remember(currentSet, friends, host.session.selfId) {
                                                ContactSets.onlineBatchRecipients(
                                                    set = currentSet,
                                                    friends = friends,
                                                    selfId = host.session.selfId,
                                                )
                                            }
                                            val offlineRecipients = remember(currentSet, friends, host.session.selfId, onlineRecipients.size) {
                                                val remainingCap = (ContactSets.MAX_BATCH_TELEPORT_RECIPIENTS - onlineRecipients.size).coerceAtLeast(0)
                                                ContactSets.offlineBatchRecipients(
                                                    set = currentSet,
                                                    friends = friends,
                                                    selfId = host.session.selfId,
                                                    maxCount = remainingCap,
                                                )
                                            }
                                            ContactSetBatchActionBar(
                                                set = currentSet,
                                                onlineRecipients = onlineRecipients,
                                                isConnected = isConnected,
                                                feedback = batchTeleportFeedback,
                                                onDismissFeedback = { batchTeleportFeedback = AsyncActionFeedback.Idle },
                                                onStartConference = {
                                                    var sid: UUID? = null
                                                    val ran = runConnectedSessionAction(
                                                        session = host.session,
                                                        disconnectedMessage = disconnectedMsg,
                                                        onDisconnected = {
                                                            batchTeleportFeedback = AsyncActionFeedback.Error(it)
                                                        },
                                                    ) {
                                                        sid = host.session.startConferenceSession(
                                                            participantIds = onlineRecipients.map { it.id },
                                                            title = currentSet.name,
                                                        )
                                                    }
                                                    if (ran) {
                                                        val startedId = sid
                                                        if (startedId != null) {
                                                            batchTeleportFeedback = AsyncActionFeedback.Idle
                                                            val title = host.session.conferenceSessions.value[startedId]?.title.orEmpty()
                                                            host.conferenceTarget.value = startedId to title
                                                        } else {
                                                            batchTeleportFeedback = AsyncActionFeedback.Error(conferenceStartFailedMsg)
                                                        }
                                                    }
                                                },
                                                onRequestBatchTeleport = {
                                                    if (onlineRecipients.isNotEmpty() || offlineRecipients.isNotEmpty()) {
                                                        confirmBatchTeleport = PendingBatchTeleport(
                                                            title = currentSet.name,
                                                            onlineRecipients = onlineRecipients,
                                                            offlineRecipients = offlineRecipients,
                                                        )
                                                    }
                                                },
                                                onPlanMeetup = { meetupTarget = buildHeaderMeetupTarget(currentSet, friends, host.session.selfId, defaultMeetupTitle) },
                                                planMeetupEnabled = currentSet.memberIds.isNotEmpty(),
                                            )
                                        }
                                    }
                                }
                                if (visibleFriends.isEmpty()) {
                                    item(key = "friends_empty_state") {
                                        val emptyFriendsMessage = when {
                                            searchQuery.isNotBlank() -> stringResource(R.string.social_people_friends_search_empty)

                                            activeSet != null -> stringResource(
                                                R.string.social_contact_sets_no_friends_in_set,
                                                LocaleFormatters.isolateBidi(activeSet.name),
                                            )

                                            activePeopleSubView == "online" -> stringResource(R.string.social_people_friends_online_empty)

                                            activePeopleSubView == "offline" -> stringResource(R.string.social_people_friends_offline_empty)

                                            else -> stringResource(R.string.social_people_friends_list_empty)
                                        }
                                        LinkpointStateBlock(
                                            message = emptyFriendsMessage,
                                            scrollable = false,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.controlHorizontalPadding),
                                        )
                                    }
                                } else {
                                    itemsIndexed(visibleFriends, key = { _, it -> it.id }) { index, f ->
                                        val blocked = f.id in mutedIds
                                        val resolvedSet = ContactSets.resolve(contactSetState, f.id, isBlocked = blocked)
                                        val isConferenceSelected = conferenceSelectMode && f.id in selectedConferenceIds
                                        val isSelected = if (conferenceSelectMode) isConferenceSelected else selectedFriend?.id == f.id
                                        val onlineLocation = resolveFriendOnlineLocation(
                                            friend = f,
                                            selfId = host.session.selfId,
                                            nearbyById = nearbyById,
                                            region = region,
                                            friendLocations = friendLocations,
                                            mapBlocks = mapBlocks,
                                        )
                                        Box(modifier = Modifier.padding(start = LocalLinkpointDensity.current.screenPadding, end = LocalLinkpointDensity.current.screenPadding, top = if (index == 0) LocalLinkpointDensity.current.menuItemVerticalPadding else look.listSpacing)) {
                                            FriendListCard(
                                                friend = f, selfId = host.session.selfId, isConnected = isConnected, blocked = blocked,
                                                resolvedSet = resolvedSet, contactSetState = contactSetState, knownNames = knownNames, onlineLocation = onlineLocation,
                                                upcomingRezDayDays = upcomingRezDayByFriendId[f.id],
                                                conferenceSelectMode = conferenceSelectMode, isConferenceSelected = isConferenceSelected, isSelected = isSelected,
                                                onRowClick = {
                                                    if (conferenceSelectMode) {
                                                        if (f.id != host.session.selfId) {
                                                            selectedConferenceIds = if (f.id in selectedConferenceIds) {
                                                                selectedConferenceIds - f.id
                                                            } else {
                                                                selectedConferenceIds + f.id
                                                            }
                                                        }
                                                    } else {
                                                        selectedFriendId = f.id
                                                    }
                                                },
                                                onLocateOnMap = { host.locateFriendOnMap(f.id) },
                                                onQuickMessage = {
                                                    host.imTarget.value = f.id to (f.name ?: "")
                                                },
                                                onQuickOfferTeleport = {
                                                    pendingQuickFriendTp = PendingTeleportPrompt(
                                                        targetId = f.id,
                                                        recipientName = f.name.orEmpty(),
                                                        mode = TeleportMessageMode.OFFER,
                                                        isFriend = true,
                                                    )
                                                },
                                                onOpenProfile = {
                                                    host.openProfile(f.id, f.name ?: "")
                                                },
                                                onPayLinden = {
                                                    host.openPaymentModal(PaymentTarget.Resident(f.id, f.name ?: "—"))
                                                },
                                                onToggleRight = { updatedMask ->
                                                    val _ = runConnectedSessionAction(
                                                        session = host.session,
                                                        disconnectedMessage = disconnectedMsg,
                                                        onDisconnected = {
                                                            friendsActionFeedback = AsyncActionFeedback.Error(it)
                                                        },
                                                    ) {
                                                        host.session.grantFriendRights(f.id, updatedMask)
                                                    }
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (conferenceSelectMode) {
                            val adHocTitle = stringResource(R.string.social_batch_teleport_adhoc_title)
                            val (adHocOnline, adHocOffline) = remember(selectedConferenceIds, friends, host.session.selfId) {
                                ContactSets.partitionAdHocBatchRecipients(
                                    selectedIds = selectedConferenceIds,
                                    friends = friends,
                                    selfId = host.session.selfId,
                                )
                            }
                            ConferenceSelectionActionBar(
                                selectedCount = selectedConferenceIds.size,
                                isConnected = isConnected,
                                feedback = conferenceSelectionFeedback,
                                onDismissFeedback = { conferenceSelectionFeedback = AsyncActionFeedback.Idle },
                                feedbackTestTag = "friends_conference_feedback_banner",
                                onStart = {
                                    var sid: UUID? = null
                                    val ran = runConnectedSessionAction(
                                        session = host.session,
                                        disconnectedMessage = disconnectedMsg,
                                        onDisconnected = {
                                            conferenceSelectionFeedback = AsyncActionFeedback.Error(it)
                                        },
                                    ) {
                                        sid = host.session.startConferenceSession(selectedConferenceIds)
                                    }
                                    if (ran) {
                                        val startedId = sid
                                        if (startedId != null) {
                                            val title = host.session.conferenceSessions.value[startedId]?.title.orEmpty()
                                            conferenceSelectMode = false
                                            selectedConferenceIds = emptySet()
                                            conferenceSelectionFeedback = AsyncActionFeedback.Idle
                                            host.conferenceTarget.value = startedId to title
                                        } else {
                                            conferenceSelectionFeedback = AsyncActionFeedback.Error(conferenceStartFailedMsg)
                                        }
                                    }
                                },
                                onCancel = {
                                    conferenceSelectMode = false
                                    selectedConferenceIds = emptySet()
                                    conferenceSelectionFeedback = AsyncActionFeedback.Idle
                                },
                                barTestTag = "friends_conference_action_bar",
                                buttonTestTag = "friends_conference_start_btn",
                                onTeleport = {
                                    if (adHocOnline.isNotEmpty() || adHocOffline.isNotEmpty()) {
                                        confirmBatchTeleport = PendingBatchTeleport(
                                            title = adHocTitle,
                                            onlineRecipients = adHocOnline,
                                            offlineRecipients = adHocOffline,
                                        )
                                    }
                                },
                                teleportEnabled = isConnected && (adHocOnline.isNotEmpty() || adHocOffline.isNotEmpty()),
                                teleportButtonTestTag = "friends_conference_teleport_btn",
                                onPlanMeetup = { buildConferenceMeetupTarget(friends, selectedConferenceIds, host.session.selfId, adHocTitle)?.let { meetupTarget = it } },
                                planMeetupEnabled = selectedConferenceIds.size >= 2,
                                planMeetupButtonTestTag = "friends_conference_plan_meetup_btn",
                            )
                        }
                    }
                }

                val detailPaneWidth = computeAdaptiveSidePaneWidth(
                    containerWidth = availableWidth,
                    fraction = FRIEND_DETAIL_PANE_WIDTH_FRACTION,
                    minWidth = FRIEND_DETAIL_PANE_MIN_WIDTH,
                    maxWidth = FRIEND_DETAIL_PANE_MAX_WIDTH,
                    minPrimaryWidth = FRIEND_LIST_MIN_PRIMARY_WIDTH,
                )
                val friendPaneTitle = selectedFriend?.let { friend ->
                    ContactSets.resolve(
                        contactSetState,
                        friend.id,
                        isBlocked = friend.id in mutedIds,
                    ).displayName(friend.name)
                }.orEmpty()
                val density = LocalLinkpointDensity.current
                MovableListDetailContainer(
                    useTwoPane = isExpanded,
                    showDetail = selectedFriend != null,
                    onDismissDetail = { selectedFriendId = null },
                    detailSheetTitle = friendPaneTitle,
                    layoutKey = isExpanded,
                    primaryTwoPaneModifier = { Modifier.weight(1f).fillMaxHeight().testTag("friends_primary_pane") },
                    detailTwoPaneModifier = {
                        Modifier
                            .width(detailPaneWidth)
                            .fillMaxHeight()
                            .testTag("friends_detail_pane")
                            .padding(density.listSpacing)
                    },
                    detailSheetContentModifier = Modifier.padding(
                        horizontal = density.screenPadding,
                        vertical = density.menuItemVerticalPadding,
                    ),
                    wrapExpandedEmptyListInResponsiveContainer = true,
                    expandedEmptyListContentModifier = Modifier.testTag("friends_screen_content"),
                    sheetScrollableBody = false,
                    primaryContent = friendListColumn,
                    detailContent = { detailMod ->
                        selectedFriend?.let { friend ->
                            friendDetailContent(friend, { selectedFriendId = null }, detailMod)
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun FriendsHeaderSection(
    host: ViewerHost,
    friends: List<Friend>,
    conferenceSelectMode: Boolean,
    onToggleConferenceSelect: () -> Unit,
    onPlanMeetup: () -> Unit,
    sortOrder: FriendSortOrder,
    sortMenuExpanded: Boolean,
    onSortMenuExpandedChange: (Boolean) -> Unit,
    onSelectSortOrder: (FriendSortOrder) -> Unit,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onAddFriend: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val onlineCount = remember(friends) { friends.count { it.online == true } }
    // Stacked header: the name gets the full panel width on its own line and the
    // actions flow underneath. A side-by-side row starved the weighted name text
    // to ~1 character on narrow panels (rail + phone width), wrapping the own
    // name one letter per line (Vince, 2.0.490).
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.microSpacing),
        ) {
            Text(
                text = host.session.selfName?.takeIf { it.isNotBlank() }
                    ?: stringResource(FeatureSocialR.string.tab_friends),
                style = MaterialTheme.typography.titleSmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("friends_self_name_header"),
            )
            Text(
                text = pluralStringResource(
                    R.plurals.social_people_friends_online_summary,
                    friends.size,
                    onlineCount,
                    friends.size,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("friends_online_summary"),
            )
        }
        ThemedFlowActionRow(
            horizontalSpacing = 8.dp,
            verticalSpacing = 8.dp,
        ) {
            ThemedButton(
                onClick = onAddFriend,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("friends_add_friend_button"),
                variant = ThemedButtonVariant.PRIMARY,
            ) {
                Icon(LinkpointIcons.Avatar.AddFriend, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(stringResource(R.string.social_people_add_friend))
            }
            ThemedChip(
                label = stringResource(
                    if (conferenceSelectMode) R.string.social_conference_cancel else R.string.social_conference_select,
                ),
                icon = LinkpointIcons.Avatar.NearbyGroup,
                checked = conferenceSelectMode,
                onClick = onToggleConferenceSelect,
                modifier = Modifier.testTag("friends_conference_select_toggle"),
            )
            ThemedChip(
                label = stringResource(FeatureSocialR.string.social_meetup_plan_title),
                icon = LinkpointIcons.World.Calendar,
                enabled = friends.isNotEmpty(),
                onClick = onPlanMeetup,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("friends_plan_meetup_button"),
            )
            Box {
                val currentSortLabel = stringResource(sortOrder.labelRes)
                ThemedChip(
                    label = stringResource(R.string.social_people_friends_sort_button, currentSortLabel),
                    labelMaxLines = 2,
                    icon = LinkpointIcons.Action.Sort,
                    active = sortOrder != FriendSortOrder.STATUS,
                    stateDescription = currentSortLabel,
                    onClick = { onSortMenuExpandedChange(true) },
                    trailingContent = {
                        Icon(
                            imageVector = LinkpointIcons.Nav.ArrowDropDown,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("friends_sort_button"),
                )
                ThemedDropdownMenu(
                    expanded = sortMenuExpanded,
                    onDismissRequest = { onSortMenuExpandedChange(false) },
                ) {
                    FriendSortOrder.entries.forEach { order ->
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(order.labelRes)) },
                            selected = sortOrder == order,
                            leadingIcon = if (sortOrder == order) {
                                {
                                    Icon(
                                        imageVector = LinkpointIcons.Status.Confirm,
                                        contentDescription = null,
                                    )
                                }
                            } else {
                                null
                            },
                            onClick = {
                                onSelectSortOrder(order)
                                onSortMenuExpandedChange(false)
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("friends_sort_option_${order.name.lowercase(Locale.ROOT)}"),
                        )
                    }
                }
            }
            ThemedButton(
                onClick = host::openOwnProfile,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("people_my_profile_button"),
                variant = ThemedButtonVariant.TONAL,
            ) {
                Icon(LinkpointIcons.Avatar.AccountCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(stringResource(R.string.social_people_my_profile))
            }
        }
        ThemedSearchTextField(
            value = searchQuery,
            onValueChange = onSearchQueryChange,
            label = { Text(stringResource(R.string.social_people_friends_search_label)) },
            placeholder = { Text(stringResource(R.string.social_people_friends_search_placeholder)) },
            leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    ThemedIconButton(
                        onClick = { onSearchQueryChange("") },
                        modifier = Modifier.testTag("friends_search_clear_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.ClearInput,
                            contentDescription = stringResource(R.string.social_people_friends_search_clear),
                        )
                    }
                }
            },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .worldTextInputFocus(host.worldInput)
                .testTag("friends_search_input"),
        )
    }
}

@Composable
private fun PendingFriendRequestsBanner(
    pendingOffers: List<PendingOffer.Friend>,
    isConnected: Boolean,
    onAccept: (PendingOffer.Friend) -> Unit,
    onDecline: (PendingOffer.Friend) -> Unit,
) {
    if (pendingOffers.isEmpty()) return
    val cs = MaterialTheme.colorScheme
    val residentFallback = stringResource(R.string.social_people_resident_fallback)
    val acceptLabel = stringResource(R.string.social_people_pending_requests_accept)
    val declineLabel = stringResource(R.string.social_people_pending_requests_decline)

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
            .testTag("friends_pending_requests_banner"),
        containerColor = cs.themedSubtleContainerTint(ContainerTone.PRIMARY),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedSectionTitle(
                title = pluralStringResource(
                    R.plurals.social_people_pending_requests_title,
                    pendingOffers.size,
                    pendingOffers.size,
                ),
            )
            pendingOffers.forEachIndexed { index, offer ->
                if (index > 0) {
                    ThemedHorizontalDivider()
                }
                val senderName = offer.fromName.ifBlank { residentFallback }
                val acceptCd = AccessibleControlsDefaults.formatEntityActionLabel(
                    acceptLabel,
                    senderName,
                    residentFallback,
                )
                val declineCd = AccessibleControlsDefaults.formatEntityActionLabel(
                    declineLabel,
                    senderName,
                    residentFallback,
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTagForPersonId("friends_pending_request", offer.id),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Text(
                        text = senderName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (offer.text.isNotBlank()) {
                        Text(
                            text = offer.text,
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    ThemedFlowActionRow(
                        horizontalSpacing = 8.dp,
                        verticalSpacing = 6.dp,
                    ) {
                        ThemedButton(
                            onClick = { onAccept(offer) },
                            enabled = isConnected,
                            variant = ThemedButtonVariant.PRIMARY,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .semantics { contentDescription = acceptCd }
                                .testTagForPersonId("friends_pending_accept", offer.id),
                        ) {
                            Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                            Text(acceptLabel)
                        }
                        ThemedButton(
                            onClick = { onDecline(offer) },
                            enabled = isConnected,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .semantics { contentDescription = declineCd }
                                .testTagForPersonId("friends_pending_decline", offer.id),
                        ) {
                            Icon(LinkpointIcons.Action.ClearInput, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                            Text(declineLabel)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FriendListCard(
    friend: Friend,
    selfId: UUID?,
    isConnected: Boolean,
    blocked: Boolean,
    resolvedSet: ResolvedContactSetInfo,
    contactSetState: ContactSetState,
    knownNames: Map<UUID, String>,
    onlineLocation: FriendOnlineLocation?,
    upcomingRezDayDays: Int? = null,
    conferenceSelectMode: Boolean,
    isConferenceSelected: Boolean,
    isSelected: Boolean,
    onRowClick: () -> Unit,
    onLocateOnMap: () -> Unit,
    onQuickMessage: () -> Unit,
    onQuickOfferTeleport: () -> Unit,
    onOpenProfile: () -> Unit,
    onPayLinden: () -> Unit,
    onToggleRight: (Int) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val displayName = resolvedSet.displayName(friend.name)
    val residentFallback = stringResource(R.string.social_people_resident_fallback)
    val presenceLabel = when (friend.online) {
        true -> stringResource(FeatureSocialR.string.presence_status_online)
        false -> stringResource(FeatureSocialR.string.presence_status_offline)
        null -> stringResource(R.string.social_people_status_unknown)
    }

    ThemedCard(
        onClick = onRowClick,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clip(look.cardShape)
            .semantics { selected = isSelected }
            .testTagForPersonId("friend_row", friend.id),
        containerColor = when {
            isConferenceSelected -> cs.themedSubtleContainerTint(ContainerTone.PRIMARY)
            isSelected -> cs.themedSubtleContainerTint(ContainerTone.SECONDARY)
            else -> null
        },
        contentPadding = PaddingValues(),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(modifier = Modifier.fillMaxWidth()) {
            SafeListItem(
                headlineContent = {
                    Column {
                        Text(
                            text = displayName,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (resolvedSet.hasAlias && !friend.name.isNullOrBlank()) {
                            Text(
                                text = friend.name ?: "",
                                style = MaterialTheme.typography.bodySmall,
                                color = contentCs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                supportingContent = {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                    ) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                            verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                        ) {
                            ThemedStatusBadge(
                                label = presenceLabel,
                                icon = if (friend.online == true) LinkpointIcons.Status.Confirm else null,
                                tone = if (friend.online == true) StatusBadgeTone.POSITIVE else StatusBadgeTone.NEUTRAL,
                                stateDescriptionText = presenceLabel,
                            )
                            if (blocked) {
                                val blockedLabel = stringResource(FeatureSocialR.string.social_people_badge_blocked)
                                ThemedStatusBadge(
                                    label = blockedLabel,
                                    icon = LinkpointIcons.Action.BlockBan,
                                    tone = StatusBadgeTone.ERROR,
                                    stateDescriptionText = blockedLabel,
                                )
                            } else {
                                for (set in resolvedSet.sets.take(3)) {
                                    ContactSetBadge(
                                        set = set,
                                        modifier = Modifier.testTagForPersonId("friend_set_badge", friend.id, set.id),
                                    )
                                }
                            }
                            if (upcomingRezDayDays != null) {
                                val rezDayLabel = formatUpcomingFriendRezDayBadge(upcomingRezDayDays)
                                ThemedStatusBadge(
                                    label = rezDayLabel,
                                    icon = LinkpointIcons.World.Calendar,
                                    tone = StatusBadgeTone.NEUTRAL,
                                    stateDescriptionText = rezDayLabel,
                                    modifier = Modifier.testTagForPersonId("friend_rez_day_badge", friend.id),
                                )
                            }
                        }
                        if (onlineLocation != null) {
                            FriendOnlineLocationRow(friend = friend, location = onlineLocation, residentFallback = residentFallback, onLocateOnMap = onLocateOnMap)
                        }
                        ResidentIdentityContextSummary(residentId = friend.id, resolved = resolvedSet, contactSetState = contactSetState, knownNames = knownNames)
                    }
                },
                leadingContent = {
                    if (conferenceSelectMode) {
                        Icon(
                            imageVector = if (isConferenceSelected) {
                                LinkpointIcons.Status.CheckCircle
                            } else {
                                LinkpointIcons.Status.RadioUnchecked
                            },
                            contentDescription = null,
                            tint = if (isConferenceSelected) contentCs.primary else contentCs.onSurfaceVariant,
                        )
                    } else {
                        Box(Modifier.size(40.dp)) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(LocalLinkpointLook.current.badgeShape)
                                    .background(contentCs.surfaceContainerHigh),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Avatar.ResidentRound,
                                    contentDescription = null,
                                    tint = contentCs.onSurfaceVariant,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                            val markerColor = when {
                                blocked -> contentCs.error

                                resolvedSet.colorArgb != null -> rememberContrastSafeContactColor(
                                    colorArgb = resolvedSet.colorArgb!!,
                                    surface = contentCs.surfaceContainerHigh,
                                    minRatio = LocalLinkpointLook.current.chromeFloor,
                                )

                                friend.online == true -> LocalLinkpoint.current.ok

                                else -> contentCs.outlineVariant
                            }
                            RadarMarkerIcon(
                                kind = if (blocked) RadarMarkerKind.BLOCKED else RadarMarkerKind.FRIEND,
                                color = markerColor,
                                outlineColor = contentCs.onSurfaceVariant,
                                modifier = Modifier.align(Alignment.BottomEnd),
                            )
                        }
                    }
                },
                trailingContent = {
                    Icon(
                        imageVector = LinkpointIcons.Nav.ChevronRight,
                        contentDescription = null,
                        tint = contentCs.onSurfaceVariant,
                        modifier = Modifier.testTagForPersonId("friend_more", friend.id),
                    )
                },
                containerColor = Color.Transparent,
            )
            if (!conferenceSelectMode) {
                val onlineGranted = (friend.rightsGiven and FriendRights.ONLINE) != 0
                val mapGranted = (friend.rightsGiven and FriendRights.MAP) != 0
                val modifyGranted = (friend.rightsGiven and FriendRights.MODIFY) != 0
                val grantedPermissionsCount = listOf(onlineGranted, mapGranted, modifyGranted).count { it }
                val hasOnline = (friend.rightsHas and FriendRights.ONLINE) != 0
                val hasMap = (friend.rightsHas and FriendRights.MAP) != 0
                val hasModify = (friend.rightsHas and FriendRights.MODIFY) != 0
                val hasAnyReceivedRight = hasOnline || hasMap || hasModify
                var disclosureExpanded by rememberSaveable(friend.id) {
                    mutableStateOf(DEFAULT_FRIEND_CARD_DISCLOSURE_EXPANDED)
                }
                val seeOnlineLabel = stringResource(R.string.social_people_see_online)
                val mapLocationLabel = stringResource(R.string.social_people_map_location)
                val modifyObjectsLabel = stringResource(R.string.social_people_modify_objects)
                val messageLabel = stringResource(R.string.social_people_message)
                val offerTpLabel = stringResource(R.string.social_people_offer_teleport)
                val profileLabel = stringResource(UiComponentsR.string.social_people_profile)
                val payLabel = stringResource(R.string.social_people_pay_linden)

                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = look.densityTokens.screenPadding,
                            end = look.densityTokens.screenPadding,
                            bottom = look.densityTokens.menuItemVerticalPadding,
                        )
                        .testTagForPersonId("friend_row_primary_actions", friend.id),
                    horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                ) {
                    ThemedChip(
                        label = messageLabel,
                        icon = LinkpointIcons.Comms.ChatThread,
                        active = friend.online == true,
                        stateDescription = presenceLabel,
                        enabled = friend.name != null,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                            messageLabel,
                            friend.name,
                            residentFallback,
                        ),
                        onClick = onQuickMessage,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTagForPersonId("friend_row_im", friend.id),
                    )
                }

                ThemedAccordionSection(
                    title = stringResource(R.string.social_people_permissions_and_actions),
                    expanded = disclosureExpanded,
                    onToggle = { disclosureExpanded = !disclosureExpanded },
                    activeCount = grantedPermissionsCount,
                    hasActiveOverride = grantedPermissionsCount > 0,
                    activeBadgeTestTag = "friend_row_disclosure_badge_${friend.id}",
                    isHeading = false,
                    modifier = Modifier.testTagForPersonId("friend_row_disclosure_toggle", friend.id),
                    containerModifier = Modifier.padding(
                        start = look.densityTokens.screenPadding,
                        end = look.densityTokens.screenPadding,
                        bottom = look.densityTokens.menuItemVerticalPadding,
                    ),
                ) {
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = LocalLinkpointDensity.current.menuItemVerticalPadding)
                            .testTagForPersonId("friend_row_permissions", friend.id),
                        horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                    ) {
                        ThemedChip(
                            label = stringResource(R.string.social_people_perm_short_online),
                            checked = onlineGranted,
                            enabled = isConnected,
                            accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                seeOnlineLabel,
                                friend.name,
                                residentFallback,
                            ),
                            onClick = { onToggleRight(friend.rightsGiven xor FriendRights.ONLINE) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTagForPersonId("friend_row_perm_online", friend.id),
                        )
                        ThemedChip(
                            label = stringResource(R.string.social_people_perm_short_map),
                            checked = mapGranted,
                            enabled = isConnected,
                            accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                mapLocationLabel,
                                friend.name,
                                residentFallback,
                            ),
                            onClick = { onToggleRight(friend.rightsGiven xor FriendRights.MAP) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTagForPersonId("friend_row_perm_map", friend.id),
                        )
                        ThemedChip(
                            label = stringResource(R.string.social_people_perm_short_edit),
                            checked = modifyGranted,
                            accent = contentCs.secondary,
                            enabled = isConnected,
                            accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                modifyObjectsLabel,
                                friend.name,
                                residentFallback,
                            ),
                            onClick = { onToggleRight(friend.rightsGiven xor FriendRights.MODIFY) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTagForPersonId("friend_row_perm_modify", friend.id),
                        )
                    }

                    ThemedFlowActionRow(
                        modifier = Modifier
                            .padding(bottom = LocalLinkpointDensity.current.menuItemVerticalPadding)
                            .testTagForPersonId("friend_row_received_permissions", friend.id),
                        horizontalSpacing = look.densityTokens.listSpacing,
                        verticalSpacing = look.densityTokens.microSpacing,
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(FeatureSocialR.string.social_people_permissions_granted_to_you),
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSurfaceVariant,
                            modifier = Modifier.testTagForPersonId("friend_row_received_permissions_label", friend.id),
                        )
                        ThemedStatusBadge(
                            label = stringResource(R.string.social_people_perm_short_online),
                            icon = if (hasOnline) LinkpointIcons.Status.Confirm else LinkpointIcons.System.Locked,
                            tone = if (hasOnline) StatusBadgeTone.POSITIVE else StatusBadgeTone.NEUTRAL,
                            stateDescriptionText = stringResource(
                                if (hasOnline) {
                                    FeatureSocialR.string.social_people_permissions_received_state_granted
                                } else {
                                    FeatureSocialR.string.social_people_permissions_received_state_not_granted
                                },
                                seeOnlineLabel,
                            ),
                            modifier = Modifier.testTagForPersonId("friend_row_perm_has_online", friend.id),
                        )
                        ThemedStatusBadge(
                            label = stringResource(R.string.social_people_perm_short_map),
                            icon = if (hasMap) LinkpointIcons.Status.Confirm else LinkpointIcons.System.Locked,
                            tone = if (hasMap) StatusBadgeTone.POSITIVE else StatusBadgeTone.NEUTRAL,
                            stateDescriptionText = stringResource(
                                if (hasMap) {
                                    FeatureSocialR.string.social_people_permissions_received_state_granted
                                } else {
                                    FeatureSocialR.string.social_people_permissions_received_state_not_granted
                                },
                                mapLocationLabel,
                            ),
                            modifier = Modifier.testTagForPersonId("friend_row_perm_has_map", friend.id),
                        )
                        ThemedStatusBadge(
                            label = stringResource(R.string.social_people_perm_short_edit),
                            icon = if (hasModify) LinkpointIcons.Status.Confirm else LinkpointIcons.System.Locked,
                            tone = if (hasModify) StatusBadgeTone.POSITIVE else StatusBadgeTone.NEUTRAL,
                            stateDescriptionText = stringResource(
                                if (hasModify) {
                                    FeatureSocialR.string.social_people_permissions_received_state_granted
                                } else {
                                    FeatureSocialR.string.social_people_permissions_received_state_not_granted
                                },
                                modifyObjectsLabel,
                            ),
                            modifier = Modifier.testTagForPersonId("friend_row_perm_has_modify", friend.id),
                        )
                        if (!hasAnyReceivedRight) {
                            Text(
                                text = stringResource(FeatureSocialR.string.social_people_permissions_none_granted),
                                style = MaterialTheme.typography.labelSmall,
                                color = contentCs.onSurfaceVariant,
                                modifier = Modifier.testTagForPersonId("friend_row_received_permissions_none", friend.id),
                            )
                        }
                    }

                    ThemedHorizontalDivider(
                        modifier = Modifier.testTagForPersonId("friend_row_divider", friend.id),
                    )

                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = look.densityTokens.menuItemVerticalPadding)
                            .testTagForPersonId("friend_row_actions", friend.id),
                        horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                    ) {
                        ThemedChip(
                            label = offerTpLabel,
                            icon = LinkpointIcons.World.LocationPlace,
                            enabled = isConnected && friend.id != selfId,
                            accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                offerTpLabel,
                                friend.name,
                                residentFallback,
                            ),
                            onClick = onQuickOfferTeleport,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTagForPersonId("friend_row_offer_tp", friend.id),
                        )
                        ThemedChip(
                            label = profileLabel,
                            icon = LinkpointIcons.Avatar.Profile,
                            enabled = friend.name != null,
                            accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                profileLabel,
                                friend.name,
                                residentFallback,
                            ),
                            onClick = onOpenProfile,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTagForPersonId("friend_row_profile", friend.id),
                        )
                        ThemedChip(
                            label = payLabel,
                            icon = LinkpointIcons.World.Currency,
                            enabled = friend.id != selfId,
                            accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                payLabel,
                                friend.name,
                                residentFallback,
                            ),
                            onClick = onPayLinden,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTagForPersonId("friend_row_pay", friend.id),
                        )
                    }
                }
            }
        }
    }
}

private fun buildHeaderMeetupTarget(
    activeSet: app.linkpoint.core.tools.ContactSet?,
    friends: List<Friend>,
    selfId: UUID?,
    defaultTitle: String,
): MeetupPlannerTarget {
    val targetFriends = if (activeSet != null) {
        val memberIds = activeSet.memberIds
        friends.filter { it.id.toString() in memberIds && it.id != selfId }
    } else {
        friends.filter { it.id != selfId }
    }
    return MeetupPlannerTarget(
        title = activeSet?.name ?: defaultTitle,
        friends = targetFriends,
    )
}

private fun buildConferenceMeetupTarget(
    friends: List<Friend>,
    selectedConferenceIds: Set<UUID>,
    selfId: UUID?,
    adHocTitle: String,
): MeetupPlannerTarget? {
    val selectedFriends = friends.filter { it.id in selectedConferenceIds && it.id != selfId }
    if (selectedFriends.size < 2) return null
    return MeetupPlannerTarget(title = adHocTitle, friends = selectedFriends)
}
