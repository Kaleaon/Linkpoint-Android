package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.LinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.layout.LayoutPackStateController
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Canonical 1440x900 desktop floater geometry and viewport-bounds tests covering all 20 floaters
 * defined in `linkpoint-design/docs/react/src/theme/constants.js`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1440dp-h900dp-land")
class DesktopFloatersComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var host: ViewerHost

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<LinkpointApp>()
        host = ViewerHost(app)
        host.updateLayoutViewport(DESKTOP_WIDTH_DP, DESKTOP_HEIGHT_DP)
    }

    @After
    fun tearDown() {
        host.close()
    }

    @Test
    fun allTwentyCanonicalFloatersStayWithin1440x900ViewportAndRespectMinimumDimensions() {
        val registryCanonicalIds = LpLayoutModel.REGISTRY
            .filter { !it.bridgeExtra && it.id != "world_3d" }
            .map { it.id }
            .toSet()
        assertEquals(20, CANONICAL_FLOATER_IDS.size)
        assertEquals(CANONICAL_FLOATER_IDS.toSet(), registryCanonicalIds)

        val viewport = LpViewport(DESKTOP_WIDTH_DP, DESKTOP_HEIGHT_DP)
        val initialState = host.layoutState.value

        // Close default-open panels first so we can verify each canonical floater cleanly.
        for (panelId in CANONICAL_FLOATER_IDS) {
            host.closeLayoutPanel(panelId)
        }

        // Verify deterministic default rect resolution for every canonical floater at 1440x900.
        for (panelId in CANONICAL_FLOATER_IDS) {
            val panelState = requireNotNull(initialState.panels[panelId]) {
                "Expected layout state entry for canonical floater '$panelId'"
            }
            val resolved = resolveDesktopFloaterRect(
                panelId = panelId,
                panelState = panelState.copy(floatRectDp = null),
                viewport = viewport,
                packKey = initialState.packKey,
            )
            assertTrue("$panelId xDp (${resolved.xDp}) must be >= 0", resolved.xDp >= 0)
            assertTrue("$panelId yDp (${resolved.yDp}) must be >= 0", resolved.yDp >= 0)
            assertTrue(
                "$panelId widthDp (${resolved.widthDp}) must be >= ${LayoutPackStateController.MIN_FLOATER_WIDTH_DP}",
                resolved.widthDp >= LayoutPackStateController.MIN_FLOATER_WIDTH_DP,
            )
            assertTrue(
                "$panelId heightDp (${resolved.heightDp}) must be >= ${LayoutPackStateController.MIN_FLOATER_HEIGHT_DP}",
                resolved.heightDp >= LayoutPackStateController.MIN_FLOATER_HEIGHT_DP,
            )
            assertTrue(
                "$panelId right edge (${resolved.xDp + resolved.widthDp}) must be <= $DESKTOP_WIDTH_DP",
                resolved.xDp + resolved.widthDp <= DESKTOP_WIDTH_DP,
            )
            assertTrue(
                "$panelId bottom edge (${resolved.yDp + resolved.heightDp}) must be <= $DESKTOP_HEIGHT_DP",
                resolved.yDp + resolved.heightDp <= DESKTOP_HEIGHT_DP,
            )
        }

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                DesktopFloatersHost(
                    host = host,
                    mountWorldViewport = true,
                    toggleZen = {},
                    worldViewport = { _, _, _, _ ->
                        Box(Modifier.fillMaxSize().testTag("fake_world_viewport"))
                    },
                    panelContentOverride = { panelId ->
                        Text(text = panelId, modifier = Modifier.testTag("fake_panel_content_$panelId"))
                    },
                )
            }
        }
        composeRule.waitForIdle()

        val hostBounds = composeRule.onNodeWithTag("desktop_floaters_host").getUnclippedBoundsInRoot()
        assertEquals(DESKTOP_WIDTH_DP.toFloat(), hostBounds.width.value, 1f)
        assertEquals(DESKTOP_HEIGHT_DP.toFloat(), hostBounds.height.value, 1f)

        // Open and verify rendered Compose bounds for all 20 canonical floaters at 1440x900.
        for (panelId in CANONICAL_FLOATER_IDS) {
            val panelState = requireNotNull(host.layoutState.value.panels[panelId])
            val resolved = resolveDesktopFloaterRect(
                panelId = panelId,
                panelState = panelState.copy(floatRectDp = null),
                viewport = viewport,
                packKey = host.layoutState.value.packKey,
            )
            composeRule.runOnIdle {
                host.floatLayoutPanel(panelId, resolved)
            }
            composeRule.waitForIdle()

            val floaterNode = composeRule.onNodeWithTag("desktop_floater_$panelId")
            val _ = floaterNode.assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("floater_body_$panelId").assertIsDisplayed()

            val bounds = floaterNode.getUnclippedBoundsInRoot()
            assertTrue("$panelId left (${bounds.left}) must be >= 0dp", bounds.left.value >= -0.5f)
            assertTrue("$panelId top (${bounds.top}) must be >= 0dp", bounds.top.value >= -0.5f)
            assertTrue(
                "$panelId right (${bounds.right}) must be <= ${DESKTOP_WIDTH_DP}dp",
                bounds.right.value <= DESKTOP_WIDTH_DP + 0.5f,
            )
            assertTrue(
                "$panelId bottom (${bounds.bottom}) must be <= ${DESKTOP_HEIGHT_DP}dp",
                bounds.bottom.value <= DESKTOP_HEIGHT_DP + 0.5f,
            )
            assertTrue(
                "$panelId width (${bounds.width}) must be >= ${LayoutPackStateController.MIN_FLOATER_WIDTH_DP}dp",
                bounds.width.value >= LayoutPackStateController.MIN_FLOATER_WIDTH_DP - 0.5f,
            )
            assertTrue(
                "$panelId height (${bounds.height}) must be >= ${LayoutPackStateController.MIN_FLOATER_HEIGHT_DP}dp",
                bounds.height.value >= LayoutPackStateController.MIN_FLOATER_HEIGHT_DP - 0.5f,
            )

            composeRule.runOnIdle {
                host.closeLayoutPanel(panelId)
            }
            composeRule.waitForIdle()
        }
    }

    @Test
    fun rightEdgeCanonicalFloatersAtX1056Width346RemainUnclippedUpToX1402() {
        for (panelId in CANONICAL_FLOATER_IDS) {
            host.closeLayoutPanel(panelId)
        }
        host.floatLayoutPanel("inventory", LpRect(xDp = 1056, yDp = 48, widthDp = 346, heightDp = 400))
        host.floatLayoutPanel("diagnostics", LpRect(xDp = 1056, yDp = 468, widthDp = 346, heightDp = 380))

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                DesktopFloatersHost(
                    host = host,
                    mountWorldViewport = true,
                    toggleZen = {},
                    worldViewport = { _, _, _, _ ->
                        Box(Modifier.fillMaxSize().testTag("fake_world_viewport"))
                    },
                    panelContentOverride = { panelId ->
                        Text(text = panelId, modifier = Modifier.testTag("fake_panel_content_$panelId"))
                    },
                )
            }
        }
        composeRule.waitForIdle()

        for (panelId in listOf("inventory", "diagnostics")) {
            val node = composeRule.onNodeWithTag("desktop_floater_$panelId")
            val _ = node.assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("floater_body_$panelId").assertIsDisplayed()

            val bounds = node.getUnclippedBoundsInRoot()
            assertEquals("$panelId x must remain at 1056dp", 1056f, bounds.left.value, 1f)
            assertEquals("$panelId width must remain 346dp", 346f, bounds.width.value, 1f)
            assertEquals("$panelId right edge must extend to 1402dp", 1402f, bounds.right.value, 1f)
            assertTrue("$panelId right edge must fit within 1440dp", bounds.right.value <= DESKTOP_WIDTH_DP + 0.5f)
            assertTrue("$panelId bottom edge must fit within 900dp", bounds.bottom.value <= DESKTOP_HEIGHT_DP + 0.5f)
        }
    }

    @Test
    fun outOfBoundsAndUndersizedFloatersClampInside1440x900ViewportAndMinimumFloors() {
        for (panelId in CANONICAL_FLOATER_IDS) {
            host.closeLayoutPanel(panelId)
        }
        host.floatLayoutPanel("search", LpRect(xDp = 1320, yDp = 820, widthDp = 420, heightDp = 300))
        host.floatLayoutPanel("cache", LpRect(xDp = -40, yDp = -20, widthDp = 64, heightDp = 32))

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                DesktopFloatersHost(
                    host = host,
                    mountWorldViewport = false,
                    toggleZen = {},
                    worldViewport = { _, _, _, _ -> },
                    panelContentOverride = { panelId ->
                        Text(text = panelId, modifier = Modifier.testTag("fake_panel_content_$panelId"))
                    },
                )
            }
        }
        composeRule.waitForIdle()

        val searchBounds = composeRule.onNodeWithTag("desktop_floater_search").getUnclippedBoundsInRoot()
        assertTrue("Clamped search left must be >= 0dp", searchBounds.left.value >= -0.5f)
        assertTrue("Clamped search right must be <= 1440dp", searchBounds.right.value <= DESKTOP_WIDTH_DP + 0.5f)
        assertTrue("Clamped search bottom must be <= 900dp", searchBounds.bottom.value <= DESKTOP_HEIGHT_DP + 0.5f)

        val cacheBounds = composeRule.onNodeWithTag("desktop_floater_cache").getUnclippedBoundsInRoot()
        assertTrue("Clamped cache left must be >= 0dp", cacheBounds.left.value >= -0.5f)
        assertTrue("Clamped cache top must be >= 0dp", cacheBounds.top.value >= -0.5f)
        assertTrue(
            "Undersized cache width must enforce minimum ${LayoutPackStateController.MIN_FLOATER_WIDTH_DP}dp",
            cacheBounds.width.value >= LayoutPackStateController.MIN_FLOATER_WIDTH_DP - 0.5f,
        )
        assertTrue(
            "Undersized cache height must enforce minimum ${LayoutPackStateController.MIN_FLOATER_HEIGHT_DP}dp",
            cacheBounds.height.value >= LayoutPackStateController.MIN_FLOATER_HEIGHT_DP - 0.5f,
        )
    }

    @Test
    fun draggingShadedTallFloaterIntoLowerWorkspaceWorksAndUnshadeReclampsIntoViewport() {
        for (panelId in CANONICAL_FLOATER_IDS) {
            host.closeLayoutPanel(panelId)
        }
        // Place 440dp tall inventory floater right at the unshaded vertical ceiling (900 - 440 = 460).
        host.floatLayoutPanel("inventory", LpRect(xDp = 100, yDp = 460, widthDp = 420, heightDp = 440))

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                DesktopFloatersHost(
                    host = host,
                    mountWorldViewport = false,
                    toggleZen = {},
                    worldViewport = { _, _, _, _ -> },
                    panelContentOverride = { panelId ->
                        Text(text = panelId, modifier = Modifier.testTag("fake_panel_content_$panelId"))
                    },
                )
            }
        }
        composeRule.waitForIdle()

        // Shade the floater so only its title bar is visible.
        composeRule.onNodeWithTag("floater_shade_inventory").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_body_inventory").assertDoesNotExist()

        // Drag title bar downward past the unshaded 460dp ceiling into the lower workspace.
        composeRule.onNodeWithTag("floater_titlebar_inventory").performTouchInput {
            swipe(
                start = Offset(left + 32f, centerY),
                end = Offset(left + 32f, centerY + 260f),
                durationMillis = 200L,
            )
        }
        composeRule.waitForIdle()

        val shadedRect = host.layoutState.value.panels["inventory"]!!.floatRectDp!!
        assertTrue(
            "Dragged shaded floater should move past unshaded ceiling 460dp, got ${shadedRect.yDp}",
            shadedRect.yDp > 460,
        )
        assertEquals("Unshaded height must be preserved while shaded", 440, shadedRect.heightDp)

        val shadedBounds = composeRule.onNodeWithTag("desktop_floater_inventory").getUnclippedBoundsInRoot()
        assertTrue(
            "Rendered shaded floater top (${shadedBounds.top}) should be past 460dp",
            shadedBounds.top.value > 460f,
        )

        // Unshade and verify the expanded window shifts upward to stay within the 900dp viewport.
        composeRule.onNodeWithTag("floater_shade_inventory").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_body_inventory").assertIsDisplayed()

        val unshadedRect = host.layoutState.value.panels["inventory"]!!.floatRectDp!!
        assertEquals(460, unshadedRect.yDp)
        assertEquals(440, unshadedRect.heightDp)

        val unshadedBounds = composeRule.onNodeWithTag("desktop_floater_inventory").getUnclippedBoundsInRoot()
        assertTrue(
            "Unshaded floater bottom (${unshadedBounds.bottom}) must fit within ${DESKTOP_HEIGHT_DP}dp",
            unshadedBounds.bottom.value <= DESKTOP_HEIGHT_DP + 0.5f,
        )
    }

    private companion object {
        const val DESKTOP_WIDTH_DP = 1440
        const val DESKTOP_HEIGHT_DP = 900

        val CANONICAL_FLOATER_IDS = listOf(
            "chat",
            "radar",
            "friends",
            "inventory",
            "map",
            "profile",
            "groups",
            "notices",
            "teleport",
            "settings",
            "cache",
            "diagnostics",
            "offline_grid",
            "grid_console",
            "outfits",
            "objects",
            "parcel",
            "transactions",
            "mute_list",
            "search",
        )
    }
}
