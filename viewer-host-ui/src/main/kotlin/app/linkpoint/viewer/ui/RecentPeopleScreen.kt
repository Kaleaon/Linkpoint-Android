package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.RecentInteractionSource
import app.linkpoint.core.RecentPerson
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.DirPeopleResult
import app.linkpoint.core.tools.Contact
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.core.tools.ContactSets
import app.linkpoint.viewer.RlvaPrivacyPolicy
import app.linkpoint.viewer.RlvaPrivacyRedactor
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.EntityActionButtonStyle
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.MovableFoldableHeaderList
import app.linkpoint.viewer.ui.components.MovableListDetailContainer
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedContentColumn
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedEntityActionButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInitialsBadge
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.linkpointExpandableState
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.delay
import java.util.Locale
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/** Source filter options for [RecentPeopleScreen]. */
enum class RecentPeopleFilter(@param:StringRes val labelRes: Int) {
    ALL(UiComponentsR.string.social_recent_filter_all),
    CHAT(ViewerResourceBridge.stringResByName("social_recent_filter_chat", "Chat")),
    IM(ViewerResourceBridge.stringResByName("social_recent_filter_im", "IM")),
    NEARBY(UiComponentsR.string.social_recent_filter_nearby),
}

/** Sort modes for [RecentPeopleScreen]. */
enum class RecentPeopleSort(@param:StringRes val labelRes: Int) {
    MOST_RECENT(UiComponentsR.string.social_recent_sort_most_recent),
    NAME(ViewerResourceBridge.stringResByName("social_recent_sort_name", "Name")),
}

/** Pure-Kotlin filtering, sorting, and formatting helpers for [RecentPeopleScreen]. */
object RecentPeopleFilterSortLogic {
    fun filterAndSort(
        people: List<RecentPerson>,
        query: String,
        filter: RecentPeopleFilter,
        sort: RecentPeopleSort,
        knownNames: Map<UUID, String> = emptyMap(),
        contactSetState: ContactSetState = ContactSetState.EMPTY,
        mutedIds: Set<UUID> = emptySet(),
        locale: Locale = Locale.getDefault(),
        hideNames: Boolean = false,
        hideLocation: Boolean = false,
        redactedNameFallback: String = RlvaPrivacyRedactor.REDACTED_RESIDENT_NAME,
    ): List<RecentPerson> {
        val needle = query.trim().lowercase(locale)
        val filtered = people.filter { person ->
            val matchesSource = when (filter) {
                RecentPeopleFilter.ALL -> true

                RecentPeopleFilter.CHAT -> person.source == RecentInteractionSource.LOCAL_CHAT

                RecentPeopleFilter.IM -> person.source == RecentInteractionSource.IM

                RecentPeopleFilter.NEARBY ->
                    person.source == RecentInteractionSource.NEARBY ||
                        person.source == RecentInteractionSource.LEFT_REGION
            }
            if (!matchesSource) return@filter false
            if (needle.isEmpty()) return@filter true
            val matchesLocation = !hideLocation &&
                (
                    (person.lastRegionName?.lowercase(locale)?.contains(needle) == true) ||
                        (person.lastParcelName?.lowercase(locale)?.contains(needle) == true)
                    )
            if (hideNames) {
                redactedNameFallback.lowercase(locale).contains(needle) || matchesLocation
            } else {
                val baseName = resolveRawName(person, knownNames)
                val resolved = ContactSets.resolve(
                    state = contactSetState,
                    residentId = person.id,
                    isBlocked = person.id in mutedIds,
                )
                val resolvedAlias = resolved.displayName(baseName)
                resolvedAlias.lowercase(locale).contains(needle) ||
                    (baseName?.lowercase(locale)?.contains(needle) == true) ||
                    matchesLocation ||
                    (resolved.privateNote?.lowercase(locale)?.contains(needle) == true) ||
                    (resolved.altGroup?.label?.lowercase(locale)?.contains(needle) == true) ||
                    resolved.linkedAlts.any { altId ->
                        val altLabel = resolveIdentityResidentLabel(altId, contactSetState, knownNames)
                        altLabel.lowercase(locale).contains(needle)
                    }
            }
        }
        return when (sort) {
            RecentPeopleSort.MOST_RECENT -> filtered.sortedWith(
                compareByDescending<RecentPerson> { it.lastSeenAtMs }
                    .thenBy { it.id.toString() },
            )

            RecentPeopleSort.NAME -> {
                val cmp = LocaleFormatters.stringComparator(locale = locale)
                filtered.sortedWith(
                    compareBy<RecentPerson, String>(cmp) { person ->
                        if (hideNames) {
                            redactedNameFallback
                        } else {
                            val baseName = resolveRawName(person, knownNames)
                            ContactSets.resolve(
                                state = contactSetState,
                                residentId = person.id,
                                isBlocked = person.id in mutedIds,
                            ).displayName(baseName)
                        }
                    }.thenByDescending { it.lastSeenAtMs }
                        .thenBy { it.id.toString() },
                )
            }
        }
    }

    fun resolveRawName(person: RecentPerson, knownNames: Map<UUID, String>): String? = knownNames[person.id]?.trim()?.takeIf { it.isNotEmpty() }
        ?: person.name?.trim()?.takeIf { it.isNotEmpty() }

    fun initialsFor(displayName: String): String {
        val parts = displayName.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (parts.isEmpty() || displayName == "—") return "?"
        return if (parts.size == 1) {
            parts[0].take(2).uppercase(Locale.ROOT)
        } else {
            "${parts[0].first()}${parts[1].first()}".uppercase(Locale.ROOT)
        }
    }

    @StringRes
    fun sourceLabelRes(source: RecentInteractionSource): Int = when (source) {
        RecentInteractionSource.LOCAL_CHAT -> UiComponentsR.string.social_recent_source_local_chat
        RecentInteractionSource.IM -> ViewerResourceBridge.stringResByName("social_recent_source_im", "IM")
        RecentInteractionSource.NEARBY -> UiComponentsR.string.social_recent_source_nearby
        RecentInteractionSource.LEFT_REGION -> UiComponentsR.string.social_recent_source_left_region
    }
}

@Composable
fun formatRecentRelativeTime(lastSeenAtMs: Long, nowMs: Long): String {
    if (lastSeenAtMs <= 0L) return "—"
    val deltaSec = ((nowMs - lastSeenAtMs).coerceAtLeast(0L)) / 1_000L
    return when {
        deltaSec < 60L -> stringResource(UiComponentsR.string.social_recent_time_just_now)
        deltaSec < 3_600L -> stringResource(UiComponentsR.string.social_recent_time_minutes_ago, (deltaSec / 60L).toInt())
        deltaSec < 86_400L -> stringResource(UiComponentsR.string.social_recent_time_hours_ago, (deltaSec / 3_600L).toInt())
        else -> stringResource(UiComponentsR.string.social_recent_time_days_ago, (deltaSec / 86_400L).toInt())
    }
}

@Composable
fun RecentPeopleScreen(
    host: ViewerHost,
    onWidthPolicyChanged: ((PanelContentWidthPolicy) -> Unit)? = null,
) {
    DisposableEffect(host) {
        host.onRecentPeoplePanelOpened()
        onDispose { host.onRecentPeoplePanelClosed() }
    }
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val recentPeople by host.visibleRecentPeople.collectAsStateWithLifecycle()
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val nearby by host.visibleNearby.collectAsStateWithLifecycle()
    val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
    val mutedIds by host.session.mutedIds.collectAsStateWithLifecycle()
    val contacts by host.contacts.collectAsStateWithLifecycle()
    val contactSetState by host.contactSetState.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
    val rlvaPolicy = remember(rlvaEnabled, rlvaRestrictions) {
        RlvaPrivacyRedactor.resolve(rlvaEnabled = rlvaEnabled, rlva = host.session.rlva)
    }
    val hideNames = rlvaPolicy.hideNames || privacyShield.isActive
    val hideLocation = rlvaPolicy.hideLocation || privacyShield.isActive
    val effectivePrivacyPolicy = remember(rlvaPolicy, hideNames, hideLocation) {
        rlvaPolicy.copy(
            canShowNames = !hideNames,
            canShowLocation = !hideLocation,
        )
    }

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(RecentPeopleFilter.ALL) }
    var sortOrder by rememberSaveable { mutableStateOf(RecentPeopleSort.MOST_RECENT) }
    var sortMenuExpanded by remember { mutableStateOf(false) }
    var confirmClearRecent by remember { mutableStateOf(false) }
    var selectedPersonId by remember { mutableStateOf<UUID?>(null) }

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(recentPeople.isNotEmpty()) {
        if (recentPeople.isNotEmpty()) {
            while (true) {
                delay(30_000L)
                nowMs = System.currentTimeMillis()
            }
        }
    }

    val friendIds = remember(friends) { friends.mapTo(HashSet()) { it.id } }
    val nearbyIds = remember(nearby) { nearby.mapTo(HashSet()) { it.id } }
    val savedContactIds = remember(contacts) { contacts.mapTo(HashSet()) { it.id } }

    val selectedPerson = remember(recentPeople, selectedPersonId) {
        selectedPersonId?.let { id -> recentPeople.firstOrNull { it.id == id } }
    }
    LaunchedEffect(recentPeople, selectedPersonId) {
        if (selectedPersonId != null && recentPeople.none { it.id == selectedPersonId }) {
            selectedPersonId = null
        }
    }

    if (confirmClearRecent) {
        ConfirmDestructiveDialog(
            title = stringResource(UiComponentsR.string.social_recent_clear_confirm_title),
            message = stringResource(UiComponentsR.string.social_recent_clear_confirm_message),
            confirmLabel = stringResource(UiComponentsR.string.social_recent_clear_confirm_action),
            confirmTestTag = "recent_people_clear_confirm_btn",
            dismissTestTag = "recent_people_clear_dismiss_btn",
            onDismiss = { confirmClearRecent = false },
            onConfirm = {
                confirmClearRecent = false
                selectedPersonId = null
                host.clearRecentPeople()
            },
        )
    }

    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val defaultLocale = Locale.getDefault()
    val visibleRecent = remember(
        recentPeople,
        searchQuery,
        filter,
        sortOrder,
        knownNames,
        contactSetState,
        mutedIds,
        hideNames,
        hideLocation,
        activeLocaleTags,
        defaultLocale,
    ) {
        RecentPeopleFilterSortLogic.filterAndSort(
            people = recentPeople,
            query = searchQuery,
            filter = filter,
            sort = sortOrder,
            knownNames = if (hideNames) emptyMap() else knownNames,
            contactSetState = contactSetState,
            mutedIds = mutedIds,
            locale = defaultLocale,
            hideNames = hideNames,
            hideLocation = hideLocation,
        )
    }

    val windowLayoutClass = LocalWindowLayoutClass.current
    val splitSelection = LocalNonWorldSplitSelection.current
    val inSplitCockpitPane = LocalInSplitCockpitPane.current
    val latestOnWidthPolicyChanged by rememberUpdatedState(onWidthPolicyChanged)
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .testTag("recent_people_screen"),
    ) {
        val isExpanded = windowLayoutClass.canUseInternalTwoPaneSplit(
            containerWidthDp = maxWidth,
            splitSelection = splitSelection,
            inSplitCockpitPane = inSplitCockpitPane,
        )
        val activeWidthPolicy = if (isExpanded && selectedPerson != null) {
            PanelContentWidthPolicy.FULL_WORKSPACE
        } else {
            PanelContentWidthPolicy.READING
        }
        DisposableEffect(activeWidthPolicy) {
            latestOnWidthPolicyChanged?.invoke(activeWidthPolicy)
            onDispose {
                latestOnWidthPolicyChanged?.invoke(PanelContentWidthPolicy.READING)
            }
        }
        val recentListState = rememberLazyListState()
        val imeVisible = rememberEffectiveImeVisible()
        val foldHeaderIntoList = windowLayoutClass.isCompactHeight ||
            imeVisible ||
            shouldFoldSearchFilterHeaderIntoList(
                availableHeight = maxHeight,
                effectiveFontScale = currentEffectiveFontScale(),
            )

        val listContent: @Composable (Modifier) -> Unit = { listMod ->
            MovableFoldableHeaderList(
                foldHeaderIntoList = foldHeaderIntoList,
                modifier = listMod,
                headerKey = "recent_people_controls_header",
                listState = recentListState,
                listModifier = {
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("recent_people_list")
                },
                contentPadding = PaddingValues().withShellOverlayBottom(),
                headerContent = {
                    Column(Modifier.fillMaxWidth()) {
                        RecentPeopleControlsHeader(
                            host = host,
                            searchQuery = searchQuery,
                            onSearchQueryChange = { searchQuery = it },
                            filter = filter,
                            onFilterChange = { filter = it },
                            sortOrder = sortOrder,
                            sortMenuExpanded = sortMenuExpanded,
                            onSortMenuExpandedChange = { sortMenuExpanded = it },
                            onSortOrderChange = {
                                sortOrder = it
                                sortMenuExpanded = false
                            },
                            canClear = recentPeople.isNotEmpty(),
                            onRequestClear = { confirmClearRecent = true },
                        )
                        ThemedHorizontalDivider()
                    }
                },
            ) {
                if (visibleRecent.isEmpty()) {
                    item(key = "recent_people_empty_state") {
                        val isFilteredEmpty = recentPeople.isNotEmpty()
                        LinkpointStateBlock(
                            message = stringResource(
                                if (isFilteredEmpty) {
                                    UiComponentsR.string.social_recent_filtered_empty
                                } else {
                                    UiComponentsR.string.social_recent_empty
                                },
                            ),
                            actionLabel = if (isFilteredEmpty) {
                                stringResource(UiComponentsR.string.social_recent_reset_filters)
                            } else {
                                null
                            },
                            onAction = if (isFilteredEmpty) {
                                {
                                    searchQuery = ""
                                    filter = RecentPeopleFilter.ALL
                                }
                            } else {
                                null
                            },
                            modifier = if (foldHeaderIntoList) {
                                Modifier
                                    .fillMaxWidth()
                                    .testTag("recent_people_empty_state")
                            } else {
                                Modifier
                                    .fillParentMaxSize()
                                    .testTag("recent_people_empty_state")
                            },
                        )
                    }
                } else {
                    items(visibleRecent, key = { it.id }) { person ->
                        val isSelf = host.session.selfId != null && person.id == host.session.selfId
                        val personHideNames = hideNames && !isSelf
                        val rawName = if (personHideNames) {
                            null
                        } else {
                            RecentPeopleFilterSortLogic.resolveRawName(person, knownNames)
                        }
                        val isFriend = person.id in friendIds
                        val isBlocked = person.id in mutedIds
                        val resolvedSet = ContactSets.resolve(
                            state = contactSetState,
                            residentId = person.id,
                            isBlocked = isBlocked,
                        )
                        val displayName = if (personHideNames) {
                            RlvaPrivacyRedactor.redactResidentName(rawName, effectivePrivacyPolicy)
                        } else {
                            resolvedSet.displayName(rawName)
                        }
                        val sourceText = stringResource(RecentPeopleFilterSortLogic.sourceLabelRes(person.source))
                        val relativeText = formatRecentRelativeTime(person.lastSeenAtMs, nowMs)
                        val encounterSubtitle = if (hideLocation) null else formatEncounterContextSubtitle(person)
                        RecentPersonRow(
                            person = person,
                            displayName = displayName,
                            subtitle = "$sourceText · $relativeText",
                            encounterSubtitle = encounterSubtitle,
                            resolvedSet = resolvedSet,
                            contactSetState = contactSetState,
                            knownNames = if (personHideNames) emptyMap() else knownNames,
                            hideNames = personHideNames,
                            isFriend = isFriend,
                            isBlocked = isBlocked,
                            isSelected = selectedPersonId == person.id,
                            onSelect = { selectedPersonId = person.id },
                            onMessage = {
                                if (!personHideNames) {
                                    host.imTarget.value = person.id to (rawName ?: "")
                                }
                            },
                            onOpenProfile = {
                                if (!personHideNames) {
                                    host.openProfile(person.id, rawName ?: "")
                                }
                            },
                        )
                        ThemedHorizontalDivider()
                    }
                }
            }
        }

        val activePerson = selectedPerson
        val detailSheetTitle = activePerson?.let { person ->
            val isSelf = host.session.selfId != null && person.id == host.session.selfId
            if (hideNames && !isSelf) {
                RlvaPrivacyRedactor.redactResidentName(null, effectivePrivacyPolicy)
            } else {
                val rawName = RecentPeopleFilterSortLogic.resolveRawName(person, knownNames)
                ContactSets.resolve(
                    state = contactSetState,
                    residentId = person.id,
                    isBlocked = person.id in mutedIds,
                ).displayName(rawName)
            }
        }.orEmpty()
        val detailPaneWidth = computeAdaptiveSidePaneWidth(
            containerWidth = maxWidth,
            fraction = FRIEND_DETAIL_PANE_WIDTH_FRACTION,
            minWidth = FRIEND_DETAIL_PANE_MIN_WIDTH,
            maxWidth = FRIEND_DETAIL_PANE_MAX_WIDTH,
            minPrimaryWidth = FRIEND_LIST_MIN_PRIMARY_WIDTH,
        )
        val density = LocalLinkpointDensity.current
        MovableListDetailContainer(
            useTwoPane = isExpanded,
            showDetail = activePerson != null,
            onDismissDetail = { selectedPersonId = null },
            detailSheetTitle = detailSheetTitle,
            layoutKey = isExpanded,
            primaryTwoPaneModifier = { Modifier.weight(1f).fillMaxHeight().testTag("recent_people_primary_pane") },
            detailTwoPaneModifier = {
                Modifier
                    .width(detailPaneWidth)
                    .fillMaxHeight()
                    .testTag("recent_people_detail_pane")
                    .padding(density.listSpacing)
            },
            detailSheetContentModifier = Modifier.padding(
                horizontal = density.screenPadding,
                vertical = density.menuItemVerticalPadding,
            ),
            showVerticalDivider = true,
            wrapExpandedEmptyListInResponsiveContainer = true,
            primaryContent = listContent,
            detailContent = { detailMod ->
                selectedPerson?.let { person ->
                    val isSelf = host.session.selfId != null && person.id == host.session.selfId
                    val personHideNames = hideNames && !isSelf
                    RecentPersonDetailPanel(
                        host = host,
                        person = person,
                        rawName = if (personHideNames) null else RecentPeopleFilterSortLogic.resolveRawName(person, knownNames),
                        contactSetState = contactSetState,
                        canShowNearby = effectivePrivacyPolicy.canShowNearby,
                        hideNames = personHideNames,
                        hideLocation = hideLocation,
                        isFriend = person.id in friendIds,
                        isNearby = person.id in nearbyIds,
                        isBlocked = person.id in mutedIds,
                        isSavedContact = person.id.toString() in savedContactIds,
                        isConnected = isConnected,
                        nowMs = nowMs,
                        onClose = { selectedPersonId = null },
                        onOpenProfile = { id, name ->
                            if (!personHideNames) {
                                host.openProfile(id, name)
                            }
                        },
                        modifier = detailMod,
                    )
                }
            },
        )
    }
}

@Composable
private fun RecentPeopleControlsHeader(
    host: ViewerHost,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    filter: RecentPeopleFilter,
    onFilterChange: (RecentPeopleFilter) -> Unit,
    sortOrder: RecentPeopleSort,
    sortMenuExpanded: Boolean,
    onSortMenuExpandedChange: (Boolean) -> Unit,
    onSortOrderChange: (RecentPeopleSort) -> Unit,
    canClear: Boolean,
    onRequestClear: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
    ) {
        val searchPlaceholder = stringResource(ViewerResourceBridge.stringResByName("social_recent_search_placeholder", "Search recent residents"))
        ThemedSearchTextField(
            value = searchQuery,
            onValueChange = onSearchQueryChange,
            placeholder = { Text(searchPlaceholder) },
            accessibilityLabel = searchPlaceholder,
            leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    ThemedIconButton(
                        onClick = { onSearchQueryChange("") },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("recent_people_search_clear_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.ClearInput,
                            contentDescription = stringResource(ViewerResourceBridge.stringResByName("social_people_friends_search_clear", "Clear friend search")),
                        )
                    }
                }
            },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .worldTextInputFocus(host.worldInput)
                .testTag("recent_people_search_input"),
        )
        ThemedFlowActionRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalSpacing = 6.dp,
            verticalSpacing = 6.dp,
        ) {
            FlowRow(
                modifier = Modifier
                    .selectableGroup()
                    .testTag("recent_people_filter_group"),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                for (option in RecentPeopleFilter.entries) {
                    ThemedChip(
                        onClick = { onFilterChange(option) },
                        selected = filter == option,
                        label = { Text(stringResource(option.labelRes)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("recent_people_filter_${option.name.lowercase(Locale.ROOT)}"),
                    )
                }
            }
            Box {
                val activeSortName = stringResource(sortOrder.labelRes)
                ThemedChip(
                    onClick = { onSortMenuExpandedChange(true) },
                    label = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                        ) {
                            Text(stringResource(UiComponentsR.string.social_recent_sort_label, activeSortName))
                            Icon(
                                imageVector = LinkpointIcons.Nav.ArrowDropDown,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics { role = Role.DropdownList }
                        .linkpointExpandableState(
                            expanded = sortMenuExpanded,
                            expandedStateLabel = stringResource(ViewerResourceBridge.stringResByName("a11y_state_expanded", "Expanded")),
                            collapsedStateLabel = stringResource(ViewerResourceBridge.stringResByName("a11y_state_collapsed", "Collapsed")),
                        )
                        .testTag("recent_people_sort_button"),
                )
                ThemedDropdownMenu(
                    expanded = sortMenuExpanded,
                    onDismissRequest = { onSortMenuExpandedChange(false) },
                ) {
                    for (option in RecentPeopleSort.entries) {
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(option.labelRes)) },
                            leadingIcon = if (sortOrder == option) {
                                { Icon(LinkpointIcons.Status.Confirm, contentDescription = null) }
                            } else {
                                null
                            },
                            selected = sortOrder == option,
                            onClick = { onSortOrderChange(option) },
                            modifier = Modifier
                                .testTag("recent_people_sort_option_${option.name.lowercase(Locale.ROOT)}"),
                        )
                    }
                }
            }
            ThemedButton(
                onClick = onRequestClear,
                enabled = canClear,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("recent_people_clear_button"),
            ) {
                Text(stringResource(UiComponentsR.string.social_recent_clear))
            }
        }
    }
}

@Composable
private fun RecentPersonRow(
    person: RecentPerson,
    displayName: String,
    subtitle: String,
    encounterSubtitle: String?,
    resolvedSet: app.linkpoint.core.tools.ResolvedContactSetInfo,
    contactSetState: ContactSetState,
    knownNames: Map<UUID, String>,
    hideNames: Boolean,
    isFriend: Boolean,
    isBlocked: Boolean,
    isSelected: Boolean,
    onSelect: () -> Unit,
    onMessage: () -> Unit,
    onOpenProfile: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val badgeShape = look.chipShape
    val rowBg = if (isSelected) cs.surfaceContainerLow else cs.surface
    val avatarBg = when {
        isBlocked -> cs.themedSubtleContainerTint(ContainerTone.ERROR)
        isSelected || isFriend -> cs.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.20f)
        else -> cs.surfaceContainerHigh
    }
    val avatarBorder = when {
        isBlocked -> cs.error
        isSelected || isFriend -> cs.primary
        else -> cs.outlineVariant
    }
    val avatarTextColor = when {
        isBlocked -> cs.error
        isSelected || isFriend -> cs.primary
        else -> cs.onSurfaceVariant
    }

    val statusText = when {
        isBlocked -> stringResource(UiComponentsR.string.social_recent_status_blocked)
        isFriend -> stringResource(UiComponentsR.string.social_recent_status_friend)
        else -> stringResource(UiComponentsR.string.social_recent_status_non_friend)
    }
    val statusBg = when {
        isBlocked -> cs.themedSubtleContainerTint(ContainerTone.ERROR)
        isFriend -> cs.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.18f)
        else -> cs.surfaceContainerHigh
    }
    val statusBorder = when {
        isBlocked -> cs.error
        isFriend -> cs.primary
        else -> cs.outlineVariant
    }
    val statusContentColor = when {
        isBlocked -> cs.error
        isFriend -> cs.primary
        else -> cs.onSurfaceVariant
    }

    val density = LocalLinkpointLook.current.densityTokens
    ThemedSurface(
        onClick = onSelect,
        containerColor = rowBg,
        useDefaultBorder = false,
        allowBorderlessInBrutalist = true,
        applySurfaceTreatment = false,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 68.dp)
            .semantics {
                role = Role.Button
                selected = isSelected
            }
            .testTagForPersonId("recent_person_row", person.id),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = density.screenPadding,
                    end = density.rowVerticalPadding / 2,
                    top = density.rowVerticalPadding,
                    bottom = density.rowVerticalPadding,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            ThemedInitialsBadge(
                text = RecentPeopleFilterSortLogic.initialsFor(displayName),
                baseSize = 40.dp,
                containerColor = avatarBg,
                contentColor = avatarTextColor,
                shape = badgeShape,
                textStyle = MaterialTheme.typography.titleSmall,
                border = LocalLinkpointLook.current.borderStroke(color = avatarBorder),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    Text(
                        text = displayName,
                        style = MaterialTheme.typography.titleMedium,
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    ThemedSurface(
                        containerColor = statusBg,
                        shape = badgeShape,
                        border = LocalLinkpointLook.current.borderStroke(color = statusBorder),
                        modifier = Modifier.testTagForPersonId("recent_person_status", person.id),
                    ) {
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.labelSmall,
                            color = statusContentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 2.dp),
                        )
                    }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentCs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (encounterSubtitle != null) {
                    Text(
                        text = encounterSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTagForPersonId("recent_person_encounter", person.id),
                    )
                }
                if (!hideNames && resolvedSet.hasLinkedAlts) {
                    LinkedAltBadge(
                        residentId = person.id,
                        resolved = resolvedSet,
                        contactSetState = contactSetState,
                        knownNames = knownNames,
                    )
                }
                if (!hideNames && resolvedSet.hasPrivateNote) {
                    PrivateNotePreview(
                        residentId = person.id,
                        note = resolvedSet.privateNote,
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                ThemedIconButton(
                    onClick = onMessage,
                    enabled = !hideNames,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTagForPersonId("recent_person_im", person.id),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Comms.ChatThread,
                        contentDescription = stringResource(ViewerResourceBridge.stringResByName("social_contacts_send_im_cd", "Send IM to %1\$s"), displayName),
                    )
                }
                ThemedIconButton(
                    onClick = onOpenProfile,
                    enabled = !hideNames,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTagForPersonId("recent_person_profile", person.id),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Avatar.Profile,
                        contentDescription = stringResource(ViewerResourceBridge.stringResByName("social_contacts_open_profile_cd", "Open profile for %1\$s"), displayName),
                    )
                }
            }
        }
    }
}

@Composable
private fun RecentPersonDetailPanel(
    host: ViewerHost,
    person: RecentPerson,
    rawName: String?,
    contactSetState: ContactSetState,
    canShowNearby: Boolean,
    hideNames: Boolean,
    hideLocation: Boolean,
    isFriend: Boolean,
    isNearby: Boolean,
    isBlocked: Boolean,
    isSavedContact: Boolean,
    isConnected: Boolean,
    nowMs: Long,
    onClose: () -> Unit,
    onOpenProfile: (UUID, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val effectiveRawName = if (hideNames) null else rawName
    val displayName = if (hideNames) {
        RlvaPrivacyRedactor.redactResidentName(
            rawName = rawName,
            policy = RlvaPrivacyPolicy(
                canShowLocation = !hideLocation,
                canShowNames = false,
                canShowNearby = canShowNearby,
            ),
        )
    } else {
        ContactSets.resolve(
            state = contactSetState,
            residentId = person.id,
            isBlocked = isBlocked,
        ).displayName(effectiveRawName)
    }
    val sourceText = stringResource(RecentPeopleFilterSortLogic.sourceLabelRes(person.source))
    val relativeText = formatRecentRelativeTime(person.lastSeenAtMs, nowMs)
    val leftRegionLabel = stringResource(UiComponentsR.string.social_recent_source_left_region)
    val blockedLabel = stringResource(UiComponentsR.string.social_recent_status_blocked)
    val detailSubtitle = buildList {
        add(sourceText)
        add(relativeText)
        if (canShowNearby && !isNearby && person.source != RecentInteractionSource.LEFT_REGION) {
            add(leftRegionLabel)
        }
        if (isBlocked) {
            add(blockedLabel)
        }
    }.joinToString(" · ")

    ThemedToolPanel(
        title = displayName,
        subtitle = detailSubtitle,
        onClose = onClose,
        modifier = modifier
            .fillMaxWidth()
            .testTag("recent_person_detail_sheet"),
    ) {
        ThemedContentColumn(
            modifier = Modifier
                .fillMaxWidth()
                .compactChromeAdaptiveVerticalScroll(),
        ) {
            var pendingTeleportPrompt by remember(person.id) { mutableStateOf<PendingTeleportPrompt?>(null) }
            pendingTeleportPrompt?.let { prompt ->
                HostTeleportMessageDialog(
                    host = host,
                    prompt = prompt,
                    onConfirm = { msg ->
                        pendingTeleportPrompt = null
                        val _ = runConnectedSessionAction(host.session) {
                            host.session.offerTeleport(prompt.targetId, msg)
                        }
                    },
                    onDismiss = { pendingTeleportPrompt = null },
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                val messageLabel = stringResource(ViewerResourceBridge.stringResByName("social_people_message", "Message"))
                ThemedChip(
                    label = messageLabel,
                    icon = LinkpointIcons.Comms.ChatThread,
                    active = true,
                    enabled = !hideNames && person.id != host.session.selfId,
                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                        messageLabel,
                        displayName,
                        "resident",
                    ),
                    onClick = {
                        if (!hideNames) {
                            onClose()
                            host.imTarget.value = person.id to (effectiveRawName ?: "")
                        }
                    },
                    modifier = Modifier.testTagForPersonId("recent_detail_im", person.id),
                )
                val profileLabel = stringResource(ViewerResourceBridge.stringResByName("social_people_profile", "Profile"))
                ThemedChip(
                    label = profileLabel,
                    icon = LinkpointIcons.Avatar.Profile,
                    enabled = !hideNames,
                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                        profileLabel,
                        displayName,
                        "resident",
                    ),
                    onClick = {
                        if (!hideNames) {
                            onOpenProfile(person.id, effectiveRawName ?: "")
                        }
                    },
                    modifier = Modifier.testTagForPersonId("recent_detail_profile", person.id),
                )
                if (!isFriend && person.id != host.session.selfId) {
                    val addFriendLabel = stringResource(ViewerResourceBridge.stringResByName("social_profile_extras_add_friend", "Add Friend"))
                    ThemedChip(
                        label = addFriendLabel,
                        icon = LinkpointIcons.Avatar.AddFriend,
                        enabled = isConnected && !hideNames,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                            addFriendLabel,
                            displayName,
                            "resident",
                        ),
                        onClick = {
                            if (!hideNames) {
                                val _ = runConnectedSessionAction(host.session) {
                                    host.session.sendFriendRequest(person.id)
                                }
                            }
                        },
                        modifier = Modifier.testTagForPersonId("recent_detail_add_friend", person.id),
                    )
                }
                val offerTpLabel = stringResource(ViewerResourceBridge.stringResByName("social_people_offer_teleport", "Offer Teleport"))
                ThemedChip(
                    label = offerTpLabel,
                    icon = LinkpointIcons.World.LocationPlace,
                    enabled = isConnected && !hideNames && person.id != host.session.selfId,
                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                        offerTpLabel,
                        displayName,
                        "resident",
                    ),
                    onClick = {
                        if (!hideNames) {
                            pendingTeleportPrompt = PendingTeleportPrompt(
                                targetId = person.id,
                                recipientName = displayName,
                                mode = TeleportMessageMode.OFFER,
                                isFriend = isFriend,
                            )
                        }
                    },
                    modifier = Modifier.testTagForPersonId("recent_detail_offer_tp", person.id),
                )
                val saveContactLabel = stringResource(
                    if (isSavedContact) ViewerResourceBridge.stringResByName("social_people_saved_contact", "Saved") else ViewerResourceBridge.stringResByName("social_people_save_contact", "Save Contact"),
                )
                ThemedChip(
                    label = saveContactLabel,
                    icon = LinkpointIcons.World.BookmarkAdd,
                    enabled = !isSavedContact && !hideNames && !effectiveRawName.isNullOrBlank(),
                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                        saveContactLabel,
                        displayName,
                        "resident",
                    ),
                    onClick = {
                        if (hideNames) return@ThemedChip
                        val name = effectiveRawName ?: return@ThemedChip
                        val now = System.currentTimeMillis()
                        host.saveContact(Contact(person.id.toString(), name, savedAt = now, updatedAt = now))
                    },
                    modifier = Modifier.testTagForPersonId("recent_detail_save_contact", person.id),
                )
                val blockLabel = stringResource(
                    if (isBlocked) ViewerResourceBridge.stringResByName("chat_action_unblock", "Unblock") else ViewerResourceBridge.stringResByName("chat_action_block", "Block"),
                )
                ThemedChip(
                    label = blockLabel,
                    icon = LinkpointIcons.Action.BlockBan,
                    accent = if (isBlocked) cs.primary else cs.error,
                    checked = isBlocked,
                    enabled = isConnected && person.id != host.session.selfId,
                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                        blockLabel,
                        displayName,
                        "resident",
                    ),
                    onClick = {
                        val label = effectiveRawName.orEmpty()
                        val _ = runConnectedSessionAction(host.session) {
                            if (isBlocked) {
                                host.session.unmuteEntity(person.id, label)
                            } else {
                                host.session.muteEntity(person.id, label, isObject = false)
                            }
                        }
                    },
                    modifier = Modifier.testTagForPersonId("recent_detail_block", person.id),
                )
                val reportLabel = stringResource(ViewerResourceBridge.stringResByName("report_abuse_title", "Report Abuse"))
                ThemedChip(
                    label = reportLabel,
                    icon = LinkpointIcons.Status.ReportAbuse,
                    accent = cs.error,
                    enabled = person.id != host.session.selfId,
                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                        reportLabel,
                        displayName,
                        "resident",
                    ),
                    onClick = {
                        host.openAbuseReport(
                            ViewerHost.AbuseReportTarget(
                                abuserId = person.id,
                                abuserName = effectiveRawName,
                            ),
                        )
                    },
                    modifier = Modifier.testTagForPersonId("recent_detail_report_abuse", person.id),
                )
            }
            val encounterSummary = if (hideLocation) null else formatEncounterContextSubtitle(person)
            if (encounterSummary != null) {
                ThemedSurface(
                    containerColor = cs.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTagForPersonId("recent_detail_encounter", person.id),
                ) {
                    val contentCs = MaterialTheme.colorScheme
                    Text(
                        text = encounterSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier.padding(
                            horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                look = LocalLinkpointLook.current,
                                defaultHorizontal = LocalLinkpointDensity.current.cardPadding,
                            ),
                            vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
                        ),
                    )
                }
            }
            if (!hideNames && person.id != host.session.selfId) {
                ResidentIdentityLinksAndNotesSection(
                    host = host,
                    residentId = person.id,
                    residentDisplayName = displayName,
                    onOpenAltProfile = { altId, altName ->
                        onClose()
                        onOpenProfile(altId, altName)
                    },
                )
            }
        }
    }
}

enum class PeopleSearchRelationship {
    SELF,
    FRIEND,
    OFFERED,
    NONE,
}

fun resolvePeopleSearchRelationship(
    agentId: UUID,
    selfId: UUID?,
    friendIds: Set<UUID>,
    outgoingFriendRequests: Set<UUID>,
): PeopleSearchRelationship = when {
    selfId != null && agentId == selfId -> PeopleSearchRelationship.SELF
    agentId in friendIds -> PeopleSearchRelationship.FRIEND
    agentId in outgoingFriendRequests -> PeopleSearchRelationship.OFFERED
    else -> PeopleSearchRelationship.NONE
}

fun residentAvatarMonogram(fullName: String): String {
    val parts = fullName.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (parts.isEmpty()) return ""
    val first = parts.first().firstOrNull()?.uppercaseChar()?.toString().orEmpty()
    val second = parts.getOrNull(1)?.firstOrNull()?.uppercaseChar()?.toString().orEmpty()
    return (first + second).take(2)
}

@Composable
fun PeopleSearchResultRow(
    person: DirPeopleResult,
    relationship: PeopleSearchRelationship,
    isConnected: Boolean,
    statusLabel: String,
    friendBadgeLabel: String,
    offeredBadgeLabel: String,
    addFriendLabel: String,
    imLabel: String,
    profileLabel: String,
    onAddFriend: () -> Unit,
    onOpenIm: () -> Unit,
    onOpenProfile: () -> Unit,
) {
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val monogram = remember(person.fullName) { residentAvatarMonogram(person.fullName) }

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTagForPersonId("grid_search_people_row", person.agentId),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedInitialsBadge(
                    text = monogram,
                    baseSize = 40.dp,
                    containerColor = contentCs.primaryContainer,
                    contentColor = contentCs.onPrimaryContainer,
                    modifier = Modifier.testTagForPersonId("grid_search_people_avatar", person.agentId),
                    shape = look.badgeShape,
                    textStyle = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    fallbackContent = {
                        Icon(
                            imageVector = LinkpointIcons.Avatar.ResidentRound,
                            contentDescription = null,
                            tint = contentCs.onPrimaryContainer,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        text = person.fullName,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (person.online) lp.ok else contentCs.onSurfaceVariant,
                    )
                }
                when (relationship) {
                    PeopleSearchRelationship.FRIEND -> {
                        ThemedStatusBadge(
                            label = friendBadgeLabel,
                            icon = LinkpointIcons.Status.Confirm,
                            tone = StatusBadgeTone.POSITIVE,
                            stateDescriptionText = friendBadgeLabel,
                            modifier = Modifier.testTagForPersonId("grid_search_people_relationship", person.agentId),
                        )
                    }

                    PeopleSearchRelationship.OFFERED -> {
                        ThemedStatusBadge(
                            label = offeredBadgeLabel,
                            icon = LinkpointIcons.Status.PresenceAway,
                            tone = StatusBadgeTone.NEUTRAL,
                            stateDescriptionText = offeredBadgeLabel,
                            modifier = Modifier.testTagForPersonId("grid_search_people_relationship", person.agentId),
                        )
                    }

                    PeopleSearchRelationship.SELF,
                    PeopleSearchRelationship.NONE,
                    -> Unit
                }
            }
            ThemedFlowActionRow(
                horizontalSpacing = 8.dp,
                verticalSpacing = 6.dp,
            ) {
                if (relationship == PeopleSearchRelationship.NONE) {
                    ThemedEntityActionButton(
                        actionLabel = addFriendLabel,
                        entityName = person.fullName,
                        onClick = onAddFriend,
                        style = EntityActionButtonStyle.FILLED,
                        icon = LinkpointIcons.Avatar.AddFriend,
                        enabled = isConnected,
                        modifier = Modifier.testTagForPersonId("grid_search_people_add_friend", person.agentId),
                    )
                }
                if (relationship != PeopleSearchRelationship.SELF) {
                    ThemedEntityActionButton(
                        actionLabel = imLabel,
                        entityName = person.fullName,
                        onClick = onOpenIm,
                        style = EntityActionButtonStyle.TONAL,
                        icon = LinkpointIcons.Comms.ChatThread,
                        modifier = Modifier.testTagForPersonId("grid_search_people_im", person.agentId),
                    )
                }
                ThemedEntityActionButton(
                    actionLabel = profileLabel,
                    entityName = person.fullName,
                    onClick = onOpenProfile,
                    style = EntityActionButtonStyle.OUTLINED,
                    icon = LinkpointIcons.Avatar.Profile,
                    modifier = Modifier.testTagForPersonId("grid_search_people_profile", person.agentId),
                )
            }
        }
    }
}
