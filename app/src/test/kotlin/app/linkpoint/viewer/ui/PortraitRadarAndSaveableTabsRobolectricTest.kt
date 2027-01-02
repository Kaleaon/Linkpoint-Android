package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h800dp")
class PortraitRadarAndSaveableTabsRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<T>
        flow.value = value
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun portraitViewport360x600CapsPlotShowsSingleRowChipsToggleAndMultipleRows() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(app.host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        val avatars = (1..6).map { idx ->
            NearbyAvatar(
                id = UUID(0L, 9100L + idx),
                name = "Resident $idx",
                x = 128 + idx * 3,
                y = 128,
                z = 25,
                distance = (idx * 3).toDouble(),
            )
        }
        setSessionFlow(app.host.session, "_nearby", avatars)
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_RADAR, "avatar")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(360.dp).height(600.dp)) {
                    RadarScreen(app.host)
                }
            }
        }
        composeRule.waitForIdle()

        val plotBounds = composeRule.onNodeWithTag("radar_portrait_plot_container").getUnclippedBoundsInRoot()
        assertTrue(
            "Portrait radar plot height (${plotBounds.height}) must be capped to <= 180.dp",
            plotBounds.height <= 181.dp,
        )

        composeRule.onNodeWithTag("radar_filter_chip_strip").assertDoesNotExist()
        val visibleRows = avatars.count { av ->
            runCatching {
                val bounds = composeRule.onNodeWithTag("radar_row_${av.id}").getUnclippedBoundsInRoot()
                bounds.top < 600.dp && bounds.height > 0.dp
            }.getOrDefault(false)
        }
        assertTrue(
            "360x600dp portrait radar should display at least 3 nearby rows (displayed $visibleRows, plot=${plotBounds.height})",
            visibleRows >= 3,
        )

        val _ = composeRule.onNodeWithTag("radar_filter_toggle")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        val chipStripBounds = composeRule.onNodeWithTag("radar_filter_chip_strip").getUnclippedBoundsInRoot()
        assertTrue(
            "Portrait filter strip must stay single-row (was ${chipStripBounds.height})",
            chipStripBounds.height <= 64.dp,
        )

        val toggleBtn = composeRule.onNodeWithTag("radar_portrait_plot_toggle")
        val _ = toggleBtn.assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("radar_portrait_plot_container").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("radar_portrait_collapsed_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("radar_nearest_readout").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("nearest 3m", substring = true).assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("radar_portrait_plot_toggle")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("radar_portrait_plot_container").assertIsDisplayed()
        composeRule.onNodeWithTag("radar_portrait_collapsed_bar").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun portraitViewport360x300AutoCollapsesPlotAndKeepsMatchingRowsVisible() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val targetId = UUID(0L, 9201L)
        val otherId = UUID(0L, 9202L)
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(app.host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        setSessionFlow(
            app.host.session,
            "_nearby",
            listOf(
                NearbyAvatar(targetId, "Elena Frost", x = 134, y = 128, z = 25, distance = 6.0),
                NearbyAvatar(otherId, "Marcus Vale", x = 148, y = 128, z = 25, distance = 20.0),
            ),
        )
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_RADAR, "avatar")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(360.dp).height(300.dp)) {
                    RadarScreen(app.host)
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("radar_portrait_plot_container").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("radar_portrait_collapsed_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("radar_nearest_readout").assertIsDisplayed()

        composeRule.onNodeWithTag("radar_search_input").performTextInput("elena")
        composeRule.waitForIdle()

        val rowBounds = composeRule.onNodeWithTag("radar_row_$targetId").getUnclippedBoundsInRoot()
        assertTrue(
            "Matching nearby row must have non-zero visible height above 300dp keyboard viewport (bounds=$rowBounds)",
            rowBounds.height > 0.dp && rowBounds.top < 300.dp,
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun flipPhone320x533dpShellChromeDefaultsCollapsedAndTogglesCompactPlot() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val radarEntry = requireNotNull(CatalogScreenRegistry.BY_ID["radar"])
        radarEntry.setup(app)

        composeRule.setContent {
            CatalogScreenRegistry.MatrixScreenHost(
                host = app.host,
                entry = radarEntry,
                config = FormFactorMatrixConfig(
                    name = "flip_phone_sc3218_320dp_shell_chrome_keypad",
                    viewportWidthDp = 320f,
                    viewportHeightDp = 533f,
                    postureKind = DevicePostureKind.FLAT,
                    fontScale = 1.0f,
                    useSplitHost = false,
                    useShellChrome = true,
                    keypadActive = true,
                ),
            )
        }
        composeRule.waitForIdle()

        // Defaults to collapsed summary bar when availH < 460.dp under shell chrome + SoftKeyBar.
        val _ = composeRule.onNodeWithTag("soft_key_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("radar_portrait_plot_container").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("radar_portrait_collapsed_bar").assertIsDisplayed()

        // Toggle remains enabled (>= 48.dp) and expands into the compact plot layout.
        val _ = composeRule.onNodeWithTag("radar_portrait_plot_toggle")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("radar_portrait_plot_container").assertIsDisplayed()
        val containerBounds = composeRule.onNodeWithTag("radar_portrait_plot_container").getUnclippedBoundsInRoot()
        val ringBounds = composeRule.onNodeWithTag("radar_ring_legend").getUnclippedBoundsInRoot()
        val nearestBounds = composeRule.onNodeWithTag("radar_nearest_readout").getUnclippedBoundsInRoot()
        val scopeBounds = composeRule.onNodeWithTag("radar_scope_frame").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected non-zero bounds for compact radar plot (container=$containerBounds, ring=$ringBounds, nearest=$nearestBounds, scope=$scopeBounds)",
            ringBounds.height > 0.dp && nearestBounds.height > 0.dp && scopeBounds.height >= 64.dp && scopeBounds.right <= 320.dp,
        )
        val _ = composeRule.onNodeWithTag("radar_ring_legend").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("radar_nearest_readout").assertIsDisplayed()

        // Toggle collapses back to the summary bar.
        val _ = composeRule.onNodeWithTag("radar_portrait_plot_toggle")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("radar_portrait_plot_container").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("radar_portrait_collapsed_bar").assertIsDisplayed()
    }

    @Test
    fun peopleHubTabSwitchingPreservesRadarAndGroupsStateWhileModeSwitchStillResetsRadar() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val mayaId = UUID(0L, 9301L)
        val liamId = UUID(0L, 9302L)
        val skyId = UUID(0L, 9303L)
        val alphaGroupId = UUID.fromString("40000000-0000-0000-0000-000000000001")
        val betaGroupId = UUID.fromString("40000000-0000-0000-0000-000000000002")

        setSessionFlow(app.host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        setSessionFlow(
            app.host.session,
            "_friends",
            listOf(
                Friend(id = mayaId, name = "Maya Vance", online = true, rightsGiven = 0, rightsHas = 0),
                Friend(id = liamId, name = "Liam Brooks", online = true, rightsGiven = 0, rightsHas = 0),
            ),
        )
        setSessionFlow(
            app.host.session,
            "_nearby",
            listOf(
                NearbyAvatar(mayaId, "Maya Vance", x = 132, y = 128, z = 25, distance = 4.0),
                NearbyAvatar(skyId, "Sky Walker", x = 138, y = 128, z = 25, distance = 10.0),
                NearbyAvatar(liamId, "Liam Brooks", x = 160, y = 128, z = 25, distance = 32.0),
            ),
        )
        setSessionFlow(
            app.host.session,
            "_groups",
            listOf(
                GroupInfo(alphaGroupId, "Alpha Builders", acceptNotices = true),
                GroupInfo(betaGroupId, "Beta Explorers", acceptNotices = true),
            ),
        )
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_RADAR, "avatar")
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_GROUPS, "groups")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(411.dp).height(900.dp)) {
                    PeopleHubScreen(app.host)
                }
            }
        }
        composeRule.waitForIdle()

        // Switch to Nearby tab and apply search, Friends filter, and Name sort.
        val _ = composeRule.onNodeWithTag("people_hub_tab_nearby").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("radar_search_input").performTextInput("liam")
        val _ = composeRule.onNodeWithTag("radar_filter_toggle").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_filter_friends").performClick()
        val _ = composeRule.onNodeWithTag("radar_filter_chip_strip")
            .performScrollToNode(hasTestTag("radar_sort_chip"))
        val _ = composeRule.onNodeWithTag("radar_sort_chip").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_sort_option_name").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("radar_census_header").assertTextContains("1 of 3", substring = true)
        val _ = composeRule.onNodeWithTag("radar_row_$liamId").assertIsDisplayed()

        // Switch to Groups tab and apply search query + sort mode.
        val _ = composeRule.onNodeWithTag("people_hub_tab_groups").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("groups_search_input").performTextInput("beta")
        val _ = composeRule.onNodeWithTag("groups_sort_chip_recent_activity").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("group_row_$betaGroupId").assertIsDisplayed()
        composeRule.onNodeWithTag("group_row_$alphaGroupId").assertDoesNotExist()

        // Switch to Friends tab, then back to Nearby: query, filter, and sort order must persist.
        val _ = composeRule.onNodeWithTag("people_hub_tab_friends").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("people_hub_tab_nearby").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("radar_census_header").assertTextContains("1 of 3", substring = true)
        val _ = composeRule.onNodeWithTag("radar_row_$liamId").assertIsDisplayed()
        composeRule.onNodeWithTag("radar_row_$mayaId").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("radar_filter_chip_strip")
            .performScrollToNode(hasTestTag("radar_filter_friends"))
        val _ = composeRule.onNodeWithTag("radar_filter_friends").assertIsSelected()
        val _ = composeRule.onNodeWithTag("radar_filter_chip_strip")
            .performScrollToNode(hasTestTag("radar_sort_chip"))
        val _ = composeRule.onNodeWithTag("radar_sort_chip").assertTextContains("Name", substring = true)

        // Switch back to Groups: group search and sort mode must persist.
        val _ = composeRule.onNodeWithTag("people_hub_tab_groups").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("group_row_$betaGroupId").assertIsDisplayed()
        composeRule.onNodeWithTag("group_row_$alphaGroupId").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("groups_sort_chip_recent_activity").assertIsSelected()

        // Explicit avatar -> object -> avatar switch inside RadarScreen still resets search and filters.
        val _ = composeRule.onNodeWithTag("people_hub_tab_nearby").performClick()
        composeRule.waitForIdle()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_RADAR, "object")
        composeRule.waitForIdle()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_RADAR, "avatar")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_census_header").assertTextContains("3 avatars", substring = true)
    }

    @Test
    fun groupsScreenSearchAndSortSurviveConfigurationChange() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val alphaId = UUID.fromString("50000000-0000-0000-0000-000000000001")
        val betaId = UUID.fromString("50000000-0000-0000-0000-000000000002")
        setSessionFlow(
            app.host.session,
            "_groups",
            listOf(
                GroupInfo(alphaId, "Alpha Builders", acceptNotices = true),
                GroupInfo(betaId, "Beta Explorers", acceptNotices = true),
            ),
        )
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_GROUPS, "groups")

        val restorationTester = StateRestorationTester(composeRule)
        restorationTester.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                GroupsScreen(app.host)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("groups_search_input").performTextInput("beta")
        val _ = composeRule.onNodeWithTag("groups_sort_chip_recent_activity").performClick()
        composeRule.waitForIdle()

        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("group_row_$betaId").assertIsDisplayed()
        composeRule.onNodeWithTag("group_row_$alphaId").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("groups_sort_chip_recent_activity").assertIsSelected()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun areaSearchPanelExpandsBeyond320dpAndPreservesQueryAndTogglesAcrossConfigChange() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        for (i in 1..20) {
            session.scene.putForTest(
                SimObject(
                    localId = 8000L + i,
                    fullId = UUID(8L, 8000L + i),
                    pcode = PCode.PRIM,
                    position = Vec3(128f + i, 128f, 30f),
                    text = "Region Lamp $i",
                ),
            )
        }
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_OBJECTS, "nearby")

        val restorationTester = StateRestorationTester(composeRule)
        restorationTester.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(360.dp).height(760.dp)) {
                    AreaSearchPanel(host = app.host)
                }
            }
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = composeRule.onNodeWithTag("area_search_results_list").fetchSemanticsNode()
                true
            }.getOrDefault(false)
        }

        val listBounds = composeRule.onNodeWithTag("area_search_results_list").getUnclippedBoundsInRoot()
        assertTrue(
            "AreaSearchPanel results list must expand beyond 320.dp (was ${listBounds.height})",
            listBounds.height > 320.dp,
        )

        // Mutate search query and promoted inline filter toggles, then simulate configuration change.
        composeRule.onNodeWithTag("area_search_input").performTextInput("Lamp")
        val filterTags = listOf(
            "area_filter_scripted",
            "area_filter_mine",
            "area_filter_physical",
            "area_filter_phantom",
            "area_filter_temp",
        )
        for (tag in filterTags) {
            val _ = composeRule.onNodeWithTag(tag).performScrollTo().performClick()
        }
        composeRule.waitForIdle()

        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("area_search_input").assertTextContains("Lamp")
        for (tag in filterTags) {
            val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsSelected()
        }
    }

    private fun rectsOverlap(a: DpRect, b: DpRect): Boolean = a.left < b.right && a.right > b.left && a.top < b.bottom && a.bottom > b.top

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun portraitRadarPanelIsFullWidthWithUnobstructedSquareScopeAndSideMetadata() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(app.host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        setSessionFlow(
            app.host.session,
            "_nearby",
            listOf(
                NearbyAvatar(UUID(0L, 9501L), "Elena Vance", x = 134, y = 130, z = 25, distance = 7.0),
                NearbyAvatar(UUID(0L, 9502L), "Marcus Thorne", x = 148, y = 136, z = 26, distance = 23.0),
            ),
        )
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_RADAR, "avatar")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(360.dp).height(760.dp)) {
                    RadarScreen(app.host)
                }
            }
        }
        composeRule.waitForIdle()

        val containerBounds = composeRule.onNodeWithTag("radar_portrait_plot_container").getUnclippedBoundsInRoot()
        val scopeBounds = composeRule.onNodeWithTag("radar_scope_frame").getUnclippedBoundsInRoot()
        val ringLegendBounds = composeRule.onNodeWithTag("radar_ring_legend").getUnclippedBoundsInRoot()
        val nearestBounds = composeRule.onNodeWithTag("radar_nearest_readout").getUnclippedBoundsInRoot()
        val tapChipBounds = composeRule.onNodeWithTag("radar_toggle_tap_mode").getUnclippedBoundsInRoot()
        val toggleBounds = composeRule.onNodeWithTag("radar_portrait_plot_toggle").getUnclippedBoundsInRoot()
        val shapeLegendBounds = composeRule.onNodeWithTag("radar_shape_legend").getUnclippedBoundsInRoot()

        assertTrue(
            "Portrait radar container must span full width on 360dp phone (was ${containerBounds.width})",
            containerBounds.width >= 340.dp,
        )
        assertTrue(
            "Portrait radar_scope_frame must be square (was ${scopeBounds.width}x${scopeBounds.height})",
            abs(scopeBounds.width.value - scopeBounds.height.value) <= 2f,
        )
        assertTrue(
            "Portrait radar_scope_frame must stay >= 72dp (was ${scopeBounds.width})",
            scopeBounds.width >= 72.dp,
        )
        assertTrue(
            "radar_ring_legend must not overlap radar_scope_frame ($ringLegendBounds vs $scopeBounds)",
            !rectsOverlap(scopeBounds, ringLegendBounds),
        )
        assertTrue(
            "radar_nearest_readout must not overlap radar_scope_frame ($nearestBounds vs $scopeBounds)",
            !rectsOverlap(scopeBounds, nearestBounds),
        )
        assertTrue(
            "radar_toggle_tap_mode must not overlap radar_scope_frame ($tapChipBounds vs $scopeBounds)",
            !rectsOverlap(scopeBounds, tapChipBounds),
        )
        assertTrue(
            "radar_portrait_plot_toggle must not overlap radar_scope_frame ($toggleBounds vs $scopeBounds)",
            !rectsOverlap(scopeBounds, toggleBounds),
        )
        assertTrue(
            "radar_portrait_plot_toggle must not overlap radar_toggle_tap_mode ($toggleBounds vs $tapChipBounds)",
            !rectsOverlap(toggleBounds, tapChipBounds),
        )
        assertTrue(
            "radar_portrait_plot_toggle must maintain >= 48dp touch target (was ${toggleBounds.width}x${toggleBounds.height})",
            toggleBounds.width >= 48.dp && toggleBounds.height >= 48.dp,
        )
        assertTrue(
            "radar_shape_legend must span full portrait panel width (was ${shapeLegendBounds.width})",
            shapeLegendBounds.width >= 300.dp,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun portraitObjectRadarHidesTapModeChipAndKeepsScopeUnobstructed() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(app.host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_RADAR, "object")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(360.dp).height(760.dp)) {
                    RadarScreen(app.host)
                }
            }
        }
        composeRule.waitForIdle()

        val scopeBounds = composeRule.onNodeWithTag("radar_scope_frame").getUnclippedBoundsInRoot()
        val ringLegendBounds = composeRule.onNodeWithTag("radar_ring_legend").getUnclippedBoundsInRoot()
        val nearestBounds = composeRule.onNodeWithTag("radar_nearest_readout").getUnclippedBoundsInRoot()
        val toggleBounds = composeRule.onNodeWithTag("radar_portrait_plot_toggle").getUnclippedBoundsInRoot()

        composeRule.onNodeWithTag("radar_toggle_tap_mode").assertDoesNotExist()
        assertTrue(
            "Object radar_scope_frame must stay >= 72dp square (was ${scopeBounds.width}x${scopeBounds.height})",
            scopeBounds.width >= 72.dp && abs(scopeBounds.width.value - scopeBounds.height.value) <= 2f,
        )
        assertTrue(
            "Object radar_ring_legend must not overlap radar_scope_frame",
            !rectsOverlap(scopeBounds, ringLegendBounds),
        )
        assertTrue(
            "Object radar_nearest_readout must not overlap radar_scope_frame",
            !rectsOverlap(scopeBounds, nearestBounds),
        )
        assertTrue(
            "Object radar_portrait_plot_toggle must not overlap radar_scope_frame or radar_ring_legend",
            !rectsOverlap(scopeBounds, toggleBounds) && !rectsOverlap(ringLegendBounds, toggleBounds),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun portraitRadarPanelAt200PercentFontScaleGrowsNaturallyWithoutCrushingScope() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(app.host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        setSessionFlow(
            app.host.session,
            "_nearby",
            listOf(
                NearbyAvatar(UUID(0L, 9601L), "Elena Vance", x = 134, y = 130, z = 25, distance = 7.0),
            ),
        )
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_RADAR, "avatar")

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(Modifier.width(360.dp).height(760.dp)) {
                        RadarScreen(app.host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val scopeBounds = composeRule.onNodeWithTag("radar_scope_frame").getUnclippedBoundsInRoot()
        val ringLegendBounds = composeRule.onNodeWithTag("radar_ring_legend").getUnclippedBoundsInRoot()
        val tapChipBounds = composeRule.onNodeWithTag("radar_toggle_tap_mode").getUnclippedBoundsInRoot()
        val shapeLegendBounds = composeRule.onNodeWithTag("radar_shape_legend").getUnclippedBoundsInRoot()

        assertTrue(
            "At 2.0x fontScale, radar_scope_frame must remain >= 72dp square (was ${scopeBounds.width}x${scopeBounds.height})",
            scopeBounds.width >= 72.dp && abs(scopeBounds.width.value - scopeBounds.height.value) <= 2f,
        )
        assertTrue(
            "At 2.0x fontScale, radar_ring_legend must not overlap radar_scope_frame",
            !rectsOverlap(scopeBounds, ringLegendBounds),
        )
        assertTrue(
            "At 2.0x fontScale, radar_toggle_tap_mode must not overlap radar_scope_frame",
            !rectsOverlap(scopeBounds, tapChipBounds),
        )
        assertTrue(
            "At 2.0x fontScale, radar_shape_legend must sit below radar_scope_frame without overlapping",
            !rectsOverlap(scopeBounds, shapeLegendBounds) && shapeLegendBounds.top >= scopeBounds.bottom,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun radarResidentMarkerBadgeAdaptsAcrossCyberpunkMetroAndPolished() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val prevState = app.host.session.state.value
        val prevPos = app.host.session.agentPosition.value
        val prevNearby = app.host.session.nearby.value
        try {
            setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
            setSessionFlow(app.host.session, "_agentPosition", Vec3(128f, 128f, 25f))
            val residentId = UUID(0L, 9201L)
            setSessionFlow(
                app.host.session,
                "_nearby",
                listOf(
                    NearbyAvatar(
                        id = residentId,
                        name = "Nyx Vance",
                        x = 132,
                        y = 128,
                        z = 25,
                        distance = 4.0,
                    ),
                ),
            )
            app.host.subViews.select(ScreenSubViewRegistry.SCREEN_RADAR, "avatar")

            var layoutPack by mutableStateOf(LayoutPacks.CYBERPUNK)
            var observedLook: ResolvedLook? = null

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("vaporwave"), layout = layoutPack) {
                    observedLook = LocalLinkpointLook.current
                    Box(Modifier.width(360.dp).height(640.dp)) {
                        RadarScreen(app.host)
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("radar_row_$residentId").assertIsDisplayed()
            assertTrue(observedLook?.badgeShape is CutCornerShape)

            composeRule.runOnUiThread { layoutPack = LayoutPacks.METRO }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("radar_row_$residentId").assertIsDisplayed()
            assertEquals(RectangleShape, observedLook?.badgeShape)

            composeRule.runOnUiThread { layoutPack = LayoutPacks.POLISHED }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("radar_row_$residentId").assertIsDisplayed()
            assertTrue(observedLook?.badgeShape is RoundedCornerShape)
        } finally {
            setSessionFlow(app.host.session, "_state", prevState)
            setSessionFlow(app.host.session, "_agentPosition", prevPos)
            setSessionFlow(app.host.session, "_nearby", prevNearby)
            app.host.subViews.reset()
        }
    }
}
