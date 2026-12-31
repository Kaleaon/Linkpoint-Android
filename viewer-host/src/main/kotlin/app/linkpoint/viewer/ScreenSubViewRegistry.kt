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
import app.linkpoint.viewer.host.R as ViewerHostR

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
        )

        /** Returns true when [screenKey] has an active screen consumer for shell/cockpit sub-views. */
        fun hasLiveShellConsumer(screenKey: String?): Boolean = screenKey != null && screenKey.uppercase() in LIVE_SHELL_SCREENS

        /** Canonical screen-to-sub-view table (`CSUB`) shared across all layout packs. */
        val CSUB: Map<String, List<SubViewEntry>> = linkedMapOf(
            SCREEN_WORLD to listOf(
                SubViewEntry(
                    id = "cam",
                    labelRes = ViewerHostR.string.enum_action_category_camera,
                    shortLabelRes = ViewerHostR.string.shell_subview_world_camera_short,
                    code = "01",
                ),
                SubViewEntry(
                    id = "gfx",
                    labelRes = ViewerHostR.string.automation_step_graphics,
                    shortLabelRes = ViewerHostR.string.shell_subview_world_graphics_short,
                    code = "02",
                ),
            ),
            SCREEN_CHAT to listOf(
                SubViewEntry(
                    id = "local",
                    labelRes = ViewerHostR.string.social_chat_local,
                    shortLabelRes = ViewerHostR.string.shell_subview_chat_local_short,
                    code = "01",
                ),
                SubViewEntry(
                    id = "im",
                    labelRes = ViewerHostR.string.social_chat_messages,
                    shortLabelRes = ViewerHostR.string.social_profile_action_im,
                    code = "02",
                ),
                SubViewEntry(
                    id = "group",
                    labelRes = ViewerHostR.string.social_chat_groups,
                    shortLabelRes = ViewerHostR.string.shell_subview_groups_short,
                    code = "03",
                ),
            ),
            SCREEN_PEOPLE to listOf(
                SubViewEntry(
                    id = "all",
                    labelRes = ViewerHostR.string.shell_subview_people_all_friends,
                    shortLabelRes = ViewerHostR.string.blacklist_filter_all,
                    code = "01",
                ),
                SubViewEntry(
                    id = "online",
                    labelRes = ViewerHostR.string.presence_status_online,
                    shortLabelRes = ViewerHostR.string.shell_subview_people_online_short,
                    code = "02",
                ),
                SubViewEntry(
                    id = "offline",
                    labelRes = ViewerHostR.string.shell_login_mode_offline,
                    shortLabelRes = ViewerHostR.string.shell_subview_people_offline_short,
                    code = "03",
                ),
            ),
            SCREEN_CONTACTS to listOf(
                SubViewEntry(
                    id = "friends",
                    labelRes = ViewerHostR.string.social_people_hub_tab_friends,
                    shortLabelRes = ViewerHostR.string.shell_subview_contacts_friends_short,
                    code = "01",
                ),
                SubViewEntry(
                    id = "groups",
                    labelRes = ViewerHostR.string.social_people_hub_tab_groups,
                    shortLabelRes = ViewerHostR.string.shell_subview_groups_short,
                    code = "02",
                ),
                SubViewEntry(
                    id = "blocked",
                    labelRes = ViewerHostR.string.social_people_badge_blocked,
                    shortLabelRes = ViewerHostR.string.shell_subview_contacts_blocked_short,
                    code = "03",
                ),
            ),
            SCREEN_RADAR to listOf(
                SubViewEntry(
                    id = "avatar",
                    labelRes = ViewerHostR.string.enum_asset_blacklist_type_avatar,
                    shortLabelRes = ViewerHostR.string.enum_asset_blacklist_type_avatar,
                    code = "01",
                ),
                SubViewEntry(
                    id = "object",
                    labelRes = ViewerHostR.string.enum_mute_type_object,
                    shortLabelRes = ViewerHostR.string.enum_mute_type_object,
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
                    labelRes = ViewerHostR.string.shell_subview_map_mini,
                    shortLabelRes = ViewerHostR.string.shell_subview_map_mini,
                    code = "02",
                ),
            ),
            SCREEN_INVENTORY to listOf(
                SubViewEntry(
                    id = "all",
                    labelRes = ViewerHostR.string.inventory_tab_all,
                    shortLabelRes = ViewerHostR.string.inventory_tab_all,
                    code = "01",
                ),
                SubViewEntry(
                    id = "recent",
                    labelRes = ViewerHostR.string.inventory_tab_recent,
                    shortLabelRes = ViewerHostR.string.inventory_tab_recent,
                    code = "02",
                ),
                SubViewEntry(
                    id = "worn",
                    labelRes = ViewerHostR.string.inventory_tab_worn,
                    shortLabelRes = ViewerHostR.string.inventory_tab_worn,
                    code = "03",
                ),
                SubViewEntry(
                    id = "inbox",
                    labelRes = ViewerHostR.string.inventory_tab_inbox,
                    shortLabelRes = ViewerHostR.string.inventory_tab_inbox,
                    code = "04",
                ),
                SubViewEntry(
                    id = "marketplace",
                    labelRes = ViewerHostR.string.inventory_tab_marketplace,
                    shortLabelRes = ViewerHostR.string.shell_subview_inventory_marketplace_short,
                    code = "05",
                ),
                SubViewEntry(
                    id = "library",
                    labelRes = ViewerHostR.string.inventory_tab_library,
                    shortLabelRes = ViewerHostR.string.shell_subview_inventory_library_short,
                    code = "06",
                ),
            ),
            SCREEN_PROFILE to listOf(
                SubViewEntry(
                    id = "2nd_life",
                    labelRes = ViewerHostR.string.social_profile_card_second_life,
                    shortLabelRes = ViewerHostR.string.social_profile_card_second_life,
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
                    labelRes = ViewerHostR.string.social_chat_groups,
                    shortLabelRes = ViewerHostR.string.social_chat_groups,
                    code = "01",
                ),
                SubViewEntry(
                    id = "roles",
                    labelRes = ViewerHostR.string.social_group_tab_roles,
                    shortLabelRes = ViewerHostR.string.social_group_tab_roles,
                    code = "02",
                ),
                SubViewEntry(
                    id = "notices",
                    labelRes = ViewerHostR.string.social_group_tab_notices,
                    shortLabelRes = ViewerHostR.string.social_group_tab_notices,
                    code = "03",
                ),
            ),
            SCREEN_NOTICES to listOf(
                SubViewEntry(
                    id = "im",
                    labelRes = ViewerHostR.string.social_profile_action_im,
                    shortLabelRes = ViewerHostR.string.social_profile_action_im,
                    code = "01",
                ),
                SubViewEntry(
                    id = "system",
                    labelRes = ViewerHostR.string.shell_subview_notices_system,
                    shortLabelRes = ViewerHostR.string.shell_subview_notices_system,
                    code = "02",
                ),
            ),
            SCREEN_TELEPORT to listOf(
                SubViewEntry(
                    id = "landmark",
                    labelRes = ViewerHostR.string.parcel_action_landmark,
                    shortLabelRes = ViewerHostR.string.parcel_action_landmark,
                    code = "01",
                ),
                SubViewEntry(
                    id = "history",
                    labelRes = ViewerHostR.string.world_places_tab_history,
                    shortLabelRes = ViewerHostR.string.world_places_tab_history,
                    code = "02",
                ),
            ),
            SCREEN_SETTINGS to listOf(
                SubViewEntry(
                    id = "prefs",
                    labelRes = ViewerHostR.string.shell_subview_settings_prefs,
                    shortLabelRes = ViewerHostR.string.shell_subview_settings_prefs,
                    code = "01",
                ),
                SubViewEntry(
                    id = "cache",
                    labelRes = ViewerHostR.string.shell_subview_cache,
                    shortLabelRes = ViewerHostR.string.shell_subview_cache,
                    code = "02",
                ),
            ),
            SCREEN_CACHE to listOf(
                SubViewEntry(
                    id = "prefs",
                    labelRes = ViewerHostR.string.shell_subview_settings_prefs,
                    shortLabelRes = ViewerHostR.string.shell_subview_settings_prefs,
                    code = "01",
                ),
                SubViewEntry(
                    id = "cache",
                    labelRes = ViewerHostR.string.shell_subview_cache,
                    shortLabelRes = ViewerHostR.string.shell_subview_cache,
                    code = "02",
                ),
            ),
            SCREEN_DIAGNOSTICS to listOf(
                SubViewEntry(
                    id = "agni",
                    labelRes = ViewerHostR.string.shell_subview_diagnostics_agni,
                    shortLabelRes = ViewerHostR.string.shell_subview_diagnostics_agni,
                    code = "01",
                ),
                SubViewEntry(
                    id = "aditi",
                    labelRes = ViewerHostR.string.shell_subview_diagnostics_aditi,
                    shortLabelRes = ViewerHostR.string.shell_subview_diagnostics_aditi,
                    code = "02",
                ),
            ),
            SCREEN_OUTFITS to listOf(
                SubViewEntry(
                    id = "outfits",
                    labelRes = ViewerHostR.string.settings_outfits_appearance_worn,
                    shortLabelRes = ViewerHostR.string.settings_outfits_appearance_worn,
                    code = "01",
                ),
                SubViewEntry(
                    id = "saved",
                    labelRes = ViewerHostR.string.settings_outfits_appearance_saved,
                    shortLabelRes = ViewerHostR.string.settings_outfits_appearance_saved,
                    code = "02",
                ),
                SubViewEntry(
                    id = "favorites",
                    labelRes = ViewerHostR.string.settings_outfits_appearance_favorites,
                    shortLabelRes = ViewerHostR.string.settings_outfits_appearance_favorites,
                    code = "03",
                ),
                SubViewEntry(
                    id = "starters",
                    labelRes = ViewerHostR.string.settings_outfits_appearance_starters,
                    shortLabelRes = ViewerHostR.string.settings_outfits_appearance_starters,
                    code = "04",
                ),
                SubViewEntry(
                    id = "appearance",
                    labelRes = ViewerHostR.string.settings_outfits_appearance_body_shape,
                    shortLabelRes = ViewerHostR.string.shell_subview_outfits_appearance_short,
                    code = "05",
                ),
            ),
            SCREEN_OBJECTS to listOf(
                SubViewEntry(
                    id = "nearby",
                    labelRes = ViewerHostR.string.social_people_hub_tab_nearby,
                    shortLabelRes = ViewerHostR.string.social_people_hub_tab_nearby,
                    code = "01",
                ),
                SubViewEntry(
                    id = "inspect",
                    labelRes = ViewerHostR.string.world_area_search_action_inspect_short,
                    shortLabelRes = ViewerHostR.string.world_area_search_action_inspect_short,
                    code = "02",
                ),
            ),
            SCREEN_PARCEL to listOf(
                SubViewEntry(
                    id = "general",
                    labelRes = ViewerHostR.string.enum_parcel_admin_tab_general,
                    shortLabelRes = ViewerHostR.string.shell_subview_parcel_general_short,
                    code = "01",
                ),
                SubViewEntry(
                    id = "media",
                    labelRes = ViewerHostR.string.enum_parcel_admin_tab_media,
                    shortLabelRes = ViewerHostR.string.enum_parcel_admin_tab_media,
                    code = "02",
                ),
                SubViewEntry(
                    id = "permissions",
                    labelRes = ViewerHostR.string.world_area_search_filter_permissions_header,
                    shortLabelRes = ViewerHostR.string.shell_subview_parcel_permissions_short,
                    code = "03",
                ),
                SubViewEntry(
                    id = "objects",
                    labelRes = ViewerHostR.string.enum_parcel_admin_tab_objects,
                    shortLabelRes = ViewerHostR.string.shell_subview_objects_short,
                    code = "04",
                ),
                SubViewEntry(
                    id = "access",
                    labelRes = ViewerHostR.string.settings_estate_admin_tab_access,
                    shortLabelRes = ViewerHostR.string.shell_subview_parcel_access_short,
                    code = "05",
                ),
                SubViewEntry(
                    id = "terraform",
                    labelRes = ViewerHostR.string.enum_parcel_admin_tab_terraform,
                    shortLabelRes = ViewerHostR.string.shell_subview_land_short,
                    code = "06",
                ),
                SubViewEntry(
                    id = "estate",
                    labelRes = ViewerHostR.string.settings_estate_admin_tab_estate,
                    shortLabelRes = ViewerHostR.string.shell_subview_parcel_estate_short,
                    code = "07",
                ),
                SubViewEntry(
                    id = "experiences",
                    labelRes = ViewerHostR.string.enum_parcel_admin_tab_experiences,
                    shortLabelRes = ViewerHostR.string.shell_subview_parcel_experiences_short,
                    code = "08",
                ),
            ),
            SCREEN_TRANSACTIONS to listOf(
                SubViewEntry(
                    id = "all",
                    labelRes = ViewerHostR.string.blacklist_filter_all,
                    shortLabelRes = ViewerHostR.string.blacklist_filter_all,
                    code = "01",
                ),
                SubViewEntry(
                    id = "payments",
                    labelRes = ViewerHostR.string.shell_subview_transactions_payments,
                    shortLabelRes = ViewerHostR.string.shell_subview_transactions_payments,
                    code = "02",
                ),
                SubViewEntry(
                    id = "receipts",
                    labelRes = ViewerHostR.string.shell_subview_transactions_receipts,
                    shortLabelRes = ViewerHostR.string.shell_subview_transactions_receipts,
                    code = "03",
                ),
            ),
            SCREEN_MUTE_LIST to listOf(
                SubViewEntry(
                    id = "all",
                    labelRes = ViewerHostR.string.blacklist_filter_all,
                    shortLabelRes = ViewerHostR.string.blacklist_filter_all,
                    code = "01",
                ),
                SubViewEntry(
                    id = "residents",
                    labelRes = ViewerHostR.string.world_map_item_type_residents,
                    shortLabelRes = ViewerHostR.string.shell_subview_mute_residents_short,
                    code = "02",
                ),
                SubViewEntry(
                    id = "objects",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_OBJECTS),
                    shortLabelRes = ViewerHostR.string.shell_subview_objects_short,
                    code = "03",
                ),
                SubViewEntry(
                    id = "sounds",
                    labelRes = ViewerHostR.string.shell_more_mute_flag_sounds,
                    shortLabelRes = ViewerHostR.string.shell_subview_mute_sounds_short,
                    code = "04",
                ),
            ),
            SCREEN_OFFLINE_GRID to listOf(
                SubViewEntry(
                    id = "status",
                    labelRes = ViewerHostR.string.shell_subview_offline_grid_status,
                    shortLabelRes = ViewerHostR.string.shell_subview_offline_grid_status,
                    code = "01",
                ),
                SubViewEntry(
                    id = "account",
                    labelRes = ViewerHostR.string.offline_hub_accounts_label,
                    shortLabelRes = ViewerHostR.string.offline_hub_accounts_label,
                    code = "02",
                ),
                SubViewEntry(
                    id = "oar",
                    labelRes = ViewerHostR.string.shell_subview_offline_grid_oar,
                    shortLabelRes = ViewerHostR.string.shell_subview_offline_grid_oar,
                    code = "03",
                ),
                SubViewEntry(
                    id = "assets",
                    labelRes = ViewerHostR.string.shell_subview_offline_grid_assets,
                    shortLabelRes = ViewerHostR.string.shell_subview_offline_grid_assets,
                    code = "04",
                ),
                SubViewEntry(
                    id = "cache",
                    labelRes = ViewerHostR.string.shell_subview_cache,
                    shortLabelRes = ViewerHostR.string.shell_subview_cache,
                    code = "05",
                ),
            ),
            SCREEN_GRID_CONSOLE to listOf(
                SubViewEntry(
                    id = "all",
                    labelRes = ViewerHostR.string.blacklist_filter_all,
                    shortLabelRes = ViewerHostR.string.blacklist_filter_all,
                    code = "01",
                ),
                SubViewEntry(
                    id = "errors",
                    labelRes = ViewerHostR.string.shell_subview_grid_console_errors,
                    shortLabelRes = ViewerHostR.string.shell_subview_grid_console_errors,
                    code = "02",
                ),
            ),
            SCREEN_SEARCH to listOf(
                SubViewEntry(
                    id = "destinations",
                    labelRes = ViewerHostR.string.world_places_tab_destinations,
                    shortLabelRes = ViewerHostR.string.shell_subview_search_destinations_short,
                    code = "01",
                ),
                SubViewEntry(
                    id = "places",
                    labelRes = ViewerHostR.string.enum_grid_search_tab_places,
                    shortLabelRes = ViewerHostR.string.shell_subview_search_places_short,
                    code = "02",
                ),
                SubViewEntry(
                    id = "land_sales",
                    labelRes = ViewerHostR.string.enum_grid_search_tab_land_sales,
                    shortLabelRes = ViewerHostR.string.shell_subview_land_short,
                    code = "03",
                ),
                SubViewEntry(
                    id = "events",
                    labelRes = ViewerHostR.string.enum_grid_search_tab_events,
                    shortLabelRes = ViewerHostR.string.shell_subview_search_events_short,
                    code = "04",
                ),
                SubViewEntry(
                    id = "groups",
                    labelRes = ViewerHostR.string.social_chat_groups,
                    shortLabelRes = ViewerHostR.string.shell_subview_groups_short,
                    code = "05",
                ),
                SubViewEntry(
                    id = "people",
                    labelRes = ViewerHostR.string.enum_grid_search_tab_people,
                    shortLabelRes = ViewerHostR.string.shell_subview_search_people_short,
                    code = "06",
                ),
                SubViewEntry(
                    id = "classifieds",
                    labelRes = ViewerHostR.string.enum_grid_search_tab_classifieds,
                    shortLabelRes = ViewerHostR.string.shell_subview_search_classifieds_short,
                    code = "07",
                ),
            ),
            SCREEN_BUILD to listOf(
                SubViewEntry(
                    id = "create",
                    labelRes = ViewerHostR.string.enum_build_studio_tab_create,
                    shortLabelRes = ViewerHostR.string.shell_subview_build_create_short,
                    code = "01",
                ),
                SubViewEntry(
                    id = "object",
                    labelRes = ViewerHostR.string.enum_mute_type_object,
                    shortLabelRes = ViewerHostR.string.shell_subview_objects_short,
                    code = "02",
                ),
                SubViewEntry(
                    id = "permissions",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_BUILD_STUDIO_TAB_PERMISSIONS),
                    shortLabelRes = ViewerHostR.string.shell_subview_build_perms_short,
                    code = "03",
                ),
                SubViewEntry(
                    id = "shape",
                    labelRes = ViewerHostR.string.enum_build_studio_tab_shape,
                    shortLabelRes = ViewerHostR.string.shell_subview_build_shape_short,
                    code = "04",
                ),
                SubViewEntry(
                    id = "texture",
                    labelRes = ViewerHostR.string.enum_build_studio_tab_texture,
                    shortLabelRes = ViewerHostR.string.shell_subview_build_texture_short,
                    code = "05",
                ),
                SubViewEntry(
                    id = "contents",
                    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_BUILD_STUDIO_TAB_CONTENTS),
                    shortLabelRes = ViewerHostR.string.shell_subview_build_contents_short,
                    code = "06",
                ),
                SubViewEntry(
                    id = "features",
                    labelRes = ViewerHostR.string.enum_build_studio_tab_features,
                    shortLabelRes = ViewerHostR.string.shell_subview_build_features_short,
                    code = "07",
                ),
                SubViewEntry(
                    id = "align",
                    labelRes = ViewerHostR.string.enum_build_studio_tab_align,
                    shortLabelRes = ViewerHostR.string.shell_subview_build_align_short,
                    code = "08",
                ),
                SubViewEntry(
                    id = "array",
                    labelRes = ViewerHostR.string.enum_build_studio_tab_array,
                    shortLabelRes = ViewerHostR.string.shell_subview_build_array_short,
                    code = "09",
                ),
            ),
            SCREEN_CALENDAR to listOf(
                SubViewEntry(
                    id = "events",
                    labelRes = ViewerHostR.string.calendar_tab_events,
                    shortLabelRes = ViewerHostR.string.calendar_tab_events,
                    code = "01",
                ),
                SubViewEntry(
                    id = "watchdog",
                    labelRes = ViewerHostR.string.calendar_tab_land_watchdog,
                    shortLabelRes = ViewerHostR.string.calendar_tab_land_watchdog_short,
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
