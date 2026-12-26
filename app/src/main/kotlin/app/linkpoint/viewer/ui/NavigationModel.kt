package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import app.linkpoint.viewer.R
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
        labelRes = R.string.tab_chat,
        railLabelRes = R.string.tab_chat,
        compactShortLabelRes = R.string.tab_chat_compact,
        icon = Icons.AutoMirrored.Filled.Chat,
        isCompactPrimary = true,
        testTagKey = "chat",
    ),
    FRIENDS(
        label = "Friends",
        labelRes = R.string.tab_people,
        railLabelRes = R.string.tab_friends,
        compactShortLabelRes = R.string.tab_people_compact,
        icon = Icons.Filled.People,
        isCompactPrimary = true,
        testTagKey = "people",
    ),
    RADAR(
        label = "Radar",
        labelRes = R.string.tab_radar,
        railLabelRes = R.string.tab_radar,
        icon = LinkpointIcons.Nav.Radar,
        isCompactPrimary = false,
        testTagKey = "radar",
    ),
    MAP(
        label = "Map",
        labelRes = R.string.tab_map,
        railLabelRes = R.string.tab_map,
        icon = LinkpointIcons.Nav.WorldMap,
        isCompactPrimary = true,
        testTagKey = "map",
    ),
    WORLD(
        label = "3D World",
        labelRes = R.string.tab_world,
        railLabelRes = R.string.tab_world_rail,
        icon = Icons.Filled.Public,
        isCompactPrimary = true,
        testTagKey = "world",
    ),
    INVENTORY(
        label = "Inventory",
        labelRes = R.string.tab_inventory,
        railLabelRes = R.string.tab_inventory_rail,
        compactShortLabelRes = R.string.tab_inventory_rail,
        icon = LinkpointIcons.Inventory.Object,
        isCompactPrimary = true,
        testTagKey = "inventory",
    ),
    OUTFITS(
        label = "Outfits",
        labelRes = R.string.tab_outfits,
        railLabelRes = R.string.tab_outfits,
        icon = LinkpointIcons.Avatar.Outfit,
        isCompactPrimary = false,
        testTagKey = "outfits",
    ),
    OBJECTS(
        label = "Objects",
        labelRes = R.string.tab_objects,
        railLabelRes = R.string.tab_objects,
        icon = Icons.Filled.ViewInAr,
        isCompactPrimary = false,
        testTagKey = "objects",
    ),
    PARCEL(
        label = "Parcel",
        labelRes = R.string.tab_parcel,
        railLabelRes = R.string.tab_parcel,
        icon = Icons.Filled.Landscape,
        isCompactPrimary = false,
        testTagKey = "parcel",
    ),
    TRANSACTIONS(
        label = "Transactions",
        labelRes = R.string.tab_transactions,
        railLabelRes = R.string.tab_transactions_rail,
        icon = LinkpointIcons.System.Wallet,
        isCompactPrimary = false,
        testTagKey = "transactions",
    ),
    MUTE_LIST(
        label = "Mute List",
        labelRes = R.string.tab_mute_list,
        railLabelRes = R.string.tab_mute_list_rail,
        icon = LinkpointIcons.Media.VolumeMuted,
        isCompactPrimary = false,
        testTagKey = "mute_list",
    ),
    MORE(
        label = "More",
        labelRes = R.string.tab_more,
        railLabelRes = R.string.tab_more,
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

    /** Projects wide-only destinations to their compact 6-item bottom bar tab ([FRIENDS] for [RADAR], [MORE] otherwise). */
    fun compactSelection(): NavDestination = when {
        isCompactPrimary -> this
        this == RADAR -> FRIENDS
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
    fun compactSelectionFor(destination: NavDestination): NavDestination {
        if (destination in compactItems) return destination
        val canonicalParent = destination.compactSelection()
        if (canonicalParent in compactItems) return canonicalParent
        if (NavDestination.MORE in compactItems) return NavDestination.MORE
        return compactItems.firstOrNull() ?: canonicalParent
    }

    companion object {
        val DEFAULT: NavigationLayoutProjection = NavigationLayoutProjection()
    }
}

/**
 * Pure helper that advances or rewinds a compact [NavDestination] within [items] (clamped to bounds),
 * projecting wide-only destinations through [NavDestination.compactSelection] when not directly visible.
 */
internal fun stepCompactDestination(
    current: NavDestination,
    step: Int,
    items: List<NavDestination> = NavDestination.COMPACT_ITEMS,
): NavDestination {
    if (items.isEmpty() || step == 0) return current
    val compactCurrent = if (current in items) current else current.compactSelection()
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

internal fun resolveDeepLinkNavigation(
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
