package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.AvatarClassifiedDetail
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.EventDirectoryInfo
import app.linkpoint.core.model.GridSearchEventDateMode
import app.linkpoint.core.model.GridSearchFilter
import app.linkpoint.core.model.GridSearchLandType
import app.linkpoint.core.model.GridSearchSortOrder
import app.linkpoint.core.model.GridSearchState
import app.linkpoint.core.model.GridSearchTab
import app.linkpoint.core.model.GroupProfile
import app.linkpoint.core.model.MaturityRating
import app.linkpoint.core.model.ParcelDirectoryInfo
import app.linkpoint.core.tools.SecondLifeTime
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.calendar.CalendarEventDraft
import app.linkpoint.viewer.calendar.EventReminderStore
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.effectiveFontScale
import app.linkpoint.viewer.ui.components.LocalEmbeddedInFloater
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

val SECOND_LIFE_TIME_ZONE: ZoneId = SecondLifeTime.ZONE

fun stepEventDayOffset(currentOffset: Int, deltaDays: Int): Int = (currentOffset + deltaDays).coerceIn(
    GridSearchFilter.EVENT_DAY_OFFSET_MIN,
    GridSearchFilter.EVENT_DAY_OFFSET_MAX,
)

fun formatEventSearchDateSlt(
    dayOffset: Int,
    clock: Clock = Clock.system(SECOND_LIFE_TIME_ZONE),
    locale: Locale = Locale.getDefault(),
): String {
    val safeOffset = dayOffset.coerceIn(
        GridSearchFilter.EVENT_DAY_OFFSET_MIN,
        GridSearchFilter.EVENT_DAY_OFFSET_MAX,
    )
    val sltDate = LocalDate.now(clock.withZone(SECOND_LIFE_TIME_ZONE)).plusDays(safeOffset.toLong())
    return LocaleFormatters.formatLocalizedDate(sltDate, "EEE, MMM d", locale)
}

@StringRes
private fun GridSearchTab.localizedLabelRes(): Int = when (this) {
    GridSearchTab.PLACES -> UiComponentsR.string.commerce_grid_search_section_places
    GridSearchTab.LAND_SALES -> UiComponentsR.string.commerce_grid_search_section_land_sales
    GridSearchTab.EVENTS -> UiComponentsR.string.commerce_grid_search_section_events
    GridSearchTab.GROUPS -> UiComponentsR.string.commerce_grid_search_section_groups
    GridSearchTab.PEOPLE -> UiComponentsR.string.commerce_grid_search_section_people
    GridSearchTab.CLASSIFIEDS -> UiComponentsR.string.commerce_grid_search_section_classifieds
}

/**
 * Theme-matched Second Life / OpenSim Grid Directory Search (Places, Land Sales, Events, Groups, People, Classifieds).
 */
class GridSearchScreenState(
    val host: ViewerHost,
    val ctx: android.content.Context,
    val scope: kotlinx.coroutines.CoroutineScope,
    queryState: MutableState<String>,
    filtersExpandedState: MutableState<Boolean>,
    includeGeneralState: MutableState<Boolean>,
    includeModerateState: MutableState<Boolean>,
    includeAdultState: MutableState<Boolean>,
    placeCategoryState: MutableIntState,
    eventCategoryState: MutableIntState,
    eventDateModeState: MutableState<GridSearchEventDateMode>,
    eventDayOffsetState: MutableIntState,
    classifiedCategoryState: MutableIntState,
    landTypeState: MutableState<GridSearchLandType>,
    maxPriceTextState: MutableState<String>,
    minAreaTextState: MutableState<String>,
    sortOrderState: MutableState<GridSearchSortOrder>,
    regionFilterState: MutableState<String>,
    regionDraftState: MutableState<String>,
    initialTab: GridSearchTab,
    placesSortOrderState: MutableState<GridSearchSortOrder> = mutableStateOf(GridSearchSortOrder.DWELL_DESC),
    eventsSortOrderState: MutableState<GridSearchEventsSortOrder> = mutableStateOf(GridSearchEventsSortOrder.SOONEST),
    groupsSortOrderState: MutableState<GridSearchGroupsSortOrder> = mutableStateOf(GridSearchGroupsSortOrder.MEMBERS_DESC),
    classifiedsSortOrderState: MutableState<GridSearchClassifiedsSortOrder> = mutableStateOf(GridSearchClassifiedsSortOrder.LISTING_FEE_DESC),
    peopleScopeState: MutableState<GridSearchPeopleScope> = mutableStateOf(GridSearchPeopleScope.GRID),
) {
    var tab by mutableStateOf(initialTab)
    var moderateAllowed by mutableStateOf(true)
    var adultAllowed by mutableStateOf(true)
    var disconnectedMsg by mutableStateOf("")
    var searchFailedMsg by mutableStateOf("")
    var teleportFailedMsg by mutableStateOf("")
    var parcelTeleportAction: suspend (UUID) -> Boolean = { host.session.teleportToParcel(it) }
    var currentFilter by mutableStateOf(GridSearchFilter())

    var query by queryState
    var lastRequestedTab by mutableStateOf(initialTab)
    var filtersExpanded by filtersExpandedState
    var includeGeneral by includeGeneralState
    var includeModerate by includeModerateState
    var includeAdult by includeAdultState
    var placeCategory by placeCategoryState
    var eventCategory by eventCategoryState
    var eventDateMode by eventDateModeState
    var eventDayOffset by eventDayOffsetState
    var classifiedCategory by classifiedCategoryState
    var landType by landTypeState
    var maxPriceText by maxPriceTextState
    var minAreaText by minAreaTextState
    var sortOrder by sortOrderState
    var placesSortOrder by placesSortOrderState
    var eventsSortOrder by eventsSortOrderState
    var groupsSortOrder by groupsSortOrderState
    var classifiedsSortOrder by classifiedsSortOrderState
    var peopleScope by peopleScopeState
    var regionFilter by regionFilterState
    var categoryMenuOpen by mutableStateOf(false)
    var sortMenuOpen by mutableStateOf(false)
    var regionDialogOpen by mutableStateOf(false)

    val isLocalPeopleScope: Boolean
        get() = tab == GridSearchTab.PEOPLE && peopleScope != GridSearchPeopleScope.GRID

    fun activeServerSortOrder(targetTab: GridSearchTab = tab): GridSearchSortOrder = when (targetTab) {
        GridSearchTab.PLACES -> placesSortOrder
        GridSearchTab.LAND_SALES -> sortOrder
        else -> GridSearchSortOrder.DEFAULT
    }
    var regionDraft by regionDraftState
    var eventReminderDraft by mutableStateOf<CalendarEventDraft?>(null)
    var selectedPlace by mutableStateOf<ParcelDirectoryInfo?>(null)
    var selectedEvent by mutableStateOf<Pair<EventDirectoryInfo, UUID>?>(null)
    var selectedGroup by mutableStateOf<GroupProfile?>(null)
    val groupJoinController = GroupJoinController()
    var selectedClassified by mutableStateOf<AvatarClassifiedDetail?>(null)
    var inspectingItemId by mutableStateOf<String?>(null)
    var teleportingItemId by mutableStateOf<String?>(null)
    var statusMessage by mutableStateOf<String?>(null)
    var statusIsError by mutableStateOf(true)
    var showExactAlarmSettingsAction by mutableStateOf(false)

    fun teleportToParcelFromRow(itemKey: String, parcelId: UUID) {
        if (teleportingItemId != null) return
        scope.launch {
            teleportingItemId = itemKey
            statusMessage = null
            statusIsError = true
            showExactAlarmSettingsAction = false
            try {
                var teleported = true
                val dispatched = runConnectedSessionAction(
                    session = host.session,
                    disconnectedMessage = disconnectedMsg,
                    onDisconnected = { statusMessage = it },
                ) {
                    teleported = try {
                        parcelTeleportAction(parcelId)
                    } catch (err: CancellationException) {
                        throw err
                    } catch (err: IllegalStateException) {
                        throw err
                    } catch (err: Exception) {
                        statusMessage = err.toUserFacingError(ctx, fallbackMessage = teleportFailedMsg)
                        true
                    }
                }
                if (dispatched && !teleported && statusMessage == null) {
                    statusMessage = teleportFailedMsg
                }
            } finally {
                if (teleportingItemId == itemKey) teleportingItemId = null
            }
        }
    }

    fun submitSearch(
        targetTab: GridSearchTab = tab,
        targetQueryStart: Int = 0,
        general: Boolean = includeGeneral,
        moderate: Boolean = includeModerate,
        adult: Boolean = includeAdult,
        placesCat: Int = placeCategory,
        eventsCat: Int = eventCategory,
        targetEventDateMode: GridSearchEventDateMode = eventDateMode,
        targetEventDayOffset: Int = eventDayOffset,
        classifiedsCat: Int = classifiedCategory,
        targetLandType: GridSearchLandType = landType,
        targetMaxPrice: Int? = maxPriceText.toIntOrNull(),
        targetMinArea: Int? = minAreaText.toIntOrNull(),
        targetSortOrder: GridSearchSortOrder = activeServerSortOrder(targetTab),
        region: String = regionFilter,
    ) {
        if (targetTab == GridSearchTab.PEOPLE && peopleScope != GridSearchPeopleScope.GRID) {
            return
        }
        statusMessage = null
        statusIsError = true
        val effectiveFilter = currentFilter.copy(
            includeGeneral = general,
            includeModerate = moderate && moderateAllowed,
            includeAdult = adult && adultAllowed,
            placeCategory = placesCat,
            eventCategory = eventsCat,
            eventDateMode = targetEventDateMode,
            eventDayOffset = targetEventDayOffset,
            classifiedCategory = classifiedsCat,
            landType = targetLandType,
            maxPrice = targetMaxPrice,
            minArea = targetMinArea,
            sortOrder = targetSortOrder,
            queryStart = targetQueryStart,
        ).normalized()
        val _ = runConnectedSessionAction(
            session = host.session,
            disconnectedMessage = disconnectedMsg,
            onDisconnected = { statusMessage = it },
        ) {
            try {
                host.session.searchDirectory(
                    tab = targetTab,
                    query = query,
                    filter = effectiveFilter,
                    queryStart = targetQueryStart,
                    regionFilter = region,
                )
            } catch (err: IllegalStateException) {
                throw err
            } catch (err: Exception) {
                statusMessage = err.toUserFacingError(ctx, fallbackMessage = searchFailedMsg)
            }
        }
    }

    fun updateMaturity(general: Boolean, moderate: Boolean, adult: Boolean): GridSearchFilter {
        val normalized = currentFilter.withMaturity(
            general = general,
            moderate = moderate && moderateAllowed,
            adult = adult && adultAllowed,
        )
        includeGeneral = normalized.includeGeneral
        includeModerate = normalized.includeModerate
        includeAdult = normalized.includeAdult
        return normalized
    }

    fun clearSearch() {
        query = ""
        statusMessage = null
        if (!isLocalPeopleScope) {
            host.session.clearGridSearch()
        }
    }
}

@Composable
fun GridSearchScreen(
    host: ViewerHost,
    onTeleportToParcel: suspend (UUID) -> Boolean = { host.session.teleportToParcel(it) },
) {
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val accountMaturity by host.session.accountMaturity.collectAsStateWithLifecycle()
    val activeMaturityLimit = accountMaturity.current
    val moderateAllowed = activeMaturityLimit?.allows(MaturityRating.MODERATE) ?: true
    val adultAllowed = activeMaturityLimit?.allows(MaturityRating.ADULT) ?: true
    val disconnectedMsg = stringResource(ViewerResourceBridge.stringResByName("shell_reconnecting_action_unavailable", "Reconnecting to simulator. Please wait until connected."))
    val searchState by host.session.gridSearch.collectAsStateWithLifecycle()
    val myGroups by host.session.groups.collectAsStateWithLifecycle()
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activeSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_SEARCH] ?: "places"
    val isWebSubView = activeSubView == "web"
    val isDestinationsSubView = activeSubView == "destinations"
    val resolvedDirectoryTab = when (activeSubView) {
        "places" -> GridSearchTab.PLACES
        "land_sales" -> GridSearchTab.LAND_SALES
        "events" -> GridSearchTab.EVENTS
        "groups" -> GridSearchTab.GROUPS
        "people" -> GridSearchTab.PEOPLE
        "classifieds" -> GridSearchTab.CLASSIFIEDS
        else -> null
    }
    val activeGrid by host.activeGrid.collectAsStateWithLifecycle()
    val destinationsUrl = remember(activeGrid) { PlacesUiLogic.destinationsUrlForGrid(activeGrid) }
    val webSearchUrl = remember(activeGrid) { PlacesUiLogic.searchUrlForGrid(activeGrid) }
    val destinationsWebController = rememberSlurlWebViewController()
    val webSearchController = rememberSlurlWebViewController()
    val tab = resolvedDirectoryTab ?: GridSearchTab.PLACES
    val queryState = rememberSaveable { mutableStateOf(searchState.query) }
    val filtersExpandedState = rememberSaveable { mutableStateOf(false) }
    val includeGeneralState = rememberSaveable { mutableStateOf(searchState.filter.includeGeneral) }
    val includeModerateState = rememberSaveable { mutableStateOf(searchState.filter.includeModerate) }
    val includeAdultState = rememberSaveable { mutableStateOf(searchState.filter.includeAdult) }
    val placeCategoryState = rememberSaveable { mutableIntStateOf(searchState.filter.placeCategory) }
    val eventCategoryState = rememberSaveable { mutableIntStateOf(searchState.filter.eventCategory) }
    val eventDateModeState = rememberSaveable { mutableStateOf(searchState.filter.eventDateMode) }
    val eventDayOffsetState = rememberSaveable { mutableIntStateOf(searchState.filter.eventDayOffset) }
    val classifiedCategoryState = rememberSaveable { mutableIntStateOf(searchState.filter.classifiedCategory) }
    val landTypeState = rememberSaveable { mutableStateOf(searchState.filter.landType) }
    val maxPriceTextState = rememberSaveable { mutableStateOf(searchState.filter.maxPrice?.toString().orEmpty()) }
    val minAreaTextState = rememberSaveable { mutableStateOf(searchState.filter.minArea?.toString().orEmpty()) }
    val sortOrderState = rememberSaveable {
        mutableStateOf(
            if (searchState.tab == GridSearchTab.LAND_SALES && searchState.filter.sortOrder != GridSearchSortOrder.DWELL_DESC) {
                searchState.filter.sortOrder
            } else {
                GridSearchSortOrder.DEFAULT
            },
        )
    }
    val placesSortOrderState = rememberSaveable {
        mutableStateOf(
            if (searchState.tab == GridSearchTab.PLACES && searchState.filter.sortOrder in PLACES_SORT_OPTIONS) {
                searchState.filter.sortOrder
            } else {
                GridSearchSortOrder.DWELL_DESC
            },
        )
    }
    val eventsSortOrderState = rememberSaveable { mutableStateOf(GridSearchEventsSortOrder.SOONEST) }
    val groupsSortOrderState = rememberSaveable { mutableStateOf(GridSearchGroupsSortOrder.MEMBERS_DESC) }
    val classifiedsSortOrderState = rememberSaveable { mutableStateOf(GridSearchClassifiedsSortOrder.LISTING_FEE_DESC) }
    val peopleScopeState = rememberSaveable { mutableStateOf(GridSearchPeopleScope.GRID) }
    val regionFilterState = rememberSaveable { mutableStateOf(searchState.regionFilter) }
    val regionDraftState = rememberSaveable { mutableStateOf(searchState.regionFilter) }
    val ctx = LocalContext.current
    val activeGridScope by host.activeGridCacheKey.collectAsStateWithLifecycle()
    val savedReminders by remember(ctx, activeGridScope) {
        EventReminderStore.observe(ctx, gridScope = activeGridScope)
    }.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val timedOutMsg = stringResource(ViewerResourceBridge.stringResByName("grid_search_timed_out", "Search timed out waiting for the grid. Try again."))
    val searchFailedMsg = stringResource(ViewerResourceBridge.stringResByName("grid_search_failed", "Search could not be started. Please try again."))
    val teleportFailedMsg = stringResource(FeatureWorldToolsR.string.my_land_teleport_failed)
    val teleportLabel = stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_teleport", "Teleport"))
    val localizedTabLabel = stringResource(tab.localizedLabelRes())
    val searchingTabLabel = stringResource(UiComponentsR.string.commerce_grid_search_searching, localizedTabLabel)
    val inspectLabel = stringResource(UiComponentsR.string.commerce_grid_search_action_inspect)
    val profileLabel = stringResource(UiComponentsR.string.commerce_grid_search_action_profile)
    val detailsLabel = stringResource(UiComponentsR.string.commerce_grid_search_action_details)
    val forSaleLabel = stringResource(UiComponentsR.string.commerce_grid_search_badge_for_sale)
    val auctionLabel = stringResource(UiComponentsR.string.commerce_grid_search_badge_auction)
    val mainlandLabel = stringResource(UiComponentsR.string.commerce_grid_search_land_type_mainland)
    val estateLabel = stringResource(UiComponentsR.string.commerce_grid_search_land_type_estate)
    val parcelFallbackLabel = stringResource(UiComponentsR.string.commerce_grid_search_fallback_parcel)
    val memberBadgeLabel = stringResource(UiComponentsR.string.commerce_grid_search_badge_member)

    val state = remember(host, ctx, scope) {
        GridSearchScreenState(
            host = host,
            ctx = ctx,
            scope = scope,
            queryState = queryState,
            filtersExpandedState = filtersExpandedState,
            includeGeneralState = includeGeneralState,
            includeModerateState = includeModerateState,
            includeAdultState = includeAdultState,
            placeCategoryState = placeCategoryState,
            eventCategoryState = eventCategoryState,
            eventDateModeState = eventDateModeState,
            eventDayOffsetState = eventDayOffsetState,
            classifiedCategoryState = classifiedCategoryState,
            landTypeState = landTypeState,
            maxPriceTextState = maxPriceTextState,
            minAreaTextState = minAreaTextState,
            sortOrderState = sortOrderState,
            regionFilterState = regionFilterState,
            regionDraftState = regionDraftState,
            initialTab = tab,
            placesSortOrderState = placesSortOrderState,
            eventsSortOrderState = eventsSortOrderState,
            groupsSortOrderState = groupsSortOrderState,
            classifiedsSortOrderState = classifiedsSortOrderState,
            peopleScopeState = peopleScopeState,
        )
    }
    if (resolvedDirectoryTab != null) {
        state.tab = resolvedDirectoryTab
    }
    state.moderateAllowed = moderateAllowed
    state.adultAllowed = adultAllowed
    state.disconnectedMsg = disconnectedMsg
    state.searchFailedMsg = searchFailedMsg
    state.teleportFailedMsg = teleportFailedMsg
    state.parcelTeleportAction = onTeleportToParcel

    with(state) {
        val computedFilter = remember(
            includeGeneral,
            includeModerate,
            includeAdult,
            moderateAllowed,
            adultAllowed,
            placeCategory,
            eventCategory,
            eventDateMode,
            eventDayOffset,
            classifiedCategory,
            landType,
            maxPriceText,
            minAreaText,
            sortOrder,
            placesSortOrder,
            tab,
        ) {
            GridSearchFilter(
                includeGeneral = includeGeneral,
                includeModerate = includeModerate && moderateAllowed,
                includeAdult = includeAdult && adultAllowed,
                placeCategory = placeCategory,
                eventCategory = eventCategory,
                eventDateMode = eventDateMode,
                eventDayOffset = eventDayOffset,
                classifiedCategory = classifiedCategory,
                landType = landType,
                maxPrice = maxPriceText.toIntOrNull(),
                minArea = minAreaText.toIntOrNull(),
                sortOrder = activeServerSortOrder(tab),
            ).normalized()
        }
        currentFilter = computedFilter
        val supportsAdvancedFilters = tab == GridSearchTab.LAND_SALES
        val activeAdvancedFilterCount = remember(landType, maxPriceText, minAreaText, sortOrder) {
            var count = 0
            if (landType != GridSearchLandType.ALL) count++
            if ((maxPriceText.toIntOrNull() ?: 0) > 0) count++
            if ((minAreaText.toIntOrNull() ?: 0) > 0) count++
            if (sortOrder != GridSearchSortOrder.DEFAULT && sortOrder != GridSearchSortOrder.DWELL_DESC) count++
            count
        }

        LaunchedEffect(isConnected) {
            if (isConnected && statusMessage == disconnectedMsg) {
                statusMessage = null
            }
        }

        LaunchedEffect(moderateAllowed, adultAllowed) {
            val clampedModerate = includeModerate && moderateAllowed
            val clampedAdult = includeAdult && adultAllowed
            if (clampedModerate != includeModerate || clampedAdult != includeAdult) {
                val normalized = currentFilter.withMaturity(
                    general = includeGeneral,
                    moderate = clampedModerate,
                    adult = clampedAdult,
                )
                includeGeneral = normalized.includeGeneral
                includeModerate = normalized.includeModerate
                includeAdult = normalized.includeAdult
            }
        }

        LaunchedEffect(isDestinationsSubView, isWebSubView, tab) {
            if (!isDestinationsSubView && !isWebSubView && tab != lastRequestedTab) {
                lastRequestedTab = tab
                categoryMenuOpen = false
                sortMenuOpen = false
                filtersExpanded = false
                if (!isLocalPeopleScope && (query.isNotBlank() || tab == GridSearchTab.LAND_SALES)) {
                    submitSearch(targetTab = tab, targetQueryStart = 0)
                }
            }
        }

        val currentTabHasResults = when (tab) {
            GridSearchTab.PLACES -> searchState.places.isNotEmpty()
            GridSearchTab.LAND_SALES -> searchState.landSales.isNotEmpty()
            GridSearchTab.EVENTS -> searchState.events.isNotEmpty()
            GridSearchTab.GROUPS -> searchState.groups.isNotEmpty()
            GridSearchTab.PEOPLE -> searchState.people.isNotEmpty()
            GridSearchTab.CLASSIFIEDS -> searchState.classifieds.isNotEmpty()
        }
        val showPaginationBar = !isLocalPeopleScope &&
            searchState.tab == tab &&
            (currentTabHasResults || searchState.queryStart > 0)
        val shellOverlayBottomPadding = LocalShellOverlayInsets.current.calculateBottomPadding()
        val hasShellOverlayBottom = shellOverlayBottomPadding > 0.dp
        val screenPadding = LocalLinkpointLook.current.densityTokens.screenPadding
        val contentWidthPolicy =
            if (
                (isDestinationsSubView && destinationsUrl.isNotBlank()) ||
                (isWebSubView && webSearchUrl.isNotBlank())
            ) {
                PanelContentWidthPolicy.FULL_WORKSPACE
            } else {
                PanelContentWidthPolicy.READING
            }
        val embeddedInFloater = LocalEmbeddedInFloater.current
        ResponsiveScreenContainer(
            modifier = Modifier.fillMaxSize(),
            widthPolicy = contentWidthPolicy,
            contentPadding = when {
                embeddedInFloater -> PaddingValues(0.dp)
                hasShellOverlayBottom -> PaddingValues(start = screenPadding, top = screenPadding, end = screenPadding)
                else -> null
            },
        ) {
            ThemedToolPanel(
                title = stringResource(UiComponentsR.string.commerce_grid_search_title),
                subtitle = stringResource(UiComponentsR.string.commerce_grid_search_subtitle),
                embeddedInFloater = embeddedInFloater,
                widthPolicy = contentWidthPolicy,
                modifier = Modifier.fillMaxSize().testTag("grid_search_screen"),
            ) {
                if (isWebSubView) {
                    if (webSearchUrl.isBlank()) {
                        WebSearchEmptyState(
                            gridLabel = activeGrid.label,
                            shellOverlayBottomPadding = shellOverlayBottomPadding,
                            onSwitchToPlaces = {
                                host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "places")
                            },
                        )
                    } else {
                        WebSearchPane(
                            host = host,
                            activeGrid = activeGrid,
                            searchBaseUrl = webSearchUrl,
                            accountMaturity = activeMaturityLimit,
                            controller = webSearchController,
                            onSlurlSelected = { dest ->
                                host.pendingTeleportPrompt.value = dest
                            },
                            modifier = Modifier.padding(bottom = shellOverlayBottomPadding),
                        )
                    }
                } else if (isDestinationsSubView) {
                    if (destinationsUrl.isBlank()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .compactChromeAdaptiveVerticalScroll(columnScope = this, fill = true)
                                .padding(
                                    top = LocalLinkpointDensity.current.menuItemVerticalPadding,
                                    bottom = LocalLinkpointDensity.current.menuItemVerticalPadding +
                                        shellOverlayBottomPadding,
                                )
                                .testTag("grid_search_destinations_empty_state"),
                            verticalArrangement = Arrangement.spacedBy(
                                LocalLinkpointLook.current.densityTokens.listSpacing,
                            ),
                        ) {
                            Text(
                                text = stringResource(ViewerResourceBridge.stringResByName("dest_guide_empty_title", "No Destination Guide")),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.linkpointHeading(),
                            )
                            Text(
                                text = stringResource(ViewerResourceBridge.stringResByName("dest_guide_empty_body", "%1\$s does not publish a Destination Guide URL. Use Grid Search or Teleport to explore regions."), activeGrid.label),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            ThemedButton(
                                onClick = {
                                    host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "places")
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("grid_search_destinations_switch_places"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Search,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.compactSpacing))
                                Text(
                                    text = stringResource(
                                        UiComponentsR.string.commerce_grid_search_search,
                                        stringResource(UiComponentsR.string.commerce_grid_search_section_places),
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    } else {
                        DestinationsGuidePane(
                            host = host,
                            activeGrid = activeGrid,
                            destinationsUrl = destinationsUrl,
                            reloadKey = "grid-search-destinations-${activeGrid.key}",
                            controller = destinationsWebController,
                            onSlurlSelected = { dest ->
                                host.pendingTeleportPrompt.value = dest
                            },
                            paneTestTag = "grid_search_destinations_pane",
                            backButtonTestTag = "grid_search_destinations_back",
                            reloadButtonTestTag = "grid_search_destinations_reload",
                            webViewTestTag = "grid_search_destinations_webview",
                            modifier = Modifier.padding(bottom = shellOverlayBottomPadding),
                        )
                    }
                } else {
                    ResultsAndPaginationSection(
                        columnScope = this,
                        isConnected = isConnected,
                        searchState = searchState,
                        myGroups = myGroups,
                        showPaginationBar = showPaginationBar,
                        localizedTabLabel = localizedTabLabel,
                        supportsAdvancedFilters = supportsAdvancedFilters,
                        activeAdvancedFilterCount = activeAdvancedFilterCount,
                        timedOutMsg = timedOutMsg,
                        searchingTabLabel = searchingTabLabel,
                        teleportLabel = teleportLabel,
                        inspectLabel = inspectLabel,
                        profileLabel = profileLabel,
                        detailsLabel = detailsLabel,
                        forSaleLabel = forSaleLabel,
                        auctionLabel = auctionLabel,
                        mainlandLabel = mainlandLabel,
                        estateLabel = estateLabel,
                        parcelFallbackLabel = parcelFallbackLabel,
                        memberBadgeLabel = memberBadgeLabel,
                    )
                }
            }
        }

        RegionAndPlaceInspectorSheets(
            isConnected = isConnected,
            searchState = searchState,
            parcelFallbackLabel = parcelFallbackLabel,
            teleportLabel = teleportLabel,
        )
        EventInspectorSheetSection(
            isConnected = isConnected,
            savedReminders = savedReminders,
            activeGridScope = activeGridScope,
            teleportLabel = teleportLabel,
        )
        GroupAndSecondarySheetsSection(
            isConnected = isConnected,
            myGroups = myGroups,
            savedReminders = savedReminders,
            activeGridScope = activeGridScope,
            teleportLabel = teleportLabel,
        )
    }
}

private val GRID_SEARCH_STACK_WIDTH_THRESHOLD_DP = 420.dp
private val GRID_SEARCH_ADVANCED_STACK_WIDTH_THRESHOLD_DP = 480.dp
private const val GRID_SEARCH_STACK_FONT_SCALE_THRESHOLD = 1.3f

fun shouldStackGridSearchControls(
    measuredWidthDp: Dp?,
    fontScale: Float,
    supportsAdvancedFilters: Boolean,
    largeTypeEnabled: Boolean = false,
): Boolean {
    if (effectiveFontScale(fontScale, largeTypeEnabled) >= GRID_SEARCH_STACK_FONT_SCALE_THRESHOLD) return true
    val width = measuredWidthDp ?: return false
    val threshold = if (supportsAdvancedFilters) {
        GRID_SEARCH_ADVANCED_STACK_WIDTH_THRESHOLD_DP
    } else {
        GRID_SEARCH_STACK_WIDTH_THRESHOLD_DP
    }
    return width < threshold
}

@Composable
fun GridSearchScreenState.SearchQueryTextField(
    searchState: GridSearchState,
    localizedTabLabel: String,
    modifier: Modifier = Modifier,
) {
    val inputLabel = when {
        tab == GridSearchTab.PEOPLE && peopleScope == GridSearchPeopleScope.FRIENDS ->
            stringResource(FeatureWorldToolsR.string.commerce_grid_search_people_filter_friends)

        tab == GridSearchTab.PEOPLE && peopleScope == GridSearchPeopleScope.NEARBY ->
            stringResource(FeatureWorldToolsR.string.commerce_grid_search_people_filter_nearby)

        else ->
            stringResource(UiComponentsR.string.commerce_grid_search_search, localizedTabLabel)
    }
    val showClearButton = if (isLocalPeopleScope) {
        query.isNotEmpty()
    } else {
        query.isNotEmpty() || searchState.hasSearched || searchState.searching
    }
    ThemedTextField(
        value = query,
        onValueChange = {
            query = it
            statusMessage = null
        },
        label = { Text(inputLabel) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(
            onSearch = {
                if (!isLocalPeopleScope && !searchState.searching) submitSearch(targetQueryStart = 0)
            },
        ),
        trailingIcon = if (showClearButton) {
            {
                ThemedIconButton(
                    onClick = { clearSearch() },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("grid_search_clear"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = stringResource(UiComponentsR.string.commerce_grid_search_clear),
                    )
                }
            }
        } else {
            null
        },
        modifier = modifier.worldTextInputFocus(host.worldInput).testTag("grid_search_input"),
    )
}

@Composable
fun GridSearchScreenState.SearchActionButtons(
    isConnected: Boolean,
    searchState: GridSearchState,
    supportsAdvancedFilters: Boolean,
    activeAdvancedFilterCount: Int,
) {
    if (!isLocalPeopleScope) {
        ThemedButton(
            onClick = { submitSearch(targetTab = tab, targetQueryStart = 0) },
            enabled = isConnected && !searchState.searching,
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("grid_search_submit"),
        ) {
            Icon(LinkpointIcons.Action.Search, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
            Text(stringResource(UiComponentsR.string.commerce_grid_search_find))
        }
    }
    if (supportsAdvancedFilters) {
        ThemedButton(
            onClick = { filtersExpanded = !filtersExpanded },
            variant = if (filtersExpanded || activeAdvancedFilterCount > 0) {
                ThemedButtonVariant.TONAL
            } else {
                ThemedButtonVariant.OUTLINED
            },
            stateDescription = stringResource(
                if (filtersExpanded) {
                    ViewerResourceBridge.stringResByName("settings_panel_state_expanded", "Expanded")
                } else {
                    ViewerResourceBridge.stringResByName("settings_panel_state_collapsed", "Collapsed")
                },
            ),
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("grid_search_filter_toggle"),
        ) {
            Text(
                if (activeAdvancedFilterCount > 0) {
                    stringResource(UiComponentsR.string.commerce_grid_search_filters_count, activeAdvancedFilterCount)
                } else {
                    stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_filters", "Filters"))
                },
            )
            Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
            Icon(
                imageVector = if (filtersExpanded) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ExpandMore,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
