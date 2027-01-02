package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.GridLiveInfo
import app.linkpoint.core.login.GridLiveStatusKind
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.mcp.QuickRoutineStatus
import app.linkpoint.core.model.AvatarPickSummary
import app.linkpoint.core.model.AvatarProfile
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.DirPlaceResult
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.FriendRights
import app.linkpoint.core.model.GridSearchState
import app.linkpoint.core.model.GridSearchTab
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.model.TeleportHistoryState
import app.linkpoint.core.net.ErrorRecoveryManager
import app.linkpoint.core.net.TelemetryEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.viewer.LindenLedgerController
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.PaletteDef
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.RenderBackendStatus
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.UUID

/**
 * Central catalog screen entry mapping each of the 23 canonical screens in
 * `linkpoint-design/docs/screen-catalog.json` to its Android composable, required test setup,
 * primary root test tag, primary control tags, and split-host participation metadata.
 */
data class CatalogScreenEntry(
    val id: String,
    val displayName: String,
    val tier: String,
    val composableName: String,
    val primaryRootTag: String,
    val primaryControlTags: List<String> = emptyList(),
    val splitDestination: NavDestination? = null,
    val consolidationNote: String? = null,
    val setup: (TestLinkpointApp) -> Unit = {},
    val content: @Composable (ViewerHost) -> Unit,
)

/**
 * Standard form-factor, posture, and font-scale configurations exercised across all 23 canonical
 * screens in [CatalogFormFactorMatrixComposeRobolectricTest].
 */
data class FormFactorMatrixConfig(
    val name: String,
    val viewportWidthDp: Float,
    val viewportHeightDp: Float,
    val postureKind: DevicePostureKind = DevicePostureKind.FLAT,
    val fontScale: Float = 1.0f,
    val useSplitHost: Boolean = false,
    val useShellChrome: Boolean = false,
    val keypadActive: Boolean = false,
    val sidePaneVisible: Boolean = true,
    val densityProfile: DensityProfile? = null,
    val layoutPack: LayoutPack = LayoutPacks.DEFAULT,
    val palette: PaletteDef = Palettes.ALL.first(),
    val layoutDirection: LayoutDirection = LayoutDirection.Ltr,
    val imeBottomDp: Float = 0f,
    val statusBarTopDp: Float = 0f,
    val navigationBarBottomDp: Float = 0f,
    val displayCutoutTopDp: Float = 0f,
    val displayCutoutStartDp: Float = 0f,
    val displayCutoutEndDp: Float = 0f,
    val checkMidWordWrap: Boolean = viewportWidthDp < 360f || fontScale >= 1.5f,
    val hingeBoundsPx: HingeBoundsPx? = null,
) {
    val activeTopInsetDp: Float
        get() = maxOf(statusBarTopDp, displayCutoutTopDp)

    val activeBottomInsetDp: Float
        get() = maxOf(navigationBarBottomDp, imeBottomDp)

    val hasDispatchedWindowInsets: Boolean
        get() = imeBottomDp > 0f ||
            statusBarTopDp > 0f ||
            navigationBarBottomDp > 0f ||
            displayCutoutTopDp > 0f ||
            displayCutoutStartDp > 0f ||
            displayCutoutEndDp > 0f
}

/**
 * Central registry of all 23 canonical screens synced from `linkpoint-design/docs/screen-catalog.json`
 * along with shared fixture helpers, realistic [WindowPostureState] builders, and layout invariant
 * assertions reused across the form-factor matrix test suite.
 */
object CatalogScreenRegistry {

    const val HOST_ROOT_TAG_PREFIX = "catalog_matrix_screen_root_"
    const val TABLETOP_TOP_PANE_TAG = "catalog_tabletop_top_pane"
    const val TABLETOP_BOTTOM_PANE_TAG = "catalog_tabletop_bottom_pane"

    private const val FIXTURE_BASE_EPOCH_MS = 1_700_000_000_000L
    private val FIXTURE_SELF_ID: UUID = UUID.fromString("11111111-2222-3333-4444-555555555555")
    private val FIXTURE_PEER_ELENA_ID: UUID = UUID.fromString("22222222-3333-4444-5555-666666666666")
    private val FIXTURE_PEER_MARCUS_ID: UUID = UUID.fromString("33333333-4444-5555-6666-777777777777")
    private val FIXTURE_PEER_SORA_ID: UUID = UUID.fromString("44444444-5555-6666-7777-888888888888")
    private val FIXTURE_GROUP_BUILDERS_ID: UUID = UUID.fromString("55555555-6666-7777-8888-999999999999")
    private val FIXTURE_GROUP_EXPLORERS_ID: UUID = UUID.fromString("66666666-7777-8888-9999-aaaaaaaaaaaa")
    private val FIXTURE_INV_ROOT_ID: UUID = UUID.fromString("77777777-0000-0000-0000-000000000001")
    private val FIXTURE_INV_CURRENT_OUTFIT_ID: UUID = UUID.fromString("77777777-0000-0000-0000-000000000002")
    private val FIXTURE_INV_MY_OUTFITS_ID: UUID = UUID.fromString("77777777-0000-0000-0000-000000000003")
    private val FIXTURE_INV_OUTFIT_CASUAL_ID: UUID = UUID.fromString("77777777-0000-0000-0000-000000000004")
    private val FIXTURE_INV_OUTFIT_EXPLORER_ID: UUID = UUID.fromString("77777777-0000-0000-0000-000000000005")
    private val FIXTURE_INV_LANDMARKS_ID: UUID = UUID.fromString("77777777-0000-0000-0000-000000000006")
    private val FIXTURE_INV_NOTECARDS_ID: UUID = UUID.fromString("77777777-0000-0000-0000-000000000007")
    private val FIXTURE_INV_OBJECTS_ID: UUID = UUID.fromString("77777777-0000-0000-0000-000000000008")
    private val FIXTURE_INV_LIBRARY_ROOT_ID: UUID = UUID.fromString("77777777-0000-0000-0000-000000000009")
    private val FIXTURE_INV_LIBRARY_CLOTHING_ID: UUID = UUID.fromString("77777777-0000-0000-0000-00000000000a")
    private val FIXTURE_INV_INITIAL_OUTFITS_ID: UUID = UUID.fromString("77777777-0000-0000-0000-00000000000b")
    private val FIXTURE_INV_STARTER_CLASSIC_ID: UUID = UUID.fromString("77777777-0000-0000-0000-00000000000c")
    private val FIXTURE_INV_STARTER_VAMP_ID: UUID = UUID.fromString("77777777-0000-0000-0000-00000000000d")
    private val FIXTURE_PICK_ID: UUID = UUID.fromString("88888888-1111-2222-3333-444444444444")

    private val FIXTURE_PROFILE = AvatarProfile(
        id = FIXTURE_SELF_ID,
        about = "Exploring open-grid regions, building courtyard pavilions, and testing mobile viewer layouts.",
        bornOn = "04/12/2018",
        partnerId = null,
        profileUrl = "https://example.org/linkpoint",
        flags = 0L,
    )

    private val FIXTURE_PICKS = listOf(
        AvatarPickSummary(
            pickId = FIXTURE_PICK_ID,
            name = "Ahern Courtyard Pavilion",
        ),
    )

    val ENTRIES: List<CatalogScreenEntry> = listOf(
        CatalogScreenEntry(
            id = "chat",
            displayName = "Chat",
            tier = "core",
            composableName = "ChatScreen",
            primaryRootTag = "chat_composer_bar",
            primaryControlTags = listOf("chat_composer_input", "chat_composer_send"),
            splitDestination = NavDestination.CHAT,
            setup = { app ->
                seedConnectedSessionBaseline(app)
                seedChatFixture(app)
                app.host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")
            },
            content = { host -> ChatScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "friends",
            displayName = "Friends",
            tier = "core",
            composableName = "FriendsScreen",
            primaryRootTag = "friends_search_input",
            primaryControlTags = listOf("friends_add_friend_button"),
            splitDestination = NavDestination.FRIENDS,
            setup = { app ->
                seedConnectedSessionBaseline(app)
                seedFriendsFixture(app)
            },
            content = { host -> FriendsScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "radar",
            displayName = "Radar",
            tier = "core",
            composableName = "RadarScreen",
            primaryRootTag = "radar_search_input",
            primaryControlTags = listOf("radar_filter_toggle"),
            splitDestination = NavDestination.RADAR,
            setup = { app ->
                seedConnectedSessionBaseline(app)
                seedNearbyFixture(app)
                app.host.subViews.select(ScreenSubViewRegistry.SCREEN_RADAR, "avatar")
            },
            content = { host -> RadarScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "map",
            displayName = "World Map",
            tier = "core",
            composableName = "MapScreen",
            primaryRootTag = "map_controls_button",
            splitDestination = NavDestination.MAP,
            setup = { app ->
                seedConnectedSessionBaseline(app)
                seedNearbyFixture(app)
            },
            content = { host -> MapScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "world",
            displayName = "3D World",
            tier = "core",
            composableName = "WorldScreenHudTestHost",
            primaryRootTag = "world_screen_hud_root",
            primaryControlTags = listOf("world_surface_view"),
            splitDestination = null,
            consolidationNote = "Maps 3D World (WorldScreen) to WorldScreenHudTestHost backed by FakeWorldRenderEngine so Robolectric verifies real WorldScreen HUD and chrome without native GPU or Filament surfaces.",
            setup = { app ->
                seedConnectedSessionBaseline(app)
                seedNearbyFixture(app)
                seedChatFixture(app)
            },
            content = { host ->
                val selection = remember {
                    FakeWorldRenderEngine() to RenderBackendStatus()
                }
                WorldScreenHudTestHost(
                    host = host,
                    selection = selection,
                )
            },
        ),
        CatalogScreenEntry(
            id = "inventory",
            displayName = "Inventory",
            tier = "secondary",
            composableName = "InventoryScreen",
            primaryRootTag = "inventory_screen_content",
            splitDestination = NavDestination.INVENTORY,
            setup = { app ->
                seedConnectedSessionBaseline(app)
                seedInventoryAndOutfitsFixture(app)
            },
            content = { host -> InventoryScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "profile",
            displayName = "Profile",
            tier = "secondary",
            composableName = "ProfileScreen",
            primaryRootTag = "profile_screen",
            splitDestination = NavDestination.MORE,
            setup = { app ->
                seedConnectedSessionBaseline(app)
                app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PROFILE, "2nd_life")
            },
            content = { host ->
                ProfileScreen(
                    host = host,
                    selfIdOverride = FIXTURE_SELF_ID,
                    loadProfile = { FIXTURE_PROFILE },
                    loadPicks = { FIXTURE_PICKS },
                )
            },
        ),
        CatalogScreenEntry(
            id = "groups",
            displayName = "Groups",
            tier = "secondary",
            composableName = "GroupsScreen",
            primaryRootTag = "groups_screen",
            splitDestination = NavDestination.MORE,
            setup = { app ->
                seedConnectedSessionBaseline(app)
                seedGroupsFixture(app)
            },
            content = { host -> GroupsScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "notices",
            displayName = "Notices",
            tier = "secondary",
            composableName = "NoticesScreen",
            primaryRootTag = "notices_screen",
            splitDestination = NavDestination.MORE,
            setup = { app ->
                seedConnectedSessionBaseline(app)
                seedGroupsFixture(app)
                seedNoticesFixture(app)
            },
            content = { host -> NoticesScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "teleport",
            displayName = "Places",
            tier = "secondary",
            composableName = "PlacesDrawer",
            primaryRootTag = "places_drawer",
            primaryControlTags = listOf("places_tab_strip"),
            splitDestination = NavDestination.MORE,
            setup = { app ->
                seedConnectedSessionBaseline(app)
                seedInventoryAndOutfitsFixture(app)
                seedPlacesFixture(app)
            },
            content = { host ->
                PlacesDrawer(
                    host = host,
                    onDismiss = {},
                    embeddedInSheet = true,
                )
            },
        ),
        CatalogScreenEntry(
            id = "outfits",
            displayName = "Outfits",
            tier = "secondary",
            composableName = "OutfitsAppearanceScreen",
            primaryRootTag = "outfits_screen_content",
            splitDestination = NavDestination.OUTFITS,
            setup = { app ->
                seedConnectedSessionBaseline(app)
                seedInventoryAndOutfitsFixture(app)
                app.host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "starters")
            },
            content = { host -> OutfitsAppearanceScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "objects",
            displayName = "Objects",
            tier = "secondary",
            composableName = "RadarScreen",
            primaryRootTag = "radar_search_input",
            primaryControlTags = listOf("radar_filter_toggle"),
            splitDestination = NavDestination.OBJECTS,
            consolidationNote = "Consolidated ObjectsScreen into RadarScreen (object mode) and AreaSearchPanel per MoreNavigationAndConsolidationTest.",
            setup = { app ->
                seedConnectedSessionBaseline(app)
                seedNearbyFixture(app)
                app.host.subViews.select(ScreenSubViewRegistry.SCREEN_RADAR, "object")
            },
            content = { host -> RadarScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "parcel",
            displayName = "Parcel",
            tier = "secondary",
            composableName = "ParcelAdminScreen",
            primaryRootTag = "parcel_admin_screen",
            splitDestination = NavDestination.PARCEL,
            setup = { app ->
                seedConnectedSessionBaseline(app)
                seedParcelFixture(app)
            },
            content = { host -> ParcelAdminScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "transactions",
            displayName = "Transactions",
            tier = "secondary",
            composableName = "TransactionsScreen",
            primaryRootTag = "transactions_screen_content",
            splitDestination = NavDestination.TRANSACTIONS,
            setup = { app ->
                seedConnectedSessionBaseline(app)
                seedTransactionsFixture(app)
            },
            content = { host -> TransactionsScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "mute_list",
            displayName = "Mute List",
            tier = "secondary",
            composableName = "BlockedListScreen",
            primaryRootTag = "blocked_list_screen_content",
            splitDestination = NavDestination.MUTE_LIST,
            setup = { app ->
                seedConnectedSessionBaseline(app)
                seedMuteListFixture(app)
            },
            content = { host -> BlockedListScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "settings",
            displayName = "Settings",
            tier = "secondary",
            composableName = "SettingsScreen",
            primaryRootTag = "settings_screen_content",
            splitDestination = NavDestination.MORE,
            setup = { app -> seedConnectedSessionBaseline(app) },
            content = { host -> SettingsScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "cache",
            displayName = "Cache",
            tier = "secondary",
            composableName = "CacheScreen",
            primaryRootTag = "cache_screen",
            splitDestination = NavDestination.MORE,
            setup = { app -> seedConnectedSessionBaseline(app) },
            content = { host -> CacheScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "diagnostics",
            displayName = "Diagnostics",
            tier = "tooling",
            composableName = "DiagnosticsScreen",
            primaryRootTag = "diagnostics_bug_list",
            splitDestination = NavDestination.MORE,
            setup = { app -> seedConnectedSessionBaseline(app) },
            content = { host -> DiagnosticsScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "offline_grid",
            displayName = "Offline Grid",
            tier = "tooling",
            composableName = "OfflineGridScreen",
            primaryRootTag = "offline_grid_screen",
            splitDestination = NavDestination.MORE,
            setup = { app -> seedConnectedSessionBaseline(app) },
            content = { host -> OfflineGridScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "grid_console",
            displayName = "Grid Console",
            tier = "tooling",
            composableName = "GridConsoleScreen",
            primaryRootTag = "grid_console_screen",
            splitDestination = NavDestination.MORE,
            setup = { app ->
                seedConnectedSessionBaseline(app)
                seedGridConsoleFixture(app)
            },
            content = { host -> GridConsoleScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "login",
            displayName = "Login",
            tier = "secondary",
            composableName = "LoginScreen",
            primaryRootTag = "login_scroll_container",
            primaryControlTags = listOf("login_name_input", "login_grid_selector"),
            splitDestination = null,
            setup = { app ->
                if (app.host.worldSession.value != null) {
                    app.host.leaveWorld()
                }
                seedOfflineGridLiveInfo(app)
                setSessionFlow(app.host.session, "_state", ConnectionState.DISCONNECTED)
            },
            content = { host -> LoginScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "search",
            displayName = "Search",
            tier = "secondary",
            composableName = "GridSearchScreen",
            primaryRootTag = "grid_search_input",
            primaryControlTags = listOf("grid_search_submit"),
            splitDestination = NavDestination.MORE,
            setup = { app ->
                seedConnectedSessionBaseline(app)
                seedGridSearchFixture(app)
                app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "places")
            },
            content = { host -> GridSearchScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "more",
            displayName = "More",
            tier = "core",
            composableName = "MoreScreen",
            primaryRootTag = "more_menu_list",
            splitDestination = NavDestination.MORE,
            setup = { app -> seedConnectedSessionBaseline(app) },
            content = { host -> MoreScreen(host = host) },
        ),
    )

    val BY_ID: Map<String, CatalogScreenEntry> = ENTRIES.associateBy { it.id }

    /**
     * All 23 Android-only screens (`androidUnmodeledScreens` in `screen-catalog.json`):
     * 14 [MoreScreen] routes outside the 23 canonical screens plus 7 standalone UI screens.
     */
    val EXTENDED_ENTRIES: List<CatalogScreenEntry> = listOf(
        CatalogScreenEntry(
            id = "gestures",
            displayName = "Gestures",
            tier = "android_only",
            composableName = "GesturesScreen",
            primaryRootTag = "gestures_screen",
            splitDestination = NavDestination.MORE,
            setup = { app ->
                seedConnectedSessionBaseline(app)
                seedInventoryAndOutfitsFixture(app)
            },
            content = { host -> GesturesScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "asset_upload",
            displayName = "Asset Upload",
            tier = "android_only",
            composableName = "AssetUploadScreen",
            primaryRootTag = "asset_upload_screen",
            splitDestination = NavDestination.MORE,
            setup = { app ->
                seedConnectedSessionBaseline(app)
                seedInventoryAndOutfitsFixture(app)
            },
            content = { host -> AssetUploadScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "controls",
            displayName = "Controls",
            tier = "android_only",
            composableName = "ControlsSettingsScreen",
            primaryRootTag = "controls_tab_all",
            splitDestination = NavDestination.MORE,
            setup = { app -> seedConnectedSessionBaseline(app) },
            content = { host -> ControlsSettingsScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "destinations",
            displayName = "Destinations",
            tier = "android_only",
            composableName = "PlacesDrawer",
            primaryRootTag = "places_drawer",
            primaryControlTags = listOf("places_tab_strip"),
            splitDestination = NavDestination.MORE,
            consolidationNote = "MoreScreen.DESTINATIONS opens PlacesDrawer on PlacesTab.DESTINATIONS.",
            setup = { app ->
                seedConnectedSessionBaseline(app)
                seedInventoryAndOutfitsFixture(app)
                seedPlacesFixture(app)
                app.host.placesDrawerTab.value = PlacesTab.DESTINATIONS
            },
            content = { host ->
                PlacesDrawer(
                    host = host,
                    onDismiss = {},
                    embeddedInSheet = true,
                )
            },
        ),
        CatalogScreenEntry(
            id = "sound",
            displayName = "Sound",
            tier = "android_only",
            composableName = "SoundScreen",
            primaryRootTag = "sound_mixer_list",
            splitDestination = NavDestination.MORE,
            setup = { app -> seedConnectedSessionBaseline(app) },
            content = { host -> SoundScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "performance_deck",
            displayName = "Performance Deck",
            tier = "android_only",
            composableName = "PerformanceDeckScreen",
            primaryRootTag = "performance_deck_screen",
            splitDestination = NavDestination.MORE,
            setup = { app -> seedConnectedSessionBaseline(app) },
            content = { host -> PerformanceDeckScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "asset_blacklist",
            displayName = "Asset Blacklist",
            tier = "android_only",
            composableName = "AssetBlacklistScreen",
            primaryRootTag = "asset_blacklist_screen",
            splitDestination = NavDestination.MORE,
            setup = { app -> seedConnectedSessionBaseline(app) },
            content = { host -> AssetBlacklistScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "calendar",
            displayName = "Calendar",
            tier = "android_only",
            composableName = "CalendarScreen",
            primaryRootTag = "calendar_screen_content",
            splitDestination = NavDestination.MORE,
            setup = { app -> seedConnectedSessionBaseline(app) },
            content = { host ->
                CalendarScreen(
                    host = host,
                    clock = { FIXTURE_BASE_EPOCH_MS },
                )
            },
        ),
        CatalogScreenEntry(
            id = "report_abuse",
            displayName = "Report Abuse",
            tier = "android_only",
            composableName = "ReportAbuseMoreRoute",
            primaryRootTag = "report_abuse_screen_content",
            splitDestination = NavDestination.MORE,
            setup = { app -> seedConnectedSessionBaseline(app) },
            content = { host -> ReportAbuseMoreRoute(host = host) },
        ),
        CatalogScreenEntry(
            id = "mcp_agent",
            displayName = "MCP Agent",
            tier = "android_only",
            composableName = "McpControlCenterScreen",
            primaryRootTag = "mcp_control_center_list",
            splitDestination = NavDestination.MORE,
            setup = { app -> seedConnectedSessionBaseline(app) },
            content = { host -> McpControlCenterScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "help_grid_status",
            displayName = "Help & Grid Status",
            tier = "android_only",
            composableName = "HelpAndGridStatusScreen",
            primaryRootTag = "help_grid_status_screen",
            splitDestination = NavDestination.MORE,
            setup = { app -> seedConnectedSessionBaseline(app) },
            content = { host ->
                HelpAndGridStatusScreen(
                    host = host,
                    onOpenDiagnostics = {},
                )
            },
        ),
        CatalogScreenEntry(
            id = "developer_settings",
            displayName = "Developer Settings",
            tier = "android_only",
            composableName = "DeveloperSettingsScreen",
            primaryRootTag = "developer_settings_screen",
            splitDestination = NavDestination.MORE,
            setup = { app -> seedConnectedSessionBaseline(app) },
            content = { host -> DeveloperSettingsScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "my_land",
            displayName = "My Land",
            tier = "android_only",
            composableName = "MyLandScreen",
            primaryRootTag = "my_land_screen_content",
            splitDestination = NavDestination.MORE,
            setup = { app ->
                seedConnectedSessionBaseline(app)
                seedParcelFixture(app)
            },
            content = { host -> MyLandScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "avatar_render_settings",
            displayName = "Avatar Render Settings",
            tier = "android_only",
            composableName = "AvatarRenderSettingsScreen",
            primaryRootTag = "avatar_render_settings_screen",
            splitDestination = NavDestination.MORE,
            setup = { app ->
                seedConnectedSessionBaseline(app)
                seedFriendsFixture(app)
            },
            content = { host -> AvatarRenderSettingsScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "experiences",
            displayName = "Experiences",
            tier = "android_only",
            composableName = "ExperiencesScreen",
            primaryRootTag = "experiences_screen",
            splitDestination = NavDestination.MORE,
            setup = { app -> seedConnectedSessionBaseline(app) },
            content = { host -> ExperiencesScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "planet",
            displayName = "My World",
            tier = "android_only",
            composableName = "PlanetScreen",
            primaryRootTag = "planet_surface",
            splitDestination = null,
            setup = { app ->
                seedConnectedSessionBaseline(app)
                app.host.enterWorld(Grid.MY_WORLD, "Explorer")
            },
            content = { host ->
                val session = remember(host) {
                    host.worldSession.value ?: error("Planet fixture missing worldSession")
                }
                PlanetScreen(
                    host = host,
                    session = session,
                    isInPip = false,
                )
            },
        ),
        CatalogScreenEntry(
            id = "contacts",
            displayName = "Contacts",
            tier = "android_only",
            composableName = "ContactsScreen",
            primaryRootTag = "contacts_screen_content",
            splitDestination = NavDestination.FRIENDS,
            setup = { app ->
                seedConnectedSessionBaseline(app)
                seedFriendsFixture(app)
                seedGroupsFixture(app)
                seedMuteListFixture(app)
            },
            content = { host ->
                ContactsScreen(
                    host = host,
                    showSubViewFilterBar = true,
                )
            },
        ),
        CatalogScreenEntry(
            id = "routines_and_rules",
            displayName = "Routines & Rules",
            tier = "android_only",
            composableName = "RoutinesAndRulesContent",
            primaryRootTag = "routines_rules_screen",
            splitDestination = NavDestination.MORE,
            setup = { app -> seedConnectedSessionBaseline(app) },
            content = {
                RoutinesAndRulesContent(
                    allRoutines = BuiltInRoutines.ALL,
                    customRoutines = emptyList(),
                    rules = emptyList(),
                    availableAoSetNames = emptyList(),
                    routineStatus = QuickRoutineStatus.Idle,
                    killSwitchEngaged = false,
                    bannerState = null,
                    onBack = {},
                    onRunRoutine = {},
                    onStopRoutine = {},
                    onSaveRoutine = {},
                    onDeleteRoutine = {},
                    onMoveCustomRoutine = { _, _ -> },
                    onSaveRule = {},
                    onToggleRule = { _, _ -> },
                    onDeleteRule = {},
                    onUndoBanner = {},
                    onDismissBanner = {},
                )
            },
        ),
        CatalogScreenEntry(
            id = "auto_replace_settings",
            displayName = "Auto-Replace Settings",
            tier = "android_only",
            composableName = "AutoReplaceSettingsScreen",
            primaryRootTag = "auto_replace_settings_screen",
            splitDestination = NavDestination.MORE,
            setup = { app -> seedConnectedSessionBaseline(app) },
            content = { host ->
                AutoReplaceSettingsScreen(
                    host = host,
                    onBack = {},
                )
            },
        ),
        CatalogScreenEntry(
            id = "offline_build_studio",
            displayName = "Offline Build Studio",
            tier = "android_only",
            composableName = "OfflineBuildStudioScreen",
            primaryRootTag = "offline_build_studio_screen",
            splitDestination = null,
            setup = { app -> seedConnectedSessionBaseline(app) },
            content = { host ->
                val studioState = remember { OfflineBuildStudioState() }
                OfflineBuildStudioScreen(
                    modifier = Modifier.testTag("offline_build_studio_screen"),
                    state = studioState,
                    host = host,
                )
            },
        ),
        CatalogScreenEntry(
            id = "offline_companion_hub",
            displayName = "Offline Companion Hub",
            tier = "android_only",
            composableName = "OfflineCompanionHubScreen",
            primaryRootTag = "offline_hub_screen",
            splitDestination = null,
            setup = { app -> seedConnectedSessionBaseline(app) },
            content = { host ->
                OfflineCompanionHubScreen(
                    host = host,
                    currentGridKey = "agni",
                    currentResidentName = "Aria Linkpoint",
                    onConnectAndTeleport = { _, _ -> },
                )
            },
        ),
        CatalogScreenEntry(
            id = "recent_people",
            displayName = "Recent People",
            tier = "android_only",
            composableName = "RecentPeopleScreen",
            primaryRootTag = "recent_people_screen",
            splitDestination = NavDestination.FRIENDS,
            setup = { app ->
                seedConnectedSessionBaseline(app)
                seedFriendsFixture(app)
                seedNearbyFixture(app)
                seedChatFixture(app)
            },
            content = { host -> RecentPeopleScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "debug_settings",
            displayName = "Debug Settings",
            tier = "android_only",
            composableName = "DebugSettingsScreen",
            primaryRootTag = "debug_settings_screen",
            primaryControlTags = listOf("debug_settings_search_input"),
            splitDestination = NavDestination.MORE,
            setup = { app -> seedConnectedSessionBaseline(app) },
            content = { host -> DebugSettingsScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "evidence_locker",
            displayName = "Evidence Locker",
            tier = "android_only",
            composableName = "IncidentEvidenceLockerSheet",
            primaryRootTag = "incident_evidence_locker_sheet",
            splitDestination = NavDestination.MORE,
            setup = { app -> seedConnectedSessionBaseline(app) },
            content = { host ->
                IncidentEvidenceLockerSheetBody(
                    store = host.incidentEvidenceLockerStore,
                    accountScope = "agni:catalog-fixture",
                    initialSelectedId = null,
                    isSubmitting = false,
                    errorMessage = null,
                    onClearError = {},
                    onCreateNewDraft = { null },
                    onSubmitDossier = {},
                    onClose = {},
                    modifier = Modifier.fillMaxSize(),
                )
            },
        ),
    )

    val EXTENDED_BY_ID: Map<String, CatalogScreenEntry> = EXTENDED_ENTRIES.associateBy { it.id }

    /**
     * Supplemental route-state entries exercised across form-factor matrices (including tablet
     * single-pane and `LayoutPacks.PRESS` runs) to cover selected-group [GroupDetailView] and
     * [ResponsiveScreenContainer]-wrapped [AreaSearchPanel] routes (`Root.kt` / `MoreScreens.kt`).
     */
    val TABLET_ROUTE_ENTRIES: List<CatalogScreenEntry> = listOf(
        CatalogScreenEntry(
            id = "group_detail",
            displayName = "Group Detail",
            tier = "route_state",
            composableName = "GroupDetailView",
            primaryRootTag = "group_detail_view",
            primaryControlTags = listOf("group_share_pass_btn"),
            splitDestination = NavDestination.MORE,
            consolidationNote = "Exercises GroupsScreen with a selected group so GroupDetailView is covered across tablet single-pane and Press matrices.",
            setup = { app ->
                seedConnectedSessionBaseline(app)
                seedGroupsFixture(app)
            },
            content = { host ->
                GroupsScreen(
                    host = host,
                    initialSelectedGroupId = FIXTURE_GROUP_BUILDERS_ID,
                )
            },
        ),
        CatalogScreenEntry(
            id = "area_search_wrapped",
            displayName = "Area Search (Wrapped)",
            tier = "route_state",
            composableName = "AreaSearchPanel",
            primaryRootTag = "area_search_panel",
            primaryControlTags = listOf("area_search_input"),
            splitDestination = NavDestination.OBJECTS,
            consolidationNote = "Exercises ResponsiveScreenContainer-wrapped AreaSearchPanel matching Root.kt (NavDestination.OBJECTS) and MoreScreens.kt (MoreScreen.AREA_SEARCH).",
            setup = { app ->
                seedConnectedSessionBaseline(app)
                seedNearbyFixture(app)
                app.host.subViews.select(ScreenSubViewRegistry.SCREEN_OBJECTS, "nearby")
            },
            content = { host ->
                val densityTokens = LocalLinkpointLook.current.densityTokens
                val hasShellOverlayBottom = LocalShellOverlayInsets.current.calculateBottomPadding() > 0.dp
                ResponsiveScreenContainer(
                    contentPadding = if (hasShellOverlayBottom) {
                        PaddingValues(
                            start = densityTokens.screenPadding,
                            top = densityTokens.screenPadding,
                            end = densityTokens.screenPadding,
                        )
                    } else {
                        densityTokens.screenContentPadding
                    },
                ) {
                    AreaSearchPanel(host = host)
                }
            },
        ),
    )

    /**
     * The 46 catalog screens (23 canonical + 23 Android-only) backed by committed Roborazzi
     * golden PNGs.
     */
    val CATALOG_ENTRIES: List<CatalogScreenEntry> = ENTRIES + EXTENDED_ENTRIES

    /**
     * All 48 matrix entries (23 canonical + 23 extended + 2 supplemental route-state entries).
     */
    val ALL_ENTRIES: List<CatalogScreenEntry> = CATALOG_ENTRIES + TABLET_ROUTE_ENTRIES

    val ALL_BY_ID: Map<String, CatalogScreenEntry> = ALL_ENTRIES.associateBy { it.id }

    @Suppress("UNCHECKED_CAST")
    fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    fun setSessionSelfId(session: ViewerSession, selfId: UUID) {
        val field = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        field.isAccessible = true
        field.set(session, selfId)
    }

    private fun seedOfflineGridLiveInfo(app: TestLinkpointApp) {
        app.host.gridLiveInfoFetcherOverride = { grid ->
            GridLiveInfo(
                gridName = grid.label,
                statusIndicator = "none",
                statusDescription = "All Systems Operational",
                statusKind = GridLiveStatusKind.SERVER,
            )
        }
    }

    /**
     * Resets transient per-screen session fixture flows (such as unread group notices and
     * notifications seeded for the `notices` screen) so earlier catalog entries never leak badge
     * counts or list state into subsequent screen captures sharing the same [TestLinkpointApp].
     */
    fun resetTransientSessionFixtures(app: TestLinkpointApp) {
        val session = app.host.session
        setSessionFlow(session, "_groupNotices", emptyList<GroupNotice>())
        setSessionFlow(session, "_notifications", emptyList<NotificationRecord>())
        setSessionFlow(session, "_chat", emptyList<ChatEntry>())
        setSessionFlow(session, "_friends", emptyList<Friend>())
        setSessionFlow(session, "_nearby", emptyList<NearbyAvatar>())
        setSessionFlow(session, "_groups", emptyList<GroupInfo>())
        setSessionFlow(session, "_favoriteLandmarks", emptyList<InventoryItem>())
        setSessionFlow(session, "_allLandmarks", emptyList<InventoryItem>())
        setSessionFlow(session, "_teleportHistory", TeleportHistoryState())
        setSessionFlow(session, "_muteList", emptyList<MuteEntry>())
    }

    fun seedConnectedSessionBaseline(app: TestLinkpointApp) {
        if (app.host.worldSession.value != null) {
            app.host.leaveWorld()
        }
        seedOfflineGridLiveInfo(app)
        val session = app.host.session
        setSessionSelfId(session, FIXTURE_SELF_ID)
        setSessionFlow(session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(session, "_balance", 1250)
        setSessionFlow(session, "_agentPosition", Vec3(128f, 128f, 25f))
        setSessionFlow(
            session,
            "_knownNames",
            mapOf(
                FIXTURE_SELF_ID to "Aria Linkpoint",
                FIXTURE_PEER_ELENA_ID to "Elena Vance",
                FIXTURE_PEER_MARCUS_ID to "Marcus Thorne",
                FIXTURE_PEER_SORA_ID to "Sora Takahashi",
            ),
        )
        seedRegionFixture(app)
    }

    fun seedChatFixture(app: TestLinkpointApp) {
        app.host.setChatLogsEnabled(false)
        setSessionFlow(
            app.host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 1L,
                    kind = ChatKind.LOCAL,
                    fromId = FIXTURE_PEER_ELENA_ID,
                    fromName = "Elena Vance",
                    text = "Welcome to Ahern Courtyard. Meet near the central fountain.",
                    timestampMs = FIXTURE_BASE_EPOCH_MS,
                ),
                ChatEntry(
                    id = 2L,
                    kind = ChatKind.LOCAL,
                    fromId = FIXTURE_SELF_ID,
                    fromName = "You",
                    text = "On my way with the updated terrain textures.",
                    timestampMs = FIXTURE_BASE_EPOCH_MS + 60_000L,
                    outgoing = true,
                ),
                ChatEntry(
                    id = 3L,
                    kind = ChatKind.LOCAL,
                    fromId = FIXTURE_PEER_MARCUS_ID,
                    fromName = "Marcus Thorne",
                    text = "Landmarks are pinned at secondlife://Ahern/128/128/25",
                    timestampMs = FIXTURE_BASE_EPOCH_MS + 120_000L,
                ),
            ),
        )
    }

    fun seedFriendsFixture(app: TestLinkpointApp) {
        setSessionFlow(
            app.host.session,
            "_friends",
            listOf(
                Friend(
                    id = FIXTURE_PEER_ELENA_ID,
                    name = "Elena Vance",
                    online = true,
                    rightsGiven = FriendRights.ONLINE or FriendRights.MAP,
                    rightsHas = FriendRights.ONLINE or FriendRights.MAP,
                ),
                Friend(
                    id = FIXTURE_PEER_MARCUS_ID,
                    name = "Marcus Thorne",
                    online = true,
                    rightsGiven = FriendRights.ONLINE,
                    rightsHas = FriendRights.ONLINE,
                ),
                Friend(
                    id = FIXTURE_PEER_SORA_ID,
                    name = "Sora Takahashi",
                    online = false,
                    rightsGiven = FriendRights.ONLINE,
                    rightsHas = FriendRights.ONLINE,
                ),
            ),
        )
    }

    fun seedNearbyFixture(app: TestLinkpointApp) {
        setSessionFlow(
            app.host.session,
            "_nearby",
            listOf(
                NearbyAvatar(
                    id = FIXTURE_PEER_ELENA_ID,
                    name = "Elena Vance",
                    x = 134,
                    y = 132,
                    z = 25,
                    distance = 7.2,
                ),
                NearbyAvatar(
                    id = FIXTURE_PEER_MARCUS_ID,
                    name = "Marcus Thorne",
                    x = 148,
                    y = 140,
                    z = 26,
                    distance = 23.4,
                ),
                NearbyAvatar(
                    id = FIXTURE_PEER_SORA_ID,
                    name = "Sora Takahashi",
                    x = 165,
                    y = 110,
                    z = 25,
                    distance = 41.1,
                ),
            ),
        )
    }

    fun seedInventoryAndOutfitsFixture(app: TestLinkpointApp) {
        val rootFolder = InventoryFolder(
            id = FIXTURE_INV_ROOT_ID,
            parentId = null,
            name = "My Inventory",
            typeDefault = 8,
            version = 1,
            descendents = 5,
        )
        val currentOutfitFolder = InventoryFolder(
            id = FIXTURE_INV_CURRENT_OUTFIT_ID,
            parentId = FIXTURE_INV_ROOT_ID,
            name = "Current Outfit",
            typeDefault = 46,
            version = 1,
            descendents = 2,
        )
        val myOutfitsFolder = InventoryFolder(
            id = FIXTURE_INV_MY_OUTFITS_ID,
            parentId = FIXTURE_INV_ROOT_ID,
            name = "My Outfits",
            typeDefault = 48,
            version = 1,
            descendents = 2,
        )
        val casualOutfitFolder = InventoryFolder(
            id = FIXTURE_INV_OUTFIT_CASUAL_ID,
            parentId = FIXTURE_INV_MY_OUTFITS_ID,
            name = "Ahern Casual",
            typeDefault = 47,
            version = 1,
            descendents = 1,
        )
        val explorerOutfitFolder = InventoryFolder(
            id = FIXTURE_INV_OUTFIT_EXPLORER_ID,
            parentId = FIXTURE_INV_MY_OUTFITS_ID,
            name = "Grid Explorer",
            typeDefault = 47,
            version = 1,
            descendents = 1,
        )
        val landmarksFolder = InventoryFolder(
            id = FIXTURE_INV_LANDMARKS_ID,
            parentId = FIXTURE_INV_ROOT_ID,
            name = "Landmarks",
            typeDefault = 3,
            version = 1,
            descendents = 2,
        )
        val notecardsFolder = InventoryFolder(
            id = FIXTURE_INV_NOTECARDS_ID,
            parentId = FIXTURE_INV_ROOT_ID,
            name = "Notecards",
            typeDefault = 7,
            version = 1,
            descendents = 1,
        )
        val objectsFolder = InventoryFolder(
            id = FIXTURE_INV_OBJECTS_ID,
            parentId = FIXTURE_INV_ROOT_ID,
            name = "Objects",
            typeDefault = 6,
            version = 1,
            descendents = 1,
        )
        val libraryRootFolder = InventoryFolder(
            id = FIXTURE_INV_LIBRARY_ROOT_ID,
            parentId = null,
            name = "Library",
            typeDefault = 8,
            version = 1,
            descendents = 1,
        )
        val libraryClothingFolder = InventoryFolder(
            id = FIXTURE_INV_LIBRARY_CLOTHING_ID,
            parentId = FIXTURE_INV_LIBRARY_ROOT_ID,
            name = "Clothing",
            typeDefault = 5,
            version = 1,
            descendents = 1,
        )
        val initialOutfitsFolder = InventoryFolder(
            id = FIXTURE_INV_INITIAL_OUTFITS_ID,
            parentId = FIXTURE_INV_LIBRARY_CLOTHING_ID,
            name = "Initial Outfits",
            typeDefault = -1,
            version = 1,
            descendents = 2,
        )
        val starterClassicFolder = InventoryFolder(
            id = FIXTURE_INV_STARTER_CLASSIC_ID,
            parentId = FIXTURE_INV_INITIAL_OUTFITS_ID,
            name = "Classic Explorer",
            typeDefault = -1,
            version = 1,
            descendents = 1,
        )
        val starterVampFolder = InventoryFolder(
            id = FIXTURE_INV_STARTER_VAMP_ID,
            parentId = FIXTURE_INV_INITIAL_OUTFITS_ID,
            name = "Modern Urban",
            typeDefault = -1,
            version = 1,
            descendents = 1,
        )

        val jacketItem = InventoryItem(
            id = UUID.fromString("77777777-1111-0000-0000-000000000001"),
            parentId = FIXTURE_INV_CURRENT_OUTFIT_ID,
            name = "Canvas Field Jacket",
            assetType = 5,
            invType = 18,
            description = "Everyday explorer jacket",
            assetId = UUID.fromString("77777777-2222-0000-0000-000000000001"),
        )
        val landmarkAhern = InventoryItem(
            id = UUID.fromString("77777777-1111-0000-0000-000000000002"),
            parentId = FIXTURE_INV_LANDMARKS_ID,
            name = "Ahern Welcome Plaza",
            assetType = 3,
            invType = 3,
            description = "Public sandbox hub",
            assetId = UUID.fromString("77777777-2222-0000-0000-000000000002"),
        )
        val landmarkCordova = InventoryItem(
            id = UUID.fromString("77777777-1111-0000-0000-000000000003"),
            parentId = FIXTURE_INV_LANDMARKS_ID,
            name = "Sandbox Cordova Courtyard",
            assetType = 3,
            invType = 3,
            description = "Open building plaza",
            assetId = UUID.fromString("77777777-2222-0000-0000-000000000003"),
        )
        val welcomeNote = InventoryItem(
            id = UUID.fromString("77777777-1111-0000-0000-000000000004"),
            parentId = FIXTURE_INV_NOTECARDS_ID,
            name = "Region Builder Guide",
            assetType = 7,
            invType = 7,
            description = "Parcel rules and tips",
            assetId = UUID.fromString("77777777-2222-0000-0000-000000000004"),
        )
        val lanternObject = InventoryItem(
            id = UUID.fromString("77777777-1111-0000-0000-000000000005"),
            parentId = FIXTURE_INV_OBJECTS_ID,
            name = "Brass Courtyard Lantern",
            assetType = 6,
            invType = 6,
            description = "Low-LI mesh lantern",
            assetId = UUID.fromString("77777777-2222-0000-0000-000000000005"),
        )

        val folders = listOf(
            rootFolder,
            currentOutfitFolder,
            myOutfitsFolder,
            casualOutfitFolder,
            explorerOutfitFolder,
            landmarksFolder,
            notecardsFolder,
            objectsFolder,
            libraryRootFolder,
            libraryClothingFolder,
            initialOutfitsFolder,
            starterClassicFolder,
            starterVampFolder,
        ).associateBy { it.id }

        setSessionFlow(
            app.host.session,
            "_inventory",
            InventoryState(
                rootId = FIXTURE_INV_ROOT_ID,
                libraryRootId = FIXTURE_INV_LIBRARY_ROOT_ID,
                folders = folders,
                items = mapOf(
                    FIXTURE_INV_CURRENT_OUTFIT_ID to listOf(jacketItem),
                    FIXTURE_INV_OUTFIT_CASUAL_ID to listOf(jacketItem.copy(parentId = FIXTURE_INV_OUTFIT_CASUAL_ID)),
                    FIXTURE_INV_OUTFIT_EXPLORER_ID to listOf(jacketItem.copy(parentId = FIXTURE_INV_OUTFIT_EXPLORER_ID)),
                    FIXTURE_INV_LANDMARKS_ID to listOf(landmarkAhern, landmarkCordova),
                    FIXTURE_INV_NOTECARDS_ID to listOf(welcomeNote),
                    FIXTURE_INV_OBJECTS_ID to listOf(lanternObject),
                    FIXTURE_INV_STARTER_CLASSIC_ID to listOf(
                        jacketItem.copy(
                            id = UUID.fromString("77777777-1111-0000-0000-000000000011"),
                            parentId = FIXTURE_INV_STARTER_CLASSIC_ID,
                            name = "Starter Explorer Jacket",
                        ),
                    ),
                    FIXTURE_INV_STARTER_VAMP_ID to listOf(
                        jacketItem.copy(
                            id = UUID.fromString("77777777-1111-0000-0000-000000000012"),
                            parentId = FIXTURE_INV_STARTER_VAMP_ID,
                            name = "Starter Urban Coat",
                        ),
                    ),
                ),
                loaded = folders.keys,
            ),
        )
    }

    fun seedGroupsFixture(app: TestLinkpointApp) {
        setSessionFlow(
            app.host.session,
            "_groups",
            listOf(
                GroupInfo(
                    id = FIXTURE_GROUP_BUILDERS_ID,
                    name = "Linkpoint Builders Guild",
                    acceptNotices = true,
                    contribution = 512,
                ),
                GroupInfo(
                    id = FIXTURE_GROUP_EXPLORERS_ID,
                    name = "OpenGrid Explorers",
                    acceptNotices = true,
                    contribution = 0,
                ),
            ),
        )
    }

    fun seedNoticesFixture(app: TestLinkpointApp) {
        setSessionFlow(
            app.host.session,
            "_groupNotices",
            listOf(
                GroupNotice(
                    id = UUID.fromString("99999999-1111-2222-3333-444444444441"),
                    groupId = FIXTURE_GROUP_BUILDERS_ID,
                    groupName = "Linkpoint Builders Guild",
                    senderName = "Elena Vance",
                    subject = "Weekend Courtyard Showcase",
                    body = "Bring your latest PBR builds to Ahern Courtyard at 18:00 UTC.",
                    timestampMs = FIXTURE_BASE_EPOCH_MS,
                ),
                GroupNotice(
                    id = UUID.fromString("99999999-1111-2222-3333-444444444442"),
                    groupId = FIXTURE_GROUP_EXPLORERS_ID,
                    groupName = "OpenGrid Explorers",
                    senderName = "Marcus Thorne",
                    subject = "New Sailing Route Open",
                    body = "Four connected water regions are now open south of Cordova.",
                    timestampMs = FIXTURE_BASE_EPOCH_MS - 3_600_000L,
                ),
            ),
        )
        setSessionFlow(
            app.host.session,
            "_notifications",
            listOf(
                NotificationRecord(
                    id = "fixture-notice-1",
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.GROUP_NOTICE,
                    title = "Weekend Courtyard Showcase",
                    subtitle = "Linkpoint Builders Guild",
                    body = "Bring your latest PBR builds to Ahern Courtyard at 18:00 UTC.",
                    timestampMs = FIXTURE_BASE_EPOCH_MS,
                ),
                NotificationRecord(
                    id = "fixture-notice-2",
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Region Maintenance Complete",
                    subtitle = "Ahern",
                    body = "Simulator rolling restart completed with zero packet loss.",
                    timestampMs = FIXTURE_BASE_EPOCH_MS - 1_800_000L,
                ),
            ),
        )
    }

    fun seedPlacesFixture(app: TestLinkpointApp) {
        val fav1 = InventoryItem(
            id = UUID.fromString("77777777-1111-0000-0000-000000000002"),
            parentId = FIXTURE_INV_LANDMARKS_ID,
            name = "Ahern Welcome Plaza",
            assetType = 3,
            invType = 3,
            description = "Public sandbox hub",
            assetId = UUID.fromString("77777777-2222-0000-0000-000000000002"),
        )
        val fav2 = InventoryItem(
            id = UUID.fromString("77777777-1111-0000-0000-000000000003"),
            parentId = FIXTURE_INV_LANDMARKS_ID,
            name = "Sandbox Cordova Courtyard",
            assetType = 3,
            invType = 3,
            description = "Open building plaza",
            assetId = UUID.fromString("77777777-2222-0000-0000-000000000003"),
        )
        app.host.placesDrawerTab.value = PlacesTab.FAVORITES
        setSessionFlow(app.host.session, "_favoriteLandmarks", listOf(fav1, fav2))
        setSessionFlow(app.host.session, "_allLandmarks", listOf(fav1, fav2))
        val history = listOf(
            TeleportHistoryEntry(
                regionName = "Ahern",
                regionHandle = MapTiles.regionHandle(1000, 1000),
                x = 128f,
                y = 128f,
                z = 25f,
                timestampMs = FIXTURE_BASE_EPOCH_MS,
            ),
            TeleportHistoryEntry(
                regionName = "Sandbox Cordova",
                regionHandle = MapTiles.regionHandle(1001, 1000),
                x = 140f,
                y = 96f,
                z = 24f,
                timestampMs = FIXTURE_BASE_EPOCH_MS - 900_000L,
            ),
        )
        setSessionFlow(
            app.host.session,
            "_teleportHistory",
            TeleportHistoryState(
                backStack = history,
                recentLocations = history,
            ),
        )
    }

    @Suppress("UNCHECKED_CAST")
    fun seedTransactionsFixture(app: TestLinkpointApp) {
        val entries = listOf(
            PaymentNotice(
                id = 101L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = FIXTURE_PEER_ELENA_ID,
                targetName = "Elena Vance",
                isResident = true,
                amount = 250,
                description = "Mesh lantern commission",
                balanceAfter = 1250,
                timestampMs = FIXTURE_BASE_EPOCH_MS,
            ),
            PaymentNotice(
                id = 102L,
                direction = PaymentDirection.OUTGOING,
                status = PaymentStatus.CONFIRMED,
                targetId = FIXTURE_PEER_MARCUS_ID,
                targetName = "Marcus Thorne",
                isResident = true,
                amount = 75,
                description = "Parcel music stream share",
                balanceAfter = 1000,
                timestampMs = FIXTURE_BASE_EPOCH_MS - 7_200_000L,
            ),
        )
        val field = LindenLedgerController::class.java.getDeclaredField("_ledgerEntries")
        field.isAccessible = true
        (field.get(app.host.lindenLedger) as MutableStateFlow<List<PaymentNotice>>).value = entries
    }

    fun seedMuteListFixture(app: TestLinkpointApp) {
        setSessionFlow(
            app.host.session,
            "_muteList",
            listOf(
                MuteEntry(
                    id = UUID.fromString("bbbbbbbb-1111-2222-3333-444444444441"),
                    name = "Noisy Greeter Bot",
                    type = MuteType.OBJECT,
                ),
                MuteEntry(
                    id = UUID.fromString("bbbbbbbb-1111-2222-3333-444444444442"),
                    name = "Spammer Resident",
                    type = MuteType.AGENT,
                ),
            ),
        )
    }

    @Suppress("UNCHECKED_CAST")
    fun seedGridConsoleFixture(app: TestLinkpointApp) {
        val logs = listOf(
            TelemetryEntry(
                id = "telemetry-1",
                timestamp = "2023-11-14T22:13:20Z",
                category = "SESSION",
                code = "INFO",
                message = "Connected to simulator Ahern (1000, 1000) via UDP circuit",
            ),
            TelemetryEntry(
                id = "telemetry-2",
                timestamp = "2023-11-14T22:13:25Z",
                category = "CAPS",
                code = "WARN",
                message = "EventQueueGet poll retried once after transient 502",
            ),
            TelemetryEntry(
                id = "telemetry-3",
                timestamp = "2023-11-14T22:13:30Z",
                category = "ASSETS",
                code = "INFO",
                message = "Loaded 14 textures and 6 mesh LODs from disk cache",
            ),
        )
        val field = ErrorRecoveryManager::class.java.getDeclaredField("_telemetryLogs")
        field.isAccessible = true
        (field.get(app.host.errorRecoveryManager) as MutableStateFlow<List<TelemetryEntry>>).value = logs
    }

    fun seedGridSearchFixture(app: TestLinkpointApp) {
        setSessionFlow(
            app.host.session,
            "_gridSearch",
            GridSearchState(
                queryId = UUID.fromString("cccccccc-1111-2222-3333-444444444441"),
                tab = GridSearchTab.PLACES,
                query = "Sandbox",
                hasSearched = true,
                places = listOf(
                    DirPlaceResult(
                        parcelId = UUID.fromString("cccccccc-2222-3333-4444-555555555551"),
                        name = "Ahern Welcome Courtyard",
                        forSale = false,
                        auction = false,
                        dwell = 428.5f,
                    ),
                    DirPlaceResult(
                        parcelId = UUID.fromString("cccccccc-2222-3333-4444-555555555552"),
                        name = "Sandbox Cordova Plaza",
                        forSale = false,
                        auction = false,
                        dwell = 215.0f,
                    ),
                ),
            ),
        )
    }

    @Suppress("UNCHECKED_CAST")
    fun seedRegionFixture(app: TestLinkpointApp) {
        val regionField = app.host.session.javaClass.getDeclaredField("_region")
        regionField.isAccessible = true
        (regionField.get(app.host.session) as MutableStateFlow<RegionInfo?>).value = RegionInfo(
            name = "Ahern",
            access = 13,
            handle = MapTiles.regionHandle(1000, 1000),
            waterHeight = 20f,
        )
    }

    @Suppress("UNCHECKED_CAST")
    fun seedParcelFixture(app: TestLinkpointApp) {
        val parcelField = app.host.session.javaClass.getDeclaredField("_parcel")
        parcelField.isAccessible = true
        (parcelField.get(app.host.session) as MutableStateFlow<ParcelInfo?>).value = ParcelInfo(
            localId = 15,
            name = "Matrix Verification Parcel",
            description = "Catalog form-factor matrix test parcel",
            areaSqm = 512,
            ownerId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"),
            musicUrl = "",
            mediaUrl = "",
            totalPrims = 4,
            maxPrims = 120,
        )
    }

    fun buildPostureState(
        kind: DevicePostureKind,
        viewportWidthPx: Int,
        viewportHeightPx: Int,
        hingeThicknessPx: Int,
    ): WindowPostureState = when (kind) {
        DevicePostureKind.FLAT -> WindowPostureState.FLAT

        DevicePostureKind.BOOK -> {
            val midX = viewportWidthPx / 2
            val halfHinge = hingeThicknessPx / 2
            WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(
                    left = midX - halfHinge,
                    top = 0,
                    right = midX + halfHinge,
                    bottom = viewportHeightPx,
                ),
                isSeparating = true,
            )
        }

        DevicePostureKind.TABLETOP -> {
            val midY = viewportHeightPx / 2
            val halfHinge = hingeThicknessPx / 2
            WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(
                    left = 0,
                    top = midY - halfHinge,
                    right = viewportWidthPx,
                    bottom = midY + halfHinge,
                ),
                isSeparating = true,
            )
        }
    }

    @Composable
    fun MatrixScreenHost(
        host: ViewerHost,
        entry: CatalogScreenEntry,
        config: FormFactorMatrixConfig,
        layoutPackOverride: LayoutPack? = null,
        densityProfileOverride: DensityProfile? = null,
    ) {
        val baseDensity = LocalDensity.current
        val effectiveDensity = remember(baseDensity, config.fontScale) {
            Density(density = baseDensity.density, fontScale = config.fontScale)
        }
        val baseLayout = layoutPackOverride ?: config.layoutPack
        val targetDensityProfile = densityProfileOverride ?: config.densityProfile
        val effectiveLayout = remember(baseLayout, targetDensityProfile) {
            if (targetDensityProfile != null && baseLayout.densityProfile != targetDensityProfile) {
                baseLayout.copy(densityProfile = targetDensityProfile)
            } else {
                baseLayout
            }
        }
        val viewportWidthPx = with(effectiveDensity) { config.viewportWidthDp.dp.roundToPx() }
        val viewportHeightPx = with(effectiveDensity) { config.viewportHeightDp.dp.roundToPx() }
        val hingeThicknessPx = with(effectiveDensity) { 20.dp.roundToPx() }
        val posture = remember(
            config.postureKind,
            config.hingeBoundsPx,
            viewportWidthPx,
            viewportHeightPx,
            hingeThicknessPx,
        ) {
            val customHingeBounds = config.hingeBoundsPx
            if (customHingeBounds != null &&
                (config.postureKind == DevicePostureKind.BOOK || config.postureKind == DevicePostureKind.TABLETOP)
            ) {
                WindowPostureState(
                    kind = config.postureKind,
                    hingeBoundsPx = customHingeBounds,
                    isSeparating = true,
                )
            } else {
                buildPostureState(
                    kind = config.postureKind,
                    viewportWidthPx = viewportWidthPx,
                    viewportHeightPx = viewportHeightPx,
                    hingeThicknessPx = hingeThicknessPx,
                )
            }
        }

        val windowLayoutClass = remember(config.viewportWidthDp, config.viewportHeightDp, posture) {
            classifyWindowLayout(
                widthDp = config.viewportWidthDp,
                heightDp = config.viewportHeightDp,
                posture = posture,
            )
        }

        val keypadMode = remember(config.keypadActive) {
            if (config.keypadActive) {
                KeypadModeState(
                    hasNoTouchscreen = true,
                    hasDpadNavigation = true,
                    has12KeyKeyboard = true,
                )
            } else {
                KeypadModeState.INACTIVE
            }
        }

        // Observe system bar, display cutout, and IME insets so Compose's WindowInsetsHolder
        // attaches its OnApplyWindowInsetsListener to hostView before synthetic insets dispatch.
        val _ = WindowInsets.statusBars
        val _ = WindowInsets.navigationBars
        val _ = WindowInsets.displayCutout
        val _ = WindowInsets.ime

        val hostView = LocalView.current
        val statusBarTopPx = with(baseDensity) { config.statusBarTopDp.dp.roundToPx() }
        val navBarBottomPx = with(baseDensity) { config.navigationBarBottomDp.dp.roundToPx() }
        val cutoutTopPx = with(baseDensity) { config.displayCutoutTopDp.dp.roundToPx() }
        val cutoutStartPx = with(baseDensity) { config.displayCutoutStartDp.dp.roundToPx() }
        val cutoutEndPx = with(baseDensity) { config.displayCutoutEndDp.dp.roundToPx() }
        val imeBottomPx = with(baseDensity) { config.imeBottomDp.dp.roundToPx() }
        val hasInsets = config.hasDispatchedWindowInsets
        DisposableEffect(
            hostView,
            statusBarTopPx,
            navBarBottomPx,
            cutoutTopPx,
            cutoutStartPx,
            cutoutEndPx,
            imeBottomPx,
            config.layoutDirection,
        ) {
            if (hasInsets) {
                val insets = buildWindowInsetsCompat(
                    density = baseDensity.density,
                    statusBarTopDp = config.statusBarTopDp,
                    navigationBarBottomDp = config.navigationBarBottomDp,
                    displayCutoutTopDp = config.displayCutoutTopDp,
                    displayCutoutStartDp = config.displayCutoutStartDp,
                    displayCutoutEndDp = config.displayCutoutEndDp,
                    imeBottomDp = config.imeBottomDp,
                    layoutDirection = config.layoutDirection,
                )
                val _ = ViewCompat.dispatchApplyWindowInsets(hostView, insets)
            }
            onDispose {
                if (hasInsets) {
                    val _ = ViewCompat.dispatchApplyWindowInsets(hostView, clearedWindowInsetsCompat())
                }
            }
        }

        CompositionLocalProvider(
            LocalDensity provides effectiveDensity,
            LocalLayoutDirection provides config.layoutDirection,
            LocalWindowPosture provides posture,
            LocalWindowLayoutClass provides windowLayoutClass,
            LocalKeypadMode provides keypadMode,
            LocalSoftKeyRegistry provides if (config.keypadActive) host.softKeyHost else null,
            LocalReduceMotionPreference provides true,
        ) {
            LinkpointTheme(palette = config.palette, layout = effectiveLayout) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("$HOST_ROOT_TAG_PREFIX${entry.id}"),
                ) {
                    val splitDestination = entry.splitDestination
                    val isWorldEntry = entry.id == "world"
                    val activeSplitMode = when {
                        !config.useSplitHost || (splitDestination == null && !isWorldEntry) -> SplitCockpitMode.NONE

                        config.postureKind == DevicePostureKind.BOOK -> SplitCockpitMode.BOOK

                        config.postureKind == DevicePostureKind.TABLETOP -> SplitCockpitMode.TABLETOP

                        config.postureKind == DevicePostureKind.FLAT -> resolveNonWorldSplitMode(
                            availWidthDp = config.viewportWidthDp,
                            posture = posture,
                            availHeightDp = config.viewportHeightDp,
                        )

                        else -> SplitCockpitMode.NONE
                    }
                    val wrapWithShellChrome = config.useShellChrome && entry.id != "login" && entry.id != "planet"
                    val useWorldSplitHost = isWorldEntry &&
                        activeSplitMode != SplitCockpitMode.NONE &&
                        (
                            (activeSplitMode != SplitCockpitMode.TABLETOP && activeSplitMode != SplitCockpitMode.BOOK) ||
                                config.sidePaneVisible
                            )

                    val screenBody: @Composable () -> Unit = {
                        when {
                            useWorldSplitHost -> {
                                val worldSplitViewport: @Composable (Boolean, Boolean, () -> Unit, () -> Unit) -> Unit =
                                    { isActive, isZen, onToggleZen, onFocusChat ->
                                        val selection = remember {
                                            FakeWorldRenderEngine() to RenderBackendStatus()
                                        }
                                        WorldScreenHudTestHost(
                                            host = host,
                                            selection = selection,
                                            isActive = isActive,
                                            zenMode = isZen,
                                            onToggleZen = onToggleZen,
                                            onFocusChat = onFocusChat,
                                            isSplitCockpitDocked = true,
                                        )
                                    }
                                if (wrapWithShellChrome) {
                                    var containerOriginInWindow by remember { mutableStateOf(Offset.Zero) }
                                    BoxWithConstraints(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .onGloballyPositioned { coords ->
                                                containerOriginInWindow = coords.positionInWindow()
                                            },
                                    ) {
                                        RootSplitCockpitContent(
                                            host = host,
                                            splitMode = activeSplitMode,
                                            currentPosture = posture,
                                            containerOriginInWindow = containerOriginInWindow,
                                            containerMaxWidthPx = constraints.maxWidth.toFloat(),
                                            containerMaxHeightPx = constraints.maxHeight.toFloat(),
                                            worldWeight = 0.5f,
                                            dockedWeight = 0.5f,
                                            mountWorldViewport = true,
                                            splitPaneTab = SplitCockpitPane.CHAT,
                                            onSelectSplitPaneTab = {},
                                            onCollapseSplitCockpit = {},
                                            onNavigateToDestination = {},
                                            onNavigateToMoreSubscreen = {},
                                            toggleZen = {},
                                            worldViewport = worldSplitViewport,
                                        )
                                    }
                                } else {
                                    RootSplitCockpitContent(
                                        host = host,
                                        splitMode = activeSplitMode,
                                        currentPosture = posture,
                                        containerOriginInWindow = Offset.Zero,
                                        containerMaxWidthPx = viewportWidthPx.toFloat(),
                                        containerMaxHeightPx = viewportHeightPx.toFloat(),
                                        worldWeight = 0.5f,
                                        dockedWeight = 0.5f,
                                        mountWorldViewport = true,
                                        splitPaneTab = SplitCockpitPane.CHAT,
                                        onSelectSplitPaneTab = {},
                                        onCollapseSplitCockpit = {},
                                        onNavigateToDestination = {},
                                        onNavigateToMoreSubscreen = {},
                                        toggleZen = {},
                                        worldViewport = worldSplitViewport,
                                    )
                                }
                            }

                            activeSplitMode != SplitCockpitMode.NONE && splitDestination != null -> {
                                if (wrapWithShellChrome) {
                                    var containerOriginInWindow by remember { mutableStateOf(Offset.Zero) }
                                    BoxWithConstraints(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .onGloballyPositioned { coords ->
                                                containerOriginInWindow = coords.positionInWindow()
                                            },
                                    ) {
                                        NonWorldSplitHost(
                                            host = host,
                                            destination = splitDestination,
                                            splitMode = activeSplitMode,
                                            posture = posture,
                                            containerOriginInWindow = containerOriginInWindow,
                                            containerWidthPx = constraints.maxWidth.toFloat(),
                                            containerHeightPx = constraints.maxHeight.toFloat(),
                                            paneMode = PersistentSidePaneMode.BOTH,
                                            onCyclePaneMode = {},
                                            onSelectPaneMode = {},
                                            sidePaneVisible = if (
                                                activeSplitMode == SplitCockpitMode.TABLETOP ||
                                                activeSplitMode == SplitCockpitMode.BOOK
                                            ) {
                                                config.sidePaneVisible
                                            } else {
                                                true
                                            },
                                        ) {
                                            entry.content(host)
                                        }
                                    }
                                } else {
                                    NonWorldSplitHost(
                                        host = host,
                                        destination = splitDestination,
                                        splitMode = activeSplitMode,
                                        posture = posture,
                                        containerOriginInWindow = Offset.Zero,
                                        containerWidthPx = viewportWidthPx.toFloat(),
                                        containerHeightPx = viewportHeightPx.toFloat(),
                                        paneMode = PersistentSidePaneMode.BOTH,
                                        onCyclePaneMode = {},
                                        onSelectPaneMode = {},
                                        sidePaneVisible = if (
                                            activeSplitMode == SplitCockpitMode.TABLETOP ||
                                            activeSplitMode == SplitCockpitMode.BOOK
                                        ) {
                                            config.sidePaneVisible
                                        } else {
                                            true
                                        },
                                    ) {
                                        entry.content(host)
                                    }
                                }
                            }

                            wrapWithShellChrome -> entry.content(host)

                            else -> Surface(
                                modifier = Modifier.fillMaxSize(),
                                color = MaterialTheme.colorScheme.background,
                            ) {
                                entry.content(host)
                            }
                        }
                    }

                    if (wrapWithShellChrome) {
                        val layout = LocalLinkpointLayout.current
                        val look = LocalLinkpointLook.current
                        val selectedDestination = splitDestination ?: if (isWorldEntry) {
                            NavDestination.WORLD
                        } else {
                            NavDestination.MORE
                        }
                        LinkpointNavChromeShell(
                            navChrome = resolveEffectiveNavChrome(
                                requested = layout.navChrome,
                                keypadActive = config.keypadActive,
                            ),
                            state = ShellChromeState(
                                title = entry.displayName,
                                subtitle = "Ahern · 128,128",
                                balance = "L$1,250",
                                isWide = shouldUseWideNavChrome(
                                    availWidthDp = config.viewportWidthDp,
                                    posture = posture,
                                ),
                                isCompactHeight = config.viewportHeightDp.dp < SHELL_COMPACT_HEIGHT_BREAKPOINT,
                                isUltraCompactWidth = config.viewportWidthDp.dp < SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT,
                                snack = remember { SnackbarHostState() },
                                host = host,
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = selectedDestination,
                                onSelectDestination = {},
                                layout = layout,
                                look = look,
                                viewportWidthDp = config.viewportWidthDp.dp,
                            ),
                        ) {
                            val overlayInsets = LocalShellOverlayInsets.current
                            val layoutDirection = LocalLayoutDirection.current
                            val isWorld = selectedDestination == NavDestination.WORLD
                            if (isWorld) {
                                screenBody()
                            } else {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(
                                            start = overlayInsets.calculateStartPadding(layoutDirection),
                                            top = overlayInsets.calculateTopPadding(),
                                        ),
                                ) {
                                    screenBody()
                                }
                            }
                        }
                    } else {
                        screenBody()
                    }
                }
            }
        }
    }

    /**
     * Builds a [WindowInsetsCompat] carrying status bar, navigation bar, display cutout, and IME
     * insets for deterministic Robolectric form-factor matrix tests.
     */
    fun buildWindowInsetsCompat(
        density: Float,
        statusBarTopDp: Float = 0f,
        navigationBarBottomDp: Float = 0f,
        displayCutoutTopDp: Float = 0f,
        displayCutoutStartDp: Float = 0f,
        displayCutoutEndDp: Float = 0f,
        imeBottomDp: Float = 0f,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
    ): WindowInsetsCompat {
        val statusBarTopPx = (statusBarTopDp * density).toInt().coerceAtLeast(0)
        val navBarBottomPx = (navigationBarBottomDp * density).toInt().coerceAtLeast(0)
        val cutoutTopPx = (displayCutoutTopDp * density).toInt().coerceAtLeast(0)
        val cutoutStartPx = (displayCutoutStartDp * density).toInt().coerceAtLeast(0)
        val cutoutEndPx = (displayCutoutEndDp * density).toInt().coerceAtLeast(0)
        val cutoutLeftPx = if (layoutDirection == LayoutDirection.Rtl) cutoutEndPx else cutoutStartPx
        val cutoutRightPx = if (layoutDirection == LayoutDirection.Rtl) cutoutStartPx else cutoutEndPx
        val imeBottomPx = (imeBottomDp * density).toInt().coerceAtLeast(0)

        return WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusBarTopPx, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navBarBottomPx))
            .setInsets(
                WindowInsetsCompat.Type.displayCutout(),
                Insets.of(cutoutLeftPx, cutoutTopPx, cutoutRightPx, 0),
            )
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeBottomPx))
            .build()
    }

    /**
     * Builds a cleared [WindowInsetsCompat] resetting status bars, navigation bars, display cutout,
     * and IME to [Insets.NONE] so inset state never leaks across test cases.
     */
    fun clearedWindowInsetsCompat(): WindowInsetsCompat = WindowInsetsCompat.Builder()
        .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.NONE)
        .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.NONE)
        .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.NONE)
        .setInsets(WindowInsetsCompat.Type.ime(), Insets.NONE)
        .build()

    /**
     * Evaluates structured layout invariants for a single matrix cell via [LayoutInvariantChecker].
     */
    fun collectInvariantViolations(
        composeRule: ComposeContentTestRule,
        entry: CatalogScreenEntry,
        config: FormFactorMatrixConfig,
    ): List<LayoutInvariantViolation> = LayoutInvariantChecker.collectViolations(
        composeRule = composeRule,
        entry = entry,
        config = config,
    )

    /**
     * Evaluates baseline layout invariants for a single matrix cell, returning a list of failure
     * messages (empty when all invariants pass). Delegates to [LayoutInvariantChecker].
     */
    fun collectInvariantFailures(
        composeRule: ComposeContentTestRule,
        entry: CatalogScreenEntry,
        config: FormFactorMatrixConfig,
    ): List<String> = collectInvariantViolations(
        composeRule = composeRule,
        entry = entry,
        config = config,
    ).map { it.formatMessage() }
}
