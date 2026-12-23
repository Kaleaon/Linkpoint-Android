package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.linkpoint.core.ViewerSession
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
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.RenderBackendStatus
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Locale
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
    val sidePaneVisible: Boolean = true,
    val densityProfile: DensityProfile? = null,
    val layoutPack: LayoutPack = LayoutPacks.DEFAULT,
    val palette: PaletteDef = Palettes.ALL.first(),
)

/**
 * Central registry of all 23 canonical screens synced from `linkpoint-design/docs/screen-catalog.json`
 * along with shared fixture helpers, realistic [WindowPostureState] builders, and layout invariant
 * assertions reused across the form-factor matrix test suite.
 */
object CatalogScreenRegistry {

    const val HOST_ROOT_TAG_PREFIX = "catalog_matrix_screen_root_"
    const val TABLETOP_TOP_PANE_TAG = "catalog_tabletop_top_pane"
    const val TABLETOP_BOTTOM_PANE_TAG = "catalog_tabletop_bottom_pane"
    private const val OVERFLOW_TOLERANCE_DP = 1.5f
    private const val VERTICAL_CLIP_TOLERANCE_DP = 2.0f
    private const val MIN_TOUCH_TARGET_DP = 48.0f
    private const val TOUCH_TARGET_TOLERANCE_DP = 0.5f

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
            primaryControlTags = listOf("radar_filter_all"),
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
            displayName = "Map",
            tier = "core",
            composableName = "MapScreen",
            primaryRootTag = "map_jump_grid_button",
            splitDestination = NavDestination.MAP,
            setup = { app ->
                seedConnectedSessionBaseline(app)
                seedNearbyFixture(app)
            },
            content = { host -> MapScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "world",
            displayName = "3D View",
            tier = "core",
            composableName = "WorldScreenHudTestHost",
            primaryRootTag = "world_screen_hud_root",
            primaryControlTags = listOf("world_surface_view"),
            splitDestination = null,
            consolidationNote = "Maps 3D View (WorldScreen) to WorldScreenHudTestHost backed by FakeWorldRenderEngine so Robolectric verifies real WorldScreen HUD and chrome without native GPU or Filament surfaces.",
            setup = { app ->
                seedConnectedSessionBaseline(app)
                seedNearbyFixture(app)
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
            tier = "core",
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
            displayName = "Teleport",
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
            },
            content = { host -> OutfitsAppearanceScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "objects",
            displayName = "Objects",
            tier = "secondary",
            composableName = "RadarScreen",
            primaryRootTag = "radar_search_input",
            primaryControlTags = listOf("radar_object_filter_all"),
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
            tier = "tooling",
            composableName = "SettingsScreen",
            primaryRootTag = "settings_screen_content",
            splitDestination = NavDestination.MORE,
            setup = { app -> seedConnectedSessionBaseline(app) },
            content = { host -> SettingsScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "cache",
            displayName = "Cache",
            tier = "tooling",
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
            tier = "core",
            composableName = "LoginScreen",
            primaryRootTag = "login_scroll_container",
            primaryControlTags = listOf("login_name_input", "login_grid_selector"),
            splitDestination = null,
            setup = { app ->
                setSessionFlow(app.host.session, "_state", ConnectionState.DISCONNECTED)
            },
            content = { host -> LoginScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "search",
            displayName = "Search",
            tier = "core",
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

    fun seedConnectedSessionBaseline(app: TestLinkpointApp) {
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
        ).associateBy { it.id }

        setSessionFlow(
            app.host.session,
            "_inventory",
            InventoryState(
                rootId = FIXTURE_INV_ROOT_ID,
                folders = folders,
                items = mapOf(
                    FIXTURE_INV_CURRENT_OUTFIT_ID to listOf(jacketItem),
                    FIXTURE_INV_OUTFIT_CASUAL_ID to listOf(jacketItem.copy(parentId = FIXTURE_INV_OUTFIT_CASUAL_ID)),
                    FIXTURE_INV_OUTFIT_EXPLORER_ID to listOf(jacketItem.copy(parentId = FIXTURE_INV_OUTFIT_EXPLORER_ID)),
                    FIXTURE_INV_LANDMARKS_ID to listOf(landmarkAhern, landmarkCordova),
                    FIXTURE_INV_NOTECARDS_ID to listOf(welcomeNote),
                    FIXTURE_INV_OBJECTS_ID to listOf(lanternObject),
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
        val posture = remember(config.postureKind, viewportWidthPx, viewportHeightPx, hingeThicknessPx) {
            buildPostureState(
                kind = config.postureKind,
                viewportWidthPx = viewportWidthPx,
                viewportHeightPx = viewportHeightPx,
                hingeThicknessPx = hingeThicknessPx,
            )
        }

        val windowLayoutClass = remember(config.viewportWidthDp, config.viewportHeightDp, posture) {
            classifyWindowLayout(
                widthDp = config.viewportWidthDp,
                heightDp = config.viewportHeightDp,
                posture = posture,
            )
        }

        CompositionLocalProvider(
            LocalDensity provides effectiveDensity,
            LocalWindowPosture provides posture,
            LocalWindowLayoutClass provides windowLayoutClass,
            LocalReduceMotionPreference provides true,
        ) {
            LinkpointTheme(palette = config.palette, layout = effectiveLayout) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("$HOST_ROOT_TAG_PREFIX${entry.id}"),
                ) {
                    val splitDestination = entry.splitDestination
                    val screenBody: @Composable () -> Unit = {
                        when {
                            config.useSplitHost &&
                                config.postureKind == DevicePostureKind.BOOK &&
                                splitDestination != null -> {
                                NonWorldSplitHost(
                                    host = host,
                                    destination = splitDestination,
                                    splitMode = SplitCockpitMode.BOOK,
                                    posture = posture,
                                    containerOriginInWindow = Offset.Zero,
                                    containerWidthPx = viewportWidthPx.toFloat(),
                                    containerHeightPx = viewportHeightPx.toFloat(),
                                    paneMode = PersistentSidePaneMode.BOTH,
                                    onCyclePaneMode = {},
                                    onSelectPaneMode = {},
                                ) {
                                    entry.content(host)
                                }
                            }

                            config.useSplitHost &&
                                config.postureKind == DevicePostureKind.TABLETOP &&
                                splitDestination != null -> {
                                NonWorldSplitHost(
                                    host = host,
                                    destination = splitDestination,
                                    splitMode = SplitCockpitMode.TABLETOP,
                                    posture = posture,
                                    containerOriginInWindow = Offset.Zero,
                                    containerWidthPx = viewportWidthPx.toFloat(),
                                    containerHeightPx = viewportHeightPx.toFloat(),
                                    paneMode = PersistentSidePaneMode.BOTH,
                                    onCyclePaneMode = {},
                                    onSelectPaneMode = {},
                                    sidePaneVisible = config.sidePaneVisible,
                                ) {
                                    entry.content(host)
                                }
                            }

                            config.useSplitHost &&
                                config.postureKind == DevicePostureKind.FLAT &&
                                resolveNonWorldSplitMode(
                                    availWidthDp = config.viewportWidthDp,
                                    posture = posture,
                                    availHeightDp = config.viewportHeightDp,
                                ) == SplitCockpitMode.WIDE_HORIZONTAL &&
                                splitDestination != null -> {
                                NonWorldSplitHost(
                                    host = host,
                                    destination = splitDestination,
                                    splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                                    posture = posture,
                                    containerOriginInWindow = Offset.Zero,
                                    containerWidthPx = viewportWidthPx.toFloat(),
                                    containerHeightPx = viewportHeightPx.toFloat(),
                                    paneMode = PersistentSidePaneMode.BOTH,
                                    onCyclePaneMode = {},
                                    onSelectPaneMode = {},
                                ) {
                                    entry.content(host)
                                }
                            }

                            else -> Surface(
                                modifier = Modifier.fillMaxSize(),
                                color = MaterialTheme.colorScheme.background,
                            ) {
                                entry.content(host)
                            }
                        }
                    }

                    if (config.useShellChrome && entry.id != "login") {
                        val layout = LocalLinkpointLayout.current
                        val look = LocalLinkpointLook.current
                        val selectedDestination = entry.splitDestination ?: NavDestination.WORLD
                        LinkpointNavChromeShell(
                            navChrome = layout.navChrome,
                            state = ShellChromeState(
                                title = entry.displayName,
                                subtitle = "Ahern · 128,128",
                                balance = "L$1,250",
                                isWide = config.viewportWidthDp >= 600f,
                                isCompactHeight = config.viewportHeightDp < 480f,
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
                            ),
                        ) {
                            screenBody()
                        }
                    } else {
                        screenBody()
                    }
                }
            }
        }
    }

    /**
     * Evaluates baseline layout invariants for a single matrix cell, returning a list of failure
     * messages (empty when all invariants pass).
     */
    fun collectInvariantFailures(
        composeRule: ComposeContentTestRule,
        entry: CatalogScreenEntry,
        config: FormFactorMatrixConfig,
    ): List<String> {
        val failures = mutableListOf<String>()
        val cellLabel = "[screen=${entry.id} (${entry.displayName}), config=${config.name}, " +
            "viewport=${config.viewportWidthDp.toInt()}x${config.viewportHeightDp.toInt()}dp, " +
            "posture=${config.postureKind}, fontScale=${config.fontScale}x]"

        val hostTag = "$HOST_ROOT_TAG_PREFIX${entry.id}"
        val hostNodes = composeRule.onAllNodesWithTag(hostTag, useUnmergedTree = true).fetchSemanticsNodes()
        if (hostNodes.isEmpty()) {
            failures += "$cellLabel: missing host root node '$hostTag'"
            return failures
        }
        val hostBounds = composeRule.onNodeWithTag(hostTag, useUnmergedTree = true).getUnclippedBoundsInRoot()
        if (hostBounds.width.value <= 0f || hostBounds.height.value <= 0f) {
            failures += "$cellLabel: host root has zero bounds ($hostBounds)"
        }
        if (hostBounds.left.value < -1.5f || hostBounds.right.value > config.viewportWidthDp + 1.5f) {
            failures += "$cellLabel: host root horizontally overflows viewport " +
                "(bounds=$hostBounds, viewportWidthDp=${config.viewportWidthDp})"
        }

        val primaryNodes = composeRule
            .onAllNodesWithTag(entry.primaryRootTag, useUnmergedTree = true)
            .fetchSemanticsNodes()
        if (primaryNodes.isEmpty()) {
            failures += "$cellLabel: primary root tag '${entry.primaryRootTag}' not found in semantics tree"
        } else {
            val primaryBounds = composeRule
                .onAllNodesWithTag(entry.primaryRootTag, useUnmergedTree = true)
                .onFirst()
                .getUnclippedBoundsInRoot()
            if (primaryBounds.width.value <= 0f || primaryBounds.height.value <= 0f) {
                failures += "$cellLabel: primary root '${entry.primaryRootTag}' has zero bounds ($primaryBounds)"
            }
            if (primaryBounds.left.value < -1.5f || primaryBounds.right.value > config.viewportWidthDp + 1.5f) {
                failures += "$cellLabel: primary root '${entry.primaryRootTag}' horizontally overflows viewport " +
                    "(bounds=$primaryBounds, viewportWidthDp=${config.viewportWidthDp})"
            }
        }

        for (controlTag in entry.primaryControlTags) {
            val controlNodes = composeRule
                .onAllNodesWithTag(controlTag, useUnmergedTree = true)
                .fetchSemanticsNodes()
            if (controlNodes.isEmpty()) {
                failures += "$cellLabel: primary control tag '$controlTag' not found in semantics tree"
            } else {
                val controlBounds = composeRule
                    .onAllNodesWithTag(controlTag, useUnmergedTree = true)
                    .onFirst()
                    .getUnclippedBoundsInRoot()
                if (controlBounds.width.value <= 0f || controlBounds.height.value <= 0f) {
                    failures += "$cellLabel: primary control '$controlTag' has zero bounds ($controlBounds)"
                }
                if (controlBounds.left.value < -1.5f || controlBounds.right.value > config.viewportWidthDp + 1.5f) {
                    failures += "$cellLabel: primary control '$controlTag' horizontally overflows viewport " +
                        "(bounds=$controlBounds, viewportWidthDp=${config.viewportWidthDp})"
                }
            }
        }

        val usesSplit = config.useSplitHost && entry.splitDestination != null
        if (usesSplit && config.postureKind == DevicePostureKind.BOOK) {
            verifyBookHingeInvariants(composeRule, cellLabel, config.viewportWidthDp, failures)
        } else if (usesSplit && config.postureKind == DevicePostureKind.TABLETOP) {
            verifyTabletopHingeInvariants(
                composeRule = composeRule,
                cellLabel = cellLabel,
                viewportHeightDp = config.viewportHeightDp,
                sidePaneVisible = config.sidePaneVisible,
                failures = failures,
            )
        } else if (usesSplit && config.viewportWidthDp >= WIDE_SPLIT_MIN_WIDTH_DP && config.viewportHeightDp >= COMPACT_HEIGHT_MIN_DP) {
            verifyWideSplitInvariants(composeRule, cellLabel, config.viewportWidthDp, failures)
        } else if (config.postureKind == DevicePostureKind.FLAT && config.viewportHeightDp < COMPACT_HEIGHT_MIN_DP) {
            val toggleRailNodes = composeRule
                .onAllNodesWithTag("non_world_side_pane_toggle", useUnmergedTree = true)
                .fetchSemanticsNodes()
            if (toggleRailNodes.isNotEmpty()) {
                failures += "$cellLabel: compact-height landscape phone unexpectedly mounted 'non_world_side_pane_toggle'"
            }
        }

        val hostNode = hostNodes.first()
        val pxPerDp = if (hostBounds.width.value > 0f && hostNode.size.width > 0) {
            hostNode.size.width / hostBounds.width.value
        } else {
            1f
        }
        collectSemanticsTreeInvariantFailures(
            node = hostNode,
            cellLabel = cellLabel,
            config = config,
            pxPerDp = pxPerDp,
            inHorizontalScroll = false,
            inVerticalScroll = false,
            inPannableViewport = false,
            hasSatisfiedClickableAncestor = false,
            failures = failures,
        )

        return failures
    }

    private fun collectSemanticsTreeInvariantFailures(
        node: SemanticsNode,
        cellLabel: String,
        config: FormFactorMatrixConfig,
        pxPerDp: Float,
        inHorizontalScroll: Boolean,
        inVerticalScroll: Boolean,
        inPannableViewport: Boolean,
        hasSatisfiedClickableAncestor: Boolean,
        failures: MutableList<String>,
    ) {
        val nodeConfig = node.config
        val nodeTag = nodeConfig.getOrNull(SemanticsProperties.TestTag)
        val isPannable = inPannableViewport ||
            (nodeTag != null && nodeTag.startsWith("map_tile_"))
        val hasHScroll = inHorizontalScroll ||
            isPannable ||
            nodeConfig.getOrNull(SemanticsProperties.HorizontalScrollAxisRange) != null
        val hasVScroll = inVerticalScroll ||
            isPannable ||
            nodeConfig.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null ||
            nodeConfig.getOrNull(SemanticsProperties.CollectionInfo) != null

        val widthDp = node.size.width / pxPerDp
        val heightDp = node.size.height / pxPerDp
        val layoutWidthDp = node.layoutInfo.width / pxPerDp
        val layoutHeightDp = node.layoutInfo.height / pxPerDp
        val effectiveTouchWidthDp = maxOf(widthDp, layoutWidthDp)
        val effectiveTouchHeightDp = maxOf(heightDp, layoutHeightDp)
        val isClickable = nodeConfig.contains(SemanticsActions.OnClick)
        val role = nodeConfig.getOrNull(SemanticsProperties.Role)
        val isInteractiveRole = role == Role.Button ||
            role == Role.Checkbox ||
            role == Role.RadioButton ||
            role == Role.Switch ||
            role == Role.Tab
        val isInlineTextLink = node.parent?.config?.getOrNull(SemanticsProperties.Text) != null &&
            role == null &&
            nodeTag == null
        val isInteractive = (isClickable || isInteractiveRole) &&
            !isInlineTextLink &&
            !nodeConfig.contains(SemanticsProperties.Disabled)
        val meetsMinTouchTarget = effectiveTouchWidthDp >= MIN_TOUCH_TARGET_DP - TOUCH_TARGET_TOLERANCE_DP &&
            effectiveTouchHeightDp >= MIN_TOUCH_TARGET_DP - TOUCH_TARGET_TOLERANCE_DP

        val visibleBounds = node.boundsInRoot
        val isVisible = widthDp > 0f && heightDp > 0f &&
            visibleBounds.width > 0f && visibleBounds.height > 0f

        if (isVisible && node.parent != null) {
            val unclippedLeftDp = node.positionInRoot.x / pxPerDp
            val unclippedTopDp = node.positionInRoot.y / pxPerDp
            val unclippedRightDp = unclippedLeftDp + widthDp
            val unclippedBottomDp = unclippedTopDp + heightDp

            if (!hasHScroll) {
                if (unclippedLeftDp < -OVERFLOW_TOLERANCE_DP ||
                    unclippedRightDp > config.viewportWidthDp + OVERFLOW_TOLERANCE_DP
                ) {
                    failures += "$cellLabel: child horizontal overflow on ${describeSemanticsNode(node)} " +
                        "(unclipped=[${formatDp(unclippedLeftDp)}..${formatDp(unclippedRightDp)}]dp, " +
                        "viewportWidth=${config.viewportWidthDp.toInt()}dp)"
                }
            }

            val isLeafOrContentControl = node.children.isEmpty() ||
                isInteractive ||
                nodeConfig.getOrNull(SemanticsProperties.Text) != null ||
                nodeConfig.getOrNull(SemanticsProperties.EditableText) != null
            if (!hasVScroll && isLeafOrContentControl) {
                val visibleTopDp = visibleBounds.top / pxPerDp
                val visibleBottomDp = visibleBounds.bottom / pxPerDp
                val clippedTopDp = (visibleTopDp - unclippedTopDp).coerceAtLeast(0f)
                val clippedBottomDp = (unclippedBottomDp - visibleBottomDp).coerceAtLeast(0f)
                if (unclippedTopDp < -OVERFLOW_TOLERANCE_DP ||
                    unclippedBottomDp > config.viewportHeightDp + OVERFLOW_TOLERANCE_DP ||
                    clippedTopDp > VERTICAL_CLIP_TOLERANCE_DP ||
                    clippedBottomDp > VERTICAL_CLIP_TOLERANCE_DP
                ) {
                    failures += "$cellLabel: vertical clipping on non-scrollable ${describeSemanticsNode(node)} " +
                        "(unclipped=[${formatDp(unclippedTopDp)}..${formatDp(unclippedBottomDp)}]dp, " +
                        "visible=[${formatDp(visibleTopDp)}..${formatDp(visibleBottomDp)}]dp, " +
                        "viewportHeight=${config.viewportHeightDp.toInt()}dp)"
                }
            }

            if (isInteractive && !hasSatisfiedClickableAncestor && !meetsMinTouchTarget) {
                failures += "$cellLabel: interactive node smaller than 48dp on ${describeSemanticsNode(node)} " +
                    "(touchSize=${formatDp(effectiveTouchWidthDp)}x${formatDp(effectiveTouchHeightDp)}dp, min=48x48dp)"
            }
        }

        val childHasSatisfiedClickableAncestor = hasSatisfiedClickableAncestor ||
            (isInteractive && meetsMinTouchTarget)
        for (child in node.children) {
            collectSemanticsTreeInvariantFailures(
                node = child,
                cellLabel = cellLabel,
                config = config,
                pxPerDp = pxPerDp,
                inHorizontalScroll = hasHScroll,
                inVerticalScroll = hasVScroll,
                inPannableViewport = isPannable,
                hasSatisfiedClickableAncestor = childHasSatisfiedClickableAncestor,
                failures = failures,
            )
        }
    }

    private fun describeSemanticsNode(node: SemanticsNode): String {
        val cfg = node.config
        val tag = cfg.getOrNull(SemanticsProperties.TestTag)
        if (!tag.isNullOrBlank()) return "tag='$tag'"
        val desc = cfg.getOrNull(SemanticsProperties.ContentDescription)
            ?.joinToString(separator = ", ")
            ?.trim()
        if (!desc.isNullOrBlank()) return "desc='$desc'"
        val text = cfg.getOrNull(SemanticsProperties.Text)
            ?.joinToString(separator = " ") { it.text }
            ?.trim()
        if (!text.isNullOrBlank()) return "text='${text.take(40)}'"
        val childDesc = node.children
            .firstNotNullOfOrNull { child ->
                child.config.getOrNull(SemanticsProperties.TestTag)?.takeIf { it.isNotBlank() }
                    ?: child.config.getOrNull(SemanticsProperties.ContentDescription)
                        ?.joinToString(", ")?.trim()?.takeIf { it.isNotBlank() }
                    ?: child.config.getOrNull(SemanticsProperties.Text)
                        ?.joinToString(" ") { it.text }?.trim()?.takeIf { it.isNotBlank() }
            }
        var ancestor = node.parent
        var ancestorTag: String? = null
        while (ancestor != null && ancestorTag == null) {
            ancestorTag = ancestor.config.getOrNull(SemanticsProperties.TestTag)?.takeIf { it.isNotBlank() }
            ancestor = ancestor.parent
        }
        val role = cfg.getOrNull(SemanticsProperties.Role)
        val details = buildList {
            if (!childDesc.isNullOrBlank()) add("child='${childDesc.take(40)}'")
            if (!ancestorTag.isNullOrBlank()) add("ancestor='$ancestorTag'")
        }.joinToString(", ")
        val suffix = if (details.isNotEmpty()) " ($details)" else ""
        if (role != null) return "role=$role#id=${node.id}$suffix"
        return "node#${node.id}$suffix"
    }

    private fun formatDp(value: Float): String = String.format(Locale.US, "%.1f", value)

    private fun verifyBookHingeInvariants(
        composeRule: ComposeContentTestRule,
        cellLabel: String,
        viewportWidthDp: Float,
        failures: MutableList<String>,
    ) {
        val hingeNodes = composeRule.onAllNodesWithTag("posture_hinge_spacer", useUnmergedTree = true).fetchSemanticsNodes()
        if (hingeNodes.isEmpty()) {
            failures += "$cellLabel: BOOK posture missing 'posture_hinge_spacer'"
            return
        }
        val primaryBounds = composeRule
            .onNodeWithTag("non_world_split_primary_pane", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val hingeBounds = composeRule
            .onNodeWithTag("posture_hinge_spacer", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val secondaryBounds = composeRule
            .onNodeWithTag("non_world_split_secondary_pane", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()

        if (hingeBounds.width.value < DEFAULT_MIN_CREASE_GAP_DP - 1f) {
            failures += "$cellLabel: BOOK hinge spacer narrower than minimum crease gap ($hingeBounds)"
        }
        if (primaryBounds.right.value > hingeBounds.left.value + 1.5f) {
            failures += "$cellLabel: BOOK primary pane intersects hinge " +
                "(primary=$primaryBounds, hinge=$hingeBounds)"
        }
        if (secondaryBounds.left.value < hingeBounds.right.value - 1.5f) {
            failures += "$cellLabel: BOOK secondary pane intersects hinge " +
                "(secondary=$secondaryBounds, hinge=$hingeBounds)"
        }
        if (secondaryBounds.right.value > viewportWidthDp + 1.5f) {
            failures += "$cellLabel: BOOK secondary pane overflows viewport " +
                "(secondary=$secondaryBounds, viewportWidthDp=$viewportWidthDp)"
        }
    }

    private fun verifyTabletopHingeInvariants(
        composeRule: ComposeContentTestRule,
        cellLabel: String,
        viewportHeightDp: Float,
        sidePaneVisible: Boolean,
        failures: MutableList<String>,
    ) {
        val hingeNodes = composeRule.onAllNodesWithTag("posture_hinge_spacer", useUnmergedTree = true).fetchSemanticsNodes()
        if (hingeNodes.isEmpty()) {
            failures += "$cellLabel: TABLETOP posture missing 'posture_hinge_spacer'"
            return
        }
        val primaryBounds = composeRule
            .onNodeWithTag("non_world_split_primary_pane", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val hingeBounds = composeRule
            .onNodeWithTag("posture_hinge_spacer", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()

        if (hingeBounds.height.value < DEFAULT_MIN_CREASE_GAP_DP - 1f) {
            failures += "$cellLabel: TABLETOP hinge spacer shorter than minimum crease gap ($hingeBounds)"
        }
        if (primaryBounds.height.value <= 0f) {
            failures += "$cellLabel: TABLETOP primary pane has zero height ($primaryBounds)"
        }
        if (primaryBounds.bottom.value > hingeBounds.top.value + 1.5f) {
            failures += "$cellLabel: TABLETOP primary pane intersects hinge " +
                "(primary=$primaryBounds, hinge=$hingeBounds)"
        }

        val toggleNodes = composeRule
            .onAllNodesWithTag("non_world_side_pane_toggle", useUnmergedTree = true)
            .fetchSemanticsNodes()
        if (toggleNodes.isEmpty()) {
            failures += "$cellLabel: TABLETOP posture missing 'non_world_side_pane_toggle'"
            return
        }
        val toggleBounds = composeRule
            .onNodeWithTag("non_world_side_pane_toggle", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        if (toggleBounds.height.value < 48f - 1f) {
            failures += "$cellLabel: TABLETOP toggle bar shorter than 48dp minimum ($toggleBounds)"
        }
        if (toggleBounds.top.value < hingeBounds.bottom.value - 1.5f) {
            failures += "$cellLabel: TABLETOP toggle bar intersects hinge " +
                "(toggle=$toggleBounds, hinge=$hingeBounds)"
        }
        if (toggleBounds.bottom.value > viewportHeightDp + 1.5f) {
            failures += "$cellLabel: TABLETOP toggle bar overflows viewport " +
                "(toggle=$toggleBounds, viewportHeightDp=$viewportHeightDp)"
        }

        val secondaryNodes = composeRule
            .onAllNodesWithTag("non_world_split_secondary_pane", useUnmergedTree = true)
            .fetchSemanticsNodes()
        if (sidePaneVisible) {
            if (secondaryNodes.isEmpty()) {
                failures += "$cellLabel: expanded TABLETOP posture missing 'non_world_split_secondary_pane'"
                return
            }
            val secondaryBounds = composeRule
                .onNodeWithTag("non_world_split_secondary_pane", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            if (secondaryBounds.height.value <= 0f) {
                failures += "$cellLabel: TABLETOP secondary pane has zero height ($secondaryBounds)"
            }
            if (secondaryBounds.top.value < hingeBounds.bottom.value - 1.5f) {
                failures += "$cellLabel: TABLETOP secondary pane intersects hinge " +
                    "(secondary=$secondaryBounds, hinge=$hingeBounds)"
            }
            if (secondaryBounds.bottom.value > toggleBounds.top.value + 1.5f) {
                failures += "$cellLabel: TABLETOP secondary pane overlaps toggle bar " +
                    "(secondary=$secondaryBounds, toggle=$toggleBounds)"
            }
            if (secondaryBounds.bottom.value > viewportHeightDp + 1.5f) {
                failures += "$cellLabel: TABLETOP secondary pane overflows viewport " +
                    "(secondary=$secondaryBounds, viewportHeightDp=$viewportHeightDp)"
            }
        } else if (secondaryNodes.isNotEmpty()) {
            failures += "$cellLabel: collapsed TABLETOP posture unexpectedly rendered 'non_world_split_secondary_pane'"
        }
    }

    private fun verifyWideSplitInvariants(
        composeRule: ComposeContentTestRule,
        cellLabel: String,
        viewportWidthDp: Float,
        failures: MutableList<String>,
    ) {
        val primaryBounds = composeRule
            .onNodeWithTag("non_world_split_primary_pane", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val secondaryBounds = composeRule
            .onNodeWithTag("non_world_split_secondary_pane", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()

        if (primaryBounds.width.value <= 0f || secondaryBounds.width.value <= 0f) {
            failures += "$cellLabel: wide split panes have zero width " +
                "(primary=$primaryBounds, secondary=$secondaryBounds)"
        }
        if (primaryBounds.right.value > secondaryBounds.left.value + 2.5f) {
            failures += "$cellLabel: wide split panes overlap " +
                "(primary=$primaryBounds, secondary=$secondaryBounds)"
        }
        if (secondaryBounds.right.value > viewportWidthDp + 1.5f) {
            failures += "$cellLabel: wide split secondary pane overflows viewport " +
                "(secondary=$secondaryBounds, viewportWidthDp=$viewportWidthDp)"
        }
    }
}
