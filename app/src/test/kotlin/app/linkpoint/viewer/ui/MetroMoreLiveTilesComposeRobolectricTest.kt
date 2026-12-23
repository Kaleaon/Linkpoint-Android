package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onChild
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.viewer.PrivacyShieldState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.OfflineOutboxResult
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
class MetroMoreLiveTilesComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val metroPack by lazy {
        LayoutPacks.byKey("metro").also {
            assertEquals(NavChrome.TOP_PIVOT, it.navChrome)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(
        session: ViewerSession,
        fieldName: String,
        value: T,
    ) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun sampleRegion(name: String = "Caledon Oxbridge") = RegionInfo(
        name = name,
        access = 13,
        handle = 1099511628032000L,
    )

    @Test
    fun metroMoreHubDisplaysSubtitlesLiveTelemetryBadgesAndMinimumTouchTargets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setPrivacyShieldManualEnabled(false)
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alice Resident"
        val scope = host.activeAccountKey()
        val outboxItem =
            (host.offlineOutboxStore.enqueueNotecardDraft(scope, "Trip Note", "", "See you in world") as OfflineOutboxResult.Ok).value
        host.pendingOutboxItems.value = listOf(outboxItem)

        setSessionFlow(host.session, "_region", sampleRegion("Ahern"))
        setSessionFlow(host.session, "_balance", 2450)
        setSessionFlow(host.session, "_unreadNoticeCount", 4)
        setSessionFlow(
            host.session,
            "_notifications",
            listOf(
                NotificationRecord(
                    id = "n-1",
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Region notice",
                    body = "Restarting soon",
                    timestampMs = 1_700_000_000_001L,
                    status = NotificationStatus.UNREAD,
                ),
                NotificationRecord(
                    id = "n-2",
                    category = NotificationCategory.ACTIONABLE,
                    kind = NotificationKind.GROUP_NOTICE,
                    title = "Builder meetup",
                    body = "Tonight",
                    timestampMs = 1_700_000_000_002L,
                    status = NotificationStatus.UNREAD,
                ),
                NotificationRecord(
                    id = "n-3",
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "System status",
                    body = "All green",
                    timestampMs = 1_700_000_000_003L,
                    status = NotificationStatus.UNREAD,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = metroPack) {
                Box(Modifier.fillMaxSize()) {
                    MoreScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        // Quick tiles show subtitles / live region telemetry and satisfy >= 48.dp touch targets.
        val outfitsSubtitle = app.getString(R.string.more_outfits_subtitle)
        val _ = composeRule.onNodeWithTag("more_item_outfits")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assertTextContains(outfitsSubtitle, substring = true)

        val _ = composeRule.onNodeWithTag("more_item_places")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assertTextContains("Ahern", substring = true)

        // Social & Grid tiles show live unread counts and formatted L$ balance.
        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_notices"))
        val _ = composeRule.onNodeWithTag("more_item_notices")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("more_item_notices_badge", useUnmergedTree = true)
            .assertIsDisplayed()
            .onChild()
            .assertTextEquals("3")

        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_groups"))
        val _ = composeRule.onNodeWithTag("more_item_groups")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("more_item_groups_badge", useUnmergedTree = true)
            .assertIsDisplayed()
            .onChild()
            .assertTextEquals("4")

        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_transactions"))
        val _ = composeRule.onNodeWithTag("more_item_transactions")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assertTextContains("2,450", substring = true)

        // Pending offline outbox tile stays visible under collapsed SYSTEM_AND_ACCOUNT with badge.
        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_offline_outbox"))
        val _ = composeRule.onNodeWithTag("more_item_offline_outbox")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("more_item_offline_outbox_badge", useUnmergedTree = true)
            .assertIsDisplayed()
            .onChild()
            .assertTextEquals("1")

        // All section toggle headers meet >= 48.dp touch target floor.
        listOf(
            "more_section_toggle_world_and_assets",
            "more_section_toggle_social_and_grid",
            "more_section_toggle_system_and_account",
        ).forEach { headerTag ->
            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag(headerTag))
            val _ = composeRule.onNodeWithTag(headerTag)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }
    }

    @Test
    fun metroMoreHubMasksBalanceAndHidesRegionWhenPrivacyShieldIsActive() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionFlow(host.session, "_region", sampleRegion("Secret Hideout"))
        setSessionFlow(host.session, "_balance", 9876)
        host.setPrivacyShieldManualEnabled(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = metroPack) {
                Box(Modifier.fillMaxSize()) {
                    MoreScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val placesFallbackSubtitle = app.getString(R.string.more_places_subtitle)
        val _ = composeRule.onNodeWithTag("more_item_places")
            .assertIsDisplayed()
            .assertTextContains(placesFallbackSubtitle, substring = true)
        composeRule.onNodeWithText("Secret Hideout", substring = true).assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_transactions"))
        val _ = composeRule.onNodeWithTag("more_item_transactions")
            .assertIsDisplayed()
            .assertTextContains(PrivacyShieldState.MASKED_BALANCE_FALLBACK, substring = true)
        composeRule.onNodeWithText("9,876", substring = true).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun metroMoreHubExpandsWidthAndRendersFourColumnsOnTabletViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setPrivacyShieldManualEnabled(false)
        setSessionFlow(host.session, "_region", sampleRegion("Ahern"))
        setSessionFlow(host.session, "_balance", 500)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = metroPack) {
                Box(Modifier.fillMaxSize()) {
                    MoreScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        // Metro More hub expands past the standard 760.dp cap on a 1024.dp tablet.
        val listWidthDp = composeRule.onNodeWithTag("more_menu_list", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
            .width
            .value
        assertTrue(
            "Expected Metro more_menu_list width ($listWidthDp dp) to exceed 760 dp on 1024dp tablet",
            listWidthDp > 760f,
        )

        // All 4 quick tiles render in a single 4-column row (same top coordinate, strictly increasing left).
        val quickTileTags = listOf(
            "more_item_outfits",
            "more_item_grid_search",
            "more_item_places",
            "more_item_settings",
        )
        val quickBounds = quickTileTags.map { tag ->
            composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
        }
        val firstQuickTop = quickBounds.first().top.value
        quickBounds.forEachIndexed { idx, bounds ->
            assertTrue(
                "Expected quick tile ${quickTileTags[idx]} in first row (top=${bounds.top.value}, expected ~$firstQuickTop)",
                abs(bounds.top.value - firstQuickTop) <= 2f,
            )
            if (idx > 0) {
                assertTrue(
                    "Expected quick tile ${quickTileTags[idx]} to the right of ${quickTileTags[idx - 1]}",
                    bounds.left.value > quickBounds[idx - 1].left.value,
                )
            }
        }

        // Expanded section destinations also render 4 columns per row in Metro mode.
        val worldFirstRowTags = listOf(
            "more_item_gestures",
            "more_item_asset_upload",
            "more_item_controls",
            "more_item_area_search",
        )
        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag(worldFirstRowTags.first()))
        val worldBounds = worldFirstRowTags.map { tag ->
            composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
        }
        val firstWorldTop = worldBounds.first().top.value
        worldBounds.forEachIndexed { idx, bounds ->
            assertTrue(
                "Expected WORLD_AND_ASSETS tile ${worldFirstRowTags[idx]} in first row (top=${bounds.top.value}, expected ~$firstWorldTop)",
                abs(bounds.top.value - firstWorldTop) <= 2f,
            )
            if (idx > 0) {
                assertTrue(
                    "Expected WORLD_AND_ASSETS tile ${worldFirstRowTags[idx]} to the right of ${worldFirstRowTags[idx - 1]}",
                    bounds.left.value > worldBounds[idx - 1].left.value,
                )
            }
        }

        // SYSTEM_AND_ACCOUNT starts collapsed and expands into multi-column Metro tiles when toggled.
        val sysToggle = "more_section_toggle_system_and_account"
        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag(sysToggle))
        composeRule.onNodeWithTag("more_item_mcp_agent").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag(sysToggle).assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_mcp_agent"))
        val sysFirstRowTags = listOf(
            "more_item_mcp_agent",
            "more_item_cache",
            "more_item_diagnostics",
            "more_item_help_grid_status",
        )
        val sysBounds = sysFirstRowTags.map { tag ->
            composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
        }
        val firstSysTop = sysBounds.first().top.value
        sysBounds.forEachIndexed { idx, bounds ->
            assertTrue(
                "Expected SYSTEM_AND_ACCOUNT tile ${sysFirstRowTags[idx]} in first row (top=${bounds.top.value}, expected ~$firstSysTop)",
                abs(bounds.top.value - firstSysTop) <= 2f,
            )
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun metroMoreTileGridEqualizesSiblingTileHeightsIncludingBlankSubtitleDeveloperSettings() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setPrivacyShieldManualEnabled(false)
        host.pendingOutboxItems.value = emptyList()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = metroPack) {
                Box(Modifier.fillMaxSize()) {
                    MoreScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val sysToggle = "more_section_toggle_system_and_account"
        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag(sysToggle))
        val _ = composeRule.onNodeWithTag(sysToggle).assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        // On 1024dp tablet width (4 columns), OFFLINE_GRID, GRID_CONSOLE (with subtitles), and
        // DEVELOPER_SETTINGS (blank subtitle) share the second row of SYSTEM_AND_ACCOUNT.
        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_developer_settings"))
        val offlineGridBounds = composeRule.onNodeWithTag("more_item_offline_grid")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val gridConsoleBounds = composeRule.onNodeWithTag("more_item_grid_console")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val devSettingsBounds = composeRule.onNodeWithTag("more_item_developer_settings")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected offline_grid, grid_console, and developer_settings in the same row " +
                "(tops ${offlineGridBounds.top.value}, ${gridConsoleBounds.top.value}, ${devSettingsBounds.top.value})",
            abs(offlineGridBounds.top.value - devSettingsBounds.top.value) <= 2f &&
                abs(gridConsoleBounds.top.value - devSettingsBounds.top.value) <= 2f,
        )
        assertTrue(
            "Expected equal tile heights in shared row " +
                "(offline_grid=${offlineGridBounds.height.value}dp, grid_console=${gridConsoleBounds.height.value}dp, " +
                "developer_settings=${devSettingsBounds.height.value}dp)",
            abs(offlineGridBounds.height.value - devSettingsBounds.height.value) <= 1f &&
                abs(gridConsoleBounds.height.value - devSettingsBounds.height.value) <= 1f,
        )
    }

    @Test
    fun metroMoreTilesShowLiveTelemetryAndStaticFallbacksForOutfitsBlockedCacheAndInventory() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousInventory = host.session.inventory.value
        val previousMuteList = host.session.muteList.value
        val previousCacheOverview = host.cacheOverview.value
        val previousOutbox = host.pendingOutboxItems.value

        try {
            host.setPrivacyShieldManualEnabled(false)
            host.pendingOutboxItems.value = emptyList()

            val rootId = UUID.randomUUID()
            val cofId = UUID.randomUUID()
            val myOutfitsId = UUID.randomUUID()
            val outfitOneId = UUID.randomUUID()
            val outfitTwoId = UUID.randomUUID()
            val objectsFolderId = UUID.randomUUID()

            val populatedInventory = InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(id = rootId, parentId = null, name = "My Inventory", typeDefault = 8, version = 1),
                    cofId to InventoryFolder(id = cofId, parentId = rootId, name = "Current Outfit", typeDefault = 46, version = 1),
                    myOutfitsId to InventoryFolder(id = myOutfitsId, parentId = rootId, name = "My Outfits", typeDefault = 48, version = 1),
                    outfitOneId to InventoryFolder(id = outfitOneId, parentId = myOutfitsId, name = "Cyberpunk Jacket", typeDefault = 47, version = 1),
                    outfitTwoId to InventoryFolder(id = outfitTwoId, parentId = myOutfitsId, name = "Evening Suit", typeDefault = 47, version = 1),
                    objectsFolderId to InventoryFolder(id = objectsFolderId, parentId = rootId, name = "Objects", typeDefault = 6, version = 1),
                ),
                items = mapOf(
                    cofId to listOf(
                        InventoryItem(
                            id = UUID.randomUUID(),
                            parentId = cofId,
                            name = "Cyberpunk Jacket",
                            assetType = 25,
                            invType = 8,
                            description = "",
                            assetId = outfitOneId,
                        ),
                        InventoryItem(
                            id = UUID.randomUUID(),
                            parentId = cofId,
                            name = "Leather Boots",
                            assetType = 6,
                            invType = 6,
                            description = "",
                            assetId = null,
                        ),
                    ),
                    objectsFolderId to listOf(
                        InventoryItem(
                            id = UUID.randomUUID(),
                            parentId = objectsFolderId,
                            name = "Camera HUD",
                            assetType = 6,
                            invType = 6,
                            description = "",
                            assetId = null,
                        ),
                        InventoryItem(
                            id = UUID.randomUUID(),
                            parentId = objectsFolderId,
                            name = "Hoverboard",
                            assetType = 6,
                            invType = 6,
                            description = "",
                            assetId = null,
                        ),
                    ),
                ),
                loaded = setOf(cofId, myOutfitsId, objectsFolderId),
            )
            val populatedMutes = listOf(
                MuteEntry(type = MuteType.AGENT, id = UUID.randomUUID(), name = "Spammer One"),
                MuteEntry(type = MuteType.OBJECT, id = UUID.randomUUID(), name = "Noisy Greeter"),
            )
            val cacheBytes = 12L * 1024L * 1024L
            val populatedCache = previousCacheOverview.copy(
                totalBytesUsed = cacheBytes,
                activeGridBytesUsed = cacheBytes,
                allGridsBytesUsed = cacheBytes,
            )

            setSessionFlow(host.session, "_inventory", populatedInventory)
            setSessionFlow(host.session, "_muteList", populatedMutes)
            host.cacheOverview.value = populatedCache

            lateinit var populatedInventoryModel: MetroMoreTileModel
            lateinit var emptyInventoryModel: MetroMoreTileModel

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = metroPack) {
                    populatedInventoryModel = buildMetroMoreTileModel(
                        screen = MoreScreen.INVENTORY,
                        unreadNotifications = 0,
                        unreadGroupNotices = 0,
                        regionName = null,
                        formattedBalance = "L$ 0",
                        inventory = populatedInventory,
                        onClick = {},
                    )
                    emptyInventoryModel = buildMetroMoreTileModel(
                        screen = MoreScreen.INVENTORY,
                        unreadNotifications = 0,
                        unreadGroupNotices = 0,
                        regionName = null,
                        formattedBalance = "L$ 0",
                        inventory = InventoryState(),
                        onClick = {},
                    )
                    Box(Modifier.fillMaxSize()) {
                        MoreScreen(host = host)
                    }
                }
            }
            composeRule.waitForIdle()

            // Live OUTFITS telemetry: active outfit name + saved outfits badge.
            val _ = composeRule.onNodeWithTag("more_item_outfits")
                .assertIsDisplayed()
                .assertTextContains("Cyberpunk Jacket", substring = true)
            val _ = composeRule.onNodeWithTag("more_item_outfits_badge", useUnmergedTree = true)
                .assertIsDisplayed()
                .onChild()
                .assertTextEquals("2")

            // Live BLOCKED telemetry: muted count subtitle + badge.
            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_blocked"))
            val _ = composeRule.onNodeWithTag("more_item_blocked")
                .assertIsDisplayed()
                .assertTextContains("2", substring = true)
            val _ = composeRule.onNodeWithTag("more_item_blocked_badge", useUnmergedTree = true)
                .assertIsDisplayed()
                .onChild()
                .assertTextEquals("2")

            // Live CACHE telemetry: formatted byte usage.
            val sysToggle = "more_section_toggle_system_and_account"
            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag(sysToggle))
            val _ = composeRule.onNodeWithTag(sysToggle).assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_cache"))
            val _ = composeRule.onNodeWithTag("more_item_cache")
                .assertIsDisplayed()
                .assertTextContains(AssetCacheManager.formatBytes(cacheBytes), substring = true)

            // Live INVENTORY tile model & empty fallback.
            assertEquals(4, populatedInventoryModel.badgeCount)
            assertEquals("more_item_inventory_badge", populatedInventoryModel.badgeTag)
            assertTrue(populatedInventoryModel.subtitle.contains("4"))
            assertEquals(app.getString(R.string.more_inventory_subtitle), emptyInventoryModel.subtitle)
            assertEquals(0, emptyInventoryModel.badgeCount)
            assertNull(emptyInventoryModel.badgeTag)

            // Clear live data and verify graceful static subtitle fallback & hidden badges.
            setSessionFlow(host.session, "_inventory", InventoryState())
            setSessionFlow(host.session, "_muteList", emptyList<MuteEntry>())
            host.cacheOverview.value = previousCacheOverview.copy(
                totalBytesUsed = 0L,
                activeGridBytesUsed = 0L,
                allGridsBytesUsed = 0L,
            )
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_outfits"))
            val _ = composeRule.onNodeWithTag("more_item_outfits")
                .assertIsDisplayed()
                .assertTextContains(app.getString(R.string.more_outfits_subtitle), substring = true)
            composeRule.onNodeWithTag("more_item_outfits_badge", useUnmergedTree = true).assertDoesNotExist()

            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_blocked"))
            val _ = composeRule.onNodeWithTag("more_item_blocked")
                .assertIsDisplayed()
                .assertTextContains(app.getString(R.string.more_blocked_subtitle), substring = true)
            composeRule.onNodeWithTag("more_item_blocked_badge", useUnmergedTree = true).assertDoesNotExist()

            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_cache"))
            val _ = composeRule.onNodeWithTag("more_item_cache")
                .assertIsDisplayed()
                .assertTextContains(app.getString(R.string.more_cache_subtitle), substring = true)
        } finally {
            setSessionFlow(host.session, "_inventory", previousInventory)
            setSessionFlow(host.session, "_muteList", previousMuteList)
            host.cacheOverview.value = previousCacheOverview
            host.pendingOutboxItems.value = previousOutbox
        }
    }

    @Test
    fun metroMoreHubDropsToSingleColumnOnUltraCompactWidth() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setPrivacyShieldManualEnabled(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = metroPack) {
                Box(Modifier.width(320.dp).fillMaxHeight()) {
                    MoreScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val outfitsBounds = composeRule.onNodeWithTag("more_item_outfits")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val searchBounds = composeRule.onNodeWithTag("more_item_grid_search")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected 1-column stacking at 320.dp: grid_search top (${searchBounds.top.value}) " +
                "should be >= outfits bottom (${outfitsBounds.bottom.value})",
            searchBounds.top.value >= outfitsBounds.bottom.value - 1f,
        )
        assertTrue(
            "Expected aligned left edges in 1-column layout " +
                "(${outfitsBounds.left.value} vs ${searchBounds.left.value})",
            abs(outfitsBounds.left.value - searchBounds.left.value) <= 2f,
        )
    }

    @Test
    fun metroMoreHubDropsToSingleColumnAtLargeFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setPrivacyShieldManualEnabled(false)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = metroPack) {
                    Box(Modifier.fillMaxSize()) {
                        MoreScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val outfitsBounds = composeRule.onNodeWithTag("more_item_outfits")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val searchBounds = composeRule.onNodeWithTag("more_item_grid_search")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected 1-column stacking at fontScale=1.5f: grid_search top (${searchBounds.top.value}) " +
                "should be >= outfits bottom (${outfitsBounds.bottom.value})",
            searchBounds.top.value >= outfitsBounds.bottom.value - 1f,
        )
        assertTrue(
            "Expected aligned left edges in 1-column layout at fontScale=1.5f " +
                "(${outfitsBounds.left.value} vs ${searchBounds.left.value})",
            abs(outfitsBounds.left.value - searchBounds.left.value) <= 2f,
        )
    }
}
