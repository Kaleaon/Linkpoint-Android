package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.AvatarClassifiedDetail
import app.linkpoint.core.model.EventDirectoryInfo
import app.linkpoint.core.model.GridSearchDirectory
import app.linkpoint.core.model.GridSearchLandType
import app.linkpoint.core.model.GridSearchState
import app.linkpoint.core.model.GridSearchTab
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupProfile
import app.linkpoint.core.model.ParcelDirectoryInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AsyncLoadState
import app.linkpoint.viewer.ui.components.LinkpointAsyncStateContainer
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SkeletonCardList
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.resolveGridSearchLoadState
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
fun GridSearchScreenState.ResultsAndPaginationSection(
    columnScope: ColumnScope,
    isConnected: Boolean,
    searchState: GridSearchState,
    myGroups: List<GroupInfo>,
    showPaginationBar: Boolean,
    localizedTabLabel: String,
    supportsAdvancedFilters: Boolean,
    activeAdvancedFilterCount: Int,
    timedOutMsg: String,
    searchingTabLabel: String,
    teleportLabel: String,
    inspectLabel: String,
    profileLabel: String,
    detailsLabel: String,
    forSaleLabel: String,
    auctionLabel: String,
    mainlandLabel: String,
    estateLabel: String,
    parcelFallbackLabel: String,
    memberBadgeLabel: String,
) {
    with(columnScope) {
        val emptyClearAction: @Composable () -> Unit = {
            ThemedButton(
                onClick = ::clearSearch,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("grid_search_empty_clear"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.commerce_grid_search_clear_action))
            }
        }

        val myFriends by host.session.friends.collectAsStateWithLifecycle()
        val nearbyAvatars by host.visibleNearby.collectAsStateWithLifecycle()
        val outgoingFriendRequests by host.session.outgoingFriendRequests.collectAsStateWithLifecycle()
        val peopleFriendIds = remember(myFriends) { myFriends.mapTo(HashSet()) { it.id } }
        val filteredFriends = remember(myFriends, query) {
            filterLocalFriends(myFriends, query)
        }
        val filteredNearby = remember(nearbyAvatars, query) {
            filterLocalNearby(nearbyAvatars, query, host.session::knownName)
        }
        val peopleFriendBadgeLabel = stringResource(ViewerResourceBridge.stringResByName("social_people_badge_friend", "Friend"))
        val peopleOfferedBadgeLabel = stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_badge_offered", "Offered"))
        val peopleAddFriendLabel = stringResource(ViewerResourceBridge.stringResByName("social_people_add_friend", "Add Friend"))
        val peopleImLabel = stringResource(ViewerResourceBridge.stringResByName("social_profile_action_im", "IM"))
        val onlineStatusLabel = stringResource(ViewerResourceBridge.stringResByName("presence_status_online", "Online"))
        val offlineStatusLabel = stringResource(ViewerResourceBridge.stringResByName("presence_status_offline", "Offline"))
        val offlineHiddenStatusLabel = stringResource(FeatureWorldToolsR.string.commerce_grid_search_status_offline_hidden)
        val hostProfileLabel = stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_host_profile", "Host Profile"))
        val groupChatLabel = stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_group_chat", "Group Chat"))

        val hasShellOverlayBottom = LocalShellOverlayInsets.current.calculateBottomPadding() > 0.dp
        val look = LocalLinkpointLook.current
        val screenPadding = look.densityTokens.screenPadding
        val listSpacing = look.densityTokens.listSpacing
        val headerExtraBottomSpace = (listSpacing - look.cardStackSpacing).coerceAtLeast(0.dp)
        val unifiedScroll = app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll.current
        LazyColumn(
            modifier = (if (unifiedScroll) Modifier.heightIn(max = 360.dp) else Modifier.weight(1f))
                .fillMaxWidth()
                .testTag("grid_search_results_list"),
            contentPadding = if (hasShellOverlayBottom) {
                PaddingValues(bottom = screenPadding).withShellOverlayBottom()
            } else {
                PaddingValues()
            },
            verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
        ) {
            if (!isConnected && !isLocalPeopleScope) {
                item(key = "grid_search_reconnecting_banner") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = headerExtraBottomSpace),
                    ) {
                        SimulatorReconnectingBanner(testTag = "grid_search_reconnecting_banner")
                    }
                }
            }
            item(key = "grid_search_filter_controls") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = headerExtraBottomSpace),
                    verticalArrangement = Arrangement.spacedBy(listSpacing),
                ) {
                    FilterControlsSection(
                        isConnected = isConnected,
                        searchState = searchState,
                        localizedTabLabel = localizedTabLabel,
                        supportsAdvancedFilters = supportsAdvancedFilters,
                        activeAdvancedFilterCount = activeAdvancedFilterCount,
                    )
                }
            }

            if (showPaginationBar) {
                item(key = "grid_search_pagination_bar") {
                    val pageNumber = GridSearchDirectory.pageNumber(searchState.queryStart, tab)
                    ThemedFlowActionRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = LocalLinkpointDensity.current.microSpacing)
                            .testTag("grid_search_pagination_bar"),
                        horizontalSpacing = 8.dp,
                        verticalSpacing = 8.dp,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.CenterHorizontally),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        ThemedButton(
                            onClick = {
                                val prevStart = GridSearchDirectory.previousQueryStart(searchState.queryStart, tab)
                                submitSearch(targetQueryStart = prevStart)
                            },
                            enabled = isConnected && !searchState.searching && searchState.queryStart > 0,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("grid_search_prev_page"),
                        ) {
                            Text(stringResource(FeatureWorldToolsR.string.commerce_grid_search_previous_page))
                        }
                        ThemedInlineStatusBanner(
                            message = stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_page_number", "Page %1\$d"), pageNumber),
                            tone = StatusBadgeTone.NEUTRAL,
                            icon = null,
                            textStyle = MaterialTheme.typography.labelLarge,
                            liveRegionMode = LiveRegionMode.Polite,
                            modifier = Modifier
                                .widthIn(max = 180.dp)
                                .testTag("grid_search_page_label"),
                        )
                        ThemedButton(
                            onClick = {
                                val nextStart = GridSearchDirectory.nextQueryStart(searchState.queryStart, tab)
                                submitSearch(targetQueryStart = nextStart)
                            },
                            enabled = isConnected && !searchState.searching && searchState.hasMore,
                            variant = ThemedButtonVariant.TONAL,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("grid_search_next_page"),
                        ) {
                            Text(stringResource(FeatureWorldToolsR.string.commerce_grid_search_next_page))
                        }
                    }
                }
            }

            when (tab) {
                GridSearchTab.PLACES -> {
                    val placesState = resolveGridSearchLoadState(searchState, GridSearchTab.PLACES, searchState.places)
                    if (placesState is AsyncLoadState.Loaded) {
                        gridSearchResultsSummaryItem(count = placesState.data.size, searching = searchState.searching)
                        items(placesState.data, key = { it.parcelId }) { p ->
                            val itemKey = "place:${p.parcelId}"
                            val isInspecting = inspectingItemId == itemKey
                            val isTeleporting = teleportingItemId == itemKey
                            val openPlaceInspector: () -> Unit = {
                                if (!isInspecting) {
                                    scope.launch {
                                        inspectingItemId = itemKey
                                        statusMessage = null
                                        statusIsError = true
                                        try {
                                            var info: ParcelDirectoryInfo? = null
                                            val dispatched = runConnectedSessionAction(
                                                session = host.session,
                                                disconnectedMessage = disconnectedMsg,
                                                onDisconnected = { statusMessage = it },
                                            ) {
                                                info = host.session.requestParcelInfo(p.parcelId)
                                            }
                                            if (dispatched) {
                                                if (info != null) {
                                                    selectedPlace = info
                                                } else {
                                                    statusMessage = ctx.getString(
                                                        FeatureWorldToolsR.string.commerce_grid_search_parcel_details_unavailable,
                                                        LocaleFormatters.isolateBidi(p.name),
                                                    )
                                                }
                                            }
                                        } finally {
                                            if (inspectingItemId == itemKey) inspectingItemId = null
                                        }
                                    }
                                }
                            }
                            val trafficText = stringResource(
                                ViewerResourceBridge.stringResByName("commerce_grid_search_traffic", "Traffic: %1\$s"),
                                LocaleFormatters.formatInteger(p.dwell.roundToInt()),
                            )
                            SearchResultCard(
                                title = p.name,
                                subtitle = listOfNotNull(
                                    trafficText,
                                    forSaleLabel.takeIf { p.forSale },
                                    auctionLabel.takeIf { p.auction },
                                ).joinToString(" · "),
                                actionLabel = inspectLabel,
                                onAction = openPlaceInspector,
                                isLoading = isInspecting,
                                secondaryActionLabel = teleportLabel,
                                onSecondaryAction = { teleportToParcelFromRow(itemKey, p.parcelId) },
                                secondaryIsLoading = isTeleporting,
                                secondaryEnabled = isConnected && teleportingItemId == null && !isInspecting,
                                secondaryActionTestTag = "grid_search_place_row_teleport",
                            )
                        }
                    } else {
                        item(key = "grid_search_places_state") {
                            LinkpointAsyncStateContainer(
                                state = placesState,
                                modifier = Modifier.fillMaxWidth().padding(vertical = LocalLinkpointDensity.current.sectionSpacing),
                                loadingLabel = searchingTabLabel,
                                loadingLayout = LinkpointLoadingLayout.Block,
                                loadingContent = { label -> SkeletonCardList(contentDescription = label) },
                                idleContent = { EmptySearchHint(stringResource(FeatureWorldToolsR.string.commerce_grid_search_idle_places)) },
                                emptyMessage = stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_no_places", "No places matched your search.")),
                                emptyAction = emptyClearAction,
                                timeoutMessage = timedOutMsg,
                                onRetry = { submitSearch(targetTab = GridSearchTab.PLACES, targetQueryStart = searchState.queryStart) },
                                testTagPrefix = "grid_search_places",
                            ) {}
                        }
                    }
                }

                GridSearchTab.LAND_SALES -> {
                    val landSalesState = resolveGridSearchLoadState(
                        searchState,
                        GridSearchTab.LAND_SALES,
                        searchState.landSales,
                    )
                    if (landSalesState is AsyncLoadState.Loaded) {
                        gridSearchResultsSummaryItem(count = landSalesState.data.size, searching = searchState.searching)
                        items(landSalesState.data, key = { it.parcelId }) { parcel ->
                            val itemKey = "land:${parcel.parcelId}"
                            val isInspecting = inspectingItemId == itemKey
                            val isTeleporting = teleportingItemId == itemKey
                            val openLandInspector: () -> Unit = {
                                if (!isInspecting) {
                                    scope.launch {
                                        inspectingItemId = itemKey
                                        statusMessage = null
                                        statusIsError = true
                                        try {
                                            var info: ParcelDirectoryInfo? = null
                                            val dispatched = runConnectedSessionAction(
                                                session = host.session,
                                                disconnectedMessage = disconnectedMsg,
                                                onDisconnected = { statusMessage = it },
                                            ) {
                                                info = host.session.requestParcelInfo(parcel.parcelId)
                                            }
                                            if (dispatched) {
                                                if (info != null) {
                                                    selectedPlace = info
                                                } else {
                                                    statusMessage = ctx.getString(
                                                        FeatureWorldToolsR.string.commerce_grid_search_parcel_details_unavailable,
                                                        LocaleFormatters.isolateBidi(parcel.name),
                                                    )
                                                }
                                            }
                                        } finally {
                                            if (inspectingItemId == itemKey) inspectingItemId = null
                                        }
                                    }
                                }
                            }
                            val listingKind = when {
                                parcel.auction -> auctionLabel
                                searchState.filter.landType == GridSearchLandType.MAINLAND -> mainlandLabel
                                searchState.filter.landType == GridSearchLandType.ESTATE -> estateLabel
                                parcel.forSale -> forSaleLabel
                                else -> parcelFallbackLabel
                            }
                            SearchResultCard(
                                title = parcel.name,
                                subtitle = listOf(
                                    LocaleFormatters.formatLinden(parcel.salePrice, template = "L$%s"),
                                    stringResource(
                                        ViewerResourceBridge.stringResByName("commerce_grid_search_meta_area", "Area: %1\$s m²"),
                                        LocaleFormatters.formatInteger(parcel.actualArea),
                                    ),
                                    listingKind,
                                ).joinToString(" · "),
                                actionLabel = inspectLabel,
                                onAction = openLandInspector,
                                isLoading = isInspecting,
                                secondaryActionLabel = teleportLabel,
                                onSecondaryAction = { teleportToParcelFromRow(itemKey, parcel.parcelId) },
                                secondaryIsLoading = isTeleporting,
                                secondaryEnabled = isConnected && teleportingItemId == null && !isInspecting,
                                secondaryActionTestTag = "grid_search_land_row_teleport",
                            )
                        }
                    } else {
                        item(key = "grid_search_land_sales_state") {
                            LinkpointAsyncStateContainer(
                                state = landSalesState,
                                modifier = Modifier.fillMaxWidth().padding(vertical = LocalLinkpointDensity.current.sectionSpacing),
                                loadingLabel = searchingTabLabel,
                                loadingLayout = LinkpointLoadingLayout.Block,
                                loadingContent = { label -> SkeletonCardList(contentDescription = label) },
                                idleContent = {
                                    EmptySearchHint(stringResource(FeatureWorldToolsR.string.commerce_grid_search_idle_land_sales))
                                },
                                emptyMessage = stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_no_places", "No places matched your search.")),
                                emptyAction = emptyClearAction,
                                timeoutMessage = timedOutMsg,
                                onRetry = {
                                    submitSearch(
                                        targetTab = GridSearchTab.LAND_SALES,
                                        targetQueryStart = searchState.queryStart,
                                    )
                                },
                                testTagPrefix = "grid_search_land_sales",
                            ) {}
                        }
                    }
                }

                GridSearchTab.PEOPLE -> {
                    when (peopleScope) {
                        GridSearchPeopleScope.FRIENDS -> {
                            if (filteredFriends.isNotEmpty()) {
                                gridSearchResultsSummaryItem(count = filteredFriends.size, searching = false)
                                items(filteredFriends, key = { "friend:${it.id}" }) { friend ->
                                    val person = remember(friend) { friend.toPeopleSearchResult() }
                                    val relationship = resolvePeopleSearchRelationship(
                                        agentId = friend.id,
                                        selfId = host.session.selfId,
                                        friendIds = peopleFriendIds,
                                        outgoingFriendRequests = outgoingFriendRequests,
                                    )
                                    val statusLabel = when (friend.online) {
                                        true -> onlineStatusLabel
                                        false -> offlineStatusLabel
                                        null -> offlineHiddenStatusLabel
                                    }
                                    PeopleSearchResultRow(
                                        person = person,
                                        relationship = relationship,
                                        isConnected = isConnected,
                                        statusLabel = statusLabel,
                                        friendBadgeLabel = peopleFriendBadgeLabel,
                                        offeredBadgeLabel = peopleOfferedBadgeLabel,
                                        addFriendLabel = peopleAddFriendLabel,
                                        imLabel = peopleImLabel,
                                        profileLabel = profileLabel,
                                        onAddFriend = {},
                                        onOpenIm = {
                                            host.imTarget.value = person.agentId to person.fullName.ifBlank { "—" }
                                        },
                                        onOpenProfile = { host.openProfile(person.agentId, person.fullName) },
                                    )
                                }
                            } else {
                                item(key = "grid_search_people_friends_empty") {
                                    val emptyText = if (myFriends.isEmpty() || query.isBlank()) {
                                        stringResource(FeatureWorldToolsR.string.commerce_grid_search_empty_friends)
                                    } else {
                                        stringResource(FeatureWorldToolsR.string.commerce_grid_search_empty_friends_filtered)
                                    }
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = LocalLinkpointDensity.current.sectionSpacing)
                                            .testTag("grid_search_people_friends_empty"),
                                        verticalArrangement = Arrangement.spacedBy(listSpacing),
                                    ) {
                                        EmptySearchHint(emptyText)
                                        if (query.isNotBlank()) {
                                            emptyClearAction()
                                        }
                                    }
                                }
                            }
                        }

                        GridSearchPeopleScope.NEARBY -> {
                            if (filteredNearby.isNotEmpty()) {
                                gridSearchResultsSummaryItem(count = filteredNearby.size, searching = false)
                                items(filteredNearby, key = { "nearby:${it.id}" }) { avatar ->
                                    val fallbackName = host.session.knownName(avatar.id)
                                    val person = remember(avatar, fallbackName) {
                                        avatar.toPeopleSearchResult(fallbackName = fallbackName)
                                    }
                                    val relationship = resolvePeopleSearchRelationship(
                                        agentId = avatar.id,
                                        selfId = host.session.selfId,
                                        friendIds = peopleFriendIds,
                                        outgoingFriendRequests = outgoingFriendRequests,
                                    )
                                    val distanceMeters = avatar.distance
                                    val statusLabel = if (distanceMeters != null) {
                                        stringResource(
                                            FeatureWorldToolsR.string.commerce_grid_search_nearby_distance_status,
                                            onlineStatusLabel,
                                            LocaleFormatters.formatInteger(distanceMeters.roundToInt()),
                                        )
                                    } else {
                                        onlineStatusLabel
                                    }
                                    PeopleSearchResultRow(
                                        person = person,
                                        relationship = relationship,
                                        isConnected = isConnected,
                                        statusLabel = statusLabel,
                                        friendBadgeLabel = peopleFriendBadgeLabel,
                                        offeredBadgeLabel = peopleOfferedBadgeLabel,
                                        addFriendLabel = peopleAddFriendLabel,
                                        imLabel = peopleImLabel,
                                        profileLabel = profileLabel,
                                        onAddFriend = {
                                            if (person.agentId != host.session.selfId) {
                                                statusMessage = null
                                                statusIsError = true
                                                val dispatched = runConnectedSessionAction(
                                                    session = host.session,
                                                    disconnectedMessage = disconnectedMsg,
                                                    onDisconnected = {
                                                        statusMessage = it
                                                        statusIsError = true
                                                    },
                                                ) {
                                                    host.session.sendFriendRequest(person.agentId)
                                                }
                                                if (dispatched) {
                                                    statusMessage = ctx.getString(
                                                        ViewerResourceBridge.stringResByName("group_member_friend_request_sent", "Friend request sent to %1\$s."),
                                                        LocaleFormatters.isolateBidi(person.fullName),
                                                    )
                                                    statusIsError = false
                                                }
                                            }
                                        },
                                        onOpenIm = {
                                            host.imTarget.value = person.agentId to person.fullName.ifBlank { "—" }
                                        },
                                        onOpenProfile = { host.openProfile(person.agentId, person.fullName) },
                                    )
                                }
                            } else {
                                item(key = "grid_search_people_nearby_empty") {
                                    val emptyText = if (nearbyAvatars.isEmpty() || query.isBlank()) {
                                        stringResource(FeatureWorldToolsR.string.commerce_grid_search_empty_nearby)
                                    } else {
                                        stringResource(FeatureWorldToolsR.string.commerce_grid_search_empty_nearby_filtered)
                                    }
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = LocalLinkpointDensity.current.sectionSpacing)
                                            .testTag("grid_search_people_nearby_empty"),
                                        verticalArrangement = Arrangement.spacedBy(listSpacing),
                                    ) {
                                        EmptySearchHint(emptyText)
                                        if (query.isNotBlank()) {
                                            emptyClearAction()
                                        }
                                    }
                                }
                            }
                        }

                        GridSearchPeopleScope.GRID -> {
                            val peopleState = resolveGridSearchLoadState(searchState, GridSearchTab.PEOPLE, searchState.people)
                            if (peopleState is AsyncLoadState.Loaded) {
                                gridSearchResultsSummaryItem(count = peopleState.data.size, searching = searchState.searching)
                                items(peopleState.data, key = { it.agentId }) { person ->
                                    val relationship = resolvePeopleSearchRelationship(
                                        agentId = person.agentId,
                                        selfId = host.session.selfId,
                                        friendIds = peopleFriendIds,
                                        outgoingFriendRequests = outgoingFriendRequests,
                                    )
                                    PeopleSearchResultRow(
                                        person = person,
                                        relationship = relationship,
                                        isConnected = isConnected,
                                        statusLabel = if (person.online) onlineStatusLabel else offlineHiddenStatusLabel,
                                        friendBadgeLabel = peopleFriendBadgeLabel,
                                        offeredBadgeLabel = peopleOfferedBadgeLabel,
                                        addFriendLabel = peopleAddFriendLabel,
                                        imLabel = peopleImLabel,
                                        profileLabel = profileLabel,
                                        onAddFriend = {
                                            if (person.agentId != host.session.selfId) {
                                                statusMessage = null
                                                statusIsError = true
                                                val dispatched = runConnectedSessionAction(
                                                    session = host.session,
                                                    disconnectedMessage = disconnectedMsg,
                                                    onDisconnected = {
                                                        statusMessage = it
                                                        statusIsError = true
                                                    },
                                                ) {
                                                    host.session.sendFriendRequest(person.agentId)
                                                }
                                                if (dispatched) {
                                                    statusMessage = ctx.getString(
                                                        ViewerResourceBridge.stringResByName("group_member_friend_request_sent", "Friend request sent to %1\$s."),
                                                        LocaleFormatters.isolateBidi(person.fullName),
                                                    )
                                                    statusIsError = false
                                                }
                                            }
                                        },
                                        onOpenIm = {
                                            host.imTarget.value = person.agentId to person.fullName.ifBlank { "—" }
                                        },
                                        onOpenProfile = { host.openProfile(person.agentId, person.fullName) },
                                    )
                                }
                            } else {
                                item(key = "grid_search_people_state") {
                                    LinkpointAsyncStateContainer(
                                        state = peopleState,
                                        modifier = Modifier.fillMaxWidth().padding(vertical = LocalLinkpointDensity.current.sectionSpacing),
                                        loadingLabel = searchingTabLabel,
                                        loadingLayout = LinkpointLoadingLayout.Block,
                                        loadingContent = { label -> SkeletonCardList(contentDescription = label) },
                                        idleContent = { EmptySearchHint(stringResource(FeatureWorldToolsR.string.commerce_grid_search_idle_people)) },
                                        emptyMessage = stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_no_people", "No residents matched your search.")),
                                        emptyAction = emptyClearAction,
                                        timeoutMessage = timedOutMsg,
                                        onRetry = { submitSearch(targetTab = GridSearchTab.PEOPLE, targetQueryStart = searchState.queryStart) },
                                        testTagPrefix = "grid_search_people",
                                    ) {}
                                }
                            }
                        }
                    }
                }

                GridSearchTab.EVENTS -> {
                    val eventsState = resolveGridSearchLoadState(searchState, GridSearchTab.EVENTS, searchState.events)
                    if (eventsState is AsyncLoadState.Loaded) {
                        val sortedEvents = sortEventsResults(eventsState.data, eventsSortOrder)
                        gridSearchResultsSummaryItem(count = sortedEvents.size, searching = searchState.searching)
                        items(sortedEvents, key = { it.eventId }) { ev ->
                            val itemKey = "event:${ev.eventId}"
                            val isInspecting = inspectingItemId == itemKey
                            val openEventInspector: () -> Unit = {
                                if (!isInspecting) {
                                    scope.launch {
                                        inspectingItemId = itemKey
                                        statusMessage = null
                                        statusIsError = true
                                        try {
                                            var info: EventDirectoryInfo? = null
                                            val dispatched = runConnectedSessionAction(
                                                session = host.session,
                                                disconnectedMessage = disconnectedMsg,
                                                onDisconnected = { statusMessage = it },
                                            ) {
                                                info = host.session.requestEventInfo(ev.eventId)
                                            }
                                            if (dispatched) {
                                                val resolved = info
                                                if (resolved != null) {
                                                    selectedEvent = resolved to ev.ownerId
                                                } else {
                                                    statusMessage = ctx.getString(
                                                        FeatureWorldToolsR.string.commerce_grid_search_event_details_unavailable,
                                                        LocaleFormatters.isolateBidi(ev.name),
                                                    )
                                                }
                                            }
                                        } finally {
                                            if (inspectingItemId == itemKey) inspectingItemId = null
                                        }
                                    }
                                }
                            }
                            val hasHostOwner = ev.ownerId != Messages.NULL_UUID
                            SearchResultCard(
                                title = ev.name,
                                subtitle = ev.date.ifBlank {
                                    stringResource(
                                        FeatureWorldToolsR.string.commerce_grid_search_scheduled_event_number,
                                        LocaleFormatters.formatInteger(ev.eventId),
                                    )
                                },
                                badges = { EventResultBadges(event = ev) },
                                actionLabel = detailsLabel,
                                onAction = openEventInspector,
                                isLoading = isInspecting,
                                secondaryActionLabel = hostProfileLabel.takeIf { hasHostOwner },
                                onSecondaryAction = if (hasHostOwner) {
                                    {
                                        val hostName = host.session.knownName(ev.ownerId)
                                            ?: ctx.getString(FeatureWorldToolsR.string.commerce_grid_search_fallback_host)
                                        host.openProfile(ev.ownerId, hostName)
                                    }
                                } else {
                                    null
                                },
                                secondaryActionTestTag = "grid_search_event_row_host_profile_${ev.eventId}",
                            )
                        }
                    } else {
                        item(key = "grid_search_events_state") {
                            LinkpointAsyncStateContainer(
                                state = eventsState,
                                modifier = Modifier.fillMaxWidth().padding(vertical = LocalLinkpointDensity.current.sectionSpacing),
                                loadingLabel = searchingTabLabel,
                                loadingLayout = LinkpointLoadingLayout.Block,
                                loadingContent = { label -> SkeletonCardList(contentDescription = label) },
                                idleContent = { EmptySearchHint(stringResource(FeatureWorldToolsR.string.commerce_grid_search_idle_events)) },
                                emptyMessage = stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_no_events", "No events matched your search.")),
                                emptyAction = emptyClearAction,
                                timeoutMessage = timedOutMsg,
                                onRetry = { submitSearch(targetTab = GridSearchTab.EVENTS, targetQueryStart = searchState.queryStart) },
                                testTagPrefix = "grid_search_events",
                            ) {}
                        }
                    }
                }

                GridSearchTab.GROUPS -> {
                    val groupsState = resolveGridSearchLoadState(searchState, GridSearchTab.GROUPS, searchState.groups)
                    if (groupsState is AsyncLoadState.Loaded) {
                        val sortedGroups = sortGroupsResults(groupsState.data, groupsSortOrder)
                        gridSearchResultsSummaryItem(count = sortedGroups.size, searching = searchState.searching)
                        items(sortedGroups, key = { it.groupId }) { g ->
                            val isMember = myGroups.any { it.id == g.groupId }
                            val itemKey = "group:${g.groupId}"
                            val isInspecting = inspectingItemId == itemKey
                            val openGroupInspector: () -> Unit = {
                                if (!isInspecting) {
                                    scope.launch {
                                        inspectingItemId = itemKey
                                        statusMessage = null
                                        statusIsError = true
                                        groupJoinController.cancelFeeConfirmation()
                                        try {
                                            var profile: GroupProfile? = null
                                            val dispatched = runConnectedSessionAction(
                                                session = host.session,
                                                disconnectedMessage = disconnectedMsg,
                                                onDisconnected = { statusMessage = it },
                                            ) {
                                                profile = host.session.requestGroupProfileAsync(g.groupId)
                                            }
                                            if (dispatched) {
                                                if (profile != null) {
                                                    selectedGroup = profile
                                                } else {
                                                    statusMessage = ctx.getString(
                                                        FeatureWorldToolsR.string.commerce_grid_search_group_profile_unavailable,
                                                        LocaleFormatters.isolateBidi(g.groupName),
                                                    )
                                                }
                                            }
                                        } finally {
                                            if (inspectingItemId == itemKey) inspectingItemId = null
                                        }
                                    }
                                }
                            }
                            val membersText = pluralStringResource(
                                ViewerResourceBridge.pluralResByName("commerce_grid_search_members_count", "%1\$s member", "%1\$s members"),
                                g.members,
                                LocaleFormatters.formatInteger(g.members),
                            )
                            SearchResultCard(
                                title = g.groupName,
                                subtitle = membersText,
                                badges = if (isMember) {
                                    { GroupMemberBadge(groupId = g.groupId, memberBadgeLabel = memberBadgeLabel) }
                                } else {
                                    null
                                },
                                actionLabel = detailsLabel,
                                onAction = openGroupInspector,
                                isLoading = isInspecting,
                                secondaryActionLabel = groupChatLabel.takeIf { isMember },
                                onSecondaryAction = if (isMember) {
                                    {
                                        val _ = dispatchDirectGroupChat(
                                            host = host,
                                            context = ctx,
                                            groupId = g.groupId,
                                            groupName = g.groupName,
                                            disconnectedMessage = disconnectedMsg,
                                            onStatus = { msg, isErr ->
                                                statusMessage = msg
                                                statusIsError = isErr
                                            },
                                        )
                                    }
                                } else {
                                    null
                                },
                                secondaryEnabled = isConnected,
                                secondaryActionTestTag = "grid_search_group_row_chat_${g.groupId}",
                            )
                        }
                    } else {
                        item(key = "grid_search_groups_state") {
                            LinkpointAsyncStateContainer(
                                state = groupsState,
                                modifier = Modifier.fillMaxWidth().padding(vertical = LocalLinkpointDensity.current.sectionSpacing),
                                loadingLabel = searchingTabLabel,
                                loadingLayout = LinkpointLoadingLayout.Block,
                                loadingContent = { label -> SkeletonCardList(contentDescription = label) },
                                idleContent = { EmptySearchHint(stringResource(FeatureWorldToolsR.string.commerce_grid_search_idle_groups)) },
                                emptyMessage = stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_no_groups", "No groups matched your search.")),
                                emptyAction = emptyClearAction,
                                timeoutMessage = timedOutMsg,
                                onRetry = { submitSearch(targetTab = GridSearchTab.GROUPS, targetQueryStart = searchState.queryStart) },
                                testTagPrefix = "grid_search_groups",
                            ) {}
                        }
                    }
                }

                GridSearchTab.CLASSIFIEDS -> {
                    val classifiedsState = resolveGridSearchLoadState(
                        searchState,
                        GridSearchTab.CLASSIFIEDS,
                        searchState.classifieds,
                    )
                    if (classifiedsState is AsyncLoadState.Loaded) {
                        val sortedClassifieds = sortClassifiedsResults(classifiedsState.data, classifiedsSortOrder)
                        gridSearchResultsSummaryItem(count = sortedClassifieds.size, searching = searchState.searching)
                        items(sortedClassifieds, key = { it.classifiedId }) { c ->
                            val itemKey = "classified:${c.classifiedId}"
                            val isInspecting = inspectingItemId == itemKey
                            val listingFeeText = stringResource(
                                FeatureWorldToolsR.string.commerce_grid_search_listing_fee,
                                LocaleFormatters.formatLinden(c.priceForListing, template = "L$%s"),
                            )
                            val classifiedSubtitle = formatClassifiedCardSubtitle(
                                classified = c,
                                listingFeeText = listingFeeText,
                                createdTemplate = { ctx.getString(FeatureWorldToolsR.string.commerce_grid_search_classified_created, it) },
                                expiresTemplate = { ctx.getString(FeatureWorldToolsR.string.commerce_grid_search_classified_expires, it) },
                            )
                            SearchResultCard(
                                title = c.name,
                                subtitle = classifiedSubtitle,
                                badges = { ClassifiedResultBadges(classified = c) },
                                actionLabel = detailsLabel,
                                isLoading = isInspecting,
                                onAction = {
                                    if (!isInspecting) {
                                        scope.launch {
                                            inspectingItemId = itemKey
                                            statusMessage = null
                                            statusIsError = true
                                            try {
                                                var detail: AvatarClassifiedDetail? = null
                                                val dispatched = runConnectedSessionAction(
                                                    session = host.session,
                                                    disconnectedMessage = disconnectedMsg,
                                                    onDisconnected = { statusMessage = it },
                                                ) {
                                                    detail = host.session.requestClassifiedDetail(c.classifiedId)
                                                }
                                                if (dispatched) {
                                                    if (detail != null) {
                                                        selectedClassified = detail
                                                    } else {
                                                        statusMessage = ctx.getString(
                                                            FeatureWorldToolsR.string.commerce_grid_search_classified_details_unavailable,
                                                        )
                                                    }
                                                }
                                            } finally {
                                                if (inspectingItemId == itemKey) inspectingItemId = null
                                            }
                                        }
                                    }
                                },
                            )
                        }
                    } else {
                        item(key = "grid_search_classifieds_state") {
                            LinkpointAsyncStateContainer(
                                state = classifiedsState,
                                modifier = Modifier.fillMaxWidth().padding(vertical = LocalLinkpointDensity.current.sectionSpacing),
                                loadingLabel = searchingTabLabel,
                                loadingLayout = LinkpointLoadingLayout.Block,
                                loadingContent = { label -> SkeletonCardList(contentDescription = label) },
                                idleContent = { EmptySearchHint(stringResource(FeatureWorldToolsR.string.commerce_grid_search_idle_classifieds)) },
                                emptyMessage = stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_no_classifieds", "No classifieds matched your search.")),
                                emptyAction = emptyClearAction,
                                timeoutMessage = timedOutMsg,
                                onRetry = { submitSearch(targetTab = GridSearchTab.CLASSIFIEDS, targetQueryStart = searchState.queryStart) },
                                testTagPrefix = "grid_search_classifieds",
                            ) {}
                        }
                    }
                }
            }
        }
    }
}

private fun LazyListScope.gridSearchResultsSummaryItem(
    count: Int,
    searching: Boolean,
) {
    if (searching || count <= 0) return
    item(key = "grid_search_results_summary") {
        ThemedInlineStatusBanner(
            message = pluralStringResource(
                FeatureWorldToolsR.plurals.commerce_grid_search_results_count,
                count,
                LocaleFormatters.formatInteger(count),
            ),
            tone = StatusBadgeTone.NEUTRAL,
            textStyle = MaterialTheme.typography.labelMedium,
            liveRegionMode = LiveRegionMode.Polite,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("grid_search_results_summary"),
        )
    }
}

@Composable
private fun EmptySearchHint(text: String) {
    ThemedInlineStatusBanner(
        message = text,
        tone = StatusBadgeTone.NEUTRAL,
        textStyle = MaterialTheme.typography.bodySmall,
        liveRegionMode = LiveRegionMode.Polite,
        modifier = Modifier
            .padding(vertical = LocalLinkpointDensity.current.cardPadding)
            .testTag("grid_search_empty_hint"),
    )
}
