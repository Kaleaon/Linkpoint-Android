package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.DirLandResult
import app.linkpoint.core.model.DirPeopleResult
import app.linkpoint.core.model.DirPlaceResult
import app.linkpoint.core.model.GridSearchState
import app.linkpoint.core.model.GridSearchTab
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class GridSearchParcelTeleportComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun seedGridSearchState(session: ViewerSession, state: GridSearchState) {
        val field = ViewerSession::class.java.getDeclaredField("_gridSearch")
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<GridSearchState>
        flow.value = state
    }

    @Test
    fun searchResultCardRendersSecondaryTeleportButtonBesideInspectAndDispatchesCallbacks() {
        var inspectClicks = 0
        var teleportClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SearchResultCard(
                    title = "Caledon Oxbridge University",
                    subtitle = "Traffic: 4820",
                    actionLabel = "Inspect",
                    onAction = { inspectClicks++ },
                    secondaryActionLabel = "Teleport",
                    onSecondaryAction = { teleportClicks++ },
                    secondaryActionTestTag = "grid_search_place_row_teleport",
                )
            }
        }

        val inspectNode = composeRule.onNodeWithContentDescription("Inspect, Caledon Oxbridge University")
        val _ = inspectNode.assertIsDisplayed()
        val _ = inspectNode.assertHeightIsAtLeast(48.dp)
        val _ = inspectNode.assertIsEnabled()

        val teleportNode = composeRule.onNodeWithTag("grid_search_place_row_teleport")
        val _ = teleportNode.assertIsDisplayed()
        val _ = teleportNode.assertHeightIsAtLeast(48.dp)
        val _ = teleportNode.assertIsEnabled()
        val _ = teleportNode.assertContentDescriptionContains("Teleport", substring = true)
        val _ = teleportNode.assertContentDescriptionContains("Caledon Oxbridge University", substring = true)

        val _ = teleportNode.performClick()
        val _ = inspectNode.performClick()
        composeRule.waitForIdle()

        assertEquals(1, teleportClicks)
        assertEquals(1, inspectClicks)
    }

    @Test
    fun searchResultCardShowsInlineLoadingWhenSecondaryActionIsLoadingAndRespectsDisabledState() {
        var teleportClicks = 0
        composeRule.mainClock.autoAdvance = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), decorativeMotionAllowed = false) {
                SearchResultCard(
                    title = "Ahern Welcome Area",
                    subtitle = "Traffic: 3210",
                    actionLabel = "Inspect",
                    onAction = {},
                    secondaryActionLabel = "Teleport",
                    onSecondaryAction = { teleportClicks++ },
                    secondaryIsLoading = true,
                    secondaryActionTestTag = "grid_search_place_row_teleport",
                )
            }
        }
        composeRule.mainClock.advanceTimeByFrame()

        val loadingNode = composeRule.onNodeWithTag("grid_search_result_loading")
        val _ = loadingNode.assertIsDisplayed()
        val _ = loadingNode.assertIsNotEnabled()
        val _ = loadingNode.assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("grid_search_place_row_teleport").assertDoesNotExist()
        assertEquals(0, teleportClicks)
    }

    @Test
    fun searchResultCardDisablesSecondaryButtonWhenSecondaryEnabledIsFalse() {
        var teleportClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SearchResultCard(
                    title = "London City",
                    subtitle = "Traffic: 2940 · For Sale",
                    actionLabel = "Inspect",
                    onAction = {},
                    secondaryActionLabel = "Teleport",
                    onSecondaryAction = { teleportClicks++ },
                    secondaryEnabled = false,
                    secondaryActionTestTag = "grid_search_place_row_teleport",
                )
            }
        }

        val teleportNode = composeRule.onNodeWithTag("grid_search_place_row_teleport")
        val _ = teleportNode.assertIsDisplayed()
        val _ = teleportNode.assertIsNotEnabled()
        val _ = teleportNode.performClick()
        composeRule.waitForIdle()
        assertEquals(0, teleportClicks)
    }

    @Test
    fun gridSearchPlacesTabRendersRowTeleportButtonDisabledWhileDisconnected() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        assertEquals(ConnectionState.DISCONNECTED, app.host.session.state.value)
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "places")
        seedGridSearchState(
            app.host.session,
            GridSearchState(
                tab = GridSearchTab.PLACES,
                query = "Oxbridge",
                hasSearched = true,
                places = listOf(
                    DirPlaceResult(
                        parcelId = UUID.randomUUID(),
                        name = "Caledon Oxbridge University",
                        forSale = false,
                        auction = false,
                        dwell = 4820f,
                    ),
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GridSearchScreen(app.host)
            }
        }

        val teleportBtn = composeRule.onNodeWithTag("grid_search_place_row_teleport")
        val _ = teleportBtn.assertIsDisplayed()
        val _ = teleportBtn.assertHeightIsAtLeast(48.dp)
        val _ = teleportBtn.assertIsNotEnabled()
        val _ = teleportBtn.assertContentDescriptionContains("Caledon Oxbridge University", substring = true)
    }

    @Test
    fun gridSearchLandSalesTabRendersRowTeleportButtonDisabledWhileDisconnected() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        assertEquals(ConnectionState.DISCONNECTED, app.host.session.state.value)
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "land_sales")
        seedGridSearchState(
            app.host.session,
            GridSearchState(
                tab = GridSearchTab.LAND_SALES,
                query = "",
                hasSearched = true,
                landSales = listOf(
                    DirLandResult(
                        parcelId = UUID.randomUUID(),
                        name = "Bay City Fairgrounds",
                        auction = true,
                        forSale = true,
                        salePrice = 12500,
                        actualArea = 1024,
                    ),
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GridSearchScreen(app.host)
            }
        }

        val teleportBtn = composeRule.onNodeWithTag("grid_search_land_row_teleport")
        val _ = teleportBtn.assertIsDisplayed()
        val _ = teleportBtn.assertHeightIsAtLeast(48.dp)
        val _ = teleportBtn.assertIsNotEnabled()
        val _ = teleportBtn.assertContentDescriptionContains("Bay City Fairgrounds", substring = true)
    }

    @Test
    fun gridSearchPeopleTabDoesNotRenderParcelRowTeleportButtons() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "people")
        seedGridSearchState(
            app.host.session,
            GridSearchState(
                tab = GridSearchTab.PEOPLE,
                query = "Linden",
                hasSearched = true,
                people = listOf(
                    DirPeopleResult(
                        agentId = UUID.randomUUID(),
                        firstName = "Governor",
                        lastName = "Linden",
                        online = true,
                    ),
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GridSearchScreen(app.host)
            }
        }

        composeRule.onNodeWithTag("grid_search_place_row_teleport").assertDoesNotExist()
        composeRule.onNodeWithTag("grid_search_land_row_teleport").assertDoesNotExist()
    }

    @Test
    fun searchResultCardContainerIsNotClickableAndOnlyActionButtonsReceiveClicks() {
        var inspectClicks = 0
        var teleportClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SearchResultCard(
                    title = "Caledon Oxbridge University",
                    subtitle = "Traffic: 4820",
                    actionLabel = "Inspect",
                    onAction = { inspectClicks++ },
                    secondaryActionLabel = "Teleport",
                    onSecondaryAction = { teleportClicks++ },
                    secondaryActionTestTag = "grid_search_place_row_teleport",
                )
            }
        }

        // Only the two explicit action buttons should be clickable (no outer clickable card surface).
        val clickableNodes = composeRule.onAllNodes(hasClickAction()).fetchSemanticsNodes()
        assertEquals(2, clickableNodes.size)
        val _ = composeRule.onNodeWithText("Caledon Oxbridge University").assertHasNoClickAction()
        val _ = composeRule.onNodeWithText("Caledon Oxbridge University").performClick()
        composeRule.waitForIdle()
        assertEquals(0, inspectClicks)
        assertEquals(0, teleportClicks)
    }

    @Test
    fun searchResultCardWrapsLongTitleAndSubtitleAt320dpAnd2xFontScale() {
        val longTitle = "Caledon Oxbridge University Grand Hall and Victorian Learning Conservatory"
        val longSubtitle = "Traffic: 14,820 · For Sale · Mainland Historic Parcel with Public Sandbox Access"

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.width(320.dp)) {
                        SearchResultCard(
                            title = longTitle,
                            subtitle = longSubtitle,
                            actionLabel = "Inspect",
                            onAction = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val titleLayoutResults = mutableListOf<TextLayoutResult>()
        val titleMatcher = composeRule.onNodeWithText(longTitle).assertIsDisplayed()
        val titleNode = titleMatcher.fetchSemanticsNode()
        val _ = titleNode.config[SemanticsActions.GetTextLayoutResult].action?.invoke(titleLayoutResults)
        assertTrue("Expected title TextLayoutResult", titleLayoutResults.isNotEmpty())
        val titleLayout = titleLayoutResults.first()
        assertEquals("Expected title to allow unlimited lines", Int.MAX_VALUE, titleLayout.layoutInput.maxLines)
        assertTrue("Expected title not to use Ellipsis overflow", titleLayout.layoutInput.overflow != TextOverflow.Ellipsis)
        assertFalse("Expected title not to overflow vertically", titleLayout.didOverflowHeight)
        assertFalse("Expected title not to be ellipsized", titleLayout.isLineEllipsized(titleLayout.lineCount - 1))
        assertTrue("Expected title bounds within 320dp", titleMatcher.getUnclippedBoundsInRoot().right <= 321.dp)

        val subtitleLayoutResults = mutableListOf<TextLayoutResult>()
        val subtitleMatcher = composeRule.onNodeWithText(longSubtitle).assertIsDisplayed()
        val subtitleNode = subtitleMatcher.fetchSemanticsNode()
        val _ = subtitleNode.config[SemanticsActions.GetTextLayoutResult].action?.invoke(subtitleLayoutResults)
        assertTrue("Expected subtitle TextLayoutResult", subtitleLayoutResults.isNotEmpty())
        val subtitleLayout = subtitleLayoutResults.first()
        assertEquals("Expected subtitle to allow unlimited lines", Int.MAX_VALUE, subtitleLayout.layoutInput.maxLines)
        assertTrue("Expected subtitle not to use Ellipsis overflow", subtitleLayout.layoutInput.overflow != TextOverflow.Ellipsis)
        assertFalse("Expected subtitle not to overflow vertically", subtitleLayout.didOverflowHeight)
        assertFalse("Expected subtitle not to be ellipsized", subtitleLayout.isLineEllipsized(subtitleLayout.lineCount - 1))
        assertTrue("Expected subtitle bounds within 320dp", subtitleMatcher.getUnclippedBoundsInRoot().right <= 321.dp)
    }

    @Test
    fun gridSearchResultsSummaryAndPageLabelAnnouncePolitelyAndHideSummaryWhileSearching() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "places")
        val loadedPlaces = listOf(
            DirPlaceResult(
                parcelId = UUID.randomUUID(),
                name = "Caledon Oxbridge University",
                forSale = false,
                auction = false,
                dwell = 4820f,
            ),
            DirPlaceResult(
                parcelId = UUID.randomUUID(),
                name = "Ahern Welcome Area",
                forSale = false,
                auction = false,
                dwell = 3210f,
            ),
        )
        seedGridSearchState(
            app.host.session,
            GridSearchState(
                tab = GridSearchTab.PLACES,
                query = "Welcome",
                hasSearched = true,
                hasMore = true,
                places = loadedPlaces,
            ),
        )
        composeRule.mainClock.autoAdvance = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), decorativeMotionAllowed = false) {
                GridSearchScreen(app.host)
            }
        }
        composeRule.mainClock.advanceTimeByFrame()

        val _ = composeRule.onNodeWithTag("grid_search_results_summary")
            .assertIsDisplayed()
            .assertTextContains("2 results", substring = true)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))

        val _ = composeRule.onNodeWithTag("grid_search_page_label")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))

        // While searching, results summary must not render/announce stale counts.
        seedGridSearchState(
            app.host.session,
            GridSearchState(
                tab = GridSearchTab.PLACES,
                query = "Welcome",
                searching = true,
                hasSearched = true,
                places = loadedPlaces,
            ),
        )
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("grid_search_results_summary").assertDoesNotExist()
    }

    @Test
    fun gridSearchErrorStatusBannerAnnouncesAssertively() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        assertEquals(ConnectionState.DISCONNECTED, app.host.session.state.value)
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "places")
        seedGridSearchState(
            app.host.session,
            GridSearchState(
                tab = GridSearchTab.PLACES,
                query = "Oxbridge",
                hasSearched = true,
                places = listOf(
                    DirPlaceResult(
                        parcelId = UUID.randomUUID(),
                        name = "Caledon Oxbridge University",
                        forSale = false,
                        auction = false,
                        dwell = 4820f,
                    ),
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GridSearchScreen(app.host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithContentDescription("Inspect, Caledon Oxbridge University").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("grid_search_status_message")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
    }
}
