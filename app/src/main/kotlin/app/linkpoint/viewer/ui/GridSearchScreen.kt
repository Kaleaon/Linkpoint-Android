package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.AvatarClassifiedDetail
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.EventDirectoryInfo
import app.linkpoint.core.model.GridSearchCategories
import app.linkpoint.core.model.GridSearchDirectory
import app.linkpoint.core.model.GridSearchEventDateMode
import app.linkpoint.core.model.GridSearchFilter
import app.linkpoint.core.model.GridSearchLandType
import app.linkpoint.core.model.GridSearchPlaceCategory
import app.linkpoint.core.model.GridSearchSortOrder
import app.linkpoint.core.model.GridSearchState
import app.linkpoint.core.model.GridSearchTab
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupProfile
import app.linkpoint.core.model.MaturityRating
import app.linkpoint.core.model.ParcelDirectoryInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.calendar.CalendarEventDraft
import app.linkpoint.viewer.calendar.EventCalendarIntents
import app.linkpoint.viewer.calendar.EventReminderScheduler
import app.linkpoint.viewer.calendar.EventReminderStore
import app.linkpoint.viewer.calendar.ScheduledEventReminder
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.effectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.AsyncLoadState
import app.linkpoint.viewer.ui.components.EntityActionButtonStyle
import app.linkpoint.viewer.ui.components.LinkpointAsyncStateContainer
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.SkeletonCardList
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedEntityActionButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.resolveGridSearchLoadState
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

internal val SECOND_LIFE_TIME_ZONE: ZoneId = ZoneId.of("America/Los_Angeles")

internal fun stepEventDayOffset(currentOffset: Int, deltaDays: Int): Int = (currentOffset + deltaDays).coerceIn(
    GridSearchFilter.EVENT_DAY_OFFSET_MIN,
    GridSearchFilter.EVENT_DAY_OFFSET_MAX,
)

internal fun formatEventSearchDateSlt(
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
    GridSearchTab.PLACES -> R.string.commerce_grid_search_section_places
    GridSearchTab.LAND_SALES -> R.string.commerce_grid_search_section_land_sales
    GridSearchTab.EVENTS -> R.string.commerce_grid_search_section_events
    GridSearchTab.GROUPS -> R.string.commerce_grid_search_section_groups
    GridSearchTab.PEOPLE -> R.string.commerce_grid_search_section_people
    GridSearchTab.CLASSIFIEDS -> R.string.commerce_grid_search_section_classifieds
}

/**
 * Theme-matched Second Life / OpenSim Grid Directory Search (Places, Land Sales, Events, Groups, People, Classifieds).
 */
private class GridSearchScreenState(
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
) {
    var tab by mutableStateOf(initialTab)
    var moderateAllowed by mutableStateOf(true)
    var adultAllowed by mutableStateOf(true)
    var disconnectedMsg by mutableStateOf("")
    var searchFailedMsg by mutableStateOf("")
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
    var regionFilter by regionFilterState
    var categoryMenuOpen by mutableStateOf(false)
    var regionDialogOpen by mutableStateOf(false)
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
            try {
                val _ = runConnectedSessionAction(
                    session = host.session,
                    disconnectedMessage = disconnectedMsg,
                    onDisconnected = { statusMessage = it },
                ) {
                    val _ = host.session.teleportToParcel(parcelId)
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
        targetSortOrder: GridSearchSortOrder = sortOrder,
        region: String = regionFilter,
    ) {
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
        host.session.clearGridSearch()
    }
}

@Composable
fun GridSearchScreen(host: ViewerHost) {
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val accountMaturity by host.session.accountMaturity.collectAsStateWithLifecycle()
    val activeMaturityLimit = accountMaturity.current
    val moderateAllowed = activeMaturityLimit?.allows(MaturityRating.MODERATE) ?: true
    val adultAllowed = activeMaturityLimit?.allows(MaturityRating.ADULT) ?: true
    val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
    val searchState by host.session.gridSearch.collectAsStateWithLifecycle()
    val myGroups by host.session.groups.collectAsStateWithLifecycle()
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activeSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_SEARCH] ?: "places"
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
    val destinationsWebController = rememberSlurlWebViewController()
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
    val sortOrderState = rememberSaveable { mutableStateOf(searchState.filter.sortOrder) }
    val regionFilterState = rememberSaveable { mutableStateOf(searchState.regionFilter) }
    val regionDraftState = rememberSaveable { mutableStateOf(searchState.regionFilter) }
    val ctx = LocalContext.current
    val activeGridScope by host.activeGridCacheKey.collectAsStateWithLifecycle()
    val savedReminders by remember(ctx, activeGridScope) {
        EventReminderStore.observe(ctx, gridScope = activeGridScope)
    }.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val timedOutMsg = stringResource(R.string.grid_search_timed_out)
    val searchFailedMsg = stringResource(R.string.grid_search_failed)
    val teleportLabel = stringResource(R.string.commerce_grid_search_teleport)
    val localizedTabLabel = stringResource(tab.localizedLabelRes())
    val searchingTabLabel = stringResource(R.string.commerce_grid_search_searching, localizedTabLabel)
    val inspectLabel = stringResource(R.string.commerce_grid_search_action_inspect)
    val profileLabel = stringResource(R.string.commerce_grid_search_action_profile)
    val detailsLabel = stringResource(R.string.commerce_grid_search_action_details)
    val forSaleLabel = stringResource(R.string.commerce_grid_search_badge_for_sale)
    val auctionLabel = stringResource(R.string.commerce_grid_search_badge_auction)
    val mainlandLabel = stringResource(R.string.commerce_grid_search_land_type_mainland)
    val estateLabel = stringResource(R.string.commerce_grid_search_land_type_estate)
    val parcelFallbackLabel = stringResource(R.string.commerce_grid_search_fallback_parcel)
    val memberBadgeLabel = stringResource(R.string.commerce_grid_search_badge_member)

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
        )
    }
    if (resolvedDirectoryTab != null) {
        state.tab = resolvedDirectoryTab
    }
    state.moderateAllowed = moderateAllowed
    state.adultAllowed = adultAllowed
    state.disconnectedMsg = disconnectedMsg
    state.searchFailedMsg = searchFailedMsg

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
                sortOrder = sortOrder,
            ).normalized()
        }
        currentFilter = computedFilter
        val supportsAdvancedFilters = tab == GridSearchTab.LAND_SALES
        val activeAdvancedFilterCount = remember(landType, maxPriceText, minAreaText, sortOrder) {
            var count = 0
            if (landType != GridSearchLandType.ALL) count++
            if ((maxPriceText.toIntOrNull() ?: 0) > 0) count++
            if ((minAreaText.toIntOrNull() ?: 0) > 0) count++
            if (sortOrder != GridSearchSortOrder.DEFAULT) count++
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

        LaunchedEffect(isDestinationsSubView, tab) {
            if (!isDestinationsSubView && tab != lastRequestedTab) {
                lastRequestedTab = tab
                categoryMenuOpen = false
                filtersExpanded = false
                if (query.isNotBlank() || tab == GridSearchTab.LAND_SALES) {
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
        val showPaginationBar = searchState.tab == tab && (currentTabHasResults || searchState.queryStart > 0)
        val shellOverlayBottomPadding = LocalShellOverlayInsets.current.calculateBottomPadding()
        val hasShellOverlayBottom = shellOverlayBottomPadding > 0.dp
        val screenPadding = LocalLinkpointLook.current.densityTokens.screenPadding
        val contentWidthPolicy = if (isDestinationsSubView && destinationsUrl.isNotBlank()) {
            PanelContentWidthPolicy.FULL_WORKSPACE
        } else {
            PanelContentWidthPolicy.READING
        }
        ResponsiveScreenContainer(
            modifier = Modifier.fillMaxSize(),
            widthPolicy = contentWidthPolicy,
            contentPadding = if (hasShellOverlayBottom) {
                PaddingValues(start = screenPadding, top = screenPadding, end = screenPadding)
            } else {
                null
            },
        ) {
            ThemedToolPanel(
                title = stringResource(R.string.commerce_grid_search_title),
                subtitle = stringResource(R.string.commerce_grid_search_subtitle),
                widthPolicy = contentWidthPolicy,
                modifier = Modifier.fillMaxSize().testTag("grid_search_screen"),
            ) {
                if (isDestinationsSubView) {
                    if (destinationsUrl.isBlank()) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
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
                                text = stringResource(R.string.dest_guide_empty_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.linkpointHeading(),
                            )
                            Text(
                                text = stringResource(R.string.dest_guide_empty_body, activeGrid.label),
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
                                        R.string.commerce_grid_search_search,
                                        stringResource(R.string.commerce_grid_search_section_places),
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

internal fun shouldStackGridSearchControls(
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
private fun GridSearchScreenState.SearchQueryTextField(
    searchState: GridSearchState,
    localizedTabLabel: String,
    modifier: Modifier = Modifier,
) {
    ThemedTextField(
        value = query,
        onValueChange = {
            query = it
            statusMessage = null
        },
        label = { Text(stringResource(R.string.commerce_grid_search_search, localizedTabLabel)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(
            onSearch = {
                if (!searchState.searching) submitSearch(targetQueryStart = 0)
            },
        ),
        trailingIcon = if (query.isNotEmpty() || searchState.hasSearched || searchState.searching) {
            {
                ThemedIconButton(
                    onClick = { clearSearch() },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("grid_search_clear"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = stringResource(R.string.commerce_grid_search_clear),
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
private fun GridSearchScreenState.SearchActionButtons(
    isConnected: Boolean,
    searchState: GridSearchState,
    supportsAdvancedFilters: Boolean,
    activeAdvancedFilterCount: Int,
) {
    ThemedButton(
        onClick = { submitSearch(targetTab = tab, targetQueryStart = 0) },
        enabled = isConnected && !searchState.searching,
        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("grid_search_submit"),
    ) {
        Icon(LinkpointIcons.Action.Search, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(4.dp))
        Text(stringResource(R.string.commerce_grid_search_find))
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
                    R.string.settings_panel_state_expanded
                } else {
                    R.string.settings_panel_state_collapsed
                },
            ),
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("grid_search_filter_toggle"),
        ) {
            Text(
                if (activeAdvancedFilterCount > 0) {
                    stringResource(R.string.commerce_grid_search_filters_count, activeAdvancedFilterCount)
                } else {
                    stringResource(R.string.commerce_grid_search_filters)
                },
            )
            Spacer(Modifier.width(4.dp))
            Icon(
                imageVector = if (filtersExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun GridSearchScreenState.FilterControlsSection(
    isConnected: Boolean,
    searchState: GridSearchState,
    localizedTabLabel: String,
    supportsAdvancedFilters: Boolean,
    activeAdvancedFilterCount: Int,
) {
    val density = LocalDensity.current
    var measuredWidthDp by remember { mutableStateOf<Dp?>(null) }
    val stackControls = shouldStackGridSearchControls(
        measuredWidthDp = measuredWidthDp,
        fontScale = currentEffectiveFontScale(),
        supportsAdvancedFilters = supportsAdvancedFilters,
    )

    // Measure panel width with onSizeChanged rather than BoxWithConstraints (SubcomposeLayout)
    // so IntrinsicSize.Min parents such as LCARS PanelSpineContainer can measure safely.
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .onSizeChanged { size ->
                if (size.width > 0) {
                    val widthDp = with(density) { size.width.toDp() }
                    if (measuredWidthDp != widthDp) {
                        measuredWidthDp = widthDp
                    }
                }
            },
    ) {
        if (stackControls) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                SearchQueryTextField(
                    searchState = searchState,
                    localizedTabLabel = localizedTabLabel,
                    modifier = Modifier.fillMaxWidth(),
                )
                ThemedFlowActionRow {
                    SearchActionButtons(
                        isConnected = isConnected,
                        searchState = searchState,
                        supportsAdvancedFilters = supportsAdvancedFilters,
                        activeAdvancedFilterCount = activeAdvancedFilterCount,
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                SearchQueryTextField(
                    searchState = searchState,
                    localizedTabLabel = localizedTabLabel,
                    modifier = Modifier.weight(1f),
                )
                SearchActionButtons(
                    isConnected = isConnected,
                    searchState = searchState,
                    supportsAdvancedFilters = supportsAdvancedFilters,
                    activeAdvancedFilterCount = activeAdvancedFilterCount,
                )
            }
        }
    }

    AnimatedVisibility(visible = filtersExpanded && supportsAdvancedFilters) {
        ThemedSurface(
            shape = MaterialTheme.shapes.medium,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            border = LocalLinkpointLook.current.borderStroke(color = MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("grid_search_filter_drawer"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(LocalLinkpointLook.current.densityTokens.cardPadding),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                val density = LocalLinkpointLook.current.densityTokens
                Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2)) {
                    Text(
                        text = stringResource(R.string.commerce_grid_search_land_type),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        for (lt in GridSearchLandType.entries) {
                            ThemedHudChip(
                                label = stringResource(lt.labelRes()),
                                selected = landType == lt,
                                role = Role.RadioButton,
                                onClick = { landType = lt },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("grid_search_filter_land_type_${lt.name.lowercase()}"),
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    ThemedTextField(
                        value = maxPriceText,
                        onValueChange = { maxPriceText = it.filter(Char::isDigit) },
                        label = { Text(stringResource(R.string.commerce_grid_search_max_price)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .weight(1f)
                            .worldTextInputFocus(host.worldInput)
                            .testTag("grid_search_filter_max_price"),
                    )
                    ThemedTextField(
                        value = minAreaText,
                        onValueChange = { minAreaText = it.filter(Char::isDigit) },
                        label = { Text(stringResource(R.string.commerce_grid_search_min_area)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .weight(1f)
                            .worldTextInputFocus(host.worldInput)
                            .testTag("grid_search_filter_min_area"),
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2)) {
                    Text(
                        text = stringResource(R.string.commerce_grid_search_sort),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    ThemedFlowActionRow(
                        modifier = Modifier.selectableGroup(),
                        horizontalSpacing = 6.dp,
                    ) {
                        val landSorts = listOf(
                            GridSearchSortOrder.DEFAULT,
                            GridSearchSortOrder.PRICE_ASC,
                            GridSearchSortOrder.PRICE_DESC,
                            GridSearchSortOrder.PER_METER_ASC,
                            GridSearchSortOrder.AREA_DESC,
                            GridSearchSortOrder.NAME_ASC,
                        )
                        for (order in landSorts) {
                            ThemedHudChip(
                                label = stringResource(order.labelRes()),
                                selected = sortOrder == order,
                                role = Role.RadioButton,
                                onClick = { sortOrder = order },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("grid_search_filter_sort_${order.name.lowercase()}"),
                            )
                        }
                    }
                }
                ThemedFlowActionRow(
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing, Alignment.End),
                    verticalSpacing = density.listSpacing,
                ) {
                    ThemedButton(
                        onClick = {
                            landType = GridSearchLandType.ALL
                            maxPriceText = ""
                            minAreaText = ""
                            sortOrder = GridSearchSortOrder.DEFAULT
                            submitSearch(
                                targetTab = GridSearchTab.LAND_SALES,
                                targetQueryStart = 0,
                                targetLandType = GridSearchLandType.ALL,
                                targetMaxPrice = null,
                                targetMinArea = null,
                                targetSortOrder = GridSearchSortOrder.DEFAULT,
                            )
                        },
                        enabled = !searchState.searching &&
                            (activeAdvancedFilterCount > 0 || maxPriceText.isNotEmpty() || minAreaText.isNotEmpty()),
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("grid_search_filter_reset"),
                    ) {
                        Text(stringResource(R.string.commerce_grid_search_reset_filters))
                    }
                    ThemedButton(
                        onClick = {
                            filtersExpanded = false
                            submitSearch(
                                targetTab = GridSearchTab.LAND_SALES,
                                targetQueryStart = 0,
                            )
                        },
                        enabled = isConnected && !searchState.searching,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("grid_search_filter_apply"),
                    ) {
                        Text(stringResource(R.string.commerce_grid_search_apply_filters))
                    }
                }
            }
        }
    }

    if (tab != GridSearchTab.PEOPLE) {
        val anyLabel = stringResource(R.string.commerce_grid_search_category_any)
        ThemedFlowActionRow(
            modifier = Modifier.testTag("grid_search_filter_row"),
            horizontalSpacing = 6.dp,
        ) {
            ThemedHudChip(
                label = stringResource(R.string.commerce_grid_search_maturity_g_short),
                checked = includeGeneral,
                accessibilityLabel = stringResource(R.string.commerce_grid_search_maturity_general),
                onClick = {
                    val next = updateMaturity(!includeGeneral, includeModerate, includeAdult)
                    if (query.isNotBlank() || searchState.hasSearched || tab == GridSearchTab.LAND_SALES) {
                        submitSearch(
                            targetQueryStart = 0,
                            general = next.includeGeneral,
                            moderate = next.includeModerate,
                            adult = next.includeAdult,
                        )
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("grid_search_maturity_g"),
            )
            ThemedHudChip(
                label = stringResource(R.string.commerce_grid_search_maturity_m_short),
                checked = includeModerate && moderateAllowed,
                enabled = moderateAllowed,
                accessibilityLabel = stringResource(R.string.commerce_grid_search_maturity_moderate),
                onClick = {
                    val next = updateMaturity(includeGeneral, !includeModerate, includeAdult)
                    if (query.isNotBlank() || searchState.hasSearched || tab == GridSearchTab.LAND_SALES) {
                        submitSearch(
                            targetQueryStart = 0,
                            general = next.includeGeneral,
                            moderate = next.includeModerate,
                            adult = next.includeAdult,
                        )
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("grid_search_maturity_m"),
            )
            ThemedHudChip(
                label = stringResource(R.string.commerce_grid_search_maturity_a_short),
                checked = includeAdult && adultAllowed,
                enabled = adultAllowed,
                accessibilityLabel = stringResource(R.string.commerce_grid_search_maturity_adult),
                onClick = {
                    val next = updateMaturity(includeGeneral, includeModerate, !includeAdult)
                    if (query.isNotBlank() || searchState.hasSearched || tab == GridSearchTab.LAND_SALES) {
                        submitSearch(
                            targetQueryStart = 0,
                            general = next.includeGeneral,
                            moderate = next.includeModerate,
                            adult = next.includeAdult,
                        )
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("grid_search_maturity_a"),
            )

            if (tab == GridSearchTab.PLACES || tab == GridSearchTab.EVENTS || tab == GridSearchTab.CLASSIFIEDS) {
                val selectedCategoryLabel = when (tab) {
                    GridSearchTab.PLACES -> stringResource(GridSearchPlaceCategory.fromId(placeCategory).labelRes())

                    GridSearchTab.EVENTS -> {
                        if (eventCategory == GridSearchFilter.EVENT_CATEGORY_ALL) {
                            anyLabel
                        } else {
                            GridSearchCategories.EVENTS
                                .firstOrNull { it.id == eventCategory }
                                ?.label
                                ?: anyLabel
                        }
                    }

                    else -> {
                        if (classifiedCategory.toLong() == GridSearchDirectory.CLASSIFIED_CATEGORY_ANY) {
                            anyLabel
                        } else {
                            stringResource(ClassifiedCategory.fromId(classifiedCategory).labelRes)
                        }
                    }
                }
                val isCategoryFiltered = when (tab) {
                    GridSearchTab.PLACES -> placeCategory != GridSearchDirectory.PLACE_CATEGORY_ANY
                    GridSearchTab.EVENTS -> eventCategory != GridSearchFilter.EVENT_CATEGORY_ALL
                    else -> classifiedCategory.toLong() != GridSearchDirectory.CLASSIFIED_CATEGORY_ANY
                }
                Box {
                    ThemedHudChip(
                        label = stringResource(R.string.commerce_grid_search_category_chip, selectedCategoryLabel),
                        active = isCategoryFiltered,
                        stateDescription = selectedCategoryLabel,
                        onClick = { categoryMenuOpen = true },
                        trailingContent = {
                            Icon(
                                imageVector = Icons.Filled.ArrowDropDown,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("grid_search_category_chip"),
                    )
                    ThemedDropdownMenu(
                        expanded = categoryMenuOpen,
                        onDismissRequest = { categoryMenuOpen = false },
                    ) {
                        when (tab) {
                            GridSearchTab.PLACES -> {
                                for (cat in GridSearchPlaceCategory.entries) {
                                    ThemedDropdownMenuItem(
                                        text = { Text(stringResource(cat.labelRes())) },
                                        onClick = {
                                            categoryMenuOpen = false
                                            placeCategory = cat.id
                                            if (query.isNotBlank() || searchState.hasSearched) {
                                                submitSearch(targetQueryStart = 0, placesCat = cat.id)
                                            }
                                        },
                                    )
                                }
                            }

                            GridSearchTab.EVENTS -> {
                                for (cat in GridSearchCategories.EVENTS) {
                                    val optionLabel = if (cat.id == GridSearchFilter.EVENT_CATEGORY_ALL) {
                                        anyLabel
                                    } else {
                                        cat.label
                                    }
                                    ThemedDropdownMenuItem(
                                        text = { Text(optionLabel) },
                                        onClick = {
                                            categoryMenuOpen = false
                                            eventCategory = cat.id
                                            if (query.isNotBlank() || searchState.hasSearched) {
                                                submitSearch(targetQueryStart = 0, eventsCat = cat.id)
                                            }
                                        },
                                    )
                                }
                            }

                            else -> {
                                ThemedDropdownMenuItem(
                                    text = { Text(anyLabel) },
                                    onClick = {
                                        categoryMenuOpen = false
                                        classifiedCategory = GridSearchFilter.CLASSIFIED_CATEGORY_ALL
                                        if (query.isNotBlank() || searchState.hasSearched) {
                                            submitSearch(
                                                targetQueryStart = 0,
                                                classifiedsCat = GridSearchFilter.CLASSIFIED_CATEGORY_ALL,
                                            )
                                        }
                                    },
                                )
                                for (cat in ClassifiedCategory.entries) {
                                    ThemedDropdownMenuItem(
                                        text = { Text(stringResource(cat.labelRes)) },
                                        onClick = {
                                            categoryMenuOpen = false
                                            classifiedCategory = cat.id
                                            if (query.isNotBlank() || searchState.hasSearched) {
                                                submitSearch(
                                                    targetQueryStart = 0,
                                                    classifiedsCat = cat.id,
                                                )
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (tab == GridSearchTab.PLACES) {
                val regionLabel = regionFilter.ifBlank { anyLabel }
                ThemedHudChip(
                    label = stringResource(R.string.commerce_grid_search_region_chip, regionLabel),
                    active = regionFilter.isNotBlank(),
                    stateDescription = regionLabel,
                    onClick = {
                        regionDraft = regionFilter
                        regionDialogOpen = true
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("grid_search_region_chip"),
                )
            }
        }

        if (tab == GridSearchTab.EVENTS) {
            val eventDateSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("grid_search_event_date_controls"),
                verticalArrangement = Arrangement.spacedBy(eventDateSpacing),
            ) {
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(eventDateSpacing),
                    verticalArrangement = Arrangement.spacedBy(eventDateSpacing, Alignment.CenterVertically),
                ) {
                    ThemedHudChip(
                        label = stringResource(R.string.commerce_grid_search_event_date_mode_upcoming),
                        selected = eventDateMode == GridSearchEventDateMode.UPCOMING,
                        role = Role.RadioButton,
                        enabled = !searchState.searching,
                        onClick = {
                            val changed = eventDateMode != GridSearchEventDateMode.UPCOMING
                            eventDateMode = GridSearchEventDateMode.UPCOMING
                            if (changed && isConnected) {
                                submitSearch(
                                    targetQueryStart = 0,
                                    targetEventDateMode = GridSearchEventDateMode.UPCOMING,
                                    targetEventDayOffset = eventDayOffset,
                                )
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("grid_search_event_date_mode_upcoming"),
                    )
                    ThemedHudChip(
                        label = stringResource(R.string.commerce_grid_search_event_date_mode_by_date),
                        selected = eventDateMode == GridSearchEventDateMode.BY_DATE,
                        role = Role.RadioButton,
                        enabled = !searchState.searching,
                        onClick = {
                            val changed = eventDateMode != GridSearchEventDateMode.BY_DATE
                            eventDateMode = GridSearchEventDateMode.BY_DATE
                            if (changed && isConnected) {
                                submitSearch(
                                    targetQueryStart = 0,
                                    targetEventDateMode = GridSearchEventDateMode.BY_DATE,
                                    targetEventDayOffset = eventDayOffset,
                                )
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("grid_search_event_date_mode_by_date"),
                    )
                    if (eventDateMode == GridSearchEventDateMode.BY_DATE) {
                        val sltDateText = remember(eventDayOffset) {
                            formatEventSearchDateSlt(eventDayOffset)
                        }
                        Text(
                            text = stringResource(
                                R.string.commerce_grid_search_event_date_slt,
                                LocaleFormatters.isolateBidi(sltDateText),
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .align(Alignment.CenterVertically)
                                .testTag("grid_search_event_date_readout"),
                        )
                    }
                }

                if (eventDateMode == GridSearchEventDateMode.BY_DATE) {
                    val canStepDays = isConnected && !searchState.searching
                    ThemedFlowActionRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("grid_search_event_day_row"),
                        horizontalSpacing = 6.dp,
                    ) {
                        ThemedHudChip(
                            label = stringResource(R.string.commerce_grid_search_event_day_previous),
                            selected = false,
                            enabled = canStepDays && eventDayOffset > GridSearchFilter.EVENT_DAY_OFFSET_MIN,
                            onClick = {
                                val nextOffset = stepEventDayOffset(eventDayOffset, -1)
                                eventDayOffset = nextOffset
                                submitSearch(
                                    targetQueryStart = 0,
                                    targetEventDateMode = GridSearchEventDateMode.BY_DATE,
                                    targetEventDayOffset = nextOffset,
                                )
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("grid_search_event_day_previous"),
                        )
                        ThemedHudChip(
                            label = stringResource(R.string.commerce_grid_search_event_day_today),
                            selected = eventDayOffset == 0,
                            enabled = canStepDays,
                            onClick = {
                                eventDayOffset = 0
                                submitSearch(
                                    targetQueryStart = 0,
                                    targetEventDateMode = GridSearchEventDateMode.BY_DATE,
                                    targetEventDayOffset = 0,
                                )
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("grid_search_event_day_today"),
                        )
                        ThemedHudChip(
                            label = stringResource(R.string.commerce_grid_search_event_day_next),
                            selected = false,
                            enabled = canStepDays && eventDayOffset < GridSearchFilter.EVENT_DAY_OFFSET_MAX,
                            onClick = {
                                val nextOffset = stepEventDayOffset(eventDayOffset, 1)
                                eventDayOffset = nextOffset
                                submitSearch(
                                    targetQueryStart = 0,
                                    targetEventDateMode = GridSearchEventDateMode.BY_DATE,
                                    targetEventDayOffset = nextOffset,
                                )
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("grid_search_event_day_next"),
                        )
                    }
                }
            }
        }
    }

    statusMessage?.let { msg ->
        ThemedInlineStatusBanner(
            message = msg,
            tone = if (statusIsError) StatusBadgeTone.ERROR else StatusBadgeTone.PRIMARY,
            icon = if (statusIsError) LinkpointIcons.Status.BadgeAlert else LinkpointIcons.Status.Confirm,
            textStyle = MaterialTheme.typography.labelMedium,
            modifier = Modifier.testTag("grid_search_status_message"),
            bottomAction = if (showExactAlarmSettingsAction) {
                {
                    ThemedButton(
                        onClick = { val _ = EventReminderScheduler.openExactAlarmSettings(ctx) },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("grid_search_exact_alarm_settings_button"),
                    ) {
                        Text(stringResource(R.string.event_reminder_exact_alarm_settings_action))
                    }
                }
            } else {
                null
            },
        )
    }
}

@Composable
private fun GridSearchScreenState.ResultsAndPaginationSection(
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
                Text(stringResource(R.string.commerce_grid_search_clear_action))
            }
        }

        val myFriends by host.session.friends.collectAsStateWithLifecycle()
        val outgoingFriendRequests by host.session.outgoingFriendRequests.collectAsStateWithLifecycle()
        val peopleFriendIds = remember(myFriends) { myFriends.mapTo(HashSet()) { it.id } }
        val peopleFriendBadgeLabel = stringResource(R.string.social_people_badge_friend)
        val peopleOfferedBadgeLabel = stringResource(R.string.commerce_grid_search_badge_offered)
        val peopleAddFriendLabel = stringResource(R.string.social_people_add_friend)
        val peopleImLabel = stringResource(R.string.social_profile_action_im)
        val onlineStatusLabel = stringResource(R.string.presence_status_online)
        val offlineHiddenStatusLabel = stringResource(R.string.commerce_grid_search_status_offline_hidden)

        val hasShellOverlayBottom = LocalShellOverlayInsets.current.calculateBottomPadding() > 0.dp
        val look = LocalLinkpointLook.current
        val screenPadding = look.densityTokens.screenPadding
        val listSpacing = look.densityTokens.listSpacing
        val headerExtraBottomSpace = (listSpacing - look.cardStackSpacing).coerceAtLeast(0.dp)
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag("grid_search_results_list"),
            contentPadding = if (hasShellOverlayBottom) {
                PaddingValues(bottom = screenPadding).withShellOverlayBottom()
            } else {
                PaddingValues()
            },
            verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
        ) {
            if (!isConnected) {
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
                            .padding(top = 4.dp)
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
                            Text(stringResource(R.string.commerce_grid_search_previous_page))
                        }
                        Text(
                            text = stringResource(R.string.commerce_grid_search_page_number, pageNumber),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .linkpointPoliteStatus()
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
                            Text(stringResource(R.string.commerce_grid_search_next_page))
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
                                                        R.string.commerce_grid_search_parcel_details_unavailable,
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
                                R.string.commerce_grid_search_traffic,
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
                                idleContent = { EmptySearchHint(stringResource(R.string.commerce_grid_search_idle_places)) },
                                emptyMessage = stringResource(R.string.commerce_grid_search_no_places),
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
                                                        R.string.commerce_grid_search_parcel_details_unavailable,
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
                                        R.string.commerce_grid_search_meta_area,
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
                                    EmptySearchHint(stringResource(R.string.commerce_grid_search_idle_land_sales))
                                },
                                emptyMessage = stringResource(R.string.commerce_grid_search_no_places),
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
                                                R.string.group_member_friend_request_sent,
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
                                idleContent = { EmptySearchHint(stringResource(R.string.commerce_grid_search_idle_people)) },
                                emptyMessage = stringResource(R.string.commerce_grid_search_no_people),
                                emptyAction = emptyClearAction,
                                timeoutMessage = timedOutMsg,
                                onRetry = { submitSearch(targetTab = GridSearchTab.PEOPLE, targetQueryStart = searchState.queryStart) },
                                testTagPrefix = "grid_search_people",
                            ) {}
                        }
                    }
                }

                GridSearchTab.EVENTS -> {
                    val eventsState = resolveGridSearchLoadState(searchState, GridSearchTab.EVENTS, searchState.events)
                    if (eventsState is AsyncLoadState.Loaded) {
                        gridSearchResultsSummaryItem(count = eventsState.data.size, searching = searchState.searching)
                        items(eventsState.data, key = { it.eventId }) { ev ->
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
                                                        R.string.commerce_grid_search_event_details_unavailable,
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
                            SearchResultCard(
                                title = ev.name,
                                subtitle = ev.date.ifBlank {
                                    stringResource(
                                        R.string.commerce_grid_search_scheduled_event_number,
                                        LocaleFormatters.formatInteger(ev.eventId),
                                    )
                                },
                                actionLabel = detailsLabel,
                                onAction = openEventInspector,
                                isLoading = isInspecting,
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
                                idleContent = { EmptySearchHint(stringResource(R.string.commerce_grid_search_idle_events)) },
                                emptyMessage = stringResource(R.string.commerce_grid_search_no_events),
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
                        gridSearchResultsSummaryItem(count = groupsState.data.size, searching = searchState.searching)
                        items(groupsState.data, key = { it.groupId }) { g ->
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
                                                        R.string.commerce_grid_search_group_profile_unavailable,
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
                                R.plurals.commerce_grid_search_members_count,
                                g.members,
                                LocaleFormatters.formatInteger(g.members),
                            )
                            SearchResultCard(
                                title = g.groupName,
                                subtitle = listOfNotNull(
                                    membersText,
                                    memberBadgeLabel.takeIf { isMember },
                                ).joinToString(" · "),
                                actionLabel = detailsLabel,
                                onAction = openGroupInspector,
                                isLoading = isInspecting,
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
                                idleContent = { EmptySearchHint(stringResource(R.string.commerce_grid_search_idle_groups)) },
                                emptyMessage = stringResource(R.string.commerce_grid_search_no_groups),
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
                        gridSearchResultsSummaryItem(count = classifiedsState.data.size, searching = searchState.searching)
                        items(classifiedsState.data, key = { it.classifiedId }) { c ->
                            val itemKey = "classified:${c.classifiedId}"
                            val isInspecting = inspectingItemId == itemKey
                            SearchResultCard(
                                title = c.name,
                                subtitle = stringResource(
                                    R.string.commerce_grid_search_listing_fee,
                                    LocaleFormatters.formatLinden(c.priceForListing, template = "L$%s"),
                                ),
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
                                                            R.string.commerce_grid_search_classified_details_unavailable,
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
                                idleContent = { EmptySearchHint(stringResource(R.string.commerce_grid_search_idle_classifieds)) },
                                emptyMessage = stringResource(R.string.commerce_grid_search_no_classifieds),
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

@Composable
private fun GridSearchScreenState.RegionAndPlaceInspectorSheets(
    isConnected: Boolean,
    searchState: GridSearchState,
    parcelFallbackLabel: String,
    teleportLabel: String,
) {
    if (regionDialogOpen) {
        ThemedDialog(
            title = stringResource(R.string.commerce_grid_search_region_dialog_title),
            subtitle = stringResource(R.string.commerce_grid_search_region_dialog_subtitle),
            onDismissRequest = { regionDialogOpen = false },
            maxWidth = 460.dp,
            modifier = Modifier.testTag("grid_search_region_dialog"),
        ) {
            ThemedTextField(
                value = regionDraft,
                onValueChange = { regionDraft = it },
                label = { Text(stringResource(R.string.commerce_grid_search_region_input_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        val nextRegion = regionDraft.trim()
                        regionFilter = nextRegion
                        regionDialogOpen = false
                        if (query.isNotBlank() || searchState.hasSearched) {
                            submitSearch(targetQueryStart = 0, region = nextRegion)
                        }
                    },
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("grid_search_region_input"),
            )
            ThemedFlowActionRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
                verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            ) {
                ThemedButton(
                    onClick = {
                        regionDraft = ""
                        regionFilter = ""
                        regionDialogOpen = false
                        if (query.isNotBlank() || searchState.hasSearched) {
                            submitSearch(targetQueryStart = 0, region = "")
                        }
                    },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("grid_search_region_clear"),
                ) {
                    Text(stringResource(R.string.commerce_grid_search_clear_action))
                }
                ThemedButton(
                    onClick = {
                        val nextRegion = regionDraft.trim()
                        regionFilter = nextRegion
                        regionDialogOpen = false
                        if (query.isNotBlank() || searchState.hasSearched) {
                            submitSearch(targetQueryStart = 0, region = nextRegion)
                        }
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("grid_search_region_apply"),
                ) {
                    Text(stringResource(R.string.commerce_grid_search_region_apply))
                }
            }
        }
    }

    // Place Inspector Sheet (resolved via ParcelInfoRequest -> ParcelInfoReply)
    selectedPlace?.let { info ->
        val regionText = info.simName.ifBlank {
            stringResource(
                R.string.commerce_grid_search_region_coords,
                LocaleFormatters.formatInteger(info.gridX),
                LocaleFormatters.formatInteger(info.gridY),
            )
        }
        val coordsText = LocaleFormatters.isolateLtr(
            "(${LocaleFormatters.formatInteger(info.localX.toInt())}, " +
                "${LocaleFormatters.formatInteger(info.localY.toInt())}, " +
                "${LocaleFormatters.formatInteger(info.localZ.toInt())})",
        )
        val trafficText = stringResource(
            R.string.commerce_grid_search_traffic,
            LocaleFormatters.formatInteger(info.dwell.roundToInt()),
        )
        ThemedDialog(
            title = info.name.ifBlank { parcelFallbackLabel },
            subtitle = listOf(
                "${LocaleFormatters.isolateBidi(regionText)} $coordsText",
                info.maturityLabel,
                trafficText,
            ).joinToString(" · "),
            onDismissRequest = { selectedPlace = null },
            maxWidth = 520.dp,
            scrollableBody = false,
            modifier = Modifier.testTag("grid_search_place_dialog"),
        ) {
            val density = LocalLinkpointLook.current.densityTokens
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                Text(
                    text = info.description.ifBlank { stringResource(R.string.commerce_grid_search_no_description) },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                val areaMeta = if (info.actualArea > 0) {
                    stringResource(
                        R.string.commerce_grid_search_meta_area,
                        LocaleFormatters.formatInteger(info.actualArea),
                    )
                } else {
                    null
                }
                val saleMeta = if (info.salePrice > 0) {
                    stringResource(
                        R.string.commerce_grid_search_meta_for_sale,
                        LocaleFormatters.formatLinden(info.salePrice, template = "L$%s"),
                    )
                } else {
                    null
                }
                val auctionMeta = if (info.auctionId > 0) {
                    stringResource(
                        R.string.commerce_grid_search_meta_auction,
                        LocaleFormatters.formatInteger(info.auctionId),
                    )
                } else {
                    null
                }
                val meta = listOfNotNull(areaMeta, saleMeta, auctionMeta)
                if (meta.isNotEmpty()) {
                    Text(
                        text = meta.joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                if (info.ownerId != Messages.NULL_UUID) {
                    ThemedButton(
                        onClick = {
                            val ownerId = info.ownerId
                            val ownerName = host.session.knownName(ownerId)
                                ?: ctx.getString(R.string.notif_fallback_resident)
                            selectedPlace = null
                            host.openProfile(ownerId, ownerName)
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("grid_search_place_owner_profile"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Text(stringResource(R.string.commerce_grid_search_owner_profile))
                    }
                }
                ThemedButton(
                    onClick = {
                        val sim = info.simName
                        val dest = SlurlDestination(
                            region = sim,
                            x = info.localX.toInt(),
                            y = info.localY.toInt(),
                            z = info.localZ.toInt(),
                        )
                        selectedPlace = null
                        host.openLocationOnMap(dest)
                    },
                    enabled = info.simName.isNotBlank(),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("grid_search_place_show_on_map"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Text(stringResource(R.string.commerce_grid_search_show_on_map))
                }
                ThemedButton(
                    onClick = {
                        val label = "${info.name.ifBlank { info.simName }} (${info.localX.toInt()}, ${info.localY.toInt()}, ${info.localZ.toInt()})"
                        val handle = info.regionHandle
                        if (handle != 0L) {
                            if (runConnectedSessionAction(
                                    session = host.session,
                                    disconnectedMessage = disconnectedMsg,
                                    onDisconnected = {
                                        statusIsError = true
                                        statusMessage = it
                                    },
                                ) {
                                    host.session.teleportByRegionHandle(
                                        regionHandle = handle,
                                        x = info.localX,
                                        y = info.localY,
                                        z = info.localZ,
                                        destinationLabel = label,
                                    )
                                }
                            ) {
                                selectedPlace = null
                            }
                        } else if (info.simName.isNotBlank()) {
                            if (isConnected) {
                                selectedPlace = null
                                host.teleportToLocation(info.simName, info.localX, info.localY, info.localZ)
                            } else {
                                statusIsError = true
                                statusMessage = disconnectedMsg
                            }
                        } else {
                            selectedPlace = null
                            statusIsError = true
                            statusMessage = ctx.getString(
                                R.string.commerce_grid_search_destination_coords_unavailable,
                                LocaleFormatters.isolateBidi(info.name),
                            )
                        }
                    },
                    enabled = isConnected && (info.regionHandle != 0L || info.simName.isNotBlank()),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("grid_search_place_teleport"),
                ) {
                    Text(stringResource(R.string.commerce_grid_search_teleport))
                }
            }
        }
    }
}

@Composable
private fun GridSearchScreenState.EventInspectorSheetSection(
    isConnected: Boolean,
    savedReminders: List<ScheduledEventReminder>,
    activeGridScope: String,
    teleportLabel: String,
) {
    // Event Inspector Sheet (resolved via EventInfoRequest -> EventInfoReply)
    selectedEvent?.let { (info, ownerId) ->
        val eventDraft = remember(info, activeGridScope, ctx) {
            EventCalendarIntents.fromEventDirectoryInfo(info, gridScope = activeGridScope, context = ctx)
        }
        val existingReminder = eventDraft?.let { draft ->
            savedReminders.firstOrNull {
                it.id == draft.id || it.id == "event_${info.eventId}"
            }
        }
        val durationText = if (info.durationMinutes > 0L) {
            stringResource(
                R.string.commerce_grid_search_duration_minutes,
                LocaleFormatters.formatInteger(info.durationMinutes),
            )
        } else {
            null
        }
        ThemedDialog(
            title = info.name.ifBlank {
                stringResource(
                    R.string.commerce_grid_search_fallback_event,
                    LocaleFormatters.formatInteger(info.eventId),
                )
            },
            subtitle = listOfNotNull(
                info.category.takeIf { it.isNotBlank() },
                info.date.takeIf { it.isNotBlank() },
                durationText,
                info.maturityLabel,
            ).joinToString(" · "),
            onDismissRequest = { selectedEvent = null },
            maxWidth = 520.dp,
            scrollableBody = false,
            modifier = Modifier.testTag("grid_search_event_dialog"),
        ) {
            val density = LocalLinkpointLook.current.densityTokens
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                Text(
                    text = info.description.ifBlank { stringResource(R.string.commerce_grid_search_no_description) },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                val eventRegionText = info.simName.ifBlank {
                    stringResource(
                        R.string.commerce_grid_search_region_coords,
                        LocaleFormatters.formatInteger(info.gridX),
                        LocaleFormatters.formatInteger(info.gridY),
                    )
                }
                val eventCoordsText = LocaleFormatters.isolateLtr(
                    "(${LocaleFormatters.formatInteger(info.localX.toInt())}, " +
                        "${LocaleFormatters.formatInteger(info.localY.toInt())}, " +
                        "${LocaleFormatters.formatInteger(info.localZ.toInt())})",
                )
                val coverMeta = if (info.cover > 0L) {
                    stringResource(
                        R.string.commerce_grid_search_meta_cover,
                        LocaleFormatters.formatLinden(info.amount.toInt(), template = "L$%s"),
                    )
                } else {
                    null
                }
                val hostMeta = if (info.creator.isNotBlank()) {
                    stringResource(
                        R.string.commerce_grid_search_meta_host,
                        LocaleFormatters.isolateBidi(info.creator),
                    )
                } else {
                    null
                }
                val locationLabel = listOfNotNull(
                    "${LocaleFormatters.isolateBidi(eventRegionText)} $eventCoordsText",
                    coverMeta,
                    hostMeta,
                ).joinToString(" · ")
                Text(
                    text = locationLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedButton(
                    onClick = {
                        val draft = eventDraft ?: return@ThemedButton
                        scope.launch {
                            val _ = EventCalendarIntents.openNativeCalendarOrFallbackIcs(ctx, draft)
                        }
                    },
                    enabled = eventDraft != null,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("grid_search_event_save_calendar"),
                    variant = ThemedButtonVariant.TONAL,
                ) {
                    Text(stringResource(R.string.event_action_save_to_calendar))
                }
                ThemedButton(
                    onClick = {
                        val draft = eventDraft ?: return@ThemedButton
                        eventReminderDraft = draft
                    },
                    enabled = eventDraft != null,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("grid_search_event_remind_me"),
                    variant = if (existingReminder != null) {
                        ThemedButtonVariant.PRIMARY
                    } else {
                        ThemedButtonVariant.OUTLINED
                    },
                ) {
                    Text(
                        stringResource(
                            if (existingReminder != null) {
                                R.string.event_action_reminder_set
                            } else {
                                R.string.event_action_remind_me
                            },
                        ),
                    )
                }
                if (ownerId != Messages.NULL_UUID) {
                    ThemedButton(
                        onClick = {
                            val hostName = info.creator.ifBlank {
                                host.session.knownName(ownerId)
                                    ?: ctx.getString(R.string.commerce_grid_search_fallback_host)
                            }
                            selectedEvent = null
                            host.openProfile(ownerId, hostName)
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("grid_search_event_host_profile"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Text(stringResource(R.string.commerce_grid_search_host_profile))
                    }
                }
                ThemedButton(
                    onClick = {
                        val dest = SlurlDestination(
                            region = info.simName,
                            x = info.localX.toInt(),
                            y = info.localY.toInt(),
                            z = info.localZ.toInt(),
                        )
                        selectedEvent = null
                        host.openLocationOnMap(dest)
                    },
                    enabled = info.simName.isNotBlank(),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("grid_search_event_show_on_map"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Text(stringResource(R.string.commerce_grid_search_show_on_map))
                }
                ThemedButton(
                    onClick = {
                        val label = "${info.name.ifBlank { info.simName }} (${info.localX.toInt()}, ${info.localY.toInt()}, ${info.localZ.toInt()})"
                        val handle = info.regionHandle
                        if (handle != 0L) {
                            if (runConnectedSessionAction(
                                    session = host.session,
                                    disconnectedMessage = disconnectedMsg,
                                    onDisconnected = {
                                        statusIsError = true
                                        statusMessage = it
                                    },
                                ) {
                                    host.session.teleportByRegionHandle(
                                        regionHandle = handle,
                                        x = info.localX,
                                        y = info.localY,
                                        z = info.localZ,
                                        destinationLabel = label,
                                    )
                                }
                            ) {
                                selectedEvent = null
                            }
                        } else if (info.simName.isNotBlank()) {
                            if (isConnected) {
                                selectedEvent = null
                                host.teleportToLocation(info.simName, info.localX, info.localY, info.localZ)
                            } else {
                                statusIsError = true
                                statusMessage = disconnectedMsg
                            }
                        } else {
                            selectedEvent = null
                            statusIsError = true
                            statusMessage = ctx.getString(
                                R.string.commerce_grid_search_destination_coords_unavailable,
                                LocaleFormatters.isolateBidi(info.name),
                            )
                        }
                    },
                    enabled = isConnected && (info.regionHandle != 0L || info.simName.isNotBlank()),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("grid_search_event_teleport"),
                ) {
                    Text(stringResource(R.string.commerce_grid_search_teleport))
                }
            }
        }
    }

    eventReminderDraft?.let { draft ->
        val existing = savedReminders.firstOrNull { it.id == draft.id }
        val readyKitSources = rememberReadyKitPickerSources(host)
        val scheduledMsg = stringResource(R.string.event_reminder_scheduled_feedback)
        val approximateMsg = stringResource(R.string.event_reminder_scheduled_approximate_feedback)
        val canceledMsg = stringResource(R.string.event_reminder_canceled_feedback)
        val permDeniedMsg = stringResource(R.string.event_reminder_permission_denied_notice)
        EventReminderPickerDialog(
            draft = draft,
            existingReminder = existing,
            onSelectLeadTime = { lead ->
                val reminder = ScheduledEventReminder.fromDraft(draft, lead, readyKit = existing?.readyKit)
                val usedExact = EventReminderScheduler.scheduleReminder(ctx, reminder)
                val feedback = resolveReminderScheduleFeedback(
                    usedExactAlarm = usedExact,
                    hasNotificationPermission = EventReminderScheduler.hasNotificationPermission(ctx),
                    exactScheduledMessage = scheduledMsg,
                    approximateScheduledMessage = approximateMsg,
                    permissionDeniedMessage = permDeniedMsg,
                )
                statusIsError = feedback.isError
                statusMessage = feedback.message
                showExactAlarmSettingsAction = feedback.showExactAlarmSettingsAction
                eventReminderDraft = null
            },
            onSaveReminder = { lead, kit ->
                val reminder = ScheduledEventReminder.fromDraft(draft, lead, readyKit = kit)
                val usedExact = EventReminderScheduler.scheduleReminder(ctx, reminder)
                val feedback = resolveReminderScheduleFeedback(
                    usedExactAlarm = usedExact,
                    hasNotificationPermission = EventReminderScheduler.hasNotificationPermission(ctx),
                    exactScheduledMessage = scheduledMsg,
                    approximateScheduledMessage = approximateMsg,
                    permissionDeniedMessage = permDeniedMsg,
                )
                statusIsError = feedback.isError
                statusMessage = feedback.message
                showExactAlarmSettingsAction = feedback.showExactAlarmSettingsAction
                eventReminderDraft = null
            },
            onCancelReminder = {
                EventReminderScheduler.cancelReminder(ctx, draft.id)
                statusIsError = false
                statusMessage = canceledMsg
                showExactAlarmSettingsAction = false
                eventReminderDraft = null
            },
            onDismiss = { eventReminderDraft = null },
            readyKitSources = readyKitSources,
            initialReadyKitExpanded = existing?.hasReadyKit == true,
        )
    }
}

@Composable
private fun GridSearchScreenState.GroupAndSecondarySheetsSection(
    isConnected: Boolean,
    myGroups: List<GroupInfo>,
    savedReminders: List<ScheduledEventReminder>,
    activeGridScope: String,
    teleportLabel: String,
) {
    // Group Inspector Sheet (resolved via GroupProfileRequest -> GroupProfileReply)
    selectedGroup?.let { profile ->
        val isMember = myGroups.any { it.id == profile.groupId }
        val needsFeeConfirmation = groupJoinController.isConfirmingFee(profile, isMember)
        val membersCountText = pluralStringResource(
            R.plurals.commerce_grid_search_members_count,
            profile.memberCount,
            LocaleFormatters.formatInteger(profile.memberCount),
        )
        val rolesCountText = pluralStringResource(
            R.plurals.commerce_grid_search_roles_count,
            profile.roleCount,
            LocaleFormatters.formatInteger(profile.roleCount),
        )
        val enrollmentText = stringResource(
            if (profile.openEnrollment) {
                R.string.commerce_grid_search_open_enrollment
            } else {
                R.string.commerce_grid_search_invite_only
            },
        )
        val feeText = if (profile.membershipFee > 0) {
            stringResource(
                R.string.commerce_grid_search_meta_fee,
                LocaleFormatters.formatLinden(profile.membershipFee, template = "L$%s"),
            )
        } else {
            stringResource(R.string.commerce_grid_search_meta_free)
        }
        ThemedDialog(
            title = profile.name.ifBlank { stringResource(R.string.commerce_grid_search_fallback_group) },
            subtitle = listOf(membersCountText, rolesCountText, enrollmentText, feeText).joinToString(" · "),
            onDismissRequest = {
                selectedGroup = null
                groupJoinController.cancelFeeConfirmation()
            },
            maxWidth = 520.dp,
            scrollableBody = false,
            modifier = Modifier.testTag("grid_search_group_dialog"),
        ) {
            val density = LocalLinkpointLook.current.densityTokens
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                Text(
                    text = profile.charter.ifBlank { stringResource(R.string.commerce_grid_search_no_group_charter) },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (needsFeeConfirmation) {
                    GroupJoinFeeConfirmationNotice(profile = profile)
                }
            }
            ThemedFlowActionRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
            ) {
                if (profile.founderId != Messages.NULL_UUID) {
                    ThemedButton(
                        onClick = {
                            val founderId = profile.founderId
                            val founderName = host.session.knownName(founderId)
                                ?: ctx.getString(R.string.commerce_grid_search_fallback_founder)
                            selectedGroup = null
                            groupJoinController.cancelFeeConfirmation()
                            host.openProfile(founderId, founderName)
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("grid_search_group_founder_profile"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Text(stringResource(R.string.commerce_grid_search_owner_profile))
                    }
                }
                if (isMember) {
                    ThemedButton(
                        enabled = isConnected,
                        onClick = {
                            if (runConnectedSessionAction(
                                    session = host.session,
                                    disconnectedMessage = disconnectedMsg,
                                    onDisconnected = {
                                        statusIsError = true
                                        statusMessage = it
                                    },
                                ) {
                                    host.session.activateGroup(profile.groupId)
                                }
                            ) {
                                statusIsError = false
                                statusMessage = ctx.getString(
                                    R.string.commerce_grid_search_activated_tag,
                                    LocaleFormatters.isolateBidi(profile.name),
                                )
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("grid_search_group_activate"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Text(stringResource(R.string.commerce_grid_search_activate_tag))
                    }
                    ThemedButton(
                        enabled = isConnected,
                        onClick = {
                            if (runConnectedSessionAction(
                                    session = host.session,
                                    disconnectedMessage = disconnectedMsg,
                                    onDisconnected = {
                                        statusIsError = true
                                        statusMessage = it
                                    },
                                ) {
                                    host.session.startGroupSession(profile.groupId)
                                }
                            ) {
                                host.groupTarget.value = profile.groupId to profile.name
                                statusIsError = false
                                statusMessage = ctx.getString(
                                    R.string.commerce_grid_search_group_chat_started,
                                    LocaleFormatters.isolateBidi(profile.name),
                                )
                                selectedGroup = null
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("grid_search_group_chat"),
                    ) {
                        Text(stringResource(R.string.commerce_grid_search_group_chat))
                    }
                } else if (profile.openEnrollment) {
                    GroupJoinActionButtons(
                        profile = profile,
                        isMember = isMember,
                        isConnected = isConnected,
                        controller = groupJoinController,
                        onDispatchJoin = {
                            executeGroupJoin(
                                scope = scope,
                                session = host.session,
                                context = ctx,
                                profile = profile,
                                disconnectedMessage = disconnectedMsg,
                                controller = groupJoinController,
                                onJoined = { message ->
                                    statusIsError = false
                                    statusMessage = message
                                    selectedGroup = null
                                },
                                onFailed = { message ->
                                    statusIsError = true
                                    statusMessage = message
                                },
                            )
                        },
                        joinTestTag = "grid_search_group_join",
                        confirmTestTag = "grid_search_group_join_confirm",
                        requireConnectedToEnable = true,
                    )
                } else {
                    ThemedButton(
                        onClick = {},
                        enabled = false,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("grid_search_group_invite_only"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Text(stringResource(R.string.commerce_grid_search_invite_only))
                    }
                }
            }
        }
    }

    selectedClassified?.let { detail ->
        val lx = ((detail.posGlobalX % 256.0) + 256.0) % 256.0
        val ly = ((detail.posGlobalY % 256.0) + 256.0) % 256.0
        ThemedDialog(
            title = detail.name.ifBlank { stringResource(R.string.commerce_grid_search_fallback_classified) },
            subtitle = listOfNotNull(
                detail.parcelName.takeIf { it.isNotBlank() }?.let { LocaleFormatters.isolateBidi(it) },
                detail.simName.takeIf { it.isNotBlank() }?.let { LocaleFormatters.isolateBidi(it) },
                LocaleFormatters.formatLinden(detail.priceForListing, template = "L$%s"),
            ).joinToString(" · "),
            onDismissRequest = { selectedClassified = null },
            maxWidth = 520.dp,
            scrollableBody = false,
            modifier = Modifier.testTag("grid_search_classified_dialog"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Text(
                    text = detail.description.ifBlank { stringResource(R.string.commerce_grid_search_no_description) },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                if (detail.creatorId != Messages.NULL_UUID) {
                    ThemedButton(
                        onClick = {
                            val creatorId = detail.creatorId
                            val creatorName = host.session.knownName(creatorId)
                                ?: ctx.getString(R.string.notif_fallback_resident)
                            selectedClassified = null
                            host.openProfile(creatorId, creatorName)
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("grid_search_classified_creator_profile"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Text(stringResource(R.string.commerce_grid_search_creator_profile))
                    }
                }
                if (detail.simName.isNotBlank()) {
                    ThemedButton(
                        onClick = {
                            val dest = SlurlDestination(
                                region = detail.simName,
                                x = lx.toInt(),
                                y = ly.toInt(),
                                z = detail.posGlobalZ.toInt(),
                            )
                            selectedClassified = null
                            host.openLocationOnMap(dest)
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("grid_search_classified_show_on_map"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Text(stringResource(R.string.commerce_grid_search_show_on_map))
                    }
                    ThemedButton(
                        enabled = isConnected,
                        onClick = {
                            if (isConnected) {
                                val sim = detail.simName
                                val tz = detail.posGlobalZ.toFloat()
                                selectedClassified = null
                                host.teleportToLocation(sim, lx.toFloat(), ly.toFloat(), tz)
                            } else {
                                statusIsError = true
                                statusMessage = disconnectedMsg
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("grid_search_classified_teleport"),
                    ) {
                        Text(stringResource(R.string.commerce_grid_search_teleport))
                    }
                }
            }
        }
    }
}

@Composable
internal fun SearchResultCard(
    title: String,
    subtitle: String,
    actionLabel: String?,
    onAction: () -> Unit,
    isLoading: Boolean = false,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
    secondaryIsLoading: Boolean = false,
    secondaryEnabled: Boolean = true,
    secondaryActionTestTag: String? = null,
) {
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("grid_search_result_card"),
        contentPadding = PaddingValues(0.dp), // guardrail-allow-zero-padding: AdaptiveContentActionRow applies density card/row padding
    ) {
        val density = LocalLinkpointLook.current.densityTokens
        AdaptiveContentActionRow(
            contentPadding = PaddingValues(horizontal = density.cardPadding, vertical = density.rowVerticalPadding),
            horizontalSpacing = density.listSpacing,
            verticalSpacing = density.listSpacing,
            content = {
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            actions = {
                if (actionLabel != null) {
                    if (isLoading) {
                        ThemedButton(
                            onClick = {},
                            enabled = false,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .linkpointPoliteStatus()
                                .testTag("grid_search_result_loading"),
                        ) {
                            CrystalLoader(
                                size = 16.dp,
                                variant = CrystalLoaderVariant.Inline,
                                contentDescription = null,
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.commerce_grid_search_loading),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        ThemedEntityActionButton(
                            actionLabel = actionLabel,
                            entityName = title,
                            onClick = onAction,
                            style = EntityActionButtonStyle.OUTLINED,
                        )
                    }
                }
                if (secondaryActionLabel != null && onSecondaryAction != null) {
                    if (secondaryIsLoading) {
                        ThemedButton(
                            onClick = {},
                            enabled = false,
                            variant = ThemedButtonVariant.TONAL,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .linkpointPoliteStatus()
                                .testTag("grid_search_result_loading"),
                        ) {
                            CrystalLoader(
                                size = 16.dp,
                                variant = CrystalLoaderVariant.Inline,
                                contentDescription = null,
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.commerce_grid_search_loading),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        ThemedEntityActionButton(
                            actionLabel = secondaryActionLabel,
                            entityName = title,
                            onClick = onSecondaryAction,
                            modifier = if (secondaryActionTestTag != null) {
                                Modifier.testTag(secondaryActionTestTag)
                            } else {
                                Modifier
                            },
                            style = EntityActionButtonStyle.TONAL,
                            enabled = secondaryEnabled,
                        )
                    }
                }
            },
        )
    }
}

private fun LazyListScope.gridSearchResultsSummaryItem(
    count: Int,
    searching: Boolean,
) {
    if (searching || count <= 0) return
    item(key = "grid_search_results_summary") {
        Text(
            text = pluralStringResource(
                R.plurals.commerce_grid_search_results_count,
                count,
                LocaleFormatters.formatInteger(count),
            ),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .linkpointPoliteStatus()
                .testTag("grid_search_results_summary"),
        )
    }
}

@Composable
private fun EmptySearchHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .padding(vertical = LocalLinkpointDensity.current.cardPadding)
            .linkpointPoliteStatus(),
    )
}
