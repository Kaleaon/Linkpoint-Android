package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.FriendRights
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.tools.ContactSet
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.core.tools.ContactSets
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AutoPilotAnnouncementHelper
import app.linkpoint.viewer.ui.components.AutoPilotAnnouncementTracker
import app.linkpoint.viewer.ui.components.LocalEmbeddedInFloater
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.ResponsiveReadingChromeContainer
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.TransitionPoliteAnnouncer
import app.linkpoint.viewer.ui.components.autoPilotAnnouncementLabels
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale
import java.util.UUID

/** True when [friend] is online, not the local resident, and has granted map location permission. */
internal fun canLocateFriendOnMap(friend: Friend, selfId: UUID?): Boolean = friend.id != selfId && friend.online == true && (friend.rightsHas and FriendRights.MAP) != 0

/**
 * Nil UUID is no identity: a coarse-location entry with the nil id is not a
 * resident who can be counted, keyed, selected or acted on (profile, IM,
 * teleport, moderation, conference), and two nil entries would collide on
 * the radar list key. Partial-zero ids are real identities and are kept.
 */
internal fun nearbyWithIdentity(nearby: List<NearbyAvatar>): List<NearbyAvatar> = nearby.filter { it.id.mostSignificantBits != 0L || it.id.leastSignificantBits != 0L }

internal enum class FriendSortOrder(@param:StringRes val labelRes: Int) {
    STATUS(R.string.social_people_friends_sort_status),
    NAME_ASC(R.string.social_people_friends_sort_name_asc),
    NAME_DESC(R.string.social_people_friends_sort_name_desc),
}

internal fun filterAndSortFriends(
    friends: List<Friend>,
    activePeopleSubView: String,
    searchQuery: String,
    sortOrder: FriendSortOrder,
    activeSet: ContactSet? = null,
    contactSetState: ContactSetState = ContactSetState.EMPTY,
    locale: Locale = Locale.getDefault(),
): List<Friend> {
    val statusFiltered = when (activePeopleSubView) {
        "online" -> friends.filter { it.online == true }
        "offline" -> friends.filter { it.online != true }
        else -> friends
    }
    val setFiltered = if (activeSet == null) {
        statusFiltered
    } else {
        val members = activeSet.memberIds.toHashSet()
        statusFiltered.filter { ContactSets.normalizeUuid(it.id) in members }
    }
    val normalizedQuery = searchQuery.trim()
    val queryFiltered = if (normalizedQuery.isEmpty()) {
        setFiltered
    } else {
        setFiltered.filter { friend ->
            val alias = ContactSets.aliasFor(contactSetState, friend.id)
            val note = ContactSets.resolvedNoteFor(contactSetState, friend.id)
            (friend.name?.contains(normalizedQuery, ignoreCase = true) == true) ||
                (alias?.contains(normalizedQuery, ignoreCase = true) == true) ||
                (note?.contains(normalizedQuery, ignoreCase = true) == true) ||
                friend.id.toString().contains(normalizedQuery, ignoreCase = true)
        }
    }
    fun sortName(friend: Friend): String {
        val alias = ContactSets.aliasFor(contactSetState, friend.id)?.trim()?.takeIf { it.isNotEmpty() }
        return alias ?: friend.name?.trim().orEmpty()
    }
    val effectiveSortOrder = if (sortOrder == FriendSortOrder.STATUS && activeSet != null && !activeSet.sortByOnline) {
        FriendSortOrder.NAME_ASC
    } else {
        sortOrder
    }
    val nameComparator = LocaleFormatters.nullableBlankLastComparator(
        locale = locale,
        descending = effectiveSortOrder == FriendSortOrder.NAME_DESC,
    )
    val comparator = when (effectiveSortOrder) {
        FriendSortOrder.STATUS -> compareByDescending<Friend> { it.online == true }
            .thenComparator { a, b -> nameComparator.compare(sortName(a), sortName(b)) }
            .thenBy { it.id.toString() }

        FriendSortOrder.NAME_ASC,
        FriendSortOrder.NAME_DESC,
        -> Comparator<Friend> { a, b ->
            nameComparator.compare(sortName(a), sortName(b))
        }.thenBy { it.id.toString() }
    }
    return queryFiltered.sortedWith(comparator)
}

@Composable
fun AutoPilotStatusBanner(
    autoPilot: AutoPilotState,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeLocale = LocalConfiguration.current.locales.get(0)
        ?: LocaleFormatters.defaultLocale()
    val tracker = remember { AutoPilotAnnouncementTracker() }
    var liveAnnouncement by remember { mutableStateOf("") }
    val snapshot = AutoPilotAnnouncementHelper.snapshotForAutoPilot(
        autoPilot,
        autoPilotAnnouncementLabels(),
    )
    LaunchedEffect(snapshot.key) {
        tracker.onTransition(snapshot)?.let { liveAnnouncement = it }
    }
    TransitionPoliteAnnouncer(
        announcement = liveAnnouncement,
        modifier = Modifier.testTag("autopilot_live_status"),
    )
    if (autoPilot is AutoPilotState.Idle) return
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        role = ThemedSurfaceRole.PANEL,
        shape = RectangleShape,
        modifier = modifier
            .fillMaxWidth()
            .testTag("autopilot_status_banner"),
        containerColor = cs.secondaryContainer,
        contentColor = cs.onSecondaryContainer,
        useDefaultBorder = false,
        allowBorderlessInBrutalist = false,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.compactSpacing),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                modifier = Modifier.weight(1f),
            ) {
                Icon(LinkpointIcons.Avatar.Walk, contentDescription = null, modifier = Modifier.size(18.dp))
                val label = when (autoPilot) {
                    is AutoPilotState.Following ->
                        stringResource(
                            R.string.autopilot_following_status,
                            autoPilot.targetName,
                            LocaleFormatters.formatMeters(autoPilot.distanceMeters, locale = activeLocale),
                        )

                    is AutoPilotState.WalkingTo ->
                        stringResource(
                            R.string.autopilot_walking_status,
                            autoPilot.label,
                            LocaleFormatters.formatMeters(autoPilot.distanceMeters, locale = activeLocale),
                        )

                    AutoPilotState.Idle -> ""
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ThemedButton(
                onClick = onStop,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("autopilot_stop_button"),
                variant = ThemedButtonVariant.TONAL,
            ) {
                Icon(LinkpointIcons.Media.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                Text(stringResource(R.string.social_people_stop))
            }
        }
    }
}

@Composable
internal fun PeopleHubTabBar(
    entries: List<SubViewEntry>,
    selectedTab: PeopleHubTab,
    onSelectTab: (PeopleHubTab) -> Unit,
    friendsCount: Int,
    nearbyFlow: StateFlow<List<NearbyAvatar>>,
    groupsCount: Int,
    recentPeopleCount: Int,
    contactsCount: Int,
    pendingFriendOfferCount: Int,
    unreadNotices: Int,
    modifier: Modifier = Modifier,
    onComposed: (() -> Unit)? = null,
    content: @Composable (nearbyCount: Int) -> Unit = { nearbyCount ->
        ThemedSegmentedSubViewBar(
            entries = entries,
            selectedId = selectedTab.name.lowercase(),
            onSelect = { selectedId ->
                PeopleHubTab.entries.firstOrNull { it.name.equals(selectedId, ignoreCase = true) }?.let(onSelectTab)
            },
            modifier = modifier,
            scrollable = true,
            labelProvider = { entry ->
                val hubTab = PeopleHubTab.entries.firstOrNull { it.name.equals(entry.id, ignoreCase = true) }
                val countSuffix = when (hubTab) {
                    PeopleHubTab.FRIENDS -> if (friendsCount > 0) " ($friendsCount)" else ""
                    PeopleHubTab.NEARBY -> if (nearbyCount > 0) " ($nearbyCount)" else ""
                    PeopleHubTab.GROUPS -> if (groupsCount > 0) " ($groupsCount)" else ""
                    PeopleHubTab.RECENT -> if (recentPeopleCount > 0) " ($recentPeopleCount)" else ""
                    PeopleHubTab.CONTACTS -> if (contactsCount > 0) " ($contactsCount)" else ""
                    null -> ""
                }
                "${entry.label}$countSuffix"
            },
            badgeCountProvider = { entry ->
                when (entry.id) {
                    PeopleHubTab.FRIENDS.name.lowercase() -> pendingFriendOfferCount
                    PeopleHubTab.GROUPS.name.lowercase() -> unreadNotices
                    else -> 0
                }
            },
            badgeTagProvider = { entry ->
                when (entry.id) {
                    PeopleHubTab.FRIENDS.name.lowercase() -> "people_tab_friends_badge"
                    PeopleHubTab.GROUPS.name.lowercase() -> "people_tab_groups_badge"
                    else -> null
                }
            },
            testTagProvider = { entry -> "people_hub_tab_${entry.id}" },
        )
    },
) {
    onComposed?.invoke()
    val nearbyState = nearbyFlow.collectAsStateWithLifecycle()
    val nearbyCount by remember(nearbyState) {
        derivedStateOf { nearbyWithIdentity(nearbyState.value).size }
    }
    content(nearbyCount)
}

@Composable
internal fun rememberPeopleTwoPaneWidthPolicy(
    host: ViewerHost,
    isTwoPaneActive: Boolean,
    onWidthPolicyChanged: ((PanelContentWidthPolicy) -> Unit)?,
    setLegacyTwoPaneActive: (ViewerHost, Boolean) -> Unit,
): PanelContentWidthPolicy {
    val activeWidthPolicy = if (isTwoPaneActive) {
        PanelContentWidthPolicy.FULL_WORKSPACE
    } else {
        PanelContentWidthPolicy.READING
    }
    val canReportMainShellWidthPolicy = !LocalEmbeddedInFloater.current && !LocalInSplitCockpitPane.current
    val latestOnWidthPolicyChanged by rememberUpdatedState(onWidthPolicyChanged)
    DisposableEffect(host, isTwoPaneActive, canReportMainShellWidthPolicy) {
        if (canReportMainShellWidthPolicy) {
            setLegacyTwoPaneActive(host, isTwoPaneActive)
        }
        onDispose {
            if (canReportMainShellWidthPolicy) {
                setLegacyTwoPaneActive(host, false)
            }
        }
    }
    DisposableEffect(activeWidthPolicy) {
        latestOnWidthPolicyChanged?.invoke(activeWidthPolicy)
        onDispose {
            latestOnWidthPolicyChanged?.invoke(PanelContentWidthPolicy.READING)
        }
    }
    return activeWidthPolicy
}

/**
 * Unified People hub uniting Friends, Nearby (Radar), Groups, Recent, and Contacts under one navigation
 * destination (phone `Tab.PEOPLE` and wide-screen `SplitCockpitPane.PEOPLE`).
 */
@Composable
fun PeopleHubScreen(host: ViewerHost) {
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val groups by host.session.groups.collectAsStateWithLifecycle()
    val recentPeople by host.visibleRecentPeople.collectAsStateWithLifecycle()
    LaunchedEffect(host) {
        host.ensureRecentPeopleHydrated()
    }
    val contacts by host.contacts.collectAsStateWithLifecycle()
    val offers by host.session.offers.collectAsStateWithLifecycle()
    val pendingFriendOfferCount = remember(offers) { offers.count { it is PendingOffer.Friend } }
    val unreadNotices by host.session.unreadNoticeCount.collectAsStateWithLifecycle()
    val autoPilot by host.session.autoPilot.collectAsStateWithLifecycle()
    val requestedSubTab by host.peopleHubTab.collectAsStateWithLifecycle()
    var selectedTab by rememberSaveable { mutableStateOf(PeopleHubTab.FRIENDS) }
    var activeChildWidthPolicy by remember { mutableStateOf(PanelContentWidthPolicy.READING) }

    LaunchedEffect(requestedSubTab) {
        requestedSubTab?.let { target ->
            selectedTab = target
            host.peopleHubTab.value = null
        }
    }
    LaunchedEffect(selectedTab) {
        host.activePeopleHubTab.value = selectedTab.name
        if (selectedTab != PeopleHubTab.FRIENDS &&
            selectedTab != PeopleHubTab.NEARBY &&
            selectedTab != PeopleHubTab.RECENT
        ) {
            activeChildWidthPolicy = PanelContentWidthPolicy.READING
        }
    }
    DisposableEffect(Unit) {
        onDispose { host.activePeopleHubTab.value = null }
    }
    val canReportMainShellWidthPolicy = !LocalEmbeddedInFloater.current && !LocalInSplitCockpitPane.current
    if (canReportMainShellWidthPolicy) {
        val reportedWidthPolicy = activeChildWidthPolicy.toSubViewBarWidthPolicy()
        DisposableEffect(host, reportedWidthPolicy) {
            host.subViews.setActiveWidthPolicy(
                ScreenSubViewRegistry.SCREEN_PEOPLE,
                reportedWidthPolicy,
            )
            onDispose {
                host.subViews.clearActiveWidthPolicy(ScreenSubViewRegistry.SCREEN_PEOPLE)
            }
        }
    }

    val localizedLabels = PeopleHubTab.entries.map { stringResource(it.labelRes) }
    val hubEntries = remember(localizedLabels) {
        PeopleHubTab.entries.mapIndexed { idx, tab ->
            val label = localizedLabels[idx]
            SubViewEntry(
                id = tab.name.lowercase(),
                label = label,
                shortLabel = label.uppercase(),
                code = (idx + 1).toString().padStart(2, '0'),
            )
        }
    }

    val dockParentTabsAtBottom = shouldDockPeopleHubParentTabsAtBottom(
        navChrome = LocalLinkpointLayout.current.navChrome,
        useStartRail = LocalShellCompactHeightPolicy.current.useStartRail,
        inSplitPane = LocalInSplitCockpitPane.current,
    )
    val imeVisible = rememberEffectiveImeVisible()
    val renderParentHubTabs: @Composable () -> Unit = {
        PeopleHubTabBar(
            entries = hubEntries,
            selectedTab = selectedTab,
            onSelectTab = { selectedTab = it },
            friendsCount = friends.size,
            nearbyFlow = host.visibleNearby,
            groupsCount = groups.size,
            recentPeopleCount = recentPeople.size,
            contactsCount = contacts.size,
            pendingFriendOfferCount = pendingFriendOfferCount,
            unreadNotices = unreadNotices,
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("people_hub_screen"),
    ) {
        if (selectedTab != PeopleHubTab.NEARBY) {
            val autoPilotStoppedMessage =
                stringResource(R.string.world_chat_status_autopilot_stopped)
            ResponsiveReadingChromeContainer(widthPolicy = activeChildWidthPolicy) {
                AutoPilotStatusBanner(
                    autoPilot = autoPilot,
                    onStop = { host.session.stopAutoPilot(autoPilotStoppedMessage) },
                )
            }
        }
        if (!dockParentTabsAtBottom) {
            ResponsiveReadingChromeContainer(
                widthPolicy = activeChildWidthPolicy,
                contentModifier = Modifier.testTag("people_hub_tab_bar_container"),
            ) {
                renderParentHubTabs()
            }
        }
        val saveableStateHolder = rememberSaveableStateHolder()
        Box(Modifier.weight(1f).fillMaxWidth()) {
            saveableStateHolder.SaveableStateProvider(selectedTab.name) {
                when (selectedTab) {
                    PeopleHubTab.FRIENDS -> FriendsScreen(
                        host = host,
                        showSubViewFilterBar = true,
                        onWidthPolicyChanged = { activeChildWidthPolicy = it },
                    )

                    PeopleHubTab.NEARBY -> RadarScreen(
                        host = host,
                        showSubViewFilterBar = true,
                        onWidthPolicyChanged = { activeChildWidthPolicy = it },
                    )

                    PeopleHubTab.GROUPS -> GroupsScreen(host, showSubViewFilterBar = true)

                    PeopleHubTab.RECENT -> RecentPeopleScreen(
                        host = host,
                        onWidthPolicyChanged = { activeChildWidthPolicy = it },
                    )

                    PeopleHubTab.CONTACTS -> ContactsScreen(host, showSubViewFilterBar = true)
                }
            }
        }
        if (dockParentTabsAtBottom && !imeVisible) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("people_hub_pipboy_bottom_tabs"),
            ) {
                ResponsiveReadingChromeContainer(
                    widthPolicy = activeChildWidthPolicy,
                    contentModifier = Modifier.testTag("people_hub_tab_bar_container"),
                ) {
                    renderParentHubTabs()
                }
            }
        }
    }
}
