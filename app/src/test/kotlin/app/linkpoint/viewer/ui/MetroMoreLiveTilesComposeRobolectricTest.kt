package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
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
}
