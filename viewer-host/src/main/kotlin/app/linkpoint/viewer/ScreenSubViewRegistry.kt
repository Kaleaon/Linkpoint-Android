package app.linkpoint.viewer

import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * Lightweight, UI-module-independent width policy reported by active screens through
 * [ScreenSubViewRegistry] so shell chrome (`SubViewBarHost`) aligns with wide tablet
 * workspaces without adding a UI-module dependency to `viewer-host`.
 */
enum class SubViewBarWidthPolicy {
    READING,
    WIDE_GRID,
    FULL_WORKSPACE,
}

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

    private val _parcelTerraformBoundsActive = MutableStateFlow(false)
    val parcelTerraformBoundsActive: StateFlow<Boolean> = _parcelTerraformBoundsActive.asStateFlow()

    private val _outfitsGridModes = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val outfitsGridModes: StateFlow<Map<String, Boolean>> = _outfitsGridModes.asStateFlow()

    private val _radarTwoPaneActive = MutableStateFlow(false)
    val radarTwoPaneActive: StateFlow<Boolean> = _radarTwoPaneActive.asStateFlow()

    private val _friendsTwoPaneActive = MutableStateFlow(false)
    val friendsTwoPaneActive: StateFlow<Boolean> = _friendsTwoPaneActive.asStateFlow()

    private val _activeWidthPolicies = MutableStateFlow<Map<String, SubViewBarWidthPolicy>>(emptyMap())
    val activeWidthPolicies: StateFlow<Map<String, SubViewBarWidthPolicy>> = _activeWidthPolicies.asStateFlow()

    fun activeWidthPolicy(screenKey: String): SubViewBarWidthPolicy? = _activeWidthPolicies.value[screenKey.uppercase()]

    fun activeWidthPolicyFlow(screenKey: String): Flow<SubViewBarWidthPolicy?> {
        val key = screenKey.uppercase()
        return _activeWidthPolicies
            .map { policies -> policies[key] }
            .distinctUntilChanged()
    }

    fun setActiveWidthPolicy(screenKey: String, policy: SubViewBarWidthPolicy) {
        val key = screenKey.uppercase()
        _activeWidthPolicies.update { current ->
            if (current[key] == policy) current else current + (key to policy)
        }
    }

    fun clearActiveWidthPolicy(screenKey: String) {
        val key = screenKey.uppercase()
        _activeWidthPolicies.update { current ->
            if (key !in current) current else current - key
        }
    }

    fun setParcelTerraformBoundsActive(active: Boolean) {
        _parcelTerraformBoundsActive.value = active
    }

    fun setOutfitsGridMode(subViewId: String, gridMode: Boolean) {
        _outfitsGridModes.update { current ->
            if (current[subViewId] == gridMode) current else current + (subViewId to gridMode)
        }
    }

    fun setRadarTwoPaneActive(active: Boolean) {
        _radarTwoPaneActive.value = active
    }

    fun setFriendsTwoPaneActive(active: Boolean) {
        _friendsTwoPaneActive.value = active
    }

    fun entriesFor(screenKey: String): List<SubViewEntry> = definitions[screenKey.uppercase()].orEmpty()

    private fun resolveSubView(
        selections: Map<String, String>,
        normalizedKey: String,
        entries: List<SubViewEntry>,
    ): String {
        val current = selections[normalizedKey]
        if (current != null && (entries.isEmpty() || entries.any { it.id == current })) {
            return current
        }
        return defaultSelectionFor(normalizedKey, entries).orEmpty()
    }

    fun activeSubView(screenKey: String): String {
        val key = screenKey.uppercase()
        return resolveSubView(_activeSubViews.value, key, definitions[key].orEmpty())
    }

    fun activeSubViewFlow(screenKey: String): Flow<String> {
        val key = screenKey.uppercase()
        val entries = definitions[key].orEmpty()
        return _activeSubViews
            .map { selections -> resolveSubView(selections, key, entries) }
            .distinctUntilChanged()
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
        _parcelTerraformBoundsActive.value = false
        _outfitsGridModes.value = emptyMap()
        _radarTwoPaneActive.value = false
        _friendsTwoPaneActive.value = false
        _activeWidthPolicies.value = emptyMap()
    }

    companion object {
        const val SCREEN_WORLD = "WORLD"
        const val SCREEN_CHAT = "CHAT"
        const val SCREEN_PEOPLE = "PEOPLE"
        const val SCREEN_CONTACTS = "CONTACTS"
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
        const val SCREEN_CALENDAR = "CALENDAR"
        const val SCREEN_ASSET_BLACKLIST = "ASSET_BLACKLIST"
        const val SCREEN_ROUTINES_AND_RULES = "ROUTINES_AND_RULES"
        const val SCREEN_SOUND = "SOUND"
        const val SCREEN_DESTINATIONS = "DESTINATIONS"
        const val SCREEN_GESTURES = "GESTURES"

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
            SCREEN_CONTACTS,
            SCREEN_RADAR,
            SCREEN_PROFILE,
            SCREEN_GROUPS,
            SCREEN_NOTICES,
            SCREEN_TELEPORT,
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
            SCREEN_CALENDAR,
            SCREEN_ASSET_BLACKLIST,
            SCREEN_ROUTINES_AND_RULES,
            SCREEN_SOUND,
            SCREEN_DESTINATIONS,
            SCREEN_GESTURES,
        )

        /** Returns true when [screenKey] has an active screen consumer for shell/cockpit sub-views. */
        fun hasLiveShellConsumer(screenKey: String?): Boolean = screenKey != null && screenKey.uppercase() in LIVE_SHELL_SCREENS

        /** Canonical screen-to-sub-view table (`CSUB`) shared across all layout packs. */
        val CSUB: Map<String, List<SubViewEntry>> = linkedMapOf(
            SCREEN_WORLD to listOf(
                SubViewEntry(
                    id = "cam",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_ACTION_CATEGORY_CAMERA),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_WORLD_CAMERA_SHORT),
                    code = "01",
                ),
                SubViewEntry(
                    id = "gfx",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.AUTOMATION_STEP_GRAPHICS),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_WORLD_GRAPHICS_SHORT),
                    code = "02",
                ),
            ),
            SCREEN_CHAT to listOf(
                SubViewEntry(
                    id = "local",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_CHAT_LOCAL),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_CHAT_LOCAL_SHORT),
                    code = "01",
                ),
                SubViewEntry(
                    id = "im",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_CHAT_MESSAGES),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_PROFILE_ACTION_IM),
                    code = "02",
                ),
                SubViewEntry(
                    id = "group",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_CHAT_GROUPS),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_GROUPS_SHORT),
                    code = "03",
                ),
            ),
            SCREEN_PEOPLE to listOf(
                SubViewEntry(
                    id = "all",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_PEOPLE_ALL_FRIENDS),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.BLACKLIST_FILTER_ALL),
                    code = "01",
                ),
                SubViewEntry(
                    id = "online",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.PRESENCE_STATUS_ONLINE),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_PEOPLE_ONLINE_SHORT),
                    code = "02",
                ),
                SubViewEntry(
                    id = "offline",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_LOGIN_MODE_OFFLINE),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_PEOPLE_OFFLINE_SHORT),
                    code = "03",
                ),
            ),
            SCREEN_CONTACTS to listOf(
                SubViewEntry(
                    id = "friends",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_PEOPLE_HUB_TAB_FRIENDS),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_CONTACTS_FRIENDS_SHORT),
                    code = "01",
                ),
                SubViewEntry(
                    id = "groups",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_PEOPLE_HUB_TAB_GROUPS),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_GROUPS_SHORT),
                    code = "02",
                ),
                SubViewEntry(
                    id = "blocked",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_PEOPLE_BADGE_BLOCKED),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_CONTACTS_BLOCKED_SHORT),
                    code = "03",
                ),
            ),
            SCREEN_RADAR to listOf(
                SubViewEntry(
                    id = "avatar",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_ASSET_BLACKLIST_TYPE_AVATAR),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_ASSET_BLACKLIST_TYPE_AVATAR),
                    code = "01",
                ),
                SubViewEntry(
                    id = "object",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_MUTE_TYPE_OBJECT),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_MUTE_TYPE_OBJECT),
                    code = "02",
                ),
            ),
            SCREEN_MAP to listOf(
                SubViewEntry(
                    id = "world",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_WORLD),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_WORLD),
                    code = "01",
                ),
                SubViewEntry(
                    id = "mini",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_MAP_MINI),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_MAP_MINI),
                    code = "02",
                ),
            ),
            SCREEN_INVENTORY to listOf(
                SubViewEntry(
                    id = "all",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_TAB_ALL),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_TAB_ALL),
                    code = "01",
                ),
                SubViewEntry(
                    id = "recent",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_TAB_RECENT),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_TAB_RECENT),
                    code = "02",
                ),
                SubViewEntry(
                    id = "worn",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_TAB_WORN),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_TAB_WORN),
                    code = "03",
                ),
                SubViewEntry(
                    id = "inbox",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_TAB_INBOX),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_TAB_INBOX),
                    code = "04",
                ),
                SubViewEntry(
                    id = "marketplace",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_TAB_MARKETPLACE),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_INVENTORY_MARKETPLACE_SHORT),
                    code = "05",
                ),
                SubViewEntry(
                    id = "library",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_TAB_LIBRARY),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_INVENTORY_LIBRARY_SHORT),
                    code = "06",
                ),
            ),
            SCREEN_PROFILE to listOf(
                SubViewEntry(
                    id = "2nd_life",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_PROFILE_CARD_SECOND_LIFE),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_PROFILE_CARD_SECOND_LIFE),
                    code = "01",
                ),
                SubViewEntry(
                    id = "picks",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_PROFILE_TAB_PICKS),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_PROFILE_TAB_PICKS),
                    code = "02",
                ),
            ),
            SCREEN_GROUPS to listOf(
                SubViewEntry(
                    id = "groups",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_CHAT_GROUPS),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_CHAT_GROUPS),
                    code = "01",
                ),
                SubViewEntry(
                    id = "titles",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_GROUP_TAB_TITLES),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_GROUP_TAB_TITLES),
                    code = "02",
                ),
                SubViewEntry(
                    id = "roles",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_GROUP_TAB_ROLES),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_GROUP_TAB_ROLES),
                    code = "03",
                ),
                SubViewEntry(
                    id = "notices",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_GROUP_TAB_NOTICES),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_GROUP_TAB_NOTICES),
                    code = "04",
                ),
            ),
            SCREEN_NOTICES to listOf(
                SubViewEntry(
                    id = "im",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_PROFILE_ACTION_IM),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_PROFILE_ACTION_IM),
                    code = "01",
                ),
                SubViewEntry(
                    id = "system",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_NOTICES_SYSTEM),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_NOTICES_SYSTEM),
                    code = "02",
                ),
            ),
            SCREEN_TELEPORT to listOf(
                SubViewEntry(
                    id = "landmark",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.PARCEL_ACTION_LANDMARK),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.PARCEL_ACTION_LANDMARK),
                    code = "01",
                ),
                SubViewEntry(
                    id = "history",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_PLACES_TAB_HISTORY),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_PLACES_TAB_HISTORY),
                    code = "02",
                ),
            ),
            SCREEN_SETTINGS to listOf(
                SubViewEntry(
                    id = "prefs",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_SETTINGS_PREFS),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_SETTINGS_PREFS),
                    code = "01",
                ),
                SubViewEntry(
                    id = "cache",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_CACHE),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_CACHE),
                    code = "02",
                ),
            ),
            SCREEN_CACHE to listOf(
                SubViewEntry(
                    id = "prefs",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_SETTINGS_PREFS),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_SETTINGS_PREFS),
                    code = "01",
                ),
                SubViewEntry(
                    id = "cache",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_CACHE),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_CACHE),
                    code = "02",
                ),
            ),
            SCREEN_DIAGNOSTICS to listOf(
                SubViewEntry(
                    id = "agni",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_DIAGNOSTICS_AGNI),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_DIAGNOSTICS_AGNI),
                    code = "01",
                ),
                SubViewEntry(
                    id = "aditi",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_DIAGNOSTICS_ADITI),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_DIAGNOSTICS_ADITI),
                    code = "02",
                ),
            ),
            SCREEN_OUTFITS to listOf(
                SubViewEntry(
                    id = "outfits",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_APPEARANCE_WORN),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_APPEARANCE_WORN),
                    code = "01",
                ),
                SubViewEntry(
                    id = "saved",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_APPEARANCE_SAVED),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_APPEARANCE_SAVED),
                    code = "02",
                ),
                SubViewEntry(
                    id = "favorites",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_APPEARANCE_FAVORITES),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_APPEARANCE_FAVORITES),
                    code = "03",
                ),
                SubViewEntry(
                    id = "starters",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_APPEARANCE_STARTERS),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_APPEARANCE_STARTERS),
                    code = "04",
                ),
                SubViewEntry(
                    id = "appearance",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_APPEARANCE_BODY_SHAPE),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_OUTFITS_APPEARANCE_SHORT),
                    code = "05",
                ),
            ),
            SCREEN_OBJECTS to listOf(
                SubViewEntry(
                    id = "nearby",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_PEOPLE_HUB_TAB_NEARBY),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_PEOPLE_HUB_TAB_NEARBY),
                    code = "01",
                ),
                SubViewEntry(
                    id = "inspect",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_AREA_SEARCH_ACTION_INSPECT_SHORT),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_AREA_SEARCH_ACTION_INSPECT_SHORT),
                    code = "02",
                ),
            ),
            SCREEN_PARCEL to listOf(
                SubViewEntry(
                    id = "general",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_PARCEL_ADMIN_TAB_GENERAL),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_PARCEL_GENERAL_SHORT),
                    code = "01",
                ),
                SubViewEntry(
                    id = "media",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_PARCEL_ADMIN_TAB_MEDIA),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_PARCEL_ADMIN_TAB_MEDIA),
                    code = "02",
                ),
                SubViewEntry(
                    id = "permissions",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_AREA_SEARCH_FILTER_PERMISSIONS_HEADER),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_PARCEL_PERMISSIONS_SHORT),
                    code = "03",
                ),
                SubViewEntry(
                    id = "objects",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_PARCEL_ADMIN_TAB_OBJECTS),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_OBJECTS_SHORT),
                    code = "04",
                ),
                SubViewEntry(
                    id = "access",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_ESTATE_ADMIN_TAB_ACCESS),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_PARCEL_ACCESS_SHORT),
                    code = "05",
                ),
                SubViewEntry(
                    id = "terraform",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_PARCEL_ADMIN_TAB_TERRAFORM),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_LAND_SHORT),
                    code = "06",
                ),
                SubViewEntry(
                    id = "estate",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_ESTATE_ADMIN_TAB_ESTATE),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_PARCEL_ESTATE_SHORT),
                    code = "07",
                ),
                SubViewEntry(
                    id = "experiences",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_PARCEL_ADMIN_TAB_EXPERIENCES),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_PARCEL_EXPERIENCES_SHORT),
                    code = "08",
                ),
                SubViewEntry(
                    id = "environment",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_PARCEL_ADMIN_TAB_ENVIRONMENT),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_PARCEL_ENVIRONMENT_SHORT),
                    code = "09",
                ),
            ),
            SCREEN_TRANSACTIONS to listOf(
                SubViewEntry(
                    id = "all",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.BLACKLIST_FILTER_ALL),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.BLACKLIST_FILTER_ALL),
                    code = "01",
                ),
                SubViewEntry(
                    id = "payments",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_TRANSACTIONS_PAYMENTS),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_TRANSACTIONS_PAYMENTS),
                    code = "02",
                ),
                SubViewEntry(
                    id = "receipts",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_TRANSACTIONS_RECEIPTS),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_TRANSACTIONS_RECEIPTS),
                    code = "03",
                ),
            ),
            SCREEN_MUTE_LIST to listOf(
                SubViewEntry(
                    id = "all",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.BLACKLIST_FILTER_ALL),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.BLACKLIST_FILTER_ALL),
                    code = "01",
                ),
                SubViewEntry(
                    id = "residents",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_MAP_ITEM_TYPE_RESIDENTS),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_MUTE_RESIDENTS_SHORT),
                    code = "02",
                ),
                SubViewEntry(
                    id = "objects",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_OBJECTS),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_OBJECTS_SHORT),
                    code = "03",
                ),
                SubViewEntry(
                    id = "sounds",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_MORE_MUTE_FLAG_SOUNDS),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_MUTE_SOUNDS_SHORT),
                    code = "04",
                ),
            ),
            SCREEN_OFFLINE_GRID to listOf(
                SubViewEntry(
                    id = "status",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_OFFLINE_GRID_STATUS),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_OFFLINE_GRID_STATUS),
                    code = "01",
                ),
                SubViewEntry(
                    id = "account",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.OFFLINE_HUB_ACCOUNTS_LABEL),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.OFFLINE_HUB_ACCOUNTS_LABEL),
                    code = "02",
                ),
                SubViewEntry(
                    id = "oar",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_OFFLINE_GRID_OAR),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_OFFLINE_GRID_OAR),
                    code = "03",
                ),
                SubViewEntry(
                    id = "assets",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_OFFLINE_GRID_ASSETS),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_OFFLINE_GRID_ASSETS),
                    code = "04",
                ),
                SubViewEntry(
                    id = "cache",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_CACHE),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_CACHE),
                    code = "05",
                ),
            ),
            SCREEN_GRID_CONSOLE to listOf(
                SubViewEntry(
                    id = "all",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.BLACKLIST_FILTER_ALL),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.BLACKLIST_FILTER_ALL),
                    code = "01",
                ),
                SubViewEntry(
                    id = "errors",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_GRID_CONSOLE_ERRORS),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_GRID_CONSOLE_ERRORS),
                    code = "02",
                ),
            ),
            SCREEN_SEARCH to listOf(
                SubViewEntry(
                    id = "web",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_SEARCH_WEB),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_SEARCH_WEB_SHORT),
                    code = "01",
                ),
                SubViewEntry(
                    id = "destinations",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_PLACES_TAB_DESTINATIONS),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_SEARCH_DESTINATIONS_SHORT),
                    code = "02",
                ),
                SubViewEntry(
                    id = "places",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_GRID_SEARCH_TAB_PLACES),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_SEARCH_PLACES_SHORT),
                    code = "03",
                ),
                SubViewEntry(
                    id = "land_sales",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_GRID_SEARCH_TAB_LAND_SALES),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_LAND_SHORT),
                    code = "04",
                ),
                SubViewEntry(
                    id = "events",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_GRID_SEARCH_TAB_EVENTS),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_SEARCH_EVENTS_SHORT),
                    code = "05",
                ),
                SubViewEntry(
                    id = "groups",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_CHAT_GROUPS),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_GROUPS_SHORT),
                    code = "06",
                ),
                SubViewEntry(
                    id = "people",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_GRID_SEARCH_TAB_PEOPLE),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_SEARCH_PEOPLE_SHORT),
                    code = "07",
                ),
                SubViewEntry(
                    id = "classifieds",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_GRID_SEARCH_TAB_CLASSIFIEDS),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_SEARCH_CLASSIFIEDS_SHORT),
                    code = "08",
                ),
            ),
            SCREEN_BUILD to listOf(
                SubViewEntry(
                    id = "create",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_BUILD_STUDIO_TAB_CREATE),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_BUILD_CREATE_SHORT),
                    code = "01",
                ),
                SubViewEntry(
                    id = "object",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_MUTE_TYPE_OBJECT),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_OBJECTS_SHORT),
                    code = "02",
                ),
                SubViewEntry(
                    id = "permissions",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_BUILD_STUDIO_TAB_PERMISSIONS),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_BUILD_PERMS_SHORT),
                    code = "03",
                ),
                SubViewEntry(
                    id = "shape",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_BUILD_STUDIO_TAB_SHAPE),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_BUILD_SHAPE_SHORT),
                    code = "04",
                ),
                SubViewEntry(
                    id = "texture",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_BUILD_STUDIO_TAB_TEXTURE),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_BUILD_TEXTURE_SHORT),
                    code = "05",
                ),
                SubViewEntry(
                    id = "contents",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_BUILD_STUDIO_TAB_CONTENTS),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_BUILD_CONTENTS_SHORT),
                    code = "06",
                ),
                SubViewEntry(
                    id = "features",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_BUILD_STUDIO_TAB_FEATURES),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_BUILD_FEATURES_SHORT),
                    code = "07",
                ),
                SubViewEntry(
                    id = "particles",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_BUILD_STUDIO_TAB_PARTICLES),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_BUILD_PARTICLES_SHORT),
                    code = "08",
                ),
                SubViewEntry(
                    id = "sound",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_BUILD_STUDIO_TAB_SOUND),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_BUILD_SOUND_SHORT),
                    code = "09",
                ),
                SubViewEntry(
                    id = "align",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_BUILD_STUDIO_TAB_ALIGN),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_BUILD_ALIGN_SHORT),
                    code = "10",
                ),
                SubViewEntry(
                    id = "array",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_BUILD_STUDIO_TAB_ARRAY),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_BUILD_ARRAY_SHORT),
                    code = "11",
                ),
                SubViewEntry(
                    id = "sit_target",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_BUILD_STUDIO_TAB_SIT_TARGET),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_BUILD_SIT_TARGET_SHORT),
                    code = "12",
                ),
            ),
            SCREEN_CALENDAR to listOf(
                SubViewEntry(
                    id = "events",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.CALENDAR_TAB_EVENTS),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.CALENDAR_TAB_EVENTS),
                    code = "01",
                ),
                SubViewEntry(
                    id = "watchdog",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.CALENDAR_TAB_LAND_WATCHDOG),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.CALENDAR_TAB_LAND_WATCHDOG_SHORT),
                    code = "02",
                ),
            ),
            SCREEN_ASSET_BLACKLIST to listOf(
                SubViewEntry(
                    id = "all",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.BLACKLIST_FILTER_ALL),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.BLACKLIST_FILTER_ALL),
                    code = "01",
                ),
                SubViewEntry(
                    id = "temporary",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.BLACKLIST_FILTER_TEMPORARY),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.PARCEL_PRIM_BREAKDOWN_TEMP),
                    code = "02",
                ),
                SubViewEntry(
                    id = "permanent",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.BLACKLIST_FILTER_PERMANENT),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_PARCEL_PERMISSIONS_SHORT),
                    code = "03",
                ),
            ),
            SCREEN_ROUTINES_AND_RULES to listOf(
                SubViewEntry(
                    id = "auto_rules",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.AUTOMATION_TAB_AUTO_RULES),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.AUTOMATION_TAB_AUTO_RULES),
                    code = "01",
                ),
                SubViewEntry(
                    id = "routines",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.AUTOMATION_TAB_ROUTINES),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.AUTOMATION_TAB_ROUTINES),
                    code = "02",
                ),
            ),
            SCREEN_SOUND to listOf(
                SubViewEntry(
                    id = "mixer",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SOUND_TAB_MIXER),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SOUND_TAB_MIXER),
                    code = "01",
                ),
                SubViewEntry(
                    id = "ui_sounds",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SOUND_TAB_UI_SOUNDS),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SOUND_TAB_UI_SOUNDS),
                    code = "02",
                ),
                SubViewEntry(
                    id = "alerts",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SOUND_TAB_ALERTS),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SOUND_TAB_ALERTS),
                    code = "03",
                ),
            ),
            SCREEN_DESTINATIONS to listOf(
                SubViewEntry(
                    id = "featured",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_DESTINATIONS_FEATURED),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_DESTINATIONS_FEATURED),
                    code = "01",
                ),
                SubViewEntry(
                    id = "categories",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_DESTINATIONS_CATEGORIES),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_DESTINATIONS_CATEGORIES),
                    code = "02",
                ),
            ),
            SCREEN_GESTURES to listOf(
                SubViewEntry(
                    id = "list",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_GESTURES_LIST),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_GESTURES_LIST),
                    code = "01",
                ),
                SubViewEntry(
                    id = "editor",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_GESTURES_EDITOR),
                    shortLabelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_GESTURES_EDITOR),
                    code = "02",
                ),
            ),
        )

        private fun defaultSelectionFor(
            screen: String,
            entries: List<SubViewEntry>,
        ): String? {
            if (screen == SCREEN_CACHE && entries.any { it.id == "cache" }) {
                return "cache"
            }
            if (screen == SCREEN_SEARCH && entries.any { it.id == "places" }) {
                return "places"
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
