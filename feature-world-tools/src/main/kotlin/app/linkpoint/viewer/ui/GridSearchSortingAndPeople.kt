package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import app.linkpoint.core.model.DirClassifiedResult
import app.linkpoint.core.model.DirEventResult
import app.linkpoint.core.model.DirGroupResult
import app.linkpoint.core.model.DirPeopleResult
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.GridSearchSortOrder
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.viewer.host.ViewerResourceBridge
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/** Supported server-side sort orders for the Grid Search Places tab. */
val PLACES_SORT_OPTIONS: List<GridSearchSortOrder> = listOf(
    GridSearchSortOrder.DWELL_DESC,
    GridSearchSortOrder.NAME_ASC,
)

/** Client-side sort orders for the Grid Search Events tab. */
enum class GridSearchEventsSortOrder {
    SOONEST,
    NAME_ASC,
}

/** Client-side sort orders for the Grid Search Groups tab. */
enum class GridSearchGroupsSortOrder {
    MEMBERS_DESC,
    NAME_ASC,
}

/** Client-side sort orders for the Grid Search Classifieds tab. */
enum class GridSearchClassifiedsSortOrder {
    LISTING_FEE_DESC,
    NAME_ASC,
}

/** Sub-tab scope selector under Grid Search People. */
enum class GridSearchPeopleScope {
    FRIENDS,
    NEARBY,
    GRID,
}

@StringRes
fun GridSearchEventsSortOrder.labelRes(): Int = when (this) {
    GridSearchEventsSortOrder.SOONEST -> FeatureWorldToolsR.string.commerce_grid_search_sort_soonest
    GridSearchEventsSortOrder.NAME_ASC -> ViewerResourceBridge.stringResByName("enum_grid_search_sort_order_name_asc", "Name A-Z")
}

@StringRes
fun GridSearchGroupsSortOrder.labelRes(): Int = when (this) {
    GridSearchGroupsSortOrder.MEMBERS_DESC -> FeatureWorldToolsR.string.commerce_grid_search_sort_members_desc
    GridSearchGroupsSortOrder.NAME_ASC -> ViewerResourceBridge.stringResByName("enum_grid_search_sort_order_name_asc", "Name A-Z")
}

@StringRes
fun GridSearchClassifiedsSortOrder.labelRes(): Int = when (this) {
    GridSearchClassifiedsSortOrder.LISTING_FEE_DESC -> FeatureWorldToolsR.string.commerce_grid_search_sort_listing_fee_desc
    GridSearchClassifiedsSortOrder.NAME_ASC -> ViewerResourceBridge.stringResByName("enum_grid_search_sort_order_name_asc", "Name A-Z")
}

@StringRes
fun GridSearchPeopleScope.labelRes(): Int = when (this) {
    GridSearchPeopleScope.FRIENDS -> FeatureWorldToolsR.string.commerce_grid_search_people_scope_friends
    GridSearchPeopleScope.NEARBY -> FeatureWorldToolsR.string.commerce_grid_search_people_scope_nearby
    GridSearchPeopleScope.GRID -> FeatureWorldToolsR.string.commerce_grid_search_people_scope_grid
}

/** Deterministic client-side sort for the current Events result page. */
fun sortEventsResults(
    events: List<DirEventResult>,
    sortOrder: GridSearchEventsSortOrder,
): List<DirEventResult> = when (sortOrder) {
    GridSearchEventsSortOrder.SOONEST -> events.sortedWith(
        compareBy<DirEventResult> { it.unixTime }
            .thenBy { it.name.lowercase(Locale.ROOT) }
            .thenBy { it.eventId },
    )

    GridSearchEventsSortOrder.NAME_ASC -> events.sortedWith(
        compareBy<DirEventResult> { it.name.lowercase(Locale.ROOT) }
            .thenBy { it.unixTime }
            .thenBy { it.eventId },
    )
}

/** Deterministic client-side sort for the current Groups result page. */
fun sortGroupsResults(
    groups: List<DirGroupResult>,
    sortOrder: GridSearchGroupsSortOrder,
): List<DirGroupResult> = when (sortOrder) {
    GridSearchGroupsSortOrder.MEMBERS_DESC -> groups.sortedWith(
        compareByDescending<DirGroupResult> { it.members }
            .thenBy { it.groupName.lowercase(Locale.ROOT) }
            .thenBy { it.groupId.toString() },
    )

    GridSearchGroupsSortOrder.NAME_ASC -> groups.sortedWith(
        compareBy<DirGroupResult> { it.groupName.lowercase(Locale.ROOT) }
            .thenByDescending { it.members }
            .thenBy { it.groupId.toString() },
    )
}

/** Deterministic client-side sort for the current Classifieds result page. */
fun sortClassifiedsResults(
    classifieds: List<DirClassifiedResult>,
    sortOrder: GridSearchClassifiedsSortOrder,
): List<DirClassifiedResult> = when (sortOrder) {
    GridSearchClassifiedsSortOrder.LISTING_FEE_DESC -> classifieds.sortedWith(
        compareByDescending<DirClassifiedResult> { it.priceForListing }
            .thenBy { it.name.lowercase(Locale.ROOT) }
            .thenBy { it.classifiedId.toString() },
    )

    GridSearchClassifiedsSortOrder.NAME_ASC -> classifieds.sortedWith(
        compareBy<DirClassifiedResult> { it.name.lowercase(Locale.ROOT) }
            .thenByDescending { it.priceForListing }
            .thenBy { it.classifiedId.toString() },
    )
}

/** Filters live friends locally by case-insensitive substring match without remote queries. */
fun filterLocalFriends(
    friends: List<Friend>,
    query: String,
): List<Friend> {
    val needle = query.trim()
    val filtered = if (needle.isEmpty()) {
        friends
    } else {
        friends.filter { friend ->
            friend.name.orEmpty().contains(needle, ignoreCase = true)
        }
    }
    return filtered.sortedWith(
        compareByDescending<Friend> { it.online == true }
            .thenBy { it.name.orEmpty().lowercase(Locale.ROOT) }
            .thenBy { it.id.toString() },
    )
}

/** Filters live nearby avatars locally by case-insensitive substring match without remote queries. */
fun filterLocalNearby(
    nearby: List<NearbyAvatar>,
    query: String,
    fallbackName: (UUID) -> String? = { null },
): List<NearbyAvatar> {
    val needle = query.trim()
    val filtered = if (needle.isEmpty()) {
        nearby
    } else {
        nearby.filter { avatar ->
            val resolvedName = avatar.name?.trim().orEmpty().ifBlank { fallbackName(avatar.id)?.trim().orEmpty() }
            resolvedName.contains(needle, ignoreCase = true)
        }
    }
    return filtered.sortedWith(
        compareBy<NearbyAvatar> { it.distance ?: Double.MAX_VALUE }
            .thenBy {
                it.name?.trim().orEmpty()
                    .ifBlank { fallbackName(it.id)?.trim().orEmpty() }
                    .lowercase(Locale.ROOT)
            }
            .thenBy { it.id.toString() },
    )
}

/** Adapts a local [Friend] into a [DirPeopleResult] for shared [PeopleSearchResultRow] rendering. */
fun Friend.toPeopleSearchResult(): DirPeopleResult {
    val displayName = name?.trim().orEmpty().ifBlank { "—" }
    val parts = displayName.split(Regex("\\s+"), limit = 2)
    return DirPeopleResult(
        agentId = id,
        firstName = parts.firstOrNull().orEmpty(),
        lastName = parts.getOrNull(1).orEmpty(),
        online = online == true,
    )
}

/** Adapts a local [NearbyAvatar] into a [DirPeopleResult] for shared [PeopleSearchResultRow] rendering. */
fun NearbyAvatar.toPeopleSearchResult(fallbackName: String? = null): DirPeopleResult {
    val displayName = name?.trim().orEmpty()
        .ifBlank { fallbackName?.trim().orEmpty() }
        .ifBlank { "—" }
    val parts = displayName.split(Regex("\\s+"), limit = 2)
    return DirPeopleResult(
        agentId = id,
        firstName = parts.firstOrNull().orEmpty(),
        lastName = parts.getOrNull(1).orEmpty(),
        online = true,
    )
}
