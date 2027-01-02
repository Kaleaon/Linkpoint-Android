package app.linkpoint.viewer.ui

import android.content.SharedPreferences
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.SubViewBarWidthPolicy
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.inventoryLayoutModeOverride
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.ui.components.LocalLcarsRailHostedSubViewKey
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.ResponsiveReadingChromeContainer
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.resolvePanelReadingMeasure
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.util.Locale

/**
 * Returns true when the shell should suppress the top [SubViewBarHost] because the active screen
 * or compact Pip-Boy shell docks sub-view tabs in the bottom thumb zone (for example, Pip-Boy
 * Inventory owns [PipBoyInventoryThumbTabs] across compact and wide layouts, and Pip-Boy live
 * shell screens dock [SubViewBarHost] above `shell_pipboy_bottom_dock` only when neither a left
 * start rail nor a split-cockpit pane is active).
 */
internal fun shouldSuppressTopSubViewBar(
    navChrome: NavChrome,
    screenKey: String?,
    useStartRail: Boolean = false,
    inSplitPane: Boolean = false,
): Boolean {
    if (navChrome != NavChrome.PIP_BOY || screenKey == null) return false
    if (screenKey == ScreenSubViewRegistry.SCREEN_INVENTORY) return true
    return !useStartRail && !inSplitPane && ScreenSubViewRegistry.hasLiveShellConsumer(screenKey)
}

/**
 * Returns true when the shell should dock a shared bottom [SubViewBarHost] directly above
 * `shell_pipboy_bottom_dock` in compact Pip-Boy mode (when neither a start rail nor a split pane
 * is active). Excludes [ScreenSubViewRegistry.SCREEN_INVENTORY] because Pip-Boy Inventory renders
 * its own [PipBoyInventoryThumbTabs] bar.
 */
internal fun shouldDockBottomSubViewBar(
    navChrome: NavChrome,
    screenKey: String?,
    useStartRail: Boolean,
    inSplitPane: Boolean = false,
): Boolean = navChrome == NavChrome.PIP_BOY &&
    !useStartRail &&
    !inSplitPane &&
    screenKey != null &&
    screenKey != ScreenSubViewRegistry.SCREEN_INVENTORY &&
    ScreenSubViewRegistry.hasLiveShellConsumer(screenKey)

/**
 * Resolved sub-view state shared by [LcarsSplitFrameShell] and [SubViewBarHost] so Marketplace
 * grid gating, unread chat/inbox badges, and local-chat read synchronization stay in parity.
 */
@Immutable
internal data class ResolvedSubViewState(
    val screenKey: String,
    val entries: List<SubViewEntry>,
    val selectedId: String,
    val badgeCounts: Map<String, Int>,
    val onSelect: (String) -> Unit,
) {
    fun badgeCount(entry: SubViewEntry): Int = badgeCounts[entry.id] ?: 0
}

@Composable
internal fun rememberResolvedSubViewState(
    host: ViewerHost,
    screenKey: String?,
): ResolvedSubViewState? {
    if (screenKey == null || !ScreenSubViewRegistry.hasLiveShellConsumer(screenKey)) return null
    val subEntries = remember(screenKey) { host.subViews.entriesFor(screenKey) }
    if (subEntries.isEmpty()) return null

    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activeSubId = subViewSelections[screenKey] ?: subEntries.first().id
    val isChat = screenKey == ScreenSubViewRegistry.SCREEN_CHAT
    val isInventory = screenKey == ScreenSubViewRegistry.SCREEN_INVENTORY
    val gridProfile = if (isInventory) {
        host.session.gridCapabilityProfile.collectAsStateWithLifecycle().value
    } else {
        null
    }
    val hideMarketplaceTab = isInventory &&
        (
            gridProfile?.platform == app.linkpoint.core.net.GridPlatform.LOCAL ||
                gridProfile?.platform == app.linkpoint.core.net.GridPlatform.OPENSIM
            )
    val visibleSubEntries = remember(subEntries, hideMarketplaceTab) {
        if (hideMarketplaceTab) subEntries.filterNot { it.id == "marketplace" } else subEntries
    }
    if (visibleSubEntries.isEmpty()) return null
    LaunchedEffect(screenKey, hideMarketplaceTab, activeSubId) {
        if (hideMarketplaceTab && activeSubId == "marketplace") {
            host.inventoryNavigation.selectTab("all", recordHistory = false)
        }
    }
    val effectiveActiveSubId = if (hideMarketplaceTab && activeSubId == "marketplace") {
        visibleSubEntries.first().id
    } else {
        activeSubId
    }
    val unreadLocal: Int
    val unreadImTotal: Int
    val unreadGroupTotal: Int
    if (isChat) {
        val chatUnread by host.session.chatUnreadState.collectAsStateWithLifecycle()
        val unreadNotices by host.session.unreadNoticeCount.collectAsStateWithLifecycle()
        unreadLocal = chatUnread.localCount
        unreadImTotal = chatUnread.messagesTotal
        unreadGroupTotal = chatUnread.groupTotal + unreadNotices
    } else {
        unreadLocal = 0
        unreadImTotal = 0
        unreadGroupTotal = 0
    }
    val inventoryInboxCount = if (isInventory) {
        host.session.receivedItemsCount.collectAsStateWithLifecycle().value
    } else {
        0
    }
    val badgeCounts = remember(
        screenKey,
        visibleSubEntries,
        unreadLocal,
        unreadImTotal,
        unreadGroupTotal,
        inventoryInboxCount,
    ) {
        when (screenKey) {
            ScreenSubViewRegistry.SCREEN_CHAT -> visibleSubEntries.associate { entry ->
                entry.id to when (entry.id) {
                    "local" -> unreadLocal
                    "im" -> unreadImTotal
                    else -> unreadGroupTotal
                }
            }

            ScreenSubViewRegistry.SCREEN_INVENTORY -> mapOf("inbox" to inventoryInboxCount)

            else -> emptyMap()
        }
    }
    val onSelect: (String) -> Unit = remember(host, screenKey, isChat, isInventory) {
        { selected ->
            if (isInventory) {
                host.inventoryNavigation.selectTab(selected)
            } else {
                host.subViews.select(screenKey, selected)
            }
            if (isChat && selected == "local") {
                host.session.markLocalChatRead()
            }
        }
    }
    return ResolvedSubViewState(
        screenKey = screenKey,
        entries = visibleSubEntries,
        selectedId = effectiveActiveSubId,
        badgeCounts = badgeCounts,
        onSelect = onSelect,
    )
}

/**
 * Resolves the maximum width in [Dp] for shell-hosted [SubViewBarHost] chrome in BOOK posture
 * using [rememberBookLeadingPaneWidthDp] and [resolveBookLeadingPaneCanopyMaxWidth], subtracting
 * any active start rail (or leading safe-area offset) so interactive tabs never cross the vertical
 * hinge. Returns `null` on flat, tabletop, or non-separating viewports.
 */
@Composable
internal fun rememberSubViewBarBookMaxWidthDp(
    useStartRail: Boolean,
    leadingOffsetDp: Dp? = null,
): Dp? {
    val windowWidthDp = rememberWindowWidthDp()
    val bookLeadingPaneWidthDp = rememberBookLeadingPaneWidthDp(viewportWidthDp = windowWidthDp)
        ?: return null
    val fallbackRailWidthDp = rememberAdaptiveRailWidth(
        resolvePackRailBaseWidth(LpLayoutModel.geometryFor(LocalLinkpointLayout.current.key)),
    )
    return resolveBookLeadingPaneCanopyMaxWidth(
        bookLeadingPaneWidthDp = bookLeadingPaneWidthDp,
        useStartRail = useStartRail,
        startRailWidthDp = leadingOffsetDp ?: fallbackRailWidthDp,
        horizontalPadding = if (!useStartRail) leadingOffsetDp ?: 0.dp else 0.dp,
    )
}

internal fun SubViewBarWidthPolicy.toPanelContentWidthPolicy(): PanelContentWidthPolicy = when (this) {
    SubViewBarWidthPolicy.READING -> PanelContentWidthPolicy.READING
    SubViewBarWidthPolicy.WIDE_GRID -> PanelContentWidthPolicy.WIDE_GRID
    SubViewBarWidthPolicy.FULL_WORKSPACE -> PanelContentWidthPolicy.FULL_WORKSPACE
}

internal fun PanelContentWidthPolicy.toSubViewBarWidthPolicy(): SubViewBarWidthPolicy = when (this) {
    PanelContentWidthPolicy.READING -> SubViewBarWidthPolicy.READING
    PanelContentWidthPolicy.WIDE_GRID -> SubViewBarWidthPolicy.WIDE_GRID
    PanelContentWidthPolicy.FULL_WORKSPACE -> SubViewBarWidthPolicy.FULL_WORKSPACE
}

/**
 * Resolves the [PanelContentWidthPolicy] for shell-hosted [SubViewBarHost] chrome so reading-mode
 * screens align their tab strip to `LocalLinkpointLook.current.measure` (e.g. Press `520.dp`),
 * while wide-grid and full-workspace screens keep full-width chrome above their expanded bodies.
 */
internal fun resolveSubViewBarWidthPolicy(
    screenKey: String,
    activeSubView: String,
    isInventoryGridMode: Boolean = false,
    hasInventoryContent: Boolean = false,
    isParcelTerraformBoundsActive: Boolean = false,
    hasSearchDestinationsUrl: Boolean = false,
    hasSearchWebUrl: Boolean = false,
    isOutfitsGridMode: Boolean = true,
    isRadarTwoPaneActive: Boolean = false,
    isFriendsTwoPaneActive: Boolean = false,
): PanelContentWidthPolicy = when (screenKey.uppercase(Locale.ROOT)) {
    ScreenSubViewRegistry.SCREEN_MAP -> PanelContentWidthPolicy.FULL_WORKSPACE

    ScreenSubViewRegistry.SCREEN_RADAR -> if (isRadarTwoPaneActive) {
        PanelContentWidthPolicy.FULL_WORKSPACE
    } else {
        PanelContentWidthPolicy.READING
    }

    ScreenSubViewRegistry.SCREEN_PEOPLE -> if (isFriendsTwoPaneActive) {
        PanelContentWidthPolicy.FULL_WORKSPACE
    } else {
        PanelContentWidthPolicy.READING
    }

    ScreenSubViewRegistry.SCREEN_PARCEL -> if (
        activeSubView == "terraform" &&
        isParcelTerraformBoundsActive
    ) {
        PanelContentWidthPolicy.FULL_WORKSPACE
    } else {
        PanelContentWidthPolicy.READING
    }

    ScreenSubViewRegistry.SCREEN_SEARCH -> if (
        (activeSubView == "destinations" && hasSearchDestinationsUrl) ||
        (activeSubView == "web" && hasSearchWebUrl)
    ) {
        PanelContentWidthPolicy.FULL_WORKSPACE
    } else {
        PanelContentWidthPolicy.READING
    }

    ScreenSubViewRegistry.SCREEN_OUTFITS -> if (
        (activeSubView == "saved" || activeSubView == "starters") &&
        isOutfitsGridMode
    ) {
        PanelContentWidthPolicy.WIDE_GRID
    } else {
        PanelContentWidthPolicy.READING
    }

    ScreenSubViewRegistry.SCREEN_INVENTORY -> if (
        activeSubView != "marketplace" &&
        isInventoryGridMode &&
        hasInventoryContent
    ) {
        PanelContentWidthPolicy.WIDE_GRID
    } else {
        PanelContentWidthPolicy.READING
    }

    ScreenSubViewRegistry.SCREEN_GESTURES -> if (activeSubView == "editor") {
        PanelContentWidthPolicy.READING
    } else {
        PanelContentWidthPolicy.WIDE_GRID
    }

    else -> PanelContentWidthPolicy.READING
}

@Composable
private fun rememberSubViewBarInventoryGridModeActive(host: ViewerHost): Boolean {
    val defaultLayoutMode = rememberPackDefaultInventoryLayoutMode()
    var persistedOverride by remember(host) { mutableStateOf(host.prefs.inventoryLayoutModeOverride) }
    DisposableEffect(host) {
        persistedOverride = host.prefs.inventoryLayoutModeOverride
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == Prefs.KEY_INVENTORY_LAYOUT_MODE) {
                persistedOverride = host.prefs.inventoryLayoutModeOverride
            }
        }
        host.prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose {
            host.prefs.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }
    return InventoryLayoutMode.fromPrefValue(
        value = persistedOverride,
        defaultMode = defaultLayoutMode,
    ) == InventoryLayoutMode.GRID
}

/**
 * Shared segmented sub-view bar host used by both the main shell and [AdaptiveSplitCockpitPane].
 * Only renders when [screenKey] is in [ScreenSubViewRegistry.LIVE_SHELL_SCREENS] so screens with
 * local tabs or single-list layouts never display inert or duplicate bars.
 */
@Composable
internal fun SubViewBarHost(
    host: ViewerHost,
    screenKey: String?,
    modifier: Modifier = Modifier,
    hideOnLcars: Boolean = true,
    compact: Boolean = false,
    bookMaxWidthDp: Dp? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
) {
    if (screenKey == null || !ScreenSubViewRegistry.hasLiveShellConsumer(screenKey)) return
    val isHostedByLcarsRail = LocalLcarsRailHostedSubViewKey.current == screenKey
    val suppressSegmentedBarForLcarsRail = hideOnLcars && isHostedByLcarsRail
    val resolved = rememberResolvedSubViewState(host = host, screenKey = screenKey) ?: return

    val isInventoryScreen = screenKey.equals(ScreenSubViewRegistry.SCREEN_INVENTORY, ignoreCase = true)
    val isInventoryGridMode = if (isInventoryScreen) {
        rememberSubViewBarInventoryGridModeActive(host = host)
    } else {
        false
    }
    val hasInventoryContent = if (isInventoryScreen) {
        val hasInventoryFlow = remember(host.session.inventory) {
            host.session.inventory
                .map { it.rootId != null }
                .distinctUntilChanged()
        }
        hasInventoryFlow.collectAsStateWithLifecycle(
            initialValue = false,
        ).value
    } else {
        false
    }
    val isParcelScreen = screenKey.equals(ScreenSubViewRegistry.SCREEN_PARCEL, ignoreCase = true)
    val isParcelTerraformBoundsActive = if (isParcelScreen) {
        val hasParcel = host.session.parcel.collectAsStateWithLifecycle().value != null
        val terraformBoundsActive = host.subViews.parcelTerraformBoundsActive.collectAsStateWithLifecycle().value
        hasParcel && terraformBoundsActive
    } else {
        false
    }
    val isSearchScreen = screenKey.equals(ScreenSubViewRegistry.SCREEN_SEARCH, ignoreCase = true)
    val activeSearchGrid = if (isSearchScreen) {
        host.activeGrid.collectAsStateWithLifecycle().value
    } else {
        null
    }
    val hasSearchDestinationsUrl = activeSearchGrid != null &&
        PlacesUiLogic.destinationsUrlForGrid(activeSearchGrid).isNotBlank()
    val hasSearchWebUrl = activeSearchGrid != null &&
        PlacesUiLogic.searchUrlForGrid(activeSearchGrid).isNotBlank()
    val isOutfitsScreen = screenKey.equals(ScreenSubViewRegistry.SCREEN_OUTFITS, ignoreCase = true)
    val isOutfitsGridMode = if (isOutfitsScreen) {
        val outfitsGridModes = host.subViews.outfitsGridModes.collectAsStateWithLifecycle().value
        outfitsGridModes[resolved.selectedId] ?: true
    } else {
        true
    }
    val isRadarScreen = screenKey.equals(ScreenSubViewRegistry.SCREEN_RADAR, ignoreCase = true)
    val isRadarTwoPaneActive = if (isRadarScreen) {
        host.subViews.radarTwoPaneActive.collectAsStateWithLifecycle().value
    } else {
        false
    }
    val isPeopleScreen = screenKey.equals(ScreenSubViewRegistry.SCREEN_PEOPLE, ignoreCase = true)
    val isFriendsTwoPaneActive = if (isPeopleScreen) {
        host.subViews.friendsTwoPaneActive.collectAsStateWithLifecycle().value
    } else {
        false
    }
    val reportedWidthPolicyFlow = remember(host.subViews, screenKey) {
        host.subViews.activeWidthPolicyFlow(screenKey)
    }
    val reportedWidthPolicy = reportedWidthPolicyFlow.collectAsStateWithLifecycle(
        initialValue = host.subViews.activeWidthPolicy(screenKey),
    ).value
    val widthPolicy = reportedWidthPolicy?.toPanelContentWidthPolicy()
        ?: resolveSubViewBarWidthPolicy(
            screenKey = screenKey,
            activeSubView = resolved.selectedId,
            isInventoryGridMode = isInventoryGridMode,
            hasInventoryContent = hasInventoryContent,
            isParcelTerraformBoundsActive = isParcelTerraformBoundsActive,
            hasSearchDestinationsUrl = hasSearchDestinationsUrl,
            hasSearchWebUrl = hasSearchWebUrl,
            isOutfitsGridMode = isOutfitsGridMode,
            isRadarTwoPaneActive = isRadarTwoPaneActive,
            isFriendsTwoPaneActive = isFriendsTwoPaneActive,
        )
    val readingMeasureMaxWidthDp = resolvePanelReadingMeasure(
        lookMeasure = LocalLinkpointLook.current.measure,
        widthPolicy = widthPolicy,
    )
    val clampedModifier = if (bookMaxWidthDp != null) {
        modifier.widthIn(max = bookMaxWidthDp)
    } else {
        modifier
    }
    val outerAvailableWidth = bookMaxWidthDp
        ?: LocalCompactNavBarAvailableWidth.current
        ?: rememberWindowWidthDp()
    val effectiveAvailableWidth = if (readingMeasureMaxWidthDp != null) {
        minOf(outerAvailableWidth, readingMeasureMaxWidthDp)
    } else {
        outerAvailableWidth
    }
    val shouldProvideAvailableWidth = bookMaxWidthDp != null || readingMeasureMaxWidthDp != null
    val isChatThreadOpen = if (trailingContent == null && screenKey == ScreenSubViewRegistry.SCREEN_CHAT) {
        rememberIsChatThreadOpen(
            host = host,
            activeSubView = resolved.selectedId,
        )
    } else {
        false
    }
    val effectiveTrailingContent: (@Composable RowScope.() -> Unit)? = when {
        trailingContent != null -> trailingContent

        screenKey == ScreenSubViewRegistry.SCREEN_CHAT && !isChatThreadOpen -> {
            {
                ChatSubViewTrailingActions(
                    host = host,
                    activeSubView = resolved.selectedId,
                    availableWidth = effectiveAvailableWidth,
                )
            }
        }

        else -> null
    }
    if (suppressSegmentedBarForLcarsRail && effectiveTrailingContent == null) return
    val renderBar: @Composable () -> Unit = {
        ResponsiveReadingChromeContainer(
            modifier = clampedModifier,
            widthPolicy = widthPolicy,
            maxWidth = Dp.Unspecified,
        ) {
            if (suppressSegmentedBarForLcarsRail) {
                val spacing = LocalLinkpointLook.current.densityTokens.listSpacing
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("subview_rail_hosted_trailing_bar"),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .padding(horizontal = spacing)
                            .testTag("themed_segmented_subview_bar_trailing"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(spacing / 2),
                        content = checkNotNull(effectiveTrailingContent),
                    )
                }
            } else {
                ThemedSegmentedSubViewBar(
                    entries = resolved.entries,
                    selectedId = resolved.selectedId,
                    onSelect = resolved.onSelect,
                    hideOnLcars = false,
                    compact = compact,
                    labelProvider = { entry ->
                        entry.labelRes?.let { stringResource(it) } ?: entry.label
                    },
                    badgeCountProvider = resolved::badgeCount,
                    badgeTagProvider = { entry ->
                        when (screenKey) {
                            ScreenSubViewRegistry.SCREEN_CHAT -> when (entry.id) {
                                "local" -> "chat_tab_local_badge"
                                "im" -> "chat_tab_messages_badge"
                                else -> "chat_tab_groups_badge"
                            }

                            ScreenSubViewRegistry.SCREEN_INVENTORY -> if (entry.id == "inbox") {
                                "inventory_tab_inbox_badge"
                            } else {
                                null
                            }

                            else -> null
                        }
                    },
                    testTagProvider = { entry ->
                        when (screenKey) {
                            ScreenSubViewRegistry.SCREEN_CHAT -> when (entry.id) {
                                "local" -> "chat_tab_local"
                                "im" -> "chat_tab_messages"
                                else -> "chat_tab_groups"
                            }

                            ScreenSubViewRegistry.SCREEN_PEOPLE -> "people_tab_${entry.id}"

                            ScreenSubViewRegistry.SCREEN_CONTACTS -> "contacts_tab_${entry.id}"

                            ScreenSubViewRegistry.SCREEN_RADAR -> "radar_tab_${entry.id}"

                            ScreenSubViewRegistry.SCREEN_MAP -> "map_tab_${entry.id}"

                            ScreenSubViewRegistry.SCREEN_INVENTORY -> "inventory_tab_${entry.id}"

                            ScreenSubViewRegistry.SCREEN_MUTE_LIST -> "blocked_filter_${entry.id}"

                            ScreenSubViewRegistry.SCREEN_PARCEL -> "parcel_tab_${entry.id}"

                            ScreenSubViewRegistry.SCREEN_SEARCH -> "grid_search_tab_${entry.id}"

                            ScreenSubViewRegistry.SCREEN_PROFILE -> "profile_tab_${entry.id}"

                            ScreenSubViewRegistry.SCREEN_OUTFITS -> when (entry.id) {
                                "outfits" -> "outfits_tab_outfits"
                                "saved" -> "outfits_tab_saved"
                                "starters" -> "outfits_tab_starters"
                                else -> "outfits_tab_appearance"
                            }

                            ScreenSubViewRegistry.SCREEN_CALENDAR -> "calendar_tab_${entry.id}"

                            ScreenSubViewRegistry.SCREEN_ASSET_BLACKLIST -> "blacklist_scope_${entry.id}"

                            ScreenSubViewRegistry.SCREEN_ROUTINES_AND_RULES -> "automation_tab_${entry.id}"

                            ScreenSubViewRegistry.SCREEN_SOUND -> "sound_screen_tab_${entry.id}"

                            ScreenSubViewRegistry.SCREEN_DESTINATIONS -> "destinations_tab_${entry.id}"

                            ScreenSubViewRegistry.SCREEN_GESTURES -> "gestures_tab_${entry.id}"

                            else -> "subview_tab_${screenKey.lowercase()}_${entry.id}"
                        }
                    },
                    trailingContent = effectiveTrailingContent,
                )
            }
        }
    }
    if (shouldProvideAvailableWidth) {
        CompositionLocalProvider(LocalCompactNavBarAvailableWidth provides effectiveAvailableWidth) {
            renderBar()
        }
    } else {
        renderBar()
    }
}

/**
 * Resolves the canonical [ScreenSubViewRegistry] key for the active navigation destination,
 * shared between the LCARS spine rail and the unified shell-hosted [ThemedSegmentedSubViewBar].
 */
internal fun resolveSubViewKey(
    destination: NavDestination,
    activeMoreSubscreen: String?,
    activeWorldToolName: String?,
    activePeopleHubTab: String? = null,
): String? = when (destination) {
    NavDestination.CHAT -> ScreenSubViewRegistry.SCREEN_CHAT

    // PeopleHubScreen anchors its parent section tabs at the top and each child sub-screen
    // (Friends, Nearby, Groups, Contacts) hosts its own secondary filter strip directly beneath them.
    NavDestination.FRIENDS -> null

    NavDestination.RADAR -> ScreenSubViewRegistry.SCREEN_RADAR

    NavDestination.GROUPS -> ScreenSubViewRegistry.SCREEN_GROUPS

    NavDestination.MAP -> ScreenSubViewRegistry.SCREEN_MAP

    // Self-managed 3D overlays (SCREEN_WORLD, SCREEN_BUILD) own their in-viewport chrome
    // and are explicitly excluded from persistent shell and spine sub-view bars.
    NavDestination.WORLD -> null

    NavDestination.INVENTORY -> ScreenSubViewRegistry.SCREEN_INVENTORY

    NavDestination.OUTFITS -> ScreenSubViewRegistry.SCREEN_OUTFITS

    NavDestination.OBJECTS -> ScreenSubViewRegistry.SCREEN_OBJECTS

    NavDestination.PARCEL -> ScreenSubViewRegistry.SCREEN_PARCEL

    NavDestination.TRANSACTIONS -> ScreenSubViewRegistry.SCREEN_TRANSACTIONS

    NavDestination.MUTE_LIST -> ScreenSubViewRegistry.SCREEN_MUTE_LIST

    NavDestination.MORE -> when (activeMoreSubscreen) {
        "INVENTORY" -> ScreenSubViewRegistry.SCREEN_INVENTORY
        "OUTFITS" -> ScreenSubViewRegistry.SCREEN_OUTFITS
        "GRID_SEARCH" -> ScreenSubViewRegistry.SCREEN_SEARCH
        "AREA_SEARCH" -> ScreenSubViewRegistry.SCREEN_OBJECTS
        "GROUPS" -> ScreenSubViewRegistry.SCREEN_GROUPS
        "PARCEL" -> ScreenSubViewRegistry.SCREEN_PARCEL
        "TRANSACTIONS" -> ScreenSubViewRegistry.SCREEN_TRANSACTIONS
        "BLOCKED" -> ScreenSubViewRegistry.SCREEN_MUTE_LIST
        "SETTINGS" -> ScreenSubViewRegistry.SCREEN_SETTINGS
        "CACHE" -> ScreenSubViewRegistry.SCREEN_CACHE
        "NOTICES" -> ScreenSubViewRegistry.SCREEN_NOTICES
        "TELEPORT" -> ScreenSubViewRegistry.SCREEN_TELEPORT
        "PROFILE" -> ScreenSubViewRegistry.SCREEN_PROFILE
        "DIAGNOSTICS" -> ScreenSubViewRegistry.SCREEN_DIAGNOSTICS
        "OFFLINE_GRID" -> ScreenSubViewRegistry.SCREEN_OFFLINE_GRID
        "GRID_CONSOLE" -> ScreenSubViewRegistry.SCREEN_GRID_CONSOLE
        "CALENDAR" -> ScreenSubViewRegistry.SCREEN_CALENDAR
        "SOUND" -> ScreenSubViewRegistry.SCREEN_SOUND
        "ASSET_BLACKLIST" -> ScreenSubViewRegistry.SCREEN_ASSET_BLACKLIST
        "DESTINATIONS" -> ScreenSubViewRegistry.SCREEN_DESTINATIONS
        "GESTURES" -> ScreenSubViewRegistry.SCREEN_GESTURES
        else -> null
    }
}
