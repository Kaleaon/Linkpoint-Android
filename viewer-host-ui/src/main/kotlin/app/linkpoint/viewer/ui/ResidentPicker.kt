package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.model.DirPeopleResult
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.net.Messages
import app.linkpoint.core.util.LocaleCollation
import app.linkpoint.viewer.host.ViewerResourceBridge
import java.util.UUID
import kotlin.math.roundToInt
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/** Tabs displayed inside `ImComposeResidentSheet`. */
enum class ImComposeTab(val id: String) {
    FRIENDS("friends"),
    NEARBY("nearby"),
    SEARCH("search"),
}

/** Inline friendship control state for a resident row in `ImComposeResidentSheet`. */
enum class ImComposeFriendActionState {
    FRIEND,
    PENDING,
    OFFERED,
    ADD,
    NONE,
}

/** Resident row model for the tabbed `ImComposeResidentSheet` picker. */
data class ImComposeResidentItem(
    val agentId: UUID,
    val name: String,
    val online: Boolean? = null,
    val distanceMeters: Double? = null,
    val isFriend: Boolean = false,
    val isDirectUuid: Boolean = false,
)

fun resolveImComposeFriendActionState(
    relationship: PeopleSearchRelationship,
    isSending: Boolean,
    showFriendBadge: Boolean = true,
): ImComposeFriendActionState = when {
    relationship == PeopleSearchRelationship.SELF -> ImComposeFriendActionState.NONE

    relationship == PeopleSearchRelationship.FRIEND -> {
        if (showFriendBadge) ImComposeFriendActionState.FRIEND else ImComposeFriendActionState.NONE
    }

    isSending -> ImComposeFriendActionState.PENDING

    relationship == PeopleSearchRelationship.OFFERED -> ImComposeFriendActionState.OFFERED

    else -> ImComposeFriendActionState.ADD
}

/** Formats a finite non-negative distance in meters for bordered nearby pills (e.g. `"8m"`). */
fun formatImComposeDistancePill(distanceMeters: Double?): String? {
    val distance = distanceMeters ?: return null
    if (!distance.isFinite() || distance < 0.0) return null
    return "${distance.roundToInt()}m"
}

/**
 * Builds the `FRIENDS` tab rows for `ImComposeResidentSheet`.
 * Excludes [selfId] and [Messages.NULL_UUID], resolves names via [knownNames] fallback
 * (never exposing raw UUIDs), filters by [query], and sorts online friends ahead of offline friends.
 */
fun buildImComposeFriends(
    query: String,
    friends: List<Friend>,
    knownNames: Map<UUID, String>,
    selfId: UUID?,
    context: android.content.Context? = null,
): List<ImComposeResidentItem> {
    val q = query.trim()
    val seen = HashSet<UUID>()
    val items = ArrayList<ImComposeResidentItem>()
    for (friend in friends) {
        if (friend.id == selfId || friend.id == Messages.NULL_UUID || !seen.add(friend.id)) continue
        val resolvedName = resolveResidentDisplayName(friend.name, knownNames[friend.id], context)
        if (q.isEmpty() || resolvedName.contains(q, ignoreCase = true)) {
            items += ImComposeResidentItem(
                agentId = friend.id,
                name = resolvedName,
                online = friend.online,
                isFriend = true,
            )
        }
    }
    return items.sortedWith(
        compareByDescending<ImComposeResidentItem> { it.online == true }
            .thenBy(LocaleCollation.stringComparator()) { it.name },
    )
}

/**
 * Builds the `NEARBY` tab rows for `ImComposeResidentSheet`.
 * Excludes [selfId] and [Messages.NULL_UUID], resolves names via [knownNames] and [friends],
 * filters by [query], and sorts by ascending [NearbyAvatar.distance] with null distances last.
 */
fun buildImComposeNearby(
    query: String,
    nearbyAvatars: List<NearbyAvatar>,
    friends: List<Friend>,
    knownNames: Map<UUID, String>,
    selfId: UUID?,
    context: android.content.Context? = null,
): List<ImComposeResidentItem> {
    val q = query.trim()
    val friendsById = friends.associateBy { it.id }
    val seen = HashSet<UUID>()
    val items = ArrayList<ImComposeResidentItem>()
    for (avatar in nearbyAvatars) {
        if (avatar.id == selfId || avatar.id == Messages.NULL_UUID || !seen.add(avatar.id)) continue
        val friend = friendsById[avatar.id]
        val primary = avatar.name?.takeIf { it.isNotBlank() } ?: knownNames[avatar.id]
        val resolvedName = resolveResidentDisplayName(primary, friend?.name, context)
        if (q.isEmpty() || resolvedName.contains(q, ignoreCase = true)) {
            items += ImComposeResidentItem(
                agentId = avatar.id,
                name = resolvedName,
                online = friend?.online,
                distanceMeters = avatar.distance,
                isFriend = friend != null,
            )
        }
    }
    return items.sortedWith(
        compareBy<ImComposeResidentItem> { it.distanceMeters == null }
            .thenBy { it.distanceMeters ?: Double.POSITIVE_INFINITY }
            .thenBy(LocaleCollation.stringComparator()) { it.name },
    )
}

/**
 * Builds the `SEARCH` tab rows for `ImComposeResidentSheet` from directory people results.
 * Requires at least 2 characters in [query], excludes [selfId] and [Messages.NULL_UUID],
 * and filters by [query].
 */
fun buildImComposeSearchResults(
    query: String,
    directoryPeople: List<DirPeopleResult>,
    friends: List<Friend>,
    selfId: UUID?,
    context: android.content.Context? = null,
): List<ImComposeResidentItem> {
    val q = query.trim()
    if (q.length < 2) return emptyList()
    val friendIds = friends.mapTo(HashSet()) { it.id }
    val seen = HashSet<UUID>()
    val items = ArrayList<ImComposeResidentItem>()
    for (person in directoryPeople) {
        if (person.agentId == selfId || person.agentId == Messages.NULL_UUID || !seen.add(person.agentId)) continue
        val rawName = "${person.firstName} ${person.lastName}".trim()
        val resolvedName = resolveResidentDisplayName(rawName, null, context)
        if (rawName.contains(q, ignoreCase = true)) {
            items += ImComposeResidentItem(
                agentId = person.agentId,
                name = resolvedName,
                online = person.online,
                isFriend = person.agentId in friendIds,
            )
        }
    }
    return items
}

/** A resident suggestion for pickers (parcel access, etc.), merged across sources. */
data class ResidentSuggestion(
    val agentId: UUID,
    val name: String,
    val source: String,
)

/** Localized source labels for [ResidentSuggestion.source]; English defaults preserve tests. */
data class ResidentSuggestionSourceLabels(
    val directoryOnline: String = "Directory · Online",
    val directoryOffline: String = "Directory · Offline",
    val nearby: String = "Nearby",
    val friend: String = "Friend",
)

/** Production source labels from string resources (nearby/friend reuse existing keys). */
@Composable
fun residentSuggestionSourceLabels(): ResidentSuggestionSourceLabels = ResidentSuggestionSourceLabels(
    directoryOnline = stringResource(
        UiComponentsR.string.social_resident_source_directory_online,
    ),
    directoryOffline = stringResource(
        UiComponentsR.string.social_resident_source_directory_offline,
    ),
    nearby = stringResource(ViewerResourceBridge.stringResByName("social_people_hub_tab_nearby", "Nearby")),
    friend = stringResource(ViewerResourceBridge.stringResByName("social_people_badge_friend", "Friend")),
)

/** Display name for a resident, never blank and never a raw UUID. */
fun resolveResidentDisplayName(
    primary: String?,
    fallback: String?,
    context: android.content.Context? = null,
): String = primary?.trim()?.takeIf { it.isNotEmpty() }
    ?: fallback?.trim()?.takeIf { it.isNotEmpty() }
    ?: context?.getString(UiComponentsR.string.social_resident_loading)
    ?: "Loading resident..."

/** Parse an advanced-entry UUID, rejecting blank/garbage/null UUID. */
fun parseFallbackUuid(raw: String?): UUID? {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty()) return null
    val parsed = runCatching { UUID.fromString(trimmed) }.getOrNull() ?: return null
    return parsed.takeIf { it != Messages.NULL_UUID }
}

/**
 * Merge directory, nearby, and friend residents into picker suggestions.
 * Blank query: nearby first, then friends. Query: directory first, then
 * nearby, then friends. Self is excluded and ids are deduplicated.
 */
fun buildResidentSuggestions(
    query: String,
    directoryPeople: List<DirPeopleResult>,
    nearbyAvatars: List<NearbyAvatar>,
    friends: List<Friend>,
    knownNames: Map<UUID, String>,
    selfId: UUID?,
    sourceLabels: ResidentSuggestionSourceLabels = ResidentSuggestionSourceLabels(),
): List<ResidentSuggestion> {
    val q = query.trim()
    val out = ArrayList<ResidentSuggestion>()
    val seen = HashSet<UUID>()
    fun add(id: UUID, name: String?, source: String) {
        if (id == selfId || id == Messages.NULL_UUID || !seen.add(id)) return
        val resolved = name?.trim().orEmpty()
        if (resolved.isEmpty()) {
            seen.remove(id)
            return
        }
        out += ResidentSuggestion(id, resolved, source)
    }
    fun matches(name: String?): Boolean = q.isEmpty() || name?.contains(q, ignoreCase = true) == true

    if (q.isNotEmpty()) {
        for (person in directoryPeople) {
            val name = "${person.firstName} ${person.lastName}".trim()
            if (matches(name)) {
                add(person.agentId, name, if (person.online) sourceLabels.directoryOnline else sourceLabels.directoryOffline)
            }
        }
    }
    val friendNames = friends.associate { it.id to it.name }
    for (avatar in nearbyAvatars) {
        val name = avatar.name?.takeIf { it.isNotBlank() }
            ?: knownNames[avatar.id]
            ?: friendNames[avatar.id]
        if (matches(name)) add(avatar.id, name, sourceLabels.nearby)
    }
    for (friend in friends) {
        val name = friend.name?.takeIf { it.isNotBlank() } ?: knownNames[friend.id]
        if (matches(name)) add(friend.id, name, sourceLabels.friend)
    }
    return out
}

/**
 * Excludes [excludedIds] (e.g. current conference participants or the active 1:1 IM peer)
 * from a list of resident picker suggestions while preserving source ordering.
 */
fun filterResidentSuggestionsExcluding(
    suggestions: List<ResidentSuggestion>,
    excludedIds: Set<UUID>,
): List<ResidentSuggestion> {
    if (excludedIds.isEmpty()) return suggestions
    return suggestions.filterNot { it.agentId in excludedIds }
}

/**
 * Computes a 1-2 character uppercase monogram for a resident name (e.g. `"Elena Vance"` -> `"EV"`).
 */
fun residentMonogramInitials(name: String): String {
    val parts = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (parts.isEmpty()) return "?"
    val first = parts.first().first().uppercaseChar()
    val second = parts.getOrNull(1)?.first()?.uppercaseChar()
    return if (second != null) "$first$second" else "$first"
}
