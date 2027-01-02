package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import app.linkpoint.viewer.data.NavigationLayoutSettings
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.NavChrome

/**
 * Canonical navigation destination model aligned with `navigation-taxonomy.v1.json` in linkpoint-design.
 *
 * - Wide navigation rails and compact phone bottom bars (`< 720.dp`) default to the 5-item
 *   [PRIMARY_ITEMS] / [COMPACT_ITEMS] projection (`Chat`, `Friends`, `Map`, `3D View`, `More`)
 *   so touch targets remain `>= 48.dp` without label truncation, while `Inventory` surfaces under
 *   `World and Assets` in the More hub (users can still opt in to up to 6 compact slots).
 * - Compact Metro top pivots default to the 4 canonical [COMPACT_PIVOT_ITEMS] sections.
 */
enum class NavDestination(
    val label: String,
    @param:StringRes val labelRes: Int,
    @param:StringRes val railLabelRes: Int,
    @param:StringRes val compactShortLabelRes: Int = labelRes,
    val icon: ImageVector,
    val isCompactPrimary: Boolean,
    val testTagKey: String,
) {
    CHAT(
        label = "Chat",
        labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_CHAT),
        railLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_CHAT),
        compactShortLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_CHAT_COMPACT),
        icon = LinkpointIcons.Comms.ChatThread,
        isCompactPrimary = true,
        testTagKey = "chat",
    ),
    FRIENDS(
        label = "Friends",
        labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_PEOPLE),
        railLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_FRIENDS),
        compactShortLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_PEOPLE_COMPACT),
        icon = LinkpointIcons.Avatar.People,
        isCompactPrimary = true,
        testTagKey = "people",
    ),
    RADAR(
        label = "Radar",
        labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_RADAR),
        railLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_RADAR),
        icon = LinkpointIcons.Nav.Radar,
        isCompactPrimary = false,
        testTagKey = "radar",
    ),
    GROUPS(
        label = "Groups",
        labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_GROUPS),
        railLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_GROUPS),
        icon = LinkpointIcons.Avatar.NearbyGroup,
        isCompactPrimary = false,
        testTagKey = "groups",
    ),
    MAP(
        label = "Map",
        labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_MAP),
        railLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_MAP),
        icon = LinkpointIcons.Nav.WorldMap,
        isCompactPrimary = true,
        testTagKey = "map",
    ),
    WORLD(
        label = "3D World",
        labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_WORLD),
        railLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_WORLD_RAIL),
        icon = LinkpointIcons.World.PublicGlobe,
        isCompactPrimary = true,
        testTagKey = "world",
    ),
    INVENTORY(
        label = "Inventory",
        labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_INVENTORY),
        railLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_INVENTORY),
        compactShortLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_INVENTORY_COMPACT),
        icon = LinkpointIcons.Inventory.Object,
        isCompactPrimary = false,
        testTagKey = "inventory",
    ),
    OUTFITS(
        label = "Outfits",
        labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_OUTFITS),
        railLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_OUTFITS),
        icon = LinkpointIcons.Avatar.Outfit,
        isCompactPrimary = false,
        testTagKey = "outfits",
    ),
    OBJECTS(
        label = "Objects",
        labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_OBJECTS),
        railLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_OBJECTS),
        icon = LinkpointIcons.World.Object3d,
        isCompactPrimary = false,
        testTagKey = "objects",
    ),
    PARCEL(
        label = "Parcel",
        labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_PARCEL),
        railLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_PARCEL),
        icon = LinkpointIcons.World.ParcelLandscape,
        isCompactPrimary = false,
        testTagKey = "parcel",
    ),
    TRANSACTIONS(
        label = "Transactions",
        labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_TRANSACTIONS),
        railLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_TRANSACTIONS),
        icon = LinkpointIcons.System.Wallet,
        isCompactPrimary = false,
        testTagKey = "transactions",
    ),
    MUTE_LIST(
        label = "Mute List",
        labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_MUTE_LIST),
        railLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_MUTE_LIST),
        icon = LinkpointIcons.Media.VolumeMuted,
        isCompactPrimary = false,
        testTagKey = "mute_list",
    ),
    MORE(
        label = "More",
        labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_MORE),
        railLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_MORE),
        icon = LinkpointIcons.Nav.MoreOverflow,
        isCompactPrimary = true,
        testTagKey = "more",
    ),
    ;

    /** Maps this destination to the canonical 5-bucket telemetry tab name for [ViewerHost.activeAppTab]. */
    fun toTelemetryTabName(): String = when (this) {
        CHAT -> "CHAT"
        FRIENDS, RADAR, GROUPS -> "PEOPLE"
        MAP -> "MAP"
        WORLD -> "WORLD"
        INVENTORY, OUTFITS, OBJECTS, PARCEL, TRANSACTIONS, MUTE_LIST, MORE -> "MORE"
    }

    /** Maps wide-rail secondary destinations to their `MoreScreen` telemetry identifier. */
    fun toCompatMoreSubscreen(): String? = when (this) {
        GROUPS -> "GROUPS"
        OUTFITS -> "OUTFITS"
        OBJECTS -> "AREA_SEARCH"
        PARCEL -> "PARCEL"
        TRANSACTIONS -> "TRANSACTIONS"
        MUTE_LIST -> "BLOCKED"
        else -> null
    }

    /** Whether this destination is pinned as an invariant recovery path and cannot be hidden. */
    val isPinnedRecovery: Boolean
        get() = this in PINNED_RECOVERY_DESTINATIONS

    /**
     * Projects this destination onto the active [visibleCompactItems] rendered in a compact bar.
     *
     * - Returns `this` when present in [visibleCompactItems].
     * - Projects [INVENTORY] to [MORE] when [MORE] is visible.
     * - Projects [RADAR] to [FRIENDS] when [RADAR] is hidden and [FRIENDS] is visible.
     * - Otherwise falls back to [MORE] when visible, or to the first item in [visibleCompactItems].
     */
    fun compactSelection(
        visibleCompactItems: List<NavDestination> = COMPACT_ITEMS,
    ): NavDestination = when {
        this in visibleCompactItems -> this
        this == INVENTORY && MORE in visibleCompactItems -> MORE
        this == RADAR && FRIENDS in visibleCompactItems -> FRIENDS
        MORE in visibleCompactItems -> MORE
        visibleCompactItems.isNotEmpty() -> visibleCompactItems.first()
        else -> MORE
    }

    /**
     * Projects this destination onto the active [visiblePivotItems] rendered in a pivot strip.
     *
     * - Returns `this` when present in [visiblePivotItems].
     * - Projects [RADAR] to [FRIENDS] when [RADAR] is hidden and [FRIENDS] is visible.
     * - Returns `null` otherwise (e.g. overflow destinations or when [FRIENDS] is hidden)
     *   so pivot strips do not falsely highlight an unrelated tab.
     */
    fun pivotSelection(
        visiblePivotItems: List<NavDestination>,
    ): NavDestination? = when {
        this in visiblePivotItems -> this
        this == RADAR && FRIENDS in visiblePivotItems -> FRIENDS
        else -> null
    }

    companion object {
        /** Canonical primary destinations for wide rails, LCARS spines, and pivots (Radar lives under People Nearby). */
        val ALL_ITEMS: List<NavDestination> = entries.filterNot { it == RADAR }

        /**
         * Canonical 5-item primary destination list rendered by wide navigation rails across all
         * 21 layout-pack shells, aligned with `wideRailIds` and `compactTabIds` in
         * `navigation-taxonomy.v1.json`.
         */
        val PRIMARY_ITEMS: List<NavDestination> = listOf(
            CHAT,
            FRIENDS,
            MAP,
            WORLD,
            MORE,
        )

        /** 5-item default compact projection for phone bottom bars (`< 720.dp`). */
        val COMPACT_ITEMS: List<NavDestination> = entries.filter { it.isCompactPrimary }

        /** Compact bottom-bar slots that [GROUPS] may replace when opted in via Settings. */
        val COMPACT_SWAPPABLE_SLOTS: List<NavDestination> = listOf(
            FRIENDS,
            MAP,
            CHAT,
        )

        /** Default compact slot swapped when a user enables pinning [GROUPS] to the compact bar. */
        val DEFAULT_GROUPS_SWAP_SLOT: NavDestination = MAP

        /**
         * Resolves the 6-item compact bottom-bar destination list for an optional [groupsReplacedSlot].
         * When [groupsReplacedSlot] is null or not in [COMPACT_SWAPPABLE_SLOTS], returns [COMPACT_ITEMS].
         */
        fun resolveCompactItems(groupsReplacedSlot: NavDestination?): List<NavDestination> {
            val target = groupsReplacedSlot?.takeIf { it in COMPACT_SWAPPABLE_SLOTS } ?: return COMPACT_ITEMS
            return COMPACT_ITEMS.map { if (it == target) GROUPS else it }
        }

        /** 4-item canonical compact pivot projection (`compactPivotSections` in navigation-taxonomy.v1.json). */
        val COMPACT_PIVOT_ITEMS: List<NavDestination> = listOf(
            WORLD,
            CHAT,
            FRIENDS,
            INVENTORY,
        )

        /**
         * Invariant recovery floor: 3D World and More remain visible across navigation
         * customization so users can never strand 3D World, Settings, or displaced tabs.
         */
        val PINNED_RECOVERY_DESTINATIONS: Set<NavDestination> = setOf(
            WORLD,
            MORE,
        )

        /** Resolves both canonical 13-destination names and legacy telemetry / MCP route names. */
        fun fromRouteName(raw: String): NavDestination? {
            val normalized = raw.trim().uppercase()
            return when (normalized) {
                "PEOPLE", "FRIENDS" -> FRIENDS
                "GROUPS" -> GROUPS
                "BLOCKED", "MUTED", "MUTE_LIST" -> MUTE_LIST
                "AREA_SEARCH", "OBJECTS" -> OBJECTS
                "L$", "WALLET", "TRANSACTIONS" -> TRANSACTIONS
                else -> entries.firstOrNull { it.name == normalized }
            }
        }
    }
}

/**
 * Destination-keyed LCARS spine code labels covering every [NavDestination] entry so LCARS
 * wide rails never rely on positional indices.
 */
val LCARS_DESTINATION_CODES: Map<NavDestination, String> = mapOf(
    NavDestination.CHAT to "01-CHT",
    NavDestination.FRIENDS to "02-FRN",
    NavDestination.RADAR to "03-RDR",
    NavDestination.GROUPS to "04-GRP",
    NavDestination.MAP to "05-MAP",
    NavDestination.WORLD to "06-WRL",
    NavDestination.INVENTORY to "07-INV",
    NavDestination.OUTFITS to "08-OTF",
    NavDestination.OBJECTS to "09-OBJ",
    NavDestination.PARCEL to "10-PRC",
    NavDestination.TRANSACTIONS to "11-L$",
    NavDestination.MUTE_LIST to "12-MUT",
    NavDestination.MORE to "13-SYS",
)

/**
 * Projects [NavigationLayoutSettings] into the immutable [NavigationLayoutProjection] consumed by
 * all 21 Linkpoint layout-pack shells while enforcing the protected recovery floor
 * ([NavDestination.WORLD] and [NavDestination.MORE] in compact and wide bars; [NavDestination.WORLD]
 * in compact pivots).
 *
 * When this configuration is still at [NavigationLayoutSettings.DEFAULT] and a non-empty legacy
 * [compactGroupsSlot] is provided, [NavDestination.GROUPS] is swapped into that swappable slot so
 * pre-migration preferences remain intact until customized or reset.
 */
fun NavigationLayoutSettings.toProjection(
    compactGroupsSlot: String = "",
): NavigationLayoutProjection {
    val effective = withLegacyCompactGroupsSlot(compactGroupsSlot)
    val visible = enforceRequiredDestinations(
        candidates = effective.visibleDestinationOrder()
            .mapNotNull(NavDestination::fromRouteName)
            .filter { it in NavDestination.ALL_ITEMS },
        required = NavDestination.PINNED_RECOVERY_DESTINATIONS,
    )
    val wide = enforceRequiredDestinations(
        candidates = effective.wideDestinationOrder()
            .mapNotNull(NavDestination::fromRouteName)
            .filter { it in NavDestination.ALL_ITEMS },
        required = NavDestination.PINNED_RECOVERY_DESTINATIONS,
    )
    val compact = enforceRequiredDestinations(
        candidates = effective.compactDestinationOrder()
            .mapNotNull(NavDestination::fromRouteName)
            .filter { it in NavDestination.ALL_ITEMS },
        required = NavDestination.PINNED_RECOVERY_DESTINATIONS,
    )
    val pivot = buildPivotItems(
        visible = visible,
        maxSlots = effective.compactPrimarySlots,
    )
    return NavigationLayoutProjection(
        compactItems = compact,
        wideItems = wide,
        pivotItems = pivot,
        overflowItems = visible.filterNot { it in pivot },
    )
}

private fun buildPivotItems(
    visible: List<NavDestination>,
    maxSlots: Int,
): List<NavDestination> {
    val eligible = visible.filter { it != NavDestination.MORE }.distinct()
    val slotCap = maxSlots.coerceAtLeast(1)
    val selected = eligible.take(slotCap).toMutableList()
    if (NavDestination.WORLD !in selected) {
        val replaceIndex = selected.indexOfLast { it != NavDestination.WORLD }
        if (replaceIndex >= 0) {
            selected[replaceIndex] = NavDestination.WORLD
        } else {
            selected += NavDestination.WORLD
        }
    }
    return selected
}

/**
 * Active navigation chrome layout mode rendered by the current shell.
 *
 * Shared between shell rendering (`MetroPivotShell`, `PspXmbShell`, and start-rail shells) and
 * `MoreScreen` recovery visibility so displaced destinations are surfaced without duplication.
 */
enum class RenderedNavChromeMode {
    /** Start navigation rail rendering [NavigationLayoutProjection.wideItems]. */
    START_RAIL,

    /** Compact bottom bar rendering [NavigationLayoutProjection.compactItems]. */
    COMPACT_BAR,

    /** Top pivot strip rendering [NavigationLayoutProjection.pivotItems] without a compact bottom bar. */
    PIVOT_ONLY,

    /** Both top pivot strip (`pivotItems`) and compact bottom bar (`compactItems`) rendered together. */
    DUAL_PIVOT_AND_COMPACT,

    /** Desktop floaters workspace rendering the desktop menu bar and taskbar instead of rail or bottom chrome. */
    DESKTOP_WORKSPACE,
}

/**
 * Resolves the single active [RenderedNavChromeMode] from shell chrome, rail, posture, and desktop
 * workspace state.
 */
fun resolveRenderedNavChromeMode(
    effectiveNavChrome: NavChrome,
    useStartRail: Boolean,
    isUltraCompact: Boolean,
    suppressPspPivotStrip: Boolean,
    isDesktopShellActive: Boolean = false,
): RenderedNavChromeMode = when {
    isDesktopShellActive -> RenderedNavChromeMode.DESKTOP_WORKSPACE

    useStartRail -> RenderedNavChromeMode.START_RAIL

    effectiveNavChrome == NavChrome.TOP_PIVOT ->
        if (isUltraCompact) RenderedNavChromeMode.COMPACT_BAR else RenderedNavChromeMode.PIVOT_ONLY

    effectiveNavChrome == NavChrome.PSP_XMB ->
        if (suppressPspPivotStrip) RenderedNavChromeMode.COMPACT_BAR else RenderedNavChromeMode.DUAL_PIVOT_AND_COMPACT

    else -> RenderedNavChromeMode.COMPACT_BAR
}

/**
 * Selects the active visible [NavDestination] list rendered by the current shell chrome so
 * `MoreScreen` can dynamically surface displaced or hidden primary tabs for recovery.
 */
fun resolveVisibleNavDestinations(
    navLayout: NavigationLayoutProjection,
    chromeMode: RenderedNavChromeMode,
): List<NavDestination> = when (chromeMode) {
    RenderedNavChromeMode.START_RAIL -> navLayout.wideItems
    RenderedNavChromeMode.COMPACT_BAR -> navLayout.compactItems
    RenderedNavChromeMode.PIVOT_ONLY -> navLayout.pivotItems
    RenderedNavChromeMode.DUAL_PIVOT_AND_COMPACT -> (navLayout.pivotItems + navLayout.compactItems).distinct()
    RenderedNavChromeMode.DESKTOP_WORKSPACE -> emptyList()
}

/**
 * Resolves the active shell home destination from [navLayout] (and an optional [chromeMode]).
 *
 * Selects the first visible destination other than [NavDestination.MORE] from the active layout
 * projection, falling back to [NavDestination.WORLD] when no other primary tab is visible.
 */
fun resolveHomeDestination(
    navLayout: NavigationLayoutProjection = NavigationLayoutProjection.DEFAULT,
    chromeMode: RenderedNavChromeMode? = null,
): NavDestination {
    val visible = if (chromeMode != null) {
        resolveVisibleNavDestinations(
            navLayout = navLayout,
            chromeMode = chromeMode,
        )
    } else {
        (navLayout.compactItems + navLayout.wideItems + navLayout.pivotItems).distinct()
    }
    return visible.firstOrNull { it != NavDestination.MORE }
        ?: navLayout.compactItems.firstOrNull { it != NavDestination.MORE }
        ?: navLayout.wideItems.firstOrNull { it != NavDestination.MORE }
        ?: navLayout.pivotItems.firstOrNull { it != NavDestination.MORE }
        ?: NavDestination.WORLD
}

/**
 * Resolves the target destination for callbacks that exit the 3D [NavDestination.WORLD] viewport.
 *
 * Returns [resolveHomeDestination] when it is not [NavDestination.WORLD]; otherwise returns the
 * first visible destination other than [NavDestination.WORLD] (falling back to
 * [NavDestination.MORE]).
 */
fun resolveWorldViewportExitDestination(
    navLayout: NavigationLayoutProjection = NavigationLayoutProjection.DEFAULT,
    chromeMode: RenderedNavChromeMode? = null,
): NavDestination {
    val home = resolveHomeDestination(
        navLayout = navLayout,
        chromeMode = chromeMode,
    )
    if (home != NavDestination.WORLD) {
        return home
    }
    val visible = if (chromeMode != null) {
        resolveVisibleNavDestinations(
            navLayout = navLayout,
            chromeMode = chromeMode,
        )
    } else {
        (navLayout.compactItems + navLayout.wideItems + navLayout.pivotItems).distinct()
    }
    val candidates = visible.ifEmpty {
        (navLayout.compactItems + navLayout.wideItems + navLayout.pivotItems).distinct()
    }
    return candidates.firstOrNull { it != NavDestination.WORLD } ?: NavDestination.MORE
}

private fun enforceRequiredDestinations(
    candidates: List<NavDestination>,
    required: Set<NavDestination>,
): List<NavDestination> {
    val deduped = candidates.distinct().toMutableList()
    for (pinned in NavDestination.ALL_ITEMS) {
        if (pinned in required && pinned !in deduped) {
            deduped.add(pinned)
        }
    }
    return deduped
}

private val DEFAULT_CANONICAL_VISIBLE_ITEMS: List<NavDestination> =
    NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER
        .mapNotNull(NavDestination::fromRouteName)
        .filter { it in NavDestination.ALL_ITEMS }

private val DEFAULT_PIVOT_ITEMS: List<NavDestination> = buildPivotItems(
    visible = DEFAULT_CANONICAL_VISIBLE_ITEMS,
    maxSlots = NavigationLayoutSettings.DEFAULT_COMPACT_PRIMARY_SLOTS,
)

/**
 * Immutable navigation destination projection consumed by all 21 Linkpoint layout-pack shells,
 * Zen exit previews, Metro overflow menus, and shared wide-rail fit solvers.
 */
@Immutable
data class NavigationLayoutProjection(
    val compactItems: List<NavDestination> = NavDestination.COMPACT_ITEMS,
    val wideItems: List<NavDestination> = NavDestination.PRIMARY_ITEMS,
    val pivotItems: List<NavDestination> = DEFAULT_PIVOT_ITEMS,
    val overflowItems: List<NavDestination> = DEFAULT_CANONICAL_VISIBLE_ITEMS.filterNot { it in pivotItems },
) {
    /**
     * Resolves which destination should be highlighted in compact bottom bars for [destination]:
     * prefers [destination] directly when visible in [compactItems], then its canonical compact
     * parent ([NavDestination.compactSelection]), then [NavDestination.MORE] if visible, and
     * finally the first visible compact item so active selection is never lost.
     */
    fun compactSelectionFor(destination: NavDestination): NavDestination = destination.compactSelection(compactItems)

    /**
     * Resolves which destination should be highlighted in wide navigation rails and taskbars for
     * [destination]: prefers [destination] directly when visible in [wideItems], projects
     * [NavDestination.RADAR] to [NavDestination.FRIENDS] when visible, falls back to
     * [NavDestination.MORE] when visible, and finally to the first visible wide item so active
     * selection is never lost.
     */
    fun wideSelectionFor(destination: NavDestination): NavDestination = destination.compactSelection(wideItems)

    /**
     * Resolves which destination should be highlighted in pivot strips for [destination]:
     * prefers [destination] directly when visible in [pivotItems], projects
     * [NavDestination.RADAR] to [NavDestination.FRIENDS] when visible, and returns `null`
     * otherwise so overflow destinations remain unselected on the pivot strip.
     */
    fun pivotSelectionFor(destination: NavDestination): NavDestination? = destination.pivotSelection(pivotItems)

    companion object {
        val DEFAULT: NavigationLayoutProjection = NavigationLayoutSettings.DEFAULT.toProjection()
    }
}

/**
 * Pure helper that advances or rewinds a compact [NavDestination] within [items] (clamped to bounds),
 * projecting wide-only destinations through [NavDestination.compactSelection] when not directly visible.
 */
fun stepCompactDestination(
    current: NavDestination,
    step: Int,
    items: List<NavDestination> = NavDestination.COMPACT_ITEMS,
): NavDestination {
    if (items.isEmpty() || step == 0) return current
    val compactCurrent = current.compactSelection(items)
    val currentIndex = items.indexOf(compactCurrent)
    if (currentIndex < 0) return items.first()
    val targetIndex = (currentIndex + step).coerceIn(0, items.lastIndex)
    return items[targetIndex]
}

/**
 * Pure navigation decision for incoming IM and Group Chat deep links.
 *
 * On wide viewports (`>= 840.dp`) while the 3D world is active, focuses [SplitCockpitPane.CHAT]
 * inside `AdaptiveSplitCockpitPane` without leaving [NavDestination.WORLD].
 */
data class DeepLinkNavResult(
    val destination: NavDestination,
    val enableSplitCockpit: Boolean,
    val splitPane: SplitCockpitPane?,
    val exitZenMode: Boolean = true,
    val openDesktopFloaterId: String? = null,
)

fun resolveDeepLinkNavigation(
    currentDestination: NavDestination,
    isSplitViewport: Boolean,
    desktopFloatersModeActive: Boolean = false,
): DeepLinkNavResult = when {
    desktopFloatersModeActive -> DeepLinkNavResult(
        destination = NavDestination.WORLD,
        enableSplitCockpit = false,
        splitPane = null,
        exitZenMode = true,
        openDesktopFloaterId = "chat",
    )

    currentDestination == NavDestination.WORLD && isSplitViewport -> DeepLinkNavResult(
        destination = NavDestination.WORLD,
        enableSplitCockpit = true,
        splitPane = SplitCockpitPane.CHAT,
        exitZenMode = true,
    )

    else -> DeepLinkNavResult(
        destination = NavDestination.CHAT,
        enableSplitCockpit = false,
        splitPane = null,
        exitZenMode = true,
    )
}

/**
 * Maps a `More` subscreen route key (such as `"SETTINGS"`, `"AREA_SEARCH"`, or `"CACHE"`) to its
 * dedicated desktop floater panel ID, or returns `null` when it should open inside the desktop
 * `More` modal overlay.
 */
fun resolveDesktopFloaterPanelIdForMoreScreen(moreScreen: String): String? = when (moreScreen.trim().uppercase()) {
    "INVENTORY" -> "inventory"
    "OUTFITS" -> "outfits"
    "TELEPORT" -> "teleport"
    "AREA_SEARCH", "OBJECTS" -> "objects"
    "PARCEL" -> "parcel"
    "GROUPS" -> "groups"
    "NOTICES" -> "notices"
    "PROFILE" -> "profile"
    "GRID_SEARCH", "SEARCH" -> "search"
    "TRANSACTIONS" -> "transactions"
    "MUTE_LIST" -> "mute_list"
    "SETTINGS" -> "settings"
    "CACHE" -> "cache"
    "DIAGNOSTICS" -> "diagnostics"
    "LOCAL_GRID", "OFFLINE_GRID" -> "offline_grid"
    "GRID_CONSOLE" -> "grid_console"
    else -> null
}

/**
 * Resolved navigation action for programmatic tab and subscreen requests in `Root`.
 */
sealed interface ProgrammaticNavAction {
    /** Open or focus a desktop floater panel while pinning [NavDestination.WORLD]. */
    data class OpenDesktopFloater(
        val floaterId: String,
        val consumePendingMoreRequestId: Long? = null,
    ) : ProgrammaticNavAction

    /** Open the desktop `More` modal overlay while pinning [NavDestination.WORLD]. */
    data class OpenDesktopMoreModal(
        val moreScreen: String?,
    ) : ProgrammaticNavAction

    /** Switch the root shell destination directly. */
    data class NavigateDestination(
        val destination: NavDestination,
    ) : ProgrammaticNavAction
}

/**
 * Pure navigation resolver for programmatic navigation requests in `Root`.
 *
 * When [desktopFloatersModeActive] is true, routes non-`WORLD` destinations and `MORE` subscreens
 * to their matching desktop floater panel (or desktop `More` modal fallback) while keeping
 * [NavDestination.WORLD] pinned so `DesktopFloatersHost` stays mounted.
 */
fun resolveProgrammaticNavigation(
    target: NavDestination,
    desktopFloatersModeActive: Boolean,
    pendingMoreNavigation: Pair<Long, String?>? = null,
): ProgrammaticNavAction {
    if (!desktopFloatersModeActive) {
        return ProgrammaticNavAction.NavigateDestination(target)
    }
    if (target == NavDestination.MORE) {
        val moreScreen = pendingMoreNavigation?.second
        val floaterId = moreScreen?.let(::resolveDesktopFloaterPanelIdForMoreScreen)
        return if (floaterId != null) {
            ProgrammaticNavAction.OpenDesktopFloater(
                floaterId = floaterId,
                consumePendingMoreRequestId = pendingMoreNavigation.first,
            )
        } else {
            ProgrammaticNavAction.OpenDesktopMoreModal(moreScreen = moreScreen)
        }
    }
    val floaterId = target.toDesktopFloaterPanelId()
    return if (floaterId != null) {
        ProgrammaticNavAction.OpenDesktopFloater(floaterId = floaterId)
    } else {
        ProgrammaticNavAction.NavigateDestination(target)
    }
}

fun dispatchProgrammaticNavigation(
    target: NavDestination,
    desktopFloatersModeActive: Boolean,
    pendingMoreNavigation: Pair<Long, String?>? = null,
    onConsumeMoreNavigation: (Long) -> Unit,
    onOpenDesktopFloater: (String) -> Unit,
    onOpenDesktopMoreModal: (String?) -> Unit,
    onNavigateDestination: (NavDestination) -> Unit,
) {
    when (
        val action = resolveProgrammaticNavigation(
            target = target,
            desktopFloatersModeActive = desktopFloatersModeActive,
            pendingMoreNavigation = pendingMoreNavigation,
        )
    ) {
        is ProgrammaticNavAction.OpenDesktopFloater -> {
            action.consumePendingMoreRequestId?.let(onConsumeMoreNavigation)
            onOpenDesktopFloater(action.floaterId)
        }

        is ProgrammaticNavAction.OpenDesktopMoreModal -> {
            onOpenDesktopMoreModal(action.moreScreen)
        }

        is ProgrammaticNavAction.NavigateDestination -> {
            onNavigateDestination(action.destination)
        }
    }
}

/**
 * Resolved navigation action for settings-open requests in `Root`.
 */
sealed interface SettingsNavigationAction {
    /**
     * Open or focus the `"settings"` desktop floater while pinning [NavDestination.WORLD] and
     * forwarding an optional settings panel [targetKey] to `SettingsScreen`.
     */
    data class OpenDesktopSettingsFloater(
        val floaterId: String = "settings",
        val targetKey: String? = null,
    ) : SettingsNavigationAction

    /**
     * Navigate to [NavDestination.MORE] with `openSettingsRequested = true`, optionally preserving
     * [returnDestination] when launched from [NavDestination.WORLD].
     */
    data class OpenSettingsInMore(
        val targetKey: String? = null,
        val returnDestination: NavDestination? = null,
    ) : SettingsNavigationAction
}

/**
 * Pure navigation resolver for settings-open requests in `Root`.
 *
 * When [desktopFloatersModeActive] is true, routes settings requests to the `"settings"` desktop
 * floater while preserving any [targetKey] for `SettingsScreen` to scroll to. Otherwise, navigates
 * to [NavDestination.MORE] and preserves [NavDestination.WORLD] as `returnDestination` when
 * [preserveReturnDestinationFromWorld] is true and [currentDestination] is [NavDestination.WORLD].
 */
fun resolveSettingsNavigation(
    desktopFloatersModeActive: Boolean,
    currentDestination: NavDestination,
    targetKey: String? = null,
    preserveReturnDestinationFromWorld: Boolean = false,
): SettingsNavigationAction = if (desktopFloatersModeActive) {
    SettingsNavigationAction.OpenDesktopSettingsFloater(
        floaterId = "settings",
        targetKey = targetKey,
    )
} else {
    SettingsNavigationAction.OpenSettingsInMore(
        targetKey = targetKey,
        returnDestination = if (preserveReturnDestinationFromWorld && currentDestination == NavDestination.WORLD) {
            NavDestination.WORLD
        } else {
            null
        },
    )
}

fun dispatchSettingsNavigation(
    desktopFloatersModeActive: Boolean,
    currentDestination: NavDestination,
    targetKey: String? = null,
    preserveReturnDestinationFromWorld: Boolean = false,
    onSetSettingsTargetKey: (String) -> Unit,
    onSetReturnDestination: (NavDestination) -> Unit,
    onRequestMoreSettings: () -> Unit,
    onOpenDesktopFloater: (String) -> Unit,
    onNavigateDestination: (NavDestination) -> Unit,
) {
    when (
        val action = resolveSettingsNavigation(
            desktopFloatersModeActive = desktopFloatersModeActive,
            currentDestination = currentDestination,
            targetKey = targetKey,
            preserveReturnDestinationFromWorld = preserveReturnDestinationFromWorld,
        )
    ) {
        is SettingsNavigationAction.OpenDesktopSettingsFloater -> {
            action.targetKey?.let(onSetSettingsTargetKey)
            onOpenDesktopFloater(action.floaterId)
        }

        is SettingsNavigationAction.OpenSettingsInMore -> {
            action.returnDestination?.let(onSetReturnDestination)
            action.targetKey?.let(onSetSettingsTargetKey)
            onRequestMoreSettings()
            onNavigateDestination(NavDestination.MORE)
        }
    }
}
