package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.theme.LinkpointIcons

/**
 * Canonical 12-destination navigation model aligned with `NAV_ALL` in linkpoint-design.
 *
 * - Wide navigation rails, LCARS spines, and scrollable top pivots render all 12 [ALL_ITEMS].
 * - Compact phone bottom bars (`< 720.dp`) render the 6-item [COMPACT_ITEMS] projection so
 *   touch targets remain `>= 48.dp` without label truncation.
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
        icon = Icons.Filled.ViewInAr,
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
        FRIENDS, RADAR -> "PEOPLE"
        MAP -> "MAP"
        WORLD -> "WORLD"
        INVENTORY, OUTFITS, OBJECTS, PARCEL, TRANSACTIONS, MUTE_LIST, MORE -> "MORE"
    }

    /** Maps wide-rail secondary destinations to their `MoreScreen` telemetry identifier. */
    fun toCompatMoreSubscreen(): String? = when (this) {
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
        /** All 12 canonical primary destinations for wide rails, LCARS spines, and pivots. */
        val ALL_ITEMS: List<NavDestination> = entries

        /** 6-item compact projection for phone bottom bars (`< 720.dp`). */
        val COMPACT_ITEMS: List<NavDestination> = entries.filter { it.isCompactPrimary }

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

        /** Resolves both canonical 12-destination names and legacy telemetry / MCP route names. */
        fun fromRouteName(raw: String): NavDestination? {
            val normalized = raw.trim().uppercase()
            return when (normalized) {
                "PEOPLE", "FRIENDS" -> FRIENDS
                "BLOCKED", "MUTED", "MUTE_LIST" -> MUTE_LIST
                "AREA_SEARCH", "OBJECTS" -> OBJECTS
                "L$", "WALLET", "TRANSACTIONS" -> TRANSACTIONS
                else -> entries.firstOrNull { it.name == normalized }
            }
        }
    }
}

/**
 * Normalized user navigation customization configuration.
 *
 * [order] always contains all 12 canonical [NavDestination] entries without duplicates so pinned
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
)

fun resolveDeepLinkNavigation(
    currentDestination: NavDestination,
    isSplitViewport: Boolean,
): DeepLinkNavResult = if (currentDestination == NavDestination.WORLD && isSplitViewport) {
    DeepLinkNavResult(
        destination = NavDestination.WORLD,
        enableSplitCockpit = true,
        splitPane = SplitCockpitPane.CHAT,
        exitZenMode = true,
    )
} else {
    DeepLinkNavResult(
        destination = NavDestination.CHAT,
        enableSplitCockpit = false,
        splitPane = null,
        exitZenMode = true,
    )
}
