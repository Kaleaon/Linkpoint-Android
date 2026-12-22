package app.linkpoint.viewer

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** One sub-view entry inside a screen's CSUB sub-view list. */
data class SubViewEntry(
    val id: String,
    val label: String,
    val shortLabel: String = label,
    val code: String = "",
)

/**
 * Shared sub-view registry (`CSUB`) driving both indented LCARS spine sub-segments
 * and [app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar] across all
 * 17 [app.linkpoint.viewer.theme.NavChrome] layout packs without desynchronization.
 */
class ScreenSubViewRegistry(
    private val definitions: Map<String, List<SubViewEntry>> = CSUB,
) {
    private val _activeSubViews = MutableStateFlow(defaultSelections(definitions))
    val activeSubViews: StateFlow<Map<String, String>> = _activeSubViews.asStateFlow()

    fun entriesFor(screenKey: String): List<SubViewEntry> = definitions[screenKey.uppercase()].orEmpty()

    fun activeSubView(screenKey: String): String {
        val key = screenKey.uppercase()
        val entries = definitions[key].orEmpty()
        val current = _activeSubViews.value[key]
        if (current != null && (entries.isEmpty() || entries.any { it.id == current })) {
            return current
        }
        return defaultSelectionFor(key, entries).orEmpty()
    }

    fun select(screenKey: String, subViewId: String) {
        val key = screenKey.uppercase()
        val entries = definitions[key]
        if (entries != null && entries.none { it.id == subViewId }) return
        _activeSubViews.update { current ->
            if (current[key] == subViewId) current else current + (key to subViewId)
        }
    }

    fun reset() {
        _activeSubViews.value = defaultSelections(definitions)
    }

    companion object {
        const val SCREEN_WORLD = "WORLD"
        const val SCREEN_CHAT = "CHAT"
        const val SCREEN_PEOPLE = "PEOPLE"
        const val SCREEN_RADAR = "RADAR"
        const val SCREEN_MAP = "MAP"
        const val SCREEN_INVENTORY = "INVENTORY"
        const val SCREEN_PROFILE = "PROFILE"
        const val SCREEN_GROUPS = "GROUPS"
        const val SCREEN_NOTICES = "NOTICES"
        const val SCREEN_TELEPORT = "TELEPORT"
        const val SCREEN_SETTINGS = "SETTINGS"
        const val SCREEN_CACHE = "CACHE"
        const val SCREEN_DIAGNOSTICS = "DIAGNOSTICS"
        const val SCREEN_OUTFITS = "OUTFITS"
        const val SCREEN_OBJECTS = "OBJECTS"
        const val SCREEN_PARCEL = "PARCEL"
        const val SCREEN_TRANSACTIONS = "TRANSACTIONS"
        const val SCREEN_MUTE_LIST = "MUTE_LIST"
        const val SCREEN_OFFLINE_GRID = "OFFLINE_GRID"
        const val SCREEN_GRID_CONSOLE = "GRID_CONSOLE"
        const val SCREEN_SEARCH = "SEARCH"
        const val SCREEN_BUILD = "BUILD"

        /** All 21 canonical screen keys matching `CSUB` in linkpoint-design `constants.js`. */
        val CANONICAL_SCREENS: Set<String> = linkedSetOf(
            SCREEN_WORLD,
            SCREEN_CHAT,
            SCREEN_PEOPLE,
            SCREEN_RADAR,
            SCREEN_MAP,
            SCREEN_INVENTORY,
            SCREEN_PROFILE,
            SCREEN_GROUPS,
            SCREEN_NOTICES,
            SCREEN_TELEPORT,
            SCREEN_SETTINGS,
            SCREEN_CACHE,
            SCREEN_DIAGNOSTICS,
            SCREEN_OUTFITS,
            SCREEN_OBJECTS,
            SCREEN_PARCEL,
            SCREEN_TRANSACTIONS,
            SCREEN_MUTE_LIST,
            SCREEN_OFFLINE_GRID,
            SCREEN_GRID_CONSOLE,
            SCREEN_SEARCH,
        )

        /**
         * Subset of [CSUB] keys whose active screens read `host.subViews.activeSubViews` and rely
         * on shell-hosted or split-cockpit-hosted sub-view navigation. Self-managed 3D overlays
         * (`WORLD`, `BUILD`) are excluded.
         */
        val LIVE_SHELL_SCREENS: Set<String> = linkedSetOf(
            SCREEN_CHAT,
            SCREEN_PEOPLE,
            SCREEN_RADAR,
            SCREEN_PROFILE,
            SCREEN_GROUPS,
            SCREEN_NOTICES,
            SCREEN_MAP,
            SCREEN_INVENTORY,
            SCREEN_OUTFITS,
            SCREEN_OBJECTS,
            SCREEN_PARCEL,
            SCREEN_TRANSACTIONS,
            SCREEN_MUTE_LIST,
            SCREEN_SEARCH,
            SCREEN_SETTINGS,
            SCREEN_CACHE,
            SCREEN_DIAGNOSTICS,
            SCREEN_OFFLINE_GRID,
            SCREEN_GRID_CONSOLE,
        )

        /** Returns true when [screenKey] has an active screen consumer for shell/cockpit sub-views. */
        fun hasLiveShellConsumer(screenKey: String?): Boolean = screenKey != null && screenKey.uppercase() in LIVE_SHELL_SCREENS

        /** Canonical screen-to-sub-view table (`CSUB`) shared across all layout packs. */
        val CSUB: Map<String, List<SubViewEntry>> = linkedMapOf(
            SCREEN_WORLD to listOf(
                SubViewEntry(id = "cam", label = "Camera", shortLabel = "CAM", code = "01"),
                SubViewEntry(id = "gfx", label = "Graphics", shortLabel = "GFX", code = "02"),
            ),
            SCREEN_CHAT to listOf(
                SubViewEntry(id = "local", label = "Local", shortLabel = "LOC", code = "01"),
                SubViewEntry(id = "im", label = "Messages", shortLabel = "IM", code = "02"),
                SubViewEntry(id = "group", label = "Groups", shortLabel = "GRP", code = "03"),
            ),
            SCREEN_PEOPLE to listOf(
                SubViewEntry(id = "all", label = "All Friends", shortLabel = "ALL", code = "01"),
                SubViewEntry(id = "online", label = "Online", shortLabel = "ONL", code = "02"),
                SubViewEntry(id = "offline", label = "Offline", shortLabel = "OFF", code = "03"),
            ),
            SCREEN_RADAR to listOf(
                SubViewEntry(id = "avatar", label = "Avatar", shortLabel = "AVATAR", code = "01"),
                SubViewEntry(id = "object", label = "Object", shortLabel = "OBJECT", code = "02"),
            ),
            SCREEN_MAP to listOf(
                SubViewEntry(id = "world", label = "World", shortLabel = "WORLD", code = "01"),
                SubViewEntry(id = "mini", label = "Mini", shortLabel = "MINI", code = "02"),
            ),
            SCREEN_INVENTORY to listOf(
                SubViewEntry(id = "all", label = "All", shortLabel = "ALL", code = "01"),
                SubViewEntry(id = "recent", label = "Recent", shortLabel = "RECENT", code = "02"),
                SubViewEntry(id = "worn", label = "Worn", shortLabel = "WORN", code = "03"),
                SubViewEntry(id = "inbox", label = "Inbox", shortLabel = "INBOX", code = "04"),
                SubViewEntry(id = "library", label = "Library", shortLabel = "LIB", code = "05"),
            ),
            SCREEN_PROFILE to listOf(
                SubViewEntry(id = "2nd_life", label = "2nd Life", shortLabel = "2ND LIFE", code = "01"),
                SubViewEntry(id = "picks", label = "Picks", shortLabel = "PICKS", code = "02"),
            ),
            SCREEN_GROUPS to listOf(
                SubViewEntry(id = "groups", label = "Groups", shortLabel = "GROUPS", code = "01"),
                SubViewEntry(id = "roles", label = "Roles", shortLabel = "ROLES", code = "02"),
            ),
            SCREEN_NOTICES to listOf(
                SubViewEntry(id = "im", label = "IM", shortLabel = "IM", code = "01"),
                SubViewEntry(id = "system", label = "System", shortLabel = "SYSTEM", code = "02"),
            ),
            SCREEN_TELEPORT to listOf(
                SubViewEntry(id = "landmark", label = "Landmark", shortLabel = "LANDMARK", code = "01"),
                SubViewEntry(id = "history", label = "History", shortLabel = "HISTORY", code = "02"),
            ),
            SCREEN_SETTINGS to listOf(
                SubViewEntry(id = "prefs", label = "Prefs", shortLabel = "PREFS", code = "01"),
                SubViewEntry(id = "cache", label = "Cache", shortLabel = "CACHE", code = "02"),
            ),
            SCREEN_CACHE to listOf(
                SubViewEntry(id = "prefs", label = "Prefs", shortLabel = "PREFS", code = "01"),
                SubViewEntry(id = "cache", label = "Cache", shortLabel = "CACHE", code = "02"),
            ),
            SCREEN_DIAGNOSTICS to listOf(
                SubViewEntry(id = "agni", label = "Agni", shortLabel = "AGNI", code = "01"),
                SubViewEntry(id = "aditi", label = "Aditi", shortLabel = "ADITI", code = "02"),
            ),
            SCREEN_OUTFITS to listOf(
                SubViewEntry(id = "outfits", label = "Worn", shortLabel = "WORN", code = "01"),
                SubViewEntry(id = "saved", label = "Saved", shortLabel = "SAVED", code = "02"),
                SubViewEntry(id = "appearance", label = "Appearance", shortLabel = "APP", code = "03"),
            ),
            SCREEN_OBJECTS to listOf(
                SubViewEntry(id = "nearby", label = "Nearby", shortLabel = "NEARBY", code = "01"),
                SubViewEntry(id = "inspect", label = "Inspect", shortLabel = "INSPECT", code = "02"),
            ),
            SCREEN_PARCEL to listOf(
                SubViewEntry(id = "general", label = "General", shortLabel = "GEN", code = "01"),
                SubViewEntry(id = "media", label = "Media", shortLabel = "MEDIA", code = "02"),
                SubViewEntry(id = "permissions", label = "Permissions", shortLabel = "PERM", code = "03"),
                SubViewEntry(id = "objects", label = "Objects", shortLabel = "OBJ", code = "04"),
                SubViewEntry(id = "access", label = "Access", shortLabel = "ACC", code = "05"),
                SubViewEntry(id = "terraform", label = "Terraform", shortLabel = "LAND", code = "06"),
                SubViewEntry(id = "estate", label = "Estate", shortLabel = "EST", code = "07"),
                SubViewEntry(id = "experiences", label = "Experiences", shortLabel = "EXP", code = "08"),
            ),
            SCREEN_TRANSACTIONS to listOf(
                SubViewEntry(id = "all", label = "All", shortLabel = "ALL", code = "01"),
                SubViewEntry(id = "payments", label = "Payments", shortLabel = "PAYMENTS", code = "02"),
                SubViewEntry(id = "receipts", label = "Receipts", shortLabel = "RECEIPTS", code = "03"),
            ),
            SCREEN_MUTE_LIST to listOf(
                SubViewEntry(id = "all", label = "All", shortLabel = "ALL", code = "01"),
                SubViewEntry(id = "residents", label = "Residents", shortLabel = "RES", code = "02"),
                SubViewEntry(id = "objects", label = "Objects", shortLabel = "OBJ", code = "03"),
                SubViewEntry(id = "sounds", label = "Sounds", shortLabel = "SND", code = "04"),
            ),
            SCREEN_OFFLINE_GRID to listOf(
                SubViewEntry(id = "status", label = "Status", shortLabel = "STATUS", code = "01"),
                SubViewEntry(id = "account", label = "Account", shortLabel = "ACCOUNT", code = "02"),
                SubViewEntry(id = "oar", label = "OAR", shortLabel = "OAR", code = "03"),
                SubViewEntry(id = "assets", label = "Assets", shortLabel = "ASSETS", code = "04"),
                SubViewEntry(id = "cache", label = "Cache", shortLabel = "CACHE", code = "05"),
            ),
            SCREEN_GRID_CONSOLE to listOf(
                SubViewEntry(id = "all", label = "All", shortLabel = "ALL", code = "01"),
                SubViewEntry(id = "errors", label = "Errors", shortLabel = "ERRORS", code = "02"),
            ),
            SCREEN_SEARCH to listOf(
                SubViewEntry(id = "places", label = "Places", shortLabel = "PLC", code = "01"),
                SubViewEntry(id = "land_sales", label = "Land Sales", shortLabel = "LAND", code = "02"),
                SubViewEntry(id = "events", label = "Events", shortLabel = "EVT", code = "03"),
                SubViewEntry(id = "groups", label = "Groups", shortLabel = "GRP", code = "04"),
                SubViewEntry(id = "people", label = "People", shortLabel = "PPL", code = "05"),
                SubViewEntry(id = "classifieds", label = "Classifieds", shortLabel = "ADS", code = "06"),
            ),
            SCREEN_BUILD to listOf(
                SubViewEntry(id = "create", label = "Create", shortLabel = "NEW", code = "01"),
                SubViewEntry(id = "object", label = "Object", shortLabel = "OBJ", code = "02"),
                SubViewEntry(id = "permissions", label = "Perms", shortLabel = "PRM", code = "03"),
                SubViewEntry(id = "shape", label = "Shape", shortLabel = "SHP", code = "04"),
                SubViewEntry(id = "texture", label = "Texture", shortLabel = "TEX", code = "05"),
                SubViewEntry(id = "contents", label = "Contents", shortLabel = "CNT", code = "06"),
                SubViewEntry(id = "features", label = "Features", shortLabel = "FTR", code = "07"),
                SubViewEntry(id = "align", label = "Align", shortLabel = "ALN", code = "08"),
            ),
        )

        private fun defaultSelectionFor(
            screen: String,
            entries: List<SubViewEntry>,
        ): String? {
            if (screen == SCREEN_CACHE && entries.any { it.id == "cache" }) {
                return "cache"
            }
            return entries.firstOrNull()?.id
        }

        private fun defaultSelections(
            definitions: Map<String, List<SubViewEntry>>,
        ): Map<String, String> = definitions.mapNotNull { (screen, entries) ->
            defaultSelectionFor(screen, entries)?.let { screen to it }
        }.toMap()
    }
}
