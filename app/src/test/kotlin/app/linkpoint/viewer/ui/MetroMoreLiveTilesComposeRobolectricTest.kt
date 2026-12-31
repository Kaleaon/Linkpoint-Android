package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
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
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
class MetroMoreLiveTilesComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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

        // World & Assets tiles show subtitles / live region telemetry and satisfy >= 48.dp touch targets.
        val outfitsSubtitle = app.getString(R.string.more_outfits_subtitle)
        val _ = composeRule.onNodeWithTag("more_item_outfits")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assertTextContains(outfitsSubtitle, substring = true)

        val _ = composeRule.onNodeWithTag("more_item_teleport")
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
        assertEquals(
            app.resources.getQuantityString(UiComponentsR.plurals.shell_badge_unread_cd, 3, 3),
            composeRule.onNodeWithTag("more_item_notices")
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.StateDescription),
        )

        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_groups"))
        val _ = composeRule.onNodeWithTag("more_item_groups")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("more_item_groups_badge", useUnmergedTree = true)
            .assertIsDisplayed()
        assertEquals(
            app.resources.getQuantityString(UiComponentsR.plurals.shell_badge_unread_cd, 4, 4),
            composeRule.onNodeWithTag("more_item_groups")
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.StateDescription),
        )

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
        assertNull(
            composeRule.onNodeWithTag("more_item_offline_outbox")
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.StateDescription),
        )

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

        val teleportFallbackSubtitle = app.getString(R.string.more_teleport_subtitle)
        val _ = composeRule.onNodeWithTag("more_item_teleport")
            .assertIsDisplayed()
            .assertTextContains(teleportFallbackSubtitle, substring = true)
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

        // Expanded section destinations render 4 columns per row in Metro mode.
        val worldFirstRowTags = listOf(
            "more_item_inventory",
            "more_item_outfits",
            "more_item_teleport",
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

        // SYSTEM_AND_ACCOUNT starts collapsed by default and can be expanded into 4-column Metro tiles and re-collapsed.
        val sysToggle = "more_section_toggle_system_and_account"
        composeRule.onNodeWithTag("more_item_settings").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag(sysToggle))
        val _ = composeRule.onNodeWithTag(sysToggle).assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_settings"))
        val sysFirstRowTags = listOf(
            "more_item_settings",
            "more_item_cache",
            "more_item_offline_grid",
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
        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag(sysToggle))
        val _ = composeRule.onNodeWithTag(sysToggle).assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("more_item_settings").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun metroMoreTileGridEqualizesSiblingTileHeightsIncludingBlankSubtitleDeveloperSettings() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setPrivacyShieldManualEnabled(false)
        host.pendingOutboxItems.value = emptyList()
        host.setDeveloperModeEnabled(true)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = metroPack) {
                    Box(Modifier.fillMaxSize()) {
                        MoreScreen(host = host)
                    }
                }
            }
            composeRule.waitForIdle()

            // Expand SYSTEM_AND_ACCOUNT (collapsed by default). On 1024dp tablet width (4 columns)
            // with developer mode enabled, GRID_CONSOLE, MCP_AGENT, HELP_GRID_STATUS (with subtitles),
            // and DEVELOPER_SETTINGS (blank subtitle) share the second row of SYSTEM_AND_ACCOUNT.
            val _ = composeRule
                .onNodeWithTag("more_menu_list")
                .performScrollToNode(hasTestTag("more_section_toggle_system_and_account"))
            val _ = composeRule.onNodeWithTag("more_section_toggle_system_and_account").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_developer_settings"))
            val gridConsoleBounds = composeRule.onNodeWithTag("more_item_grid_console")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val mcpAgentBounds = composeRule.onNodeWithTag("more_item_mcp_agent")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val devSettingsBounds = composeRule.onNodeWithTag("more_item_developer_settings")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertTrue(
                "Expected grid_console, mcp_agent, and developer_settings in the same row " +
                    "(tops ${gridConsoleBounds.top.value}, ${mcpAgentBounds.top.value}, ${devSettingsBounds.top.value})",
                abs(gridConsoleBounds.top.value - devSettingsBounds.top.value) <= 2f &&
                    abs(mcpAgentBounds.top.value - devSettingsBounds.top.value) <= 2f,
            )
            assertTrue(
                "Expected equal tile heights in shared row " +
                    "(grid_console=${gridConsoleBounds.height.value}dp, mcp_agent=${mcpAgentBounds.height.value}dp, " +
                    "developer_settings=${devSettingsBounds.height.value}dp)",
                abs(gridConsoleBounds.height.value - devSettingsBounds.height.value) <= 1f &&
                    abs(mcpAgentBounds.height.value - devSettingsBounds.height.value) <= 1f,
            )
        } finally {
            host.setDeveloperModeEnabled(false)
        }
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
            val sharedBytes = 8L * 1024L * 1024L
            val populatedCache = previousCacheOverview.copy(
                totalBytesUsed = cacheBytes,
                activeGridBytesUsed = cacheBytes,
                allGridsBytesUsed = cacheBytes,
                sharedExternalBytesUsed = sharedBytes,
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
            assertEquals(
                app.resources.getQuantityString(UiComponentsR.plurals.outfits_folder_outfit_count, 2, 2),
                composeRule.onNodeWithTag("more_item_outfits")
                    .fetchSemanticsNode()
                    .config
                    .getOrNull(SemanticsProperties.StateDescription),
            )

            // Live BLOCKED telemetry: muted count subtitle + badge (subtitle already speaks count).
            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_blocked"))
            val _ = composeRule.onNodeWithTag("more_item_blocked")
                .assertIsDisplayed()
                .assertTextContains("2", substring = true)
            val _ = composeRule.onNodeWithTag("more_item_blocked_badge", useUnmergedTree = true)
                .assertIsDisplayed()
            assertNull(
                composeRule.onNodeWithTag("more_item_blocked")
                    .fetchSemanticsNode()
                    .config
                    .getOrNull(SemanticsProperties.StateDescription),
            )

            // Live CACHE telemetry: formatted enforced global byte usage (grids + shared external storage).
            val _ = composeRule
                .onNodeWithTag("more_menu_list")
                .performScrollToNode(hasTestTag("more_section_toggle_system_and_account"))
            val _ = composeRule.onNodeWithTag("more_section_toggle_system_and_account").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_cache"))
            val _ = composeRule.onNodeWithTag("more_item_cache")
                .assertIsDisplayed()
                .assertTextContains(AssetCacheManager.formatBytes(cacheBytes + sharedBytes), substring = true)

            // Live INVENTORY tile model & empty fallback.
            assertEquals(4, populatedInventoryModel.badgeCount)
            assertEquals("more_item_inventory_badge", populatedInventoryModel.badgeTag)
            assertNull(populatedInventoryModel.badgeContentDescription)
            assertTrue(populatedInventoryModel.subtitle.contains("4"))
            assertEquals(app.getString(R.string.more_inventory_subtitle), emptyInventoryModel.subtitle)
            assertEquals(0, emptyInventoryModel.badgeCount)
            assertNull(emptyInventoryModel.badgeTag)
            assertNull(emptyInventoryModel.badgeContentDescription)

            // Clear live data and verify graceful static subtitle fallback & hidden badges.
            setSessionFlow(host.session, "_inventory", InventoryState())
            setSessionFlow(host.session, "_muteList", emptyList<MuteEntry>())
            host.cacheOverview.value = previousCacheOverview.copy(
                totalBytesUsed = 0L,
                activeGridBytesUsed = 0L,
                allGridsBytesUsed = 0L,
                sharedExternalBytesUsed = 0L,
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
        val teleportBounds = composeRule.onNodeWithTag("more_item_teleport")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected 1-column stacking at 320.dp: teleport top (${teleportBounds.top.value}) " +
                "should be >= outfits bottom (${outfitsBounds.bottom.value})",
            teleportBounds.top.value >= outfitsBounds.bottom.value - 1f,
        )
        assertTrue(
            "Expected aligned left edges in 1-column layout " +
                "(${outfitsBounds.left.value} vs ${teleportBounds.left.value})",
            abs(outfitsBounds.left.value - teleportBounds.left.value) <= 2f,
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
        val teleportBounds = composeRule.onNodeWithTag("more_item_teleport")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected 1-column stacking at fontScale=1.5f: teleport top (${teleportBounds.top.value}) " +
                "should be >= outfits bottom (${outfitsBounds.bottom.value})",
            teleportBounds.top.value >= outfitsBounds.bottom.value - 1f,
        )
        assertTrue(
            "Expected aligned left edges in 1-column layout at fontScale=1.5f " +
                "(${outfitsBounds.left.value} vs ${teleportBounds.left.value})",
            abs(outfitsBounds.left.value - teleportBounds.left.value) <= 2f,
        )
    }

    private fun getTextLayoutResult(tag: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        val action = composeRule.onNodeWithTag(tag)
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsActions.GetTextLayoutResult)
        assertTrue("Expected GetTextLayoutResult action on $tag", action != null)
        val invoked = action?.action?.invoke(results) == true
        assertTrue("Expected GetTextLayoutResult to populate results for $tag", invoked && results.isNotEmpty())
        return results.first()
    }

    @Test
    fun metroInlineSubscreenHeaderUsesLightLowercaseTypographyAndSingleLineWithoutOverlap() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val expectedTitle = app.getString(MoreScreen.AVATAR_RENDER_SETTINGS.labelRes).lowercase()
        var returnedDestination: NavDestination? = null

        try {
            host.pendingMoreNavigation.value = 9201L to MoreScreen.AVATAR_RENDER_SETTINGS.name
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = metroPack) {
                    Box(Modifier.width(360.dp).fillMaxHeight()) {
                        MoreScreen(
                            host = host,
                            returnDestination = NavDestination.WORLD,
                            onReturnToDestination = { returnedDestination = it },
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val titleNode = composeRule.onNodeWithTag("more_subscreen_title")
            val _ = titleNode
                .assertIsDisplayed()
                .assertTextEquals(expectedTitle)
            assertTrue(
                "Expected heading semantics on more_subscreen_title",
                titleNode.fetchSemanticsNode().config.contains(SemanticsProperties.Heading),
            )

            val layoutResult = getTextLayoutResult("more_subscreen_title")
            assertEquals("Expected single-line Metro inline subscreen title", 1, layoutResult.lineCount)
            assertEquals(FontWeight.Light, layoutResult.layoutInput.style.fontWeight)
            assertEquals(metroPack.headerLetterSpacing.sp, layoutResult.layoutInput.style.letterSpacing)

            val backBounds = composeRule.onNodeWithTag("more_back_button")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()
            val titleBounds = titleNode.getUnclippedBoundsInRoot()
            val chipBounds = composeRule.onNodeWithTag("more_return_tab_chip")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()

            assertTrue(
                "Expected more_subscreen_title (${titleBounds.left.value}dp) not to overlap more_back_button (${backBounds.right.value}dp)",
                backBounds.right.value <= titleBounds.left.value + 1f,
            )
            assertTrue(
                "Expected more_subscreen_title (${titleBounds.right.value}dp) not to overlap more_return_tab_chip (${chipBounds.left.value}dp)",
                titleBounds.right.value <= chipBounds.left.value + 1f,
            )
            assertTrue(
                "Expected more_return_tab_chip (${chipBounds.right.value}dp) to stay within 360dp width",
                chipBounds.right.value <= 361f,
            )

            val _ = composeRule.onNodeWithTag("more_return_tab_chip").performClick()
            composeRule.waitForIdle()
            assertEquals(NavDestination.WORLD, returnedDestination)
        } finally {
            host.pendingMoreNavigation.value = null
        }
    }

    @Test
    fun metroInlineSubscreenHeaderEllipsizesAtLargeFontScaleWithoutClippingReturnChip() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        try {
            host.pendingMoreNavigation.value = 9202L to MoreScreen.AVATAR_RENDER_SETTINGS.name
            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = 1.5f),
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = metroPack) {
                        Box(Modifier.width(360.dp).fillMaxHeight()) {
                            MoreScreen(
                                host = host,
                                returnDestination = NavDestination.WORLD,
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val titleNode = composeRule.onNodeWithTag("more_subscreen_title")
            val _ = titleNode.assertIsDisplayed()
            val layoutResult = getTextLayoutResult("more_subscreen_title")
            assertEquals("Expected single-line Metro title at fontScale=1.5f", 1, layoutResult.lineCount)

            val backBounds = composeRule.onNodeWithTag("more_back_button")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()
            val titleBounds = titleNode.getUnclippedBoundsInRoot()
            val chipBounds = composeRule.onNodeWithTag("more_return_tab_chip")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()

            assertTrue(
                "Expected title (${titleBounds.left.value}dp) clear of back button (${backBounds.right.value}dp) at fontScale=1.5f",
                backBounds.right.value <= titleBounds.left.value + 1f,
            )
            assertTrue(
                "Expected title (${titleBounds.right.value}dp) clear of return chip (${chipBounds.left.value}dp) at fontScale=1.5f",
                titleBounds.right.value <= chipBounds.left.value + 1f,
            )
            assertTrue(
                "Expected return chip (${chipBounds.right.value}dp) unclipped inside 360dp at fontScale=1.5f",
                chipBounds.right.value <= 361f,
            )
        } finally {
            host.pendingMoreNavigation.value = null
        }
    }

    @Test
    fun nonMetroInlineSubscreenHeaderKeepsSingleLineTitleAndBackNavigation() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val expectedTitle = app.getString(MoreScreen.AVATAR_RENDER_SETTINGS.labelRes)
        var activePack by mutableStateOf(LayoutPacks.SWISS)

        try {
            host.pendingMoreNavigation.value = 9203L to MoreScreen.AVATAR_RENDER_SETTINGS.name
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                    Box(Modifier.width(360.dp).fillMaxHeight()) {
                        MoreScreen(host = host)
                    }
                }
            }
            composeRule.waitForIdle()

            // Verify LayoutPacks.SWISS inline header.
            val swissTitleNode = composeRule.onNodeWithTag("more_subscreen_title")
            val _ = swissTitleNode
                .assertIsDisplayed()
                .assertTextEquals(expectedTitle)
            assertTrue(
                "Expected heading semantics on SWISS more_subscreen_title",
                swissTitleNode.fetchSemanticsNode().config.contains(SemanticsProperties.Heading),
            )
            assertEquals(1, getTextLayoutResult("more_subscreen_title").lineCount)
            composeRule.onNodeWithTag("more_return_tab_chip").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("more_back_button")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("more_subscreen_title").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("more_menu_list").assertIsDisplayed()

            // Verify LayoutPacks.MAC_AQUA inline header.
            composeRule.runOnIdle {
                activePack = LayoutPacks.MAC_AQUA
                host.pendingMoreNavigation.value = 9204L to MoreScreen.AVATAR_RENDER_SETTINGS.name
            }
            composeRule.waitForIdle()

            val aquaTitleNode = composeRule.onNodeWithTag("more_subscreen_title")
            val _ = aquaTitleNode
                .assertIsDisplayed()
                .assertTextEquals(expectedTitle)
            assertEquals(1, getTextLayoutResult("more_subscreen_title").lineCount)
            val _ = composeRule.onNodeWithTag("more_back_button")
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("more_subscreen_title").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("more_menu_list").assertIsDisplayed()
        } finally {
            host.pendingMoreNavigation.value = null
        }
    }

    private fun collectTileTextLayoutResults(tileTag: String): List<Pair<String, TextLayoutResult>> {
        val rootNode = composeRule.onNodeWithTag(tileTag, useUnmergedTree = true).fetchSemanticsNode()
        val collected = mutableListOf<Pair<String, TextLayoutResult>>()

        fun walk(node: SemanticsNode) {
            val action = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)
            if (action != null) {
                val results = mutableListOf<TextLayoutResult>()
                if (action.action?.invoke(results) == true && results.isNotEmpty()) {
                    val label = node.config.getOrNull(SemanticsProperties.Text)
                        ?.joinToString(separator = " ") { it.text }
                        .orEmpty()
                    results.forEach { collected += label to it }
                }
            }
            node.children.forEach(::walk)
        }
        walk(rootNode)
        return collected
    }

    private fun assertTileUnclippedAndMeetsTouchFloor(tileTag: String) {
        val _ = composeRule.onNodeWithTag(tileTag)
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(96.dp)
        val layouts = collectTileTextLayoutResults(tileTag)
        assertTrue("Expected text layout results on $tileTag", layouts.isNotEmpty())
        layouts.forEach { (text, layout) ->
            val lastLineEllipsized = layout.lineCount > 0 && layout.isLineEllipsized(layout.lineCount - 1)
            val lineOverflowsBoxWidth = (0 until layout.lineCount).any { line ->
                layout.getLineRight(line) > layout.size.width + 1f
            }
            assertTrue(
                "Expected unclipped text on $tileTag ('$text', input='${layout.layoutInput.text}', " +
                    "lines=${layout.lineCount}, didOverflowHeight=${layout.didOverflowHeight}, " +
                    "ellipsized=$lastLineEllipsized, lineOverflowsBoxWidth=$lineOverflowsBoxWidth, " +
                    "size=${layout.size})",
                !layout.didOverflowHeight && !lastLineEllipsized && !lineOverflowsBoxWidth,
            )
        }
    }

    private fun assertRowTilesEqualHeight(rowTags: List<String>) {
        val bounds = rowTags.map { tag ->
            tag to composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
        }
        val firstTop = bounds.first().second.top.value
        val firstHeight = bounds.first().second.height.value
        bounds.forEach { (tag, rect) ->
            assertTrue(
                "Expected $tag in same row as ${bounds.first().first} " +
                    "(top=${rect.top.value}, expected ~$firstTop)",
                abs(rect.top.value - firstTop) <= 2f,
            )
            assertTrue(
                "Expected equalized row height for $tag (${rect.height.value}dp vs ${firstHeight}dp)",
                abs(rect.height.value - firstHeight) <= 1f,
            )
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h800dp")
    fun metroMoreLiveTilesWrapSubtitlesWithoutEllipsisAndEqualizeRowHeightsOnCompactPhone360dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setPrivacyShieldManualEnabled(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = metroPack) {
                Box(Modifier.fillMaxSize()) {
                    MoreScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val worldRows = listOf(
            listOf("more_item_inventory", "more_item_outfits"),
            listOf("more_item_places", "more_item_area_search"),
            listOf("more_item_parcel", "more_item_my_land"),
            listOf("more_item_gestures", "more_item_asset_upload"),
            listOf("more_item_controls", "more_item_sound"),
            listOf("more_item_performance_deck", "more_item_asset_blacklist"),
        )
        worldRows.forEach { rowTags ->
            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag(rowTags.first()))
            rowTags.forEach(::assertTileUnclippedAndMeetsTouchFloor)
            assertRowTilesEqualHeight(rowTags)
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun metroMoreLiveTilesWrapSubtitlesWithoutEllipsisAndEqualizeRowsOnTablet1024dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setPrivacyShieldManualEnabled(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = metroPack) {
                Box(Modifier.fillMaxSize()) {
                    MoreScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val tabletRows = listOf(
            listOf("more_item_inventory", "more_item_outfits", "more_item_places", "more_item_area_search"),
            listOf("more_item_parcel", "more_item_my_land", "more_item_gestures", "more_item_asset_upload"),
            listOf("more_item_controls", "more_item_sound", "more_item_performance_deck", "more_item_asset_blacklist"),
        )
        tabletRows.forEach { rowTags ->
            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag(rowTags.first()))
            rowTags.forEach(::assertTileUnclippedAndMeetsTouchFloor)
            assertRowTilesEqualHeight(rowTags)
        }

        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_notices"))
        val socialFirstRow = listOf(
            "more_item_profile",
            "more_item_groups",
            "more_item_notices",
            "more_item_transactions",
        )
        socialFirstRow.forEach(::assertTileUnclippedAndMeetsTouchFloor)
        assertRowTilesEqualHeight(socialFirstRow)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun metroMoreLiveTilesWrapSubtitlesWithoutEllipsisInTabletTwoPaneSplit() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setPrivacyShieldManualEnabled(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = metroPack) {
                NonWorldSplitHost(
                    host = host,
                    destination = NavDestination.MORE,
                    splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                    posture = WindowPostureState.FLAT,
                    containerOriginInWindow = Offset.Zero,
                    containerWidthPx = 1024f,
                    containerHeightPx = 768f,
                    paneMode = PersistentSidePaneMode.BOTH,
                    onCyclePaneMode = {},
                    onSelectPaneMode = {},
                    sidePaneVisible = true,
                ) {
                    MoreScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val splitRows = listOf(
            listOf("more_item_inventory", "more_item_outfits"),
            listOf("more_item_places", "more_item_area_search"),
            listOf("more_item_parcel", "more_item_my_land"),
            listOf("more_item_gestures", "more_item_asset_upload"),
        )
        splitRows.forEach { rowTags ->
            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag(rowTags.first()))
            rowTags.forEach(::assertTileUnclippedAndMeetsTouchFloor)
            assertRowTilesEqualHeight(rowTags)
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun metroMoreHubKeepsTwoColumnsUnderComfortableDensityAt360dpAndStepsDownOnExtremePadding() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setPrivacyShieldManualEnabled(false)
        val comfortableTokens = LookResolver.densityTokensFor(DensityProfile.COMFORTABLE)
        var activeTokens by mutableStateOf(comfortableTokens)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = metroPack) {
                val updatedLook = LocalLinkpointLook.current.copy(densityTokens = activeTokens)
                CompositionLocalProvider(
                    LocalLinkpointLook provides updatedLook,
                    LocalLinkpointDensity provides activeTokens,
                ) {
                    Box(Modifier.fillMaxSize()) {
                        MoreScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val inventoryBounds = composeRule.onNodeWithTag("more_item_inventory")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(96.dp)
            .getUnclippedBoundsInRoot()
        val outfitsBounds = composeRule.onNodeWithTag("more_item_outfits")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(96.dp)
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected 2-column row under COMFORTABLE density at 360dp: " +
                "outfits top (${outfitsBounds.top.value}) should match inventory top (${inventoryBounds.top.value})",
            abs(outfitsBounds.top.value - inventoryBounds.top.value) <= 2f,
        )
        assertTrue(
            "Expected outfits (${outfitsBounds.left.value}) to the right of inventory (${inventoryBounds.right.value}) " +
                "in 2-column COMFORTABLE layout at 360dp",
            outfitsBounds.left.value >= inventoryBounds.right.value - 1f,
        )

        // Extreme padding tokens still step down to 1 column when remaining text width falls below 80dp.
        composeRule.runOnUiThread {
            activeTokens = comfortableTokens.copy(cardPadding = 40.dp)
        }
        composeRule.waitForIdle()

        val stackedOutfitsBounds = composeRule.onNodeWithTag("more_item_inventory")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val stackedPlacesBounds = composeRule.onNodeWithTag("more_item_outfits")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected 1-column step-down under extreme padding at 360dp: " +
                "places top (${stackedPlacesBounds.top.value}) >= outfits bottom (${stackedOutfitsBounds.bottom.value})",
            stackedPlacesBounds.top.value >= stackedOutfitsBounds.bottom.value - 1f,
        )
        assertTrue(
            "Expected aligned left edges under extreme padding step-down " +
                "(${stackedOutfitsBounds.left.value} vs ${stackedPlacesBounds.left.value})",
            abs(stackedOutfitsBounds.left.value - stackedPlacesBounds.left.value) <= 2f,
        )
    }

    @Test
    fun metroMoreLiveTilesExposeSemanticBadgeStateDescriptionsWithoutBareNumericMerging() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousInventory = host.session.inventory.value
        val previousMuteList = host.session.muteList.value
        val previousNotifications = host.session.notifications.value
        val previousUnreadNoticeCount = host.session.unreadNoticeCount.value
        val previousOutbox = host.pendingOutboxItems.value

        try {
            host.setPrivacyShieldManualEnabled(false)
            host.prefs.gridKey = Grid.AGNI.key
            host.prefs.rememberedName = "Alice Resident"
            val scope = host.activeAccountKey()
            val outboxItem =
                (host.offlineOutboxStore.enqueueNotecardDraft(scope, "Sync Note", "", "Pending body") as OfflineOutboxResult.Ok).value
            host.pendingOutboxItems.value = listOf(outboxItem)

            val rootId = UUID.randomUUID()
            val cofId = UUID.randomUUID()
            val myOutfitsId = UUID.randomUUID()
            val outfitOneId = UUID.randomUUID()
            val outfitTwoId = UUID.randomUUID()
            val objectsFolderId = UUID.randomUUID()

            val inventoryWithSavedOutfits = InventoryState(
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
            val inventoryWithWornItemsOnly = InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(id = rootId, parentId = null, name = "My Inventory", typeDefault = 8, version = 1),
                    cofId to InventoryFolder(id = cofId, parentId = rootId, name = "Current Outfit", typeDefault = 46, version = 1),
                ),
                items = mapOf(
                    cofId to listOf(
                        InventoryItem(
                            id = UUID.randomUUID(),
                            parentId = cofId,
                            name = "Leather Boots",
                            assetType = 6,
                            invType = 6,
                            description = "",
                            assetId = null,
                        ),
                        InventoryItem(
                            id = UUID.randomUUID(),
                            parentId = cofId,
                            name = "Trench Coat",
                            assetType = 6,
                            invType = 6,
                            description = "",
                            assetId = null,
                        ),
                    ),
                ),
                loaded = setOf(cofId),
            )

            setSessionFlow(host.session, "_inventory", inventoryWithSavedOutfits)
            setSessionFlow(
                host.session,
                "_muteList",
                listOf(
                    MuteEntry(type = MuteType.AGENT, id = UUID.randomUUID(), name = "Spammer One"),
                    MuteEntry(type = MuteType.OBJECT, id = UUID.randomUUID(), name = "Noisy Greeter"),
                ),
            )
            setSessionFlow(host.session, "_unreadNoticeCount", 120)
            setSessionFlow(
                host.session,
                "_notifications",
                (1..3).map { idx ->
                    NotificationRecord(
                        id = "sem-n-$idx",
                        category = NotificationCategory.ALERTS,
                        kind = NotificationKind.SIMULATOR_ALERT,
                        title = "Alert $idx",
                        body = "Body $idx",
                        timestampMs = 1_700_000_000_000L + idx,
                        status = NotificationStatus.UNREAD,
                    )
                },
            )

            // Hide INVENTORY and CHAT from visible nav destinations so MoreScreen.INVENTORY and
            // hidden primary NavDestination.CHAT render in Metro sections.
            val visibleWithoutInventoryOrChat = listOf(NavDestination.WORLD, NavDestination.FRIENDS, NavDestination.MORE)
            var destinationBadges by mutableStateOf(mapOf(NavDestination.CHAT to 7))

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = metroPack) {
                    Box(Modifier.fillMaxSize()) {
                        MoreScreen(
                            host = host,
                            visibleNavDestinations = visibleWithoutInventoryOrChat,
                            destinationBadges = destinationBadges,
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            fun tileMergedText(tag: String): List<String> = composeRule.onNodeWithTag(tag)
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.Text)
                ?.map { it.text }
                .orEmpty()

            fun tileStateDescription(tag: String): String? = composeRule.onNodeWithTag(tag)
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.StateDescription)

            // Outfits with saved outfits announces localized outfit count via stateDescription and excludes bare "2".
            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_outfits"))
            val _ = composeRule.onNodeWithTag("more_item_outfits_badge", useUnmergedTree = true).assertIsDisplayed()
            assertEquals(
                app.resources.getQuantityString(UiComponentsR.plurals.outfits_folder_outfit_count, 2, 2),
                tileStateDescription("more_item_outfits"),
            )
            assertFalse(
                "Expected Outfits merged text not to include bare badge count '2'",
                "2" in tileMergedText("more_item_outfits"),
            )

            // Inventory subtitle already speaks item count -> no stateDescription and no bare "4".
            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_inventory"))
            val _ = composeRule.onNodeWithTag("more_item_inventory_badge", useUnmergedTree = true).assertIsDisplayed()
            assertNull(tileStateDescription("more_item_inventory"))
            assertFalse(
                "Expected Inventory merged text not to include bare badge count '4'",
                "4" in tileMergedText("more_item_inventory"),
            )

            // Groups (> 99 badge) displays visual badge while announcing full 120 count via stateDescription.
            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_groups"))
            val _ = composeRule.onNodeWithTag("more_item_groups_badge", useUnmergedTree = true).assertIsDisplayed()
            assertEquals(
                app.resources.getQuantityString(UiComponentsR.plurals.shell_badge_unread_cd, 120, 120),
                tileStateDescription("more_item_groups"),
            )
            assertFalse(
                "Expected Groups merged text not to include bare '99+' badge text",
                "99+" in tileMergedText("more_item_groups"),
            )

            // Notices announces localized unread count via stateDescription and excludes bare "3".
            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_notices"))
            val _ = composeRule.onNodeWithTag("more_item_notices_badge", useUnmergedTree = true).assertIsDisplayed()
            assertEquals(
                app.resources.getQuantityString(UiComponentsR.plurals.shell_badge_unread_cd, 3, 3),
                tileStateDescription("more_item_notices"),
            )
            assertFalse(
                "Expected Notices merged text not to include bare badge count '3'",
                "3" in tileMergedText("more_item_notices"),
            )

            // Blocked subtitle already speaks muted count -> no stateDescription and no bare "2".
            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_blocked"))
            val _ = composeRule.onNodeWithTag("more_item_blocked_badge", useUnmergedTree = true).assertIsDisplayed()
            assertNull(tileStateDescription("more_item_blocked"))
            assertFalse(
                "Expected Blocked merged text not to include bare badge count '2'",
                "2" in tileMergedText("more_item_blocked"),
            )

            // Offline Outbox subtitle already speaks pending count -> no stateDescription and no bare "1".
            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_offline_outbox"))
            val _ = composeRule.onNodeWithTag("more_item_offline_outbox_badge", useUnmergedTree = true).assertIsDisplayed()
            assertNull(tileStateDescription("more_item_offline_outbox"))
            assertFalse(
                "Expected Offline Outbox merged text not to include bare badge count '1'",
                "1" in tileMergedText("more_item_offline_outbox"),
            )

            // Hidden primary destination (CHAT) announces localized unread count via stateDescription and excludes bare "7".
            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_nav_chat"))
            val _ = composeRule.onNodeWithTag("more_item_nav_chat_badge", useUnmergedTree = true).assertIsDisplayed()
            assertEquals(
                app.resources.getQuantityString(UiComponentsR.plurals.shell_badge_unread_cd, 7, 7),
                tileStateDescription("more_item_nav_chat"),
            )
            assertFalse(
                "Expected hidden primary Chat merged text not to include bare badge count '7'",
                "7" in tileMergedText("more_item_nav_chat"),
            )

            // Outfits with 0 saved outfits and worn items repeats wornItemCount in subtitle -> omit stateDescription.
            // Notices with 0 unread and hidden primary CHAT with 0 unread -> omit stateDescription.
            setSessionFlow(host.session, "_inventory", inventoryWithWornItemsOnly)
            setSessionFlow(host.session, "_notifications", emptyList<NotificationRecord>())
            composeRule.runOnUiThread { destinationBadges = emptyMap() }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_outfits"))
            val _ = composeRule.onNodeWithTag("more_item_outfits_badge", useUnmergedTree = true).assertIsDisplayed()
            assertNull(tileStateDescription("more_item_outfits"))
            assertFalse(
                "Expected Outfits worn-only merged text not to include bare badge count '2'",
                "2" in tileMergedText("more_item_outfits"),
            )

            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_nav_chat"))
            composeRule.onNodeWithTag("more_item_nav_chat_badge", useUnmergedTree = true).assertDoesNotExist()
            assertNull(tileStateDescription("more_item_nav_chat"))

            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_notices"))
            composeRule.onNodeWithTag("more_item_notices_badge", useUnmergedTree = true).assertDoesNotExist()
            assertNull(tileStateDescription("more_item_notices"))
        } finally {
            setSessionFlow(host.session, "_inventory", previousInventory)
            setSessionFlow(host.session, "_muteList", previousMuteList)
            setSessionFlow(host.session, "_notifications", previousNotifications)
            setSessionFlow(host.session, "_unreadNoticeCount", previousUnreadNoticeCount)
            host.pendingOutboxItems.value = previousOutbox
        }
    }

    private fun captureNodeBitmap(
        rootView: View,
        tag: String,
    ): Bitmap {
        composeRule.waitForIdle()
        val bounds = composeRule.onNodeWithTag(tag)
            .fetchSemanticsNode()
            .boundsInRoot
        val fullBitmap = createBitmap(
            width = rootView.width.coerceAtLeast(1),
            height = rootView.height.coerceAtLeast(1),
            config = Bitmap.Config.ARGB_8888,
        )
        composeRule.runOnIdle {
            rootView.draw(Canvas(fullBitmap))
        }
        val left = bounds.left.roundToInt().coerceIn(0, fullBitmap.width - 1)
        val top = bounds.top.roundToInt().coerceIn(0, fullBitmap.height - 1)
        val width = bounds.width.roundToInt().coerceIn(1, fullBitmap.width - left)
        val height = bounds.height.roundToInt().coerceIn(1, fullBitmap.height - top)
        return Bitmap.createBitmap(fullBitmap, left, top, width, height)
    }

    private fun Bitmap.diffPixelCount(other: Bitmap): Int {
        assertEquals("Bitmap widths must match", width, other.width)
        assertEquals("Bitmap heights must match", height, other.height)
        val pixelsA = IntArray(width * height)
        val pixelsB = IntArray(width * height)
        getPixels(pixelsA, 0, width, 0, 0, width, height)
        other.getPixels(pixelsB, 0, width, 0, 0, width, height)
        var diff = 0
        for (i in pixelsA.indices) {
            if (pixelsA[i] != pixelsB[i]) diff++
        }
        return diff
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun metroMoreLiveTilesExposeButtonSemanticsSingleAudioTapAndHoverFeedback() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setPrivacyShieldManualEnabled(false)
        val capturedSounds = mutableListOf<UiInteractionSound>()
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalUiAudioFeedback provides { capturedSounds += it }) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = metroPack) {
                    Box(Modifier.fillMaxSize()) {
                        MoreScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val outfitsTile = composeRule.onNodeWithTag("more_item_outfits")
        val _ = outfitsTile
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(96.dp)

        // Button semantics are preserved on the outer ThemedSurface.
        val semanticsRole = outfitsTile.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role)
        assertEquals(Role.Button, semanticsRole)

        // Pointer hover renders a visible state layer and resets cleanly on exit.
        val beforeHover = captureNodeBitmap(rootView, "more_item_outfits")
        val _ = outfitsTile.performMouseInput { enter(center) }
        composeRule.waitForIdle()
        val duringHover = captureNodeBitmap(rootView, "more_item_outfits")
        assertTrue(
            "Expected Metro live tile to render visible hover feedback via ThemedSurface",
            beforeHover.diffPixelCount(duringHover) > 0,
        )
        val _ = outfitsTile.performMouseInput { exit() }
        composeRule.waitForIdle()
        val afterHover = captureNodeBitmap(rootView, "more_item_outfits")
        assertEquals(
            "Expected Metro live tile hover feedback to reset cleanly on pointer exit",
            0,
            beforeHover.diffPixelCount(afterHover),
        )

        // Clicking plays exactly one BUTTON_TAP sound via ThemedClickableSurface (no double audio).
        val _ = outfitsTile.performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), capturedSounds)
    }

    @Test
    fun metroMoreLiveTilesRenderInHighContrastWithElevatedSubtitleTextFloor() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setPrivacyShieldManualEnabled(false)
        setSessionFlow(host.session, "_region", sampleRegion("Ahern"))
        var observedTextFloor = 0.0
        var observedPairs: List<Pair<androidx.compose.ui.graphics.Color, androidx.compose.ui.graphics.Color>> = emptyList()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = metroPack,
                highContrastOverride = true,
            ) {
                observedTextFloor = LocalLinkpointLook.current.textFloor
                observedPairs = metroMoreTileColorPairs(MaterialTheme.colorScheme)
                Box(Modifier.fillMaxSize()) {
                    MoreScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(ColorContrast.WCAG_HIGH_CONTRAST_TEXT, observedTextFloor, 1e-6)
        assertEquals(4, observedPairs.size)

        val outfitsSubtitle = app.getString(R.string.more_outfits_subtitle)
        val _ = composeRule.onNodeWithTag("more_item_outfits")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(96.dp)
            .assertTextContains(outfitsSubtitle, substring = true)

        val _ = composeRule.onNodeWithTag("more_item_places")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(96.dp)
            .assertTextContains("Ahern", substring = true)

        // Verify subtitle Text style colors resolved in the composition meet the 7.0:1 High Contrast floor.
        val outfitsLayouts = collectTileTextLayoutResults("more_item_outfits")
        val subtitleLayout = outfitsLayouts.firstOrNull { (text, _) -> text == outfitsSubtitle }?.second
        assertTrue("Expected subtitle text layout for more_item_outfits", subtitleLayout != null)
        val subtitleColor = subtitleLayout!!.layoutInput.style.color
        val (tileBackground, _) = observedPairs.first()
        val subtitleContrast = ColorContrast.contrastRatio(subtitleColor, tileBackground.copy(alpha = 1f))
        assertTrue(
            "Expected High Contrast Metro tile subtitle contrast >= ${ColorContrast.WCAG_HIGH_CONTRAST_TEXT}, got $subtitleContrast",
            subtitleContrast >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
        )
    }
}
