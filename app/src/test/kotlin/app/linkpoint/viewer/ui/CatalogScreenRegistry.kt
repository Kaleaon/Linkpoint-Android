package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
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
    val sidePaneVisible: Boolean = true,
    val densityProfile: DensityProfile? = null,
    val layoutPack: LayoutPack = LayoutPacks.DEFAULT,
)

/**
 * Central registry of all 23 canonical screens synced from `linkpoint-design/docs/screen-catalog.json`
 * along with shared fixture helpers, realistic [WindowPostureState] builders, and layout invariant
 * assertions reused across the form-factor matrix test suite.
 */
object CatalogScreenRegistry {

    const val HOST_ROOT_TAG_PREFIX = "catalog_matrix_screen_root_"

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
            setup = { app -> seedRegionFixture(app) },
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
            setup = { app -> seedRegionFixture(app) },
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
            content = { host -> InventoryScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "profile",
            displayName = "Profile",
            tier = "secondary",
            composableName = "ProfileScreen",
            primaryRootTag = "profile_screen",
            splitDestination = NavDestination.MORE,
            content = { host -> ProfileScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "groups",
            displayName = "Groups",
            tier = "secondary",
            composableName = "GroupsScreen",
            primaryRootTag = "groups_screen_content",
            splitDestination = NavDestination.MORE,
            content = { host -> GroupsScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "notices",
            displayName = "Notices",
            tier = "secondary",
            composableName = "NoticesScreen",
            primaryRootTag = "notices_screen",
            splitDestination = NavDestination.MORE,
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
                seedRegionFixture(app)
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
            content = { host -> TransactionsScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "mute_list",
            displayName = "Mute List",
            tier = "secondary",
            composableName = "BlockedListScreen",
            primaryRootTag = "blocked_list_screen_content",
            splitDestination = NavDestination.MUTE_LIST,
            content = { host -> BlockedListScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "settings",
            displayName = "Settings",
            tier = "tooling",
            composableName = "SettingsScreen",
            primaryRootTag = "settings_screen_content",
            splitDestination = NavDestination.MORE,
            content = { host -> SettingsScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "cache",
            displayName = "Cache",
            tier = "tooling",
            composableName = "CacheScreen",
            primaryRootTag = "cache_screen",
            splitDestination = NavDestination.MORE,
            content = { host -> CacheScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "diagnostics",
            displayName = "Diagnostics",
            tier = "tooling",
            composableName = "DiagnosticsScreen",
            primaryRootTag = "diagnostics_bug_list",
            splitDestination = NavDestination.MORE,
            content = { host -> DiagnosticsScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "offline_grid",
            displayName = "Offline Grid",
            tier = "tooling",
            composableName = "OfflineGridScreen",
            primaryRootTag = "offline_grid_screen",
            splitDestination = NavDestination.MORE,
            content = { host -> OfflineGridScreen(host = host) },
        ),
        CatalogScreenEntry(
            id = "grid_console",
            displayName = "Grid Console",
            tier = "tooling",
            composableName = "GridConsoleScreen",
            primaryRootTag = "grid_console_screen",
            splitDestination = NavDestination.MORE,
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
            content = { host -> MoreScreen(host = host) },
        ),
    )

    val BY_ID: Map<String, CatalogScreenEntry> = ENTRIES.associateBy { it.id }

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
            LinkpointTheme(palette = Palettes.ALL.first(), layout = effectiveLayout) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("$HOST_ROOT_TAG_PREFIX${entry.id}"),
                ) {
                    val splitDestination = entry.splitDestination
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

                        else -> entry.content(host)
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

        return failures
    }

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
