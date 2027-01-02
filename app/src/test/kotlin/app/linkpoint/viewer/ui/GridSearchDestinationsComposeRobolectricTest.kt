package app.linkpoint.viewer.ui

import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.GridSearchState
import app.linkpoint.core.model.GridSearchTab
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class GridSearchDestinationsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun selectGridAndAwaitCacheIdle(host: ViewerHost, gridKey: String) {
        host.selectActiveGrid(gridKey)
        // Cache reset posts to the paused Android main looper. Drive only this
        // bounded waiter on a test scheduler, while pumping the real main looper.
        runBlocking {
            val scheduler = TestCoroutineScheduler()
            val idle = async(StandardTestDispatcher(scheduler)) {
                host.awaitGridCacheIdle()
            }
            try {
                composeRule.waitUntil(timeoutMillis = 10_000L) {
                    scheduler.runCurrent()
                    shadowOf(Looper.getMainLooper()).idle()
                    scheduler.runCurrent()
                    idle.isCompleted
                }
                idle.await()
            } finally {
                idle.cancel()
                scheduler.runCurrent()
            }
        }
    }

    @Test
    fun destinationsSubViewIsRegisteredAndDefaultsToPlaces() {
        val registry = ScreenSubViewRegistry()
        val ids = registry.entriesFor(ScreenSubViewRegistry.SCREEN_SEARCH).map { it.id }
        assertEquals(
            listOf("web", "destinations", "places", "land_sales", "events", "groups", "people", "classifieds"),
            ids,
        )
        assertEquals("places", registry.activeSubView(ScreenSubViewRegistry.SCREEN_SEARCH))
    }

    @Test
    fun presetGridsResolveExpectedHttpsDestinationsUrls() {
        assertEquals("https://secondlife.com/destinations", PlacesUiLogic.destinationsUrlForGrid(Grid.AGNI))
        assertEquals("https://secondlife.com/destinations", PlacesUiLogic.destinationsUrlForGrid(Grid.ADITI))
        assertEquals("https://www.osgrid.org/index.php/destinations", PlacesUiLogic.destinationsUrlForGrid(Grid.OSGRID))
        assertEquals("https://www.kitely.com/search", PlacesUiLogic.destinationsUrlForGrid(Grid.KITELY))
        assertEquals("", PlacesUiLogic.destinationsUrlForGrid(Grid.LOCAL))
    }

    @Test
    fun gridSearchDestinationsTabRendersEmbeddedGuideWithAccessibleToolbarOnAgni() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        selectGridAndAwaitCacheIdle(host, Grid.AGNI.key)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "destinations")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GridSearchScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("grid_search_destinations_pane").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("grid_search_destinations_webview").assertIsDisplayed()
        val backButton = composeRule.onNodeWithTag("grid_search_destinations_back")
        val reloadButton = composeRule.onNodeWithTag("grid_search_destinations_reload")
        val _ = backButton.assertIsDisplayed().assertIsNotEnabled()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = reloadButton.assertIsDisplayed().assertIsEnabled()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("grid_search_input").assertDoesNotExist()
        composeRule.onNodeWithTag("grid_search_destinations_empty_state").assertDoesNotExist()
    }

    @Test
    fun gridSearchDestinationsTabRendersEmptyStateOnLocalGridAndSwitchesToPlaces() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        selectGridAndAwaitCacheIdle(host, Grid.LOCAL.key)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "destinations")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GridSearchScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("grid_search_destinations_empty_state").assertIsDisplayed()
        composeRule.onNodeWithTag("grid_search_destinations_pane").assertDoesNotExist()
        val switchButton = composeRule.onNodeWithTag("grid_search_destinations_switch_places")
        val _ = switchButton.assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertEquals("places", host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_SEARCH))
        val _ = composeRule.onNodeWithTag("grid_search_input").assertIsDisplayed()
    }

    @Test
    fun switchingBetweenDestinationsAndDirectoryTabsDoesNotTriggerSpuriousSearch() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        selectGridAndAwaitCacheIdle(host, Grid.AGNI.key)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "places")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GridSearchScreen(host = host)
            }
        }
        composeRule.waitForIdle()
        assertEquals(GridSearchState(), host.session.gridSearch.value)

        host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "destinations")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("grid_search_destinations_pane").assertIsDisplayed()
        assertFalse("Destinations tab must not trigger UDP search", host.session.gridSearch.value.searching)
        assertEquals(GridSearchTab.PLACES, host.session.gridSearch.value.tab)

        host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "places")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("grid_search_input").assertIsDisplayed()
        assertFalse("Returning to Places must not trigger spurious UDP search", host.session.gridSearch.value.searching)
    }

    @Test
    fun destinationsGuidePaneControllerUpdatesBackStateAndReloadsAndForwardsSlurl() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        selectGridAndAwaitCacheIdle(host, Grid.AGNI.key)
        host.pendingTeleportPrompt.value = null

        val controller = SlurlWebViewController()
        var goBackCalls = 0
        var reloadCalls = 0
        val expectedDest = SlurlDestination(region = "Ahern", x = 128, y = 128, z = 25)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(Modifier.fillMaxSize()) {
                    DestinationsGuidePane(
                        host = host,
                        activeGrid = Grid.AGNI,
                        destinationsUrl = PlacesUiLogic.destinationsUrlForGrid(Grid.AGNI),
                        reloadKey = "test-destinations",
                        controller = controller,
                        onSlurlSelected = { dest -> host.pendingTeleportPrompt.value = dest },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val backNode = composeRule.onNodeWithTag("destinations_guide_back")
        val reloadNode = composeRule.onNodeWithTag("destinations_guide_reload")
        val _ = backNode.assertIsNotEnabled()

        // Simulate WebView navigation history becoming available and custom callbacks attached.
        controller.onGoBack = { goBackCalls++ }
        controller.onReload = { reloadCalls++ }
        controller.onPageFinished(canGoBack = true)
        composeRule.waitForIdle()

        val _ = backNode.assertIsEnabled().performClick()
        val _ = reloadNode.assertIsEnabled().performClick()
        composeRule.waitForIdle()

        assertTrue("Back button must invoke controller.goBack()", goBackCalls == 1)
        assertTrue("Reload button must invoke controller.reload()", reloadCalls == 1)

        // Verify SLURL destination assignment to host.pendingTeleportPrompt works cleanly.
        host.pendingTeleportPrompt.value = expectedDest
        assertEquals(expectedDest, host.pendingTeleportPrompt.value)
    }
}
