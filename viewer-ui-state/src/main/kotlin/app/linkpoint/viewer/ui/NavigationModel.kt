package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material.icons.filled.People
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.theme.LinkpointIcons

/**
 * Canonical 13-destination navigation model aligned with `NAV_ALL` in linkpoint-design.
 *
 * - Wide navigation rails, LCARS spines, and scrollable top pivots render all 13 [ALL_ITEMS].
 * - Compact phone bottom bars (`< 720.dp`) render the 6-item [COMPACT_ITEMS] projection by default
 *   (or an opt-in 6-item swap with [GROUPS] via [resolveCompactItems]) so touch targets remain
 *   `>= 48.dp` without label truncation.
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
        labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_CHAT),
        railLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_CHAT),
        compactShortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_CHAT_COMPACT),
        icon = LinkpointIcons.Comms.ChatThread,
        isCompactPrimary = true,
        testTagKey = "chat",
    ),
    FRIENDS(
        label = "Friends",
        labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_PEOPLE),
        railLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_FRIENDS),
        compactShortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_PEOPLE_COMPACT),
        icon = Icons.Filled.People,
        isCompactPrimary = true,
        testTagKey = "people",
    ),
    RADAR(
        label = "Radar",
        labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_RADAR),
        railLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_RADAR),
        icon = LinkpointIcons.Nav.Radar,
        isCompactPrimary = false,
        testTagKey = "radar",
    ),
    GROUPS(
        label = "Groups",
        labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_GROUPS),
        railLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_GROUPS),
        icon = LinkpointIcons.Avatar.NearbyGroup,
        isCompactPrimary = false,
        testTagKey = "groups",
    ),
    MAP(
        label = "Map",
        labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_MAP),
        railLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_MAP),
        icon = LinkpointIcons.Nav.WorldMap,
        isCompactPrimary = true,
        testTagKey = "map",
    ),
    WORLD(
        label = "3D World",
        labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_WORLD),
        railLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_WORLD_RAIL),
        icon = LinkpointIcons.World.PublicGlobe,
        isCompactPrimary = true,
        testTagKey = "world",
    ),
    INVENTORY(
        label = "Inventory",
        labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_INVENTORY),
        railLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_INVENTORY_RAIL),
        compactShortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_INVENTORY_RAIL),
        icon = LinkpointIcons.Inventory.Object,
        isCompactPrimary = true,
        testTagKey = "inventory",
    ),
    OUTFITS(
        label = "Outfits",
        labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_OUTFITS),
        railLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_OUTFITS),
        icon = LinkpointIcons.Avatar.Outfit,
        isCompactPrimary = false,
        testTagKey = "outfits",
    ),
    OBJECTS(
        label = "Objects",
        labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_OBJECTS),
        railLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_OBJECTS),
        icon = LinkpointIcons.World.Object3d,
        isCompactPrimary = false,
        testTagKey = "objects",
    ),
    PARCEL(
        label = "Parcel",
        labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_PARCEL),
        railLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_PARCEL),
        icon = Icons.Filled.Landscape,
        isCompactPrimary = false,
        testTagKey = "parcel",
    ),
    TRANSACTIONS(
        label = "Transactions",
        labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_TRANSACTIONS),
        railLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_TRANSACTIONS_RAIL),
        icon = LinkpointIcons.System.Wallet,
        isCompactPrimary = false,
        testTagKey = "transactions",
    ),
    MUTE_LIST(
        label = "Mute List",
        labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_MUTE_LIST),
        railLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_MUTE_LIST_RAIL),
        icon = LinkpointIcons.Media.VolumeMuted,
        isCompactPrimary = false,
        testTagKey = "mute_list",
    ),
    MORE(
        label = "More",
        labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_MORE),
        railLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_MORE),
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
     * - Projects [RADAR] to [FRIENDS] when [FRIENDS] is visible.
     * - Otherwise falls back to [MORE] when visible, or to the first item in [visibleCompactItems].
     */
    fun compactSelection(
        visibleCompactItems: List<NavDestination> = COMPACT_ITEMS,
    ): NavDestination = when {
        this in visibleCompactItems -> this
        this == RADAR && FRIENDS in visibleCompactItems -> FRIENDS
        MORE in visibleCompactItems -> MORE
        visibleCompactItems.isNotEmpty() -> visibleCompactItems.first()
        else -> MORE
    }

    companion object {
        /** All 13 canonical primary destinations for wide rails, LCARS spines, and pivots. */
        val ALL_ITEMS: List<NavDestination> = entries

        /** 6-item default compact projection for phone bottom bars (`< 720.dp`). */
        val COMPACT_ITEMS: List<NavDestination> = entries.filter { it.isCompactPrimary }

        /** Compact bottom-bar slots that [GROUPS] may replace when opted in via Settings. */
        val COMPACT_SWAPPABLE_SLOTS: List<NavDestination> = listOf(
            FRIENDS,
            MAP,
            INVENTORY,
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

        /** 5-item canonical compact pivot projection (`compactPivotSections` in navigation-taxonomy.v1.json). */
        val COMPACT_PIVOT_ITEMS: List<NavDestination> = listOf(
            WORLD,
            CHAT,
            RADAR,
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
 * Normalized user navigation customization configuration.
 *
 * [order] always contains all 13 canonical [NavDestination] entries without duplicates so pinned
 * destinations remain reorderable. [hidden] never contains [NavDestination.PINNED_RECOVERY_DESTINATIONS].
 */
data class NavigationBarConfig(
    val order: List<NavDestination> = NavDestination.ALL_ITEMS,
    val hidden: Set<NavDestination> = emptySet(),
) {
    /** Visible destinations for wide rails, spines, and taskbars. */
    val visibleAllItems: List<NavDestination>
        get() = normalizeVisibleDestinations(
            candidates = order.filterNot { it in hidden },
            required = NavDestination.PINNED_RECOVERY_DESTINATIONS,
        )

    /** Visible destinations for compact phone bottom bars (`< 720.dp`). */
    val visibleCompactItems: List<NavDestination>
        get() = normalizeVisibleDestinations(
            candidates = order.filter { it.isCompactPrimary && it !in hidden },
            required = NavDestination.PINNED_RECOVERY_DESTINATIONS,
        )

    /**
     * Visible destinations for compact Metro/XMB panorama pivots.
     * [NavDestination.WORLD] remains pinned in the pivot while any omitted destination
     * (including [NavDestination.MORE]) is surfaced in [metroOverflowMenuActions].
     */
    val visibleCompactPivotItems: List<NavDestination>
        get() = normalizeVisibleDestinations(
            candidates = order.filter { it in NavDestination.COMPACT_PIVOT_ITEMS && it !in hidden },
            required = setOf(NavDestination.WORLD),
        )

    /** Returns `true` when [destination] may be hidden in the navigation customization UI. */
    fun canHide(destination: NavDestination): Boolean = !destination.isPinnedRecovery

    /** Builds the immutable [NavigationLayoutProjection] consumed by all layout-pack shells. */
    fun toLayoutProjection(): NavigationLayoutProjection {
        val wide = visibleAllItems
        val compact = visibleCompactItems
        val pivot = visibleCompactPivotItems
        return NavigationLayoutProjection(
            compactItems = compact,
            wideItems = wide,
            pivotItems = pivot,
            overflowItems = wide.filterNot { it in pivot },
        )
    }

    /** Projects this configuration into ordered rows for navigation customization UIs. */
    fun toCustomizationRows(): List<NavigationCustomizationRow> {
        val normalized = normalizeNavigationConfig(order = order, hidden = hidden)
        return normalized.order.mapIndexed { index, destination ->
            NavigationCustomizationRow(
                destination = destination,
                isVisible = destination !in normalized.hidden,
                isPinnedRecovery = destination.isPinnedRecovery,
                canToggleVisibility = !destination.isPinnedRecovery,
                canMoveUp = index > 0,
                canMoveDown = index < normalized.order.lastIndex,
            )
        }
    }
}

/** UI state model for a single row in navigation bar/rail customization controls. */
data class NavigationCustomizationRow(
    val destination: NavDestination,
    val isVisible: Boolean,
    val isPinnedRecovery: Boolean,
    val canToggleVisibility: Boolean,
    val canMoveUp: Boolean,
    val canMoveDown: Boolean,
)

/**
 * Normalizes a navigation customization configuration, deduplicating [order], appending any
 * missing [NavDestination.ALL_ITEMS], and stripping [NavDestination.PINNED_RECOVERY_DESTINATIONS]
 * from [hidden] so 3D World and More can never be hidden.
 */
fun normalizeNavigationConfig(
    order: List<NavDestination> = NavDestination.ALL_ITEMS,
    hidden: Set<NavDestination> = emptySet(),
): NavigationBarConfig {
    val normalizedOrder = buildList {
        val seen = LinkedHashSet<NavDestination>(NavDestination.ALL_ITEMS.size)
        for (dest in order) {
            if (seen.add(dest)) {
                add(dest)
            }
        }
        for (dest in NavDestination.ALL_ITEMS) {
            if (seen.add(dest)) {
                add(dest)
            }
        }
    }
    val normalizedHidden = hidden - NavDestination.PINNED_RECOVERY_DESTINATIONS
    return NavigationBarConfig(
        order = normalizedOrder,
        hidden = normalizedHidden,
    )
}

/**
 * Normalizes a persisted or caller-supplied list of visible destinations so every destination in
 * [required] is present without duplicates while preserving caller-specified ordering.
 */
fun normalizeVisibleDestinations(
    candidates: List<NavDestination>,
    required: Set<NavDestination> = NavDestination.PINNED_RECOVERY_DESTINATIONS,
): List<NavDestination> {
    val deduped = candidates.distinct().toMutableList()
    for (pinned in NavDestination.ALL_ITEMS) {
        if (pinned in required && pinned !in deduped) {
            deduped.add(pinned)
        }
    }
    return deduped
}

/** Decodes persisted route names into a normalized [NavigationBarConfig] with recovery floor enforced. */
fun decodeNavigationConfig(
    encodedOrder: List<String>,
    encodedHidden: Collection<String>,
): NavigationBarConfig {
    val decodedOrder = encodedOrder.mapNotNull(NavDestination::fromRouteName)
    val decodedHidden = encodedHidden.mapNotNull(NavDestination::fromRouteName).toSet()
    return normalizeNavigationConfig(order = decodedOrder, hidden = decodedHidden)
}

/**
 * Toggles visibility of [destination] in [config]. Pinned recovery destinations
 * ([NavDestination.WORLD] and [NavDestination.MORE]) cannot be hidden and always remain visible.
 */
fun toggleNavDestinationVisibility(
    config: NavigationBarConfig,
    destination: NavDestination,
): NavigationBarConfig {
    val normalized = normalizeNavigationConfig(config.order, config.hidden)
    if (destination.isPinnedRecovery) {
        return normalized
    }
    val updatedHidden = if (destination in normalized.hidden) {
        normalized.hidden - destination
    } else {
        normalized.hidden + destination
    }
    return normalizeNavigationConfig(order = normalized.order, hidden = updatedHidden)
}

/**
 * Reorders a destination from [fromIndex] to [toIndex] within [config.order].
 * Pinned recovery destinations remain freely reorderable.
 */
fun moveNavDestination(
    config: NavigationBarConfig,
    fromIndex: Int,
    toIndex: Int,
): NavigationBarConfig {
    val normalized = normalizeNavigationConfig(config.order, config.hidden)
    if (normalized.order.isEmpty()) return normalized
    val safeFrom = fromIndex.coerceIn(0, normalized.order.lastIndex)
    val safeTo = toIndex.coerceIn(0, normalized.order.lastIndex)
    if (safeFrom == safeTo) return normalized
    val reordered = normalized.order.toMutableList()
    val moved = reordered.removeAt(safeFrom)
    reordered.add(safeTo, moved)
    return normalizeNavigationConfig(order = reordered, hidden = normalized.hidden)
}

/**
 * Immutable navigation destination projection consumed by all 21 Linkpoint layout-pack shells,
 * Zen exit previews, Metro overflow menus, and shared wide-rail fit solvers.
 */
@Immutable
data class NavigationLayoutProjection(
    val compactItems: List<NavDestination> = NavDestination.COMPACT_ITEMS,
    val wideItems: List<NavDestination> = NavDestination.ALL_ITEMS,
    val pivotItems: List<NavDestination> = NavDestination.COMPACT_PIVOT_ITEMS,
    val overflowItems: List<NavDestination> = wideItems.filterNot { it in pivotItems },
) {
    /**
     * Resolves which destination should be highlighted in compact bottom bars for [destination]:
     * prefers [destination] directly when visible in [compactItems], then its canonical compact
     * parent ([NavDestination.compactSelection]), then [NavDestination.MORE] if visible, and
     * finally the first visible compact item so active selection is never lost.
     */
    fun compactSelectionFor(destination: NavDestination): NavDestination = destination.compactSelection(compactItems)

    companion object {
        val DEFAULT: NavigationLayoutProjection = NavigationLayoutProjection()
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
